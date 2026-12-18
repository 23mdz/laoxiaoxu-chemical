"""artlib.py - V12 shared art rules for the Chemical mod.

One place for the rules of ``design-docs/progress/ART-STYLE-GUIDE.md``:

* HSL 5-slot palette (hi / lit / base / shade / outline) read from ``art/style.json``
* block shells: 1 px same-hue groove, no global ``(26, 30, 34)`` outline
* glass: no dark outline, 1 px alpha-200 rim, face alpha in 190..210
* items: 1 px same-hue outline derived from the dominant material colour
* model faces: 1:1 UV windows (``face_uv`` / ``centered_uv``) instead of full-face UV
* GUI: 256 x 256 atlas regions + 9-slice helper (spec: ``art/gui_spec.json``)

The module is pure Pillow/standard library and deterministic: running the
generators again reproduces the committed PNGs byte for byte.
"""
from __future__ import annotations

import colorsys
import json
import shutil
from collections import Counter
from pathlib import Path

from PIL import Image, ImageDraw

PROJECT = Path(__file__).resolve().parents[1]
RES = PROJECT / "src" / "main" / "resources"
ASSETS = RES / "assets" / "chemical"
TEX_BLOCK = ASSETS / "textures" / "block"
TEX_ITEM = ASSETS / "textures" / "item"
TEX_GUI = ASSETS / "textures" / "gui"
MODELS_BLOCK = ASSETS / "models" / "block"
PREVIEWS = PROJECT / "art" / "previews"
STYLE_PATH = PROJECT / "art" / "style.json"
GUI_SPEC_PATH = PROJECT / "art" / "gui_spec.json"
BACKUP_DATE = "2026-12-18"
BACKUP_ROOT = PROJECT / "art" / "backup" / BACKUP_DATE
# Second backup layer: the V12 first batch, captured right before the Create
# calibration pass overwrites it. ``BACKUP_ROOT`` keeps the pre-V12 originals.
CALIBRATION_BACKUP_ROOT = PROJECT / "art" / "backup" / f"{BACKUP_DATE}-create"

# V12 first-batch ramps, kept only for the calibration comparison preview.
FIRST_BATCH_RAMPS = {
    "andesite": ["#C4C4C4", "#A8A8A8", "#8A8A8A", "#686868", "#3A3A3A"],
    "steel": ["#BEC4CC", "#A6B0B8", "#8C929A", "#4A525A", "#24282C"],
    "brass": ["#F6DEA0", "#E8C880", "#C69E4E", "#96702C", "#3A2A12"],
    "copper": ["#E4A868", "#D8924E", "#B87333", "#8C5222", "#38200C"],
}

SLOTS = ("hi", "lit", "base", "shade", "outline")


# ---------------------------------------------------------------- colours ----

def _load_json(path: Path) -> dict:
    return json.loads(path.read_text(encoding="utf-8"))


STYLE = _load_json(STYLE_PATH)


def hex_rgb(value: str) -> tuple[int, int, int]:
    h = value.lstrip("#")
    return int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)


def rgb_hex(color: tuple[int, int, int]) -> str:
    return "#%02X%02X%02X" % tuple(int(c) for c in color[:3])


def rgba(color, alpha: int = 255) -> tuple[int, int, int, int]:
    c = hex_rgb(color) if isinstance(color, str) else color
    return int(c[0]), int(c[1]), int(c[2]), int(alpha)


def clamp01(value: float) -> float:
    return max(0.0, min(1.0, value))


def rgb_to_hsl(color) -> tuple[float, float, float]:
    """Return (hue 0..360, saturation 0..1, lightness 0..1)."""
    c = hex_rgb(color) if isinstance(color, str) else color
    h, l, s = colorsys.rgb_to_hls(c[0] / 255.0, c[1] / 255.0, c[2] / 255.0)
    return (h * 360.0) % 360.0, s, l


def hsl_to_rgb(h: float, s: float, l: float) -> tuple[int, int, int]:
    r, g, b = colorsys.hls_to_rgb((h % 360.0) / 360.0, clamp01(l), clamp01(s))
    return int(round(r * 255)), int(round(g * 255)), int(round(b * 255))


def _hsl_round(h: float, s: float, l: float) -> tuple[int, int, int]:
    return hsl_to_rgb(h, s, l)


def derive_ramp(base) -> dict[str, tuple[int, int, int]]:
    """Derive a 5-slot ramp from one base colour using section 2.7.

    hi    = HSL(h+2, min(95, s*1.35), min(92, l*1.42))
    lit   = HSL(h+2, min(90, s*1.20), min(86, l*1.25))
    base  = base
    shade = HSL(h-2, max(8,  s*0.98), l*0.62)
    out   = HSL(h-2, max(6,  s*0.82), max(8,  l*0.24))
    Saturation/lightness in the formula are percentages; they map to 0..1
    fractions here, and the result is the same 8-bit colour.
    """
    h, s, l = rgb_to_hsl(base)
    b = hex_rgb(base) if isinstance(base, str) else tuple(base[:3])
    return {
        "hi": _hsl_round(h + 2, min(0.95, s * 1.35), min(0.92, l * 1.42)),
        "lit": _hsl_round(h + 2, min(0.90, s * 1.20), min(0.86, l * 1.25)),
        "base": (int(b[0]), int(b[1]), int(b[2])),
        "shade": _hsl_round(h - 2, max(0.08, s * 0.98), l * 0.62),
        "outline": _hsl_round(h - 2, max(0.06, s * 0.82), max(0.08, l * 0.24)),
    }


def ramp(name: str) -> dict[str, tuple[int, int, int]]:
    """The frozen 5-slot ramp from art/style.json (section 2.1 table)."""
    values = STYLE["ramp"][name]
    return {slot: hex_rgb(value) for slot, value in zip(SLOTS, values)}


def outline_of(color) -> tuple[int, int, int]:
    """Same-hue dark outline for an item/material colour."""
    h, s, l = rgb_to_hsl(color)
    return hsl_to_rgb(h - 2, max(0.06, s * 0.82), max(0.08, l * 0.24))


def lighten(color, t: float = 0.25) -> tuple[int, int, int]:
    """HSL lift (hue kept, +2) instead of mixing toward white."""
    h, s, l = rgb_to_hsl(color)
    return hsl_to_rgb(h + 2, min(0.95, s * 1.15), min(0.92, l + (1.0 - l) * t))


