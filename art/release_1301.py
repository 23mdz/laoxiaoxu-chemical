"""Release 1.30.1: fix pump placement facing crash."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.30.1 (fix pump placement crash)

- Fix `IllegalArgumentException: Cannot set property facing to up on Block{chemical:pump}` when
  placing a pump against the top or bottom face of a block. `PumpBlock.getStateForPlacement` now
  resolves a horizontal facing from the player's look direction instead of using the nearest
  looking direction (which can be UP/DOWN).
- No data or save changes; existing saves and pipes are unaffected.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.30.0", "mod_version=1.30.1")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.30.1")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.30.0 (P1 final: continuous boundaries, adaptive RK4, instrument dashboards, sample migration)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("chemical-1.30.0", "chemical-1.30.1")
    r.write_text(t, encoding="utf-8")
    print("README version updated")


if __name__ == "__main__":
    main()
