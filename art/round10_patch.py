"""Round 10 data: more organic reactions (Claisen, peptide bond, acylation, ester hydrolysis)."""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

EXTRA_SUBSTANCES = '''


SUBSTANCES += [
    ("ethyl_acetoacetate", "C6H10O3", "Ethyl Acetoacetate", "乙酰乙酸乙酯", "liquid", "#f0ece0", 1.02, 130.14, -45, 181, ["flammable"]),
    ("glycylglycine", "C4H8N2O3", "Glycylglycine", "甘氨酰甘氨酸（二肽）", "solid", "#f8f8f8", 1.34, 132.12, 260, 260, []),
    ("acetyl_chloride", "C2H3ClO", "Acetyl Chloride", "乙酰氯", "liquid", "#e8f0e8", 1.10, 78.50, -112, 52, ["corrosive", "flammable"]),
    ("acetophenone", "C8H8O", "Acetophenone", "苯乙酮", "liquid", "#f0ece0", 1.03, 120.15, 20, 202, []),
]
'''

REACTIONS = {
    "reactions": [
        {
            "id": "claisen_condensation", "name_en": "Claisen Condensation", "name_zh": "克莱森缩合",
            "inputs": [{"id": "ethyl_acetate", "grams": 88.1, "min_purity": 0.9},
                       {"id": "sodium_ethoxide", "grams": 68.1, "min_purity": 0.85}],
            "vessel_flags": ["REACTOR"], "min_temperature": 60, "max_temperature": 150,
            "requires_heat": True, "duration_ticks": 600,
            "outputs": [{"id": "ethyl_acetoacetate", "grams": 130.1, "purity": 0.8},
                        {"id": "ethanol", "grams": 46.1, "purity": 0.8}],
        },
        {
            "id": "peptide_bond", "name_en": "Peptide Bond Formation", "name_zh": "成肽键",
            "inputs": [{"id": "glycine", "grams": 75.1}, {"id": "glycine", "grams": 75.1}],
            "vessel_flags": ["REACTOR"], "min_temperature": 150, "max_temperature": 250,
            "requires_heat": True, "duration_ticks": 900,
            "outputs": [{"id": "glycylglycine", "grams": 132.1, "purity": 0.8},
                        {"id": "water", "grams": 18.0, "purity": 1.0}],
        },
        {
            "id": "friedel_crafts_acylation", "name_en": "Friedel-Crafts Acylation", "name_zh": "傅-克酰基化",
            "inputs": [{"id": "benzene", "grams": 78.1, "min_purity": 0.9},
                       {"id": "acetyl_chloride", "grams": 78.5, "min_purity": 0.9}],
            "catalysts": [{"id": "iron_trichloride", "grams": 1.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 20, "max_temperature": 60,
            "duration_ticks": 600,
            "outputs": [{"id": "acetophenone", "grams": 120.1, "purity": 0.85},
                        {"id": "hydrogen_chloride", "grams": 36.5, "purity": 1.0}],
        },
        {
            "id": "ester_hydrolysis_acid", "name_en": "Acid Hydrolysis of an Ester", "name_zh": "酯的酸水解",
            "inputs": [{"id": "ethyl_acetate", "grams": 88.1}, {"id": "water", "grams": 18.0}],
            "catalysts": [{"id": "sulfuric_acid", "grams": 5.0, "min_purity": 0.9}],
            "vessel_flags": ["REACTOR"], "min_temperature": 80, "max_temperature": 150,
            "requires_heat": True, "duration_ticks": 700,
            "outputs": [{"id": "ethanol", "grams": 46.1, "purity": 0.85},
                        {"id": "acetic_acid", "grams": 60.1, "purity": 0.85}],
        },
    ]
}


def main() -> None:
    data_gen = ROOT / "art" / "data_gen.py"
    text = data_gen.read_text(encoding="utf-8")
    if "ethyl_acetoacetate" not in text:
        marker = 'if __name__ == "__main__":'
        idx = text.find(marker)
        assert idx > 0, "main guard not found"
        text = text[:idx] + EXTRA_SUBSTANCES.strip() + "\n\n\n" + text[idx:]
        data_gen.write_text(text, encoding="utf-8")
        print("appended round-10 substances")
    else:
        print("round-10 substances already present")

    out = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions" / "round10.json"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps(REACTIONS, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("wrote", out.name, "reactions:", len(REACTIONS["reactions"]))


if __name__ == "__main__":
    main()
