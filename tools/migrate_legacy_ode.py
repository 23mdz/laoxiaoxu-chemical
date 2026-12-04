#!/usr/bin/env python3
"""P2 data migration: legacy (duration-based) reactions -> ODE kinetics.

Every stoichiometric reaction (``op == "none"``) must carry an explicit
``kinetics`` block with ``solver = "ode"`` after P2.  This tool derives that
block from the reaction itself so the legacy path (``duration_ticks`` only) is
no longer reachable:

* ``order``                       = min(3, number of distinct input species)
* ``rate_constant_per_s``         = -ln(0.05) / (duration_ticks * ODE_TICK_SECONDS)
  (a first-order decay that reaches 95 % in ``duration_ticks`` at 298.15 K).
  ``ODE_TICK_SECONDS`` mirrors ``OdeReactionAdapter.DT_SECONDS``: the kernel
  integrates **0.5 s per engine tick**, not 0.05 s; P2-A used 0.05 and made
  every derived reaction ten times too fast, hence ``--recompute``.
* ``activation_energy_kj_per_mol`` / ``enthalpy_kj_per_mol`` from the class
  table below (existing values are always preserved)
* reversible reactions keep their ``reversible`` / ``keq`` declaration
* catalysts get explicit deactivation parameters (``--catalysts``)
* evaporate_water / dry_contents stay ``solver = "ode"``: they are pure
  consumption (no outputs) and the kernel now supports an empty product side

The seven unit operations (``op != "none"``) are skipped, as are reactions
that already declare ``solver = "ode"`` before the first migration.  Every
operation is idempotent: a second run changes nothing.

Usage (run from the repository root)::

    python tools/migrate_legacy_ode.py --check
    python tools/migrate_legacy_ode.py --write
    python tools/migrate_legacy_ode.py --recompute
    python tools/migrate_legacy_ode.py --catalysts
    python tools/migrate_legacy_ode.py --report
    python tools/migrate_legacy_ode.py --write --catalysts --report

Exit code 0 = clean, 1 = check failed.
"""

from __future__ import annotations

import argparse
import json
import math
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REACTIONS_DIR = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions"
ORGANIC_SELF_TEST = ROOT / "src" / "main" / "java" / "com" / "chemical" / "debug" / "OrganicReactionSelfTest.java"
REPORT_PATH = ROOT / "docs" / "p2" / "migration-report.md"

# P2-A acceptance numbers: 124 reactions before the duplicate removal, 123 after.
EXPECTED_TOTAL = 123
EXPECTED_OP_NONE = 116
EXPECTED_OP = 7

DEFAULT_DURATION_TICKS = 200
# OdeReactionAdapter.DT_SECONDS: the ODE kernel advances 0.5 s per engine tick.
ODE_TICK_SECONDS = 0.5
# -ln(1 - 0.95) = -ln(0.05): 95 % conversion per `duration_ticks`
TARGET_CONVERSION = 0.95
# reaction id removed by P2-A; acid hydrolysis is the reverse of esterification
OBSOLETE_IDS = {"ester_hydrolysis_acid"}
# pure-consumption pseudo reactions: solver=ode but deliberately no outputs
PSEUDO_OUTPUT_WHITELIST = {"evaporate_water", "dry_contents"}

# explicit catalyst deactivation (P2 kernel): first-order decay in 1/s, Ea in
# kJ/mol, rate order of the catalyst concentration in the rate law
CATALYST_DEACTIVATION_RATE_PER_S = 1.0e-6
ACID_CATALYSTS = {"sulfuric_acid", "phosphoric_acid"}
ACID_CATALYST_DEACTIVATION_RATE_PER_S = 2.0e-6
CATALYST_DEACTIVATION_EA_KJ = 80.0
CATALYST_RATE_ORDER = 1
CATALYST_PARAMETER_KEYS = ("deactivation_rate_per_s", "deactivation_energy_kj_per_mol", "rate_order")

