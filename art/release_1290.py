"""Release 1.29.0: P1 instrument boundaries - dropping funnel + closed jacket loop."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.29.0 (P1 boundaries: dropping funnel dosing, closed cooling jacket loop)

- Dropping funnel is now a real boundary condition: pouring into a vessel with a
  `drop_funnel` / `pressure_equalizing_funnel` attachment charges a 500 mL reservoir instead of
  pouring instantly; the vessel doles it out at a configurable rate (default 5 mL/tick,
  `/chemistry vessel dose <mL/tick>`), so a fast dose raises concentration and heat faster than the
  ODE cooling can remove it. Dosing state is persisted in NBT.
- Closed cooling loop: the jacket returns warm coolant to the pipe network once it is more than 60 %
  full, mixing its temperature back into the loop; coolant inflow (pump/RPM controlled) remains the
  boundary condition for the ODE energy balance.
- 4 new checks (342 total): funnel detection, dose rate, dose=0 stop, plus the thermometer redstone
  test from the previous round.
- Remaining: migrate the 125 legacy reactions to `solver:"ode"` (kinetic data), implicit/adaptive
  integrators for extreme stiffness, world-level urotropine slice automation.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.28.0", "mod_version=1.29.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.29.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.28.0 (pure ODE kernel: ChemSolver, RK4, zero-allocation, adapter)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (338 checks + 27 walkthroughs)", "SELFTEST: OK (342 checks + 27 walkthroughs)")
    t = t.replace("- Dropping funnel is now a real boundary condition:",
                  "- Dropping funnel is now a real boundary condition:") if "Dropping funnel is now" in t else t
    t = t.replace("- Pure ODE simulation kernel (`com.chemical.sim`)",
                  "- P1 boundaries: dropping-funnel dosing and a closed cooling-jacket loop feed the ODE\n"
                  "- Pure ODE simulation kernel (`com.chemical.sim`)")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