def darken(color, t: float = 0.25) -> tuple[int, int, int]:
    """HSL drop (hue kept, -2) instead of mixing toward black."""
    h, s, l = rgb_to_hsl(color)
    return hsl_to_rgb(h - 2, max(0.08, s * 0.98), max(0.04, l * (1.0 - t)))


def mix(a, b, t: float) -> tuple[int, int, int]:
    ca = hex_rgb(a) if isinstance(a, str) else a
    cb = hex_rgb(b) if isinstance(b, str) else b
    return tuple(int(ca[i] + (cb[i] - ca[i]) * t) for i in range(3))


def glass_color(key: str) -> tuple[int, int, int, int]:
    token = STYLE["glass"][key]
    return rgba(token["hex"], int(token["alpha"]))


# ------------------------------------------------------------------ files ----

def backup(rel: str, *, pre_v12: bool = True) -> None:
    """Copy the current asset to the rollback backups (first copy wins).

    ``art/backup/2026-12-18/`` keeps the pre-V12 originals;
    ``art/backup/2026-12-18-create/`` keeps the V12 first batch that the Create
    calibration pass replaces. ``pre_v12=False`` is used for files that did not
    exist before V12 (the GUI atlas).
    """
    src = ASSETS / rel
    if not src.is_file():
        return
    roots = (BACKUP_ROOT, CALIBRATION_BACKUP_ROOT) if pre_v12 else (CALIBRATION_BACKUP_ROOT,)
    for root in roots:
        dst = root / rel
        if dst.exists():
            continue
        dst.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(src, dst)


def save_png(rel: str, img: Image.Image, *, keep_backup: bool = True) -> Path:
    path = ASSETS / rel
    if keep_backup:
        backup(rel)
    path.parent.mkdir(parents=True, exist_ok=True)
    img.save(path, format="PNG", optimize=True)
    return path


def is_backed_up(rel: str) -> bool:
    return (BACKUP_ROOT / rel).is_file()


def is_calibration_backed_up(rel: str) -> bool:
    return (CALIBRATION_BACKUP_ROOT / rel).is_file()


# ------------------------------------------------------------ block paints ----

def _plate(ramp_name: str, seams=(), rivets: bool = True, size: int = 16) -> Image.Image:
    """Flat 5-slot machine plate: outline groove, lit/shade bevel, 2x2 rivets."""
    r = ramp(ramp_name)
    img = Image.new("RGBA", (size, size), rgba(r["base"]))
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, size - 1, size - 1], outline=rgba(r["outline"]))
    d.line([1, 1, size - 2, 1], fill=rgba(r["lit"]))
    d.line([1, 1, 1, size - 2], fill=rgba(r["lit"]))
    d.line([1, size - 2, size - 2, size - 2], fill=rgba(r["shade"]))
    d.line([size - 2, 1, size - 2, size - 2], fill=rgba(r["shade"]))
    px = img.load()
    if rivets:
        for (x, y) in ((2, 2), (size - 4, 2), (2, size - 4), (size - 4, size - 4)):
            px[x, y] = rgba(r["hi"])
            px[x + 1, y] = rgba(r["lit"])
            px[x, y + 1] = rgba(r["lit"])
            px[x + 1, y + 1] = rgba(r["shade"])
    for y in seams:
        d.line([4, y, size - 5, y], fill=rgba(r["shade"]))
    return img


def paint_andesite_casing() -> Image.Image:
    return _plate("andesite", seams=(5, 10))


def paint_brass() -> Image.Image:
    return _plate("brass")


def paint_copper() -> Image.Image:
    return _plate("copper", seams=(8,))


def paint_plinth() -> Image.Image:
    return _plate("andesite")


def paint_pump_body() -> Image.Image:
    steel, brass = ramp("steel"), ramp("brass")
    img = _plate("steel")
    d = ImageDraw.Draw(img)
    d.rectangle([6, 6, 9, 9], fill=rgba(brass["base"]), outline=rgba(brass["outline"]))
    px = img.load()
    px[7, 7] = rgba(brass["hi"])
    px[8, 8] = rgba(brass["shade"])
    return img


def _pump_nozzle(accent_hex: str, up: bool) -> Image.Image:
    brass = ramp("brass")
    acc = derive_ramp(accent_hex)
    img = _plate("brass")
    d = ImageDraw.Draw(img)
    # dark port in the centre: the pump model samples this 4x4 window (and
    # clipped neighbours) after the V12 UV fix.
    d.rectangle([4, 4, 11, 11], fill=rgba(brass["outline"]), outline=rgba(brass["shade"]))
    hi, base, shade = acc["hi"], acc["base"], acc["shade"]
    if up:
        cells = [
            ".HB.",
            "BBBB",
            ".BB.",
            ".SS.",
        ]
    else:
        cells = [
            ".HH.",
            ".BB.",
            "BBBB",
            ".SS.",
        ]
    px = img.load()
    for row, mask in enumerate(cells):
        for col, ch in enumerate(mask):
            if ch == ".":
                continue
            color = {"H": hi, "B": base, "S": shade}[ch]
            px[6 + col, 6 + row] = rgba(color)
    return img


def paint_pump_nozzle_extract() -> Image.Image:
    return _pump_nozzle(STYLE["accent"]["energy"], up=True)


def paint_pump_nozzle_insert() -> Image.Image:
    return _pump_nozzle(STYLE["accent"]["coolant"], up=False)


def paint_compressor_top() -> Image.Image:
    brass, steel = ramp("brass"), ramp("steel")
    img = _plate("brass")
    d = ImageDraw.Draw(img)
    d.rectangle([4, 4, 11, 11], fill=rgba(steel["base"]), outline=rgba(steel["outline"]))
    d.line([5, 5, 10, 5], fill=rgba(steel["lit"]))
    d.line([5, 5, 5, 10], fill=rgba(steel["lit"]))
    d.line([5, 10, 10, 10], fill=rgba(steel["shade"]))
    d.line([10, 5, 10, 10], fill=rgba(steel["shade"]))
    d.rectangle([7, 7, 8, 8], fill=rgba(steel["outline"]))
    return img


