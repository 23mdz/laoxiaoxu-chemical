"""Audits all Chemical data files.

Checks that every substance id referenced by reactions, azeotropes,
passivation rules and solubility data actually exists, that every reaction is
complete enough to run, that every stoichiometric reaction carries P2 ODE
kinetics (``solver = "ode"`` plus the required rate fields), that catalysts
declare sane deactivation parameters, that only the two pure-consumption pseudo
reactions omit ``outputs``, that all JSON files parse, and that stoichiometric
reactions conserve every element.

The legacy one-shot fields (duration-only settlement, side products, thermal
windows, serial steps, ...) are no longer modelled or validated: the engine
rejects any ``op == "none"`` entry without ``solver = "ode"``.

Exit code 0 = clean, 1 = problems found.
"""

import json
import math
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "src" / "main" / "resources" / "data" / "chemical"

# pseudo reactions whose "unbalanced" shape is intentional
BALANCE_WHITELIST = {"evaporate_water", "dry_contents"}
# pure-consumption pseudo reactions: solver=ode, deliberately no outputs
PSEUDO_OUTPUT_WHITELIST = {"evaporate_water", "dry_contents"}

ELEMENT_RE = re.compile(r"([A-Z][a-z]?)(\d*)")

problems = []
warnings = []


def load_json(path: Path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        problems.append(f"bad json: {path.name}: {exc}")
        return None


def parse_formula(formula: str) -> dict:
    if not formula:
        return {}
    counts = {}
    # expand the first group of parentheses (enough for this data set)
    while "(" in formula:
        m = re.search(r"\(([^()]*)\)(\d*)", formula)
        if not m:
            break
        inner, mult = m.group(1), int(m.group(2) or 1)
        expanded = "".join(f"{e}{n * mult}" for e, n in
                           ((a, int(b or 1)) for a, b in ELEMENT_RE.findall(inner)))
        formula = formula[:m.start()] + expanded + formula[m.end():]
    for e, n in ELEMENT_RE.findall(formula):
        counts[e] = counts.get(e, 0) + int(n or 1)
    return counts


def atom_totals(amounts, substances, field):
    total = {}
    for a in amounts:
        sub = substances.get(a.get("id"))
        if not sub or not sub.get("formula"):
            continue
        molar = float(sub.get("molar_mass") or 0)
        if molar <= 0:
            continue
        moles = float(a.get("grams", 0)) / molar
        for e, n in parse_formula(sub["formula"]).items():
            total[e] = total.get(e, 0.0) + n * moles
    return total


def check_balance(fname, r, substances):
    if r.get("op", "none") != "none":
        return
    if r.get("id") in BALANCE_WHITELIST:
        return
    left = atom_totals(r.get("inputs", []), substances, "input")
    right = atom_totals(r.get("outputs", []), substances, "output")
    if not left or not right:
        return
    scale = max(sum(left.values()), sum(right.values()), 1e-9)
    worst = max((abs(left.get(k, 0.0) - right.get(k, 0.0)) for k in set(left) | set(right)), default=0.0)
    if worst / scale > 0.05:
        warnings.append(
            f"{fname}:{r['id']}: atoms not conserved ({worst / scale:.0%}, worst element)")


def finite_number(value) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)


def check_kinetics(fname, r, substances):
    """P2: every stoichiometric reaction must run on the ODE path with real rates."""
    if r.get("op", "none") != "none":
        return
    rid = r.get("id")
    where = f"{fname}:{rid}:kinetics"
    if not r.get("outputs") and rid not in PSEUDO_OUTPUT_WHITELIST:
        problems.append(
            f"{fname}:{rid}: no outputs (only the pure-consumption pseudo reactions "
            f"{', '.join(sorted(PSEUDO_OUTPUT_WHITELIST))} may omit them)")
    kinetics = r.get("kinetics")
    if not isinstance(kinetics, dict):
        problems.append(f"{where}: missing kinetics (P2 requires solver=ode)")
        return
    if str(kinetics.get("solver", "")).lower() != "ode":
        problems.append(
            f"{where}: solver must be 'ode' (got {kinetics.get('solver')!r}); "
            "the legacy duration-only path was removed in P2")
    k0 = kinetics.get("rate_constant_per_s")
    if not finite_number(k0) or k0 <= 0:
        problems.append(f"{where}: rate_constant_per_s must be a finite number > 0 (got {k0!r})")
    ea = kinetics.get("activation_energy_kj_per_mol")
    if not finite_number(ea) or ea <= 0:
        problems.append(f"{where}: activation_energy_kj_per_mol must be a finite number > 0 (got {ea!r})")
    orders = kinetics.get("orders")
    if orders is not None:
        if not isinstance(orders, dict):
            problems.append(f"{where}: orders must be an object (got {type(orders).__name__})")
        else:
            for sid, exponent in orders.items():
                if sid not in substances:
                    problems.append(f"{where}:orders: unknown substance '{sid}'")
                if not isinstance(exponent, int) or isinstance(exponent, bool) or exponent < 0:
                    problems.append(f"{where}:orders:{sid}: exponent must be an int >= 0 (got {exponent!r})")
    if kinetics.get("reversible") is True:
        keq = kinetics.get("keq", kinetics.get("equilibrium_constant"))
        if not finite_number(keq) or keq <= 0:
            problems.append(f"{where}: reversible reaction needs a positive keq/equilibrium_constant (got {keq!r})")
    # enthalpy is a reaction-level field the ODE adapter reads; negative (exothermic) is fine
    if "enthalpy_kj_per_mol" in kinetics and "enthalpy_kj_per_mol" not in r:
        problems.append(f"{where}: enthalpy_kj_per_mol must be declared at the reaction level")
    for holder in (r, kinetics):
        if "enthalpy_kj_per_mol" in holder and not finite_number(holder["enthalpy_kj_per_mol"]):
            problems.append(
                f"{where}: enthalpy_kj_per_mol must be a finite number "
                f"(got {holder['enthalpy_kj_per_mol']!r}); negative is allowed")