# (class, id/name regex, activation energy kJ/mol, enthalpy kJ/mol)
# Order matters: the first match wins, so more specific classes are listed
# before the general ones they would otherwise be swallowed by.
CLASS_TABLE = (
    ("combustion", r"combust|respiration", 100.0, -890.0),
    ("nitration", r"nitration", 60.0, -120.0),
    ("sulfonation", r"sulfonation", 80.0, -150.0),
    ("halogen/chlorination", r"halogen|chlorinat|brominat", 45.0, -100.0),
    ("electrolysis", r"electrolys", 80.0, 200.0),
    ("polymerization", r"polymeri[sz]ation|polyethylene", 90.0, -90.0),
    ("fermentation", r"fermentation", 40.0, -60.0),
    ("saponification", r"saponification", 70.0, -40.0),
    ("esterification", r"esterification", 60.0, -5.0),
    # "dehydration" contains "hydration" and "dehydrogenation" contains
    # "hydrogenation", so the elimination class has to be tested first.
    ("dehydration/elimination", r"elimination|dehydration|dehydrogenation", 90.0, 45.0),
    ("hydrolysis", r"hydrolysis|hydration", 60.0, 5.0),
    ("condensation", r"condensation|claisen|aldol|peptide|amide", 70.0, -60.0),
    ("oxidation", r"oxidation", 50.0, -400.0),
    ("reduction", r"reduction|hydrogenation", 60.0, -200.0),
    ("decomposition", r"decomposition|calcination", 100.0, 150.0),
    ("precipitation", r"precipitation", 30.0, -65.0),
    ("neutralization", r"neutralization", 20.0, -57.0),
)
DEFAULT_CLASS = ("default", None, 60.0, -50.0)

# Keys the migration may add to kinetics, in the order it fills them.
MIGRATION_KEYS = ("solver", "order", "rate_constant_per_s", "activation_energy_kj_per_mol")


def _utf8_console() -> None:
    """Keep Chinese report text printable on a cp950 Windows console."""
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            try:
                stream.reconfigure(encoding="utf-8")
            except (ValueError, OSError):  # pragma: no cover - exotic consoles
                pass


def load_document(path: Path) -> dict:
    # read bytes so a CRLF working tree never turns into a whole-file rewrite
    return json.loads(path.read_bytes().decode("utf-8"))


def dump_document(document: dict, crlf: bool = False) -> str:
    # The data files are 2-space indented UTF-8 with literal Chinese names.
    text = json.dumps(document, ensure_ascii=False, indent=2) + "\n"
    return text.replace("\n", "\r\n") if crlf else text


def classify(reaction: dict) -> tuple[str, float, float]:
    """Classifies a reaction by id/name keywords (first matching class wins)."""
    haystack = " ".join(
        str(reaction.get(key, "")) for key in ("id", "name_en", "name_zh")
    ).lower()
    for name, pattern, ea, dh in CLASS_TABLE:
        if pattern and re.search(pattern, haystack):
            return name, ea, dh
    name, _, ea, dh = DEFAULT_CLASS
    return name, ea, dh


def distinct_input_count(reaction: dict) -> int:
    ids = {amount.get("id") for amount in reaction.get("inputs", []) if amount.get("id")}
    return max(1, len(ids))


def target_rate_constant(duration_ticks) -> float:
    try:
        ticks = float(duration_ticks)
    except (TypeError, ValueError):
        ticks = float(DEFAULT_DURATION_TICKS)
    if not math.isfinite(ticks) or ticks <= 0:
        ticks = float(DEFAULT_DURATION_TICKS)
    # -ln(0.05) is the first-order rate that reaches 95 % in the window; the
    # kernel advances ODE_TICK_SECONDS per engine tick (OdeReactionAdapter.DT_SECONDS)
    rate = -math.log(1.0 - TARGET_CONVERSION) / (ticks * ODE_TICK_SECONDS)
    return round(rate, 9)


def target_order(reaction: dict) -> int:
    return min(3, distinct_input_count(reaction))


def is_ode(reaction: dict) -> bool:
    kinetics = reaction.get("kinetics")
    return isinstance(kinetics, dict) and str(kinetics.get("solver", "")).lower() == "ode"


def migrate_reaction(reaction: dict) -> dict:
    """Adds the missing P2 kinetics fields in place.

    Returns the fields added (empty dict = reaction untouched).  Existing values
    are never overwritten, existing enthalpy is never overwritten.
    """
    added: dict = {}
    if reaction.get("op", "none") != "none" or is_ode(reaction):
        return added

    class_name, class_ea, class_dh = classify(reaction)
    kinetics = reaction.get("kinetics")
    if not isinstance(kinetics, dict):
        kinetics = {}
        reaction["kinetics"] = kinetics

    if "order" not in kinetics:
        kinetics["order"] = target_order(reaction)
        added["order"] = kinetics["order"]
    if "rate_constant_per_s" not in kinetics:
        kinetics["rate_constant_per_s"] = target_rate_constant(reaction.get("duration_ticks"))
        added["rate_constant_per_s"] = kinetics["rate_constant_per_s"]
    if "activation_energy_kj_per_mol" not in kinetics:
        kinetics["activation_energy_kj_per_mol"] = class_ea
        added["activation_energy_kj_per_mol"] = class_ea
    # keep the data convention: solver is the last kinetics key
    if "solver" not in kinetics:
        kinetics["solver"] = "ode"
        added["solver"] = "ode"

    if "enthalpy_kj_per_mol" not in reaction:
        reaction["enthalpy_kj_per_mol"] = class_dh
        added["enthalpy_kj_per_mol"] = class_dh

    # reversible reactions already declare reversible/keq in the data; keep it
    return added


