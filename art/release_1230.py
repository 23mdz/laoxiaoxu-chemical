"""Release 1.23.0: solver depth - concentration kinetics, catalyst deactivation, heat conduction (stage 5a)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.23.0 (solver depth: concentration, catalyst loss, heat conduction, stage 5a)

- `kinetics.orders` (map substance -> exponent) makes the rate concentration dependent:
  `rate = k(T) * prod(concentration_i ^ order_i)` (mol/L). Reactions without `orders` keep the old
  behaviour, so all existing content is unchanged.
- `kinetics.catalyst_loss` (0..1) consumes that fraction of each catalyst per execution, making
  deactivation observable; default 0 keeps legacy behaviour.
- Adjacent vessels now conduct heat toward the heat-capacity weighted mean temperature (every 5
  ticks, symmetric, energy conserving, one pair handled once). Ambient cooling still applies.
- 4 new checks (295): dilute vs concentrated rate, catalyst loss, hot/cold neighbour, no heat created.
- Stage 5 remaining: multi-step (serial) reactions, non-aqueous solvent pH, condenser cooling water.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.22.0", "mod_version=1.23.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.23.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.22.0 (content packs + reference integrity, stage 4)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (291 checks + 27 walkthroughs)", "SELFTEST: OK (295 checks + 27 walkthroughs)")
    t = t.replace("- Content packs: `content_pack.json` schema version",
                  "- Concentration-dependent kinetics (`orders`), catalyst deactivation (`catalyst_loss`) and"
                  " heat conduction between adjacent vessels\n"
                  "- Content packs: `content_pack.json` schema version")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
