"""Fixes unbalanced reaction stoichiometry found by the atom audit.

Each entry replaces the output amounts (and sometimes inputs) with values that
conserve every element, using the bottle-scale masses the data already uses.
"""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
REACTIONS = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions"

FIXES = {
    # id: {"inputs": [...], "outputs": [...]}  (only replaced fields are given)
    "iron_copper_sulfate": {
        "inputs": [("iron", 55.8), ("copper_sulfate", 159.6)],
        "outputs": [("iron_sulfate", 151.9, 0.9), ("copper", 63.5, 0.95)],
    },
    "aluminium_dilute_nitric": {
        "inputs": [("aluminium", 27.0), ("nitric_acid", 189.0)],
        "outputs": [("aluminium_nitrate", 213.0, 0.85), ("hydrogen", 3.0, 1.0)],
    },
    "aqua_regia_gold": {
        "inputs": [("gold", 197.0), ("nitric_acid", 63.0), ("hydrochloric_acid", 145.8)],
        "outputs": [("chloroauric_acid", 339.8, 0.9), ("nitric_oxide", 30.0, 1.0),
                    ("water", 36.0, 1.0)],
    },
    "aluminium_copper_sulfate": {
        "inputs": [("aluminium", 54.0), ("copper_sulfate", 479.0)],
        "outputs": [("aluminium_sulfate", 342.2, 0.9), ("copper", 190.5, 0.95)],
    },
    "iron_silver_nitrate": {
        "inputs": [("iron", 55.8), ("silver_nitrate", 509.6)],
        "outputs": [("iron_nitrate", 241.9, 0.85), ("silver", 323.7, 0.95)],
    },
    "claisen_condensation": {
        "inputs": [("ethyl_acetate", 176.2), ("sodium_ethoxide", 136.2)],
        "outputs": [("ethyl_acetoacetate", 130.1, 0.8), ("ethanol", 46.1, 0.8)],
    },
    "amide_hydrolysis": {
        "inputs": [("acetamide", 59.1), ("water", 18.0)],
        "outputs": [("acetic_acid", 60.1, 0.85), ("ammonia", 17.0, 0.9)],
    },
    "toluene_oxidation": {
        "inputs": [("toluene", 92.1), ("oxygen", 48.0)],
        "outputs": [("benzoic_acid", 122.1, 0.85), ("water", 18.0, 1.0)],
    },
    "ethyne_hydrogenation": {
        "inputs": [("ethyne", 26.0), ("hydrogen", 4.0)],
        "outputs": [("ethane", 30.1, 0.9)],
    },
    "fermentation": {
        "inputs": [("glucose", 180.2)],
        "outputs": [("ethanol", 92.1, 0.8), ("carbon_dioxide", 88.0, 1.0)],
    },
    "copper_silver_nitrate": {
        "inputs": [("copper", 63.5), ("silver_nitrate", 339.7)],
        "outputs": [("copper_nitrate", 187.6, 0.9), ("silver", 215.8, 0.95)],
    },
    "lime_slaking": {
        "inputs": [("calcium_oxide", 56.1), ("water", 18.0)],
        "outputs": [("calcium_hydroxide", 74.1, 0.95)],
    },
    "nitrogen_dioxide_water": {
        "inputs": [("nitrogen_dioxide", 138.0), ("water", 18.0)],
        "outputs": [("nitric_acid", 126.0, 0.68), ("nitric_oxide", 30.0, 1.0)],
    },
    "ester_hydrolysis_acid": {
        "inputs": [("ethyl_acetate", 88.1), ("water", 18.0)],
        "outputs": [("ethanol", 46.1, 0.85), ("acetic_acid", 60.1, 0.85)],
    },
}

DROPS = {"organic.json": {"ester_hydrolysis_acid"}}  # duplicate, superseded by round10


def main() -> None:
    changed = 0
    for path in sorted(REACTIONS.glob("*.json")):
        doc = json.loads(path.read_text(encoding="utf-8"))
        dirty = False
        out = []
        for r in doc.get("reactions", []):
            if path.name in DROPS and r["id"] in DROPS[path.name]:
                print("dropping duplicate", r["id"], "from", path.name)
                dirty = True
                continue
            fix = FIXES.get(r["id"])
            if fix:
                if "inputs" in fix:
                    r["inputs"] = [{"id": i, "grams": g} for i, g in fix["inputs"]]
                if "outputs" in fix:
                    r["outputs"] = [{"id": i, "grams": g, "purity": p} for i, g, p in fix["outputs"]]
                dirty = True
                changed += 1
            out.append(r)
        if dirty:
            doc["reactions"] = out
            path.write_text(json.dumps(doc, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("reactions updated:", changed)


if __name__ == "__main__":
    main()
