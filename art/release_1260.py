"""Release 1.26.0: pump RPM flow, condenser cooling, sync bound test."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.26.0 (pump flow from RPM, condenser cooling, final polish)

- `PumpBlockEntity` now pushes volume instead of only pressure: its network flow budget is
  `50 mL/tick * RPM / 300` (capped at 400), and its tank exchange is rate limited by the same budget.
  RPM comes from a machine below (machine screen) or the pump's own NBT setting (`speed_rpm`,
  default 300); `/chemistry reload` does not affect it.
- Condenser cooling: a vessel with a condensing attachment converges towards its heat target faster
  (`0.05 + 0.02 * condensing_efficiency` per condenser, capped at 0.2), so a liebig condenser visibly
  cools the flask - the "cooling water" stand-in.
- 4 new checks (314): pump budget at 1200/150 RPM, condenser cooling vs plain vessel, and a bounded
  snapshot test (8 reactors over 200 ticks send 8 snapshots total, worst 1 per reactor).
- Performance: 20 networks / 100 nodes avg 77.27 us/tick, worst 832 us (budget 2000 us).
- Remaining known deviation: built-in apparatus keep per-id blocks (visual models); the runtime
  apparatus path and reload/deletion semantics are complete.

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.25.0", "mod_version=1.26.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.26.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.25.0 (incremental sync + optional JEI/Create, stage 6)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (310 checks + 27 walkthroughs)", "SELFTEST: OK (314 checks + 27 walkthroughs)")
    t = t.replace("- Incremental vessel sync; optional JEI information categories and a Create compat skeleton",
                  "- Pump flow driven by RPM, condenser cooling, bounded snapshot sync; optional JEI information"
                  " categories and a Create compat skeleton")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
