"""Release 1.2.0: Create-inspired modularity, animated equipment."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.2.0 (modular equipment, Create-inspired)

- Equipment is now modular and dependent on its parent vessel (Create-style):
  - mounted apparatus are rendered as real 3D models and the vessel only exists together with them
  - dismantling the vessel drops the mounted equipment as items and the vessel item no longer carries it; a detached piece never keeps floating
- Pipes connect per face: a junction keeps every other branch when one neighbour is removed; a headless test checks the connection predicate for pipe / pump / vessel / air
- Animation: stir rods rotate around the vessel axis, pumps spin their two cog wheels and drive shaft (direction follows extract/insert)
- Client render self-test runs in the verify client step and emits every attachment model (12 families), so missing/crashy geometry shows up automatically
- Code structure: common `apparatus/AttachmentShape` (data) vs `client/GlassGeometry` + `client/AttachmentModels` (rendering); vessel renderer is now thin
- 147 self-test checks + 27 experiment walkthroughs

"""


def main() -> None:
    root = ROOT
    p = root / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.1.4", "mod_version=1.2.0")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.2.0")

    c = root / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.1.4 (equipment models + crash hardening)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    r = root / "README.md"
    t = r.read_text(encoding="utf-8")
    anchor = "- Create-style plumbing:"
    add = """- Create-style modular equipment: mounted apparatus are 3D models that depend on their vessel and drop when it is dismantled
- Create-style plumbing:"""
    t = t.replace(anchor, add, 1)
    t = t.replace("SELFTEST: OK (142 checks + 27 walkthroughs)", "SELFTEST: OK (147 checks + 27 walkthroughs)")
    r.write_text(t, encoding="utf-8")
    print("README updated")

    a = root / "docs" / "ARCHITECTURE.md"
    t = a.read_text(encoding="utf-8")
    t += """

## Modular equipment (Create-inspired)

- Apparatus are blocks (vessels, pipes, pumps); equipment such as condensers,
  columns, funnels and thermometers mounts on a vessel neck and is owned by it.
  `VesselBlock.onRemove` drops the mounted pieces and the vessel item does not
  carry them, so a piece can never outlive its parent.
- Pipes hold one boolean per face. `PipeBlock.updateShape` only rewrites the
  face that changed, so a four-way junction keeps the other three branches
  when one neighbour disappears.
- Animation lives in the renderers: the stir rod turns around the vessel axis,
  the pump cogs and shaft turn with the game time and reverse with the pump
  mode. Geometry comes from `GlassGeometry` (no per-frame model allocation).
"""
    a.write_text(t, encoding="utf-8")
    print("architecture updated")


if __name__ == "__main__":
    main()
