"""1.1.4 release notes: 3D attachment models, renderer refactor, crash hardening."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

CHANGELOG = """## 1.1.4 (equipment models + crash hardening)

- Mounted equipment is now real 3D geometry (Create-style), not a flat item sprite:
  - new `client/GlassGeometry` primitive toolkit (tubes, frustums, spheres, rings, boxes) in block-pixel space
  - new `client/AttachmentModels`: one modelled family per apparatus shape - condenser (Liebig / Allihn bulbs / coil / air), column (packing rings or drying granules), Y-head, T-tube, siphon, funnel (Buchner plate variant), separatory funnel with stopcock, thermometer, stir rod with paddle, stopper, valve, adapter
  - all 28 mountable apparatus are covered; a self-test fails if a new attachable shape has no model
- Vessel renderer split into a thin renderer + geometry toolkit (contents fill also uses the shared primitives), attachments no longer allocate item renderers per frame
- Fixed intermittent server crash `NullPointerException: interactionresult is null`: vessel right-click dispatch now always returns PASS instead of null (ServerPlayerGameMode dereferences it)
- Client hardening: renderer and item tooltips catch and log a single fault instead of crashing the game
- Fake null tolerance for previous 1.1.x fixes kept

"""


def main() -> None:
    root = ROOT
    p = root / "gradle.properties"
    t = p.read_text(encoding="utf-8").replace("mod_version=1.1.3", "mod_version=1.1.4")
    p.write_text(t, encoding="utf-8")
    print("mod_version -> 1.1.4")

    c = root / "changelog.txt"
    t = c.read_text(encoding="utf-8")
    marker = "## 1.1.3 (equipment display)"
    t = t.replace(marker, CHANGELOG + marker)
    c.write_text(t, encoding="utf-8")
    print("changelog updated")

    a = root / "docs" / "ARCHITECTURE.md"
    t = a.read_text(encoding="utf-8")
    t += """

## Rendering pipeline (client/)

- `VesselBlockEntityRenderer` is deliberately thin: it resolves the fill
  colour, then delegates geometry to `GlassGeometry` (immediate-mode primitives
  in block-pixel space) and equipment to `AttachmentModels`.
- `AttachmentModels` maps each apparatus `shape` (data) to a model family and
  draws it stacked on the neck; `kindFor` falls back to an adapter tube so a
  data pack can never crash the renderer. The self-test asserts every
  `ATTACH` apparatus has a modelled shape.
- Renderer faults are caught, logged once and skipped for the frame, so a
  malformed legacy block entity cannot kill the client.

## Interaction invariants

- `VesselBlock.use` and `VesselInteractions.handle` must return a non-null
  `InteractionResult` (`PASS` when nothing applied). Vanilla
  `ServerPlayerGameMode` dereferences the result and would throw otherwise.
- Tooltip builders are wrapped in a fault guard and never throw on unknown
  substance / apparatus ids (they render a placeholder instead).
"""
    a.write_text(t, encoding="utf-8")
    print("architecture notes appended")


if __name__ == "__main__":
    main()