def iter_reactions(document: dict):
    return document.get("reactions", []) or []


def scan() -> list[dict]:
    """Loads every reaction file in a stable order."""
    entries = []
    for path in sorted(REACTIONS_DIR.glob("*.json")):
        document = load_document(path)
        for index, reaction in enumerate(iter_reactions(document)):
            entries.append(
                {
                    "path": path,
                    "document": document,
                    "index": index,
                    "reaction": reaction,
                }
            )
    return entries


def counts(entries: list[dict]) -> dict:
    total = len(entries)
    op_none = [e for e in entries if e["reaction"].get("op", "none") == "none"]
    unit_ops = [e for e in entries if e["reaction"].get("op", "none") != "none"]
    ode = [e for e in op_none if is_ode(e["reaction"])]
    pseudo = [e for e in op_none if not e["reaction"].get("outputs")]
    return {
        "files": len({e["path"] for e in entries}),
        "total": total,
        "op_none": op_none,
        "unit_ops": unit_ops,
        "ode": ode,
        "pseudo": pseudo,
    }


def provenance(reaction: dict) -> str:
    """Classifies an op:none reaction as migrated / solver-only / pre-existing ODE.

    The migration only writes {@link MIGRATION_KEYS}: a hand-authored ODE entry is
    the only one that carries an ``orders`` map, while a legacy kinetics block
    that only needed the solver flag keeps its ``reversible`` /
    ``equilibrium_constant`` (and its own rate constant before --recompute).
    """
    kinetics = reaction.get("kinetics")
    if not isinstance(kinetics, dict):
        return "unmigrated"
    if "orders" in kinetics:
        return "preexisting"
    if set(kinetics) - set(MIGRATION_KEYS):
        return "solver-only"
    return "migrated"


def review_reasons(reaction: dict) -> list[str]:
    """Why a migrated row deserves a human look in the report."""
    reasons = []
    class_name, _, class_dh = classify(reaction)
    if class_name == "default":
        reasons.append("类表未命中，按默认 60/−50 迁移")
    enthalpy = reaction.get("enthalpy_kj_per_mol")
    if isinstance(enthalpy, (int, float)) and abs(float(enthalpy) - class_dh) > 1e-6:
        reasons.append(f"保留既有 ΔH={float(enthalpy):g}（类表 {class_dh:g}）")
    if provenance(reaction) == "solver-only":
        reasons.append("既有 kinetics（保留 order/Ea/keq，k0 由 --recompute 重算覆盖）")
    if not reaction.get("outputs"):
        reasons.append("纯消耗型 pseudo 反应（无 outputs；内核支持空产物 ODE，审计白名单）")
    return reasons


# --------------------------------------------------------------------------- check

