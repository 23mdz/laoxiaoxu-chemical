"""Round 12 data: electrolysis cell apparatus, chlorine, electrolysis reactions, indicators."""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA_GEN = ROOT / "art" / "data_gen.py"
MCGEN = ROOT / "art" / "mcgen.py"

# --------------------------------------------------------------- apparatus row
CELL_ROW = '''    ("electrolysis_cell", "Electrolysis Cell", "\\u7535\\u89e3\\u69fd", "electrolysis_cell", 1000,
     [1000, 5000, 10000, 50000, 100000], ["REACTOR", "MIXES", "ELECTROLYSES", "PLACEABLE"], "#cfe9f5",
     "glass electrolysis cell with two electrode plates"),
'''


def patch_data_gen() -> None:
    text = DATA_GEN.read_text(encoding="utf-8")
    if "electrolysis_cell" not in text:
        marker = '    ("pump", "Pump", '
        idx = text.find(marker)
        assert idx > 0, "pump row not found"
        end = text.find("\n]", idx)
        text = text[:end + 1] + "\n" + CELL_ROW + text[end + 1:]
        DATA_GEN.write_text(text, encoding="utf-8")
        print("apparatus row added")

    subs = '''

SUBSTANCES += [
    ("chlorine", "Cl2", "Chlorine", "\\u6c2f\\u6c14", "gas", "#d8f0b8", 0.00321, 70.90, -101, -34, ["toxic", "corrosive"]),
]
'''
    if "chlorine" not in text or '"chlorine"' not in text:
        if "chlorine" not in text:
            marker = 'if __name__ == "__main__":'
            idx = text.find(marker)
            text = text[:idx] + subs.strip() + "\n\n\n" + text[idx:]
            DATA_GEN.write_text(text, encoding="utf-8")
            print("chlorine substance added")


def patch_mcgen() -> None:
    text = MCGEN.read_text(encoding="utf-8")
    if "shape_electrolysis_cell" in text:
        print("electrolysis shape already present")
        return
    shape_fn = '''

def shape_electrolysis_cell(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    """Glass tank with two electrode plates and electrolyte."""
    color = s["color"]
    ink = darken(color, 0.45)
    box(5, 5, size - 6, size - 7)
    d.rectangle([5, 5, 12, size - 7], fill=ink)
    d.rectangle([size - 13, 5, size - 6, size - 7], fill=ink)
    d.rectangle([5, 5, 12, size - 7], outline=darken(color, 0.6))
    d.rectangle([size - 13, 5, size - 6, size - 7], outline=darken(color, 0.6))
    box(5, 5, size - 6, size - 7)
    # electrolyte
    light = lighten(color, 0.35)
    d.rectangle([13, size // 2 + 2, size - 14, size - 8], fill=light)
    # graphite cathode and copper anode plates suspended from the top
    d.rectangle([size // 3 - 3, 7, size // 3 + 2, size // 2 + 6], fill=(70, 70, 75))
    d.rectangle([2 * size // 3 - 2, 7, 2 * size // 3 + 3, size // 2 + 6], fill=(198, 120, 70))
    # bubbles
    d.point([(size // 3, size // 2), (size // 3 + 4, size // 2 + 6), (2 * size // 3, size // 2),
             (2 * size // 3 - 4, size // 2 + 4)])
'''
    marker = "SHAPES = {"
    idx = text.find(marker)
    assert idx > 0, "SHAPES dict not found"
    text = text[:idx] + shape_fn.strip() + "\n\n\n" + text[idx:]
    text = text.replace('    "gas_bottle": shape_gas_bottle,',
                        '    "gas_bottle": shape_gas_bottle,\n    "electrolysis_cell": shape_electrolysis_cell,')
    MCGEN.write_text(text, encoding="utf-8")
    print("electrolysis shape added")


REACTIONS = {
    "reactions": [
        {
            "id": "water_electrolysis", "name_en": "Electrolysis of Water", "name_zh": "电解水",
            "inputs": [{"id": "water", "grams": 36.0}],
            "vessel_flags": ["REACTOR", "ELECTROLYSES"], "min_temperature": 20, "duration_ticks": 500,
            "outputs": [{"id": "hydrogen", "grams": 4.0, "purity": 1.0},
                        {"id": "oxygen", "grams": 32.0, "purity": 1.0}],
        },
        {
            "id": "copper_sulfate_electrolysis", "name_en": "Electrolysis of Copper Sulfate",
            "name_zh": "电解硫酸铜溶液",
            "inputs": [{"id": "copper_sulfate", "grams": 319.2}, {"id": "water", "grams": 36.0}],
            "vessel_flags": ["REACTOR", "ELECTROLYSES"], "min_temperature": 20, "duration_ticks": 700,
            "outputs": [{"id": "copper", "grams": 127.1, "purity": 0.95},
                        {"id": "oxygen", "grams": 32.0, "purity": 1.0},
                        {"id": "sulfuric_acid", "grams": 196.2, "purity": 0.5}],
        },
        {
            "id": "molten_salt_electrolysis", "name_en": "Electrolysis of Molten Salt", "name_zh": "电解熔融盐",
            "inputs": [{"id": "sodium_chloride", "grams": 117.0}],
            "vessel_flags": ["REACTOR", "ELECTROLYSES"], "min_temperature": 800,
            "requires_heat": True, "duration_ticks": 800,
            "outputs": [{"id": "sodium", "grams": 46.0, "purity": 0.9},
                        {"id": "chlorine", "grams": 71.0, "purity": 1.0}],
        },
        {
            "id": "brine_electrolysis", "name_en": "Electrolysis of Brine", "name_zh": "电解食盐水",
            "inputs": [{"id": "sodium_chloride", "grams": 117.0}, {"id": "water", "grams": 36.0}],
            "vessel_flags": ["REACTOR", "ELECTROLYSES"], "min_temperature": 20, "duration_ticks": 700,
            "outputs": [{"id": "sodium_hydroxide", "grams": 80.0, "purity": 0.9},
                        {"id": "hydrogen", "grams": 2.0, "purity": 1.0},
                        {"id": "chlorine", "grams": 71.0, "purity": 1.0}],
        },
    ]
}

INDICATORS = [
    {"id": "phenolphthalein", "acid_color": "colorless", "base_color": "pink",
     "transition_ph": 8.2, "name_en": "Phenolphthalein", "name_zh": "酚酞"},
    {"id": "methyl_orange", "acid_color": "red", "base_color": "yellow",
     "transition_ph": 3.1, "name_en": "Methyl Orange", "name_zh": "甲基橙"},
    {"id": "litmus_paper", "acid_color": "red", "base_color": "blue",
     "transition_ph": 7.0, "name_en": "Litmus Paper", "name_zh": "石蕊试纸"},
    {"id": "universal_indicator", "acid_color": "red", "base_color": "violet",
     "transition_ph": 7.0, "name_en": "Universal Indicator", "name_zh": "通用指示剂"},
]


def main() -> None:
    patch_data_gen()
    patch_mcgen()

    rx = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions" / "round12.json"
    rx.write_text(json.dumps(REACTIONS, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    ind = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "indicators"
    ind.mkdir(parents=True, exist_ok=True)
    (ind / "builtin.json").write_text(json.dumps({"indicators": INDICATORS}, indent=2, ensure_ascii=False) + "\n",
                                      encoding="utf-8")
    print("wrote electrolysis reactions and indicator data")


if __name__ == "__main__":
    main()
