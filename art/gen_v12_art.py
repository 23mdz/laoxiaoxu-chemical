"""gen_v12_art.py - V12 art first batch.

Run from the repository root:

    python art/gen_v12_art.py all        # everything below
    python art/gen_v12_art.py blocks     # ~25 16x16 flat machine shells
    python art/gen_v12_art.py glass      # glass / sight glass / pipe glass
    python art/gen_v12_art.py items      # 99 builtin + 21 legacy item icons (rule only)
    python art/gen_v12_art.py gui        # 256x256 atlas + before/after preview
    python art/gen_v12_art.py uv         # pump model 1:1 sub-UV windows
    python art/gen_v12_art.py previews   # regenerated contact sheets

Old PNGs/models are copied once to ``art/backup/2026-12-18/`` before they are
overwritten, so the batch can be rolled back 1:1. Nothing is deleted and no
texture/model/blockstate path is renamed.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from PIL import Image, ImageDraw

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
    # items: 99 builtin + 21 legacy, before from the backup
    pairs = []
    for path in sorted(artlib.TEX_ITEM.glob("*.png")):
        rel = f"textures/item/{path.name}"
        pairs.append((path.stem, artlib.BACKUP_ROOT / rel, artlib.ASSETS / rel))
    scale, cols = 3, 6
    cell_w = 16 * scale * 2 + 14
    cell_h = 16 * scale + 20
    rows = max(1, (len(pairs) + cols - 1) // cols)
    sheet = Image.new("RGBA", (cols * cell_w + 12, rows * cell_h + 26), (36, 36, 42, 255))
    d = ImageDraw.Draw(sheet)
    font = artlib._label_font(10)
    d.text((8, 5), "V12 item icons: before (left) / after (right) - outline rule only",
           fill=(232, 232, 240, 255), font=font)
    for idx, (name, before, after) in enumerate(pairs):
        cx = 6 + (idx % cols) * cell_w
        cy = 24 + (idx // cols) * cell_h
        for col, path in enumerate((before, after)):
            if path.exists():
                im = Image.open(path).convert("RGBA")
                size = 16 * scale
                if im.size != (size, size):
                    im = im.resize((size, size), Image.NEAREST)
                sheet.alpha_composite(im, (cx + col * (16 * scale + 4), cy))
        d.text((cx, cy + 16 * scale + 3), name, fill=(220, 220, 228, 255), font=font)
    out = artlib.PREVIEWS / "v12-items-before-after.png"
    out.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out)
    print("preview:", out)
    before, annotated = artlib.build_gui_preview()
    print("preview:", before, annotated)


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
    for name in ("blocks", "glass", "items", "gui", "uv", "previews", "all"):
        sub.add_parser(name).set_defaults(fn={
            "blocks": cmd_blocks,
            "glass": cmd_glass,
            "items": cmd_items,
            "gui": cmd_gui,
            "uv": cmd_uv,
            "previews": cmd_previews,
            "all": cmd_all,
        }[name])
    args = ap.parse_args()
    args.fn(args)


if __name__ == "__main__":
    main()
