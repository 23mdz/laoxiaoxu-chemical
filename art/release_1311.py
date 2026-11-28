"""Release 1.31.1: slimmer pipes with small collars only at connections."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.31.1 (slimmer pipes)

- Pipe models regenerated: the copper tube is now 3 px instead of 4 px, and the brass collar at a
  connection is 5 px wide and protrudes only 1 px (previously 8 px wide, 2 px deep). Unconnected faces
  have no collar at all, so only actual joints show a coupling. The item form uses the same thin cross.
- No blockstate/gameplay change.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.31.0", "mod_version=1.31.1")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.31.1")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.31.0 (cooling loop: any-face connections, through-flow jacket, pump filling)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8").replace("chemical-1.31.0", "chemical-1.31.1")
    r.write_text(t, encoding="utf-8")
    print("README version updated")


if __name__ == "__main__":
    main()
