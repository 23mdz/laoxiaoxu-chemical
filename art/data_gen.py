"""Generates Chemical mod data files from compact Python tables.

Writes:
  src/main/resources/data/chemical/substances/builtin.json
  src/main/resources/assets/chemical/apparatus/builtin.json
  src/main/resources/assets/chemical/lang/en_us.json / zh_cn.json

Schema matches com.chemical.chemistry.SubstanceManager / apparatus.ApparatusRegistry.
"""

import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "src" / "main" / "resources"

# id, formula, en, zh, state, color, density, molar_mass, melting, boiling, flags
SUBSTANCES = [
    ("water", "H2O", "Water", "水", "liquid", "#3F76E4", 1.0, 18.02, 0, 100, ["solvent"]),
    ("hydrogen", "H2", "Hydrogen", "氢气", "gas", "#B8D8F0", 0.00009, 2.016, -259, -253, ["flammable"]),
    ("oxygen", "O2", "Oxygen", "氧气", "gas", "#C8E8FF", 0.00143, 32.0, -219, -183, []),
    ("nitrogen", "N2", "Nitrogen", "氮气", "gas", "#D8E0F0", 0.00125, 28.0, -210, -196, []),
    ("carbon_dioxide", "CO2", "Carbon Dioxide", "二氧化碳", "gas", "#E0E4E8", 0.00198, 44.0, -78, -57, []),
    ("ammonia", "NH3", "Ammonia", "氨气", "gas", "#E8F0E8", 0.00073, 17.03, -78, -33, ["toxic"]),
    ("chlorine", "Cl2", "Chlorine", "氯气", "gas", "#C8E858", 0.00321, 70.9, -101, -34, ["toxic"]),
    ("hydrogen_chloride", "HCl", "Hydrogen Chloride", "氯化氢", "gas", "#E0F0E0", 0.00149, 36.46, -114, -85, ["toxic", "corrosive"]),
    ("hydrochloric_acid", "HCl(aq)", "Hydrochloric Acid", "盐酸", "liquid", "#D8E8D8", 1.18, 36.46, -26, 110, ["corrosive"]),
    ("sulfuric_acid", "H2SO4", "Sulfuric Acid", "硫酸", "liquid", "#E8E0C8", 1.84, 98.08, 10, 337, ["corrosive"]),
    ("nitric_acid", "HNO3", "Nitric Acid", "硝酸", "liquid", "#F0E8D0", 1.51, 63.01, -42, 83, ["corrosive"]),
    ("phosphoric_acid", "H3PO4", "Phosphoric Acid", "磷酸", "liquid", "#F0EFE0", 1.88, 98.0, 42, 158, ["corrosive"]),
    ("acetic_acid", "CH3COOH", "Acetic Acid", "乙酸", "liquid", "#E8E8E0", 1.05, 60.05, 17, 118, ["corrosive"]),
    ("sodium_hydroxide", "NaOH", "Sodium Hydroxide", "氢氧化钠", "solid", "#F0F0F0", 2.13, 40.0, 318, 1388, ["corrosive"]),
    ("sodium_bicarbonate", "NaHCO3", "Sodium Bicarbonate", "碳酸氢钠", "solid", "#F8F8F8", 2.20, 84.0, 50, 851, []),
    ("sodium_carbonate", "Na2CO3", "Sodium Carbonate", "碳酸钠", "solid", "#F4F4F4", 2.54, 106.0, 851, 1600, []),
    ("sodium_chloride", "NaCl", "Sodium Chloride", "氯化钠", "solid", "#FFFFFF", 2.16, 58.44, 801, 1465, []),
    ("calcium_carbonate", "CaCO3", "Calcium Carbonate", "碳酸钙", "solid", "#EFEFEF", 2.71, 100.09, 825, 1339, []),
    ("calcium_hydroxide", "Ca(OH)2", "Calcium Hydroxide", "氢氧化钙", "solid", "#FAFAFA", 2.21, 74.09, 580, 2850, ["base"]),
    ("calcium_oxide", "CaO", "Calcium Oxide", "氧化钙", "solid", "#F0F0F0", 3.34, 56.08, 2572, 2850, ["corrosive"]),
    ("copper_sulfate", "CuSO4", "Copper Sulfate", "硫酸铜", "solid", "#3F8FE8", 3.60, 159.6, 110, 650, ["toxic"]),
    ("copper_sulfate_hydrate", "CuSO4·5H2O", "Copper Sulfate Pentahydrate", "五水合硫酸铜", "solid", "#4FA0F0", 2.286, 249.68, 110, 150, ["toxic"]),
    ("iodine", "I2", "Iodine", "碘", "solid", "#6B4FA0", 4.93, 253.8, 114, 184, ["sublimes", "toxic"]),
    ("sulfur", "S", "Sulfur", "硫", "solid", "#E8D858", 2.07, 32.06, 115, 445, []),
    ("carbon", "C", "Carbon", "碳", "solid", "#3A3A3A", 2.26, 12.01, 3550, 4027, []),
    ("iron", "Fe", "Iron", "铁", "solid", "#C8C8C8", 7.87, 55.85, 1538, 2861, []),
    ("zinc", "Zn", "Zinc", "锌", "solid", "#A8B8C8", 7.14, 65.38, 420, 907, []),
    ("copper", "Cu", "Copper", "铜", "solid", "#C87848", 8.96, 63.55, 1085, 2562, []),
    ("ethanol", "C2H5OH", "Ethanol", "乙醇", "liquid", "#E8E8F0", 0.789, 46.07, -114, 78, ["flammable", "solvent"]),
    ("methanol", "CH3OH", "Methanol", "甲醇", "liquid", "#F0F0F8", 0.792, 32.04, -98, 65, ["toxic", "flammable", "solvent"]),
    ("benzene", "C6H6", "Benzene", "苯", "liquid", "#F0E8D8", 0.879, 78.11, 6, 80, ["toxic", "flammable"]),
    ("toluene", "C7H8", "Toluene", "甲苯", "liquid", "#F0E8D0", 0.867, 92.14, -95, 111, ["flammable"]),
    ("acetone", "C3H6O", "Acetone", "丙酮", "liquid", "#F0F0F0", 0.791, 58.08, -95, 56, ["flammable", "solvent"]),
    ("diethyl_ether", "C4H10O", "Diethyl Ether", "乙醚", "liquid", "#E8F0F0", 0.713, 74.12, -116, 35, ["flammable"]),
    ("glycerin", "C3H8O3", "Glycerin", "甘油", "liquid", "#F8F8F0", 1.261, 92.09, 18, 290, []),
    ("glucose", "C6H12O6", "Glucose", "葡萄糖", "solid", "#F8F8F8", 1.54, 180.16, 146, 290, []),
    ("sucrose", "C12H22O11", "Sucrose", "蔗糖", "solid", "#FFFFFF", 1.59, 342.3, 186, 400, []),
    ("urea", "CH4N2O", "Urea", "尿素", "solid", "#F4F4F4", 1.32, 60.06, 133, 335, []),
    ("methane", "CH4", "Methane", "甲烷", "gas", "#E0E4E8", 0.00066, 16.04, -182, -161, ["flammable"]),
    ("ethene", "C2H4", "Ethene", "乙烯", "gas", "#E4E8E4", 0.00118, 28.05, -169, -104, ["flammable"]),
    ("ethyne", "C2H2", "Ethyne", "乙炔", "gas", "#E8E4E0", 0.00110, 26.04, -81, -84, ["flammable"]),
    ("formaldehyde", "CH2O", "Formaldehyde", "甲醛", "gas", "#F0E8E8", 0.815, 30.03, -92, -19, ["toxic", "flammable"]),
    ("acetaldehyde", "C2H4O", "Acetaldehyde", "乙醛", "liquid", "#F8F0E8", 0.784, 44.05, -123, 20, ["toxic", "flammable"]),
    ("ethyl_acetate", "C4H8O2", "Ethyl Acetate", "乙酸乙酯", "liquid", "#F4F4EC", 0.902, 88.11, -84, 77, ["flammable"]),
    ("hexane", "C6H14", "Hexane", "己烷", "liquid", "#F0F0F0", 0.655, 86.18, -95, 69, ["flammable"]),
    ("hydrogen_peroxide", "H2O2", "Hydrogen Peroxide", "过氧化氢", "liquid", "#E8F4F4", 1.45, 34.01, -0.4, 150, ["oxidizer"]),
    ("silver_nitrate", "AgNO3", "Silver Nitrate", "硝酸银", "solid", "#F4F4F4", 4.35, 169.87, 212, 444, ["oxidizer", "toxic"]),
    ("potassium_permanganate", "KMnO4", "Potassium Permanganate", "高锰酸钾", "solid", "#8A3FA0", 2.70, 158.03, 240, 240, ["oxidizer", "toxic"]),
    ("phenol", "C6H6O", "Phenol", "苯酚", "solid", "#F8E8E8", 1.07, 94.11, 41, 182, ["toxic"]),
    ("mercury", "Hg", "Mercury", "汞", "liquid", "#C8C8C8", 13.53, 200.59, -39, 357, ["toxic"]),
    ("bromine", "Br2", "Bromine", "溴", "liquid", "#8A3F2A", 3.12, 159.81, -7, 59, ["toxic", "corrosive"]),
    ("carbonic_acid", "H2CO3", "Carbonic Acid", "碳酸", "liquid", "#E0F0F0", 1.67, 62.02, 20, 20, ["acid"]),
    ("sodium_sulfate", "Na2SO4", "Sodium Sulfate", "硫酸钠", "solid", "#F8F8F8", 2.66, 142.04, 884, 1429, []),
    ("calcium_chloride", "CaCl2", "Calcium Chloride", "氯化钙", "solid", "#F4F4F4", 2.15, 110.98, 772, 1935, []),
    ("sodium_acetate", "CH3COONa", "Sodium Acetate", "乙酸钠", "solid", "#F8F8F8", 1.53, 82.03, 324, 881, []),
    ("ammonium_chloride", "NH4Cl", "Ammonium Chloride", "氯化铵", "solid", "#F8F8F8", 1.53, 53.49, 338, 520, []),
    ("nitrobenzene", "C6H5NO2", "Nitrobenzene", "硝基苯", "liquid", "#F0E8B8", 1.20, 123.11, 6, 211, ["toxic"]),
    ("zinc_sulfate", "ZnSO4", "Zinc Sulfate", "硫酸锌", "solid", "#F0F0F0", 3.54, 161.47, 680, 740, []),
    ("propane", "C3H8", "Propane", "丙烷", "gas", "#d8e0e8", 0.0019, 44.1, -188, -42, ["flammable"]),
    ("butane", "C4H10", "Butane", "丁烷", "gas", "#d8e0e8", 0.0025, 58.12, -138, -0.5, ["flammable"]),
    ("pentane", "C5H12", "Pentane", "戊烷", "liquid", "#e8e8e0", 0.626, 72.15, -130, 36, ["flammable"]),
    ("heptane", "C7H16", "Heptane", "庚烷", "liquid", "#e8e8e0", 0.684, 100.2, -90, 98, ["flammable"]),
    ("octane", "C8H18", "Octane", "辛烷", "liquid", "#e8e8e0", 0.703, 114.23, -57, 126, ["flammable"]),
    ("cyclohexane", "C6H12", "Cyclohexane", "环己烷", "liquid", "#e8e8f0", 0.779, 84.16, 6, 81, ["flammable"]),
    ("propene", "C3H6", "Propene", "丙烯", "gas", "#d8e4e0", 0.0019, 42.08, -185, -48, ["flammable"]),
    ("propyne", "C3H4", "Propyne", "丙炔", "gas", "#d8e0e4", 0.0017, 40.06, -103, -23, ["flammable"]),
    ("xylene", "C8H10", "Xylene", "二甲苯", "liquid", "#e8e0d0", 0.864, 106.17, -25, 138, ["flammable", "toxic"]),
    ("styrene", "C8H8", "Styrene", "苯乙烯", "liquid", "#e8e4d8", 0.909, 104.15, -30, 145, ["flammable"]),
    ("aniline", "C6H7N", "Aniline", "苯胺", "liquid", "#e0d0c0", 1.022, 93.13, -6, 184, ["toxic"]),
    ("benzoic_acid", "C7H6O2", "Benzoic Acid", "苯甲酸", "solid", "#f4f0e8", 1.27, 122.12, 122, 249, ["acid"]),
    ("naphthalene", "C10H8", "Naphthalene", "萘", "solid", "#f0ece0", 1.14, 128.17, 80, 218, ["flammable"]),
    ("isopropanol", "C3H8O", "Isopropanol", "异丙醇", "liquid", "#e8e8f0", 0.786, 60.1, -89, 82, ["flammable", "solvent"]),
    ("butanol", "C4H10O", "Butanol", "正丁醇", "liquid", "#e8e8f0", 0.81, 74.12, -90, 117, ["flammable", "solvent"]),
    ("ethylene_glycol", "C2H6O2", "Ethylene Glycol", "乙二醇", "liquid", "#e0f0e8", 1.113, 62.07, -13, 197, ["toxic"]),
    ("thf", "C4H8O", "Tetrahydrofuran", "四氢呋喃", "liquid", "#e8e8e0", 0.889, 72.11, -108, 66, ["flammable", "solvent"]),
    ("benzaldehyde", "C7H6O", "Benzaldehyde", "苯甲醛", "liquid", "#f0e8d0", 1.044, 106.12, -26, 179, []),
    ("cyclohexanone", "C6H10O", "Cyclohexanone", "环己酮", "liquid", "#e8e8e0", 0.947, 98.15, -31, 155, ["flammable"]),
    ("formic_acid", "CH2O2", "Formic Acid", "甲酸", "liquid", "#e8f0e8", 1.22, 46.03, 8, 101, ["acid", "corrosive"]),
    ("oxalic_acid", "C2H2O4", "Oxalic Acid", "草酸", "solid", "#f4f4f4", 1.9, 90.03, 189, 365, ["acid", "toxic"]),
    ("citric_acid", "C6H8O7", "Citric Acid", "柠檬酸", "solid", "#f8f8f0", 1.665, 192.12, 153, 175, ["acid"]),
    ("lactic_acid", "C3H6O3", "Lactic Acid", "乳酸", "liquid", "#f0f0e8", 1.209, 90.08, 17, 122, ["acid"]),
    ("methyl_acetate", "C3H6O2", "Methyl Acetate", "乙酸甲酯", "liquid", "#f0f0e8", 0.932, 74.08, -98, 57, ["flammable", "solvent"]),
    ("butyl_acetate", "C6H12O2", "Butyl Acetate", "乙酸丁酯", "liquid", "#f0f0e8", 0.882, 116.16, -78, 126, ["flammable", "solvent"]),
    ("methylamine", "CH5N", "Methylamine", "甲胺", "gas", "#e0f0e0", 0.0009, 31.06, -93, -6, ["toxic", "base"]),
    ("acetamide", "C2H5NO", "Acetamide", "乙酰胺", "solid", "#f4f4f4", 1.16, 59.07, 82, 222, []),
    ("glycine", "C2H5NO2", "Glycine", "甘氨酸", "solid", "#f8f8f8", 1.607, 75.07, 233, 233, []),
    ("alanine", "C3H7NO2", "Alanine", "丙氨酸", "solid", "#f8f8f8", 1.42, 89.09, 297, 297, []),
    ("chloroform", "CHCl3", "Chloroform", "三氯甲烷", "liquid", "#e0e8e0", 1.489, 119.38, -64, 61, ["toxic", "solvent"]),
    ("dichloromethane", "CH2Cl2", "Dichloromethane", "二氯甲烷", "liquid", "#e0e8e0", 1.325, 84.93, -97, 40, ["toxic", "solvent"]),
    ("carbon_tetrachloride", "CCl4", "Carbon Tetrachloride", "四氯化碳", "liquid", "#e0e8e0", 1.594, 153.82, -23, 77, ["toxic"]),
    ("acetonitrile", "C2H3N", "Acetonitrile", "乙腈", "liquid", "#e0e8f0", 0.786, 41.05, -45, 82, ["toxic", "flammable", "solvent"]),
    ("pyridine", "C5H5N", "Pyridine", "吡啶", "liquid", "#f0e8d8", 0.982, 79.1, -42, 115, ["toxic", "base"]),
    ("carbon_disulfide", "CS2", "Carbon Disulfide", "二硫化碳", "liquid", "#f0f0d8", 1.263, 76.14, -112, 46, ["toxic", "flammable"]),
    ("ammonium_nitrate", "NH4NO3", "Ammonium Nitrate", "硝酸铵", "solid", "#f8f8f8", 1.72, 80.04, 169, 210, ["oxidizer"]),
    ("potassium_nitrate", "KNO3", "Potassium Nitrate", "硝酸钾", "solid", "#f8f8f8", 2.11, 101.1, 334, 400, ["oxidizer"]),
    ("hydrogen_sulfide", "H2S", "Hydrogen Sulfide", "硫化氢", "gas", "#e8f0e0", 0.0015, 34.08, -82, -60, ["toxic", "flammable"]),
    ("sulfur_dioxide", "SO2", "Sulfur Dioxide", "二氧化硫", "gas", "#f0f0d8", 0.0026, 64.07, -72, -10, ["toxic"]),
    ("carbon_monoxide", "CO", "Carbon Monoxide", "一氧化碳", "gas", "#e8e8e8", 0.00125, 28.01, -205, -191, ["toxic", "flammable"]),
    ("acetic_anhydride", "C4H6O3", "Acetic Anhydride", "乙酸酐", "liquid", "#f0f0e8", 1.082, 102.09, -73, 140, ["corrosive"]),
    ("sodium_benzoate", "C7H5NaO2", "Sodium Benzoate", "苯甲酸钠", "solid", "#f8f8f8", 1.44, 144.1, 410, 410, []),
    ("magnesium", "Mg", "Magnesium", "镁", "solid", "#d0d0d0", 1.738, 24.305, 650, 1090, ["flammable"]),
    ("aluminium", "Al", "Aluminium", "铝", "solid", "#c8c8d0", 2.7, 26.982, 660, 2470, []),
    ("silver", "Ag", "Silver", "银", "solid", "#e0e0e8", 10.49, 107.87, 962, 2162, []),
    ("sodium", "Na", "Sodium", "钠", "solid", "#e0e0e0", 0.968, 22.99, 98, 883, ["flammable"]),
    ("potassium", "K", "Potassium", "钾", "solid", "#e0e0e0", 0.862, 39.098, 63, 759, ["flammable"]),
    ("calcium", "Ca", "Calcium", "钙", "solid", "#d8d8d8", 1.55, 40.078, 842, 1484, []),    ("hydrogen_bromide", "HBr", "Hydrogen Bromide", "溴化氢", "gas", "#f0e8e0", 0.0035, 80.91, -87, -67, ["toxic", "corrosive"]),
    ("hydrogen_cyanide", "HCN", "Hydrogen Cyanide", "氰化氢", "liquid", "#e8e8e8", 0.687, 27.03, -13, 26, ["toxic"]),
    ("nitric_oxide", "NO", "Nitric Oxide", "一氧化氮", "gas", "#e0e4e8", 0.00134, 30.01, -164, -152, ["toxic"]),
    ("nitrogen_dioxide", "NO2", "Nitrogen Dioxide", "二氧化氮", "gas", "#c87840", 0.00205, 46.01, -9, 21, ["toxic", "corrosive"]),
    ("chloromethane", "CH3Cl", "Chloromethane", "氯甲烷", "gas", "#e0e8e0", 0.0023, 50.49, -97, -24, ["flammable", "toxic"]),
    ("bromoethane", "C2H5Br", "Bromoethane", "溴乙烷", "liquid", "#e8e0d8", 1.46, 108.97, -119, 38, ["toxic", "flammable"]),
    ("dibromoethane", "C2H4Br2", "1,2-Dibromoethane", "1,2-二溴乙烷", "liquid", "#e8d8d0", 2.17, 187.86, 9, 132, ["toxic"]),
    ("chlorobenzene", "C6H5Cl", "Chlorobenzene", "氯苯", "liquid", "#e8e8e0", 1.106, 112.56, -45, 132, ["toxic", "flammable"]),
    ("ethylbenzene", "C8H10", "Ethylbenzene", "乙苯", "liquid", "#e8e0d0", 0.867, 106.17, -95, 136, ["flammable"]),
    ("benzenesulfonic_acid", "C6H6O3S", "Benzenesulfonic Acid", "苯磺酸", "solid", "#f0ece0", 1.32, 158.17, 44, 190, ["corrosive"]),
    ("tribromophenol", "C6H3Br3O", "2,4,6-Tribromophenol", "2,4,6-三溴苯酚", "solid", "#f0f0f0", 2.55, 330.8, 95, 244, ["toxic"]),
    ("sodium_phenoxide", "C6H5NaO", "Sodium Phenoxide", "苯酚钠", "solid", "#f4f0e8", 1.22, 116.09, 80, 80, []),
    ("ethylamine", "C2H7N", "Ethylamine", "乙胺", "gas", "#e8f0e8", 0.0016, 45.08, -81, 17, ["toxic", "base", "flammable"]),
    ("ethylammonium_chloride", "C2H8ClN", "Ethylammonium Chloride", "氯化乙铵", "solid", "#f8f8f8", 1.11, 81.55, 140, 140, []),
    ("ethyl_benzoate", "C9H10O2", "Ethyl Benzoate", "苯甲酸乙酯", "liquid", "#f0ece0", 1.045, 150.17, -34, 213, ["flammable"]),
    ("aluminium_chloride", "AlCl3", "Aluminium Chloride", "氯化铝", "solid", "#e8e8e8", 2.48, 133.34, 190, 180, ["corrosive"]),
    ("aluminium_nitrate", "Al(NO3)3", "Aluminium Nitrate", "硝酸铝", "solid", "#f0f0f0", 1.72, 212.99, 73, 135, ["oxidizer", "corrosive"]),
    ("iron_dichloride", "FeCl2", "Iron(II) Chloride", "氯化亚铁", "solid", "#c8d0c8", 3.16, 126.75, 677, 1023, []),
    ("iron_trichloride", "FeCl3", "Iron(III) Chloride", "氯化铁", "solid", "#a07840", 2.9, 162.2, 306, 315, ["corrosive"]),
    ("magnesium_chloride", "MgCl2", "Magnesium Chloride", "氯化镁", "solid", "#f0f0f0", 2.32, 95.21, 714, 1412, []),
    ("copper_nitrate", "Cu(NO3)2", "Copper(II) Nitrate", "硝酸铜", "solid", "#3878c8", 3.05, 187.56, 114, 170, ["oxidizer", "toxic"]),
    ("zinc_chloride", "ZnCl2", "Zinc Chloride", "氯化锌", "solid", "#f0f0f0", 2.91, 136.29, 290, 732, ["corrosive"]),
    ("barium_chloride", "BaCl2", "Barium Chloride", "氯化钡", "solid", "#f8f8f8", 3.86, 208.23, 962, 1560, ["toxic"]),
    ("barium_sulfate", "BaSO4", "Barium Sulfate", "硫酸钡", "solid", "#f8f8f8", 4.49, 233.39, 1580, 1600, ["toxic"]),
    ("silver_chloride", "AgCl", "Silver Chloride", "氯化银", "solid", "#f0f0ee", 5.56, 143.32, 455, 1547, []),
    ("sodium_nitrate", "NaNO3", "Sodium Nitrate", "硝酸钠", "solid", "#f8f8f8", 2.26, 84.99, 308, 380, ["oxidizer"]),
    ("chloroauric_acid", "HAuCl4", "Chloroauric Acid", "氯金酸", "solid", "#e8c848", 3.9, 339.79, 30, 30, ["corrosive", "toxic"]),
    ("manganese_dioxide", "MnO2", "Manganese Dioxide", "二氧化锰", "solid", "#383838", 5.03, 86.94, 535, 535, ["oxidizer"]),    ("gold", "Au", "Gold", "金", "solid", "#e8c848", 19.32, 196.97, 1064, 2856, []),    ("potassium_hydrogen_sulfate", "KHSO4", "Potassium Hydrogen Sulfate", "硫酸氢钾", "solid", "#f0f0f0", 2.24, 136.17, 197, 197, ["corrosive"]),
    ("nitrotoluene", "C7H7NO2", "Nitrotoluene", "硝基甲苯", "liquid", "#f0e8c8", 1.16, 137.14, -9, 238, ["toxic", "flammable"]),
    ("glyceryl_tristearate", "C57H110O6", "Glyceryl Tristearate", "硬脂酸甘油酯（油脂）", "solid", "#f8f4e8", 0.9, 891.48, 60, 60, []),
    ("sodium_stearate", "C18H35NaO2", "Sodium Stearate", "硬脂酸钠（肥皂）", "solid", "#f8f8f4", 0.96, 306.46, 245, 245, []),
    ("glycine_hydrochloride", "C2H6ClNO2", "Glycine Hydrochloride", "甘氨酸盐酸盐", "solid", "#f8f8f8", 1.32, 111.53, 180, 180, []),
    ("benzyl_alcohol", "C7H8O", "Benzyl Alcohol", "苯甲醇", "liquid", "#f0ece0", 1.045, 108.14, -15, 205, ["toxic"]),    ("sodium_salicylate", "C7H5NaO3", "Sodium Salicylate", "水杨酸钠", "solid", "#f8f8f8", 1.55, 160.1, 200, 200, []),
    ("salicylic_acid", "C7H6O3", "Salicylic Acid", "水杨酸", "solid", "#f8f8f0", 1.44, 138.12, 159, 211, []),
    ("sodium_thiosulfate", "Na2S2O3", "Sodium Thiosulfate", "硫代硫酸钠", "solid", "#f8f8f8", 1.67, 158.11, 48, 100, []),
    ("sodium_iodide", "NaI", "Sodium Iodide", "碘化钠", "solid", "#f8f8f8", 3.67, 149.89, 661, 1304, []),
    ("sodium_tetrathionate", "Na2S4O6", "Sodium Tetrathionate", "连四硫酸钠", "solid", "#f8f8f8", 2.17, 270.24, 100, 100, []),    ("sodium_ethoxide", "C2H5NaO", "Sodium Ethoxide", "乙醇钠", "solid", "#f8f8f0", 0.868, 68.05, 260, 260, ["corrosive"]),
    ("polystyrene", "C8H8", "Polystyrene", "聚苯乙烯", "solid", "#f8f8f8", 1.05, 104.15, 100, 100, []),
    ("fructose", "C6H12O6", "Fructose", "果糖", "solid", "#f8f8f8", 1.69, 180.16, 103, 103, []),    ("ethane", "C2H6", "Ethane", "乙烷", "gas", "#d8e0e8", 0.00136, 30.07, -182, -89, ["flammable"]),
    ("chloroethane", "C2H5Cl", "Chloroethane", "氯乙烷", "gas", "#e0e8e0", 0.0029, 64.51, -139, 12, ["flammable"]),
    ("propanol", "C3H8O", "Propan-1-ol", "正丙醇", "liquid", "#e8e8f0", 0.803, 60.1, -126, 97, ["flammable", "solvent"]),
]

