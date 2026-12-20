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
substance entries without them still load. P3.6 additionally cross-checks an
authored structure against the declared ``molar_mass`` and applies the same
approximate valence gate as ``core/sandbox/ElementTable``/``ValenceChecker``
(common element table only) plus a connectivity check: a structure must be one
connected atom graph with no isolated atom, and every bond-order sum must be a
plausible closed-shell valence for the element and formal charge.

The legacy one-shot fields (duration-only settlement, side products, thermal
windows, serial steps, ...) are no longer modelled or validated: the engine
rejects any ``op == "none"`` entry without ``solver = "ode"``.

Exit code 0 = clean, 1 = problems found.

Pass ``--ionic`` (opt-in, default output unchanged) to additionally validate
``data/chemical/electrolytes/ions.json`` against
``src/main/resources/schema/ionic_descriptor.schema.json``, check the ionic
descriptors against ``substances/p4_ions.json`` (identity, charge/kind,
element composition, source, temperature window) and validate
``equilibria/acid_base.json`` against ``acid_base.schema.json``. The
``jsonschema`` package is used when installed; otherwise an equivalent
structural validator runs instead.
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

# Approximate structure gate mirroring core/sandbox/ElementTable:
# symbol -> (rule, valence electrons, max bond order sum, common valence states).
# rule "electron": non-bonding electrons = valence_electrons - bond_order_sum - charge
# must be non-negative and even (main-group non-metals, expanded octet allowed up
# to max bond order sum). rule "states": the bond order sum must be one of the
# listed common states, or zero with a non-zero charge (free ion).
STRUCTURE_RULES = {
    "H": ("electron", 1, 1, ()),
    "B": ("electron", 3, 4, ()),
    "C": ("electron", 4, 4, ()),
    "N": ("electron", 5, 4, ()),
    "O": ("electron", 6, 3, ()),
    "F": ("electron", 7, 2, ()),
    "Si": ("electron", 4, 6, ()),
    "P": ("electron", 5, 6, ()),
    "S": ("electron", 6, 6, ()),
    "Cl": ("electron", 7, 7, ()),
    "Se": ("electron", 6, 6, ()),
    "Br": ("electron", 7, 7, ()),
    "Te": ("electron", 6, 6, ()),
    "I": ("electron", 7, 7, ()),
    "Li": ("states", 1, 1, (1,)),
    "Na": ("states", 1, 1, (1,)),
    "K": ("states", 1, 1, (1,)),
    "Rb": ("states", 1, 1, (1,)),
    "Cs": ("states", 1, 1, (1,)),
    "Mg": ("states", 2, 2, (2,)),
    "Ca": ("states", 2, 2, (2,)),
    "Sr": ("states", 2, 2, (2,)),
    "Ba": ("states", 2, 2, (2,)),
    "Al": ("states", 3, 6, (3,)),
    "Fe": ("states", 8, 6, (2, 3)),
    "Cu": ("states", 11, 6, (1, 2)),
    "Zn": ("states", 12, 6, (2,)),
    "Ag": ("states", 11, 6, (1,)),
    "Ni": ("states", 10, 6, (2,)),
    "Co": ("states", 9, 6, (2, 3)),
    "Mn": ("states", 7, 7, (2, 4, 7)),
    "Cr": ("states", 6, 6, (2, 3, 6)),
    "Pb": ("states", 4, 6, (2, 4)),
    "Sn": ("states", 4, 6, (2, 4)),
    "Hg": ("states", 2, 4, (1, 2)),
    "Au": ("states", 11, 4, (1, 3)),
    "Pt": ("states", 10, 6, (2, 4)),
    "Ti": ("states", 4, 6, (3, 4)),
}

# Atomic masses used by the structure molar-mass cross-check (same table as
# ElementTable; standard atomic weights rounded to three decimals).
ATOMIC_MASSES = {
    "H": 1.008, "B": 10.81, "C": 12.011, "N": 14.007, "O": 15.999, "F": 18.998,
    "Si": 28.085, "P": 30.974, "S": 32.06, "Cl": 35.45, "Se": 78.971,
    "Br": 79.904, "Te": 127.60, "I": 126.904,
    "Li": 6.94, "Na": 22.990, "K": 39.098, "Rb": 85.468, "Cs": 132.905,
    "Mg": 24.305, "Ca": 40.078, "Sr": 87.62, "Ba": 137.327, "Al": 26.982,
    "Fe": 55.845, "Cu": 63.546, "Zn": 65.38, "Ag": 107.868, "Ni": 58.693,
    "Co": 58.933, "Mn": 54.938, "Cr": 51.996, "Pb": 207.2, "Sn": 118.710,
    "Hg": 200.592, "Au": 196.967, "Pt": 195.084, "Ti": 47.867,
}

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
    check_balance_side(fname, rid, r.get("inputs", []), r.get("outputs", []), substances)


