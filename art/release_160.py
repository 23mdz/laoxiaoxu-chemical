"""Release 1.6.0: gas pressure + safety (overpressure / bumping)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.6.0 (gas pressure + safety)

- New ideal-gas pressure model (`chemistry/PressureModel`): sealed vessels report a pressure in kPa
  from gas moles, temperature and free volume (capacity minus condensed liquids/solids)
- New safety settings (data/chemical/safety/*.json, overridable from config/chemical/safety.json):
  pressure limit (default 300 kPa) and switches for overpressure, bumping, toxic gas and corrosion
- `chemistry/Safety`: a sealed vessel above the limit vents just enough gas to return below it
  (with a cloud particle); an unsealed liquid heated past its boiling point "bumps" (bubbles) unless
  it is stirred
- Pressure is shown in the vessel measurement and in `/chemical inspect`
- 8 new checks (pressure, free-volume effect, unsealed = 0, venting, bumping predicates) plus a
  world integration test. 213 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.5.0", "mod_version=1.6.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.6.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.5.0 (reaction kinetics + equilibrium)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (205 checks + 27 walkthroughs)", "SELFTEST: OK (213 checks + 27 walkthroughs)")
    t = t.replace("- Energy balance: reaction enthalpy x heat capacity drives temperature",
                  "- Sealed-vessel pressure (ideal gas) with configurable overpressure venting and superheating \"bumping\"\n- Energy balance: reaction enthalpy x heat capacity drives temperature")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
