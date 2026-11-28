"""Release 1.4.0: numeric pH module + development plan document."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.4.0 (numeric pH)

- New data-driven acid/base registry (data/chemical/acidity/*.json, 16 entries) with
  strong/weak strength and pKa; replaceable by data packs and extendable from config
- New `chemistry/PhCalculator`: estimates a numeric pH from composition - strong acids/bases
  fully dissociate, weak acids/bases use Henderson-Hasselbalch, non-aqueous systems report no pH
- pH is now shown in the vessel measurement (right-click with empty hand), in `/chemical inspect`
  and when using an indicator paper/dropper
- Added docs/PLAN.md: mechanics audit (implemented / missing / risks), target architecture,
  milestones, schemas, Create compatibility layer and a researched apparatus-differentiation plan
- 7 new regression checks (0.1 M HCl ~1.0, 0.1 M NaOH ~13, 0.1 M acetic ~2.9, water 7, concentrated
  vs dilute, non-aqueous empty). 189 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.3.1", "mod_version=1.4.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.4.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.3.1 (machine settings actually work in existing worlds)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (182 checks + 27 walkthroughs)", "SELFTEST: OK (189 checks + 27 walkthroughs)")
    t = t.replace("- Data-driven acid-base indicators",
                  "- Data-driven acid-base indicators and a numeric pH model (strong/weak, pKa, Henderson-Hasselbalch)\n- Data-driven acid-base indicators")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