def check(entries: list[dict]) -> int:
    info = counts(entries)
    problems: list[str] = []
    total = info["total"]
    op_none = info["op_none"]
    unit_ops = info["unit_ops"]

    print("=== P2 legacy -> ODE migration check ===")
    print(f"files   : {info['files']}")
    print(f"reactions: {total} (op:none {len(op_none)}, unit operations {len(unit_ops)})")
    if total != EXPECTED_TOTAL:
        problems.append(f"expected {EXPECTED_TOTAL} reactions, found {total}")
    if len(op_none) != EXPECTED_OP_NONE:
        problems.append(f"expected {EXPECTED_OP_NONE} op:none reactions, found {len(op_none)}")
    if len(unit_ops) != EXPECTED_OP:
        problems.append(f"expected {EXPECTED_OP} unit operations, found {len(unit_ops)}")

    for entry in op_none:
        reaction = entry["reaction"]
        rid = reaction.get("id")
        where = f"{entry['path'].name}:{rid}"
        kinetics = reaction.get("kinetics")
        if not isinstance(kinetics, dict):
            problems.append(f"{where}: missing kinetics block (P2 requires solver=ode)")
            continue
        if str(kinetics.get("solver", "")).lower() != "ode":
            problems.append(f"{where}: solver is {kinetics.get('solver')!r}, expected 'ode'")
        order = kinetics.get("order")
        if not isinstance(order, int) or isinstance(order, bool) or not 1 <= order <= 8:
            problems.append(f"{where}: order must be an int 1..8 (got {order!r})")
        k0 = kinetics.get("rate_constant_per_s")
        if not isinstance(k0, (int, float)) or isinstance(k0, bool) or not math.isfinite(k0) or k0 <= 0:
            problems.append(f"{where}: rate_constant_per_s must be > 0 (got {k0!r})")
        ea = kinetics.get("activation_energy_kj_per_mol")
        if not isinstance(ea, (int, float)) or isinstance(ea, bool) or not math.isfinite(ea) or ea <= 0:
            problems.append(f"{where}: activation_energy_kj_per_mol must be > 0 (got {ea!r})")
        enthalpy = reaction.get("enthalpy_kj_per_mol")
        if enthalpy is not None and (not isinstance(enthalpy, (int, float))
                                     or isinstance(enthalpy, bool) or not math.isfinite(enthalpy)):
            problems.append(f"{where}: enthalpy_kj_per_mol must be a finite number (got {enthalpy!r})")
        orders = kinetics.get("orders")
        if orders is not None and not isinstance(orders, dict):
            problems.append(f"{where}: orders must be an object (got {type(orders).__name__})")
        if kinetics.get("reversible") is True:
            keq = kinetics.get("keq", kinetics.get("equilibrium_constant"))
            if not isinstance(keq, (int, float)) or isinstance(keq, bool) or not math.isfinite(keq) or keq <= 0:
                problems.append(f"{where}: reversible reaction needs a positive keq/equilibrium_constant")
        if reaction.get("id") in OBSOLETE_IDS:
            problems.append(f"{where}: obsolete reaction id must be removed by P2-A")

    ode = info["ode"]
    print(f"op:none solver=ode: {len(ode)}/{len(op_none)}")
    print(f"k0 basis: -ln(0.05) / (duration_ticks * {ODE_TICK_SECONDS}) "
          f"[OdeReactionAdapter.DT_SECONDS]; sample dur=200 -> "
          f"{target_rate_constant(200)} /s")
    print(f"provenance: migrated(full) {sum(1 for e in op_none if provenance(e['reaction']) == 'migrated')}, "
          f"solver-only {sum(1 for e in op_none if provenance(e['reaction']) == 'solver-only')}, "
          f"pre-existing ODE {sum(1 for e in op_none if provenance(e['reaction']) == 'preexisting')}")
    print(f"pseudo (op:none, no outputs, audit whitelist): "
          f"{', '.join(e['reaction'].get('id', '?') for e in info['pseudo']) or '-'}")

    # task-11: every declared catalyst carries explicit deactivation parameters
    catalyst_declared = 0
    catalyst_entries = 0
    for entry in entries:
        reaction = entry["reaction"]
        if "catalysts" not in reaction:
            continue
        catalyst_declared += 1
        for catalyst in reaction.get("catalysts") or []:
            catalyst_entries += 1
            missing_keys = [key for key in CATALYST_PARAMETER_KEYS if key not in catalyst]
            if missing_keys:
                problems.append(
                    f"{entry['path'].name}:{reaction.get('id')}:{catalyst.get('id')}: "
                    f"missing explicit catalyst parameter(s) {', '.join(missing_keys)}")
    print(f"catalysts: {catalyst_declared} reactions declare catalysts, "
          f"{catalyst_entries} entries with explicit deactivation "
          f"(rate {CATALYST_DEACTIVATION_RATE_PER_S}/s, acid {ACID_CATALYST_DEACTIVATION_RATE_PER_S}/s, "
          f"Ea {CATALYST_DEACTIVATION_EA_KJ:g} kJ/mol, order {CATALYST_RATE_ORDER})")

    # organic suite still runnable: every reaction id the headless organic test
    # looks up must exist and drive the ODE path.
    organic_ids = organic_suite_ids()
    registry = {e["reaction"].get("id"): e["reaction"] for e in entries}
    missing = [rid for rid in organic_ids if rid not in registry]
    legacy = [rid for rid in organic_ids if rid in registry and not is_ode(registry[rid])]
    obsolete_present = [rid for rid in OBSOLETE_IDS if rid in registry]
    print(f"organic suite ids: {len(organic_ids)} referenced, {len(organic_ids) - len(missing)} present, "
          f"{len(organic_ids) - len(legacy)} on the ODE path")
    if missing:
        problems.append(f"organic suite reactions missing from data: {', '.join(missing)}")
    for rid in legacy:
        problems.append(f"organic suite reaction {rid} is not solver=ode")
    for rid in obsolete_present:
        problems.append(f"obsolete reaction id {rid} still present in data")
    if not obsolete_present:
        print(f"obsolete ids removed: {', '.join(sorted(OBSOLETE_IDS))} absent")

    print("RESULT:", "OK" if not problems else f"FAIL ({len(problems)} problem(s))")
    for problem in problems:
        print("  -", problem)
    return 0 if not problems else 1


