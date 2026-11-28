"""Release 1.3.1: repair legacy machines, stirrer heating, in-world integration tests."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.3.1 (machine settings actually work in existing worlds)

- Fixed: machines placed before 1.3.0 have no block entity, so the settings screen opened and closed
  instantly (stillValid failed) and right-click looked dead. The first right click now repairs the
  block entity (MachineSettingsBlockEntity.ensure) and syncs it to the client.
- Fixed: the magnetic stirring hotplate temperature was never wired to the vessel - only the mantle
  heated. Now both machines heat to their configured temperature; setting 20 C switches heating off.
- Fixed: vessel stirring now follows the configured RPM (0 stops `requires_stir` reactions); a
  legacy hotplate without a block entity still stirs at the old default 300 RPM.
- New in-world integration self-test (16 checks) that runs on a real server level:
  - a placed mantle/stirrer contains its settings block entity and heats the vessel to the stored value
  - setting the temperature to 20 C cools the vessel down again
  - 450 RPM is visible to the vessel, its reaction host and to 0 RPM
  - real BlockItem placement: a pipe can be placed on top of a pump and connects; a second pipe on
    the first connects both ways
  - a four-way junction keeps its other branches when one neighbour is removed (per-face state)
- 182 checks + 27 walkthroughs

"""


def main() -> None:
    p = ROOT / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.3.0", "mod_version=1.3.1")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.3.1")

    c = ROOT / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.3.0 (settable machines)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = ROOT / "README.md"
    t = r.read_text(encoding="utf-8")
    t = t.replace("SELFTEST: OK (165 checks + 27 walkthroughs)", "SELFTEST: OK (182 checks + 27 walkthroughs)")
    t = t.replace("SELFTEST: OK (154 checks + 27 walkthroughs)", "SELFTEST: OK (182 checks + 27 walkthroughs)")
    r.write_text(t, encoding="utf-8")
    print("README updated")


if __name__ == "__main__":
    main()