# id, en, zh, shape, capacity, capacities, flags, color, prompt
# flags vocabulary: MEASURES, CAN_HEAT, REACTOR, SEALED, GAS_CONTAINER, STORAGE,
#   FILTERS, DISTILLS, CONDENSES, EVAPORATES, SEPARATES, MIXES, GRINDS, DRIES,
#   CONNECTOR, VALVE, PUMP, HEATER, STIRRER, MANTLE, PLACEABLE, PIPE
APPARATUS = [
    # ---- tubes ----
    ("test_tube", "Test Tube", "试管", "tube", 25, [10, 25], ["MEASURES", "CAN_HEAT"], "#cfe9f5",
     "glass test tube"),
    ("graduated_tube", "Graduated Test Tube", "刻度试管", "tube", 25, [10, 25], ["MEASURES", "CAN_HEAT"], "#cfe9f5",
     "glass test tube with measurement marks"),
    ("stoppered_tube", "Stoppered Test Tube", "具塞试管", "tube", 25, [10, 25], ["MEASURES", "SEALED"], "#cfe9f5",
     "glass test tube with cork stopper"),
    ("centrifuge_tube", "Centrifuge Tube", "离心管", "tube", 15, [5, 15], ["MEASURES"], "#d8eef8",
     "small centrifuge tube"),
    # ---- beakers / flasks ----
    ("beaker", "Beaker", "烧杯", "beaker", 500, [100, 250, 500, 1000, 5000], ["MEASURES", "CAN_HEAT", "REACTOR", "MIXES", "PLACEABLE"], "#d8ecf8",
     "glass beaker"),
    ("tall_beaker", "Tall Beaker", "高型烧杯", "beaker_tall", 500, [100, 250, 500, 1000], ["MEASURES", "CAN_HEAT", "REACTOR", "MIXES", "PLACEABLE"], "#d8ecf8",
     "tall narrow glass beaker"),
    ("round_flask", "Round-Bottom Flask", "圆底烧瓶", "round_flask", 250, [100, 250, 500, 1000], ["REACTOR", "CAN_HEAT", "PLACEABLE"], "#cfe9f5",
     "round bottom boiling flask"),
    ("multi_neck_flask", "Multi-Neck Flask", "多口烧瓶", "multi_flask", 500, [250, 500, 1000], ["REACTOR", "CAN_HEAT", "PLACEABLE"], "#cfe9f5",
     "three neck round bottom flask"),
    ("flat_flask", "Flat-Bottom Flask", "平底烧瓶", "flat_flask", 250, [100, 250, 500, 1000], ["REACTOR", "CAN_HEAT", "PLACEABLE"], "#cfe9f5",
     "flat bottom flask"),
    ("erlenmeyer", "Erlenmeyer Flask", "锥形瓶", "erlenmeyer", 250, [100, 250, 500, 1000], ["MEASURES", "CAN_HEAT", "REACTOR", "PLACEABLE"], "#cfe9f5",
     "erlenmeyer conical flask"),
    ("iodine_flask", "Iodine Flask", "碘量瓶", "erlenmeyer", 250, [100, 250, 500], ["MEASURES", "REACTOR", "SEALED", "PLACEABLE"], "#cfe9f5",
     "stoppered iodine flask"),
    ("kjeldahl_flask", "Kjeldahl Flask", "凯氏烧瓶", "kjeldahl", 250, [100, 250, 500], ["REACTOR", "CAN_HEAT", "PLACEABLE"], "#cfe9f5",
     "long neck pear shaped kjeldahl flask"),
    ("distillation_flask", "Distillation Flask", "蒸馏烧瓶", "distill_flask", 250, [100, 250, 500, 1000], ["REACTOR", "CAN_HEAT", "DISTILLS", "PLACEABLE"], "#cfe9f5",
     "distillation flask with side arm"),
    ("pear_flask", "Pear-Shaped Flask", "梨形烧瓶", "pear_flask", 100, [50, 100, 250], ["REACTOR", "CAN_HEAT", "PLACEABLE"], "#cfe9f5",
     "pear shaped flask"),
    ("evaporating_dish", "Evaporating Dish", "蒸发器", "evap_dish", 250, [100, 250, 500], ["CAN_HEAT", "EVAPORATES", "PLACEABLE"], "#e8e0d0",
     "porcelain evaporating dish"),
    ("retort", "Retort", "曲颈甑", "retort", 250, [100, 250, 500], ["REACTOR", "CAN_HEAT", "DISTILLS"], "#cfe9f5",
     "glass retort with curved neck"),
    # ---- measuring ----
    ("measuring_cylinder", "Measuring Cylinder", "量筒", "cylinder", 100, [25, 50, 100, 250, 500], ["MEASURES", "PLACEABLE"], "#d8ecf8",
     "glass measuring cylinder with scale"),
    ("measuring_cup", "Measuring Cup", "量杯", "cup", 250, [100, 250, 500], ["MEASURES", "PLACEABLE"], "#d8ecf8",
     "glass measuring cup"),
    ("volumetric_flask", "Volumetric Flask", "容量瓶", "volumetric", 250, [100, 250, 500, 1000], ["MEASURES", "SEALED", "PLACEABLE"], "#d8ecf8",
     "volumetric flask with long thin neck"),
    ("pipette", "Pipette", "移液管", "pipette", 25, [5, 10, 25, 50], ["MEASURES"], "#d8ecf8",
     "volumetric glass pipette"),
    ("graduated_pipette", "Graduated Pipette", "刻度吸管", "pipette", 10, [5, 10, 25], ["MEASURES"], "#d8ecf8",
     "graduated glass pipette"),
    ("one_mark_pipette", "One-Mark Pipette", "单标线吸管", "pipette", 25, [5, 10, 25, 50], ["MEASURES"], "#d8ecf8",
     "single mark volumetric pipette"),
    ("burette", "Burette", "滴定管", "burette", 50, [25, 50], ["MEASURES"], "#d8ecf8",
     "glass burette with stopcock"),
    ("acid_burette", "Acid Burette", "酸式滴定管", "burette", 50, [25, 50], ["MEASURES"], "#d8ecf8",
     "acid burette with glass stopcock"),
    ("alkali_burette", "Alkali Burette", "碱式滴定管", "burette", 50, [25, 50], ["MEASURES"], "#d8ecf8",
     "alkali burette with rubber pinch valve"),
    ("micro_burette", "Micro Burette", "微量滴定管", "burette", 10, [2, 5, 10], ["MEASURES"], "#d8ecf8",
     "micro burette"),
    ("semimicro_burette", "Semimicro Burette", "半微量滴定管", "burette", 25, [10, 25], ["MEASURES"], "#d8ecf8",
     "semimicro burette"),
    ("dropper", "Dropper", "滴管", "dropper", 5, [2, 5], ["MEASURES"], "#d8ecf8",
     "glass dropper with rubber bulb"),
    ("thermometer", "Thermometer", "温度计", "thermometer", 0, [], ["MEASURES", "ATTACH"], "#d8ecf8",
     "glass thermometer"),
    ("hydrometer", "Hydrometer", "比重计", "thermometer", 0, [], ["MEASURES"], "#d8ecf8",
     "glass hydrometer"),
    ("saccharimeter", "Saccharimeter", "糖量计", "thermometer", 0, [], ["MEASURES"], "#d8ecf8",
     "glass saccharimeter"),
    ("balance", "Balance", "天平", "balance", 0, [], ["MEASURES"], "#c0c8d0",
     "laboratory balance scale"),
    # ---- storage bottles ----
    ("reagent_bottle", "Reagent Bottle", "试剂瓶", "bottle", 500, [100, 500, 1000, 5000, 10000], ["STORAGE", "SEALED"], "#cfe9f5",
     "glass reagent bottle"),
    ("fine_mouth_bottle", "Fine-Mouth Bottle", "细口瓶", "fine_bottle", 500, [100, 500, 1000, 5000, 10000], ["STORAGE", "SEALED"], "#cfe9f5",
     "narrow neck reagent bottle"),
    ("wide_mouth_bottle", "Wide-Mouth Bottle", "广口瓶", "wide_bottle", 500, [100, 500, 1000, 5000, 10000], ["STORAGE", "SEALED"], "#cfe9f5",
     "wide mouth glass jar"),
    ("bottom_drain_bottle", "Bottom-Drain Bottle", "下口瓶", "fine_bottle", 500, [100, 500, 1000, 5000, 10000], ["STORAGE", "SEALED"], "#cfe9f5",
     "bottle with bottom drain outlet"),
    ("brown_bottle", "Brown Bottle", "棕色瓶", "brown_bottle", 500, [100, 500, 1000, 5000, 10000], ["STORAGE", "SEALED"], "#b98a5a",
     "brown amber glass bottle"),
    ("drop_bottle", "Dropping Bottle", "滴瓶", "bottle", 100, [100, 500, 1000, 5000, 10000], ["STORAGE", "SEALED"], "#cfe9f5",
     "dropping bottle"),
    ("wash_bottle", "Wash Bottle", "洗瓶", "wash_bottle", 500, [100, 500, 1000, 5000, 10000], ["STORAGE"], "#cfe9f5",
     "plastic wash bottle"),
    ("weighing_bottle", "Weighing Bottle", "称量瓶", "wide_bottle", 50, [25, 50], ["STORAGE", "SEALED"], "#cfe9f5",
     "low wide weighing bottle"),
    ("gas_bottle", "Gas Collecting Bottle", "集气瓶", "gas_bottle", 500, [500, 5000, 10000, 50000, 100000], ["GAS_CONTAINER", "SEALED", "PLACEABLE"], "#cfe9f5",
     "wide gas collecting bottle"),
    ("dewar_flask", "Dewar Flask", "杜瓦瓶", "dewar", 500, [500, 1000, 5000], ["STORAGE", "SEALED"], "#9aa3ad",
     "silvered vacuum dewar flask"),
    # ---- dishes / plates ----
    ("petri_dish", "Petri Dish", "培养皿", "dish", 50, [25, 50], [], "#d8ecf8",
     "glass petri dish"),
    ("watch_glass", "Watch Glass", "表面皿", "watch_glass", 25, [10, 25], [], "#d8ecf8",
     "round watch glass"),
    ("crystallizing_dish", "Crystallizing Dish", "结晶皿", "dish", 250, [100, 250, 500], ["MIXES", "EVAPORATES", "PLACEABLE"], "#d8ecf8",
     "glass crystallizing dish"),
    ("colorimetric_tube", "Colorimetric Tube", "比色管", "tube", 50, [25, 50], ["MEASURES"], "#d8ecf8",
     "colorimetric comparison tube"),
    # ---- condensers / columns ----
    ("condenser", "Condenser", "冷凝管", "condenser", 0, [], ["CONDENSES", "ATTACH"], "#d8ecf8",
     "liebig condenser tube"),
    ("liebig_condenser", "Liebig Condenser", "直形冷凝管", "condenser", 0, [], ["CONDENSES", "ATTACH"], "#d8ecf8",
     "straight liebig condenser"),
    ("allihn_condenser", "Allihn Condenser", "球形冷凝管", "condenser", 0, [], ["CONDENSES", "ATTACH", "REFLUX"], "#d8ecf8",
     "allihn bulb condenser"),
    ("coil_condenser", "Coil Condenser", "蛇形冷凝管", "condenser", 0, [], ["CONDENSES", "ATTACH", "REFLUX"], "#d8ecf8",
     "coil condenser"),
    ("air_condenser", "Air Condenser", "空气冷凝管", "condenser", 0, [], ["CONDENSES", "ATTACH"], "#d8ecf8",
     "air cooled condenser tube"),
    ("fractionating_tube", "Fractionating Tube", "分馏管", "column", 0, [], ["DISTILLS", "CONNECTOR", "FRACTIONATES", "ATTACH"], "#d8ecf8",
     "fractionating tube"),
    ("fractionating_column", "Fractionating Column", "分馏柱", "column", 0, [], ["DISTILLS", "FRACTIONATES", "ATTACH"], "#d8ecf8",
     "fractionating column with packing"),
    ("rectifying_column", "Rectifying Column", "精馏柱", "column", 0, [], ["DISTILLS", "FRACTIONATES", "ATTACH"], "#d8ecf8",
     "rectifying distillation column"),
    # ---- fittings ----
    ("stir_rod", "Glass Stirring Rod", "玻璃棒", "stir_rod", 0, [], ["MIXES", "ATTACH"], "#cfe9f5",
     "glass stirring rod"),
    ("connecting_tube", "Connecting Tube", "连接管", "connector", 0, [], ["PIPE"], "#cfe9f5",
     "glass connecting tube"),
    ("connector", "Connector", "接头", "connector", 0, [], ["PIPE"], "#cfe9f5",
     "glass tube connector joint"),
    ("stopper", "Stopper", "塞", "stopper", 0, [], ["SEALED", "ATTACH"], "#8a5a2b",
     "rubber stopper"),
    ("valve", "Valve", "阀", "valve", 0, [], ["VALVE", "ATTACH"], "#9aa3ad",
     "glass stopcock valve"),
    ("y_tube", "Y-Tube", "Y型管", "y_tube", 0, [], ["CONNECTOR", "ATTACH"], "#cfe9f5",
     "glass y shaped tube"),
    ("t_tube", "T-Tube", "T型管", "t_tube", 0, [], ["CONNECTOR", "ATTACH"], "#cfe9f5",
     "glass t shaped tube"),
    ("siphon", "Siphon Tube", "虹吸管", "siphon", 0, [], ["CONNECTOR", "ATTACH"], "#cfe9f5",
     "glass siphon u tube"),
    ("glass_stopper", "Glass Stopper", "玻璃塞", "stopper", 0, [], ["SEALED", "ATTACH"], "#cfe9f5",
     "ground glass stopper"),
    ("distilling_head", "Distilling Head", "蒸馏头", "y_tube", 0, [], ["DISTILLS", "CONNECTOR", "ATTACH"], "#cfe9f5",
     "glass distilling head"),
    ("fractionating_head", "Fractionating Head", "分馏头", "y_tube", 0, [], ["DISTILLS", "CONNECTOR", "ATTACH"], "#cfe9f5",
     "glass fractionating head"),
    ("thermometer_adapter", "Thermometer Adapter", "温度计套管", "connector", 0, [], ["CONNECTOR", "ATTACH"], "#cfe9f5",
     "thermometer adapter tube"),
    ("receiver_adapter", "Receiver Adapter", "接收管", "connector", 0, [], ["CONNECTOR", "DISTILLS", "ATTACH"], "#cfe9f5",
     "glass receiver adapter"),
    # ---- funnels ----
    ("funnel", "Funnel", "漏斗", "funnel", 0, [], ["FILTERS", "ATTACH"], "#d8ecf8",
     "glass funnel"),
    ("glass_funnel", "Glass Funnel", "普通玻璃漏斗", "funnel", 0, [], ["FILTERS", "ATTACH"], "#d8ecf8",
     "plain glass funnel"),
    ("separating_funnel", "Separating Funnel", "分液漏斗", "sep_funnel", 250, [100, 250, 500], ["SEPARATES", "PLACEABLE"], "#d8ecf8",
     "separating funnel with stopcock"),
    ("globe_sep_funnel", "Globe Separating Funnel", "球形分液漏斗", "sep_funnel", 250, [100, 250, 500], ["SEPARATES"], "#d8ecf8",
     "globe shaped separating funnel"),
    ("pear_sep_funnel", "Pear Separating Funnel", "梨形分液漏斗", "sep_funnel", 250, [100, 250, 500], ["SEPARATES"], "#d8ecf8",
     "pear shaped separating funnel"),
    ("cylindrical_sep_funnel", "Cylindrical Separating Funnel", "圆筒形分液漏斗", "sep_funnel", 250, [100, 250, 500], ["SEPARATES"], "#d8ecf8",
     "cylindrical separating funnel"),
    ("drop_funnel", "Dropping Funnel", "滴液漏斗", "sep_funnel", 100, [50, 100, 250], ["SEPARATES", "ATTACH"], "#d8ecf8",
     "dropping funnel"),
    ("pressure_equalizing_funnel", "Pressure-Equalizing Funnel", "恒压滴液漏斗", "sep_funnel", 100, [50, 100, 250], ["SEPARATES", "ATTACH"], "#d8ecf8",
     "pressure equalizing dropping funnel"),
    ("fritted_funnel", "Fritted Funnel", "砂芯漏斗", "funnel", 0, [], ["FILTERS", "ATTACH"], "#d8ecf8",
     "funnel with fritted glass disc"),
    ("buchner_funnel", "Buchner Funnel", "布氏漏斗", "funnel", 0, [], ["FILTERS", "ATTACH"], "#e8e0d0",
     "porcelain buchner funnel"),
    ("filter_flask", "Filter Flask", "抽滤瓶", "distill_flask", 250, [100, 250, 500, 1000], ["FILTERS", "SEALED", "PLACEABLE"], "#d8ecf8",
     "thick wall filter flask with side arm"),
    ("suction_flask", "Suction Flask", "吸滤瓶", "distill_flask", 250, [100, 250, 500, 1000], ["FILTERS", "SEALED", "PLACEABLE"], "#d8ecf8",
     "suction filter flask"),
    ("fritted_filter_ball", "Fritted Filter Ball", "砂芯滤球", "connector", 0, [], ["FILTERS"], "#d8ecf8",
     "fritted glass filter ball"),
    ("fritted_filter", "Fritted Filter", "砂芯滤器", "funnel", 0, [], ["FILTERS"], "#d8ecf8",
     "fritted glass filter"),
    # ---- gas handling ----
    ("gas_wash_bottle", "Gas Washing Bottle", "洗气瓶", "gas_bottle", 500, [100, 500, 1000, 5000, 10000], ["GAS_CONTAINER"], "#cfe9f5",
     "gas washing bottle"),
    ("gas_generator", "Gas Generator", "气体发生器", "gasholder", 5000, [500, 5000, 10000, 50000, 100000], ["GAS_CONTAINER", "REACTOR", "PLACEABLE"], "#cfe9f5",
     "gas generator apparatus"),
    ("kipp_generator", "Kipp Generator", "启普发生器", "gasholder", 5000, [500, 5000, 10000, 50000, 100000], ["GAS_CONTAINER", "REACTOR", "PLACEABLE"], "#cfe9f5",
     "kipp gas generator"),
    ("gas_drying_bottle", "Gas Drying Bottle", "气体干燥瓶", "gas_bottle", 500, [100, 500, 1000, 5000, 10000], ["GAS_CONTAINER", "DRIES", "PLACEABLE"], "#cfe9f5",
     "gas drying bottle"),
    ("drying_tube", "Drying Tube", "干燥管", "column", 0, [], ["DRIES", "CONNECTOR", "ATTACH"], "#cfe9f5",
     "u shaped drying tube"),
    ("drying_tower", "Drying Tower", "干燥塔", "column", 0, [], ["DRIES", "ATTACH"], "#cfe9f5",
     "glass drying tower"),
    ("desiccator", "Desiccator", "干燥器", "desiccator", 500, [100, 500, 1000], ["DRIES", "SEALED", "PLACEABLE"], "#e8e0d0",
     "glass desiccator"),
    ("vacuum_desiccator", "Vacuum Desiccator", "真空干燥器", "desiccator", 500, [100, 500, 1000], ["DRIES", "SEALED", "PLACEABLE"], "#e8e0d0",
     "vacuum desiccator"),
    # ---- heating / mechanical ----
    ("litmus_paper", "Litmus Paper", "石蕊试纸", "strip", 0, [], ["MEASURES"], "#e08080",
     "red and blue litmus test paper"),
    ("phenolphthalein", "Phenolphthalein", "酚酞试剂", "dropper", 20, [10, 20], ["MEASURES"], "#f4e8f0",
     "phenolphthalein indicator dropper bottle"),
    ("methyl_orange", "Methyl Orange", "甲基橙试剂", "dropper", 20, [10, 20], ["MEASURES"], "#f0c860",
     "methyl orange indicator dropper bottle"),
    ("alcohol_lamp", "Alcohol Lamp", "酒精灯", "lamp", 100, [], ["CAN_HEAT"], "#cfe9f5",
     "alcohol lamp with wick"),
    ("mortar", "Mortar", "研钵", "mortar", 100, [50, 100], ["GRINDS"], "#e8e0d0",
     "porcelain mortar and pestle"),
    ("heating_mantle", "Heating Mantle", "电加热套", "heating_mantle", 500, [250, 500, 1000], ["MANTLE"], "#7a5a4a",
     "electric heating mantle"),
    ("magnetic_stirrer", "Magnetic Stirring Hotplate", "磁搅拌电加热套", "stirrer", 500, [250, 500, 1000], ["STIRRER"], "#9aa3ad",
     "magnetic stirring hotplate"),
    ("compressor", "Gas Compressor", "气体压缩机", "machine", 0, [], ["COMPRESSOR"], "#b09a6a",
     "brass laboratory gas compressor"),
    ("pump", "Pump", "充入抽出泵", "pump", 0, [], ["PUMP"], "#9aa3ad",
     "laboratory vacuum pump"),

    ("electrolysis_cell", "Electrolysis Cell", "\u7535\u89e3\u69fd", "electrolysis_cell", 1000,
     [1000, 5000, 10000, 50000, 100000], ["REACTOR", "MIXES", "ELECTROLYSES", "PLACEABLE"], "#cfe9f5",
     "glass electrolysis cell with two electrode plates"),
]