def organic_suite_ids() -> list[str]:
    """Reaction ids the organic headless suite looks up (parsed from the Java test)."""
    try:
        source = ORGANIC_SELF_TEST.read_text(encoding="utf-8")
    except OSError:
        return []
    ids = re.findall(r'new CaseSpec\(\s*"([a-z0-9_]+)"', source)
    return sorted(set(ids))


# --------------------------------------------------------------------------- write

def flush_documents(changed_documents: dict) -> list[str]:
    """Rewrites only documents whose content really changed (CRLF preserved)."""
    written = []
    for path, document in changed_documents.items():
        original = path.read_bytes()
        text = dump_document(document, crlf=b"\r\n" in original)
        encoded = text.encode("utf-8")
        if original != encoded:
            path.write_bytes(encoded)
            written.append(path.name)
    return written


def write(entries: list[dict]) -> int:
    info = counts(entries)
    migrated = 0
    skipped_ode = 0
    skipped_ops = 0
    changed_documents = {}
    for entry in entries:
        reaction = entry["reaction"]
        if reaction.get("op", "none") != "none":
            skipped_ops += 1
            continue
        if is_ode(reaction):
            skipped_ode += 1
            continue
        added = migrate_reaction(reaction)
        if added:
            migrated += 1
            changed_documents[entry["path"]] = entry["document"]

    written = flush_documents(changed_documents)

    print("=== P2 legacy -> ODE migration ===")
    print(f"scanned: {info['files']} files, {info['total']} reactions "
          f"(op:none {len(info['op_none'])}, unit operations {len(info['unit_ops'])})")
    print(f"  migrated          : {migrated}")
    print(f"  already ODE (skip): {skipped_ode}")
    print(f"  unit ops (skip)   : {skipped_ops}")
    print(f"  files rewritten   : {len(written)} ({', '.join(written) if written else 'none, already up to date'})")
    if migrated == 0:
        print("  nothing to do: migration is idempotent")
    return 0


# ----------------------------------------------------------------------- recompute

def recompute(entries: list[dict]) -> int:
    """P2-A2: recomputes every derived k0 with the corrected 0.5 s/tick basis.

    Targets the 105 reactions the first migration touched (op:none, solver=ode,
    not hand-authored: either exactly the migration keys or a legacy kinetics
    block that only got the solver flag).  Hand-authored ODE entries (they carry
    an ``orders`` map) keep their tune.
    """
    changed_documents = {}
    updated = 0
    skipped = 0
    for entry in entries:
        reaction = entry["reaction"]
        if reaction.get("op", "none") != "none" or not is_ode(reaction):
            continue
        origin = provenance(reaction)
        if origin == "preexisting":
            skipped += 1
            continue
        if origin == "unmigrated":
            continue
        kinetics = reaction["kinetics"]
        new_k0 = target_rate_constant(reaction.get("duration_ticks"))
        if kinetics.get("rate_constant_per_s") != new_k0:
            kinetics["rate_constant_per_s"] = new_k0
            updated += 1
            changed_documents[entry["path"]] = entry["document"]

    written = flush_documents(changed_documents)
    print("=== P2-A2 k0 recompute (0.5 s/engine tick) ===")
    print(f"  recomputed k0 : {updated}")
    print(f"  pre-existing ODE kept : {skipped}")
    print(f"  files rewritten : {len(written)} ({', '.join(written) if written else 'none, already up to date'})")
    if updated == 0:
        print("  nothing to do: recompute is idempotent")
    return 0


# ---------------------------------------------------------------------- catalysts

