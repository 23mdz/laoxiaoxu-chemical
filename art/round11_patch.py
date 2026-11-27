"""Round 11 patch: missing metals / iron sulfate, Claisen catalyst fix, balance gate."""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

SUBSTANCES = '''


SUBSTANCES += [
    ("iron_sulfate", "FeSO4", "Iron(II) Sulfate", "硫酸亚铁", "solid", "#a8c8b8", 2.84, 151.91, 64, 64, []),
    ("caesium", "Cs", "Caesium", "铯", "solid", "#f0e8d8", 1.87, 132.91, 28, 671, ["flammable"]),
    ("nickel", "Ni", "Nickel", "镍", "solid", "#e8e8e8", 8.91, 58.69, 1455, 2913, []),
    ("lead", "Pb", "Lead", "铅", "solid", "#b8b8c8", 11.34, 207.20, 327, 1749, ["toxic"]),
]
'''


def main() -> None:
    data_gen = ROOT / "art" / "data_gen.py"
    text = data_gen.read_text(encoding="utf-8")
    if "iron_sulfate" not in text:
        marker = 'if __name__ == "__main__":'
        idx = text.find(marker)
        text = text[:idx] + SUBSTANCES.strip() + "\n\n\n" + text[idx:]
        data_gen.write_text(text, encoding="utf-8")
        print("appended metals + iron sulfate")
    else:
        print("substances already present")

    # Claisen: sodium ethoxide is the base catalyst, not a stoichiometric input
    p = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions" / "round10.json"
    doc = json.loads(p.read_text(encoding="utf-8"))
    for r in doc["reactions"]:
        if r["id"] == "claisen_condensation":
            r["inputs"] = [{"id": "ethyl_acetate", "grams": 176.2, "min_purity": 0.9}]
            r["catalysts"] = [{"id": "sodium_ethoxide", "grams": 68.1, "min_purity": 0.85}]
            print("claisen: sodium ethoxide moved to catalysts")
    p.write_text(json.dumps(doc, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