def paint_heating_mantle_top() -> Image.Image:
    andesite, brass, copper = ramp("andesite"), ramp("brass"), ramp("copper")
    heat = hex_rgb(STYLE["accent"]["heat"])
    img = _plate("andesite")
    d = ImageDraw.Draw(img)
    d.ellipse([3, 3, 12, 12], fill=rgba(brass["base"]), outline=rgba(brass["outline"]))
    d.ellipse([5, 5, 10, 10], fill=rgba(copper["base"]), outline=rgba(copper["shade"]))
    d.rectangle([7, 7, 8, 8], fill=rgba(heat))
    px = img.load()
    px[6, 6] = rgba(copper["hi"])
    px[9, 9] = rgba(copper["shade"])
    return img


def paint_magnetic_stirrer_top() -> Image.Image:
    andesite, steel = ramp("andesite"), ramp("steel")
    img = _plate("andesite")
    d = ImageDraw.Draw(img)
    d.rectangle([2, 2, 13, 13], fill=rgba(steel["base"]), outline=rgba(steel["outline"]))
    d.line([3, 3, 12, 3], fill=rgba(steel["lit"]))
    d.line([3, 3, 3, 12], fill=rgba(steel["lit"]))
    d.line([3, 12, 12, 12], fill=rgba(steel["shade"]))
    d.line([12, 3, 12, 12], fill=rgba(steel["shade"]))
    d.ellipse([6, 6, 9, 9], fill=rgba(steel["outline"]))
    d.rectangle([7, 7, 8, 8], fill=rgba(steel["base"]))
    return img


def paint_controller_case() -> Image.Image:
    return _plate("steel", seams=(5, 10))


def paint_controller_face() -> Image.Image:
    steel = ramp("steel")
    img = _plate("steel")
    d = ImageDraw.Draw(img)
    d.rectangle([4, 5, 11, 6], fill=rgba(steel["outline"]))
    d.line([4, 7, 11, 7], fill=rgba(steel["lit"]))
    d.rectangle([4, 9, 11, 10], fill=rgba(steel["outline"]))
    d.line([4, 11, 11, 11], fill=rgba(steel["lit"]))
    return img


def paint_controller_knob() -> Image.Image:
    brass = ramp("brass")
    img = Image.new("RGBA", (16, 16), rgba(brass["outline"]))
    d = ImageDraw.Draw(img)
    d.ellipse([1, 1, 14, 14], fill=rgba(brass["base"]), outline=rgba(brass["shade"]))
    px = img.load()
    # upper-left catch light, lower-right shade (fixed top-left light source)
    for (x, y) in ((4, 2), (5, 2), (3, 3), (2, 4), (2, 5)):
        px[x, y] = rgba(brass["hi"])
    for (x, y) in ((12, 11), (11, 12), (12, 12), (12, 10)):
        px[x, y] = rgba(brass["shade"])
    d.rectangle([6, 6, 9, 9], fill=rgba(brass["outline"]))
    d.rectangle([7, 7, 8, 8], fill=rgba(brass["lit"]))
    return img


def _controller_screen(lit: bool) -> Image.Image:
    gui = STYLE["gui"]
    steel = ramp("steel")
    energy = hex_rgb(STYLE["accent"]["energy"])
    energy_lit = hex_rgb(STYLE["accent"]["energy_lit"])
    trace = energy_lit if lit else darken(energy, 0.42)
    img = Image.new("RGBA", (16, 16), rgba(gui["bg"]))
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, 15, 15], outline=rgba(steel["outline"]))
    for (y, x0, x1) in ((5, 3, 7), (5, 9, 12), (8, 3, 12), (11, 3, 6), (11, 8, 12)):
        d.line([x0, y, x1, y], fill=rgba(trace))
    if lit:
        px = img.load()
        px[13, 11] = rgba(hex_rgb(gui["sp"]))
        px[12, 5] = rgba(hex_rgb(gui["highlight"]))
    return img


def paint_controller_screen() -> Image.Image:
    return _controller_screen(False)


def paint_controller_screen_lit() -> Image.Image:
    return _controller_screen(True)


def paint_distillation_shell() -> Image.Image:
    copper, brass = ramp("copper"), ramp("brass")
    img = _plate("copper")
    d = ImageDraw.Draw(img)
    for y in (4, 10):
        d.line([2, y, 13, y], fill=rgba(brass["hi"]))
        d.line([2, y + 1, 13, y + 1], fill=rgba(brass["base"]))
    return img


def paint_distillation_top() -> Image.Image:
    copper, brass = ramp("copper"), ramp("brass")
    img = _plate("copper")
    d = ImageDraw.Draw(img)
    d.ellipse([3, 3, 12, 12], fill=rgba(brass["base"]), outline=rgba(brass["outline"]))
    d.ellipse([6, 6, 9, 9], fill=rgba(copper["outline"]), outline=rgba(copper["shade"]))
    return img


def paint_distillation_trim() -> Image.Image:
    steel, brass = ramp("steel"), ramp("brass")
    img = _plate("steel")
    d = ImageDraw.Draw(img)
    for x in (4, 10):
        d.line([x, 2, x, 13], fill=rgba(brass["hi"]))
        d.line([x + 1, 2, x + 1, 13], fill=rgba(brass["base"]))
    return img


def paint_distillation_dark() -> Image.Image:
    steel, brass = ramp("steel"), ramp("brass")
    img = Image.new("RGBA", (16, 16), rgba(steel["outline"]))
    d = ImageDraw.Draw(img)
    d.line([1, 1, 14, 1], fill=rgba(steel["shade"]))
    d.line([1, 1, 1, 14], fill=rgba(steel["shade"]))
    for (y0, y1) in ((5, 6), (9, 10)):
        d.rectangle([3, y0, 12, y1], fill=rgba(brass["shade"]))
        d.line([3, y0, 12, y0], fill=rgba(brass["base"]))
    return img


def paint_distillation_liquid() -> Image.Image:
    base_hex, dark_hex = STYLE["danger"]["flammable"]
    base = hex_rgb(base_hex)
    dark = hex_rgb(dark_hex)
    top = mix(base, (255, 255, 255), 0.25)
    img = Image.new("RGBA", (16, 16), rgba(base))
    d = ImageDraw.Draw(img)
    d.line([0, 0, 15, 0], fill=rgba(top))
    d.line([0, 15, 15, 15], fill=rgba(dark))
    d.line([0, 14, 15, 14], fill=rgba(dark))
    px = img.load()
    for (x, y) in ((4, 5), (10, 9)):
        px[x, y] = rgba(top)
        px[x + 1, y + 1] = rgba(dark)
    return img


