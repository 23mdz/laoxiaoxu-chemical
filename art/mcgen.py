"""mcgen.py - Minecraft asset generator for the Chemical mod (but not mod-specific).

Two sources:
  proc  deterministic 16x16 vanilla-style pixel art (shape library)
  ai    local ComfyUI SDXL -> converted to 16/32 texture

Commands: build / ai / sheet / list / logo / apparatus.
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
import artlib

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
    """V12: HSL lift (hue kept) instead of mixing toward white."""
    return artlib.lighten(color, t)


def darken(color, t=0.25):
    """V12: HSL drop (hue kept) instead of mixing toward black."""
    return artlib.darken(color, t)


# Legacy drawing sentinel: shapes still paint this value, then
# ``artlib.restyle_item`` replaces every sentinel pixel with the same-hue dark
# outline of the item's material (ART-STYLE-GUIDE section 3.3). The committed
# output therefore never contains the old global (26, 30, 34) outline.
OUTLINE = tuple(artlib.STYLE["forbidden_outline"])


def rgba(color, alpha=255) -> tuple[int, int, int, int]:
    c = rgb(color) if isinstance(color, str) else color
    return (int(c[0]), int(c[1]), int(c[2]), alpha)


def blank(size: int) -> tuple[Image.Image, ImageDraw.ImageDraw]:
    img = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    return img, ImageDraw.Draw(img)


# ----------------------------------------------------------------- shapes ----
# Each shape receives (draw, size, spec) and paints one 16x16 (or NxN) texture.

def shape_bottle(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    glass = s.get("color", s.get("glass", "#cfe9f5"))
    liquid = s.get("base", "#3ea55a")
    cork = s.get("cork")
    level = s.get("liquid")
    if level is not None:
        level = float(level)

    k = size / 16.0

    def box(x0, y0, x1, y1):
        return [int(round(v * k)) for v in (x0, y0, x1, y1)]

    d.rectangle(box(6, 2, 9, 7), fill=rgba(glass), outline=rgba(OUTLINE))
    d.ellipse(box(1, 5, 14, 14), fill=rgba(glass), outline=rgba(OUTLINE))
    # liquid sits in the lower part of the bulb (only when requested)
    if level is not None:
        top = 6 + (1 - level) * 8
        d.pieslice(box(2, int(top), 13, 13), 0, 180, fill=rgba(liquid))
        d.pieslice(box(2, int(top) + 1, 13, 13), 0, 180, fill=rgba(liquid))
        d.line(box(2, int(top), 12, int(top)), fill=rgba(lighten(liquid, 0.35)))
    # cork + glass highlight
    if cork:
        d.rectangle(box(6, 0, 9, 2), fill=rgba(cork), outline=rgba(OUTLINE))
    d.point((int(4 * k), int(6 * k)), fill=(255, 255, 255, 255))
    d.point((int(5 * k), int(5 * k)), fill=(255, 255, 255, 255))


def shape_tube(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    glass = s.get("color", s.get("glass", "#cfe9f5"))
    liquid = s.get("base")
    k = size / 16.0

    def box(x0, y0, x1, y1):
        return [int(round(v * k)) for v in (x0, y0, x1, y1)]

    d.rectangle(box(6, 1, 9, 13), fill=rgba(glass), outline=rgba(OUTLINE))
    d.ellipse(box(6, 11, 9, 15), fill=rgba(glass), outline=rgba(OUTLINE))
    if liquid:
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


# ------------------------------------------------- apparatus shapes ----------
# Colour sources: entry "color" key (falls back to glass tint). Highlights and
# shades are derived automatically. Every shape paints on 16x16 integer coords
# scaled by k = size/16, so --size 32 works too.

GLASS = "#cfe9f5"
LIQUID = "#4a7fbe"
RUBBER = "#b04040"
CORK = "#8a5a2b"
STEEL = "#9aa3ad"


def cell(k):
    def box(x0, y0, x1, y1):
        return [int(round(v * k)) for v in (x0, y0, x1, y1)]

    def pt(x, y):
        return (int(round(x * k)), int(round(y * k)))

    return box, pt


def shape_beaker(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    liquid = s.get("base", LIQUID)
    k = size / 16.0
    box, pt = cell(k)
    d.polygon([pt(2, 4), pt(3, 3), pt(12, 3), pt(12, 14), pt(3, 14), pt(3, 5)],
              fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(4, 9, 11, 13), fill=rgba(liquid))
    d.line([pt(4, 6), pt(4, 13)], fill=rgba(lighten(color, 0.6)))
    for y in (7, 9, 11):
        d.line([pt(11, y), pt(12, y)], fill=rgba(OUTLINE))


def shape_beaker_tall(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    liquid = s.get("base", LIQUID)
    k = size / 16.0
    box, pt = cell(k)
    d.polygon([pt(2, 3), pt(3, 2), pt(11, 2), pt(11, 15), pt(3, 15), pt(3, 4)],
              fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(4, 8, 10, 14), fill=rgba(liquid))
    d.line([pt(4, 4), pt(4, 14)], fill=rgba(lighten(color, 0.6)))
    for y in (5, 8, 11):
        d.line([pt(10, y), pt(11, y)], fill=rgba(OUTLINE))


def shape_erlenmeyer(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    liquid = s.get("base", LIQUID)
    k = size / 16.0
    box, pt = cell(k)
    d.polygon([pt(4, 2), pt(11, 2), pt(13, 13), pt(2, 13)],
              fill=rgba(color), outline=rgba(OUTLINE))
    d.polygon([pt(4, 9), pt(11, 9), pt(12, 12), pt(3, 12)], fill=rgba(liquid))
    d.line([pt(5, 4), pt(6, 8)], fill=rgba(lighten(color, 0.6)))


def shape_round_flask(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(6, 1, 9, 8), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(1, 6, 14, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.point(pt(4, 9), fill=(255, 255, 255, 255))
    d.point(pt(5, 8), fill=(255, 255, 255, 255))


def shape_flat_flask(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(6, 2, 9, 7), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(2, 7, 13, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.line([pt(3, 9), pt(3, 14)], fill=rgba(lighten(color, 0.6)))


def shape_multi_flask(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(1, 5, 14, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(7, 0, 8, 6), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(3, 3, 4, 7), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(11, 3, 12, 7), fill=rgba(color), outline=rgba(OUTLINE))
    d.point(pt(4, 9), fill=(255, 255, 255, 255))


def shape_kjeldahl(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(7, 0, 8, 8), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(3, 4, 12, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.point(pt(5, 8), fill=(255, 255, 255, 255))


def shape_distill_flask(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(1, 6, 14, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(6, 1, 9, 7), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(9, 4, 15, 6), fill=rgba(color), outline=rgba(OUTLINE))
    d.point(pt(4, 9), fill=(255, 255, 255, 255))


def shape_pear_flask(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(7, 0, 8, 5), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(3, 3, 12, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.point(pt(5, 6), fill=(255, 255, 255, 255))


def shape_volumetric(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(3, 4, 12, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(7, 0, 8, 7), fill=rgba(color), outline=rgba(OUTLINE))
    d.line([pt(7, 3), pt(8, 3)], fill=rgba(OUTLINE))
    d.point(pt(5, 7), fill=(255, 255, 255, 255))


def shape_cylinder(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    liquid = s.get("base", LIQUID)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(4, 1, 11, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(5, 8, 10, 14), fill=rgba(liquid))
    for y in (3, 5, 7):
        d.line([pt(10, y), pt(11, y)], fill=rgba(OUTLINE))
    d.line([pt(5, 3), pt(5, 14)], fill=rgba(lighten(color, 0.6)))


def shape_cup(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    liquid = s.get("base", LIQUID)
    k = size / 16.0
    box, pt = cell(k)
    d.polygon([pt(2, 3), pt(3, 2), pt(12, 2), pt(12, 15), pt(3, 15), pt(3, 4)],
              fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(4, 7, 11, 14), fill=rgba(liquid))
    d.rectangle(box(12, 5, 14, 10), fill=rgba(color), outline=rgba(OUTLINE))


def shape_burette(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    accent = s.get("accent", "#3ea55a")
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(6, 0, 9, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(5, 10, 10, 12), fill=rgba(accent), outline=rgba(OUTLINE))
    d.rectangle(box(7, 12, 8, 15), fill=rgba(OUTLINE))
    for y in (2, 4, 6, 8):
        d.line([pt(6, y), pt(7, y)], fill=rgba(OUTLINE))


def shape_pipette(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(7, 0, 8, 4), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(6, 4, 9, 10), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(7, 10, 8, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.line([pt(6, 6), pt(9, 6)], fill=rgba(OUTLINE))


def shape_dropper(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(5, 0, 10, 3), fill=rgba(RUBBER), outline=rgba(OUTLINE))
    d.rectangle(box(7, 2, 8, 13), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(7, 13, 8, 15), fill=rgba(OUTLINE))


def shape_fine_bottle(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(6, 4, 9, 8), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(2, 7, 13, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.point(pt(5, 9), fill=(255, 255, 255, 255))


def shape_wide_bottle(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(5, 5, 10, 8), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(2, 8, 13, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.line([pt(3, 10), pt(3, 14)], fill=rgba(lighten(color, 0.6)))


def shape_brown_bottle(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", "#b98a5a")
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(6, 4, 9, 8), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(2, 7, 13, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.point(pt(5, 9), fill=rgba(lighten(color, 0.5)))


def shape_funnel(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.polygon([pt(3, 2), pt(12, 2), pt(8, 9), pt(7, 9)],
              fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(7, 9, 8, 15), fill=rgba(color), outline=rgba(OUTLINE))


def shape_sep_funnel(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    accent = s.get("accent", "#3ea55a")
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(3, 4, 12, 12), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(7, 1, 8, 5), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(7, 12, 8, 14), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(5, 10, 10, 12), fill=rgba(accent), outline=rgba(OUTLINE))
    d.point(pt(5, 6), fill=(255, 255, 255, 255))


def shape_lamp(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(4, 13, 11, 15), fill=rgba(STEEL), outline=rgba(OUTLINE))
    d.ellipse(box(3, 7, 12, 13), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(6, 4, 9, 7), fill=rgba(STEEL), outline=rgba(OUTLINE))
    d.rectangle(box(7, 2, 8, 5), fill=rgba("#c04040"))
    d.ellipse(box(5, 0, 10, 3), fill=rgba("#f0a030"), outline=rgba(OUTLINE))


def shape_condenser(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(2, 5, 13, 10), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(3, 6, 12, 9), fill=rgba(darken(color, 0.15)), outline=rgba(OUTLINE))
    d.rectangle(box(0, 6, 2, 9), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(13, 6, 15, 9), fill=rgba(color), outline=rgba(OUTLINE))


def shape_thermometer(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(7, 0, 8, 12), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(5, 11, 10, 15), fill=rgba("#c04040"), outline=rgba(OUTLINE))
    d.rectangle(box(7, 3, 8, 11), fill=rgba("#c04040"))
    for y in (2, 4, 6, 8):
        d.line([pt(8, y), pt(9, y)], fill=rgba(OUTLINE))


def shape_balance(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", STEEL)
    k = size / 16.0
    box, pt = cell(k)
    d.line([pt(2, 5), pt(13, 5)], fill=rgba(OUTLINE))
    d.rectangle(box(7, 5, 8, 12), fill=rgba(darken(color, 0.2)), outline=rgba(OUTLINE))
    d.rectangle(box(3, 12, 12, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.line([pt(2, 5), pt(2, 8)], fill=rgba(OUTLINE))
    d.line([pt(13, 5), pt(13, 8)], fill=rgba(OUTLINE))
    d.rectangle(box(0, 8, 4, 10), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(11, 8, 15, 10), fill=rgba(color), outline=rgba(OUTLINE))


def shape_mortar(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", "#e8e0d0")
    k = size / 16.0
    box, pt = cell(k)
    d.polygon([pt(2, 8), pt(13, 8), pt(11, 13), pt(4, 13)],
              fill=rgba(color), outline=rgba(OUTLINE))
    d.line([pt(6, 4), pt(10, 9)], fill=rgba(darken(color, 0.35)),
           width=max(1, int(round(2 * k))))


def shape_dish(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    accent = s.get("accent", "#3ea55a")
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(2, 2, 13, 13), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(4, 4, 11, 11), outline=rgba(OUTLINE))
    d.ellipse(box(6, 6, 9, 9), fill=rgba(accent))


def shape_watch_glass(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(3, 4, 12, 9), fill=rgba(color), outline=rgba(OUTLINE))
    d.arc(box(5, 5, 10, 8), 180, 360, fill=rgba(OUTLINE))


def shape_evap_dish(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", "#e8e0d0")
    liquid = s.get("base", LIQUID)
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(2, 6, 13, 14), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(4, 8, 11, 12), outline=rgba(OUTLINE))
    d.ellipse(box(5, 9, 10, 11), fill=rgba(liquid))


def shape_gas_bottle(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(3, 5, 12, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(4, 4, 11, 6), fill=rgba(lighten(color, 0.35)), outline=rgba(OUTLINE))
    d.line([pt(4, 8), pt(4, 14)], fill=rgba(lighten(color, 0.6)))


def shape_retort(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(2, 5, 9, 12), fill=rgba(color), outline=rgba(OUTLINE))
    d.polygon([pt(9, 5), pt(14, 1), pt(15, 2), pt(10, 7)],
              fill=rgba(color), outline=rgba(OUTLINE))


def shape_wash_bottle(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(4, 7, 11, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(4, 5, 11, 7), fill=rgba("#c04848"), outline=rgba(OUTLINE))
    d.polygon([pt(10, 5), pt(14, 2), pt(15, 3), pt(11, 6)],
              fill=rgba("#c04848"), outline=rgba(OUTLINE))


def shape_desiccator(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", "#e8e0d0")
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(3, 4, 12, 9), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(7, 2, 8, 4), fill=rgba(OUTLINE))
    d.polygon([pt(3, 9), pt(12, 9), pt(11, 15), pt(4, 15)],
              fill=rgba(darken(color, 0.12)), outline=rgba(OUTLINE))


def shape_dewar(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", STEEL)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(6, 2, 9, 5), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(3, 5, 12, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.line([pt(3, 8), pt(12, 8)], fill=rgba(OUTLINE))
    d.line([pt(4, 6), pt(4, 14)], fill=rgba(lighten(color, 0.5)))


def shape_stir_rod(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.polygon([pt(2, 13), pt(5, 2), pt(7, 2), pt(4, 13)],
              fill=rgba(color), outline=rgba(OUTLINE))


def shape_connector(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(1, 6, 12, 9), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(12, 5, 14, 10), fill=rgba(color), outline=rgba(OUTLINE))


def shape_stopper(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", CORK)
    k = size / 16.0
    box, pt = cell(k)
    d.polygon([pt(5, 2), pt(10, 2), pt(8, 8), pt(7, 8)],
              fill=rgba(color), outline=rgba(OUTLINE))


def shape_valve(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", STEEL)
    accent = s.get("accent", "#3ea55a")
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(1, 6, 14, 9), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(5, 3, 10, 12), fill=rgba(accent), outline=rgba(OUTLINE))
    d.line([pt(5, 7), pt(10, 7)], fill=rgba(OUTLINE))
    d.line([pt(7, 4), pt(7, 11)], fill=rgba(OUTLINE))


def shape_y_tube(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    w = max(1, int(round(2 * k)))
    d.line([pt(7, 9), pt(3, 2)], fill=rgba(color), width=w)
    d.line([pt(8, 9), pt(12, 2)], fill=rgba(color), width=w)
    d.rectangle(box(7, 8, 8, 15), fill=rgba(color), outline=rgba(OUTLINE))


def shape_t_tube(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(2, 5, 13, 8), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(7, 3, 8, 15), fill=rgba(color), outline=rgba(OUTLINE))


def shape_siphon(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(5, 0, 8, 10), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(9, 0, 12, 10), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(5, 8, 12, 11), fill=rgba(color), outline=rgba(OUTLINE))


def shape_heating_mantle(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", "#7a5a4a")
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(2, 6, 13, 8), fill=rgba(darken(color, 0.2)), outline=rgba(OUTLINE))
    d.polygon([pt(2, 8), pt(13, 8), pt(12, 14), pt(3, 14)],
              fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(5, 9, 10, 13), fill=rgba("#f09040"), outline=rgba(OUTLINE))


def shape_stirrer(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", STEEL)
    accent = s.get("accent", "#3ea55a")
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(3, 4, 12, 8), fill=rgba(darken(color, 0.3)), outline=rgba(OUTLINE))
    d.rectangle(box(2, 8, 13, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(5, 10, 10, 13), fill=rgba(accent), outline=rgba(OUTLINE))
    d.line([pt(3, 6), pt(12, 6)], fill=rgba(accent))


def shape_pump(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", STEEL)
    accent = s.get("accent", "#3ea55a")
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(3, 2, 12, 6), fill=rgba(darken(color, 0.25)), outline=rgba(OUTLINE))
    d.rectangle(box(3, 4, 12, 14), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(7, 0, 8, 3), fill=rgba(darken(color, 0.25)), outline=rgba(OUTLINE))
    d.rectangle(box(12, 6, 15, 8), fill=rgba(accent), outline=rgba(OUTLINE))


def shape_column(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    accent = s.get("accent", "#3ea55a")
    k = size / 16.0
    box, pt = cell(k)
    d.rectangle(box(6, 0, 9, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(5, 5, 10, 10), fill=rgba(color), outline=rgba(OUTLINE))
    d.line([pt(6, 7), pt(9, 7)], fill=rgba(accent))
    d.line([pt(6, 8), pt(9, 8)], fill=rgba(accent))


def shape_gasholder(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    color = s.get("color", GLASS)
    k = size / 16.0
    box, pt = cell(k)
    d.ellipse(box(4, 2, 11, 7), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(3, 6, 12, 12), fill=rgba(color), outline=rgba(OUTLINE))
    d.ellipse(box(4, 10, 11, 15), fill=rgba(color), outline=rgba(OUTLINE))
    d.rectangle(box(11, 7, 14, 9), fill=rgba(color), outline=rgba(OUTLINE))


def shape_strip(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    """Litmus paper strip: red end + blue end."""
    k = size / 16.0

    def box(x0, y0, x1, y1):
        return [int(round(v * k)) for v in (x0, y0, x1, y1)]

    d.rectangle(box(4, 2, 11, 13), fill=rgba("#f0e8e0"), outline=rgba(OUTLINE))
    d.rectangle(box(4, 2, 11, 6), fill=rgba("#d06060"), outline=rgba(OUTLINE))
    d.rectangle(box(4, 9, 11, 13), fill=rgba("#6080c8"), outline=rgba(OUTLINE))
    d.line(box(4, 7, 10, 7), fill=rgba(OUTLINE))


def shape_electrolysis_cell(d: ImageDraw.ImageDraw, size: int, s: dict) -> None:
    """Glass tank with two electrode plates and electrolyte."""
    color = s["color"]
    x0, y0, x1, y1 = 2, 2, size - 3, size - 3
    d.rectangle([x0, y0, x1, y1], fill=rgba(color, 70), outline=rgba(OUTLINE))
    wall = max(2, size // 10)
    d.rectangle([x0, y0, x0 + wall, y1], fill=rgba(darken(color, 0.25), 140), outline=rgba(OUTLINE))
    d.rectangle([x1 - wall, y0, x1, y1], fill=rgba(darken(color, 0.25), 140), outline=rgba(OUTLINE))
    # electrolyte
    surface = size // 2 + 1
    d.rectangle([x0 + wall + 1, surface, x1 - wall - 1, y1 - 1], fill=rgba(lighten(color, 0.35)))
    # graphite cathode and copper anode plates
    plate_w = max(2, size // 14)
    plate_h = max(4, surface - y0 - 1)
    d.rectangle([x0 + size // 3, y0 + 1, x0 + size // 3 + plate_w, y0 + 1 + plate_h], fill=rgba("#46464b"))
    d.rectangle([x1 - size // 3, y0 + 1, x1 - size // 3 + plate_w, y0 + 1 + plate_h], fill=rgba("#c67846"))
    # bubbles around the electrodes
    for (bx, by) in ((x0 + size // 3 + plate_w + 1, surface + 2),
                     (x0 + size // 3 + plate_w + 2, surface + 4),
                     (x1 - size // 3 - 1, surface + 2), (x1 - size // 3 - 2, surface + 4)):
        if x0 < bx < x1 and y0 < by < y1:
            d.point((bx, by), fill=rgba("#ffffff"))


SHAPES = {
    "bottle": shape_bottle,
    "tube": shape_tube,
    "ingot": shape_ingot,
    "dust": shape_dust,
    "crystal": shape_crystal,
    "machine": shape_machine,
    "pipe": shape_pipe,
    "strip": shape_strip,
    "beaker": shape_beaker,
    "beaker_tall": shape_beaker_tall,
    "erlenmeyer": shape_erlenmeyer,
    "round_flask": shape_round_flask,
    "flat_flask": shape_flat_flask,
    "multi_flask": shape_multi_flask,
    "kjeldahl": shape_kjeldahl,
    "distill_flask": shape_distill_flask,
    "pear_flask": shape_pear_flask,
    "volumetric": shape_volumetric,
    "cylinder": shape_cylinder,
    "cup": shape_cup,
    "burette": shape_burette,
    "pipette": shape_pipette,
    "dropper": shape_dropper,
    "fine_bottle": shape_fine_bottle,
    "wide_bottle": shape_wide_bottle,
    "brown_bottle": shape_brown_bottle,
    "funnel": shape_funnel,
    "sep_funnel": shape_sep_funnel,
    "lamp": shape_lamp,
    "condenser": shape_condenser,
    "thermometer": shape_thermometer,
    "balance": shape_balance,
    "mortar": shape_mortar,
    "dish": shape_dish,
    "watch_glass": shape_watch_glass,
    "evap_dish": shape_evap_dish,
    "gas_bottle": shape_gas_bottle,
    "electrolysis_cell": shape_electrolysis_cell,
    "retort": shape_retort,
    "wash_bottle": shape_wash_bottle,
    "desiccator": shape_desiccator,
    "dewar": shape_dewar,
    "stir_rod": shape_stir_rod,
    "connector": shape_connector,
    "stopper": shape_stopper,
    "valve": shape_valve,
    "y_tube": shape_y_tube,
    "t_tube": shape_t_tube,
    "siphon": shape_siphon,
    "heating_mantle": shape_heating_mantle,
    "stirrer": shape_stirrer,
    "pump": shape_pump,
    "column": shape_column,
    "gasholder": shape_gasholder,
}



def render_proc(spec: dict, size: int = 16) -> Image.Image:
    shape = spec.get("shape", "ingot")
    if shape not in SHAPES:
        raise SystemExit(f"unknown shape '{shape}' (have: {', '.join(SHAPES)})")
    img, d = blank(size)
    SHAPES[shape](d, size, spec)
    # V12 item rule: 1 px same-hue outline, shape untouched.
    img, _outline = artlib.restyle_item(img, spec)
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
        img.save(out, format="PNG", optimize=True)
        emit_item(ns, item, out)
        made.append(out)

    for block in spec.get("blocks", []):
        img = render_proc(block, args.size)
        out = ASSETS / ns / "textures" / "block" / f"{block['id']}.png"
        out.parent.mkdir(parents=True, exist_ok=True)
        img.save(out, format="PNG", optimize=True)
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


def apparatus_sheet(rows: list, out: Path) -> Path:
    """Preview grid for the apparatus subcommand."""
    cell, cols, pad, label_h = 64, 8, 12, 18
    n = len(rows)
    w = cols * (cell + pad) + pad
    h = ((n + cols - 1) // cols) * (cell + label_h) + pad
    sheet = Image.new("RGBA", (w, h), (36, 36, 42, 255))
    d = ImageDraw.Draw(sheet)
    font = ImageFont.truetype(str(CJK_FONT), 10) if CJK_FONT.exists() else ImageFont.load_default()

    for idx, (entry, path) in enumerate(rows):
        try:
            tex = Image.open(path).convert("RGBA")
        except OSError:
            continue
        big = tex.resize((cell, cell), Image.NEAREST)
        x = pad + (idx % cols) * (cell + pad)
        y = pad + (idx // cols) * (cell + label_h)
        sheet.alpha_composite(big, (x, y))
        label = entry.get("name_zh", entry["id"])
        d.text((x, y + cell + 2), label, fill=(230, 230, 230, 255), font=font)
    out.parent.mkdir(parents=True, exist_ok=True)
    sheet.save(out)
    return out


def cmd_apparatus(args) -> None:
    """Generate V12 item textures for every entry in apparatus/builtin.json.

    Existing item models are kept (they carry the block-model parents and the
    ``chemical:variant`` overrides); a model is only created when missing.
    """
    ns = "chemical"
    builtin = RES / "assets" / ns / "apparatus" / "builtin.json"
    data = json.loads(builtin.read_text(encoding="utf-8"))
    made = []
    for entry in data:
        img = render_proc(entry, 16)
        out = ASSETS / ns / "textures" / "item" / f"{entry['id']}.png"
        out.parent.mkdir(parents=True, exist_ok=True)
        img.save(out, format="PNG", optimize=True)
        model = ASSETS / ns / "models" / "item" / f"{entry['id']}.json"
        if not model.exists():
            write_json(model, {"parent": "item/generated",
                               "textures": {"layer0": f"{ns}:item/{entry['id']}"}})
        made.append((entry, out))
    sheet = apparatus_sheet(made, PREVIEWS / "apparatus_sheet.png")
    print(f"apparatus: {len(made)} textures -> {sheet}")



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
                     ("list", cmd_list), ("logo", cmd_logo), ("apparatus", cmd_apparatus)):
        p = sub.add_parser(name)
        p.add_argument("--spec", required=(name not in ("logo", "apparatus")))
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