def apply_catalyst_parameters(entries: list[dict]) -> int:
    """Task-11: explicit catalyst deactivation for every declared catalyst.

    Writes ``deactivation_rate_per_s`` (1e-6, acids 2e-6),
    ``deactivation_energy_kj_per_mol`` (80) and ``rate_order`` (1) into every
    ``catalysts`` entry that does not declare them yet.
    """
    changed_documents = {}
    reactions = 0
    catalysts = 0
    added = 0
    for entry in entries:
        reaction = entry["reaction"]
        changed = False
        for catalyst in reaction.get("catalysts") or []:
            catalysts += 1
            missing = [key for key in CATALYST_PARAMETER_KEYS if key not in catalyst]
            if not missing:
                continue
            changed = True
            added += len(missing)
            if "deactivation_rate_per_s" in missing:
                catalyst["deactivation_rate_per_s"] = (
                    ACID_CATALYST_DEACTIVATION_RATE_PER_S
                    if catalyst.get("id") in ACID_CATALYSTS
                    else CATALYST_DEACTIVATION_RATE_PER_S)
            if "deactivation_energy_kj_per_mol" in missing:
                catalyst["deactivation_energy_kj_per_mol"] = CATALYST_DEACTIVATION_EA_KJ
            if "rate_order" in missing:
                catalyst["rate_order"] = CATALYST_RATE_ORDER
        if changed:
            reactions += 1
            changed_documents[entry["path"]] = entry["document"]

    written = flush_documents(changed_documents)
    print("=== catalyst deactivation parameters ===")
    print(f"  catalyst entries inspected : {catalysts}")
    print(f"  reactions updated : {reactions}, fields written : {added}")
    print(f"  files rewritten : {len(written)} ({', '.join(written) if written else 'none, already up to date'})")
    if reactions == 0:
        print("  nothing to do: every catalyst already declares its parameters")
    return 0


# -------------------------------------------------------------------------- report

def _fmt_number(value) -> str:
    if value is None:
        return "—"
    if isinstance(value, bool):
        return str(value)
    if isinstance(value, float):
        if value != 0 and (abs(value) < 1e-4 or abs(value) >= 1e6):
            return f"{value:.3e}"
        text = f"{value:.9f}".rstrip("0").rstrip(".")
        return text or "0"
    return str(value)


