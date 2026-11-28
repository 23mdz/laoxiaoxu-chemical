"""Release 1.7.0: numeric titration endpoint."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.7.0 (numeric titration)

- Burette additions now report the numeric pH (or "--" for non-aqueous) and mark the endpoint when
  the pH crosses 7.0, using the pH model from 1.4.0 instead of a coarse acid/base flag flip
- New `chemistry/Titration.endpointCrossing(before, after, target)` pure helper (indicator-specific
  targets can be passed later)
- 4 new regression checks (upward/downward crossing, below-target, non-aqueous). 217 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.6.0", "mod_version=1.7.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.7.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.6.0 (gas pressure + safety)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (213 checks + 27 walkthroughs)", "SELFTEST: OK (217 checks + 27 walkthroughs)")
    t = t.replace("- Sealed-vessel pressure (ideal gas)",
                  "- Burette titration with a numeric pH endpoint\n- Sealed-vessel pressure (ideal gas)")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
