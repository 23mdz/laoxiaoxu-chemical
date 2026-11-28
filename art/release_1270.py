"""Release 1.27.0: P0 generic reaction engine."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.27.0 (P0 generic reaction engine: extent, state machine, persistence, thermal model)

- **N-ary stoichiometry / extent**: `reaction/Stoichiometry` derives moles and ratios from the existing
  gram based JSON, identifies the limiting reagent and allows the engine to work with reaction extents.
  `Reaction.priority` (JSON `priority`, default 0) participates in matching order. Legacy content with
  stoichiometric batches keeps byte-for-byte identical numbers and tick counts (all 314 old checks pass).
- **Generic state machine**: new JSON fields `thermal_window` (optimal/safe band, edge factor),
  `time_behavior` (induction / optimal / over), `over_reaction` (over products, selectivity loss),
  `side_reactions` (temperature/time/excess/pH triggers with priority), `conversion_curve` and
  `excess_reactant_behavior`. The engine exposes `getPhase()` / `getWindowState()` and runs one reaction
  (main / over / side) at a time, preserving the performance model.
- **Persistence**: `ReactionEngine.save/load` writes `engine{data_version, reaction, step, progress,
  elapsed, phase, cooldown}` into the vessel NBT; serial reactions resume at the saved step instead of
  restarting. Client sync only carries progress/phase.
- **ThermalModel**: continuous power balance `C dT/dt = P_heater - P_ambient - P_coolant` used when an
  explicit machine power or a cooling jacket is present; otherwise the legacy exponential target mode
  is untouched (regression guarantee). Machine power is settable with `/chemistry machine power <W>`.
- **Cooling jacket**: new `cooling_jacket` block with six TUBE ports, 500 mL coolant buffer, once-through
  water cooling of adjacent vessels, and coolant consumption proportional to removed heat.
- **Config wand**: `IApparatusConfigurable` + `config_wand` item opens the machine screen / reports the
  jacket status without requiring an empty hand.
- **Urotropine vertical slice**: `urotropine_synthesis` data (paraformaldehyde + ammonium hydroxide in
  water, -745 kJ/mol, optimal 60-65 C, over-reaction to `hexamine_oligomer`, side reaction above 70 C,
  excess-formaldehyde penalty) plus the `urotropine`, `ammonium_hydroxide`, `paraformaldehyde` and
  `hexamine_oligomer` substances.
- 20 new checks (334 total): stoichiometry/priority, window/over/side/cold, serial persistence, jacket
  cooling, urotropine data and solvent-insert regression.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.26.0", "mod_version=1.27.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.27.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.26.0 (pump flow from RPM, condenser cooling, final polish)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (314 checks + 27 walkthroughs)", "SELFTEST: OK (334 checks + 27 walkthroughs)")
    t = t.replace("- Pump flow driven by RPM, condenser cooling, bounded snapshot sync; optional JEI information",
                  "- Generic N-ary reaction engine: extent/limiting reagent, thermal window, over/side reactions,"
                  " persistent serial state, thermal model, cooling jacket, config wand\n"
                  "- Pump flow driven by RPM, condenser cooling, bounded snapshot sync; optional JEI information")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
