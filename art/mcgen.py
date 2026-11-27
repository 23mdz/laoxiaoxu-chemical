"""mcgen.py ???謍船? Minecraft ????賹????Chemical ???????選?????蟡??????
???鈭???  proc  ?????16x16 ?賹?????璈??????撢蹓魂?蹎?????蹓???恃瓷?謅???  ai    ?謓??ComfyUI ??SDXL ?蝞郎???抒?? 16/32 ?虜謆?
???JSON ?恬?赯菟??∪?????虜謆?+ item/block ?? + blockstate + ?????刻麾 + ?賂????朝?
?????  python art/mcgen.py build --spec art/specs/chemical.json
  python art/mcgen.py ai    --spec art/specs/chemical.json --id chemical_flask
  python art/mcgen.py sheet --spec art/specs/chemical.json
  python art/mcgen.py list  --spec art/specs/chemical.json
"""

from __future__ import annotations

import argparse
import json
import time
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

import numpy as np
from PIL import Image, ImageDraw, ImageFont

import png_to_texture as p2t

PROJECT = Path(__file__).resolve().parents[1]
RES = PROJECT / "src" / "main" / "resources"
ASSETS = RES / "assets"
PREVIEWS = PROJECT / "art" / "previews"
COMFY = "http://127.0.0.1:8188"
CJK_FONT = Path("C:/Windows/Fonts/msyh.ttc")

STYLE_PROMPT = (
    "Minecraft item texture, 16x16 pixel art upscaled with nearest neighbor, "
    "visible large square pixels, single {subject}, vanilla Minecraft art style, "
    "flat colors, hard pixel edges, one pixel dark outline, limited palette, "
    "isolated on solid magenta background, inventory icon"
)
STYLE_NEGATIVE = (
    "3d render, smooth shading, gradient, blur, anti-aliasing, multiple objects, "
    "sprite sheet, grid, pattern, frame, text, watermark, photorealistic, shadow, "
    "background texture, character portrait"
)


# ---------------------------------------------------------------- colours ----

def rgb(hexcolor: str) -> tuple[int, int, int]:
    h = hexcolor.lstrip("#")
    return int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)


def mix(a: str | tuple, b: str | tuple, t: float) -> tuple[int, int, int]:
    ca = rgb(a) if isinstance(a, str) else a
    cb = rgb(b) if isinstance(b, str) else b
    return tuple(int(ca[i] + (cb[i] - ca[i]) * t) for i in range(3))


def lighten(color, t=0.25):
    return mix(color, (255, 255, 255), t)


def darken(color, t=0.25):
    return mix(color, (0, 0, 0), t)


OUTLINE = (26, 30, 34)


def rgba(color, alpha=255) -> tuple[int, int, int, int]:
    c = rgb(color) if isinstance(color, str) else color
    return (int(c[0]), int(c[1]), int(c[2]), alpha)


def blank(size: int) -> tuple[Image.Image, ImageDraw.ImageDraw]:
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    return img, ImageDraw.Draw(img)


# ----------------------------------------------------------------- shapes ----
# Each shape receives (draw, size, spec) and paints one 16x16 (or NxN) texture.

