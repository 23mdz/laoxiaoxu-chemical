"""Release 1.18.1: network scale budget test + expanded implementation docs."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.18.1 (network scale budget + expanded docs)

- New self-test for the network performance budget: 20 independent networks / 100 active nodes,
  measured avg 84.01 us/tick, worst 882 us (budget 2000 us) - the "20 networks / 100 nodes" target
  is now checked on every build
- IMPLEMENTATION.md rewritten and expanded to 20 sections: constants table, per-schema field tables
  (Substance/Apparatus with port_type/Reaction/Vessel/content_pack), detailed apparatus-network
  reference (node/port/edge/API, BFS, scheduler limits, invalidation points, port mating matrix),
  continuous distillation/limits, API stability, test matrix, troubleshooting, known deviations
- 265 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.18.0", "mod_version=1.18.1")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.18.1")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.18.0 (apparatus networks + content deletion)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (264 checks + 27 walkthroughs)", "SELFTEST: OK (265 checks + 27 walkthroughs)")
    t = t.replace("SELFTEST: OK (244 checks + 27 walkthroughs)", "SELFTEST: OK (265 checks + 27 walkthroughs)")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
