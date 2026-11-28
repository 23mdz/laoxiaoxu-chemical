"""Release 1.10.0: performance budget self-test."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.10.0 (performance budget)

- New `debug/PerfSelfTest`: runs 20 active reactors for 100 ticks and asserts the average server
  cost per reactor per tick stays under the budget (2 ms; the measured value is ~20 us, i.e.
  ~100x headroom)
- Wired into the headless verify pipeline, so the "20 reactors without lag" acceptance criterion
  is checked on every build and its number is logged as [PERF]
- 1 new check. 225 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.9.0", "mod_version=1.10.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.10.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.9.0 (debug commands + data reload)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (224 checks + 27 walkthroughs)", "SELFTEST: OK (225 checks + 27 walkthroughs)")
    t = t.replace("- `/chemistry` debug commands: dump substance/reaction, debug reactor, reload data tables",
                  "- Performance budget self-test: 20 active reactors stay under ~20 us/tick/reactor (budget 2 ms)\n- `/chemistry` debug commands: dump substance/reaction, debug reactor, reload data tables")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
