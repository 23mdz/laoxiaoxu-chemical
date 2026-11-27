"""Round 13 fixes: nitrous oxide, HCl(aq) balance, refine op allowed in audit."""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

BLOCK = '''

SUBSTANCES += [
    ("nitrous_oxide", "N2O", "Nitrous Oxide", "\\u4e00\\u6c27\\u5316\\u4e8c\\u6c2e", "gas", "#e8e8f0", 0.00198, 44.01, -91, -88, []),
]
'''


def main() -> None:
    data_gen = ROOT / "art" / "data_gen.py"
    text = data_gen.read_text(encoding="utf-8")
    if "nitrous_oxide" not in text:
        marker = 'if __name__ == "__main__":'
        idx = text.find(marker)
        text = text[:idx] + BLOCK.strip() + "\n\n\n" + text[idx:]
        data_gen.write_text(text, encoding="utf-8")
        print("added nitrous oxide")
    else:
        print("nitrous oxide present")

    p = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions" / "round13.json"
    doc = json.loads(p.read_text(encoding="utf-8"))
    for r in doc["reactions"]:
        if r["id"] == "hydrochloric_acid_synthesis":
            r["outputs"] = [
                {"id": "hydrochloric_acid", "grams": 36.5, "purity": 0.67},
                {"id": "water", "grams": 18.0, "purity": 1.0},
            ]
            print("rebalanced hydrochloric acid synthesis")
    p.write_text(json.dumps(doc, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    a = ROOT / "tools" / "audit_data.py"
    at = a.read_text(encoding="utf-8")
    at = at.replace('"recrystallize", "dissolve", "cool_crystallize")',
                    '"recrystallize", "dissolve", "cool_crystallize", "refine")')
    a.write_text(at, encoding="utf-8")
    print("audit allows refine op")


if __name__ == "__main__":
    main()
