#!/usr/bin/env python3
"""Generate the P1 apparatus family/alias tables from the legacy builtin list.

The 30-family split is the recommended total: 23 glassware families plus the
seven machines (each machine stays a single verb). Six low-value distinctions
are folded into a parent family so the visible item wall stays at 30; every
legacy id is still present in aliases.json, so old NBT and recipes resolve.

Run from the repository root:
    python tools/gen_apparatus_families.py
"""
from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
BUILTIN = ROOT / "src/main/resources/assets/chemical/apparatus/builtin.json"
OUT_DIR = ROOT / "src/main/resources/assets/chemical/apparatus"

# Order is the creative-tab order. Every legacy id must appear exactly once.
FAMILIES: list[tuple[str, list[str]]] = [
    ("test_tube", ["test_tube", "graduated_tube", "stoppered_tube",
                   "centrifuge_tube", "colorimetric_tube"]),
    ("beaker", ["beaker", "tall_beaker"]),
    ("flask", ["round_flask", "multi_neck_flask", "flat_flask", "erlenmeyer",
               "iodine_flask", "kjeldahl_flask", "distillation_flask",
               "pear_flask", "volumetric_flask", "filter_flask",
               "suction_flask", "retort"]),
    ("dish", ["evaporating_dish", "petri_dish", "watch_glass",
              "crystallizing_dish"]),
    ("cylinder", ["measuring_cylinder", "measuring_cup"]),
    ("bottle", ["reagent_bottle", "fine_mouth_bottle", "wide_mouth_bottle",
                "bottom_drain_bottle", "brown_bottle", "drop_bottle",
                "wash_bottle", "weighing_bottle"]),
    ("gas_bottle", ["gas_bottle", "gas_wash_bottle", "gas_drying_bottle",
                    "dewar_flask"]),
    ("gas_generator", ["gas_generator", "kipp_generator"]),
    ("desiccator", ["desiccator", "vacuum_desiccator"]),
    ("pipette", ["pipette", "graduated_pipette", "one_mark_pipette"]),
    ("burette", ["burette", "acid_burette", "alkali_burette", "micro_burette",
                 "semimicro_burette"]),
    ("dropper", ["dropper"]),
    ("gauge", ["thermometer", "hydrometer", "saccharimeter", "balance"]),
    ("indicator", ["litmus_paper", "phenolphthalein", "methyl_orange"]),
    ("condenser", ["condenser", "liebig_condenser", "allihn_condenser",
                   "coil_condenser", "air_condenser"]),
    ("fractionating_column", ["fractionating_tube", "fractionating_column",
                              "rectifying_column", "drying_tube",
                              "drying_tower"]),
    ("connecting_tube", ["connecting_tube", "siphon", "y_tube", "t_tube"]),
    ("stopper", ["stopper", "glass_stopper"]),
    ("valve", ["valve"]),
    ("distilling_head", ["distilling_head", "fractionating_head",
                         "thermometer_adapter", "receiver_adapter",
                         "connector"]),
    ("funnel", ["funnel", "glass_funnel", "fritted_funnel", "buchner_funnel",
                "fritted_filter_ball", "fritted_filter"]),
    ("separating_funnel", ["separating_funnel", "globe_sep_funnel",
                           "pear_sep_funnel", "cylindrical_sep_funnel",
                           "drop_funnel", "pressure_equalizing_funnel"]),
    ("stir_rod", ["stir_rod"]),
    ("alcohol_lamp", ["alcohol_lamp"]),
    ("mortar", ["mortar"]),
    ("heating_mantle", ["heating_mantle"]),
    ("magnetic_stirrer", ["magnetic_stirrer"]),
    ("compressor", ["compressor"]),
    ("pump", ["pump"]),
    ("electrolysis_cell", ["electrolysis_cell"]),
]


def fail(message: str) -> None:
    print(f"ERROR: {message}", file=sys.stderr)
    raise SystemExit(1)


def main() -> None:
    builtin = json.loads(BUILTIN.read_text(encoding="utf-8"))
    if not isinstance(builtin, list):
        fail("builtin.json must be a list")
    legacy = [entry.get("id") for entry in builtin]
    if len(legacy) != 99:
        fail(f"expected 99 builtin ids, found {len(legacy)}")
    if len(set(legacy)) != 99:
        fail("builtin.json contains duplicate ids")

    mapped: list[str] = []
    alias: dict[str, dict[str, str]] = {}
    families_payload = []
    for family, variants in FAMILIES:
        if not variants:
            fail(f"family {family} has no variants")
        families_payload.append({"id": family, "variants": variants})
        for variant in variants:
            if variant in alias:
                fail(f"legacy id {variant} assigned more than once")
            alias[variant] = {"family": family, "variant": variant}
            mapped.append(variant)

    if len(FAMILIES) != 30:
        fail(f"expected 30 families, found {len(FAMILIES)}")
    if len(mapped) != 99 or len(set(mapped)) != 99:
        fail(f"expected 99 unique legacy ids, found {len(mapped)}")

    missing = sorted(set(legacy) - set(mapped))
    extra = sorted(set(mapped) - set(legacy))
    if missing or extra:
        fail(f"coverage mismatch: missing={missing} extra={extra}")

    families = {"schema": 1, "families": families_payload}
    aliases = {"schema": 1, "aliases": alias}

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    (OUT_DIR / "families.json").write_text(
        json.dumps(families, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8")
    (OUT_DIR / "aliases.json").write_text(
        json.dumps(aliases, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8")
    print(f"families={len(FAMILIES)} variants={len(mapped)} "
          f"aliases={len(alias)} -> {OUT_DIR}")


if __name__ == "__main__":
    main()