def check_balance_side(fname, label, inputs, outputs, substances):
    """Mass, element and charge conservation of one stoichiometric step."""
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
            f"{fname}:{label}: mass not conserved ({left_mass:.6g} g in, "
            f"{right_mass:.6g} g out, {mass_off:.1%} off)")

    left_atoms = atom_totals(left)
    right_atoms = atom_totals(right)
    for element in sorted(set(left_atoms) | set(right_atoms)):
        l = left_atoms.get(element, 0.0)
        rr = right_atoms.get(element, 0.0)
        scale = max(l, rr, 1e-12)
        if abs(l - rr) / scale > ELEMENT_RELATIVE_TOLERANCE:
            problems.append(
                f"{fname}:{label}: element {element} not conserved ({l:.9g} vs {rr:.9g} mol, "
                f"{abs(l - rr) / scale:.1%} off)")

    left_charge = sum(moles * substance_charge(sub) for sub, moles in left)
    right_charge = sum(moles * substance_charge(sub) for sub, moles in right)
    total_moles = sum(moles for _, moles in left) + sum(moles for _, moles in right)
    if abs(left_charge - right_charge) > CHARGE_RELATIVE_TOLERANCE * max(total_moles, 1.0):
        problems.append(
            f"{fname}:{label}: charge not conserved ({left_charge:.9g} vs {right_charge:.9g} mol e-)")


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
            atom_records = []
            if not isinstance(atoms, list) or not atoms:
                problems.append(f"{where}:structure.atoms: must be a non-empty array")
                atoms = []
            else:
                for i, atom in enumerate(atoms):
                    if not isinstance(atom, dict):
                        problems.append(f"{where}:structure.atoms[{i}]: must be an object")
                        continue
                    element = atom.get("element")
                    if not isinstance(element, str) or not element.strip():
                        problems.append(f"{where}:structure.atoms[{i}]: element must be a non-empty string")
                        element = None
                    charge = atom.get("formal_charge", 0)
                    if not isinstance(charge, int) or isinstance(charge, bool):
                        problems.append(
                            f"{where}:structure.atoms[{i}]: formal_charge must be an integer")
                        charge = 0
                    atom_records.append((element, charge))
                counts = {}
                for element, _ in atom_records:
                    if element is not None:
                        counts[element] = counts.get(element, 0) + 1
                if counts and counts != composition:
                    problems.append(
                        f"{where}:structure atoms {counts} do not match formula "
                        f"'{formula}' {composition}")
            bonds = structure.get("bonds")
            bond_records = []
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
                    bond_records.append((first, second, order))
            if atom_records:
                check_structure_graph(where, atom_records, bond_records, sub.get("molar_mass"))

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


def check_structure_graph(where, atom_records, bond_records, molar_mass):
    """P3.6 authored structure gate: connected graph, common valences, molar mass.

    ``atom_records`` is a list of ``(element, formal_charge)`` pairs (already
    type-checked by the caller) and ``bond_records`` a list of
    ``(first, second, order)`` triples. Rules mirror the Java structure sandbox
    (``ElementTable``/``ValenceChecker``); this is a data-quality gate, not a
    quantum-chemistry model.
    """
    count = len(atom_records)
    bond_order_sums = [0] * count
    adjacency = [[] for _ in range(count)]
    for first, second, order in bond_records:
        if first < 0 or second < 0 or first >= count or second >= count or first == second:
            continue
        bond_order_sums[first] += order
        bond_order_sums[second] += order
        adjacency[first].append(second)
        adjacency[second].append(first)

    if count:
        seen = {0}
        stack = [0]
        while stack:
            current = stack.pop()
            for neighbour in adjacency[current]:
                if neighbour not in seen:
                    seen.add(neighbour)
                    stack.append(neighbour)
        if len(seen) != count:
            problems.append(
                f"{where}:structure: atom graph is disconnected "
                f"({len(seen)}/{count} atoms reachable)")

    computed_mass = 0.0
    mass_known = True
    for index, (element, charge) in enumerate(atom_records):
        if element is None:
            mass_known = False
            continue
        rule = STRUCTURE_RULES.get(element)
        if rule is None:
            problems.append(
                f"{where}:structure.atoms[{index}]: element '{element}' is not in the structure "
                "element table")
            mass_known = False
            continue
        computed_mass += ATOMIC_MASSES[element]
        kind, valence_electrons, max_bonds, states = rule
        connections = bond_order_sums[index]
        if connections == 0 and not (kind == "states" and charge != 0):
            problems.append(
                f"{where}:structure.atoms[{index}]: isolated atom ({element}) has no bonds")
        if connections > max_bonds:
            problems.append(
                f"{where}:structure.atoms[{index}]: {element} bond-order sum {connections} "
                f"exceeds the accepted maximum {max_bonds}")
            continue
        if kind == "electron":
            non_bonding = valence_electrons - connections - charge
            if non_bonding < 0:
                problems.append(
                    f"{where}:structure.atoms[{index}]: {element} with charge {charge} and "
                    f"bond-order sum {connections} would need {-non_bonding} more valence electron(s)")
            elif non_bonding % 2 != 0:
                problems.append(
                    f"{where}:structure.atoms[{index}]: {element} has an odd non-bonding "
                    f"electron count ({non_bonding})")
        elif not (connections == 0 and charge != 0) and connections not in states:
            problems.append(
                f"{where}:structure.atoms[{index}]: {element} bond-order sum {connections} "
                f"is not one of the common states {list(states)}")

    if mass_known and finite_number(molar_mass) and molar_mass > 0:
        tolerance = max(0.1, 0.001 * molar_mass)
        if abs(computed_mass - molar_mass) > tolerance:
            problems.append(
                f"{where}:structure molar mass {computed_mass:.3f} g/mol does not match the "
                f"declared molar_mass {molar_mass}")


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


