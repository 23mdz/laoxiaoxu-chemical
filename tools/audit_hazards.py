#!/usr/bin/env python3
"""Audit the P3.3 hazard table (data/chemical/hazards.json) offline.

Checks, without starting Minecraft:

* schema + the four dimensions (corrosive/flammable/toxic/reactive) with an
  effect row for every level 0..5, non-negative finite parameters, monotonic
  curves and a clearly stronger level 5 (five distinguishable levels);
* the 40 core substances are annotated, each with all four dimensions in
  0..5, a non-empty SDS/GHS (or ESTIMATED) source and a confidence in 0..1;
* the annotation refers to a real substance id, is unique, and its
  dimension sum ("维度和") is 1..20 - an annotation of all zeros would mean
  the substance is not actually hazardous;
* every dimension has at least one annotated substance at level >= 3.

Extra annotations beyond the 40 core ids are reported as warnings only, so
the table may grow towards the full catalog without breaking the audit.
"""
from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path

DIMENSIONS = ("corrosive", "flammable", "toxic", "reactive")
EFFECT_FIELDS = ("damage_hp", "duration_s", "radius_blocks", "armor_damage", "penetration")
LEVELS = range(0, 6)
SOURCE_PREFIXES = ("GHS", "SDS", "ESTIMATED")

# The 40 P3.3 core substances: strong acids/bases, oxidizers, reducing /
# water-reactive agents, common toxic gases, flammable gases, organic solvents.
CORE_IDS = (
    # acids
    "sulfuric_acid", "hydrochloric_acid", "nitric_acid", "phosphoric_acid",
    "formic_acid", "acetic_acid", "citric_acid",
    # bases
    "sodium_hydroxide", "calcium_hydroxide", "calcium_oxide", "ammonia",
    "sodium_hypochlorite",
    # oxidizers
    "hydrogen_peroxide", "potassium_permanganate", "potassium_nitrate",
    "ammonium_nitrate", "sodium_nitrate", "manganese_dioxide", "silver_nitrate",
    # reducing / water-reactive agents
    "sodium", "potassium", "magnesium", "zinc", "hydrogen",
    # common toxic gases
    "chlorine", "carbon_monoxide", "hydrogen_cyanide", "hydrogen_sulfide",
    "sulfur_dioxide", "nitrogen_dioxide", "hydrogen_chloride",
    # flammable gases
    "methane", "propane", "ethyne",
    # organic solvents
    "ethanol", "methanol", "acetone", "diethyl_ether", "benzene", "toluene",
)
assert len(CORE_IDS) == 40 and len(set(CORE_IDS)) == 40


def load_json(path: Path):
    with path.open("r", encoding="utf-8") as handle:
        return json.load(handle)


def is_number(value) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)


def is_level(value) -> bool:
    return isinstance(value, int) and not isinstance(value, bool) and 0 <= value <= 5


def substance_ids(root: Path, problems: list[str]) -> set[str]:
    ids: set[str] = set()
    files = sorted((root / "substances").glob("*.json"))
    if not files:
        problems.append("no substances/*.json files found")
    for path in files:
        try:
            entries = load_json(path)
        except (OSError, json.JSONDecodeError) as error:
            problems.append(f"{path.name}: cannot parse substance data ({error})")
            continue
        if isinstance(entries, dict):
            entries = entries.get("substances")
        if not isinstance(entries, list):
            problems.append(f"{path.name}: substance file must be an array or 'substances' object")
            continue
        for entry in entries:
            if isinstance(entry, dict) and isinstance(entry.get("id"), str):
                ids.add(entry["id"])
    return ids


def check_effect_curves(data: dict, problems: list[str]) -> dict[str, dict[int, tuple]]:
    curves: dict[str, dict[int, tuple]] = {}
    dimensions = data.get("dimensions")
    if not isinstance(dimensions, dict):
        problems.append("hazards.json: 'dimensions' must be an object")
        return curves
    missing = [dim for dim in DIMENSIONS if dim not in dimensions]
    extra = [dim for dim in dimensions if dim not in DIMENSIONS]
    if missing:
        problems.append("missing hazard dimensions: " + ", ".join(missing))
    if extra:
        problems.append("unexpected hazard dimensions: " + ", ".join(extra))

    for dim in DIMENSIONS:
        block = dimensions.get(dim)
        if not isinstance(block, dict):
            problems.append(f"{dim}: dimension entry is not an object")
            continue
        rows = block.get("levels")
        if not isinstance(rows, list):
            problems.append(f"{dim}: 'levels' must be an array")
            continue
        levels: dict[int, tuple] = {}
        for row in rows:
            if not isinstance(row, dict):
                problems.append(f"{dim}: effect row is not an object")
                continue
            level = row.get("level")
            if not is_level(level):
                problems.append(f"{dim}: effect row level {level!r} is not an integer in 0..5")
                continue
            values = []
            for field in EFFECT_FIELDS:
                value = row.get(field)
                if not is_number(value) or value < 0:
                    problems.append(f"{dim} level {level}: '{field}' must be a finite number >= 0")
                    values = []
                    break
                values.append(float(value))
            if not values:
                continue
            if values[4] > 1.0:
                problems.append(f"{dim} level {level}: penetration must stay within 0..1")
            levels[level] = tuple(values)
        missing_levels = [level for level in LEVELS if level not in levels]
        if missing_levels:
            problems.append(f"{dim}: missing effect levels " + ", ".join(map(str, missing_levels)))
            continue
        if any(value != 0.0 for value in levels[0]):
            problems.append(f"{dim}: level 0 must be inert (all effect parameters 0)")
        for level in range(1, 6):
            previous, current = levels[level - 1], levels[level]
            for index, field in enumerate(EFFECT_FIELDS):
                if current[index] < previous[index]:
                    problems.append(f"{dim}: '{field}' must not fall from level {level - 1} to {level}")
        if levels[5][0] <= levels[1][0]:
            problems.append(f"{dim}: level 5 damage_hp must exceed level 1 (five distinguishable levels)")
        curves[dim] = levels
    return curves


