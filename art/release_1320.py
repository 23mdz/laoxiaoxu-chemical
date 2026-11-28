"""Release 1.32.0: remove formula generator; water-only self-priming pump."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.32.0 (remove formula dispenser; water-only pump)

- **Formula Dispenser removed**: the creative-only `formula_block` block, its item, menu, screen,
  packet (`FormulaC2S`), models, texture and GUI asset are gone. Use `/chemistry give` or the
  apparatus items to obtain substances. Existing saves simply lose the block.
- **Pump tank is water-only**: `WaterTank` rejects every other substance on insert (leftover is
  returned), so neither pipes nor vessels can contaminate it.
- **Self-priming mechanism**: a pump placed next to *any* water block fills itself with water at
  20 mL/tick (up to its 1000 mL tank) - no item required. A water bucket still adds 1000 mL and an
  empty bucket drains 1000 mL; pouring from a container is accepted only when it contains water.
- The pump status screen shows the water-only hint; `/chemistry` commands unchanged.
"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.31.1", "mod_version=1.32.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.32.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.31.1 (slimmer pipes)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8").replace("chemical-1.31.1", "chemical-1.32.0")
    t = t.replace("- Creative-only **Formula Dispenser**: type a molecular formula, get a bottle of that substance\n", "")
    t = t.replace("Take a `Formula Dispenser` (creative tab), place it, type `H2O`, `C2H5OH`, `NaCl`, `CH3COOH`... and receive a reagent",
                  "Use `/chemistry give` or the apparatus items to obtain reagents")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