def check_catalysts(fname, r, label=None):
    """P2: optional explicit catalyst deactivation parameters must be sane."""
    catalysts = r.get("catalysts")
    if not catalysts:
        return
    rid = label if label is not None else r.get("id")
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


# P3.6-3 channel reactions -----------------------------------------------------

CHANNEL_PHASES = {"any", "liquid", "gas", "solid", "aqueous"}


def check_provenance(fname, label, holder, required):
    """P3.6-3: optional/required provenance block ({source, confidence, note})."""
    where = f"{fname}:{label}:provenance"
    provenance = holder.get("provenance")
    if provenance is None:
        if required:
            problems.append(f"{where}: missing provenance (source is required for channel reactions)")
        return
    if not isinstance(provenance, dict):
        problems.append(f"{where}: must be an object")
        return
    source = provenance.get("source")
    if not isinstance(source, str) or not source.strip():
        problems.append(f"{where}:source must be a non-empty string")
    confidence = provenance.get("confidence")
    if confidence is not None and (not finite_number(confidence) or not 0.0 <= confidence <= 1.0):
        problems.append(f"{where}:confidence must be a number within 0..1 (got {confidence!r})")
    note = provenance.get("note")
    if note is not None and (not isinstance(note, str) or not note.strip()):
        problems.append(f"{where}:note must be a non-empty string when present")


def check_string_list(fname, label, value, field):
    if value is None:
        return []
    if not isinstance(value, list):
        problems.append(f"{fname}:{label}:{field} must be an array")
        return []
    out = []
    for index, item in enumerate(value):
        if not isinstance(item, str) or not item.strip():
            problems.append(f"{fname}:{label}:{field}[{index}] must be a non-empty string")
        else:
            out.append(item.strip())
    return out


def check_channel_conditions(fname, label, conditions, substances, functional_groups,
                             parent_min_t, parent_max_t):
    """P3.6-3 environment window of one channel; unknown references are problems."""
    if conditions is None:
        return
    where = f"{fname}:{label}:conditions"
    if not isinstance(conditions, dict):
        problems.append(f"{where}: must be an object")
        return
    solvents = check_string_list(fname, label, conditions.get("solvents", conditions.get("solvent_ids")),
                                 "conditions.solvents")
    for solvent in solvents:
        if solvent not in substances:
            problems.append(f"{fname}:{label}:conditions: unknown solvent '{solvent}'")
    groups = check_string_list(fname, label, conditions.get("functional_groups"),
                               "conditions.functional_groups")
    for group in groups:
        if group not in functional_groups:
            problems.append(
                f"{fname}:{label}:conditions: functional group '{group}' is declared by no substance")
    poisons = check_string_list(fname, label, conditions.get("poison_ids"), "conditions.poison_ids")
    regenerations = check_string_list(fname, label, conditions.get("regeneration_ids"),
                                      "conditions.regeneration_ids")
    for substance in poisons + regenerations:
        if substance not in substances:
            problems.append(f"{fname}:{label}:conditions: unknown substance '{substance}'")

    ph_range = conditions.get("ph_range")
    if ph_range is not None:
        if (not isinstance(ph_range, list) or not 1 <= len(ph_range) <= 2
                or not all(finite_number(v) for v in ph_range)):
            problems.append(f"{where}:ph_range must contain one or two numbers")
        else:
            lo = ph_range[0]
            hi = ph_range[1] if len(ph_range) == 2 else ph_range[0]
            if not (0.0 <= lo <= hi <= 14.0):
                problems.append(f"{where}:ph_range must satisfy 0 <= min <= max <= 14")

    temperature = conditions.get("temperature_c")
    if temperature is not None:
        if (not isinstance(temperature, list) or not 1 <= len(temperature) <= 2
                or not all(finite_number(v) for v in temperature)):
            problems.append(f"{where}:temperature_c must contain one or two numbers")
        else:
            lo = temperature[0]
            hi = temperature[1] if len(temperature) == 2 else temperature[0]
            if not lo <= hi:
                problems.append(f"{where}:temperature_c minimum exceeds maximum")
            if finite_number(parent_min_t) and lo < parent_min_t:
                problems.append(
                    f"{where}:temperature_c[{lo}] is below the parent min_temperature {parent_min_t}")
            if finite_number(parent_max_t) and hi > parent_max_t:
                problems.append(
                    f"{where}:temperature_c[{hi}] is above the parent max_temperature {parent_max_t}")

    activity = conditions.get("min_catalyst_activity")
    if activity is not None and (not finite_number(activity) or not 0.0 <= activity <= 1.0):
        problems.append(f"{where}:min_catalyst_activity must be a number within 0..1")
    phase = conditions.get("phase")
    if phase is not None and (not isinstance(phase, str) or phase.strip().lower() not in CHANNEL_PHASES):
        problems.append(f"{where}:phase must be one of {sorted(CHANNEL_PHASES)} (got {phase!r})")


