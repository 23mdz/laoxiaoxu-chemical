"""Release 1.13.0: pH / pressure reaction conditions."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.13.0 (pH / pressure conditions)

- Reactions accept an optional `ph_range` [min, max] and/or `pressure_range_kpa` [min, max]; the
  engine now computes the vessel pH (PhCalculator) and pressure (PressureModel) and skips any
  reaction whose window does not match
- Absent conditions mean "any pH / any pressure", so the 125 shipped reactions are unchanged
- 2 new regression checks (a pH-gated reaction stays blocked at neutral pH and runs at acidic pH).
  231 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.12.0", "mod_version=1.13.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.13.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.12.0 (side reactions + selectivity)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (229 checks + 27 walkthroughs)", "SELFTEST: OK (231 checks + 27 walkthroughs)")
    t = t.replace("- Side reactions and selectivity: reactions declare a selectivity and side products, engine splits the yield",
                  "- Reaction conditions: pH and pressure windows gate whether a reaction can run\n- Side reactions and selectivity: reactions declare a selectivity and side products, engine splits the yield")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