def write_substances() -> None:
    out = []
    for (sid, formula, en, zh, state, color, density, mm, mp, bp, flags) in SUBSTANCES:
        out.append({
            "id": sid, "formula": formula, "name_en": en, "name_zh": zh,
            "state": state, "color": color, "density": density, "molar_mass": mm,
            "melting_c": mp, "boiling_c": bp, "flags": flags,
        })
    p = RES / "data" / "chemical" / "substances" / "builtin.json"
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(out, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("substances:", p, len(out))


def write_apparatus() -> None:
    out = []
    # Create-style rule: anything that can hold chemicals is placeable on the
    # ground. Attachments, machines and pipes keep their dedicated handling.
    MACHINE_FLAGS = ("PLACEABLE", "ATTACH", "MANTLE", "STIRRER", "PUMP", "PIPE", "COMPRESSOR")
    DEVICES = {"balance", "mortar", "watch_glass", "petri_dish"}
    # distillate recovery per condenser/column (air condensers are far less
    # efficient than water-cooled Liebig / coil condensers)
    CONDENSER_EFFICIENCY = {
        "air_condenser": 0.5, "condenser": 0.9,
        "liebig_condenser": 0.95, "allihn_condenser": 0.95, "coil_condenser": 0.98,
        "fractionating_column": 0.85, "rectifying_column": 0.85,
        "fractionating_tube": 0.7,
    }
    for (aid, en, zh, shape, cap, caps, flags, color, prompt) in APPARATUS:
        flags = list(flags)
        if aid in DEVICES or (cap > 0 and not any(f in flags for f in MACHINE_FLAGS)):
            flags.append("PLACEABLE")
        out.append({
            "id": aid, "name_en": en, "name_zh": zh, "shape": shape,
            "capacity": cap, "capacities": caps, "flags": flags,
            "color": color, "prompt": prompt,
            "condensing_efficiency": CONDENSER_EFFICIENCY.get(aid, 1.0),
        })
    p = RES / "assets" / "chemical" / "apparatus" / "builtin.json"
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(json.dumps(out, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("apparatus:", p, len(out))


def write_lang() -> None:
    en = {"itemGroup.chemical": "Chemical",
          "chemical.tooltip.capacity": "Capacity: %s mL",
          "chemical.tooltip.temperature": "Temperature: %s C",
          "chemical.tooltip.sealed": "Sealed",
          "chemical.tooltip.attachments": "Attachments: %s",
           "chemical.machine.title": "Machine Settings",
           "chemical.machine.power": "Power %s W",
           "chemical.status.title": "Apparatus Status",
           "chemical.status.jacket": "Cooling Jacket",
           "chemical.status.pump": "Pump",
           "chemical.status.coolant": "Coolant %s C  %s / %s mL",
           "chemical.status.flow": "Flow %s L/s",
           "chemical.status.interfaces": "Ports: TUBE x6",
           "chemical.status.tank": "Tank %s / %s mL",
           "chemical.status.rpm": "Speed %s RPM",
           "chemical.status.budget": "Flow budget %s mL/tick",
           "chemical.status.water_only": "Water only (place next to water or use a water bucket)",
           "chemical.msg.pump_water_only": "This pump only accepts water",
           "chemical.status.rpm_slider": "Speed %s RPM",
           "chemical.status.mode_extract": "Mode: EXTRACT (pull)",
           "chemical.status.mode_insert": "Mode: INSERT (push)",
           "chemical.status.unavailable": "No instrument status available",
           "chemical.reactor.dtdt": "dT/dt %s K/tick",
           "chemical.reactor.rates": "Reaction rates",
           "chemical.reactor.dose": "Dose %s mL/tick",
           "chemical.reactor.funnel": "Funnel %s mL",
           "chemical.reactor.coolant": "Coolant %s C  %s L/s",
           "chemical.msg.funnel_charged": "Dropping funnel charged: %.1f mL (dose %.1f mL/tick)",
           "block.chemical.cooling_jacket": "Cooling Jacket",
           "item.chemical.cooling_jacket": "Cooling Jacket",
           "item.chemical.config_wand": "Config Wand",
           "block.chemical.apparatus": "Apparatus",
           "item.chemical.apparatus": "Apparatus",
           "chemical.machine.temperature": "Temperature: %s C",
           "chemical.machine.rpm": "Stirring: %s RPM",
           "chemical.reactor.title": "Reactor",
           "chemical.reactor.temperature": "Temperature: %s C",
           "chemical.reactor.pressure": "Pressure: %s kPa",
           "chemical.reactor.ph": "pH: %s",
           "chemical.reactor.capacity": "Volume: %s / %s mL",
           "chemical.reactor.contents": "Contents",
           "chemical.reactor.empty": "Empty",
           "chemical.reactor.no_reaction": "No reaction running",
           "chemical.reactor.unavailable": "Vessel unavailable",
           "chemical.reactor.warn_overpressure": "WARNING: overpressure",
           "chemical.reactor.warn_bumping": "WARNING: bumping (superheated)",
           "chemical.reactor.warn_leak": "WARNING: joint leak (port mismatch)",
           "chemical.reactor.unknown_apparatus": "WARNING: unknown apparatus (definition deleted)",
           "chemical.reactor.missing_content": "WARNING: content deleted (use /chemistry vessel clear)",
          "chemical.tooltip.empty": "Empty",
          "chemical.tooltip.content": "%s (%s) %s mL",
          "chemical.tooltip.total": "Total volume: %s mL",
          "chemical.state.solid": "Solid", "chemical.state.liquid": "Liquid", "chemical.state.gas": "Gas"}
    zh = {"itemGroup.chemical": "化学",
          "chemical.tooltip.capacity": "容量: %s mL",
          "chemical.tooltip.temperature": "温度: %s °C",
          "chemical.tooltip.sealed": "已密封",
          "chemical.tooltip.attachments": "已安装器材：%s",
           "chemical.machine.title": "设备设置",
           "chemical.machine.power": "功率 %s W",
           "chemical.status.title": "仪器状态",
           "chemical.status.jacket": "冷却夹套",
           "chemical.status.pump": "泵",
           "chemical.status.coolant": "冷却液 %s C  %s / %s mL",
           "chemical.status.flow": "流量 %s L/s",
           "chemical.status.interfaces": "接口：六面 TUBE",
           "chemical.status.tank": "储罐 %s / %s mL",
           "chemical.status.rpm": "转速 %s RPM",
           "chemical.status.budget": "流量预算 %s mL/tick",
           "chemical.status.water_only": "只接受水（放在水源旁或用桶加水）",
           "chemical.msg.pump_water_only": "泵只接受水",
           "chemical.status.rpm_slider": "转速 %s RPM",
           "chemical.status.mode_extract": "模式：抽取（EXTRACT）",
           "chemical.status.mode_insert": "模式：注入（INSERT）",
           "chemical.status.unavailable": "该仪器没有状态面板",
           "chemical.reactor.dtdt": "dT/dt %s K/tick",
           "chemical.reactor.rates": "反应速率",
           "chemical.reactor.dose": "滴加速率 %s mL/tick",
           "chemical.reactor.funnel": "漏斗余量 %s mL",
           "chemical.reactor.coolant": "冷却水 %s C  %s L/s",
           "chemical.msg.funnel_charged": "滴加漏斗已加料：%.1f mL（速率 %.1f mL/tick）",
           "block.chemical.cooling_jacket": "冷却夹套",
           "item.chemical.cooling_jacket": "冷却夹套",
           "item.chemical.config_wand": "配置手杖",
           "block.chemical.apparatus": "通用器材",
           "item.chemical.apparatus": "通用器材",
           "chemical.machine.temperature": "目标温度：%s °C",
           "chemical.machine.rpm": "搅拌转速：%s RPM",
           "chemical.reactor.title": "反应器",
           "chemical.reactor.temperature": "温度：%s °C",
           "chemical.reactor.pressure": "压力：%s kPa",
           "chemical.reactor.ph": "pH：%s",
           "chemical.reactor.capacity": "体积：%s / %s mL",
           "chemical.reactor.contents": "内容物",
           "chemical.reactor.empty": "空",
           "chemical.reactor.no_reaction": "无进行中的反应",
           "chemical.reactor.unavailable": "容器不可用",
           "chemical.reactor.warn_overpressure": "警告：超压",
           "chemical.reactor.warn_bumping": "警告：暴沸（过热）",
           "chemical.reactor.warn_leak": "警告：接口漏气（口径不匹配）",
           "chemical.reactor.unknown_apparatus": "警告：未知器材（定义已删除）",
           "chemical.reactor.missing_content": "警告：内容已删除（/chemistry vessel clear）",
          "chemical.tooltip.empty": "空",
          "chemical.tooltip.content": "%s (%s) %s mL",
          "chemical.tooltip.total": "总体积: %s mL",
          "chemical.state.solid": "固体", "chemical.state.liquid": "液体", "chemical.state.gas": "气体"}
    for (sid, _f, ename, zname, *_rest) in SUBSTANCES:
        en[f"chemical.substance.{sid}"] = ename
        zh[f"chemical.substance.{sid}"] = zname
    for (aid, ename, zname, *_rest) in APPARATUS:
        en[f"item.chemical.{aid}"] = ename
        zh[f"item.chemical.{aid}"] = zname
        # placeable apparatus are BlockItems and resolve via block.* keys
        en[f"block.chemical.{aid}"] = ename
        zh[f"block.chemical.{aid}"] = zname
    d = RES / "assets" / "chemical" / "lang"

    def merge(path: Path, new_keys: dict) -> None:
        merged = {}
        if path.exists():
            try:
                merged.update(json.loads(path.read_text(encoding="utf-8")))
            except (json.JSONDecodeError, OSError):
                merged = {}
        merged.update(new_keys)  # generated keys win, unknown keys are kept
        path.write_text(json.dumps(merged, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")

    merge(d / "en_us.json", en)
    merge(d / "zh_cn.json", zh)
    print("lang merged:", d, len(en), "generated keys")

SUBSTANCES += [
    ("sulfur_trioxide", "SO3", "Sulfur Trioxide", "三氧化硫", "liquid", "#f0f0e8", 1.92, 80.06, 17, 45, ["corrosive"]),
    ("sulfurous_acid", "H2SO3", "Sulfurous Acid", "亚硫酸", "liquid", "#e8f0e8", 1.41, 82.08, -5, 104, ["acid"]),
]


ACID_SUBSTANCES = {
    "hydrochloric_acid", "sulfuric_acid", "nitric_acid", "acetic_acid",
    "sulfurous_acid", "benzoic_acid", "salicylic_acid", "oxalic_acid",
    "formic_acid", "phosphoric_acid", "carbonic_acid", "glycine",
    "trichloroacetic_acid",
}

BASE_SUBSTANCES = {
    "sodium_hydroxide", "potassium_hydroxide", "calcium_hydroxide", "ammonia",
    "ethylamine", "aniline", "sodium_phenoxide", "sodium_ethoxide",
    "sodium_carbonate", "sodium_bicarbonate", "calcium_oxide",
}

for _i, _row in enumerate(SUBSTANCES):
    _flags = list(_row[10])
    if _row[0] in ACID_SUBSTANCES and "acid" not in _flags:
        _flags.append("acid")
    if _row[0] in BASE_SUBSTANCES and "base" not in _flags:
        _flags.append("base")
    SUBSTANCES[_i] = _row[:10] + (_flags,)


SUBSTANCES += [
    ("ethyl_acetoacetate", "C6H10O3", "Ethyl Acetoacetate", "乙酰乙酸乙酯", "liquid", "#f0ece0", 1.02, 130.14, -45, 181, ["flammable"]),
    ("glycylglycine", "C4H8N2O3", "Glycylglycine", "甘氨酰甘氨酸（二肽）", "solid", "#f8f8f8", 1.34, 132.12, 260, 260, []),
    ("acetyl_chloride", "C2H3ClO", "Acetyl Chloride", "乙酰氯", "liquid", "#e8f0e8", 1.10, 78.50, -112, 52, ["corrosive", "flammable"]),
    ("acetophenone", "C8H8O", "Acetophenone", "苯乙酮", "liquid", "#f0ece0", 1.03, 120.15, 20, 202, []),
]


SUBSTANCES += [
    ("aluminium_sulfate", "Al2(SO4)3", "Aluminium Sulfate", "硫酸铝", "solid", "#f8f8f8", 2.67, 342.15, 770, 770, []),
    ("iron_nitrate", "Fe(NO3)3", "Iron(III) Nitrate", "硝酸铁", "solid", "#e8d8c8", 1.68, 241.86, 47, 47, ["corrosive"]),
]


SUBSTANCES += [
    ("iron_sulfate", "FeSO4", "Iron(II) Sulfate", "硫酸亚铁", "solid", "#a8c8b8", 2.84, 151.91, 64, 64, []),
    ("caesium", "Cs", "Caesium", "铯", "solid", "#f0e8d8", 1.87, 132.91, 28, 671, ["flammable"]),
    ("nickel", "Ni", "Nickel", "镍", "solid", "#e8e8e8", 8.91, 58.69, 1455, 2913, []),
    ("lead", "Pb", "Lead", "铅", "solid", "#b8b8c8", 11.34, 207.20, 327, 1749, ["toxic"]),
]


SUBSTANCES += [
    ("sodium_hypochlorite", "NaClO", "Sodium Hypochlorite", "\u6b21\u6c2f\u9178\u94a0", "liquid", "#e8f4c8", 1.11, 74.44, -6, 111, ["corrosive"]),
]


SUBSTANCES += [
    ("nitrous_oxide", "N2O", "Nitrous Oxide", "\u4e00\u6c27\u5316\u4e8c\u6c2e", "gas", "#e8e8f0", 0.00198, 44.01, -91, -88, []),
]


SUBSTANCES += [
    ("lead_nitrate", "Pb(NO3)2", "Lead(II) Nitrate", "\u785d\u9178\u94c5", "solid", "#f0f0f8", 4.53, 331.21, 470, 470, ["toxic"]),
    ("potassium_iodide", "KI", "Potassium Iodide", "\u7898\u5316\u94be", "solid", "#f8f8f8", 3.13, 166.00, 681, 1330, []),
    ("sodium_bromide", "NaBr", "Sodium Bromide", "\u6eb4\u5316\u94a0", "solid", "#f8f8f8", 3.21, 102.89, 755, 1390, []),
    ("silver_bromide", "AgBr", "Silver Bromide", "\u6eb4\u5316\u94f6", "solid", "#f0f0c0", 6.47, 187.77, 432, 1502, ["precipitate"]),
    ("lead_iodide", "PbI2", "Lead(II) Iodide", "\u7898\u5316\u94c5", "solid", "#f0d040", 6.16, 461.01, 402, 953, ["precipitate", "toxic"]),
    ("iron_hydroxide", "Fe(OH)3", "Iron(III) Hydroxide", "\u6c22\u6c27\u5316\u94c1", "solid", "#b05838", 3.40, 106.87, 500, 500, ["precipitate"]),
    ("copper_hydroxide", "Cu(OH)2", "Copper(II) Hydroxide", "\u6c22\u6c27\u5316\u94dc", "solid", "#48a0c0", 3.37, 97.56, 80, 80, ["precipitate"]),
]


SUBSTANCES += [
    ("polyethylene", "C2H4", "Polyethylene", "\u805a\u4e59\u70ef", "solid", "#f8f8f8", 0.94, 28.05, 115, 115, []),
]


SUBSTANCES += [
    ("aluminium_hydroxide", "Al(OH)3", "Aluminium Hydroxide", "\u6c22\u6c27\u5316\u94dd", "solid", "#f0f0f4", 2.42, 78.00, 300, 300, ["precipitate"]),
]


SUBSTANCES += [
    ("crotonaldehyde", "C4H6O", "Crotonaldehyde", "\u5df4\u8c46\u919b", "liquid", "#f0e8d0", 0.85, 70.09, -76, 104, ["toxic", "flammable"]),
]


SUBSTANCES += [
    ("phenyl_acetate", "C8H8O2", "Phenyl Acetate", "\u4e59\u9178\u82ef\u916f", "liquid", "#f0ecd8", 1.08, 136.15, -30, 196, []),
    ("acetylsalicylic_acid", "C9H8O4", "Acetylsalicylic Acid (Aspirin)", "\u4e59\u9170\u6c34\u6768\u9178\uff08\u963f\u53f8\u5339\u6797\uff09", "solid", "#f8f8f4", 1.40, 180.16, 136, 140, []),
]


if __name__ == "__main__":
    write_substances()
    write_apparatus()
    write_lang()
