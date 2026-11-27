"""Generates the reaction data files from compact tables.

Writes:
  src/main/resources/data/chemical/reactions/organic.json
  src/main/resources/data/chemical/reactions/inorganic.json

Each reaction tuple:
  (id, en, zh, op, inputs, catalysts, vessel_flags, min_T, max_T, heat, stir, sealed, ticks, outputs)
inputs/catalysts entries: (id, grams, min_purity)
outputs entries: (id, grams, purity, route)
"""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "src" / "main" / "resources" / "data" / "chemical" / "reactions"

R = "REACTOR"
ORG = [
    # ---- esters / acid derivatives ----
    ("esterification", "Esterification", "酯化反应", "none",
     [("ethanol", 46, 0.9), ("acetic_acid", 60, 0.95)], [("sulfuric_acid", 5, 0.9)], [R], 70, 200, True, False, False, 600,
     [("ethyl_acetate", 88, 0.9, "container"), ("water", 18, 1.0, "container")]),
    ("methyl_esterification", "Methyl Esterification", "甲醇酯化", "none",
     [("methanol", 32, 0.9), ("acetic_acid", 60, 0.95)], [("sulfuric_acid", 5, 0.9)], [R], 70, 200, True, False, False, 500,
     [("methyl_acetate", 74, 0.9, "container"), ("water", 18, 1.0, "container")]),
    ("ethyl_benzoate_synthesis", "Ethyl Benzoate Synthesis", "苯甲酸乙酯", "none",
     [("ethanol", 46, 0.95), ("benzoic_acid", 122, 0.98)], [("sulfuric_acid", 5, 0.9)], [R], 80, 200, True, False, False, 700,
     [("ethyl_benzoate", 150, 0.9, "container"), ("water", 18, 1.0, "container")]),
    ("ester_hydrolysis_acid", "Ester Hydrolysis", "酯水解（酸催化）", "none",
     [("ethyl_acetate", 88, 0.0), ("water", 36, 0.0)], [("sulfuric_acid", 5, 0.9)], [R], 60, 200, True, False, False, 600,
     [("ethanol", 46, 0.85, "container"), ("acetic_acid", 60, 0.85, "container")]),
    ("saponification", "Saponification", "皂化反应", "none",
     [("ethyl_acetate", 88, 0.0), ("sodium_hydroxide", 40, 0.9)], [], [R, "MIXES"], 60, 200, True, False, False, 500,
     [("ethanol", 46, 0.9, "container"), ("sodium_acetate", 82, 0.9, "container")]),
    # ---- oxidation ----
    ("ethanol_oxidation_to_aldehyde", "Oxidation of Ethanol", "乙醇氧化成乙醛", "none",
     [("ethanol", 46, 0.9), ("oxygen", 16, 0.0)], [("potassium_permanganate", 5, 0.0)], [R, "MIXES"], 20, 120, False, False, False, 400,
     [("acetaldehyde", 44, 0.85, "container"), ("water", 18, 1.0, "container")]),
    ("aldehyde_oxidation", "Oxidation of Acetaldehyde", "乙醛氧化成乙酸", "none",
     [("acetaldehyde", 44, 0.0), ("oxygen", 16, 0.0)], [("potassium_permanganate", 5, 0.0)], [R, "MIXES"], 20, 120, False, False, False, 400,
     [("acetic_acid", 60, 0.85, "container")]),
    ("isopropanol_oxidation", "Oxidation of Isopropanol", "异丙醇氧化成丙酮", "none",
     [("isopropanol", 60, 0.9), ("oxygen", 16, 0.0)], [("potassium_permanganate", 5, 0.0)], [R, "MIXES"], 20, 120, False, False, False, 400,
     [("acetone", 58, 0.85, "container"), ("water", 18, 1.0, "container")]),
    ("toluene_oxidation", "Oxidation of Toluene", "甲苯氧化成苯甲酸", "none",
     [("toluene", 92, 0.9), ("oxygen", 48, 0.0)], [("potassium_permanganate", 5, 0.0)], [R], 60, 200, True, True, False, 800,
     [("benzoic_acid", 122, 0.85, "container"), ("water", 36, 1.0, "container")]),
    # ---- elimination / addition ----
    ("ethanol_dehydration", "Dehydration of Ethanol", "乙醇脱水制乙烯", "none",
     [("ethanol", 46, 0.9)], [("sulfuric_acid", 10, 0.9)], [R], 160, 300, True, False, False, 500,
     [("ethene", 28, 0.9, "container"), ("water", 18, 1.0, "container")]),
    ("ethene_hydration", "Hydration of Ethene", "乙烯水合制乙醇", "none",
     [("ethene", 28, 0.0), ("water", 18, 0.0)], [("sulfuric_acid", 10, 0.9)], [R], 20, 120, False, False, False, 600,
     [("ethanol", 46, 0.85, "container")]),
    ("ether_synthesis", "Ether Synthesis", "乙醇制乙醚", "none",
     [("ethanol", 92, 0.9)], [("sulfuric_acid", 10, 0.9)], [R], 130, 200, True, False, False, 500,
     [("diethyl_ether", 74, 0.85, "container"), ("water", 18, 1.0, "container")]),
    ("ethene_hydrogenation", "Hydrogenation of Ethene", "乙烯加氢", "none",
     [("ethene", 28, 0.0), ("hydrogen", 2, 0.0)], [("iron_trichloride", 1, 0.0)], [R], 100, 300, True, False, False, 400,
     [("ethane", 30, 0.9, "container")]),
    ("ethyne_hydrogenation", "Hydrogenation of Ethyne", "乙炔加氢", "none",
     [("ethyne", 26, 0.0), ("hydrogen", 4, 0.0)], [("iron_trichloride", 1, 0.0)], [R], 100, 300, True, False, False, 400,
     [("ethene", 28, 0.9, "container")]),
    ("ethene_hydrobromination", "Hydrobromination of Ethene", "乙烯加溴化氢", "none",
     [("ethene", 28, 0.0), ("hydrogen_bromide", 81, 0.0)], [], [R], 20, 80, False, False, False, 200,
     [("bromoethane", 109, 0.9, "container")]),
    ("ethene_bromination", "Bromination of Ethene", "乙烯加成溴", "none",
     [("ethene", 28, 0.0), ("bromine", 160, 0.9)], [], [R], 20, 80, False, False, False, 200,
     [("dibromoethane", 188, 0.95, "container")]),
    ("ethanol_hydrobromination", "Ethanol + HBr", "乙醇制溴乙烷", "none",
     [("ethanol", 46, 0.9), ("hydrogen_bromide", 81, 0.0)], [("sulfuric_acid", 5, 0.9)], [R], 100, 200, True, False, False, 400,
     [("bromoethane", 109, 0.85, "container"), ("water", 18, 1.0, "container")]),
    # ---- aromatic chemistry ----
    ("benzene_nitration", "Nitration of Benzene", "苯的硝化", "none",
     [("benzene", 78, 0.9), ("nitric_acid", 63, 0.68)], [("sulfuric_acid", 10, 0.9)], [R], 50, 80, True, False, False, 800,
     [("nitrobenzene", 123, 0.85, "container"), ("water", 18, 1.0, "container")]),
    ("benzene_sulfonation", "Sulfonation of Benzene", "苯的磺化", "none",
     [("benzene", 78, 0.9), ("sulfuric_acid", 98, 0.95)], [], [R], 80, 150, True, False, False, 700,
     [("benzenesulfonic_acid", 158, 0.8, "container"), ("water", 18, 1.0, "container")]),
    ("benzene_chlorination", "Chlorination of Benzene", "苯的氯化", "none",
     [("benzene", 78, 0.9), ("chlorine", 71, 0.0)], [("iron_trichloride", 1, 0.0)], [R], 20, 60, False, False, False, 500,
     [("chlorobenzene", 112, 0.8, "container"), ("hydrogen_chloride", 36.5, 1.0, "container")]),
    ("friedel_crafts_ethylation", "Friedel-Crafts Alkylation", "傅-克乙基化", "none",
     [("benzene", 78, 0.95), ("chloroethane", 64.5, 0.9)], [("aluminium_chloride", 1, 0.0)], [R], 20, 60, False, False, False, 500,
     [("ethylbenzene", 106, 0.8, "container"), ("hydrogen_chloride", 36.5, 1.0, "container")]),
    ("ethylbenzene_dehydrogenation", "Dehydrogenation of Ethylbenzene", "乙苯脱氢制苯乙烯", "none",
     [("ethylbenzene", 106, 0.9)], [("iron_trichloride", 1, 0.0)], [R], 500, 700, True, False, False, 600,
     [("styrene", 104, 0.8, "container"), ("hydrogen", 2, 1.0, "container")]),
    ("phenol_bromination", "Bromination of Phenol", "苯酚的溴化", "none",
     [("phenol", 94, 0.9), ("bromine", 480, 0.9)], [], [R, "MIXES"], 20, 60, False, False, False, 500,
     [("tribromophenol", 331, 0.9, "container"), ("hydrogen_bromide", 243, 1.0, "container")]),
    ("phenol_naoh", "Sodium Phenoxide", "苯酚成盐", "none",
     [("phenol", 94, 0.9), ("sodium_hydroxide", 40, 0.9)], [], [R, "MIXES"], 20, 60, False, False, False, 200,
     [("sodium_phenoxide", 116, 0.9, "container"), ("water", 18, 1.0, "container")]),
    # ---- amines / amides ----
    ("chloroethane_amination", "Amination of Chloroethane", "氯乙烷氨解", "none",
     [("chloroethane", 64.5, 0.9), ("ammonia", 17, 0.0)], [], [R], 60, 120, True, False, False, 500,
     [("ethylamine", 45, 0.75, "container"), ("hydrogen_chloride", 36.5, 1.0, "container")]),
    ("ethylamine_hcl", "Ethylammonium Chloride", "乙胺成盐", "none",
     [("ethylamine", 45, 0.0), ("hydrogen_chloride", 36.5, 0.0)], [], [R], 20, 60, False, False, False, 100,
     [("ethylammonium_chloride", 81.5, 0.95, "container")]),
    ("acetamide_synthesis", "Acetamide Synthesis", "乙酰胺合成", "none",
     [("acetic_acid", 60, 0.95), ("ammonia", 17, 0.0)], [("sulfuric_acid", 5, 0.0)], [R], 150, 250, True, False, False, 600,
     [("acetamide", 59, 0.8, "container"), ("water", 18, 1.0, "container")]),
    # ---- fermentation / biomass ----
    ("fermentation", "Fermentation", "发酵（酿酒）", "none",
     [("glucose", 180, 0.0), ("water", 100, 0.0)], [], [R, "MIXES"], 25, 40, False, True, False, 2400,
     [("ethanol", 92, 0.8, "container"), ("carbon_dioxide", 88, 1.0, "container")]),
    # ---- combustion ----
    ("methane_combustion", "Combustion of Methane", "甲烷燃烧", "none",
     [("methane", 16, 0.0), ("oxygen", 64, 0.0)], [], [R], 300, 1200, True, False, False, 60,
     [("carbon_dioxide", 44, 1.0, "container"), ("water", 36, 1.0, "container")]),
    ("hydrogen_combustion", "Combustion of Hydrogen", "氢气燃烧", "none",
     [("hydrogen", 4, 0.0), ("oxygen", 32, 0.0)], [], [R], 200, 1000, True, False, False, 60,
     [("water", 36, 1.0, "container")]),
    ("sulfur_combustion", "Combustion of Sulfur", "硫燃烧", "none",
     [("sulfur", 32, 0.0), ("oxygen", 32, 0.0)], [], [R], 250, 900, True, False, False, 60,
     [("sulfur_dioxide", 64, 1.0, "container")]),
    ("methane_chlorination", "Chlorination of Methane", "甲烷氯代", "none",
     [("methane", 16, 0.0), ("chlorine", 71, 0.0)], [], [R], 20, 100, False, False, False, 300,
     [("chloromethane", 50.5, 0.7, "container"), ("hydrogen_chloride", 36.5, 1.0, "container")]),
    ("ethane_chlorination", "Chlorination of Ethane", "乙烷氯代", "none",
     [("ethane", 30, 0.0), ("chlorine", 71, 0.0)], [], [R], 20, 100, False, False, False, 300,
     [("chloroethane", 64.5, 0.7, "container"), ("hydrogen_chloride", 36.5, 1.0, "container")]),
    # ---- operations ----
    ("distill_operation", "Distillation", "蒸馏", "distill",
     [], [], ["DISTILLS", "CONDENSES"], 60, 400, True, False, False, 100, []),
    ("evaporate_water", "Evaporation", "蒸发浓缩", "none",
     [("water", 18, 0.0)], [], ["EVAPORATES"], 80, 300, True, False, False, 300, []),
    ("dry_contents", "Drying", "干燥", "none",
     [("water", 18, 0.0)], [], ["DRIES"], 20, 80, False, False, False, 200, []),
    ("filter_mixture", "Filtration", "过滤", "filter",
     [], [], ["FILTERS"], 20, 100, False, False, False, 100, []),
    ("extract_layers", "Solvent Extraction", "萃取", "extract",
     [], [], ["SEPARATES"], 20, 100, False, False, False, 200, []),
]

