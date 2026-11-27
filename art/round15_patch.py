"""Round 15: more organic reactions + data-driven thermal decomposition rules."""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "src" / "main" / "resources" / "data" / "chemical"

SUBSTANCES = '''


SUBSTANCES += [
    ("crotonaldehyde", "C4H6O", "Crotonaldehyde", "\\u5df4\\u8c46\\u919b", "liquid", "#f0e8d0", 0.85, 70.09, -76, 104, ["toxic", "flammable"]),
]
'''

REACTIONS = {
    "reactions": [
        {
            "id": "ammonolysis_ester", "name_en": "Ammonolysis of an Ester", "name_zh": "酯的氨解",
            "inputs": [{"id": "ethyl_acetate", "grams": 88.1}, {"id": "ammonia", "grams": 17.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "max_temperature": 60,
            "duration_ticks": 400,
            "outputs": [{"id": "acetamide", "grams": 59.1, "purity": 0.9},
                        {"id": "ethanol", "grams": 46.1, "purity": 0.85}],
        },
        {
            "id": "ethene_bromination", "name_en": "Bromination of Ethene", "name_zh": "乙烯加成溴",
            "inputs": [{"id": "ethene", "grams": 28.1}, {"id": "bromine", "grams": 159.8}],
            "vessel_flags": ["REACTOR"], "min_temperature": 20, "duration_ticks": 200,
            "outputs": [{"id": "dibromoethane", "grams": 187.9, "purity": 0.95}],
        },
        {
            "id": "aldol_condensation", "name_en": "Aldol Condensation", "name_zh": "羟醛缩合",
            "inputs": [{"id": "acetaldehyde", "grams": 88.1}],
            "catalysts": [{"id": "sodium_hydroxide", "grams": 4.0, "min_purity": 0.9}],
            "vessel_flags": ["REACTOR"], "min_temperature": 60, "max_temperature": 120,
            "requires_heat": True, "duration_ticks": 600,
            "outputs": [{"id": "crotonaldehyde", "grams": 70.1, "purity": 0.85},
                        {"id": "water", "grams": 18.0, "purity": 1.0}],
        },
        {
            "id": "isopropanol_oxidation", "name_en": "Oxidation of Isopropanol", "name_zh": "异丙醇氧化制丙酮",
            "inputs": [{"id": "isopropanol", "grams": 60.1}, {"id": "oxygen", "grams": 16.0}],
            "catalysts": [{"id": "copper", "grams": 1.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 250, "requires_heat": True,
            "duration_ticks": 500,
            "outputs": [{"id": "acetone", "grams": 58.1, "purity": 0.85},
                        {"id": "water", "grams": 18.0, "purity": 1.0}],
        },
    ]
}

DECOMPOSITION = {
    "note": "A substance held above this temperature decomposes (unless a real reaction consumes it first).",
    "rules": [
        {"substance": "nitric_acid", "above_celsius": 90,
         "outputs": [{"id": "nitrogen_dioxide", "grams": 46.0}, {"id": "oxygen", "grams": 8.0},
                     {"id": "water", "grams": 18.0}], "min_purity": 0.5, "grams_per_tick": 1.0},
        {"substance": "urea", "above_celsius": 160,
         "outputs": [{"id": "ammonia", "grams": 17.0}, {"id": "carbon_dioxide", "grams": 44.0}],
         "grams_per_tick": 0.5},
        {"substance": "oxalic_acid", "above_celsius": 160,
         "outputs": [{"id": "formic_acid", "grams": 46.0}, {"id": "carbon_dioxide", "grams": 44.0}],
         "grams_per_tick": 0.5},
    ]
}


def main() -> None:
    data_gen = ROOT / "art" / "data_gen.py"
    text = data_gen.read_text(encoding="utf-8")
    if "crotonaldehyde" not in text:
        marker = 'if __name__ == "__main__":'
        idx = text.find(marker)
        text = text[:idx] + SUBSTANCES.strip() + "\n\n\n" + text[idx:]
        data_gen.write_text(text, encoding="utf-8")
        print("appended crotonaldehyde")

    (DATA / "reactions" / "round15.json").write_text(
        json.dumps(REACTIONS, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (DATA / "rules" / "decomposition.json").write_text(
        json.dumps(DECOMPOSITION, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("wrote organic reactions and decomposition rules")


if __name__ == "__main__":
    main()
