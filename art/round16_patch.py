"""Round 16: aspirin, phenyl acetate, haloarene hydrolysis, amide dehydration."""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "src" / "main" / "resources" / "data" / "chemical"

SUBSTANCES = '''


SUBSTANCES += [
    ("phenyl_acetate", "C8H8O2", "Phenyl Acetate", "\\u4e59\\u9178\\u82ef\\u916f", "liquid", "#f0ecd8", 1.08, 136.15, -30, 196, []),
    ("acetylsalicylic_acid", "C9H8O4", "Acetylsalicylic Acid (Aspirin)", "\\u4e59\\u9170\\u6c34\\u6768\\u9178\\uff08\\u963f\\u53f8\\u5339\\u6797\\uff09", "solid", "#f8f8f4", 1.40, 180.16, 136, 140, []),
]
'''

REACTIONS = {
    "reactions": [
        {
            "id": "aspirin_synthesis", "name_en": "Aspirin Synthesis", "name_zh": "阿司匹林合成",
            "inputs": [{"id": "salicylic_acid", "grams": 138.1}, {"id": "acetic_anhydride", "grams": 102.1}],
            "catalysts": [{"id": "sulfuric_acid", "grams": 3.0, "min_purity": 0.9}],
            "vessel_flags": ["REACTOR"], "min_temperature": 50, "max_temperature": 100,
            "requires_heat": True, "duration_ticks": 600,
            "outputs": [{"id": "acetylsalicylic_acid", "grams": 180.2, "purity": 0.95},
                        {"id": "acetic_acid", "grams": 60.1, "purity": 0.85}],
        },
        {
            "id": "phenyl_acetate_synthesis", "name_en": "Esterification of Phenol", "name_zh": "苯酚酯化",
            "inputs": [{"id": "phenol", "grams": 94.1}, {"id": "acetic_acid", "grams": 60.1}],
            "catalysts": [{"id": "sulfuric_acid", "grams": 3.0, "min_purity": 0.9}],
            "vessel_flags": ["REACTOR"], "min_temperature": 80, "max_temperature": 150,
            "requires_heat": True, "duration_ticks": 700,
            "outputs": [{"id": "phenyl_acetate", "grams": 136.2, "purity": 0.85},
                        {"id": "water", "grams": 18.0, "purity": 1.0}],
        },
        {
            "id": "chlorobenzene_hydrolysis", "name_en": "Hydrolysis of Chlorobenzene", "name_zh": "氯苯水解制苯酚",
            "inputs": [{"id": "chlorobenzene", "grams": 112.6}, {"id": "sodium_hydroxide", "grams": 40.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 300, "max_temperature": 400,
            "requires_heat": True, "duration_ticks": 900,
            "outputs": [{"id": "phenol", "grams": 94.1, "purity": 0.9},
                        {"id": "sodium_chloride", "grams": 58.5, "purity": 0.9}],
        },
        {
            "id": "amide_dehydration", "name_en": "Dehydration of an Amide", "name_zh": "酰胺脱水制腈",
            "inputs": [{"id": "acetamide", "grams": 59.1}],
            "catalysts": [{"id": "sulfuric_acid", "grams": 5.0, "min_purity": 0.9}],
            "vessel_flags": ["REACTOR"], "min_temperature": 200, "max_temperature": 300,
            "requires_heat": True, "duration_ticks": 600,
            "outputs": [{"id": "acetonitrile", "grams": 41.1, "purity": 0.85},
                        {"id": "water", "grams": 18.0, "purity": 1.0}],
        },
    ]
}


def main() -> None:
    data_gen = ROOT / "art" / "data_gen.py"
    text = data_gen.read_text(encoding="utf-8")
    if "phenyl_acetate" not in text:
        marker = 'if __name__ == "__main__":'
        idx = text.find(marker)
        text = text[:idx] + SUBSTANCES.strip() + "\n\n\n" + text[idx:]
        data_gen.write_text(text, encoding="utf-8")
        print("appended phenyl acetate + aspirin")

    (DATA / "reactions" / "round16.json").write_text(
        json.dumps(REACTIONS, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("wrote round16 reactions:", len(REACTIONS["reactions"]))


if __name__ == "__main__":
    main()