INO = [
    ("neutralization_hcl_naoh", "Acid-Base Neutralization", "酸碱中和", [("hydrochloric_acid", 36.5, 0.1), ("sodium_hydroxide", 40, 0.9)],
     [("sodium_chloride", 58.5, 0.9, "container"), ("water", 18, 1.0, "container")]),
    ("neutralization_h2so4_naoh", "Sulfuric Acid Neutralization", "硫酸中和", [("sulfuric_acid", 98, 0.5), ("sodium_hydroxide", 80, 0.9)],
     [("sodium_sulfate", 142, 0.9, "container"), ("water", 36, 1.0, "container")]),
    ("caco3_hcl", "Carbonate + Acid", "碳酸钙与盐酸", [("calcium_carbonate", 100, 0.0), ("hydrochloric_acid", 73, 0.05)],
     [("calcium_chloride", 111, 0.9, "container"), ("water", 18, 1.0, "container"), ("carbon_dioxide", 44, 1.0, "container")]),
    ("bicarbonate_acid", "Bicarbonate + Acid", "碳酸氢钠与酸", [("sodium_bicarbonate", 84, 0.0), ("hydrochloric_acid", 36.5, 0.05)],
     [("sodium_chloride", 58.5, 0.9, "container"), ("water", 18, 1.0, "container"), ("carbon_dioxide", 44, 1.0, "container")]),
    ("h2so4_nacl", "Sulfuric Acid + Salt", "浓硫酸与食盐", [("sulfuric_acid", 98, 0.92), ("sodium_chloride", 117, 0.95)],
     [("hydrogen_chloride", 73, 0.9, "container"), ("sodium_sulfate", 142, 0.9, "container")]),
    ("ammonia_hcl", "Ammonium Chloride Synthesis", "氨与氯化氢", [("ammonia", 17, 0.0), ("hydrogen_chloride", 36.5, 0.0)],
     [("ammonium_chloride", 53.5, 0.95, "container")]),
    ("hydrogen_peroxide_decomposition", "Hydrogen Peroxide Decomposition", "过氧化氢分解", [("hydrogen_peroxide", 68, 0.0)],
     [("water", 36, 1.0, "container"), ("oxygen", 32, 1.0, "container")]),
    ("zinc_copper_sulfate", "Displacement Reaction", "锌置换铜", [("zinc", 65, 0.0), ("copper_sulfate", 160, 0.0)],
     [("zinc_sulfate", 161, 0.9, "container"), ("copper", 64, 0.95, "container")]),
    ("iron_copper_sulfate", "Iron Displacement", "铁置换铜", [("iron", 56, 0.0), ("copper_sulfate", 160, 0.0)],
     [("iron_dichloride", 127, 0.9, "container"), ("copper", 64, 0.95, "container")]),
    ("zinc_hcl", "Zinc + Hydrochloric Acid", "锌与盐酸", [("zinc", 65, 0.0), ("hydrochloric_acid", 73, 0.05)],
     [("zinc_chloride", 136, 0.9, "container"), ("hydrogen", 2, 1.0, "container")]),
    ("iron_hcl", "Iron + Hydrochloric Acid", "铁与盐酸", [("iron", 56, 0.0), ("hydrochloric_acid", 73, 0.05)],
     [("iron_dichloride", 127, 0.9, "container"), ("hydrogen", 2, 1.0, "container")]),
    ("magnesium_hcl", "Magnesium + Hydrochloric Acid", "镁与盐酸", [("magnesium", 24, 0.0), ("hydrochloric_acid", 73, 0.05)],
     [("magnesium_chloride", 95, 0.9, "container"), ("hydrogen", 2, 1.0, "container")]),
    ("aluminium_hcl", "Aluminium + Hydrochloric Acid", "铝与盐酸", [("aluminium", 27, 0.0), ("hydrochloric_acid", 109.5, 0.05)],
     [("aluminium_chloride", 133.5, 0.9, "container"), ("hydrogen", 3, 1.0, "container")]),
    ("aluminium_dilute_nitric", "Aluminium + Dilute Nitric Acid", "铝与稀硝酸", [("aluminium", 27, 0.0), ("nitric_acid", 252, 0.15)],
     [("aluminium_nitrate", 213, 0.9, "container"), ("nitric_oxide", 30, 1.0, "container"), ("water", 36, 1.0, "container")]),
    ("copper_dilute_nitric", "Copper + Dilute Nitric Acid", "铜与稀硝酸", [("copper", 192, 0.0), ("nitric_acid", 504, 0.15, 0.5)],
     [("copper_nitrate", 562.5, 0.85, "container"), ("nitric_oxide", 60, 1.0, "container"), ("water", 72, 1.0, "container")]),
    ("copper_concentrated_nitric", "Copper + Concentrated Nitric Acid", "铜与浓硝酸", [("copper", 64, 0.0), ("nitric_acid", 252, 0.6)],
     [("copper_nitrate", 187.5, 0.85, "container"), ("nitrogen_dioxide", 92.0, 1.0, "container"), ("water", 36, 1.0, "container")]),
    ("silver_concentrated_nitric", "Silver + Concentrated Nitric Acid", "银与浓硝酸", [("silver", 108, 0.0), ("nitric_acid", 126, 0.6)],
     [("silver_nitrate", 170, 0.9, "container"), ("nitrogen_dioxide", 46, 1.0, "container"), ("water", 18, 1.0, "container")]),
    ("aqua_regia_gold", "Aqua Regia Dissolves Gold", "王水溶金", [("gold_placeholder_skip", 0, 0.0)],
     []),
    ("silver_nitrate_chloride", "Silver Chloride Precipitation", "氯化银沉淀", [("silver_nitrate", 170, 0.9), ("sodium_chloride", 58.5, 0.9)],
     [("silver_chloride", 143.5, 0.98, "container"), ("sodium_nitrate", 85, 0.9, "container")]),
    ("barium_sulfate_precipitation", "Barium Sulfate Precipitation", "硫酸钡沉淀", [("barium_chloride", 208, 0.9), ("sulfuric_acid", 98, 0.05)],
     [("barium_sulfate", 233, 0.98, "container"), ("hydrogen_chloride", 73, 1.0, "container")]),
    ("carbon_dioxide_limewater", "Limewater Test", "石灰水检验二氧化碳", [("carbon_dioxide", 44, 0.0), ("calcium_hydroxide", 74, 0.5)],
     [("calcium_carbonate", 100, 0.95, "container"), ("water", 18, 1.0, "container")]),
    ("carbon_dioxide_water", "Carbon Dioxide + Water", "二氧化碳溶于水", [("carbon_dioxide", 44, 0.0), ("water", 18, 0.0)],
     [("carbonic_acid", 62, 0.9, "container")]),
]


