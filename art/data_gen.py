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
    ("gas_bottle", "Gas Collecting Bottle", "集气瓶", "gas_bottle", 500, [100, 500, 1000, 5000, 10000], ["GAS_CONTAINER", "SEALED", "PLACEABLE"], "#cfe9f5",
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
    ("allihn_condenser", "Allihn Condenser", "球形冷凝管", "condenser", 0, [], ["CONDENSES", "ATTACH"], "#d8ecf8",
     "allihn bulb condenser"),
    ("coil_condenser", "Coil Condenser", "蛇形冷凝管", "condenser", 0, [], ["CONDENSES", "ATTACH"], "#d8ecf8",
     "coil condenser"),
    ("air_condenser", "Air Condenser", "空气冷凝管", "condenser", 0, [], ["CONDENSES", "ATTACH"], "#d8ecf8",
     "air cooled condenser tube"),
    ("fractionating_tube", "Fractionating Tube", "分馏管", "column", 0, [], ["DISTILLS", "CONNECTOR"], "#d8ecf8",
     "fractionating tube"),
    ("fractionating_column", "Fractionating Column", "分馏柱", "column", 0, [], ["DISTILLS"], "#d8ecf8",
     "fractionating column with packing"),
    ("rectifying_column", "Rectifying Column", "精馏柱", "column", 0, [], ["DISTILLS"], "#d8ecf8",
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
    ("gas_generator", "Gas Generator", "气体发生器", "gasholder", 500, [250, 500, 1000], ["GAS_CONTAINER", "REACTOR", "PLACEABLE"], "#cfe9f5",
     "gas generator apparatus"),
    ("kipp_generator", "Kipp Generator", "启普发生器", "gasholder", 500, [250, 500, 1000], ["GAS_CONTAINER", "REACTOR", "PLACEABLE"], "#cfe9f5",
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
    ("pump", "Pump", "充入抽出泵", "pump", 0, [], ["PUMP"], "#9aa3ad",
     "laboratory vacuum pump"),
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
    MACHINE_FLAGS = ("PLACEABLE", "ATTACH", "MANTLE", "STIRRER", "PUMP", "PIPE")
    DEVICES = {"balance", "mortar", "watch_glass", "petri_dish"}
    for (aid, en, zh, shape, cap, caps, flags, color, prompt) in APPARATUS:
        flags = list(flags)
        if aid in DEVICES or (cap > 0 and not any(f in flags for f in MACHINE_FLAGS)):
            flags.append("PLACEABLE")
        out.append({
            "id": aid, "name_en": en, "name_zh": zh, "shape": shape,
            "capacity": cap, "capacities": caps, "flags": flags,
            "color": color, "prompt": prompt,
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
          "chemical.tooltip.empty": "Empty",
          "chemical.tooltip.content": "%s (%s) %s mL",
          "chemical.tooltip.total": "Total volume: %s mL",
          "chemical.state.solid": "Solid", "chemical.state.liquid": "Liquid", "chemical.state.gas": "Gas"}
    zh = {"itemGroup.chemical": "化学",
          "chemical.tooltip.capacity": "容量: %s mL",
          "chemical.tooltip.temperature": "温度: %s °C",
          "chemical.tooltip.sealed": "已密封",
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


if __name__ == "__main__":
    write_substances()
    write_apparatus()
    write_lang()