def check_catalysts(fname, r):
    """P2: optional explicit catalyst deactivation parameters must be sane."""
    catalysts = r.get("catalysts")
    if not catalysts:
        return
    rid = r.get("id")
    for index, catalyst in enumerate(catalysts):
        if not isinstance(catalyst, dict):
            continue
        cid = catalyst.get("id", f"#{index}")
        where = f"{fname}:{rid}:catalysts:{cid}"
        if "deactivation_rate_per_s" in catalyst:
            rate = catalyst["deactivation_rate_per_s"]
            if not finite_number(rate) or rate < 0:
                problems.append(
                    f"{where}: deactivation_rate_per_s must be a finite number >= 0 (got {rate!r})")
        if "deactivation_energy_kj_per_mol" in catalyst:
            ea = catalyst["deactivation_energy_kj_per_mol"]
            if not finite_number(ea) or ea < 0:
                problems.append(
                    f"{where}: deactivation_energy_kj_per_mol must be a finite number >= 0 (got {ea!r})")
        if "rate_order" in catalyst:
            order = catalyst["rate_order"]
            if not isinstance(order, int) or isinstance(order, bool) or order < 1:
                problems.append(f"{where}: rate_order must be an int >= 1 (got {order!r})")


def main() -> int:
    substances = {}
    for f in sorted((DATA / "substances").glob("*.json")):
        doc = load_json(f)
        if isinstance(doc, dict):
            items = doc.get("substances", [])
        elif isinstance(doc, list):
            items = doc
        else:
            continue
        for s in items:
            if isinstance(s, dict) and s.get("id"):
                substances[s["id"]] = s
    if not substances:
        problems.append("no substances loaded")
        return 1

    def need(ids, where):
        for i in ids:
            if i and i not in substances:
                problems.append(f"{where}: unknown substance '{i}'")

    reactions = 0
    for f in sorted(DATA.glob("reactions/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for r in doc.get("reactions", []):
            reactions += 1
            for key in ("inputs", "catalysts", "outputs"):
                for a in r.get(key, []):
                    need([a.get("id")], f"{f.name}:{r.get('id')}:{key}")
            if r.get("op", "none") not in ("none", "filter", "extract", "distill", "recrystallize", "dissolve", "cool_crystallize", "refine"):
                problems.append(f"{f.name}:{r.get('id')}: unknown op '{r.get('op')}'")
            if r.get("op", "none") == "none" and not r.get("inputs") and not r.get("outputs"):
                problems.append(f"{f.name}:{r.get('id')}: empty stoichiometric reaction")
            check_kinetics(f.name, r, substances)
            check_catalysts(f.name, r)
            check_balance(f.name, r, substances)

    for f in sorted(DATA.glob("azeotropes/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for a in doc.get("azeotropes", []):
            need([a.get("substance")], f"{f.name}:azeotrope")
            if not 0 < a.get("fraction", 0) < 1:
                problems.append(f"{f.name}: azeotrope fraction out of range: {a}")

    for f in sorted(DATA.glob("passivation/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for a in doc.get("passivation", []):
            need([a.get("metal"), a.get("acid")], f"{f.name}:passivation")

    for f in sorted(DATA.glob("solubility/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for a in doc.get("solubility", []):
            need([a.get("substance")], f"{f.name}:solubility")

    for f in sorted(DATA.glob("thermo/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for a in doc.get("thermo", []):
            need([a.get("substance")], f"{f.name}:thermo")

    for f in sorted(DATA.glob("acidity/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for a in doc.get("acidity", []):
            need([a.get("substance")], f"{f.name}:acidity")

    for f in sorted(DATA.glob("activity/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for a in doc.get("series", []):
            need([a.get("metal")], f"{f.name}:activity")

    insoluble = set()
    for f in sorted(DATA.glob("rules/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        for rule in doc.get("rules", []):
            need([rule.get("substance")], f"{f.name}:rule")
            if rule.get("solubility") == "insoluble":
                insoluble.add(rule.get("substance"))

    # every substance flagged as a precipitate must be declared insoluble
    for sid, sub in substances.items():
        if "precipitate" in sub.get("flags", []) and sid not in insoluble:
            problems.append(f"substances:{sid}: flagged precipitate but missing an insoluble rule")

    for f in sorted(DATA.glob("recipes/*.json")):
        load_json(f)

    print(f"substances={len(substances)} reactions={reactions} problems={len(problems)} warnings={len(warnings)}")
    for p in problems[:40]:
        print("  -", p)
    for w in warnings[:20]:
        print("  ~", w)
    return 0 if not problems and not warnings else 1


if __name__ == "__main__":
    sys.exit(main())
