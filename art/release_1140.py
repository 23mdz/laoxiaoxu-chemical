"""Release 1.14.0: visible reaction state."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.14.0 (visible reaction state)

- New `chemistry/VisualState`: a pure classifier that decides which in-world effects a vessel shows -
  rising bubbles while a reaction progresses, reflux drips when a condenser/column sits above a
  boiling liquid, and falling precipitate crystals when a solid is suspended in a liquid
- The vessel block entity turns those effects into particles (server-authoritative), so players can
  "see" that a reaction is running and roughly what state it is in
- 5 new regression checks (idle, bubbling, reflux with/without condenser, precipitate). 236 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.13.0", "mod_version=1.14.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.14.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.13.0 (pH / pressure conditions)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (231 checks + 27 walkthroughs)", "SELFTEST: OK (236 checks + 27 walkthroughs)")
    t = t.replace("- Reaction conditions: pH and pressure windows gate whether a reaction can run",
                  "- Visible reaction state: bubbling / reflux drips / precipitate crystals as particles\n- Reaction conditions: pH and pressure windows gate whether a reaction can run")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