def check_channels(fname, r, substances, functional_groups):
    """P3.6-3 multi-channel reaction: independent stoichiometry/kinetics per channel."""
    rid = r.get("id")
    channels = r.get("channels")
    if channels is None:
        return 0
    if not isinstance(channels, list) or not channels:
        problems.append(f"{fname}:{rid}:channels must be a non-empty array")
        return 0
    if str(r.get("op", "none")).lower() != "none":
        problems.append(f"{fname}:{rid}: channels are only valid for op=none")
    for key in ("inputs", "outputs", "catalysts"):
        if r.get(key):
            problems.append(f"{fname}:{rid}: channels replace the top-level {key}")
    if r.get("kinetics") is not None:
        problems.append(f"{fname}:{rid}: channels replace the top-level kinetics")
    if r.get("enthalpy_kj_per_mol") is not None:
        problems.append(f"{fname}:{rid}: enthalpy_kj_per_mol must be declared per channel")
    check_provenance(fname, rid, r, required=True)

    parent_min_t = r.get("min_temperature")
    parent_max_t = r.get("max_temperature")
    identifiers = {}
    for index, channel in enumerate(channels):
        if not isinstance(channel, dict):
            problems.append(f"{fname}:{rid}:channels[{index}] must be an object")
            continue
        cid = channel.get("id")
        if not isinstance(cid, str) or not cid.strip():
            problems.append(f"{fname}:{rid}:channels[{index}]: id must be a non-empty string")
            cid = f"#{index}"
        elif cid in identifiers:
            problems.append(f"{fname}:{rid}: duplicate channel id '{cid}'")
        identifiers[cid] = channel
        label = f"{rid}#{cid}"
        inputs = channel.get("inputs", [])
        outputs = channel.get("outputs", [])
        for key in ("inputs", "outputs", "catalysts"):
            if key in channel and not isinstance(channel[key], list):
                problems.append(f"{fname}:{label}:{key} must be an array")
        if not isinstance(inputs, list) or not inputs:
            problems.append(f"{fname}:{label}: channel has no inputs")
        for key in ("inputs", "catalysts", "outputs"):
            for a in channel.get(key, []):
                if not isinstance(a, dict):
                    problems.append(f"{fname}:{label}:{key}: entry must be an object")
                    continue
                need_id = a.get("id")
                if need_id not in substances:
                    problems.append(f"{fname}:{label}:{key}: unknown substance '{need_id}'")
                if not finite_number(a.get("grams")) or a.get("grams") <= 0:
                    problems.append(f"{fname}:{label}:{key}: grams must be a finite number > 0")
        balance_whitelisted = label in BALANCE_WHITELIST or rid in BALANCE_WHITELIST
        if not balance_whitelisted and isinstance(inputs, list) and isinstance(outputs, list):
            check_balance_side(fname, label, inputs, outputs, substances)
        check_channel_kinetics(fname, label, channel, substances)
        check_catalysts(fname, channel, label)
        check_channel_conditions(fname, label, channel.get("conditions"), substances,
                                 functional_groups, parent_min_t, parent_max_t)
        enthalpy = channel.get("enthalpy_kj_per_mol")
        if not finite_number(enthalpy):
            problems.append(
                f"{fname}:{label}:enthalpy_kj_per_mol must be a finite number "
                f"(got {enthalpy!r}); negative is allowed")
        check_provenance(fname, label, channel, required=False)
    return len(channels)


def check_channel_kinetics(fname, label, channel, substances):
    """ODE kinetics of one channel: same gates as a top-level reaction."""
    where = f"{fname}:{label}:kinetics"
    if not channel.get("outputs"):
        problems.append(f"{fname}:{label}: no outputs (a channel must declare its product side)")
    kinetics = channel.get("kinetics")
    if not isinstance(kinetics, dict):
        problems.append(f"{where}: missing kinetics (P3.6 channels require solver=ode)")
        return
    if str(kinetics.get("solver", "")).lower() != "ode":
        problems.append(f"{where}: solver must be 'ode' (got {kinetics.get('solver')!r})")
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
            problems.append(f"{where}: reversible channel needs a positive keq (got {keq!r})")
    if "enthalpy_kj_per_mol" in kinetics:
        problems.append(f"{where}: enthalpy_kj_per_mol must be declared at the channel level")


