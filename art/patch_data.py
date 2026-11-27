"""One-off data patches for the Chemical mod data tables.

1. Adds ATTACH to attachable glassware (condensers, funnels, adapters, rods, stoppers...)
2. Adds three indicator items (litmus paper / phenolphthalein / methyl orange)
3. Adds acid/base flags to the relevant substances

Run once:  python art/patch_data.py
"""

import re
from pathlib import Path

P = Path(__file__).resolve().parents[1] / "art" / "data_gen.py"
text = P.read_text(encoding="utf-8")

ATTACH = {
    "condenser", "liebig_condenser", "allihn_condenser", "coil_condenser", "air_condenser",
    "thermometer", "thermometer_adapter", "funnel", "glass_funnel", "fritted_funnel",
    "buchner_funnel", "drop_funnel", "pressure_equalizing_funnel", "distilling_head",
    "fractionating_head", "receiver_adapter", "drying_tube", "stir_rod", "stopper",
    "glass_stopper", "valve", "y_tube", "t_tube", "siphon",
}

ACID_BASE = {
    "hydrochloric_acid": "acid",
    "sulfuric_acid": "acid",
    "nitric_acid": "acid",
    "phosphoric_acid": "acid",
    "acetic_acid": "acid",
    "carbonic_acid": "acid",
    "sodium_hydroxide": "base",
    "calcium_hydroxide": "base",
}

lines = text.split("\n")
out = []
for line in lines:
    m = re.match(r'^\s+\("([a-z_0-9]+)",', line)
    changed = False
    if m and m.group(1) in ATTACH:
        line = re.sub(r"\](, \")", ', "ATTACH"]\\1', line, count=1)
        changed = True
    if m and m.group(1) in ACID_BASE:
        flag = ACID_BASE[m.group(1)]
        if line.count("[]") == 1:
            line = line.replace("[]", f'["{flag}"]', 1)
        else:
            line = re.sub(r"\]\s*,", f', "{flag}"]', line, count=1)
        changed = True
    out.append(line)

# insert the three indicator items before the alcohol_lamp line
indicator_rows = [
    '    ("litmus_paper", "Litmus Paper", "石蕊试纸", "strip", 0, [], ["MEASURES"], "#e08080",',
    '     "red and blue litmus test paper"),',
    '    ("phenolphthalein", "Phenolphthalein", "酚酞试剂", "dropper", 20, [10, 20], ["MEASURES"], "#f4e8f0",',
    '     "phenolphthalein indicator dropper bottle"),',
    '    ("methyl_orange", "Methyl Orange", "甲基橙试剂", "dropper", 20, [10, 20], ["MEASURES"], "#f0c860",',
    '     "methyl orange indicator dropper bottle"),',
]
for i, line in enumerate(out):
    if line.startswith('    ("alcohol_lamp"'):
        out[i:i] = indicator_rows
        break

P.write_text("\n".join(out) + "\n", encoding="utf-8")
print("patched", P)