def shape_bottle(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    glass = s.get("glass", "#cfe9f5")
    liquid = s.get("base", "#3ea55a")
    cork = s.get("cork", "#8a5a2b")
    level = float(s.get("liquid", 0.55))  # 0..1 of bulb height

    k = size / 16.0

    def box(x0, y0, x1, y1):
        return [int(round(v * k)) for v in (x0, y0, x1, y1)]

    d.rectangle(box(6, 2, 9, 7), fill=rgba(glass), outline=rgba(OUTLINE))
    d.ellipse(box(1, 5, 14, 14), fill=rgba(glass), outline=rgba(OUTLINE))
    # liquid sits in the lower part of the bulb
    top = 6 + (1 - level) * 8
    d.pieslice(box(2, int(top), 13, 13), 0, 180, fill=rgba(liquid))
    d.pieslice(box(2, int(top) + 1, 13, 13), 0, 180, fill=rgba(liquid))
    d.line(box(2, int(top), 12, int(top)), fill=rgba(lighten(liquid, 0.35)))
    # cork + glass highlight
    d.rectangle(box(6, 0, 9, 2), fill=rgba(cork), outline=rgba(OUTLINE))
    d.point((int(4 * k), int(6 * k)), fill=(255, 255, 255, 255))
    d.point((int(5 * k), int(5 * k)), fill=(255, 255, 255, 255))


def shape_tube(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    glass = s.get("glass", "#cfe9f5")
    liquid = s.get("base", "#3ea55a")
    k = size / 16.0

    def box(x0, y0, x1, y1):
        return [int(round(v * k)) for v in (x0, y0, x1, y1)]

    d.rectangle(box(6, 1, 9, 13), fill=rgba(glass), outline=rgba(OUTLINE))
    d.ellipse(box(6, 11, 9, 15), fill=rgba(glass), outline=rgba(OUTLINE))
    d.rectangle(box(7, 8, 8, 13), fill=rgba(liquid))
    d.rectangle(box(7, 2, 8, 4), fill=rgba(lighten(glass, 0.5)))


def shape_ingot(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    base = s.get("base", "#5fbf4a")
    k = size / 16.0

    def pts(values):
        return [(int(round(x * k)), int(round(y * k))) for x, y in values]

    body = pts([(3, 9), (5, 6), (11, 6), (13, 9), (11, 12), (5, 12)])
    d.polygon(body, fill=rgba(base), outline=rgba(OUTLINE))
    d.line(pts([(5, 7), (11, 7)]), fill=rgba(lighten(base, 0.45)))
    d.line(pts([(4, 10), (12, 10)]), fill=rgba(darken(base, 0.2)))


def shape_dust(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    base = s.get("base", "#6fbf3a")
    k = size / 16.0

    def pts(values):
        return [(int(round(x * k)), int(round(y * k))) for x, y in values]

    d.polygon(pts([(2, 13), (4, 8), (7, 10), (9, 6), (12, 9), (14, 13)]),
              fill=rgba(base), outline=rgba(OUTLINE))
    for x, y in ((5, 11), (8, 9), (11, 11), (7, 12)):
        d.point(pts([(x, y)])[0], fill=rgba(lighten(base, 0.4)))


def shape_crystal(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    base = s.get("base", "#39c6b0")
    k = size / 16.0

    def pts(values):
        return [(int(round(x * k)), int(round(y * k))) for x, y in values]

    d.polygon(pts([(8, 1), (13, 6), (8, 15), (3, 6)]), fill=rgba(base), outline=rgba(OUTLINE))
    d.polygon(pts([(8, 1), (8, 15), (3, 6)]), fill=rgba(darken(base, 0.18)))
    d.line(pts([(8, 2), (8, 14)]), fill=rgba(lighten(base, 0.5)))


def shape_machine(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    base = s.get("base", "#8f9aa6")
    accent = s.get("accent", "#3ea55a")
    k = size / 16.0

    def box(x0, y0, x1, y1):
        return [int(round(v * k)) for v in (x0, y0, x1, y1)]

    d.rectangle(box(0, 0, 15, 15), fill=rgba(base))
    d.rectangle(box(0, 0, 15, 15), outline=rgba(OUTLINE))
    d.line(box(0, 1, 15, 1), fill=rgba(lighten(base, 0.35)))
    d.line(box(0, 14, 15, 14), fill=rgba(darken(base, 0.3)))
    d.rectangle(box(4, 4, 11, 11), fill=rgba(darken(base, 0.55)), outline=rgba(OUTLINE))
    d.rectangle(box(5, 7, 10, 10), fill=rgba(accent))
    d.point((int(6 * k), int(8 * k)), fill=rgba(lighten(accent, 0.5)))
    for x, y in ((1, 1), (14, 1), (1, 14), (14, 14)):
        d.point((int(x * k), int(y * k)), fill=rgba(lighten(base, 0.6)))


def shape_pipe(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    base = s.get("base", "#9aa3ad")
    accent = s.get("accent", "#3ea55a")
    k = size / 16.0

    def box(x0, y0, x1, y1):
        return [int(round(v * k)) for v in (x0, y0, x1, y1)]

    d.rectangle(box(6, 0, 9, 15), fill=rgba(base), outline=rgba(OUTLINE))
    d.rectangle(box(0, 6, 15, 9), fill=rgba(base), outline=rgba(OUTLINE))
    d.rectangle(box(7, 7, 8, 8), fill=rgba(accent))
    d.line(box(7, 1, 7, 5), fill=rgba(lighten(base, 0.4)))


SHAPES = {
    "bottle": shape_bottle,
    "tube": shape_tube,
    "ingot": shape_ingot,
    "dust": shape_dust,
    "crystal": shape_crystal,
    "machine": shape_machine,
    "pipe": shape_pipe,
}


def render_proc(spec: dict, size: int = 16) -> Image.Image:
    shape = spec.get("shape", "ingot")
    if shape not in SHAPES:
        raise SystemExit(f"unknown shape '{shape}' (have: {', '.join(SHAPES)})")
    img, d = blank(size)
    SHAPES[shape](d, size, spec)
    return img


# --------------------------------------------------------------- comfyui ----

def comfy_post(payload: dict) -> dict:
    data = json.dumps(payload).encode()
    req = urllib.request.Request(f"{COMFY}/prompt", data=data,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read())


def comfy_wait(prompt_id: str, timeout: float = 180.0) -> dict:
    deadline = time.time() + timeout
    while time.time() < deadline:
        with urllib.request.urlopen(f"{COMFY}/history/{prompt_id}", timeout=15) as r:
            hist = json.loads(r.read())
        if prompt_id in hist:
            return hist[prompt_id]
        time.sleep(1.0)
    raise SystemExit("ComfyUI timed out waiting for the image")


def comfy_image(info: dict, dst: Path) -> Path:
    images = info["outputs"]["7"]["images"]
    first = images[0]
    q = urllib.parse.urlencode({
        "filename": first["filename"],
        "subfolder": first.get("subfolder", ""),
        "type": first.get("type", "output"),
    })
    with urllib.request.urlopen(f"{COMFY}/view?{q}", timeout=60) as r:
        dst.write_bytes(r.read())
    return dst


def generate_ai(subject: str, dst: Path, size: int = 32, seed: int = 0,
                steps: int = 30, cfg: float = 8.5, width: int = 768, height: int = 768) -> Path:
    workflow = {
        "1": {"class_type": "CheckpointLoaderSimple",
              "inputs": {"ckpt_name": "sd_xl_base_1.0.safetensors"}},
        "2": {"class_type": "CLIPTextEncode",
              "inputs": {"text": STYLE_PROMPT.format(subject=subject), "clip": ["1", 1]}},
        "3": {"class_type": "CLIPTextEncode",
              "inputs": {"text": STYLE_NEGATIVE, "clip": ["1", 1]}},
        "4": {"class_type": "EmptyLatentImage",
              "inputs": {"width": width, "height": height, "batch_size": 1}},
        "5": {"class_type": "KSampler",
              "inputs": {"seed": seed, "steps": steps, "cfg": cfg,
                         "sampler_name": "euler", "scheduler": "normal", "denoise": 1.0,
                         "model": ["1", 0], "positive": ["2", 0],
                         "negative": ["3", 0], "latent_image": ["4", 0]}},
        "6": {"class_type": "VAEDecode", "inputs": {"samples": ["5", 0], "vae": ["1", 2]}},
        "7": {"class_type": "SaveImage",
              "inputs": {"filename_prefix": "mcgen", "images": ["6", 0]}},
    }
    prompt_id = comfy_post({"prompt": workflow, "client_id": str(uuid.uuid4())})["prompt_id"]
    raw = dst.with_name(dst.stem + "_raw.png")
    raw.parent.mkdir(parents=True, exist_ok=True)
    comfy_image(comfy_wait(prompt_id), raw)
    p2t.convert(raw, dst, size=size, colors=24 if size >= 32 else 12)
    return dst


# ---------------------------------------------------------------- output ----

def write_json(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def emit_item(ns: str, spec: dict, texture: Path) -> None:
    write_json(ASSETS / ns / "models" / "item" / f"{spec['id']}.json",
               {"parent": "item/generated",
                "textures": {"layer0": f"{ns}:item/{spec['id']}"}})


def emit_block(ns: str, spec: dict) -> None:
    bid = spec["id"]
    write_json(ASSETS / ns / "models" / "block" / f"{bid}.json",
               {"parent": "block/cube_all", "textures": {"all": f"{ns}:block/{bid}"}})
    write_json(ASSETS / ns / "models" / "item" / f"{bid}.json",
               {"parent": f"{ns}:block/{bid}"})
    write_json(ASSETS / ns / "blockstates" / f"{bid}.json",
               {"variants": {"": {"model": f"{ns}:block/{bid}"}}})


def emit_lang(ns: str, items: list[dict], blocks: list[dict]) -> None:
    def names(specs, prefix):
        en = {f"{prefix}.{ns}.{s['id']}": s.get("display", s["id"]) for s in specs}
        zh = {f"{prefix}.{ns}.{s['id']}": s.get("display_zh", s.get("display", s["id"])) for s in specs}
        return en, zh

    en_items, zh_items = names(items, "item")
    en_blocks, zh_blocks = names(blocks, "block")
    write_json(RES / "assets" / ns / "lang" / "en_us.json", {**en_items, **en_blocks})
    write_json(RES / "assets" / ns / "lang" / "zh_cn.json", {**zh_items, **zh_blocks})


def preview_sheet(spec: dict, ns: str) -> Path:
    entries = [(s, "item") for s in spec.get("items", [])] + \
              [(s, "block") for s in spec.get("blocks", [])]
    cell, scale, cols = 128, 8, 6
    rows = max(1, (len(entries) + cols - 1) // cols)
    sheet = Image.new("RGBA", (cols * (cell + 12) + 8, rows * (cell + 32) + 8), (36, 36, 42, 255))
    d = ImageDraw.Draw(sheet)
    font = ImageFont.truetype(str(CJK_FONT), 11) if CJK_FONT.exists() else ImageFont.load_default()

    for idx, (entry, kind) in enumerate(entries):
        path = ASSETS / ns / "textures" / kind / f"{entry['id']}.png"
        if not path.exists():
            continue
        tex = Image.open(path).convert("RGBA")
        big = tex.resize((cell, cell), Image.NEAREST)
        x = 8 + (idx % cols) * (cell + 12)
        y = 8 + (idx // cols) * (cell + 32)
        sheet.alpha_composite(big, (x, y))
        d.text((x, y + cell + 4), entry.get("display", entry["id"]), fill=(233, 233, 233, 255), font=font)
    out = PREVIEWS / f"{ns}_sheet.png"
    out.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out)
    return out


# --------------------------------------------------------------- commands ----

def load(path: str) -> dict:
    return json.loads(Path(path).read_text(encoding="utf-8"))


def cmd_build(args) -> None:
    spec = load(args.spec)
    ns = spec["namespace"]
    made = []

    for item in spec.get("items", []):
        img = render_proc(item, args.size)
        out = ASSETS / ns / "textures" / "item" / f"{item['id']}.png"
        out.parent.mkdir(parents=True, exist_ok=True)
        img.save(out)
        emit_item(ns, item, out)
        made.append(out)

    for block in spec.get("blocks", []):
        img = render_proc(block, args.size)
        out = ASSETS / ns / "textures" / "block" / f"{block['id']}.png"
        out.parent.mkdir(parents=True, exist_ok=True)
        img.save(out)
        emit_block(ns, block)
        made.append(out)

    emit_lang(ns, spec.get("items", []), spec.get("blocks", []))
    sheet = preview_sheet(spec, ns)
    print(f"built {len(made)} textures + models/blockstates/lang -> {sheet}")


def cmd_ai(args) -> None:
    spec = load(args.spec)
    ns = spec["namespace"]
    entries = spec.get("items", []) + spec.get("blocks", [])
    targets = [e for e in entries if e["id"] == args.id] if args.id else entries
    if not targets:
        raise SystemExit(f"no entry with id '{args.id}'")

    for entry in targets:
        subject = entry.get("prompt") or entry.get("display") or entry["id"]
        kind = "block" if entry in spec.get("blocks", []) else "item"
        out = ASSETS / ns / "textures" / kind / f"{entry['id']}.png"
        generate_ai(subject, out, size=args.size, seed=args.seed, steps=args.steps)
        if kind == "block":
            emit_block(ns, entry)
        else:
            emit_item(ns, entry, out)
        print(f"ai -> {out}")

    print("sheet ->", preview_sheet(spec, ns))


def cmd_logo(args) -> None:
    """Mod logo: SDXL full-bleed square art, no keying, downscaled to 128px."""
    subject = args.subject or "Minecraft mod logo icon, pixel art alembic with glowing green liquid on dark background, centered, no text"
    raw = PROJECT / "art" / "generated" / "logo_raw.png"
    raw.parent.mkdir(parents=True, exist_ok=True)
    workflow = {
        "1": {"class_type": "CheckpointLoaderSimple",
              "inputs": {"ckpt_name": "sd_xl_base_1.0.safetensors"}},
        "2": {"class_type": "CLIPTextEncode",
              "inputs": {"text": subject, "clip": ["1", 1]}},
        "3": {"class_type": "CLIPTextEncode",
              "inputs": {"text": "text, watermark, blurry, photo, multiple objects", "clip": ["1", 1]}},
        "4": {"class_type": "EmptyLatentImage",
              "inputs": {"width": args.width, "height": args.height, "batch_size": 1}},
        "5": {"class_type": "KSampler",
              "inputs": {"seed": args.seed, "steps": 32, "cfg": 8.0,
                         "sampler_name": "euler", "scheduler": "normal", "denoise": 1.0,
                         "model": ["1", 0], "positive": ["2", 0],
                         "negative": ["3", 0], "latent_image": ["4", 0]}},
        "6": {"class_type": "VAEDecode", "inputs": {"samples": ["5", 0], "vae": ["1", 2]}},
        "7": {"class_type": "SaveImage",
              "inputs": {"filename_prefix": "mcgen_logo", "images": ["6", 0]}},
    }
    prompt_id = comfy_post({"prompt": workflow, "client_id": str(uuid.uuid4())})["prompt_id"]
    comfy_image(comfy_wait(prompt_id), raw)

    img = Image.open(raw).convert("RGB").resize((128, 128), Image.LANCZOS)
    img.save(PROJECT / "art" / "logo_128.png")
    print("logo ->", PROJECT / "art" / "logo_128.png")


def cmd_sheet(args) -> None:
    spec = load(args.spec)
    print("sheet ->", preview_sheet(spec, spec["namespace"]))


def cmd_list(args) -> None:
    spec = load(args.spec)
    for kind in ("items", "blocks"):
        for e in spec.get(kind, []):
            print(f"{kind[:-1]:5s} {e['id']:22s} shape={e.get('shape')} display={e.get('display','')}")


def main() -> None:
    ap = argparse.ArgumentParser(description="Minecraft asset generator (proc + SDXL)")
    sub = ap.add_subparsers(dest="cmd", required=True)

    for name, fn in (("build", cmd_build), ("ai", cmd_ai), ("sheet", cmd_sheet),
                     ("list", cmd_list), ("logo", cmd_logo)):
        p = sub.add_parser(name)
        p.add_argument("--spec", required=(name != "logo"))
        p.set_defaults(fn=fn)
        if name in ("build", "ai"):
            p.add_argument("--size", type=int, default=16)
        if name == "logo":
            p.add_argument("--subject", default=None)
            p.add_argument("--seed", type=int, default=0)
            p.add_argument("--width", type=int, default=768)
            p.add_argument("--height", type=int, default=768)
        if name == "ai":
            p.add_argument("--id", default=None)
            p.add_argument("--seed", type=int, default=0)
            p.add_argument("--steps", type=int, default=30)

    args = ap.parse_args()
    args.fn(args)


if __name__ == "__main__":
    main()