def check_polymers(substances) -> int:
    """P3.7 polymer descriptors: structure, arithmetic and registry consistency.

    Mn/Mw/PDI are a model: the descriptor stores DP and PDI and computes the
    averages, so the audit verifies the arithmetic, requires an explicit
    provenance basis and demands a note whenever a value is not declared as
    measured (no fake experimental precision).
    """
    categories = {"THERMOPLASTIC", "THERMOSET", "ELASTOMER"}
    bases = {"MEASURED", "DERIVED", "ESTIMATED"}
    processing_ids = {
        "EXTRUSION", "INJECTION_MOLDING", "BLOW_MOLDING", "COMPRESSION_MOLDING",
        "CALENDERING", "SOLUTION_CASTING", "FIBER_SPINNING", "THERMOFORMING",
    }
    recycling_ids = {"MECHANICAL", "PYROLYSIS", "SOLVENT", "ENERGY_RECOVERY"}

    def finite(value) -> bool:
        return isinstance(value, (int, float)) and not isinstance(value, bool) \
            and math.isfinite(value)

    def molar_mass(formula: str) -> float:
        counts = parse_formula(formula)
        if not counts:
            return 0.0
        return sum(ATOMIC_MASSES.get(element, 0.0) * count
                   for element, count in counts.items())

    descriptors = {}
    count = 0
    for f in sorted(DATA.glob("polymer/*.json")):
        doc = load_json(f)
        if not doc:
            continue
        if isinstance(doc, list):
            entries = doc
        elif isinstance(doc, dict):
            entries = doc.get("polymers", [])
        else:
            problems.append(f"{f.name}: polymer document is not an object or array")
            continue
        if not isinstance(entries, list) or not entries:
            problems.append(f"{f.name}: empty polymers array")
            continue
        for entry in entries:
            if not isinstance(entry, dict):
                problems.append(f"{f.name}: polymer entry is not an object")
                continue
            count += 1
            pid = entry.get("id")
            where = f"{f.name}:{pid}"
            if not isinstance(pid, str) or not pid:
                problems.append(f"{f.name}: polymer entry without id")
                continue
            if pid in descriptors:
                problems.append(f"{where}: duplicate polymer descriptor")
            descriptors[pid] = entry
            if pid not in substances:
                problems.append(f"{where}: unknown substance '{pid}'")
            monomer = entry.get("monomer")
            if not isinstance(monomer, str) or monomer not in substances:
                problems.append(f"{where}: unknown monomer '{monomer}'")

            category = entry.get("category")
            if category not in categories:
                problems.append(f"{where}: unknown category '{category}'")
            repeat = entry.get("repeat_unit")
            if not isinstance(repeat, dict):
                problems.append(f"{where}: missing repeat_unit")
                repeat = {}
            formula = repeat.get("formula")
            declared_mass = repeat.get("molar_mass_g_per_mol")
            computed_mass = molar_mass(formula) if isinstance(formula, str) else 0.0
            if not finite(declared_mass) or declared_mass <= 0:
                problems.append(f"{where}: invalid repeat-unit molar mass")
            elif computed_mass <= 0:
                problems.append(f"{where}: cannot parse repeat-unit formula '{formula}'")
            else:
                deviation = abs(computed_mass - declared_mass) / computed_mass
                if deviation > 0.01:
                    problems.append(
                        f"{where}: repeat-unit molar mass {declared_mass} does not match "
                        f"formula '{formula}' ({computed_mass:.4f} g/mol, {deviation:.1%} off)")
            substance = substances.get(pid)
            if substance and isinstance(formula, str):
                if parse_formula(formula) != parse_formula(substance.get("formula", "")):
                    problems.append(
                        f"{where}: repeat unit '{formula}' does not match substance formula "
                        f"'{substance.get('formula')}'")
            density = entry.get("density_g_cm3")
            if not finite(density) or not (0 < density <= 25):
                problems.append(f"{where}: density out of range")
            elif substance and finite(substance.get("density")):
                reference = float(substance["density"])
                if reference > 0 and abs(density - reference) / reference > 0.05:
                    problems.append(
                        f"{where}: polymer density {density} disagrees with substance "
                        f"density {reference} by more than 5%")

            dp = entry.get("degree_of_polymerization")
            if not finite(dp) or dp < 1:
                problems.append(f"{where}: degree_of_polymerization must be >= 1")
            pdi = entry.get("polydispersity_index", 1.0)
            if not finite(pdi) or pdi < 1:
                problems.append(f"{where}: polydispersity_index must be >= 1")
            crosslink = entry.get("crosslink_fraction", 0.0)
            if not finite(crosslink) or not (0 <= crosslink <= 1):
                problems.append(f"{where}: crosslink_fraction out of range")
            if category == "THERMOSET" and finite(crosslink) and crosslink <= 0:
                problems.append(f"{where}: thermoset needs a positive crosslink fraction")
            tg = entry.get("glass_transition_c")
            if not finite(tg) or not (-273.15 <= tg <= 1000):
                problems.append(f"{where}: glass_transition_c out of range")

            basis = entry.get("molecular_weight_basis", "ESTIMATED")
            if basis not in bases:
                problems.append(f"{where}: unknown molecular_weight_basis '{basis}'")
            note = entry.get("note", "")
            if basis != "MEASURED" and (not isinstance(note, str) or not note.strip()):
                problems.append(
                    f"{where}: non-measured molecular weight needs a provenance note")
            if finite(dp) and finite(pdi) and computed_mass > 0:
                mn = dp * computed_mass
                mw = mn * pdi
                if not (math.isfinite(mn) and math.isfinite(mw) and mn > 0):
                    problems.append(f"{where}: non-finite Mn/Mw")
                if finite(mn) and mn > 0 and abs((mw / mn) - pdi) > 1e-9:
                    problems.append(f"{where}: PDI != Mw / Mn")

            mechanical = entry.get("mechanical")
            if not isinstance(mechanical, dict):
                problems.append(f"{where}: missing mechanical block")
            else:
                for key in ("tensile_strength_mpa", "elongation_at_break_percent",
                            "youngs_modulus_mpa"):
                    value = mechanical.get(key)
                    if not finite(value) or value < 0:
                        problems.append(f"{where}: mechanical.{key} invalid")
                mechanical_basis = mechanical.get("basis", "ESTIMATED")
                if mechanical_basis not in bases:
                    problems.append(f"{where}: unknown mechanical basis "
                                    f"'{mechanical_basis}'")

            processing = entry.get("processing")
            if not isinstance(processing, list) or not processing:
                problems.append(f"{where}: no processing methods")
            else:
                for method in processing:
                    if method not in processing_ids:
                        problems.append(f"{where}: unknown processing method '{method}'")
            recycling = entry.get("recycling")
            if not isinstance(recycling, dict):
                problems.append(f"{where}: missing recycling block")
            else:
                routes = recycling.get("routes")
                if not isinstance(routes, list) or not routes:
                    problems.append(f"{where}: no recycling route")
                else:
                    for route in routes:
                        if route not in recycling_ids:
                            problems.append(f"{where}: unknown recycling route '{route}'")

    for sid, substance in substances.items():
        if "polymer" in substance.get("functional_groups", []) and sid not in descriptors:
            problems.append(f"substances:{sid}: polymer-flagged substance has no "
                            f"data/chemical/polymer descriptor")
    return count