def check_annotations(data: dict, catalog: set[str], problems: list[str],
                      warnings: list[str]) -> tuple[int, int]:
    entries = data.get("substances")
    if not isinstance(entries, list):
        problems.append("hazards.json: 'substances' must be an array")
        return 0, 0

    annotated: dict[str, int] = {}
    per_dimension: dict[str, int] = {dim: 0 for dim in DIMENSIONS}
    level_sum_total = 0
    for entry in entries:
        if not isinstance(entry, dict):
            problems.append("substances: annotation entry is not an object")
            continue
        substance = entry.get("id")
        if not isinstance(substance, str) or not substance:
            problems.append("substances: annotation without an id")
            continue
        if substance in annotated:
            problems.append(f"{substance}: duplicate hazard annotation")
            continue
        if substance not in catalog:
            problems.append(f"{substance}: annotated but absent from the substance catalog")

        source = entry.get("source")
        if not isinstance(source, str) or not source.strip():
            problems.append(f"{substance}: missing source (GHS/SDS/ESTIMATED)")
        elif not source.strip().startswith(SOURCE_PREFIXES):
            problems.append(f"{substance}: source must start with GHS, SDS or ESTIMATED")
        confidence = entry.get("confidence")
        if not is_number(confidence) or not 0.0 <= confidence <= 1.0:
            problems.append(f"{substance}: confidence must be a number in 0..1")

        levels = entry.get("levels")
        if not isinstance(levels, dict):
            problems.append(f"{substance}: 'levels' must be an object")
            continue
        unknown = [dim for dim in levels if dim not in DIMENSIONS]
        missing = [dim for dim in DIMENSIONS if dim not in levels]
        if unknown:
            problems.append(f"{substance}: unknown hazard dimension(s) " + ", ".join(sorted(unknown)))
        if missing:
            problems.append(f"{substance}: missing hazard dimension(s) " + ", ".join(missing))
        dimension_sum = 0
        valid = True
        for dim in DIMENSIONS:
            if dim not in levels:
                valid = False
                continue
            level = levels[dim]
            if not is_level(level):
                problems.append(f"{substance}: '{dim}' level {level!r} is not an integer in 0..5")
                valid = False
                continue
            dimension_sum += level
            if level >= 3:
                per_dimension[dim] += 1
        if not valid:
            continue
        if not 1 <= dimension_sum <= 5 * len(DIMENSIONS):
            problems.append(f"{substance}: dimension sum {dimension_sum} must be within 1..{5 * len(DIMENSIONS)}")
        annotated[substance] = dimension_sum
        level_sum_total += dimension_sum

    missing_core = [substance for substance in CORE_IDS if substance not in annotated]
    if missing_core:
        problems.append("core substances without hazard annotation: " + ", ".join(missing_core))
    extra_core = [substance for substance in annotated if substance not in CORE_IDS]
    if extra_core:
        warnings.append(f"annotated beyond the 40 core ids ({len(extra_core)}): " + ", ".join(extra_core))
    for dim in DIMENSIONS:
        if per_dimension[dim] == 0:
            problems.append(f"{dim}: no annotated substance at level >= 3")
    return len(annotated), level_sum_total


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", type=Path,
                        default=Path("src/main/resources/data/chemical"))
    args = parser.parse_args()
    problems: list[str] = []
    warnings: list[str] = []

    hazards_path = args.root / "hazards.json"
    if not hazards_path.exists():
        print(f"PROBLEM missing {hazards_path}")
        return 1
    try:
        data = load_json(hazards_path)
    except json.JSONDecodeError as error:
        print(f"PROBLEM hazards.json: invalid JSON ({error})")
        return 1
    if not isinstance(data, dict):
        print("PROBLEM hazards.json: root must be an object")
        return 1
    if data.get("schema") != 1:
        problems.append(f"hazards.json: schema must be 1, got {data.get('schema')!r}")

    check_effect_curves(data, problems)
    catalog = substance_ids(args.root, problems)
    annotated, level_sum_total = check_annotations(data, catalog, problems, warnings)

    print(f"hazards={annotated} dimensions={len(DIMENSIONS)} core={len(CORE_IDS)} "
          f"level_sum={level_sum_total} problems={len(problems)} warnings={len(warnings)}")
    for warning in warnings:
        print(f"WARN {warning}")
    for problem in problems:
        print(f"PROBLEM {problem}")
    return 0 if not problems else 1


if __name__ == "__main__":
    sys.exit(main())
