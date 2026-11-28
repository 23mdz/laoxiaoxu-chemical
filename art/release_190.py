"""Release 1.9.0: /chemistry debug commands + data reload."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.9.0 (debug commands + data reload)

- `/chemistry dump substance <id>` and `/chemistry dump reaction <id>` print the full data-driven
  definition (substance: formula/state/density/molar/mp/bp/flags plus acidity and specific heat;
  reaction: inputs/catalysts/outputs/temperature window/kinetics/enthalpy)
- `/chemistry debug reactor` prints a rich vessel state (contents, progress, active reaction,
  attachments, pH, pressure)
- `/chemistry reload` (permission level 2) hot-reloads the data tables - substances, reactions,
  azeotropes, passivation, solubility, indicators, solubility rules, decomposition, acidity,
  thermo and safety - without restarting. Note: apparatus blocks/items cannot be hot-reloaded
  (registries are frozen at startup)
- Every data registry gained a `reload()` that clears its cache and reloads builtin + config data
- 4 new regression checks (reload restores reactions / substances / acidity). 224 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.8.0", "mod_version=1.9.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.9.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.8.0 (reactor status GUI)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (220 checks + 27 walkthroughs)", "SELFTEST: OK (224 checks + 27 walkthroughs)")
    t = t.replace("- Reactor status GUI (right-click empty hand)",
                  "- `/chemistry` debug commands: dump substance/reaction, debug reactor, reload data tables\n- Reactor status GUI (right-click empty hand)")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