# ---------------------------------------------------------------------------
# P4 ionic data (opt-in via ``--ionic``)
#
# `jsonschema` is optional: when the package is installed the real Draft 2020-12
# validator is used, otherwise a small structural validator covering the
# keywords used by the shipped schemas keeps the check self-contained.
# ---------------------------------------------------------------------------

SCHEMA_DIR = ROOT / "src" / "main" / "resources" / "schema"
IONIC_SCHEMA = SCHEMA_DIR / "ionic_descriptor.schema.json"
ACID_BASE_SCHEMA = SCHEMA_DIR / "acid_base.schema.json"
ION_SUBSTANCES = DATA / "substances" / "p4_ions.json"
ION_DESCRIPTORS = DATA / "electrolytes" / "ions.json"
ACID_BASE = DATA / "equilibria" / "acid_base.json"


def _schema_pointer(root, pointer):
    if not isinstance(pointer, str) or not pointer.startswith("#/"):
        return None
    node = root
    for token in pointer[2:].split("/"):
        token = token.replace("~1", "/").replace("~0", "~")
        if isinstance(node, dict):
            node = node.get(token)
        elif isinstance(node, list):
            try:
                node = node[int(token)]
            except (ValueError, IndexError):
                return None
        else:
            return None
        if node is None:
            return None
    return node


def _schema_type_ok(value, expected):
    if expected == "object":
        return isinstance(value, dict)
    if expected == "array":
        return isinstance(value, list)
    if expected == "string":
        return isinstance(value, str)
    if expected == "integer":
        return isinstance(value, int) and not isinstance(value, bool)
    if expected == "number":
        return isinstance(value, (int, float)) and not isinstance(value, bool)
    if expected == "boolean":
        return isinstance(value, bool)
    if expected == "null":
        return value is None
    return True