def fmt_amount_in(a):
    s = {"id": a[0], "grams": a[1]}
    if len(a) > 2 and a[2] > 0:
        s["min_purity"] = a[2]
    if len(a) > 3 and a[3] < 1.0:
        s["max_purity"] = a[3]
    return s


def fmt_amount_out(a):
    s = {"id": a[0], "grams": a[1], "purity": a[2]}
    if len(a) > 3 and a[3] != "container":
        s["route"] = a[3]
    return s


def reaction_json(r):
    rid, en, zh, op, inputs, cats, flags, min_t, max_t, heat, stir, sealed, ticks, outputs = r
    d = {"id": rid, "name_en": en, "name_zh": zh}
    if op != "none":
        d["op"] = op
    d["inputs"] = [fmt_amount_in(a) for a in inputs]
    if cats:
        d["catalysts"] = [fmt_amount_in(a) for a in cats]
    if flags:
        d["vessel_flags"] = flags
    d["min_temperature"] = min_t
    if max_t < 2000:
        d["max_temperature"] = max_t
    if heat:
        d["requires_heat"] = True
    if stir:
        d["requires_stir"] = True
    if sealed:
        d["requires_sealed"] = True
    d["duration_ticks"] = ticks
    if outputs:
        d["outputs"] = [fmt_amount_out(a) for a in outputs]
    return d


