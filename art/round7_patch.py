"""Round 7 data patch: extra substances + industrial/common-sense reactions.

Run:  python art/round7_patch.py && python art/data_gen.py
"""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

EXTRA_SUBSTANCES = '''


SUBSTANCES += [
    ("sulfur_trioxide", "SO3", "Sulfur Trioxide", "三氧化硫", "liquid", "#f0f0e8", 1.92, 80.06, 17, 45, ["corrosive"]),
    ("sulfurous_acid", "H2SO3", "Sulfurous Acid", "亚硫酸", "liquid", "#e8f0e8", 1.41, 82.08, -5, 104, ["acid"]),
]
'''

REACTIONS = {
    "reactions": [
        {
            "id": "lime_slaking", "name_en": "Slaking of Quicklime", "name_zh": "生石灰消化",
            "inputs": [{"id": "calcium_oxide", "grams": 56.1}, {"id": "water", "grams": 18.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 200,
            "outputs": [{"id": "calcium_hydroxide", "grams": 74.1, "purity": 0.95}],
        },
        {
            "id": "limestone_calcination", "name_en": "Calcination of Limestone", "name_zh": "石灰石煅烧",
            "inputs": [{"id": "calcium_carbonate", "grams": 100.1}],
            "vessel_flags": ["REACTOR"], "min_temperature": 900, "requires_heat": True, "duration_ticks": 600,
            "outputs": [{"id": "calcium_oxide", "grams": 56.1, "purity": 0.9},
                        {"id": "carbon_dioxide", "grams": 44.0, "purity": 1.0}],
        },
        {
            "id": "sulfur_dioxide_oxidation", "name_en": "Contact Process Step 1", "name_zh": "二氧化硫催化氧化",
            "inputs": [{"id": "sulfur_dioxide", "grams": 64.1}, {"id": "oxygen", "grams": 16.0}],
            "catalysts": [{"id": "iron_trichloride", "grams": 1.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 400, "requires_heat": True, "duration_ticks": 600,
            "outputs": [{"id": "sulfur_trioxide", "grams": 80.1, "purity": 0.9}],
        },
        {
            "id": "sulfur_trioxide_hydration", "name_en": "Contact Process Step 2", "name_zh": "三氧化硫吸收",
            "inputs": [{"id": "sulfur_trioxide", "grams": 80.1}, {"id": "water", "grams": 18.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 200,
            "outputs": [{"id": "sulfuric_acid", "grams": 98.1, "purity": 0.95}],
        },
        {
            "id": "nitrogen_dioxide_water", "name_en": "NO2 + Water", "name_zh": "二氧化氮与水",
            "inputs": [{"id": "nitrogen_dioxide", "grams": 138.0}, {"id": "water", "grams": 36.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 300,
            "outputs": [{"id": "nitric_acid", "grams": 126.0, "purity": 0.68},
                        {"id": "nitric_oxide", "grams": 30.0, "purity": 1.0}],
        },
        {
            "id": "carbon_monoxide_combustion", "name_en": "Combustion of Carbon Monoxide", "name_zh": "一氧化碳燃烧",
            "inputs": [{"id": "carbon_monoxide", "grams": 28.0}, {"id": "oxygen", "grams": 16.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 300, "requires_heat": True, "duration_ticks": 100,
            "outputs": [{"id": "carbon_dioxide", "grams": 44.0, "purity": 1.0}],
        },
        {
            "id": "sulfur_dioxide_water", "name_en": "Sulfurous Acid", "name_zh": "二氧化硫溶于水",
            "inputs": [{"id": "sulfur_dioxide", "grams": 64.1}, {"id": "water", "grams": 18.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 200,
            "outputs": [{"id": "sulfurous_acid", "grams": 82.1, "purity": 0.9}],
        },
        {
            "id": "chloroethane_hydrolysis", "name_en": "Hydrolysis of Chloroethane", "name_zh": "氯乙烷水解",
            "inputs": [{"id": "chloroethane", "grams": 64.5, "min_purity": 0.9},
                       {"id": "sodium_hydroxide", "grams": 40.0, "min_purity": 0.9}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "max_temperature": 60,
            "duration_ticks": 400,
            "outputs": [{"id": "ethanol", "grams": 46.1, "purity": 0.85},
                        {"id": "sodium_chloride", "grams": 58.5, "purity": 0.9}],
        },
        {
            "id": "sodium_water", "name_en": "Sodium + Water", "name_zh": "钠与水反应",
            "inputs": [{"id": "sodium", "grams": 46.0}, {"id": "water", "grams": 36.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 20, "duration_ticks": 100,
            "outputs": [{"id": "sodium_hydroxide", "grams": 80.0, "purity": 0.9},
                        {"id": "hydrogen", "grams": 2.0, "purity": 1.0}],
        },
    ]
}


def main() -> None:
    data_gen = ROOT / "art" / "data_gen.py"
    text = data_gen.read_text(encoding="utf-8")
    if "SUBSTANCES += [" not in text:
        data_gen.write_text(text.rstrip() + EXTRA_SUBSTANCES, encoding="utf-8")
        print("appended substance block")
    else:
        print("substance block already present")

    out = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions" / "round7.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(REACTIONS, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("wrote", out.name, "reactions:", len(REACTIONS["reactions"]))


if __name__ == "__main__":
    main()