def paint_gas_tank_top() -> Image.Image:
    steel, brass = ramp("steel"), ramp("brass")
    img = _plate("steel")
    d = ImageDraw.Draw(img)
    d.ellipse([4, 4, 11, 11], fill=rgba(brass["base"]), outline=rgba(brass["outline"]))
    d.rectangle([7, 7, 8, 8], fill=rgba(steel["outline"]))
    px = img.load()
    px[5, 5] = rgba(brass["hi"])
    return img


def paint_gas_tank_side() -> Image.Image:
    steel, brass = ramp("steel"), ramp("brass")
    img = _plate("steel")
    d = ImageDraw.Draw(img)
    for y in (3, 11):
        d.line([1, y, 14, y], fill=rgba(brass["hi"]))
        d.line([1, y + 1, 14, y + 1], fill=rgba(brass["shade"]))
    return img


def paint_gas_tank_bottom() -> Image.Image:
    return _plate("steel", seams=(5, 10))


def paint_compactor_top() -> Image.Image:
    steel, andesite = ramp("steel"), ramp("andesite")
    img = _plate("steel")
    d = ImageDraw.Draw(img)
    d.rectangle([5, 5, 10, 10], fill=rgba(andesite["base"]), outline=rgba(andesite["outline"]))
    d.line([6, 6, 9, 6], fill=rgba(andesite["lit"]))
    d.line([6, 6, 6, 9], fill=rgba(andesite["lit"]))
    d.rectangle([7, 7, 8, 8], fill=rgba(steel["outline"]))
    return img


def paint_compactor_side() -> Image.Image:
    steel, copper = ramp("steel"), ramp("copper")
    img = _plate("steel")
    d = ImageDraw.Draw(img)
    for y in (6, 9):
        d.line([2, y, 13, y], fill=rgba(copper["hi"]))
        d.line([2, y + 1, 13, y + 1], fill=rgba(copper["shade"]))
    return img


# ------------------------------------------------------------------ glass ----

def paint_glass() -> Image.Image:
    """Glassware frame: transparent centre, 1 px alpha-200 rim, no dark line."""
    rim = glass_color("rim")
    lit = glass_color("lit")
    shade = glass_color("shade")
    spec = glass_color("spec")
    edge = glass_color("edge")
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    for i in range(16):
        px[i, 0] = rim
        px[i, 15] = rim
        px[0, i] = rim
        px[15, i] = rim
    for i in range(1, 15):
        px[i, 1] = lit
        px[1, i] = lit
        px[i, 14] = shade
        px[14, i] = shade
    px[2, 2] = spec
    px[3, 3] = spec
    # Create-calibrated sparse purple dark edge (appendix E.2)
    px[14, 14] = edge
    px[13, 14] = edge
    px[14, 13] = edge
    return img


def paint_distillation_glass() -> Image.Image:
    """Sight glass: face alpha 200 (190..210), 1 px bright rim, 1 px spec."""
    face = glass_color("base")
    rim = glass_color("rim")
    lit = glass_color("lit")
    shade = glass_color("shade")
    spec = glass_color("spec")
    edge = glass_color("edge")
    img = Image.new("RGBA", (16, 16), face)
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, 15, 15], outline=rim)
    d.line([1, 1, 14, 1], fill=lit)
    d.line([1, 1, 1, 14], fill=lit)
    d.line([1, 14, 14, 14], fill=shade)
    d.line([14, 1, 14, 14], fill=shade)
    px = img.load()
    px[2, 2] = spec
    px[3, 3] = spec
    px[13, 13] = edge
    px[14, 13] = edge
    px[13, 14] = edge
    return img


def paint_pipe_glass() -> Image.Image:
    """Pipe wall: transparent centre, opaque copper/brass rim from section 2.1."""
    copper, brass = ramp("copper"), ramp("brass")
    spec = glass_color("spec")
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    px = img.load()
    # rim: top catches light, bottom falls into shade; corners are brass rivets
    for x in range(1, 15):
        px[x, 0] = rgba(copper["hi"])
        px[x, 15] = rgba(copper["shade"])
    for y in range(1, 15):
        px[0, y] = rgba(copper["base"])
        px[15, y] = rgba(copper["shade"])
    px[0, 0] = rgba(brass["hi"])
    px[15, 0] = rgba(brass["base"])
    px[0, 15] = rgba(brass["base"])
    px[15, 15] = rgba(brass["shade"])
    # 2 px glass specular highlight, upper-left, matching the glass token alpha
    px[2, 2] = spec
    px[3, 3] = spec
    px[2, 3] = rgba(glass_color("lit")[:3], 110)
    return img


BLOCK_PAINTERS = {
    "andesite_casing": paint_andesite_casing,
    "brass": paint_brass,
    "copper": paint_copper,
    "pump_body": paint_pump_body,
    "pump_nozzle_extract": paint_pump_nozzle_extract,
    "pump_nozzle_insert": paint_pump_nozzle_insert,
    "compressor_top": paint_compressor_top,
    "heating_mantle_top": paint_heating_mantle_top,
    "magnetic_stirrer_top": paint_magnetic_stirrer_top,
    "plinth": paint_plinth,
    "controller_case": paint_controller_case,
    "controller_face": paint_controller_face,
    "controller_knob": paint_controller_knob,
    "controller_screen": paint_controller_screen,
    "controller_screen_lit": paint_controller_screen_lit,
    "distillation_shell": paint_distillation_shell,
    "distillation_top": paint_distillation_top,
    "distillation_trim": paint_distillation_trim,
    "distillation_dark": paint_distillation_dark,
    "distillation_liquid": paint_distillation_liquid,
    "gas_tank_top": paint_gas_tank_top,
    "gas_tank_side": paint_gas_tank_side,
    "gas_tank_bottom": paint_gas_tank_bottom,
    "compactor_top": paint_compactor_top,
    "compactor_side": paint_compactor_side,
}

GLASS_PAINTERS = {
    "glass": paint_glass,
    "distillation_glass": paint_distillation_glass,
    "pipe_glass": paint_pipe_glass,
}

SHELL_NAMES = tuple(BLOCK_PAINTERS)
GLASS_NAMES = tuple(GLASS_PAINTERS)


def generate_block_textures() -> list[Path]:
    """Write every V12 flat block texture (backing up the old PNG once)."""
    made = []
    for name, painter in BLOCK_PAINTERS.items():
        made.append(save_png(f"textures/block/{name}.png", painter()))
    return made


