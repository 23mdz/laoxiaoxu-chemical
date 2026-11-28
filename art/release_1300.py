"""Release 1.30.0: P1 final - source-term funnel, adaptive RK4, instrument dashboards, ODE migration."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.30.0 (P1 final: continuous boundaries, adaptive RK4, instrument dashboards, sample migration)

- **Dropping funnel is a true source term**: the adapter converts the funnel reservoir + rate into
  `SimulationInput.injection[i]` (mol/s) with the reservoir temperature; `Derivatives` adds the
  injection to dN/dt and its sensible heat to dT/dt. When an ODE reaction is active the vessel's
  `doseTick` is dormant, so nothing is counted twice. The reservoir is debited by the actually
  injected moles.
- **Adaptive RK4**: sub-steps are rejected and halved when any amount changes by more than 50 %
  (absolute floor 1e-12 mol) or the temperature by more than 50 K; NaN/Inf are rejected the same way,
  `MIN_H = 1e-4 s` is the fallback and every stage clamps amounts at zero. The retry path reuses
  preallocated buffers (JUnit asserts **0 bytes allocated** over 2,000 violent steps).
- **Reaction network**: the adapter now assembles **all** eligible ODE reactions into one dense
  network and integrates them together; each rate is mapped back to its reaction id. Reversible
  reactions are expanded into forward + reverse elementary steps (`A_r = A_f / Keq`,
  `Ea_r = Ea_f - dH`).
- **Instrument dashboards (config wand, commands removed)**:
  machine power slider 0-2000 W; reactor panel shows mol per species, dT/dt, main/side rates and a
  0-10 mL/tick funnel slider; cooling jacket and pump open a read-only status screen.
  `/chemistry machine power` and `/chemistry vessel dose` are gone.
- **Sample migration (8 legacy reactions -> solver:"ode")**: neutralization HCl/NaOH, reversible
  esterification (forward/reverse), BaSO4 and AgCl precipitation, methane combustion, H2O2
  decomposition, Cu/AgNO3 displacement and fuming nitric acid. Duplicate
  `hydrogen_peroxide_decomposition` / `barium_sulfate_precipitation` entries are removed (round13 /
  round14 kept), audit is clean.
- New JUnit coverage: injection sensible heat and mass, adaptive stability / NaN guards / zero
  allocation. Full game self-test: **348 checks + 27 walkthroughs**, client boot OK.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.29.0", "mod_version=1.30.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.30.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.29.0 (P1 boundaries: dropping funnel dosing, closed cooling jacket loop)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (342 checks + 27 walkthroughs)", "SELFTEST: OK (348 checks + 27 walkthroughs)")
    t = t.replace("- P1 boundaries: dropping-funnel dosing and a closed cooling-jacket loop feed the ODE",
                  "- P1 final: funnel source terms, adaptive RK4 (rejection/retry, zero allocation), instrument"
                  " dashboards (power/dose/status), 8 sample reactions migrated to ODE")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
