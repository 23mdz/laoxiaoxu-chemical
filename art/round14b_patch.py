"""Adds aluminium hydroxide (needed by the solubility rule table)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DATA_GEN = ROOT / "art" / "data_gen.py"

BLOCK = '''

SUBSTANCES += [
    ("aluminium_hydroxide", "Al(OH)3", "Aluminium Hydroxide", "\\u6c22\\u6c27\\u5316\\u94dd", "solid", "#f0f0f4", 2.42, 78.00, 300, 300, ["precipitate"]),
]
'''


def main() -> None:
    text = DATA_GEN.read_text(encoding="utf-8")
    if "aluminium_hydroxide" not in text:
        marker = 'if __name__ == "__main__":'
        idx = text.find(marker)
        text = text[:idx] + BLOCK.strip() + "\n\n\n" + text[idx:]
        DATA_GEN.write_text(text, encoding="utf-8")
        print("added aluminium hydroxide")
    else:
        print("already present")


if __name__ == "__main__":
    main()
