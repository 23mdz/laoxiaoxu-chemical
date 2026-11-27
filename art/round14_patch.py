"""Round 14: precipitation / solubility rules data and reactions."""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "src" / "main" / "resources" / "data" / "chemical"

SUBSTANCES = '''


SUBSTANCES += [
    ("lead_nitrate", "Pb(NO3)2", "Lead(II) Nitrate", "\\u785d\\u9178\\u94c5", "solid", "#f0f0f8", 4.53, 331.21, 470, 470, ["toxic"]),
    ("potassium_iodide", "KI", "Potassium Iodide", "\\u7898\\u5316\\u94be", "solid", "#f8f8f8", 3.13, 166.00, 681, 1330, []),
    ("sodium_bromide", "NaBr", "Sodium Bromide", "\\u6eb4\\u5316\\u94a0", "solid", "#f8f8f8", 3.21, 102.89, 755, 1390, []),
    ("silver_bromide", "AgBr", "Silver Bromide", "\\u6eb4\\u5316\\u94f6", "solid", "#f0f0c0", 6.47, 187.77, 432, 1502, ["precipitate"]),
    ("lead_iodide", "PbI2", "Lead(II) Iodide", "\\u7898\\u5316\\u94c5", "solid", "#f0d040", 6.16, 461.01, 402, 953, ["precipitate", "toxic"]),
    ("iron_hydroxide", "Fe(OH)3", "Iron(III) Hydroxide", "\\u6c22\\u6c27\\u5316\\u94c1", "solid", "#b05838", 3.40, 106.87, 500, 500, ["precipitate"]),
    ("copper_hydroxide", "Cu(OH)2", "Copper(II) Hydroxide", "\\u6c22\\u6c27\\u5316\\u94dc", "solid", "#48a0c0", 3.37, 97.56, 80, 80, ["precipitate"]),
]
'''

REACTIONS = {
    "reactions": [
        {
            "id": "barium_sulfate_precipitation", "name_en": "Barium Sulfate Precipitation", "name_zh": "硫酸钡沉淀",
            "inputs": [{"id": "barium_chloride", "grams": 208.2}, {"id": "sodium_sulfate", "grams": 142.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 300,
            "outputs": [{"id": "barium_sulfate", "grams": 233.4, "purity": 0.98},
                        {"id": "sodium_chloride", "grams": 116.9, "purity": 0.9}],
        },
        {
            "id": "lead_iodide_precipitation", "name_en": "Lead Iodide Precipitation", "name_zh": "碘化铅沉淀",
            "inputs": [{"id": "lead_nitrate", "grams": 331.2}, {"id": "potassium_iodide", "grams": 332.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 300,
            "outputs": [{"id": "lead_iodide", "grams": 461.0, "purity": 0.95},
                        {"id": "potassium_nitrate", "grams": 202.2, "purity": 0.9}],
        },
        {
            "id": "silver_bromide_precipitation", "name_en": "Silver Bromide Precipitation", "name_zh": "溴化银沉淀",
            "inputs": [{"id": "silver_nitrate", "grams": 169.9}, {"id": "sodium_bromide", "grams": 102.9}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 300,
            "outputs": [{"id": "silver_bromide", "grams": 187.8, "purity": 0.98},
                        {"id": "sodium_nitrate", "grams": 85.0, "purity": 0.9}],
        },
        {
            "id": "copper_hydroxide_precipitation", "name_en": "Copper Hydroxide Precipitation", "name_zh": "氢氧化铜沉淀",
            "inputs": [{"id": "copper_sulfate", "grams": 159.6}, {"id": "sodium_hydroxide", "grams": 80.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 300,
            "outputs": [{"id": "copper_hydroxide", "grams": 97.6, "purity": 0.95},
                        {"id": "sodium_sulfate", "grams": 142.0, "purity": 0.9}],
        },
        {
            "id": "iron_hydroxide_precipitation", "name_en": "Iron Hydroxide Precipitation", "name_zh": "氢氧化铁沉淀",
            "inputs": [{"id": "iron_trichloride", "grams": 162.2}, {"id": "sodium_hydroxide", "grams": 120.0}],
            "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 300,
            "outputs": [{"id": "iron_hydroxide", "grams": 106.9, "purity": 0.95},
                        {"id": "sodium_chloride", "grams": 175.3, "purity": 0.9}],
        },
        {
            "id": "polyethylene", "name_en": "Polymerisation of Ethene", "name_zh": "乙烯聚合（聚乙烯）",
            "inputs": [{"id": "ethene", "grams": 28.1, "min_purity": 0.9}],
            "catalysts": [{"id": "iron_trichloride", "grams": 1.0}],
            "vessel_flags": ["REACTOR"], "min_temperature": 180, "max_temperature": 300,
            "requires_heat": True, "duration_ticks": 700,
            "outputs": [{"id": "polyethylene", "grams": 28.1, "purity": 0.9}],
        },
    ]
}

SOLUBILITY_RULES = {
    "note": "Rules of thumb for ionic salts in water at room temperature; 'insoluble' salts precipitate out.",
    "rules": [
        {"substance": "silver_chloride", "solubility": "insoluble", "ksp": 1.8e-10},
        {"substance": "silver_bromide", "solubility": "insoluble", "ksp": 5.0e-13},
        {"substance": "lead_iodide", "solubility": "insoluble", "ksp": 7.1e-9},
        {"substance": "barium_sulfate", "solubility": "insoluble", "ksp": 1.1e-10},
        {"substance": "calcium_carbonate", "solubility": "insoluble", "ksp": 3.3e-9},
        {"substance": "copper_hydroxide", "solubility": "insoluble", "ksp": 2.2e-20},
        {"substance": "iron_hydroxide", "solubility": "insoluble", "ksp": 2.8e-39},
        {"substance": "aluminium_hydroxide", "solubility": "insoluble", "ksp": 1.3e-33},
        {"substance": "sodium_chloride", "solubility": "soluble", "ksp": None},
        {"substance": "potassium_nitrate", "solubility": "soluble", "ksp": None},
        {"substance": "sodium_nitrate", "solubility": "soluble", "ksp": None},
        {"substance": "sodium_sulfate", "solubility": "soluble", "ksp": None},
        {"substance": "barium_chloride", "solubility": "soluble", "ksp": None},
    ],
}


def main() -> None:
    data_gen = ROOT / "art" / "data_gen.py"
    text = data_gen.read_text(encoding="utf-8")
    if "lead_nitrate" not in text:
        marker = 'if __name__ == "__main__":'
        idx = text.find(marker)
        text = text[:idx] + SUBSTANCES.strip() + "\n\n\n" + text[idx:]
        data_gen.write_text(text, encoding="utf-8")
        print("appended precipitation substances")

    subs = '''


SUBSTANCES += [
    ("polyethylene", "C2H4", "Polyethylene", "\\u805a\\u4e59\\u70ef", "solid", "#f8f8f8", 0.94, 28.05, 115, 115, []),
]
'''
    if "polyethylene" not in text:
        marker = 'if __name__ == "__main__":'
        idx = text.find(marker)
        text = text[:idx] + subs.strip() + "\n\n\n" + text[idx:]
        data_gen.write_text(text, encoding="utf-8")
        print("appended polyethylene")

    (DATA / "reactions" / "round14.json").write_text(
        json.dumps(REACTIONS, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (DATA / "rules").mkdir(parents=True, exist_ok=True)
    (DATA / "rules" / "solubility_rules.json").write_text(
        json.dumps(SOLUBILITY_RULES, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("wrote precipitation reactions and solubility rules")


if __name__ == "__main__":
    main()
