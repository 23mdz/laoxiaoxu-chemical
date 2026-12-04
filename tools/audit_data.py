"""Audits all Chemical data files.

Checks that every substance id referenced by reactions, azeotropes,
passivation rules and solubility data actually exists, that every reaction is
complete enough to run, that every stoichiometric reaction carries P2 ODE
kinetics (``solver = "ode"`` plus the required rate fields), that catalysts
declare sane deactivation parameters, that only the two pure-consumption pseudo
reactions omit ``outputs``, that all JSON files parse, and that stoichiometric
reactions conserve mass, every element and formal charge.

P3 species checks: the optional ``functional_groups``, ``structure``
(atoms/bonds) and ``properties`` fields are validated when present; old
substance entries without them still load.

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

# Conservation tolerances mirror core/species/impl/ConservationValidator: the
# data stores amounts rounded to 1-2 decimals, so a small relative deviation is
# expected; anything above these thresholds is a real imbalance and a problem.
MASS_RELATIVE_TOLERANCE = 0.02
ELEMENT_RELATIVE_TOLERANCE = 0.02
CHARGE_RELATIVE_TOLERANCE = 1e-9

ELEMENT_RE = re.compile(r"([A-Z][a-z]?)(\d*)")
STATE_ANNOTATION_RE = re.compile(r"\((?:aq|s|l|g|solid|liquid|gas|aqueous)\)", re.IGNORECASE)

problems = []
warnings = []


def load_json(path: Path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        problems.append(f"bad json: {path.name}: {exc}")
        return None


def parse_formula(formula: str) -> dict:
    """Element counts for a formula; "(aq)"/"(l)"/... state tags are ignored."""
    if not formula:
        return {}
    formula = STATE_ANNOTATION_RE.sub("", formula.replace("·", ".").replace("*", "."))
    main, _, hydrate = formula.partition(".")
    counts = _parse_formula_part(main)
    if hydrate:
        m = re.match(r"(\d+)(.*)$", hydrate)
        multiplier = int(m.group(1)) if m else 1
        rest = m.group(2) if m else hydrate
        for element, count in _parse_formula_part(rest).items():
            counts[element] = counts.get(element, 0) + count * multiplier
    return counts


def _parse_formula_part(formula: str) -> dict:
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


def moles_of(amounts, substances):
    """(substance, moles) pairs for the amount entries of one reaction side."""
    out = []
    for a in amounts:
        sub = substances.get(a.get("id"))
        if not sub or not sub.get("formula"):
            continue
        molar = float(sub.get("molar_mass") or 0)
        if molar <= 0:
            continue
        out.append((sub, float(a.get("grams", 0)) / molar))
    return out


def atom_totals(pairs):
    total = {}
    for sub, moles in pairs:
        for e, n in parse_formula(sub["formula"]).items():
            total[e] = total.get(e, 0.0) + n * moles
    return total


def substance_charge(sub) -> int:
    """Total formal charge declared by the optional structure (0 when absent)."""
    structure = sub.get("structure")
    if not isinstance(structure, dict):
        return 0
    atoms = structure.get("atoms")
    if not isinstance(atoms, list):
        return 0
    total = 0
    for atom in atoms:
        if isinstance(atom, dict):
            charge = atom.get("formal_charge", 0)
            if isinstance(charge, int) and not isinstance(charge, bool):
                total += charge
    return total


def check_balance(fname, r, substances):
    """Mass, element and (structure-declared) charge conservation."""
    if r.get("op", "none") != "none":
        return
    rid = r.get("id")
    if rid in BALANCE_WHITELIST:
        return
    inputs = r.get("inputs", [])
    outputs = r.get("outputs", [])
    left = moles_of(inputs, substances)
    right = moles_of(outputs, substances)
    if not left or not right:
        return

    left_mass = sum(float(a.get("grams", 0)) for a in inputs)
    right_mass = sum(float(a.get("grams", 0)) for a in outputs)
    mass_scale = max(left_mass, right_mass, 1e-12)
    mass_off = abs(left_mass - right_mass) / mass_scale
    if mass_off > MASS_RELATIVE_TOLERANCE:
        problems.append(
            f"{fname}:{rid}: mass not conserved ({left_mass:.6g} g in, "
            f"{right_mass:.6g} g out, {mass_off:.1%} off)")

    left_atoms = atom_totals(left)
    right_atoms = atom_totals(right)
    for element in sorted(set(left_atoms) | set(right_atoms)):
        l = left_atoms.get(element, 0.0)
        rr = right_atoms.get(element, 0.0)
        scale = max(l, rr, 1e-12)
        if abs(l - rr) / scale > ELEMENT_RELATIVE_TOLERANCE:
            problems.append(
                f"{fname}:{rid}: element {element} not conserved ({l:.9g} vs {rr:.9g} mol, "
                f"{abs(l - rr) / scale:.1%} off)")

    left_charge = sum(moles * substance_charge(sub) for sub, moles in left)
    right_charge = sum(moles * substance_charge(sub) for sub, moles in right)
    total_moles = sum(moles for _, moles in left) + sum(moles for _, moles in right)
    if abs(left_charge - right_charge) > CHARGE_RELATIVE_TOLERANCE * max(total_moles, 1.0):
        problems.append(
            f"{fname}:{rid}: charge not conserved ({left_charge:.9g} vs {right_charge:.9g} mol e-)")


def check_substance_schema(fname, sub):
    """P3 optional substance fields: validated when present, ignored when absent."""
    sid = sub.get("id", "?")
    where = f"{fname}:substances:{sid}"
    formula = sub.get("formula")
    if not isinstance(formula, str) or not formula.strip():
        problems.append(f"{where}: missing formula")
        return
    composition = parse_formula(formula)

    groups = sub.get("functional_groups")
    if groups is not None:
        if not isinstance(groups, list):
            problems.append(f"{where}:functional_groups: must be an array")
        else:
            for i, group in enumerate(groups):
                if not isinstance(group, str) or not group.strip():
                    problems.append(f"{where}:functional_groups[{i}]: must be a non-empty string")
                elif group != group.strip().lower():
                    problems.append(
                        f"{where}:functional_groups[{i}]: must be trimmed lower-case ({group!r})")

    structure = sub.get("structure")
    if structure is not None:
        if not isinstance(structure, dict):
            problems.append(f"{where}:structure: must be an object")
        else:
            atoms = structure.get("atoms")
            if not isinstance(atoms, list) or not atoms:
                problems.append(f"{where}:structure.atoms: must be a non-empty array")
                atoms = []
            else:
                counts = {}
                for i, atom in enumerate(atoms):
                    if not isinstance(atom, dict):
                        problems.append(f"{where}:structure.atoms[{i}]: must be an object")
                        continue
                    element = atom.get("element")
                    if not isinstance(element, str) or not element.strip():
                        problems.append(f"{where}:structure.atoms[{i}]: element must be a non-empty string")
                    else:
                        counts[element] = counts.get(element, 0) + 1
                    charge = atom.get("formal_charge", 0)
                    if not isinstance(charge, int) or isinstance(charge, bool):
                        problems.append(
                            f"{where}:structure.atoms[{i}]: formal_charge must be an integer")
                if counts and counts != composition:
                    problems.append(
                        f"{where}:structure atoms {counts} do not match formula "
                        f"'{formula}' {composition}")
            bonds = structure.get("bonds")
            if bonds is not None:
                if not isinstance(bonds, list):
                    problems.append(f"{where}:structure.bonds: must be an array")
                    bonds = []
                seen = set()
                for i, bond in enumerate(bonds):
                    if not isinstance(bond, dict):
                        problems.append(f"{where}:structure.bonds[{i}]: must be an object")
                        continue
                    first = bond.get("first")
                    second = bond.get("second")
                    order = bond.get("order")
                    if not all(isinstance(v, int) and not isinstance(v, bool)
                               for v in (first, second, order)):
                        problems.append(
                            f"{where}:structure.bonds[{i}]: first/second/order must be integers")
                        continue
                    if first < 0 or second < 0 or first == second:
                        problems.append(f"{where}:structure.bonds[{i}]: bad endpoints {first}-{second}")
                    elif atoms and (first >= len(atoms) or second >= len(atoms)):
                        problems.append(
                            f"{where}:structure.bonds[{i}]: endpoint outside {len(atoms)} atoms")
                    if order < 1 or order > 3:
                        problems.append(f"{where}:structure.bonds[{i}]: order must be 1..3 (got {order})")
                    key = (min(first, second), max(first, second))
                    if key in seen:
                        problems.append(f"{where}:structure.bonds[{i}]: duplicate bond {first}-{second}")
                    seen.add(key)

    properties = sub.get("properties")
    if properties is not None:
        if not isinstance(properties, list):
            problems.append(f"{where}:properties: must be an array")
        else:
            names = set()
            for i, prop in enumerate(properties):
                if not isinstance(prop, dict):
                    problems.append(f"{where}:properties[{i}]: must be an object")
                    continue
                name = prop.get("name")
                pwhere = f"{where}:properties[{i}]"
                if not isinstance(name, str) or not name.strip():
                    problems.append(f"{pwhere}: name must be a non-empty string")
                else:
                    pwhere = f"{where}:properties:{name}"
                    if name in names:
                        problems.append(f"{pwhere}: duplicate property name")
                    names.add(name)
                if not finite_number(prop.get("value")):
                    problems.append(f"{pwhere}: value must be a finite number")
                for key in ("unit", "source"):
                    value = prop.get(key)
                    if not isinstance(value, str) or not value.strip():
                        problems.append(f"{pwhere}: {key} must be a non-empty string")
                confidence = prop.get("confidence")
                if not finite_number(confidence) or not 0.0 <= confidence <= 1.0:
                    problems.append(f"{pwhere}: confidence must be a number within 0..1")
                lo = prop.get("temperature_min_k")
                hi = prop.get("temperature_max_k")
                if lo is not None and not finite_number(lo):
                    problems.append(f"{pwhere}: temperature_min_k must be a finite number")
                if hi is not None and not finite_number(hi):
                    problems.append(f"{pwhere}: temperature_max_k must be a finite number")
                if finite_number(lo) and finite_number(hi) and hi < lo:
                    problems.append(f"{pwhere}: temperature range is inverted")
                if "estimate" in prop and not isinstance(prop["estimate"], bool):
                    problems.append(f"{pwhere}: estimate must be a boolean")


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
                check_substance_schema(f.name, s)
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
