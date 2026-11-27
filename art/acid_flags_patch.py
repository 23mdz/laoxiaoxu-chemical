"""Adds acid/base flags to the substance table (pH detection, burette rules)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA_GEN = ROOT / "art" / "data_gen.py"

BLOCK = '''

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
'''

text = DATA_GEN.read_text(encoding="utf-8")
if "ACID_SUBSTANCES" not in text:
    marker = 'if __name__ == "__main__":'
    idx = text.find(marker)
    assert idx > 0, "main guard not found"
    text = text[:idx] + BLOCK.strip() + "\n\n\n" + text[idx:]
    DATA_GEN.write_text(text, encoding="utf-8")
    print("acid/base flags block inserted")
else:
    print("acid/base flags block already present")
