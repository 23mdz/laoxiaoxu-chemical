#!/usr/bin/env python3
"""Audit the P4 ionic seed data without starting Minecraft.

Checks the ion substance file against the IonicDescriptor file:
identity, charge/kind, element composition and source/range presence.
The full runtime loader and JSON Schema validation are separate steps.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

CHARGE_KIND = {
    "CATION": lambda z: z > 0,
    "ANION": lambda z: z < 0,
    "NEUTRAL": lambda z: z == 0,
}
FORMULA_TOKEN = re.compile(r"([A-Z][a-z]?)(\d*)")


def parse_formula(formula: str) -> dict[str, int]:
    text = formula.replace(" ", "")
    if not text:
        raise ValueError("empty formula")
    pos = 0
    counts: dict[str, int] = {}
    while pos < len(text):
        match = FORMULA_TOKEN.match(text, pos)
        if not match:
            raise ValueError(f"bad formula at {pos}: {formula}")
        element, number = match.group(1), match.group(2)
        counts[element] = counts.get(element, 0) + (int(number) if number else 1)
        pos = match.end()
    return counts


def load_json(path: Path) -> object:
    with path.open("r", encoding="utf-8") as handle:
        return json.load(handle)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path,
                        default=Path("src/main/resources/data/chemical"))
    args = parser.parse_args()
    problems: list[str] = []
    warnings: list[str] = []

    substances_path = args.root / "substances" / "p4_ions.json"
    ions_path = args.root / "electrolytes" / "ions.json"
    if not substances_path.exists():
        problems.append(f"missing {substances_path}")
    if not ions_path.exists():
        problems.append(f"missing {ions_path}")
    if problems:
        print("\n".join(problems))
        return 1

    substances = load_json(substances_path)
    if not isinstance(substances, list):
        problems.append("p4_ions.json must be an array")
        substances = []
    ions = load_json(ions_path)
    if not isinstance(ions, dict) or not isinstance(ions.get("ions"), list):
        problems.append("ions.json must have an 'ions' array")
        ions = {"ions": []}

    substance_ids: set[str] = set()
    for entry in substances:
        if not isinstance(entry, dict):
            problems.append("substance entry is not an object")
            continue
        sid = entry.get("id")
        if not isinstance(sid, str) or not sid:
            problems.append("substance without id")
            continue
        if sid in substance_ids:
            problems.append(f"duplicate substance {sid}")
        substance_ids.add(sid)
        if not isinstance(entry.get("molar_mass"), (int, float)) or entry["molar_mass"] <= 0:
            problems.append(f"{sid}: missing positive molar_mass")
        if not entry.get("flags") or "ion" not in entry.get("flags", []):
            problems.append(f"{sid}: flags must contain 'ion'")

    descriptor_ids: set[str] = set()
    for entry in ions["ions"]:
        if not isinstance(entry, dict):
            problems.append("descriptor entry is not an object")
            continue
        sid = entry.get("id")
        if not isinstance(sid, str) or not sid:
            problems.append("descriptor without id")
            continue
        if sid in descriptor_ids:
            problems.append(f"duplicate descriptor {sid}")
        descriptor_ids.add(sid)
        if sid not in substance_ids:
            problems.append(f"{sid}: descriptor has no substance entry")
        charge = entry.get("charge")
        kind = entry.get("kind")
        if not isinstance(charge, int) or isinstance(charge, bool):
            problems.append(f"{sid}: charge must be an int")
            continue
        if kind not in CHARGE_KIND:
            problems.append(f"{sid}: bad kind {kind!r}")
        elif not CHARGE_KIND[kind](charge):
            problems.append(f"{sid}: charge {charge} inconsistent with kind {kind}")
        elements = entry.get("elements")
        if not isinstance(elements, dict) or not elements:
            problems.append(f"{sid}: elements missing")
        else:
            try:
                parsed = parse_formula(str(entry.get("formula", "")))
            except ValueError as exc:
                problems.append(f"{sid}: {exc}")
            else:
                if parsed != elements:
                    problems.append(f"{sid}: formula elements {parsed} != declared {elements}")
        if not entry.get("source"):
            problems.append(f"{sid}: source missing")
        temperature = entry.get("valid_temperature_k")
        if not (isinstance(temperature, list) and len(temperature) == 2
                and all(isinstance(v, (int, float)) for v in temperature)
                and 0 < temperature[0] <= temperature[1]):
            problems.append(f"{sid}: bad valid_temperature_k")
        if not entry.get("aqueous", False):
            warnings.append(f"{sid}: aqueous=false")
        if not entry.get("display_formula"):
            warnings.append(f"{sid}: display_formula missing")

    missing_descriptor = substance_ids - descriptor_ids
    if missing_descriptor:
        problems.append("substances without descriptor: " + ", ".join(sorted(missing_descriptor)))

    print(f"substances={len(substance_ids)} descriptors={len(descriptor_ids)} "
          f"problems={len(problems)} warnings={len(warnings)}")
    for warning in warnings:
        print(f"WARN {warning}")
    for problem in problems:
        print(f"PROBLEM {problem}")
    return 0 if not problems else 1


if __name__ == "__main__":
    sys.exit(main())
