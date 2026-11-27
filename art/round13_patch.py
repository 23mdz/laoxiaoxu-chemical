"""Round 13: thermal decompositions, chlor-alkali chain, electrolytic refining."""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

SUBSTANCES = '''


SUBSTANCES += [
    ("sodium_hypochlorite", "NaClO", "Sodium Hypochlorite", "\\u6b21\\u6c2f\\u9178\\u94a0", "liquid", "#e8f4c8", 1.11, 74.44, -6, 111, ["corrosive"]),
]
'''

REACTIONS = {
    "reactions": [
        {
            "id": "hydrogen_chloride_synthesis", "name_en": "Synthesis of Hydrogen Chloride", "name_zh": "氢气与氯气合成氯化氢",
            "inputs": [{"id": "hydrogen", "grams": 2.0}, {"id": "chlorine", "grams": 71.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 250, "requires_heat": True, "duration_ticks": 300,
            "outputs": [{"id": "hydrogen_chloride", "grams": 73.0, "purity": 0.95}],
        },
        {
            "id": "hydrochloric_acid_synthesis", "name_en": "Hydrochloric Acid from HCl Gas", "name_zh": "氯化氢溶于水",
            "inputs": [{"id": "hydrogen_chloride", "grams": 36.5}, {"id": "water", "grams": 18.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 200,
            "outputs": [{"id": "hydrochloric_acid", "grams": 54.5, "purity": 0.67}],
        },
        {
            "id": "bleach_formation", "name_en": "Bleach (Cold Dilute Alkali)", "name_zh": "氯碱制漂白液",
            "inputs": [{"id": "chlorine", "grams": 71.0}, {"id": "sodium_hydroxide", "grams": 80.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "max_temperature": 40,
            "duration_ticks": 300,
            "outputs": [{"id": "sodium_hypochlorite", "grams": 74.4, "purity": 0.9},
                        {"id": "sodium_chloride", "grams": 58.5, "purity": 0.9},
                        {"id": "water", "grams": 18.0, "purity": 1.0}],
        },
        {
            "id": "sodium_bicarbonate_decomposition", "name_en": "Thermal Decomposition of Baking Soda",
            "name_zh": "碳酸氢钠受热分解",
            "inputs": [{"id": "sodium_bicarbonate", "grams": 168.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 100, "requires_heat": True,
            "duration_ticks": 400,
            "outputs": [{"id": "sodium_carbonate", "grams": 106.0, "purity": 0.95},
                        {"id": "carbon_dioxide", "grams": 44.0, "purity": 1.0},
                        {"id": "water", "grams": 18.0, "purity": 1.0}],
        },
        {
            "id": "hydrogen_peroxide_decomposition", "name_en": "Decomposition of Hydrogen Peroxide",
            "name_zh": "过氧化氢分解",
            "inputs": [{"id": "hydrogen_peroxide", "grams": 68.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 60, "requires_heat": True,
            "duration_ticks": 300,
            "outputs": [{"id": "water", "grams": 36.0, "purity": 1.0},
                        {"id": "oxygen", "grams": 32.0, "purity": 1.0}],
        },
        {
            "id": "ammonium_nitrate_decomposition", "name_en": "Thermal Decomposition of Ammonium Nitrate",
            "name_zh": "硝酸铵受热分解",
            "inputs": [{"id": "ammonium_nitrate", "grams": 80.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 200, "requires_heat": True,
            "duration_ticks": 300,
            "outputs": [{"id": "nitrous_oxide", "grams": 44.0, "purity": 1.0},
                        {"id": "water", "grams": 36.0, "purity": 1.0}],
        },
        {
            "id": "copper_refining", "name_en": "Electrolytic Refining of Copper", "name_zh": "电解精炼铜",
            "op": "refine",
            "vessel_flags": ["REACTOR", "ELECTROLYSES"], "min_temperature": 20, "duration_ticks": 400,
        },
    ]
}


def main() -> None:
    data_gen = ROOT / "art" / "data_gen.py"
    text = data_gen.read_text(encoding="utf-8")
    if "sodium_hypochlorite" not in text:
        marker = 'if __name__ == "__main__":'
        idx = text.find(marker)
        text = text[:idx] + SUBSTANCES.strip() + "\n\n\n" + text[idx:]
        data_gen.write_text(text, encoding="utf-8")
        print("appended sodium hypochlorite")
    else:
        print("substances already present")

    out = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions" / "round13.json"
    out.write_text(json.dumps(REACTIONS, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("wrote round13.json reactions:", len(REACTIONS["reactions"]))


if __name__ == "__main__":
    main()