def generate_glass_textures() -> list[Path]:
    made = []
    for name, painter in GLASS_PAINTERS.items():
        made.append(save_png(f"textures/block/{name}.png", painter()))
    return made


# ------------------------------------------------------------------ items ----

def _dominant_item_color(img: Image.Image) -> tuple[int, int, int]:
    old = tuple(STYLE["forbidden_outline"])
    counts: Counter = Counter()
    px = img.load()
    for y in range(img.height):
        for x in range(img.width):
            r, g, b, a = px[x, y]
            if a == 0:
                continue
            rgb = (r, g, b)
            if rgb == old or rgb == (0, 0, 0):
                continue
            counts[rgb] += 1
    if not counts:
        return (128, 128, 128)
    # prefer a material colour (not pure white/glass glare) when one exists
    for color, _count in counts.most_common():
        if max(color) < 240:
            return color
    return counts.most_common(1)[0][0]


def restyle_item(img: Image.Image, spec: dict | None = None) -> tuple[Image.Image, tuple[int, int, int]]:
    """Replace the legacy ``(26, 30, 34)`` outline with a same-hue dark line.

    The shape is not touched. Two pixel rules are applied (appendix E.6):

    * the old global outline becomes the same-hue dark outline;
    * fixed pure-white highlight dots become a material-tinted
      ``lighten(base, 0.55)`` so no icon carries a detached white speck.

    ``spec['color']`` (when present) selects the hue, otherwise the dominant
    opaque colour of the icon does.
    """
    base = None
    if spec and spec.get("color"):
        try:
            base = hex_rgb(spec["color"])
        except (ValueError, TypeError):
            base = None
    if base is None:
        base = _dominant_item_color(img)
    new = outline_of(base)
    highlight = lighten(base, float(STYLE.get("item", {}).get("lighten_t", 0.55)))
    old = tuple(STYLE["forbidden_outline"])
    px = img.load()
    changed = 0
    highlights = 0
    for y in range(img.height):
        for x in range(img.width):
            r, g, b, a = px[x, y]
            if a > 0 and (r, g, b) == old:
                px[x, y] = (new[0], new[1], new[2], a)
                changed += 1
            elif a > 0 and (r, g, b) == (255, 255, 255):
                px[x, y] = (highlight[0], highlight[1], highlight[2], a)
                highlights += 1
    return img, new


# -------------------------------------------------------------------- UV ----

def face_dims(from_, to, face: str) -> tuple[int, int]:
    """Face width/height in model pixels for a cuboid face."""
    dx = abs(int(round(to[0] - from_[0])))
    dy = abs(int(round(to[1] - from_[1])))
    dz = abs(int(round(to[2] - from_[2])))
    if face in ("north", "south"):
        return dx, dy
    if face in ("east", "west"):
        return dz, dy
    return dx, dz


def centered_uv(w: int, h: int) -> list[int]:
    """1:1 UV window of size (w, h) centred in a 16x16 texture."""
    w = max(1, min(16, int(round(w))))
    h = max(1, min(16, int(round(h))))
    u0 = (16 - w) // 2
    v0 = (16 - h) // 2
    return [u0, v0, u0 + w, v0 + h]


def face_uv(from_, to, face: str) -> list[int]:
    w, h = face_dims(from_, to, face)
    return centered_uv(w, h)


def is_full_face_uv(uv) -> bool:
    return list(uv) == [0, 0, 16, 16]


def audit_model_uv(model: dict) -> dict:
    """Count explicit full-face UVs, sub-UVs and auto-UV faces."""
    full = sub = auto = 0
    for element in model.get("elements", []):
        for face, data in element.get("faces", {}).items():
            uv = data.get("uv")
            if uv is None:
                auto += 1
            elif is_full_face_uv(uv):
                full += 1
            else:
                sub += 1
    return {"full": full, "sub": sub, "auto": auto}


def rewrite_model_uv(path: Path, *, backup_model: bool = True) -> dict:
    """Give every face a 1:1 centered UV window (V12 pump shell fix)."""
    rel = f"models/block/{path.name}"
    if backup_model:
        backup(rel)
    data = _load_json(path)
    for element in data.get("elements", []):
        from_, to = element["from"], element["to"]
        for face, face_data in element.get("faces", {}).items():
            face_data["uv"] = face_uv(from_, to, face)
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return audit_model_uv(data)


# ------------------------------------------------------------------- GUI ----

def load_gui_spec() -> dict:
    return _load_json(GUI_SPEC_PATH)


def _gui_icon(kind: str, colors: dict) -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    key = {"run": "run", "alarm": "alarm", "fault": "fault"}[kind]
    base = hex_rgb(colors[key])
    dark = outline_of(base)
    if kind == "run":
        d.rectangle([3, 3, 12, 12], fill=rgba(base), outline=rgba(dark))
        d.rectangle([6, 6, 9, 9], fill=rgba(hex_rgb(colors["gui_run"])))
    elif kind == "alarm":
        d.polygon([(8, 2), (14, 13), (2, 13)], fill=rgba(base), outline=rgba(dark))
        d.rectangle([7, 7, 8, 10], fill=rgba(dark))
        d.point((7, 12), fill=rgba(dark))
    else:
        d.polygon([(8, 2), (13, 8), (8, 14), (3, 8)], fill=rgba(base), outline=rgba(dark))
        d.line([6, 6, 10, 10], fill=rgba(dark))
        d.line([10, 6, 6, 10], fill=rgba(dark))
    return img


