"""gen_v12_art.py - V12 art batches (first batch + Create calibration).

Run from the repository root:

    python art/gen_v12_art.py all        # everything below
    python art/gen_v12_art.py blocks     # ~25 16x16 flat machine shells
    python art/gen_v12_art.py glass      # glass / sight glass / pipe glass
    python art/gen_v12_art.py items      # 99 builtin + 21 legacy item icons (rule only)
    python art/gen_v12_art.py gui        # 256x256 atlas + before/after preview
    python art/gen_v12_art.py uv         # pump model 1:1 sub-UV windows
    python art/gen_v12_art.py previews   # regenerated contact sheets
    python art/gen_v12_art.py stats      # shell lightness / measured anchor counts

Old PNGs/models are copied once to ``art/backup/2026-12-18/`` (pre-V12) and
``art/backup/2026-12-18-create/`` (V12 first batch, before the Create
calibration) so both batches can be rolled back 1:1. Nothing is deleted and no
texture/model/blockstate path is renamed.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from PIL import Image

import artlib
import mcgen

BUILTIN = artlib.ASSETS / "apparatus" / "builtin.json"
PUMP_MODELS = ("pump_extract", "pump_insert")


def cmd_blocks(_args) -> None:
    made = artlib.generate_block_textures()
    print(f"blocks: {len(made)} textures -> {artlib.TEX_BLOCK}")
    print("shells: " + ", ".join(artlib.SHELL_NAMES))


def cmd_glass(_args) -> None:
    made = artlib.generate_glass_textures()
    print(f"glass: {len(made)} textures -> {artlib.TEX_BLOCK}")
    print("glass: " + ", ".join(artlib.GLASS_NAMES))


def cmd_items(_args) -> None:
    data = json.loads(BUILTIN.read_text(encoding="utf-8"))
    builtin_ids = {entry["id"] for entry in data}
    made = 0
    # 99 apparatus variants: rerun the shape library with the new outline /
    # HSL shading rules; the geometry in mcgen.SHAPES is untouched.
    for entry in data:
        rel = f"textures/item/{entry['id']}.png"
        artlib.backup(rel)
        img = mcgen.render_proc(entry, 16)
        artlib.save_png(rel, img, keep_backup=False)
        made += 1
    # 21 non-apparatus icons have no shape spec: recolor only their old global
    # outline (rule change), keep every other pixel byte-for-byte.
    for path in sorted(artlib.TEX_ITEM.glob("*.png")):
        if path.stem in builtin_ids:
            continue
        rel = f"textures/item/{path.name}"
        artlib.backup(rel)
        icon = Image.open(path).convert("RGBA")
        icon, _color = artlib.restyle_item(icon)
        artlib.save_png(rel, icon, keep_backup=False)
        made += 1
    print(f"items: {made} textures ({len(builtin_ids)} shapes rerun, "
          f"{made - len(builtin_ids)} outline-only)")


def cmd_gui(_args) -> None:
    spec = artlib.load_gui_spec()
    # legacy GUI paths stay frozen and are backed up before the atlas exists
    for name in ("reactor.png", "machine.png"):
        artlib.backup(f"textures/gui/{name}")
    # the first-batch atlas is not a pre-V12 file: only the new backup layer
    artlib.backup(spec["texture"], pre_v12=False)
    atlas = artlib.build_gui_atlas(spec)
    out = artlib.save_png(spec["texture"], atlas, keep_backup=False)
    before, annotated = artlib.build_gui_preview()
    print(f"gui: atlas {atlas.width}x{atlas.height} -> {out}")
    print(f"gui: previews -> {before}, {annotated}")


def cmd_uv(_args) -> None:
    for name in PUMP_MODELS:
        path = artlib.MODELS_BLOCK / f"{name}.json"
        stats = artlib.rewrite_model_uv(path)
        print(f"uv: {name}: full={stats['full']} sub={stats['sub']} auto={stats['auto']}")


def cmd_previews(_args) -> None:
    print("preview:", artlib.build_shell_preview())
    print("preview:", artlib.build_glass_preview())
    print("preview:", artlib.build_item_preview())
    before, annotated = artlib.build_gui_preview()
    print("preview:", before, annotated)
    print("preview:", artlib.build_create_shell_preview())
    print("preview:", artlib.build_create_glass_preview())
    print("preview:", artlib.build_create_item_preview())
    print("preview:", artlib.build_create_gui_preview())
    print("preview:", artlib.build_calibration_palette_preview())
    cmd_stats(_args)


def cmd_stats(_args) -> None:
    stats = artlib.calibration_stats()
    print(f"calibration: shell mean lightness {stats['shell_lightness_before']} -> "
          f"{stats['shell_lightness_after']}")
    print(f"calibration: measured anchor pixels {stats['anchor_pixels']}")
    for name, row in stats["shells"].items():
        print(f"  shell {name}: {row['before']} -> {row['after']}")


def cmd_all(args) -> None:
    cmd_blocks(args)
    cmd_glass(args)
    cmd_items(args)
    cmd_gui(args)
    cmd_uv(args)
    cmd_previews(args)


def main() -> None:
    ap = argparse.ArgumentParser(description="V12 art first-batch generator")
    sub = ap.add_subparsers(dest="cmd", required=True)
    for name in ("blocks", "glass", "items", "gui", "uv", "previews", "stats", "all"):
        sub.add_parser(name).set_defaults(fn={
            "blocks": cmd_blocks,
            "glass": cmd_glass,
            "items": cmd_items,
            "gui": cmd_gui,
            "uv": cmd_uv,
            "previews": cmd_previews,
            "stats": cmd_stats,
            "all": cmd_all,
        }[name])
    args = ap.parse_args()
    args.fn(args)


if __name__ == "__main__":
    main()
