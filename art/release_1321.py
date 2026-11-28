"""Release 1.32.1: remap the removed formula_block to air in old saves."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.32.1 (clean old formula-block references)

- Added a Forge `MissingMappingsEvent` handler: saves that still contain `chemical:formula_block`
  now remap both the block and the item to air on load instead of spamming missing registry
  mappings / invalid statistic warnings.
- No new blocks or items; existing saves are cleaned in place.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.32.0", "mod_version=1.32.1")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.32.1")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.32.0 (remove formula dispenser; water-only pump)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8").replace("chemical-1.32.0", "chemical-1.32.1")
    r.write_text(t, encoding="utf-8")
    print("README version updated")


if __name__ == "__main__":
    main()