def build_gui_atlas(spec: dict | None = None) -> Image.Image:
    spec = spec or load_gui_spec()
    size = tuple(spec["size"])
    colors = spec["colors"]
    regions = spec["regions"]
    bg = hex_rgb(colors["bg"])
    panel = hex_rgb(colors["panel"])
    row = hex_rgb(colors["row"])
    border = hex_rgb(colors["border"])
    border_hi = hex_rgb(colors["border_hi"])
    img = Image.new("RGBA", size, (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    # reactor panel: full one-screen background (same geometry as reactor.png)
    r = regions["reactor_panel"]
    x0, y0, w, h = r["x"], r["y"], r["w"], r["h"]
    d.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], fill=rgba(bg))
    d.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], outline=rgba(border))
    d.rectangle([x0 + 1, y0 + 1, x0 + w - 2, y0 + h - 2], outline=rgba(border_hi))
    d.rectangle([x0 + 3, y0 + 3, x0 + w - 4, y0 + h - 4], outline=rgba(panel))
    # the old reactor.png carried a 163 x 21 well at (7, 70); keep its geometry
    d.rectangle([x0 + 7, y0 + 70, x0 + 169, y0 + 90], fill=rgba(row), outline=rgba(border))

    # generic 9-slice panel (32x32, margin 8, flat 16x16 centre)
    r = regions["panel"]
    x0, y0, w, h = r["x"], r["y"], r["w"], r["h"]
    d.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], fill=rgba(bg))
    d.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], outline=rgba(border))
    d.rectangle([x0 + 1, y0 + 1, x0 + w - 2, y0 + h - 2], outline=rgba(border_hi))
    d.rectangle([x0 + 3, y0 + 3, x0 + w - 4, y0 + h - 4], outline=rgba(panel))

    # 18x18 inventory slot: 1 px border, 16x16 inner area
    r = regions["slot"]
    x0, y0, w, h = r["x"], r["y"], r["w"], r["h"]
    d.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], fill=rgba(row))
    d.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], outline=rgba(border))
    d.rectangle([x0 + 1, y0 + 1, x0 + w - 2, y0 + h - 2], outline=rgba(border_hi))

    # 16x16 button 9-slice (margin 4)
    r = regions["button"]
    x0, y0, w, h = r["x"], r["y"], r["w"], r["h"]
    d.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], fill=rgba(panel))
    d.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], outline=rgba(border))
    d.line([x0 + 1, y0 + 1, x0 + w - 2, y0 + 1], fill=rgba(border_hi))
    d.line([x0 + 1, y0 + 1, x0 + 1, y0 + h - 2], fill=rgba(border_hi))
    d.line([x0 + 1, y0 + h - 2, x0 + w - 2, y0 + h - 2], fill=rgba(row))
    d.line([x0 + w - 2, y0 + 1, x0 + w - 2, y0 + h - 2], fill=rgba(row))

    # 163x24 machine-settings well (old machine.png rows at y=30 and y=60)
    r = regions["well"]
    x0, y0, w, h = r["x"], r["y"], r["w"], r["h"]
    d.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], fill=rgba(row))
    d.rectangle([x0, y0, x0 + w - 1, y0 + h - 1], outline=rgba(border))
    d.rectangle([x0 + 1, y0 + 1, x0 + w - 2, y0 + h - 2], outline=rgba(border_hi))

    for kind in ("run", "alarm", "fault"):
        r = regions[f"icon_{kind}"]
        img.alpha_composite(_gui_icon(kind, colors), (r["x"], r["y"]))
    return img


def nine_slice_blit(dst: Image.Image, atlas: Image.Image, region: dict, margin: int,
                    x: int, y: int, width: int, height: int) -> None:
    """Pillow twin of GuiAtlas.blitNineSlice, used by the preview sheet."""
    rx, ry, rw, rh = region["x"], region["y"], region["w"], region["h"]
    m = margin
    inner_w = rw - 2 * m
    inner_h = rh - 2 * m
    w = width - 2 * m
    h = height - 2 * m
    if w < 0 or h < 0:
        dst.alpha_composite(atlas.crop((rx, ry, rx + width, ry + height)), (x, y))
        return
    # corners
    for (sx, sy, dx, dy) in (
            (rx, ry, x, y),
            (rx + rw - m, ry, x + width - m, y),
            (rx, ry + rh - m, x, y + height - m),
            (rx + rw - m, ry + rh - m, x + width - m, y + height - m)):
        dst.alpha_composite(atlas.crop((sx, sy, sx + m, sy + m)), (dx, dy))
    # top/bottom edges
    oy = 0
    while oy < w:
        seg = min(inner_w, w - oy)
        dst.alpha_composite(atlas.crop((rx + m, ry, rx + m + seg, ry + m)), (x + m + oy, y))
        dst.alpha_composite(atlas.crop((rx + m, ry + rh - m, rx + m + seg, ry + rh)),
                            (x + m + oy, y + height - m))
        oy += seg
    # left/right edges
    ox = 0
    while ox < h:
        seg = min(inner_h, h - ox)
        dst.alpha_composite(atlas.crop((rx, ry + m, rx + m, ry + m + seg)), (x, y + m + ox))
        dst.alpha_composite(atlas.crop((rx + rw - m, ry + m, rx + rw, ry + m + seg)),
                            (x + width - m, y + m + ox))
        ox += seg
    # centre tiles
    oy = 0
    while oy < h:
        seg_h = min(inner_h, h - oy)
        ox = 0
        while ox < w:
            seg_w = min(inner_w, w - ox)
            dst.alpha_composite(
                atlas.crop((rx + m, ry + m, rx + m + seg_w, ry + m + seg_h)),
                (x + m + ox, y + m + oy))
            ox += seg_w
        oy += seg_h


# -------------------------------------------------------------- previews ----

def _label_font(size: int = 10):
    from PIL import ImageFont

    for candidate in ("C:/Windows/Fonts/msyh.ttc", "C:/Windows/Fonts/consola.ttf"):
        if Path(candidate).exists():
            try:
                return ImageFont.truetype(candidate, size)
            except OSError:
                pass
    return ImageFont.load_default()


