"""Release 1.19.1: FluidTransport primitives (stage 2a) + docs."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.19.1 (fluid transport primitives, stage 2a)

- New `chemistry/FluidTransport`: mass-conserving transfer primitives for the apparatus network -
  `move` (one substance), `equalizeLiquid` (volume-based levelling between two containers) and
  `equalizeGas` (partial-pressure/`mass` levelling). Any part that does not fit is returned to the
  source, so mass is preserved.
- 5 new checks (276 total): liquid leveling moves towards the emptier side and conserves mass,
  gas leveling moves gas and conserves mass, empty containers transfer nothing.
- IMPLEMENTATION.md documents stage 1 scope (built-in per-id blocks retained for distinct visuals,
  runtime apparatus via the generic block/item) and stage 2a.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.19.0", "mod_version=1.19.1")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.19.1")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.19.0 (runtime apparatus registration, stage 1a)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (271 checks + 27 walkthroughs)", "SELFTEST: OK (276 checks + 27 walkthroughs)")
    t = t.replace("- Runtime apparatus: placeable apparatus defined by JSON at runtime use one generic block/item",
                  "- Fluid transport primitives: mass-conserving liquid/gas levelling for the apparatus network\n"
                  "- Runtime apparatus: placeable apparatus defined by JSON at runtime use one generic block/item")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
