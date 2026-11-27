"""Isometric preview renderer for a block texture (16x16).

Renders the texture as the top / left / right faces of an isometric cube with
per-face shading, so a block can be previewed before opening Blockbench.

Run:  python gen_iso_preview.py <texture.png> <out.png>
"""

import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageEnhance

FACE = 64              # pixels per face edge when flattened
W, H = 300, 260        # canvas
CX, CY = W // 2, 40

HW = FACE // 2         # half rhombus width
HH = FACE // 4         # quarter rhombus height
DEPTH = FACE           # vertical drop of the side faces


def tile_to_square(tex: Image.Image, side: int = FACE) -> Image.Image:
    """Upscale (nearest) so one texture covers one face edge, like a single block."""
    return tex.resize((side, side), Image.NEAREST)


def face_transform(canvas_img: Image.Image, tex: Image.Image, p0, e1, e2, factor: float) -> Image.Image:
    """Map the square texture onto parallelogram p0 + u*e1 + v*e2 with shading."""
    m = np.array([[e1[0], e2[0]], [e1[1], e2[1]]], dtype=float) / FACE
    inv = np.linalg.inv(m)
    t = np.array(p0, dtype=float)
    a, b = inv[0]
    d, e = inv[1]
    c = -(a * t[0] + b * t[1])
    f = -(d * t[0] + e * t[1])
    shaded = ImageEnhance.Brightness(tex).enhance(factor)
    warped = shaded.transform(canvas_img.size, Image.AFFINE, (a, b, c, d, e, f), Image.NEAREST)
    return warped


def render(texture: str, out: str) -> None:
    tex = tile_to_square(Image.open(texture).convert("RGBA"))
    canvas = Image.new("RGBA", (W, H), (0, 0, 0, 0))

    top_p0 = (CX, CY)
    left_p0 = (CX - HW, CY + HH)
    right_p0 = (CX, CY + 2 * HH)

    faces = [
        # (origin, u-direction, v-direction, brightness)
        (top_p0, (HW, HH), (-HW, HH), 1.00),     # top
        (left_p0, (HW, HH), (0, DEPTH), 0.72),   # front-left
        (right_p0, (HW, -HH), (0, DEPTH), 0.52), # front-right
    ]
    for p0, e1, e2, factor in faces:
        canvas.alpha_composite(face_transform(canvas, tex, p0, e1, e2, factor))

    Path(out).parent.mkdir(parents=True, exist_ok=True)
    canvas.save(out)
    print("wrote", out, canvas.size)


if __name__ == "__main__":
    if len(sys.argv) < 3:
        raise SystemExit(__doc__)
    render(sys.argv[1], sys.argv[2])