def _sheet(pairs: list[tuple[str, Path, Path]], out: Path, *,
           scale: int = 4, cols: int = 4, title: str = "") -> Path:
    """Before/after contact sheet: one cell = [before | after] + label."""
    cell_w = 16 * scale * 2 + 14
    cell_h = 16 * scale + 20
    rows = max(1, (len(pairs) + cols - 1) // cols)
    head = 22 if title else 0
    sheet = Image.new("RGBA", (cols * cell_w + 12, rows * cell_h + head + 12), (36, 36, 42, 255))
    d = ImageDraw.Draw(sheet)
    font = _label_font(10)
    if title:
        d.text((8, 5), title, fill=(232, 232, 240, 255), font=font)
    for idx, (name, before, after) in enumerate(pairs):
        cx = 6 + (idx % cols) * cell_w
        cy = head + 6 + (idx // cols) * cell_h
        for col, path in enumerate((before, after)):
            if path and path.exists():
                im = Image.open(path).convert("RGBA")
                size = 16 * scale
                if im.size != (size, size):
                    im = im.resize((size, size), Image.NEAREST)
                sheet.alpha_composite(im, (cx + col * (16 * scale + 4), cy))
        d.text((cx, cy + 16 * scale + 3), name, fill=(220, 220, 228, 255), font=font)
    out.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out)
    return out


def preview_pairs(names, *, before_root: Path | None = None,
                  after_root: Path | None = None) -> list[tuple[str, Path, Path]]:
    """Pairs for a sheet; the first-batch backup is the default "after"."""
    before_root = before_root or BACKUP_ROOT
    after_root = after_root or CALIBRATION_BACKUP_ROOT
    pairs = []
    for name in names:
        rel = f"textures/block/{name}.png"
        after = after_root / rel
        if not after.is_file():
            after = ASSETS / rel
        pairs.append((name, before_root / rel, after))
    return pairs


def build_shell_preview() -> Path:
    """Pre-V12 originals (left) vs the V12 first batch (right)."""
    return _sheet(preview_pairs(SHELL_NAMES), PREVIEWS / "v12-shells-before-after.png",
                  title="V12 machine shells: before (left) / after (right)")


def build_glass_preview() -> Path:
    return _sheet(preview_pairs(GLASS_NAMES), PREVIEWS / "v12-glass-before-after.png",
                  title="V12 glass: before (left) / after (right)")


def build_create_shell_preview() -> Path:
    """V12 first batch (left) vs the Create-calibrated shells (right)."""
    return _sheet(preview_pairs(SHELL_NAMES, before_root=CALIBRATION_BACKUP_ROOT,
                                after_root=ASSETS),
                  PREVIEWS / "v12-create-shells-before-after.png",
                  title="Create calibration shells: V12 first batch (left) / calibrated (right)")


def build_create_glass_preview() -> Path:
    return _sheet(preview_pairs(GLASS_NAMES, before_root=CALIBRATION_BACKUP_ROOT,
                                after_root=ASSETS),
                  PREVIEWS / "v12-create-glass-before-after.png",
                  title="Create calibration glass: V12 first batch (left) / calibrated (right)")


def _item_pairs(before_root: Path, after_root: Path) -> list[tuple[str, Path, Path]]:
    pairs = []
    for path in sorted(TEX_ITEM.glob("*.png")):
        rel = f"textures/item/{path.name}"
        after = after_root / rel
        if not after.is_file():
            after = path
        pairs.append((path.stem, before_root / rel, after))
    return pairs


def _item_sheet(before_root: Path, after_root: Path, out: Path, title: str) -> Path:
    pairs = _item_pairs(before_root, after_root)
    scale, cols = 3, 6
    cell_w = 16 * scale * 2 + 14
    cell_h = 16 * scale + 20
    rows = max(1, (len(pairs) + cols - 1) // cols)
    sheet = Image.new("RGBA", (cols * cell_w + 12, rows * cell_h + 26), (36, 36, 42, 255))
    d = ImageDraw.Draw(sheet)
    font = _label_font(10)
    d.text((8, 5), title, fill=(232, 232, 240, 255), font=font)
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
    out.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out)
    return out


def build_item_preview() -> Path:
    """Pre-V12 item icons (left) vs the V12 first batch (right)."""
    return _item_sheet(BACKUP_ROOT, CALIBRATION_BACKUP_ROOT,
                       PREVIEWS / "v12-items-before-after.png",
                       "V12 item icons: before (left) / after (right) - outline rule only")


def build_create_item_preview() -> Path:
    return _item_sheet(CALIBRATION_BACKUP_ROOT, ASSETS,
                       PREVIEWS / "v12-create-items-before-after.png",
                       "Create calibration item icons: V12 first batch (left) / calibrated (right)")


def build_gui_preview() -> tuple[Path, Path]:
    """Compose the first-batch atlas and compare it with the legacy GUI PNGs."""
    spec = load_gui_spec()
    first_batch = CALIBRATION_BACKUP_ROOT / "textures/gui/atlas.png"
    compose_path = first_batch if first_batch.is_file() else TEX_GUI / "atlas.png"
    atlas = Image.open(compose_path).convert("RGBA")
    current = Image.open(TEX_GUI / "atlas.png").convert("RGBA")
    regions = spec["regions"]

    # compose the new screens from the atlas
    reactor = atlas.crop((regions["reactor_panel"]["x"], regions["reactor_panel"]["y"],
                          regions["reactor_panel"]["x"] + regions["reactor_panel"]["w"],
                          regions["reactor_panel"]["y"] + regions["reactor_panel"]["h"]))
    machine = Image.new("RGBA", (176, 120), (0, 0, 0, 0))
    nine_slice_blit(machine, atlas, regions["panel"], regions["panel"]["nine_slice"]["margin"],
                    0, 0, 176, 120)
    for y in (30, 60):
        machine.alpha_composite(
            atlas.crop((regions["well"]["x"], regions["well"]["y"],
                        regions["well"]["x"] + regions["well"]["w"],
                        regions["well"]["y"] + regions["well"]["h"])), (7, y))
    controller = Image.new("RGBA", (340, 240), (0, 0, 0, 0))
    nine_slice_blit(controller, atlas, regions["panel"], regions["panel"]["nine_slice"]["margin"],
                    0, 0, 340, 240)

    old_reactor = Image.open(BACKUP_ROOT / "textures/gui/reactor.png").convert("RGBA")
    old_machine = Image.open(BACKUP_ROOT / "textures/gui/machine.png").convert("RGBA")

    scale = 2
    pad = 10
    label_h = 20
    sheet = Image.new("RGBA", (760, 1320), (36, 36, 42, 255))
    d = ImageDraw.Draw(sheet)
    font = _label_font(11)

    def put(im: Image.Image, x: int, y: int, text: str) -> None:
        d.text((x, y), text, fill=(232, 232, 240, 255), font=font)
        big = im.resize((im.width * scale, im.height * scale), Image.NEAREST)
        sheet.alpha_composite(big, (x, y + label_h))

    put(old_reactor, pad, pad, "before reactor.png 176x166")
    put(reactor, pad + 360, pad, "after atlas.reactor_panel 176x166")
    put(old_machine, pad, pad + label_h + 166 * scale + 20, "before machine.png 176x120")
    put(machine, pad + 360, pad + label_h + 166 * scale + 20, "after atlas 9-slice + well")
    put(controller, pad, pad + 2 * (label_h + 166 * scale + 20) + 30, "after atlas.panel 9-slice 340x240")
    out = PREVIEWS / "v12-gui-before-after.png"
    sheet.save(out)

    # annotated atlas preview (2x, checkerboard for transparency)
    cell = 8
    bg = Image.new("RGBA", current.size, (30, 30, 36, 255))
    bp = bg.load()
    for y in range(0, current.height, cell):
        for x in range(0, current.width, cell):
            if ((x // cell) + (y // cell)) % 2 == 0:
                for yy in range(y, min(y + cell, current.height)):
                    for xx in range(x, min(x + cell, current.width)):
                        bp[xx, yy] = (48, 48, 56, 255)
    bg.alpha_composite(current)
    annotated = bg.resize((current.width * 2, current.height * 2), Image.NEAREST)
    ad = ImageDraw.Draw(annotated)
    for name, r in regions.items():
        ad.rectangle([r["x"] * 2, r["y"] * 2,
                      (r["x"] + r["w"]) * 2 - 1, (r["y"] + r["h"]) * 2 - 1],
                     outline=(245, 208, 78, 255))
        ad.text((r["x"] * 2 + 3, r["y"] * 2 + 2), name, fill=(245, 208, 78, 255), font=_label_font(11))
    out2 = PREVIEWS / "v12-gui-atlas-preview.png"
    annotated.save(out2)
    return out, out2


def build_create_gui_preview() -> Path:
    """V12 first-batch atlas (left) vs the calibrated atlas (right), 2x."""
    old_path = CALIBRATION_BACKUP_ROOT / "textures/gui/atlas.png"
    if not old_path.is_file():
        old_path = TEX_GUI / "atlas.png"
    old = Image.open(old_path).convert("RGBA")
    new = Image.open(TEX_GUI / "atlas.png").convert("RGBA")
    scale = 2
    pad = 12
    label_h = 22
    inside = old.width * scale
    sheet = Image.new("RGBA", (2 * inside + 3 * pad, inside + label_h + 2 * pad),
                      (36, 36, 42, 255))
    d = ImageDraw.Draw(sheet)
    font = _label_font(11)
    d.text((pad, 6), "V12 first batch atlas 256x256 (left) / Create-calibrated atlas (right)",
           fill=(232, 232, 240, 255), font=font)
    for col, image in enumerate((old, new)):
        big = image.resize((inside, inside), Image.NEAREST)
        sheet.alpha_composite(big, (pad + col * (inside + pad), pad + label_h))
    out = PREVIEWS / "v12-create-gui-before-after.png"
    sheet.save(out)
    return out


def _mean_lightness(paths) -> float:
    total = 0.0
    count = 0
    for path in paths:
        if not path.is_file():
            continue
        img = Image.open(path).convert("RGBA")
        for r, g, b, a in img.getdata():
            if a == 0:
                continue
            total += rgb_to_hsl((r, g, b))[2]
            count += 1
    return (total / count * 100.0) if count else 0.0


def calibration_stats() -> dict:
    """Measured evidence for the Create calibration pass (see report 4.1)."""
    anchors = STYLE["calibration"]["anchors"]
    dark_brass = tuple(anchors["brass_dark"])
    dark_grey = tuple(anchors["grey_dark"])
    before_paths = []
    after_paths = []
    shells = {}
    counts = {"brass_dark": 0, "grey_dark": 0}
    for name in SHELL_NAMES:
        before_path = CALIBRATION_BACKUP_ROOT / f"textures/block/{name}.png"
        after_path = TEX_BLOCK / f"{name}.png"
        before_paths.append(before_path)
        after_paths.append(after_path)
        shells[name] = {
            "before": round(_mean_lightness([before_path]), 2),
            "after": round(_mean_lightness([after_path]), 2),
        }
        if after_path.is_file():
            img = Image.open(after_path).convert("RGBA")
            for r, g, b, a in img.getdata():
                if a == 0:
                    continue
                if (r, g, b) == dark_brass:
                    counts["brass_dark"] += 1
                if (r, g, b) == dark_grey:
                    counts["grey_dark"] += 1
    return {
        "shell_lightness_before": round(_mean_lightness(before_paths), 2),
        "shell_lightness_after": round(_mean_lightness(after_paths), 2),
        "shells": shells,
        "anchor_pixels": counts,
    }


def build_calibration_palette_preview() -> Path:
    """Swatch comparison: V12 first batch vs Create-calibrated ramps."""
    names = ("andesite", "steel", "brass", "copper")
    sw, gap = 44, 6
    label_w = 118
    row_h = 30
    top = 34
    anchors = STYLE["calibration"]["anchors"]
    width = max(12 + label_w + 5 * (sw + gap) + 12,
                12 + 8 * (sw + gap) + 12)
    sheet = Image.new("RGBA", (width,
                               top + len(names) * 2 * row_h + 132),
                      (36, 36, 42, 255))
    d = ImageDraw.Draw(sheet)
    font = _label_font(10)
    d.text((10, 7), "Create calibration palette: first batch (top) / calibrated (bottom), hi->outline",
           fill=(232, 232, 240, 255), font=font)
    y = top
    for name in names:
        old = FIRST_BATCH_RAMPS[name]
        new = STYLE["ramp"][name]
        for label, values in (("first batch", old), ("Create calib", new)):
            d.text((10, y + 5), f"{name} {label}", fill=(220, 220, 228, 255), font=font)
            for idx, value in enumerate(values):
                x = 12 + label_w + idx * (sw + gap)
                d.rectangle([x, y, x + sw - 1, y + 19], fill=rgba(value))
            y += row_h
    d.text((10, y + 5), "Create measured anchors", fill=(245, 208, 78, 255), font=font)
    y += 26
    anchor_font = _label_font(9)
    for idx, key in enumerate(("brass_dark", "brass_base", "grey_dark", "basin_dark",
                               "glass_lit", "glass_base", "glass_shade", "glass_edge")):
        x = 12 + (idx % 4) * (sw + gap)
        yy = y + (idx // 4) * 40
        rgb = anchors[key]
        d.rectangle([x, yy, x + sw - 1, yy + 19], fill=(rgb[0], rgb[1], rgb[2], 255))
        d.text((x, yy + 22), key, fill=(220, 220, 228, 255), font=anchor_font)
    out = PREVIEWS / "v12-create-palette.png"
    sheet.save(out)
    return out