def report(entries: list[dict]) -> int:
    info = counts(entries)
    op_none = info["op_none"]
    migrated_rows = [e for e in op_none if provenance(e["reaction"]) != "preexisting"]
    preexisting_rows = [e for e in op_none if provenance(e["reaction"]) == "preexisting"]
    review_rows = [e for e in migrated_rows if review_reasons(e["reaction"])]
    catalyst_rows = [
        (entry, catalyst)
        for entry in entries
        for catalyst in (entry["reaction"].get("catalysts") or [])
    ]
    catalyst_reactions = len({id(entry["reaction"]) for entry, _ in catalyst_rows})
    catalyst_declared = sum(1 for entry in entries if "catalysts" in entry["reaction"])
    catalyst_entries = len(catalyst_rows)
    acid_catalyst_names = " / ".join(f"`{name}`" for name in sorted(ACID_CATALYSTS))

    lines = []
    lines.append("# P2 数据迁移报告：legacy duration → ODE kinetics")
    lines.append("")
    lines.append("生成工具：`tools/migrate_legacy_ode.py`（`--write/--recompute/--catalysts/--report`，"
                 "全部幂等，可重复生成）。")
    lines.append("数据目录：`src/main/resources/data/chemical/reactions/*.json`。")
    lines.append("")
    lines.append("P2-A2 变更：k0 时间基准由 0.05 修正为 **0.5 s/engine tick**（`--recompute` 覆盖 105 条）；"
                 "给 34 个催化剂条目写入显式失活参数；pseudo 反应保持 `solver=\"ode\"`、审计白名单。")
    lines.append("")
    lines.append("## 统计")
    lines.append("")
    lines.append(f"- 反应总数：**{info['total']}**（op:none {len(op_none)}，单元操作 op≠none {len(info['unit_ops'])}）")
    lines.append(f"- op:none 且 `solver=\"ode\"`：**{len(info['ode'])}/{len(op_none)}**")
    lines.append(f"- k0 时间基准：**{ODE_TICK_SECONDS:g} s/engine tick**（`OdeReactionAdapter.DT_SECONDS`）；"
                 f"`--recompute` 覆盖 **{len(migrated_rows)}** 条")
    lines.append(f"- 迁移前已 ODE、脚本跳过：**{len(preexisting_rows)}**")
    lines.append(f"- 单元操作跳过：**{len(info['unit_ops'])}**")
    lines.append(f"- pseudo（纯消耗型、无 outputs、审计白名单）：**{len(info['pseudo'])}**"
                 + (f"（{', '.join(e['reaction'].get('id', '?') for e in info['pseudo'])}）" if info['pseudo'] else ""))
    lines.append(f"- 催化剂显式失活参数：**{catalyst_entries}** 个催化剂条目 / "
                 f"**{catalyst_reactions}** 条反应（声明 `catalysts` 的反应 **{catalyst_declared}** 条）")
    lines.append(f"- 需人工复核：**{len(review_rows)}**")
    lines.append("")
    lines.append("## 迁移规则")
    lines.append("")
    lines.append("- `solver`：`\"ode\"`；")
    lines.append("- `order`：`min(3, 输入物种数)`，至少 1（已有值保留）；")
    lines.append(f"- `rate_constant_per_s`：`-ln(0.05) / (duration_ticks × {ODE_TICK_SECONDS:g})`"
                 f"（P2-A2 修正：内核每 engine tick 积分 {ODE_TICK_SECONDS:g} s，即 `OdeReactionAdapter.DT_SECONDS`；"
                 "95% 转化时间原来快 10 倍），"
                 f"`duration_ticks` 缺省 {DEFAULT_DURATION_TICKS}（`--recompute` 覆盖重算）；")
    lines.append("- `activation_energy_kj_per_mol` / `enthalpy_kj_per_mol`：按类别关键词表（已有值保留）；")
    lines.append("- 可逆反应保留数据里的 `reversible` / `keq`（`equilibrium_constant` 兼容）；")
    lines.append("- 催化剂显式失活：`deactivation_rate_per_s` 1e-6（酸催化 2e-6）、"
                 "`deactivation_energy_kj_per_mol` 80、`rate_order` 1；")
    lines.append("- 纯消耗型 pseudo 反应（`evaporate_water`/`dry_contents`）保持 `solver=\"ode\"`，"
                 "无 outputs，内核支持空产物 ODE，审计白名单；")
    lines.append("- `ester_hydrolysis_acid` 已删除：酸水解由可逆 `esterification` 的逆反应表达。")
    lines.append("")
    lines.append("类别关键词表（按 id / name_en / name_zh 顺序匹配，首个命中生效）：")
    lines.append("")
    lines.append("| 类别 | 关键词 | Ea (kJ/mol) | ΔH (kJ/mol) |")
    lines.append("| --- | --- | ---: | ---: |")
    for name, pattern, ea, dh in CLASS_TABLE:
        lines.append(f"| {name} | `{pattern}` | {_fmt_number(ea)} | {_fmt_number(dh)} |")
    lines.append(f"| default | （未命中） | {_fmt_number(DEFAULT_CLASS[2])} | {_fmt_number(DEFAULT_CLASS[3])} |")
    lines.append("")
    lines.append("人工复核判定：类别落 default；保留的既有 ΔH 与类表不同；"
                 "既有 kinetics 只补 solver；pseudo 反应无 outputs（纯消耗型）。")
    lines.append("")
    lines.append("## 催化剂失活参数（显式写入）")
    lines.append("")
    lines.append(f"共 **{catalyst_entries}** 个催化剂条目（**{catalyst_reactions}** 条反应；"
                 f"另有 {catalyst_declared - catalyst_reactions} 条反应只声明了空 `catalysts` 数组）。"
                 f"酸催化（{acid_catalyst_names}）用 "
                 f"{ACID_CATALYST_DEACTIVATION_RATE_PER_S:g} /s，其余 {CATALYST_DEACTIVATION_RATE_PER_S:g} /s；"
                 f"`deactivation_energy_kj_per_mol`={CATALYST_DEACTIVATION_EA_KJ:g}，"
                 f"`rate_order`={CATALYST_RATE_ORDER}。")
    lines.append("")
    lines.append("| 文件 | 反应 id | 催化剂 | deactivation_rate_per_s | "
                 "deactivation_energy_kj_per_mol | rate_order |")
    lines.append("| --- | --- | --- | ---: | ---: | ---: |")
    for entry, catalyst in catalyst_rows:
        lines.append(
            "| {file} | `{rid}` | `{cid}` | {rate} | {ea} | {order} |".format(
                file=entry["path"].name,
                rid=entry["reaction"].get("id", "?"),
                cid=catalyst.get("id", "?"),
                rate=_fmt_number(catalyst.get("deactivation_rate_per_s")),
                ea=_fmt_number(catalyst.get("deactivation_energy_kj_per_mol")),
                order=_fmt_number(catalyst.get("rate_order")),
            )
        )
    lines.append("")
    lines.append("## 逐条迁移结果（op:none，k0 按 0.5 s/engine tick 重算）")
    lines.append("")
    lines.append("| 文件 | id | 类别 | 旧 duration (ticks) | 新 k0 (1/s) | Ea (kJ/mol) | ΔH (kJ/mol) | 需人工复核 |")
    lines.append("| --- | --- | --- | ---: | ---: | ---: | ---: | --- |")
    for entry in migrated_rows:
        reaction = entry["reaction"]
        kinetics = reaction.get("kinetics", {})
        class_name, _, _ = classify(reaction)
        reasons = review_reasons(reaction)
        duration = reaction.get("duration_ticks", DEFAULT_DURATION_TICKS)
        lines.append(
            "| {file} | `{rid}` | {cls} | {duration} | {k0} | {ea} | {dh} | {review} |".format(
                file=entry["path"].name,
                rid=reaction.get("id", "?"),
                cls=class_name,
                duration=duration,
                k0=_fmt_number(kinetics.get("rate_constant_per_s")),
                ea=_fmt_number(kinetics.get("activation_energy_kj_per_mol")),
                dh=_fmt_number(reaction.get("enthalpy_kj_per_mol")),
                review="；".join(reasons) if reasons else "否",
            )
        )
    lines.append("")
    lines.append("## 附 A：迁移前已声明 `solver=\"ode\"`（脚本跳过，未改写）")
    lines.append("")
    lines.append("| 文件 | id | k0 (1/s) | Ea (kJ/mol) | ΔH (kJ/mol) |")
    lines.append("| --- | --- | ---: | ---: | ---: |")
    for entry in preexisting_rows:
        reaction = entry["reaction"]
        kinetics = reaction.get("kinetics", {})
        lines.append(
            "| {file} | `{rid}` | {k0} | {ea} | {dh} |".format(
                file=entry["path"].name,
                rid=reaction.get("id", "?"),
                k0=_fmt_number(kinetics.get("rate_constant_per_s")),
                ea=_fmt_number(kinetics.get("activation_energy_kj_per_mol")),
                dh=_fmt_number(reaction.get("enthalpy_kj_per_mol")),
            )
        )
    lines.append("")
    lines.append("## 附 B：单元操作（`op != none`，P2-A 不迁移）")
    lines.append("")
    lines.append("| 文件 | id | op |")
    lines.append("| --- | --- | --- |")
    for entry in info["unit_ops"]:
        reaction = entry["reaction"]
        lines.append(f"| {entry['path'].name} | `{reaction.get('id', '?')}` | `{reaction.get('op')}` |")
    lines.append("")

    REPORT_PATH.parent.mkdir(parents=True, exist_ok=True)
    REPORT_PATH.write_text("\n".join(lines), encoding="utf-8", newline="\n")
    print(f"report: {REPORT_PATH.relative_to(ROOT)} "
          f"({len(migrated_rows)} migrated, {len(review_rows)} needing review)")
    return 0