def validate_json_schema(instance, schema, where, root=None, path="$"):
    """Fallback Draft 2020-12 subset validator used when jsonschema is absent."""
    if root is None:
        root = schema
    errors = []
    if not isinstance(schema, dict):
        return errors
    pointer = schema.get("$ref")
    if isinstance(pointer, str):
        target = _schema_pointer(root, pointer)
        if target is None:
            return [f"{where}: {path}: unresolved $ref '{pointer}'"]
        return validate_json_schema(instance, target, where, root, path)
    expected = schema.get("type")
    if expected is not None:
        allowed = expected if isinstance(expected, list) else [expected]
        if not any(_schema_type_ok(instance, one) for one in allowed):
            return [f"{where}: {path}: expected {'/'.join(map(str, allowed))}"]
    if "const" in schema and instance != schema["const"]:
        errors.append(f"{where}: {path}: must equal {schema['const']!r}")
    if "enum" in schema and instance not in schema["enum"]:
        errors.append(f"{where}: {path}: {instance!r} not in {schema['enum']!r}")
    if isinstance(instance, str):
        if "minLength" in schema and len(instance) < schema["minLength"]:
            errors.append(f"{where}: {path}: shorter than {schema['minLength']}")
        if "maxLength" in schema and len(instance) > schema["maxLength"]:
            errors.append(f"{where}: {path}: longer than {schema['maxLength']}")
        if "pattern" in schema and re.search(schema["pattern"], instance) is None:
            errors.append(f"{where}: {path}: does not match {schema['pattern']!r}")
    elif isinstance(instance, (int, float)) and not isinstance(instance, bool):
        if "minimum" in schema and instance < schema["minimum"]:
            errors.append(f"{where}: {path}: below minimum {schema['minimum']}")
        if "maximum" in schema and instance > schema["maximum"]:
            errors.append(f"{where}: {path}: above maximum {schema['maximum']}")
        if "exclusiveMinimum" in schema and instance <= schema["exclusiveMinimum"]:
            errors.append(f"{where}: {path}: must be > {schema['exclusiveMinimum']}")
        if "exclusiveMaximum" in schema and instance >= schema["exclusiveMaximum"]:
            errors.append(f"{where}: {path}: must be < {schema['exclusiveMaximum']}")
    elif isinstance(instance, list):
        if "minItems" in schema and len(instance) < schema["minItems"]:
            errors.append(f"{where}: {path}: fewer than {schema['minItems']} items")
        if "maxItems" in schema and len(instance) > schema["maxItems"]:
            errors.append(f"{where}: {path}: more than {schema['maxItems']} items")
        item_schema = schema.get("items")
        if isinstance(item_schema, dict):
            for index, value in enumerate(instance):
                errors.extend(validate_json_schema(value, item_schema, where, root,
                                                   f"{path}[{index}]"))
    elif isinstance(instance, dict):
        for key in schema.get("required", []):
            if key not in instance:
                errors.append(f"{where}: {path}: missing required property '{key}'")
        properties = schema.get("properties", {})
        additional = schema.get("additionalProperties", True)
        property_names = schema.get("propertyNames")
        for key, value in instance.items():
            if isinstance(property_names, dict):
                errors.extend(validate_json_schema(key, property_names, where, root,
                                                   f"{path}.<name>"))
            if key in properties:
                errors.extend(validate_json_schema(value, properties[key], where, root,
                                                   f"{path}.{key}"))
            elif additional is False:
                errors.append(f"{where}: {path}: unexpected property '{key}'")
            elif isinstance(additional, dict):
                errors.extend(validate_json_schema(value, additional, where, root,
                                                   f"{path}.{key}"))
    return errors


def load_schema(path, where):
    if not path.is_file():
        problems.append(f"{where}: missing schema {path.name}")
        return None
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except Exception as exc:  # noqa: BLE001
        problems.append(f"{where}: bad schema {path.name}: {exc}")
        return None


def check_against_schema(instance, schema_path, where):
    """Validate a document against a schema file; returns ok/fail/missing."""
    schema = load_schema(schema_path, where)
    if schema is None:
        return "missing"
    if instance is None:
        return "fail"
    try:
        import jsonschema  # noqa: F401
    except ImportError:
        errors = validate_json_schema(instance, schema, where)
    else:
        validator = jsonschema.Draft202012Validator(schema)
        errors = [f"{where}:{'/'.join(str(part) for part in error.absolute_path) or '$'}: "
                  f"{error.message}"
                  for error in sorted(validator.iter_errors(instance),
                                      key=lambda error: list(error.absolute_path))]
    problems.extend(errors)
    return "ok" if not errors else "fail"


def _ionic_formula_elements(formula):
    text = str(formula or "").replace(" ", "")
    if not text:
        raise ValueError("empty formula")
    counts = {}
    position = 0
    while position < len(text):
        match = ELEMENT_RE.match(text, position)
        if not match:
            raise ValueError(f"bad formula at {position}: {formula}")
        element, number = match.group(1), match.group(2)
        counts[element] = counts.get(element, 0) + (int(number) if number else 1)
        position = match.end()
    return counts