def inorganic_json(r):
    rid, en, zh, inputs, outputs = r
    return {
        "id": rid, "name_en": en, "name_zh": zh,
        "inputs": [fmt_amount_in(a) for a in inputs],
        "vessel_flags": ["REACTOR", "MIXES"],
        "min_temperature": 20,
        "duration_ticks": 200,
        "outputs": [fmt_amount_out(a) for a in outputs],
    }


def main():
    OUT.mkdir(parents=True, exist_ok=True)
    org = [reaction_json(r) for r in ORG]
    ino = [inorganic_json(r) for r in INO if not r[0].startswith("aqua_regia_gold")]
    # aqua regia needs gold + 3 HCl + HNO3; add explicitly
    ino.append({
        "id": "aqua_regia_gold", "name_en": "Aqua Regia Dissolves Gold", "name_zh": "王水溶金",
        "inputs": [{"id": "gold", "grams": 197.0}, {"id": "nitric_acid", "grams": 63.0, "min_purity": 0.6},
                   {"id": "hydrochloric_acid", "grams": 109.5, "min_purity": 0.2}],
        "vessel_flags": ["REACTOR", "MIXES"], "min_temperature": 20, "duration_ticks": 400,
        "outputs": [{"id": "chloroauric_acid", "grams": 340.0, "purity": 0.9},
                    {"id": "nitric_oxide", "grams": 30.0, "purity": 1.0},
                    {"id": "water", "grams": 36.0, "purity": 1.0}],
    })
    (OUT / "organic.json").write_text(json.dumps({"reactions": org}, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    (OUT / "inorganic.json").write_text(json.dumps({"reactions": ino}, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("organic reactions:", len(org), "| inorganic reactions:", len(ino))


if __name__ == "__main__":
    main()
