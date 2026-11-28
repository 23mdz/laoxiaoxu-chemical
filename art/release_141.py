"""Release 1.4.1: energy balance (enthalpy + specific heat)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.4.1 (energy balance)

- New thermophysical data (data/chemical/thermo/*.json) with specific heat capacities;
  substances without an entry fall back to state-based defaults (liquid 4.18, solid 0.9, gas 1.0)
- New `chemistry/ThermoRegistry` + `chemistry/EnergyBalance`: a reaction enthalpy now becomes a
  temperature change through the container heat capacity instead of a fixed temperature step
- Reactions accept `enthalpy_kj_per_mol` (kJ per reaction as written; negative = exothermic) and it
  supersedes the legacy `exotherm`; `exotherm` remains as the fallback so the 125 existing
  reactions keep working unchanged
- Combustion, neutralisation and sodium+water now use real enthalpies (methane -890.3, CO -283,
  HCl+NaOH -57.3, Na+H2O -368 kJ/mol); vessel temperature clamp raised 300 -> 1500 C
- 7 new regression checks (specific heat defaults, heat capacity, dilute neutralisation ~+14 C,
  methane combustion, legacy exotherm fallback). 196 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.4.0", "mod_version=1.4.1")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.4.1")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.4.0 (numeric pH)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (189 checks + 27 walkthroughs)", "SELFTEST: OK (196 checks + 27 walkthroughs)")
    t = t.replace("- Exothermic reactions release heat (slaking lime, sodium + water, neutralisation, combustion)",
                  "- Energy balance: reaction enthalpy x heat capacity drives temperature (real enthalpies for combustion/neutralisation), not a fixed step")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
