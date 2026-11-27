"""Round 10 (part 2): metal activity series + displacement pairs."""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

ACTIVITY = {
    "note": "Standard electrode activity order (most reactive first). A metal can displace any metal that appears after it.",
    "series": [
        {"metal": "caesium", "activity": 1},
        {"metal": "potassium", "activity": 2},
        {"metal": "sodium", "activity": 3},
        {"metal": "calcium", "activity": 4},
        {"metal": "magnesium", "activity": 5},
        {"metal": "aluminium", "activity": 6},
        {"metal": "zinc", "activity": 7},
        {"metal": "iron", "activity": 8},
        {"metal": "nickel", "activity": 9},
        {"metal": "lead", "activity": 10},
        {"metal": "hydrogen", "activity": 11},
        {"metal": "copper", "activity": 12},
        {"metal": "silver", "activity": 13},
        {"metal": "gold", "activity": 14},
    ],
}

DISPLACEMENT = {
    "reactions": [
        {
            "id": "copper_silver_nitrate", "name_en": "Copper + Silver Nitrate", "name_zh": "铜置换银",
            "inputs": [{"id": "copper", "grams": 63.5}, {"id": "silver_nitrate", "grams": 339.8}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 400,
            "outputs": [{"id": "copper_nitrate", "grams": 187.6, "purity": 0.9},
                        {"id": "silver", "grams": 215.8, "purity": 0.95}],
        },
        {
            "id": "aluminium_copper_sulfate", "name_en": "Aluminium + Copper Sulfate", "name_zh": "铝置换铜",
            "inputs": [{"id": "aluminium", "grams": 27.0}, {"id": "copper_sulfate", "grams": 159.6}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 400,
            "outputs": [{"id": "aluminium_sulfate", "grams": 342.2, "purity": 0.9},
                        {"id": "copper", "grams": 63.5, "purity": 0.95}],
        },
        {
            "id": "iron_silver_nitrate", "name_en": "Iron + Silver Nitrate", "name_zh": "铁置换银",
            "inputs": [{"id": "iron", "grams": 55.8}, {"id": "silver_nitrate", "grams": 339.8}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 400,
            "outputs": [{"id": "iron_nitrate", "grams": 241.9, "purity": 0.85},
                        {"id": "silver", "grams": 215.8, "purity": 0.95}],
        },
    ]
}

SUBSTANCES = '''


SUBSTANCES += [
    ("aluminium_sulfate", "Al2(SO4)3", "Aluminium Sulfate", "硫酸铝", "solid", "#f8f8f8", 2.67, 342.15, 770, 770, []),
    ("iron_nitrate", "Fe(NO3)3", "Iron(III) Nitrate", "硝酸铁", "solid", "#e8d8c8", 1.68, 241.86, 47, 47, ["corrosive"]),
]
'''


def main() -> None:
    data = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "activity"
    data.mkdir(parents=True, exist_ok=True)
    (data / "series.json").write_text(
        json.dumps(ACTIVITY, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions" / "round10b.json"
     ).write_text(json.dumps(DISPLACEMENT, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    data_gen = ROOT / "art" / "data_gen.py"
    text = data_gen.read_text(encoding="utf-8")
    if "aluminium_sulfate" not in text:
        marker = 'if __name__ == "__main__":'
        idx = text.find(marker)
        text = text[:idx] + SUBSTANCES.strip() + "\n\n\n" + text[idx:]
        data_gen.write_text(text, encoding="utf-8")
        print("appended displacement substances")
    else:
        print("displacement substances already present")
    print("wrote activity series and displacement reactions")


if __name__ == "__main__":
    main()
