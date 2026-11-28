"""Release 1.8.0: reactor status GUI."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.8.0 (reactor status GUI)

- Right-click a vessel with an empty hand (not sneaking) now opens a reactor status screen instead
  of a chat dump: substances (mass / volume / purity), temperature, pressure, pH, sealed state,
  active reaction with a progress bar, and overpressure / bumping warnings
- Server-authoritative sync: the vessel update tag now carries the reaction progress and active
  reaction id, and temperature / reaction changes mark the entity for periodic (throttled) sync
- New `menu/ReactorMenu`, `client/ReactorScreen`, a reactor GUI texture and lang keys
- World integration tests now cover the sync tag and the overpressure venting path again (3 checks).
  220 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.7.0", "mod_version=1.8.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.8.0")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.7.0 (numeric titration)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (217 checks + 27 walkthroughs)", "SELFTEST: OK (220 checks + 27 walkthroughs)")
    t = t.replace("- Burette titration with a numeric pH endpoint",
                  "- Reactor status GUI (right-click empty hand): substances, temperature, pressure, pH, progress, warnings\n- Burette titration with a numeric pH endpoint")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
