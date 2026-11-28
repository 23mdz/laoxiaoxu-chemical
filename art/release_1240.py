"""Release 1.24.0: serial reactions + solvent system (stage 5b)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.24.0 (serial reactions + solvent system, stage 5b)

- `Reaction.steps` (list of `{inputs, outputs, duration_ticks}`) runs a multi-step reaction inside one
  vessel: the engine consumes only the current step, advances the step index on completion and keeps
  the index across ticks. Reaction-level `inputs`/`catalysts` raise match priority only. Single-shot
  reactions are untouched.
- `ReactionRegistry.reactionsProducing(id)` / `reactionsConsuming(id)` add the reaction-graph query
  (direct outputs/inputs, catalysts and step inputs/outputs).
- New `chemistry/SolventSystem`: aqueous systems get a numeric pH; non-aqueous systems report an
  acidity level (strongly acidic / acidic / neutral / basic / strongly basic) instead of a pH, since
  a pH scale only makes sense in water.
- 9 new checks (304): two-step CaCO3 -> CaO -> Ca(OH)2 chain, graph queries, aqueous/non-aqueous pH
  and acidity labels.
- Known limitation: condenser cooling water flow is not modelled yet (condenser efficiency only
  affects distillation recovery).

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.23.0", "mod_version=1.24.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.24.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.23.0 (solver depth: concentration, catalyst loss, heat conduction, stage 5a)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (295 checks + 27 walkthroughs)", "SELFTEST: OK (304 checks + 27 walkthroughs)")
    t = t.replace("- Concentration-dependent kinetics",
                  "- Multi-step (serial) reactions with step-by-step advance and reaction-graph queries\n"
                  "- Solvent system: numeric pH in water, acidity levels in organic solvents\n"
                  "- Concentration-dependent kinetics")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
