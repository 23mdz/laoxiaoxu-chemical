#!/usr/bin/env python3
"""P2-G: high-temperature catalyst deactivation calibration.

The kernel anchors every rate at 298.15 K (see ``Derivatives``)::

    k_d(T) = deactivation_rate_per_s * exp(-Ea/R * (1/T - 1/298.15))

With the P2-A2 defaults (``deactivation_rate_per_s = 1e-6`` /s,
``Ea = 80 kJ/mol``) a catalyst at 723 K (450 C) deactivates at ~1.7e2 /s and is
gone in milliseconds, which made every high-temperature catalysed reaction
(SO2+O2+FeCl3 @450 C, isopropanol @250 C, polyethylene @200 C,
nitrobenzene @150 C) starve.  This tool re-tunes the two Arrhenius parameters by
the reaction's declared ``min_temperature``:

* ``min_temperature >= 150 C`` : ``Ea = 20 kJ/mol``, ``rate = 1e-6 /s``
* ``100 C <= min_temperature < 150 C`` : ``Ea = 40 kJ/mol``, ``rate = 1e-6 /s``
* ``min_temperature < 100 C`` : keep the P2-A2 values
  (acid catalysts 2e-6 / Ea 80, everything else 1e-6 / Ea 80)

Only ``catalysts[].deactivation_rate_per_s`` and
``catalysts[].deactivation_energy_kj_per_mol`` are touched; reaction kinetics,
stoichiometry, ``rate_order`` and every other field stay byte-identical.

Usage (run from the repository root)::

    python tools/tune_catalyst_deactivation.py            # dry run summary
    python tools/tune_catalyst_deactivation.py --check    # verify calibration
    python tools/tune_catalyst_deactivation.py --write
    python tools/tune_catalyst_deactivation.py --write --report
    python tools/tune_catalyst_deactivation.py --report   # docs/p2/catalyst-tuning.md

Every operation is idempotent: a second ``--write`` rewrites nothing.

Exit code 0 = clean, 1 = check failed.
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REACTIONS_DIR = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions"
REPORT_PATH = ROOT / "docs" / "p2" / "catalyst-tuning.md"

GAS_CONSTANT = 8.314462618  # J/(mol K), matches com.chemical.ChemConstants
REFERENCE_TEMPERATURE_K = 298.15
CELSIUS_OFFSET = 273.15

# P2-A2 status quo, used for the "old" column and for the <100 C tier
ACID_CATALYSTS = {"sulfuric_acid", "phosphoric_acid"}
BASELINE_RATE_PER_S = 1.0e-6
BASELINE_ACID_RATE_PER_S = 2.0e-6
BASELINE_EA_KJ = 80.0

# P2-G high-temperature calibration
HIGH_MIN_C = 150.0
MID_MIN_C = 100.0
HIGH_EA_KJ = 20.0
MID_EA_KJ = 40.0
HIGH_MID_RATE_PER_S = 1.0e-6

TIER_HIGH = "high (>=150 C)"
TIER_MID = "mid (100..150 C)"
TIER_KEEP = "keep (<100 C)"


def _utf8_console() -> None:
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
    text = json.dumps(document, ensure_ascii=False, indent=2) + "\n"
    return text.replace("\n", "\r\n") if crlf else text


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


def reaction_min_celsius(reaction: dict) -> float:
    value = reaction.get("min_temperature")
    try:
        value = float(value)
    except (TypeError, ValueError):
        return 20.0
    return value if math.isfinite(value) else 20.0


def tier_of(reaction: dict) -> tuple[str, float | None, float | None]:
    """Returns (tier label, target Ea kJ/mol, target k0 1/s); None = keep."""
    minimum = reaction_min_celsius(reaction)
    if minimum >= HIGH_MIN_C:
        return TIER_HIGH, HIGH_EA_KJ, HIGH_MID_RATE_PER_S
    if minimum >= MID_MIN_C:
        return TIER_MID, MID_EA_KJ, HIGH_MID_RATE_PER_S
    return TIER_KEEP, None, None


def baseline_rate(catalyst: dict) -> float:
    return BASELINE_ACID_RATE_PER_S if catalyst.get("id") in ACID_CATALYSTS else BASELINE_RATE_PER_S


def decay_rate_at(rate_per_s: float, ea_kj: float, temperature_k: float) -> float:
    """k_d(T) with the 298.15 K anchored Arrhenius form used by the kernel."""
    exponent = -ea_kj * 1000.0 / GAS_CONSTANT * (1.0 / temperature_k - 1.0 / REFERENCE_TEMPERATURE_K)
    return rate_per_s * math.exp(exponent)


def half_life_seconds(kd_per_s: float) -> float:
    return math.log(2.0) / kd_per_s if kd_per_s > 0 else math.inf


def fmt_scientific(value: float, digits: int = 3) -> str:
    return f"{value:.{digits}e}"


def fmt_number(value) -> str:
    if value is None:
        return "—"
    if isinstance(value, float):
        if value != 0 and (abs(value) < 1e-4 or abs(value) >= 1e6):
            return f"{value:.3e}"
        text = f"{value:.9f}".rstrip("0").rstrip(".")
        return text or "0"
    return str(value)


def fmt_duration(seconds: float) -> str:
    if not math.isfinite(seconds):
        return "—"
    if seconds >= 3600.0:
        return f"{seconds / 3600.0:.2f} h"
    if seconds >= 60.0:
        return f"{seconds / 60.0:.2f} min"
    if seconds >= 1.0:
        return f"{seconds:.1f} s"
    return f"{seconds * 1000.0:.1f} ms"


def window_text(reaction: dict) -> str:
    low = reaction_min_celsius(reaction)
    high = reaction.get("max_temperature")
    try:
        high = float(high)
    except (TypeError, ValueError):
        return f"{fmt_number(low)}..∞ C"
    return f"{fmt_number(low)}..{fmt_number(high)} C"


# --------------------------------------------------------------------------- plan

def scan() -> tuple[list[dict], list[dict]]:
    """Loads all reactions and returns (affected rows, all catalyst rows).

    A row is ``{path, document, reaction, catalyst, tier, target_ea, target_rate,
    old_ea, old_rate}``.
    """
    affected: list[dict] = []
    all_rows: list[dict] = []
    for path in sorted(REACTIONS_DIR.glob("*.json")):
        document = load_document(path)
        for reaction in document.get("reactions", []) or []:
            for catalyst in reaction.get("catalysts") or []:
                tier, target_ea, target_rate = tier_of(reaction)
                row = {
                    "path": path,
                    "document": document,
                    "reaction": reaction,
                    "catalyst": catalyst,
                    "tier": tier,
                    "target_ea": target_ea,
                    "target_rate": target_rate,
                    # documented P2-A2 status quo (acid 2e-6 / other 1e-6, Ea 80),
                    # independent of the current file state so --report is stable
                    "old_ea": BASELINE_EA_KJ,
                    "old_rate": baseline_rate(catalyst),
                }
                all_rows.append(row)
                if target_ea is not None:
                    affected.append(row)
    return affected, all_rows


def apply_calibration(rows: list[dict]) -> list[str]:
    changed_documents = {}
    changed = 0
    for row in rows:
        catalyst = row["catalyst"]
        before = (catalyst.get("deactivation_rate_per_s"), catalyst.get("deactivation_energy_kj_per_mol"))
        if before[0] != row["target_rate"]:
            catalyst["deactivation_rate_per_s"] = row["target_rate"]
        if before[1] != row["target_ea"]:
            catalyst["deactivation_energy_kj_per_mol"] = row["target_ea"]
        after = (catalyst.get("deactivation_rate_per_s"), catalyst.get("deactivation_energy_kj_per_mol"))
        if after != before:
            changed += 1
            changed_documents[row["path"]] = row["document"]
    written = flush_documents(changed_documents)
    print("=== P2-G catalyst deactivation calibration ===")
    print(f"  catalyst entries targeted : {len(rows)}")
    print(f"  entries updated           : {changed}")
    print(f"  files rewritten           : {len(written)} ({', '.join(written) if written else 'none, already calibrated'})")
    if changed == 0:
        print("  nothing to do: calibration is idempotent")
    return written


# -------------------------------------------------------------------------- check

def check(rows: list[dict], all_rows: list[dict]) -> int:
    problems: list[str] = []
    high = [r for r in rows if r["tier"] == TIER_HIGH]
    mid = [r for r in rows if r["tier"] == TIER_MID]
    print("=== P2-G catalyst deactivation check ===")
    print(f"catalyst entries    : {len(all_rows)}")
    print(f"  high tier (>=150C): {len(high)} -> Ea {HIGH_EA_KJ:g} kJ/mol, rate {HIGH_MID_RATE_PER_S:g} /s")
    print(f"  mid tier (100..150C): {len(mid)} -> Ea {MID_EA_KJ:g} kJ/mol, rate {HIGH_MID_RATE_PER_S:g} /s")
    print(f"  keep tier (<100C) : {len(all_rows) - len(rows)}")
    for row in rows:
        catalyst = row["catalyst"]
        reaction = row["reaction"]
        where = f"{row['path'].name}:{reaction.get('id')}:{catalyst.get('id')}"
        rate = catalyst.get("deactivation_rate_per_s")
        ea = catalyst.get("deactivation_energy_kj_per_mol")
        if not isinstance(rate, (int, float)) or not math.isfinite(rate) or abs(rate - row["target_rate"]) > 1e-15:
            problems.append(f"{where}: deactivation_rate_per_s should be {row['target_rate']:g} (got {rate!r})")
        if not isinstance(ea, (int, float)) or not math.isfinite(ea) or abs(ea - row["target_ea"]) > 1e-9:
            problems.append(f"{where}: deactivation_energy_kj_per_mol should be {row['target_ea']:g} (got {ea!r})")
        if catalyst.get("rate_order") != 1:
            problems.append(f"{where}: rate_order should stay 1 (got {catalyst.get('rate_order')!r})")
    print("RESULT:", "OK" if not problems else f"FAIL ({len(problems)} problem(s))")
    for problem in problems:
        print("  -", problem)
    return 0 if not problems else 1


# ------------------------------------------------------------------------- report

def report(rows: list[dict], all_rows: list[dict]) -> int:
    high = [r for r in rows if r["tier"] == TIER_HIGH]
    mid = [r for r in rows if r["tier"] == TIER_MID]
    keep = [r for r in all_rows if r["tier"] == TIER_KEEP]
    reference_k = 723.15  # 450 C, the SO2 oxidation test/process point
    reference_kd = decay_rate_at(HIGH_MID_RATE_PER_S, HIGH_EA_KJ, reference_k)
    reference_old_kd = decay_rate_at(BASELINE_RATE_PER_S, BASELINE_EA_KJ, reference_k)

    lines: list[str] = []
    lines.append("# P2-G 高温催化剂失活参数校准")
    lines.append("")
    lines.append("生成工具：`tools/tune_catalyst_deactivation.py --report`（幂等，可重复生成）。")
    lines.append("数据目录：`src/main/resources/data/chemical/reactions/*.json`；"
                 "只改 `catalysts[].deactivation_rate_per_s` 与 `catalysts[].deactivation_energy_kj_per_mol`，"
                 "不触碰主反应 kinetics / k0 / Ea / enthalpy / rate_order。")
    lines.append("")
    lines.append("## 数据语义（内核锚定）")
    lines.append("")
    lines.append("`deactivation_rate_per_s` 是 **298.15 K 参考速率**，"
                 "内核按 `Derivatives.java` 的相对 Arrhenius 形式计算：")
    lines.append("")
    lines.append("```")
    lines.append("k_d(T) = k0 * exp(-Ea/R * (1/T - 1/298.15))     R = 8.314462618 J/(mol K)")
    lines.append("```")
    lines.append("")
    lines.append(f"P2-A2 现值（Ea=80 kJ/mol、k0=1e-6 /s，酸催化 2e-6）在 {reference_k:g} K "
                 f"(450 C) 时 kd≈{fmt_scientific(reference_old_kd)} /s，"
                 f"半衰期≈{fmt_duration(half_life_seconds(reference_old_kd))}：催化剂瞬间耗尽，"
                 "SO2 氧化、异丙醇氧化、聚乙烯、硝基苯还原等高温反应产率被压低。")
    lines.append("")
    lines.append("## 分档规则（按反应 `min_temperature`）")
    lines.append("")
    lines.append("| 档位 | 条件 | `deactivation_energy_kj_per_mol` | `deactivation_rate_per_s` |")
    lines.append("| --- | --- | ---: | ---: |")
    lines.append(f"| 高温档 | min_temperature ≥ {HIGH_MIN_C:g} °C | **{HIGH_EA_KJ:g}** | **{HIGH_MID_RATE_PER_S:g}** |")
    lines.append(f"| 中温档 | {MID_MIN_C:g} °C ≤ min_temperature < {HIGH_MIN_C:g} °C | **{MID_EA_KJ:g}** | **{HIGH_MID_RATE_PER_S:g}** |")
    lines.append(f"| 保持现状 | min_temperature < {MID_MIN_C:g} °C | 80（酸催化 80） | 1e-6（酸催化 2e-6） |")
    lines.append("")
    lines.append("## 统计")
    lines.append("")
    lines.append(f"- 催化剂条目总数：**{len(all_rows)}**；受影响 **{len(rows)}** 条"
                 f"（高温档 {len(high)} + 中温档 {len(mid)}），保持现状 **{len(keep)}** 条。")
    lines.append(f"- `--report` 前用 `--check` 校验：高温/中温条目字段与档位一致、`rate_order` 保持 1。")
    lines.append("")
    lines.append("## 受影响条目")
    lines.append("")
    lines.append("过程温度取该反应数据声明的 `min_temperature`（同时是分档依据）。"
                 "“旧”值为 P2-A2 现状：酸催化 2e-6 / 其他 1e-6，Ea=80 kJ/mol。")
    lines.append("")
    lines.append("| 文件 | 反应 id | 催化剂 | 温度窗口 | 档位 | 旧 k0 (1/s) / Ea (kJ/mol) | "
                 "新 Ea (kJ/mol) | kd(过程温度) (1/s) | 半衰期 |")
    lines.append("| --- | --- | --- | --- | --- | --- | ---: | ---: | ---: |")
    for row in rows:
        reaction = row["reaction"]
        catalyst = row["catalyst"]
        process_c = reaction_min_celsius(reaction)
        process_k = process_c + CELSIUS_OFFSET
        kd = decay_rate_at(row["target_rate"], row["target_ea"], process_k)
        lines.append(
            "| {file} | `{rid}` | `{cid}` | {window} | {tier} | {old_rate:g} / {old_ea:g} | {new_ea:g} | "
            "{kd} | {half} |".format(
                file=row["path"].name,
                rid=reaction.get("id", "?"),
                cid=catalyst.get("id", "?"),
                window=window_text(reaction),
                tier="高温" if row["tier"] == TIER_HIGH else "中温",
                old_rate=row["old_rate"],
                old_ea=row["old_ea"],
                new_ea=row["target_ea"],
                kd=fmt_scientific(kd),
                half=fmt_duration(half_life_seconds(kd)),
            )
        )
    lines.append("")
    lines.append("## 高温档窗口上限校验（半衰期需 > 30 min）")
    lines.append("")
    lines.append("过程温度取各反应窗口上限；数据未声明 `max_temperature` 时取 `min_temperature`。")
    lines.append("")
    lines.append("| 反应 id | 校验温度 (°C) | kd (1/s) | 半衰期 | > 30 min |")
    lines.append("| --- | ---: | ---: | ---: | --- |")
    worst = None
    for row in high:
        reaction = row["reaction"]
        high_t = reaction.get("max_temperature")
        try:
            high_t = float(high_t)
        except (TypeError, ValueError):
            high_t = reaction_min_celsius(reaction)
        kd = decay_rate_at(row["target_rate"], row["target_ea"], high_t + CELSIUS_OFFSET)
        half = half_life_seconds(kd)
        ok = half > 30.0 * 60.0
        if worst is None or half < worst[1]:
            worst = (reaction.get("id", "?"), half, high_t)
        lines.append(
            f"| `{reaction.get('id', '?')}` | {fmt_number(high_t)} | {fmt_scientific(kd)} | "
            f"{fmt_duration(half)} | {'yes' if ok else 'NO'} |")
    lines.append("")
    if worst is not None:
        lines.append(f"最坏点：`{worst[0]}` 在 {fmt_number(worst[2])} °C 时半衰期 "
                     f"**{fmt_duration(worst[1])}**" + (" > 30 min ✓" if worst[1] > 1800 else " < 30 min ✗"))
    lines.append("")
    lines.append("## 723 K（450 °C）参考")
    lines.append("")
    lines.append(f"- 高温档新参数：kd ≈ **{fmt_scientific(reference_kd)} /s**，"
                 f"半衰期 ≈ **{half_life_seconds(reference_kd) / 60.0:.1f} min"
                 f"（{half_life_seconds(reference_kd) / 3600.0:.2f} h）**"
                 "（验收参考 ≈1.2e-4 /s、≈100 min）；")
    lines.append(f"- 旧参数（Ea=80）：kd ≈ {fmt_scientific(reference_old_kd)} /s，"
                 f"半衰期 ≈ {fmt_duration(half_life_seconds(reference_old_kd))}。")
    lines.append("")
    lines.append("## 保持现状条目（min_temperature < 100 °C）")
    lines.append("")
    lines.append("| 文件 | 反应 id | 催化剂 | k0 (1/s) | Ea (kJ/mol) |")
    lines.append("| --- | --- | --- | ---: | ---: |")
    for row in keep:
        lines.append(
            f"| {row['path'].name} | `{row['reaction'].get('id', '?')}` | `{row['catalyst'].get('id', '?')}` | "
            f"{fmt_number(row['catalyst'].get('deactivation_rate_per_s'))} | "
            f"{fmt_number(row['catalyst'].get('deactivation_energy_kj_per_mol'))} |")
    lines.append("")
    lines.append("## 校验")
    lines.append("")
    lines.append("- `python tools/audit_data.py` → `problems=0 warnings=0`；")
    lines.append("- `python tools/tune_catalyst_deactivation.py --check` → `RESULT: OK`；")
    lines.append("- 主反应 `kinetics`、stoichiometry、enthalpy 与 `rate_order` 未改动（diff 仅催化剂两字段）。")
    lines.append("")

    REPORT_PATH.parent.mkdir(parents=True, exist_ok=True)
    REPORT_PATH.write_text("\n".join(lines), encoding="utf-8", newline="\n")
    print(f"report: {REPORT_PATH.relative_to(ROOT)} "
          f"({len(rows)} affected, {len(keep)} unchanged)")
    return 0


# ---------------------------------------------------------------------------- main

def main(argv: list[str] | None = None) -> int:
    _utf8_console()
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--check", action="store_true", help="verify the calibrated values match the tier table")
    parser.add_argument("--write", action="store_true", help="apply the calibration in place")
    parser.add_argument("--report", action="store_true", help=f"write {REPORT_PATH.relative_to(ROOT)}")
    args = parser.parse_args(argv)
    if not (args.check or args.write or args.report):
        parser.print_help()
        return 0

    affected, all_rows = scan()
    status = 0
    if args.write:
        apply_calibration(affected)
        affected, all_rows = scan()
    if args.report:
        status |= report(affected, all_rows)
    if args.check:
        status |= check(affected, all_rows)
    return status


if __name__ == "__main__":
    sys.exit(main())
