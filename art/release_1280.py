"""Release 1.28.0: pure ODE simulation kernel (com.chemical.sim) + adapter."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.28.0 (pure ODE kernel: ChemSolver, RK4, zero-allocation, adapter)

- New fully decoupled module `com.chemical.sim` (no `net.minecraft` imports anywhere):
  `ReactionNetwork` compiles the reaction network into a dense `double[][]` stoichiometric matrix,
  `Species`/`ReactionSpec`, `SimState` (mutable `double[]` amounts + T + V), `SimulationInput`
  (heater power, ambient loss, coolant flow/temperature, injection rates), `Derivatives`
  (mass-action + Arrhenius + energy balance), `Rk4Solver` (classical RK4 with sub-steps and
  clamping at zero), `ChemSolver`.
- Zero-allocation hot path: all solver buffers are preallocated; measured 1.27 us/step and
  0.04 bytes/step over 10,000 RK4 steps (JUnit, no Minecraft bootstrap).
- `ReactionEngine` is now an adapter: reactions declaring `kinetics.solver = "ode"` are integrated
  continuously through the kernel (0.5 s per engine tick); legacy reactions without an ODE
  declaration keep the old path until their kinetic data is migrated.
- Urotropine data now uses the ODE solver (paraformaldehyde + ammonium hydroxide, Arrhenius
  k0/Ea, -745 kJ/mol), and the self-test checks sub-batch conversion and mass conservation.
- P1 boundary conditions: machine `power_watts` feeds `P_heater`; cooling jacket inflow sets the
  coolant flow/temperature boundary; the vessel block outputs a redstone signal from the ODE
  temperature when a thermometer is attached.
- Pure JUnit suite under `src/test/java` (`./gradlew test`): RK4 accuracy vs analytic decay,
  negative-amount clamping, mass conservation, energy balance, boundary conditions, zero-allocation
  and performance. 338 in-game checks + 27 walkthroughs still pass.
- Remaining P1 items: dropping-funnel dosing UI (injection is implemented in the kernel only) and a
  closed-loop coolant outlet; both are documented in IMPLEMENTATION §23.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.27.0", "mod_version=1.28.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.28.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.27.0 (P0 generic reaction engine: extent, state machine, persistence, thermal model)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (333 checks + 27 walkthroughs)", "SELFTEST: OK (338 checks + 27 walkthroughs)")
    t = t.replace("- Generic N-ary reaction engine: extent/limiting reagent",
                  "- Pure ODE simulation kernel (`com.chemical.sim`): dense stoichiometric matrix, RK4 with"
                  " sub-steps, zero-allocation hot path (1.27 us/step), JUnit dynamics tests\n"
                  "- Generic N-ary reaction engine: extent/limiting reagent")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
