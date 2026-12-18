#!/usr/bin/env python3
"""art_lint.py - V12 art style lint (ART-STYLE-GUIDE section 8.2 T10).

Checks the V12 first-batch assets against art/style.json and art/gui_spec.json:

  resolution / colour count / forbidden (26,30,34) outline / glass alpha
  item outline rule / GUI atlas size and tokens / 1:1 model face UV
  rollback backup and preview sheet presence

Legacy assets outside the batch are reported, not failed: the guide defers the
remaining full-face UV cleanup (19.3) and the worldgen/terrain textures to later
batches. Run from the repository root:

    python tools/art_lint.py
    python tools/art_lint.py --verbose
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "art"))

import artlib  # noqa: E402
from PIL import Image  # noqa: E402

FORBIDDEN = tuple(artlib.STYLE["forbidden_outline"])


def rgb_only(pixel):
    return tuple(pixel[:3])


def colours(img):
    return img.convert("RGBA").getcolors(1000000) or []


def check_texture(path: Path, *, limit: int, opacity=None, label: str = "") -> list[str]:
    problems: list[str] = []
    if not path.is_file():
        return [f"{label or path.name}: missing"]
    img = Image.open(path).convert("RGBA")
    if img.size != (16, 16):
        problems.append(f"{label or path.name}: size {img.size}, expected 16x16")
    cols = colours(img)
    if len(cols) > limit:
        problems.append(f"{label or path.name}: {len(cols)} colours > {limit}")
    if any(rgb_only(c) == FORBIDDEN and c[3] > 0 for _, c in cols):
        problems.append(f"{label or path.name}: still uses the (26,30,34) global outline")
    alphas = {c[3] for _, c in cols}
    if opacity == "opaque" and alphas != {255}:
        problems.append(f"{label or path.name}: expected fully opaque, alphas={sorted(alphas)}")
    return problems


def check_block_textures() -> tuple[list[str], int]:
    problems: list[str] = []
    for name in artlib.SHELL_NAMES:
        problems += check_texture(artlib.TEX_BLOCK / f"{name}.png", limit=14,
                                  opacity="opaque", label=f"block/{name}")
    for name in artlib.GLASS_NAMES:
        problems += check_texture(artlib.TEX_BLOCK / f"{name}.png", limit=10,
                                  label=f"block/{name}")
    # glass specifics
    glass = Image.open(artlib.TEX_BLOCK / "glass.png").convert("RGBA")
    if glass.getpixel((8, 8))[3] != 0:
        problems.append("block/glass.png: centre must stay transparent")
    if glass.getpixel((0, 8))[3] != 200 or glass.getpixel((0, 8))[:3] != (255, 255, 255):
        problems.append("block/glass.png: rim must be #FFFFFF alpha 200")
    sight = Image.open(artlib.TEX_BLOCK / "distillation_glass.png").convert("RGBA")
    if sight.getpixel((8, 8))[3] not in range(190, 211):
        problems.append("block/distillation_glass.png: face alpha must be 190..210")
    pipe = Image.open(artlib.TEX_BLOCK / "pipe_glass.png").convert("RGBA")
    if pipe.getpixel((8, 8))[3] != 0 or pipe.getpixel((0, 8))[3] != 255:
        problems.append("block/pipe_glass.png: centre must be clear and rim opaque")
    return problems, len(artlib.SHELL_NAMES) + len(artlib.GLASS_NAMES)


def check_items() -> tuple[list[str], int]:
    problems: list[str] = []
    files = sorted((ROOT / "src/main/resources/assets/chemical/textures/item").glob("*.png"))
    for path in files:
        problems += check_texture(path, limit=12, label=f"item/{path.stem}")
    return problems, len(files)


def check_gui() -> tuple[list[str], int]:
    problems: list[str] = []
    spec = json.loads((ROOT / "art/gui_spec.json").read_text(encoding="utf-8"))
    atlas_path = ROOT / "src/main/resources/assets/chemical" / spec["texture"]
    if not atlas_path.is_file():
        return ["gui/atlas.png: missing"], 0
    atlas = Image.open(atlas_path).convert("RGBA")
    if atlas.size != tuple(spec["size"]):
        problems.append(f"gui/atlas.png: size {atlas.size} != {tuple(spec['size'])}")
    regions = spec["regions"]
    bg = tuple(int(spec["colors"]["bg"][i:i + 2], 16) for i in (1, 3, 5))
    border = tuple(int(spec["colors"]["border"][i:i + 2], 16) for i in (1, 3, 5))
    r = regions["reactor_panel"]
    if atlas.getpixel((r["x"], r["y"])) != border + (255,):
        problems.append("gui/atlas.png: reactor border is not gui_border")
    if atlas.getpixel((r["x"] + 10, r["y"] + 10)) != bg + (255,):
        problems.append("gui/atlas.png: reactor body is not gui_bg")
    r = regions["panel"]
    if atlas.getpixel((r["x"], r["y"])) != border + (255,):
        problems.append("gui/atlas.png: 9-slice panel border is not gui_border")
    for name in ("reactor.png", "machine.png"):
        if not (atlas_path.parent / name).is_file():
            problems.append(f"gui/{name}: legacy path must stay")
    return problems, 1


def check_uv(verbose: bool) -> tuple[list[str], dict]:
    problems: list[str] = []
    batch_models = {"pump_extract", "pump_insert"}
    total_full = total_sub = total_auto = 0
    batch_full = 0
    model_dir = ROOT / "src/main/resources/assets/chemical/models/block"
    for path in sorted(model_dir.glob("*.json")):
        data = json.loads(path.read_text(encoding="utf-8"))
        if not data.get("elements"):
            continue
        stats = artlib.audit_model_uv(data)
        total_full += stats["full"]
        total_sub += stats["sub"]
        total_auto += stats["auto"]
        if path.stem in batch_models:
            batch_full += stats["full"]
            if stats["full"]:
                problems.append(f"model/{path.name}: {stats['full']} full-face [0,0,16,16] UV faces remain")
            for element in data["elements"]:
                for face, face_data in element.get("faces", {}).items():
                    uv = face_data.get("uv")
                    if uv is None:
                        problems.append(f"model/{path.name}: {face} has no uv window")
                        continue
                    w, h = artlib.face_dims(element["from"], element["to"], face)
                    if round(uv[2] - uv[0]) != round(w) or round(uv[3] - uv[1]) != round(h):
                        problems.append(f"model/{path.name}: {face} uv {uv} is not 1:1 ({w}x{h})")
    stats = {"full": total_full, "sub": total_sub, "auto": total_auto, "batch_full": batch_full}
    if verbose:
        print(f"  model UV: full-face legacy={total_full} sub={total_sub} auto={total_auto} "
              f"batch_full={batch_full}")
    return problems, stats


def check_backup_and_previews() -> tuple[list[str], int]:
    problems: list[str] = []
    checked = 0
    for name in artlib.SHELL_NAMES + artlib.GLASS_NAMES:
        rel = f"textures/block/{name}.png"
        if not artlib.is_backed_up(rel):
            problems.append(f"backup missing: {rel}")
        checked += 1
    items = sorted((ROOT / "src/main/resources/assets/chemical/textures/item").glob("*.png"))
    for path in items:
        if not artlib.is_backed_up(f"textures/item/{path.name}"):
            problems.append(f"backup missing: textures/item/{path.name}")
    for name in ("reactor.png", "machine.png"):
        if not artlib.is_backed_up(f"textures/gui/{name}"):
            problems.append(f"backup missing: textures/gui/{name}")
    for name in ("pump_extract", "pump_insert"):
        if not artlib.is_backed_up(f"models/block/{name}.json"):
            problems.append(f"backup missing: models/block/{name}.json")
    for name in ("v12-shells-before-after.png", "v12-glass-before-after.png",
                 "v12-items-before-after.png", "v12-gui-before-after.png",
                 "v12-gui-atlas-preview.png"):
        if not (ROOT / "art/previews" / name).is_file():
            problems.append(f"preview missing: art/previews/{name}")
    return problems, checked + len(items) + 4


def main() -> int:
    ap = argparse.ArgumentParser(description="V12 art style lint")
    ap.add_argument("--verbose", action="store_true")
    args = ap.parse_args()

    problems: list[str] = []
    p, n = check_block_textures()
    problems += p
    print(f"block textures: {n} checked")
    p, n = check_items()
    problems += p
    print(f"item textures: {n} checked")
    p, n = check_gui()
    problems += p
    print(f"gui atlas: {n} checked")
    p, uv = check_uv(args.verbose)
    problems += p
    print(f"model UV: batch_full={uv['batch_full']} legacy_full={uv['full']} "
          f"sub={uv['sub']} auto={uv['auto']}")
    p, n = check_backup_and_previews()
    problems += p
    print(f"backup/preview: {n} checked")

    if problems:
        print(f"ART-LINT: FAIL ({len(problems)} problems)")
        for problem in problems:
            print("  " + problem)
        return 1
    print("ART-LINT: OK (0 problems)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