# ---------------------------------------------------------------------------- main

def main(argv: list[str] | None = None) -> int:
    _utf8_console()
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--check", action="store_true", help="verify every op:none reaction carries ODE kinetics")
    parser.add_argument("--write", action="store_true", help="add the missing kinetics in place")
    parser.add_argument("--recompute", action="store_true",
                        help="recompute the derived k0 with the 0.5 s/engine-tick basis (P2-A2)")
    parser.add_argument("--catalysts", action="store_true",
                        help="write explicit catalyst deactivation parameters where missing")
    parser.add_argument("--report", action="store_true", help=f"write {REPORT_PATH.relative_to(ROOT)}")
    args = parser.parse_args(argv)
    if not (args.check or args.write or args.recompute or args.catalysts or args.report):
        parser.print_help()
        return 0

    entries = scan()
    status = 0
    changed = False
    if args.write:
        status |= write(entries)
        entries = scan()
        changed = True
    if args.recompute:
        status |= recompute(entries)
        entries = scan()
        changed = True
    if args.catalysts:
        status |= apply_catalyst_parameters(entries)
        entries = scan()
        changed = True
    if args.report:
        if not changed:
            entries = scan()
        status |= report(entries)
    if args.check:
        status |= check(entries)
    return status


if __name__ == "__main__":
    sys.exit(main())
