"""Release 1.25.0: incremental sync + optional JEI/Create compat (stage 6)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.25.0 (incremental sync + optional JEI/Create, stage 6)

- Vessel sync is incremental: a cheap signature (contents, temperature to 0.5 C, seal, active
  reaction, progress, attachments) is compared every 20 ticks; only changed vessels send a block
  update. Idle or unchanged reactors no longer spam packets (`syncCount()` for diagnostics).
- Optional JEI integration (`compat/jei/ChemicalJeiPlugin`): substance and reaction information
  categories built from the live registries, so data packs are reflected. Compiled against a local
  JEI jar (`libs/`, compileOnly, never packaged) and only loaded when JEI is present - the base mod
  keeps running without it.
- Optional Create integration skeleton (`compat/CreateCompat`): activates only when Create is loaded,
  maps rotation speed to stirring RPM / pump flow through `config/chemical/compat/create.json`
  (`{"rpm_per_rotation":1.0,"pump_ml_per_tick_per_rpm":0.01}`). Binding to Create's capability API
  stays in a version-pinned module; the base jar does not depend on Create.
- 6 new checks (310): incremental sync (first change, idle suppression, change again) and the Create
  mapping helpers.
- Known limitation: JEI categories are information pages (no recipe slots yet); Create rotation is
  not read from the real API in this jar (mapping only).

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.24.0", "mod_version=1.25.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.25.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.24.0 (serial reactions + solvent system, stage 5b)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (304 checks + 27 walkthroughs)", "SELFTEST: OK (310 checks + 27 walkthroughs)")
    t = t.replace("- Multi-step (serial) reactions with step-by-step advance and reaction-graph queries",
                  "- Incremental vessel sync; optional JEI information categories and a Create compat skeleton\n"
                  "- Multi-step (serial) reactions with step-by-step advance and reaction-graph queries")
    r.write_text(t, encoding="utf-8")
    print("README updated")

    stale = ROOT / "release" / "jei-1.20.1-forge-15.20.0.129.jar"
    if stale.exists():
        stale.unlink()
        print("removed release/jei reference jar")


if __name__ == "__main__":
    main()
