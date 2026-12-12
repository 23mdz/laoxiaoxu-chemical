#!/usr/bin/env python3
"""Generate the P1 apparatus family/alias tables from the legacy builtin list.

The 36-family split is the conservative baseline: 29 glassware families plus
the seven machines (each machine stays a single verb).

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
# Names are player-facing: the English label mirrors the legacy snake_case
# title, the Chinese label is the common laboratory term players recognise.
FAMILIES: list[tuple[str, str, str, list[str]]] = [
    ("test_tube", "Test Tube", "试管",
     ["test_tube", "graduated_tube", "stoppered_tube",
      "centrifuge_tube", "colorimetric_tube"]),
    ("beaker", "Beaker", "烧杯",
     ["beaker", "tall_beaker"]),
    ("flask", "Flask", "烧瓶",
     ["round_flask", "multi_neck_flask", "flat_flask", "erlenmeyer",
      "iodine_flask", "kjeldahl_flask", "distillation_flask",
      "pear_flask", "volumetric_flask", "filter_flask",
      "suction_flask"]),
    ("retort", "Retort", "曲颈甑",
     ["retort"]),
    ("dish", "Dish", "蒸发皿",
     ["evaporating_dish", "petri_dish", "watch_glass",
      "crystallizing_dish"]),
    ("cylinder", "Cylinder", "量筒",
     ["measuring_cylinder", "measuring_cup"]),
    ("bottle", "Bottle", "试剂瓶",
     ["reagent_bottle", "fine_mouth_bottle", "wide_mouth_bottle",
      "bottom_drain_bottle", "brown_bottle", "drop_bottle",
      "wash_bottle", "weighing_bottle"]),
    ("gas_bottle", "Gas Bottle", "集气瓶",
     ["gas_bottle", "gas_wash_bottle", "gas_drying_bottle",
      "dewar_flask"]),
    ("gas_generator", "Gas Generator", "气体发生器",
     ["gas_generator", "kipp_generator"]),
    ("desiccator", "Desiccator", "干燥器",
     ["desiccator", "vacuum_desiccator"]),
    ("pipette", "Pipette", "移液管",
     ["pipette", "graduated_pipette", "one_mark_pipette"]),
    ("burette", "Burette", "滴定管",
     ["burette", "acid_burette", "alkali_burette", "micro_burette",
      "semimicro_burette"]),
    ("dropper", "Dropper", "滴管",
     ["dropper"]),
    ("gauge", "Gauge", "测量计",
     ["thermometer", "hydrometer", "saccharimeter"]),
    ("balance", "Balance", "天平",
     ["balance"]),
    ("indicator", "Indicator", "指示剂",
     ["litmus_paper", "phenolphthalein", "methyl_orange"]),
    ("condenser", "Condenser", "冷凝管",
     ["condenser", "liebig_condenser", "allihn_condenser",
      "coil_condenser", "air_condenser"]),
    ("fractionating_column", "Fractionating Column", "分馏柱",
     ["fractionating_tube", "fractionating_column",
      "rectifying_column"]),
    ("drying_tube", "Drying Tube", "干燥管",
     ["drying_tube", "drying_tower"]),
    ("connecting_tube", "Connecting Tube", "连接管",
     ["connecting_tube", "siphon"]),
    ("branch_tube", "Branch Tube", "三通管",
     ["y_tube", "t_tube"]),
    ("stopper", "Stopper", "塞子",
     ["stopper", "glass_stopper"]),
    ("valve", "Valve", "阀门",
     ["valve"]),
    ("distilling_head", "Distilling Head", "蒸馏头",
     ["distilling_head", "fractionating_head",
      "thermometer_adapter", "receiver_adapter"]),
    ("connector", "Connector", "接头",
     ["connector"]),
    ("funnel", "Funnel", "漏斗",
     ["funnel", "glass_funnel", "fritted_funnel",
      "buchner_funnel"]),
    ("filter", "Filter", "滤器",
     ["fritted_filter_ball", "fritted_filter"]),
    ("separating_funnel", "Separating Funnel", "分液漏斗",
     ["separating_funnel", "globe_sep_funnel",
      "pear_sep_funnel", "cylindrical_sep_funnel",
      "drop_funnel", "pressure_equalizing_funnel"]),
    ("stir_rod", "Stir Rod", "搅拌棒",
     ["stir_rod"]),
    ("alcohol_lamp", "Alcohol Lamp", "酒精灯",
     ["alcohol_lamp"]),
    ("mortar", "Mortar", "研钵",
     ["mortar"]),
    ("heating_mantle", "Heating Mantle", "加热套",
     ["heating_mantle"]),
    ("magnetic_stirrer", "Magnetic Stirrer", "磁力搅拌器",
     ["magnetic_stirrer"]),
    ("compressor", "Compressor", "压缩机",
     ["compressor"]),
    ("pump", "Pump", "泵",
     ["pump"]),
    ("electrolysis_cell", "Electrolysis Cell", "电解槽",
     ["electrolysis_cell"]),
]


def check_names() -> None:
    """Every family carries a player-facing English and Chinese name."""
    for family, name_en, name_zh, _ in FAMILIES:
        if not name_en.strip() or not name_zh.strip():
            fail(f"family {family} is missing a bilingual name")
    english = [name_en for _, name_en, _, _ in FAMILIES]
    chinese = [name_zh for _, _, name_zh, _ in FAMILIES]
    if len(set(english)) != len(english) or len(set(chinese)) != len(chinese):
        fail("family names must be unique per language")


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
    for family, name_en, name_zh, variants in FAMILIES:
        if not variants:
            fail(f"family {family} has no variants")
        families_payload.append({"id": family, "name_en": name_en,
                                 "name_zh": name_zh, "variants": variants})
        for variant in variants:
            if variant in alias:
                fail(f"legacy id {variant} assigned more than once")
            alias[variant] = {"family": family, "variant": variant}
            mapped.append(variant)

    if len(FAMILIES) != 36:
        fail(f"expected 36 families, found {len(FAMILIES)}")
    if len(mapped) != 99 or len(set(mapped)) != 99:
        fail(f"expected 99 unique legacy ids, found {len(mapped)}")
    check_names()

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
