"""Release 1.5.0: reaction kinetics + reversible equilibrium."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.5.0 (reaction kinetics + equilibrium)

- Reactions accept an optional `kinetics` block: order, rate constant, activation energy,
  reversible flag, equilibrium constant, catalyst factor and stir factor (see Reaction.Kinetics)
- New `reaction/KineticSolver`: the tick duration is now derived from the rate at the current
  temperature (Arrhenius), multiplied by catalyst presence and stirring; reversible reactions stop
  at a partial conversion Keq/(Keq+1) instead of running to completion
- Old reactions without a kinetics block keep their fixed `duration_ticks`, so all 125 shipped
  reactions are unchanged except `sulfur_dioxide_water`, which is now genuinely reversible (Keq 0.5)
- 9 new regression checks (Arrhenius speed-up, catalyst/stir shortening, conversion fractions,
  engine-level partial conversion of H2 + Cl2). 205 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.4.1", "mod_version=1.5.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.5.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.4.1 (energy balance)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (196 checks + 27 walkthroughs)", "SELFTEST: OK (205 checks + 27 walkthroughs)")
    t = t.replace("- Energy balance: reaction enthalpy x heat capacity drives temperature",
                  "- Reaction kinetics: optional rate constant / activation energy / catalyst / stir factors drive duration; reversible reactions reach a partial equilibrium\n- Energy balance: reaction enthalpy x heat capacity drives temperature")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
