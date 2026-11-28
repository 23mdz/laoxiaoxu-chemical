"""Release 1.11.0: differentiated apparatus 3D variants."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.11.0 (differentiated glassware)

- Separating funnels now look different by type: cylindrical bodies, pear bulbs, and dropping /
  pressure-equalising funnels carry the characteristic side arm that runs from above the stopcock
  back to the top neck
- A distillation head (distilling_head) gains a thermometer port rising from the top, so it reads
  as a three-way distillation head instead of a plain y-connector
- 5 new client render smoke checks (17 total). 225 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.10.0", "mod_version=1.11.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.11.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.10.0 (performance budget)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("- Performance budget self-test: 20 active reactors stay under ~20 us/tick/reactor (budget 2 ms)",
                  "- Differentiated glassware: cylindrical/pear/pressure-equalising funnels and a thermometer-port distillation head\n- Performance budget self-test: 20 active reactors stay under ~20 us/tick/reactor (budget 2 ms)")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