def check_ionic():
    """Schema and identity checks for the P4 ionic seed data (``--ionic``)."""
    metrics = {"schema": "missing", "substances": 0, "descriptors": 0, "acid_base": 0}
    if not ION_SUBSTANCES.is_file():
        problems.append(f"ionic: missing {ION_SUBSTANCES}")
        return metrics
    if not ION_DESCRIPTORS.is_file():
        problems.append(f"ionic: missing {ION_DESCRIPTORS}")
        return metrics
    substance_doc = load_json(ION_SUBSTANCES)
    ions_doc = load_json(ION_DESCRIPTORS)
    if ions_doc is not None:
        metrics["schema"] = check_against_schema(ions_doc, IONIC_SCHEMA,
                                                 ION_DESCRIPTORS.name)

    ion_entries = substance_doc if isinstance(substance_doc, list) else None
    if ion_entries is None:
        problems.append("ionic: p4_ions.json must be an array")
        ion_entries = []
    substance_ids = set()
    for entry in ion_entries:
        if not isinstance(entry, dict):
            problems.append("ionic: substance entry is not an object")
            continue
        sid = entry.get("id")
        if not isinstance(sid, str) or not sid:
            problems.append("ionic: substance without id")
            continue
        if sid in substance_ids:
            problems.append(f"ionic:{sid}: duplicate substance")
        substance_ids.add(sid)
        mass = entry.get("molar_mass")
        if not isinstance(mass, (int, float)) or isinstance(mass, bool) or mass <= 0:
            problems.append(f"ionic:{sid}: missing positive molar_mass")
        flags = entry.get("flags")
        if not isinstance(flags, list) or "ion" not in flags:
            problems.append(f"ionic:{sid}: flags must contain 'ion'")
    metrics["substances"] = len(substance_ids)

    descriptors = ions_doc.get("ions") if isinstance(ions_doc, dict) else None
    if not isinstance(descriptors, list):
        problems.append("ionic: electrolytes/ions.json must have an 'ions' array")
        descriptors = []
    charge_matches = {
        "CATION": lambda charge: charge > 0,
        "ANION": lambda charge: charge < 0,
        "NEUTRAL": lambda charge: charge == 0,
    }
    descriptor_ids = set()
    for entry in descriptors:
        if not isinstance(entry, dict):
            problems.append("ionic: descriptor entry is not an object")
            continue
        sid = entry.get("id")
        if not isinstance(sid, str) or not sid:
            problems.append("ionic: descriptor without id")
            continue
        if sid in descriptor_ids:
            problems.append(f"ionic:{sid}: duplicate descriptor")
        descriptor_ids.add(sid)
        if sid not in substance_ids:
            problems.append(f"ionic:{sid}: descriptor has no substance entry")
        charge = entry.get("charge")
        kind = entry.get("kind")
        if not isinstance(charge, int) or isinstance(charge, bool):
            problems.append(f"ionic:{sid}: charge must be an int")
            continue
        if kind not in charge_matches:
            problems.append(f"ionic:{sid}: bad kind {kind!r}")
        elif not charge_matches[kind](charge):
            problems.append(f"ionic:{sid}: charge {charge} inconsistent with kind {kind}")
        elements = entry.get("elements")
        if not isinstance(elements, dict) or not elements:
            problems.append(f"ionic:{sid}: elements missing")
        else:
            try:
                parsed = _ionic_formula_elements(entry.get("formula", ""))
            except ValueError as exc:
                problems.append(f"ionic:{sid}: {exc}")
            else:
                if parsed != elements:
                    problems.append(f"ionic:{sid}: formula elements {parsed} "
                                    f"!= declared {elements}")
        if not entry.get("source"):
            problems.append(f"ionic:{sid}: source missing")
        window = entry.get("valid_temperature_k")
        if not (isinstance(window, list) and len(window) == 2
                and all(isinstance(value, (int, float)) and not isinstance(value, bool)
                        for value in window)
                and 0 < window[0] <= window[1]):
            problems.append(f"ionic:{sid}: bad valid_temperature_k")
        if not entry.get("display_formula"):
            warnings.append(f"ionic:{sid}: display_formula missing")
    metrics["descriptors"] = len(descriptor_ids)
    for sid in sorted(substance_ids - descriptor_ids):
        problems.append(f"ionic:{sid}: substance without descriptor")

    if ACID_BASE.is_file():
        acid_doc = load_json(ACID_BASE)
        if acid_doc is not None:
            check_against_schema(acid_doc, ACID_BASE_SCHEMA, ACID_BASE.name)
            entries = acid_doc.get("equilibria") if isinstance(acid_doc, dict) else None
            if isinstance(entries, list):
                metrics["acid_base"] = len(entries)
    else:
        warnings.append("ionic: no equilibria/acid_base.json seed file")
    return metrics


def main() -> int:
    ionic = "--ionic" in sys.argv[1:]
    substances = {}
    functional_groups = set()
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
                for group in s.get("functional_groups", []):
                    if isinstance(group, str):
                        functional_groups.add(group)
    if not substances:
        problems.append("no substances loaded")
        return 1

    polymer_count = check_polymers(substances)

    def need(ids, where):
        for i in ids:
            if i and i not in substances:
                problems.append(f"{where}: unknown substance '{i}'")

    reactions = 0
    channel_reactions = 0
    channels = 0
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
            declared_channels = r.get("channels")
            if declared_channels is not None:
                channel_reactions += 1
                channels += check_channels(f.name, r, substances, functional_groups)
                continue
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

    ionic_metrics = check_ionic() if ionic else None

    print(f"substances={len(substances)} reactions={reactions} channel_reactions={channel_reactions} "
          f"channels={channels} polymers={polymer_count} problems={len(problems)} "
          f"warnings={len(warnings)}")
    if ionic_metrics is not None:
        print(f"ionic schema={ionic_metrics['schema']} substances={ionic_metrics['substances']} "
              f"descriptors={ionic_metrics['descriptors']} acid_base={ionic_metrics['acid_base']}")
    for p in problems[:40]:
        print("  -", p)
    for w in warnings[:20]:
        print("  ~", w)
    return 0 if not problems and not warnings else 1


if __name__ == "__main__":
    sys.exit(main())
