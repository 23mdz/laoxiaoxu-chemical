"""Convert an SDXL PNG into a Minecraft-ready 16x16 texture.

Steps: remove the background by flood fill from the borders, keep only the
largest connected subject, crop, square-pad, downscale, quantize the palette,
and write an 8x preview for eyeballing.

Run:  python png_to_texture.py <in.png> <out.png> [--size 16] [--colors 16]
"""

from __future__ import annotations

import argparse
from collections import deque
from pathlib import Path

import numpy as np
from PIL import Image

PROJECT = Path(__file__).resolve().parents[1]
PREVIEWS = PROJECT / "art" / "previews"

WORK = 256  # resolution used for background segmentation


def flood_background(rgb: np.ndarray, tolerance: int = 38) -> np.ndarray:
    """True where a border-connected pixel resembles the corner colour."""
    h, w, _ = rgb.shape
    corners = np.array([rgb[0, 0], rgb[0, w - 1], rgb[h - 1, 0], rgb[h - 1, w - 1]], dtype=float)
    ref = np.median(corners, axis=0)
    similar = np.abs(rgb.astype(float) - ref).max(axis=2) < tolerance

    visited = np.zeros((h, w), dtype=bool)
    q: deque[tuple[int, int]] = deque()
    border = [(0, x) for x in range(w)] + [(h - 1, x) for x in range(w)]
    border += [(y, 0) for y in range(h)] + [(y, w - 1) for y in range(h)]
    for y, x in border:
        if similar[y, x] and not visited[y, x]:
            visited[y, x] = True
            q.append((y, x))

    while q:
        y, x = q.popleft()
        for dy, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            ny, nx = y + dy, x + dx
            if 0 <= ny < h and 0 <= nx < w and not visited[ny, nx] and similar[ny, nx]:
                visited[ny, nx] = True
                q.append((ny, nx))
    return visited


def largest_blob(foreground: np.ndarray) -> np.ndarray:
    """Mask of the biggest 4-connected foreground component."""
    h, w = foreground.shape
    seen = np.zeros((h, w), dtype=bool)
    best: list[tuple[int, int]] = []
    for sy in range(h):
        for sx in range(w):
            if not foreground[sy, sx] or seen[sy, sx]:
                continue
            comp: list[tuple[int, int]] = []
            q: deque[tuple[int, int]] = deque([(sy, sx)])
            seen[sy, sx] = True
            while q:
                y, x = q.popleft()
                comp.append((y, x))
                for dy, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                    ny, nx = y + dy, x + dx
                    if 0 <= ny < h and 0 <= nx < w and foreground[ny, nx] and not seen[ny, nx]:
                        seen[ny, nx] = True
                        q.append((ny, nx))
            if len(comp) > len(best):
                best = comp
    mask = np.zeros((h, w), dtype=bool)
    for y, x in best:
        mask[y, x] = True
    return mask


def convert(src: Path, dst: Path, size: int, colors: int) -> None:
    img = Image.open(src).convert("RGBA")
    scale = img.width / WORK
    small = img.resize((WORK, WORK), Image.LANCZOS)
    rgb = np.asarray(small.convert("RGB"))

    background = flood_background(rgb)
    blob = largest_blob(~background)

    # erode one pixel to kill the anti-aliased / key-coloured fringe
    if blob.any() and (~blob).any():
        eroded = (
            blob
            & np.roll(blob, 1, 0)
            & np.roll(blob, -1, 0)
            & np.roll(blob, 1, 1)
            & np.roll(blob, -1, 1)
        )
        if eroded.sum() > 200:
            blob = eroded
    ys, xs = np.nonzero(blob)
    if len(ys) == 0:
        raise SystemExit(f"no subject found in {src}")
    y0, y1, x0, x1 = ys.min(), ys.max(), xs.min(), xs.max()

    # back to original resolution, with a 1px margin
    box = (
        max(0, int(x0 * scale) - 2),
        max(0, int(y0 * scale) - 2),
        min(img.width, int((x1 + 1) * scale) + 2),
        min(img.height, int((y1 + 1) * scale) + 2),
    )
    subject = img.crop(box)

    mask_img = Image.fromarray((blob.astype(np.uint8) * 255), "L").resize(img.size, Image.NEAREST)
    subject.putalpha(mask_img.crop(box))

    arr = np.array(subject)
    arr[..., 3] = np.where(arr[..., 3] < 128, 0, 255)
    subject = Image.fromarray(arr, "RGBA")

    side = max(subject.size)
    canvas = Image.new("RGBA", (side, side), (0, 0, 0, 0))
    canvas.alpha_composite(subject, ((side - subject.width) // 2, (side - subject.height) // 2))

    tiny = np.asarray(canvas.resize((size, size), Image.BOX))
    opaque = tiny[..., 3] > 0
    rgb_only = Image.fromarray(
        np.where(opaque[..., None], tiny[..., :3], 0).astype(np.uint8), "RGB"
    )
    quant = np.asarray(rgb_only.quantize(colors=colors, method=Image.MEDIANCUT).convert("RGB"))

    out_arr = np.zeros((size, size, 4), dtype=np.uint8)
    out_arr[..., :3] = quant
    out_arr[..., 3] = np.where(opaque, 255, 0).astype(np.uint8)
    out_arr[~opaque] = 0
    out = Image.fromarray(out_arr, "RGBA")

    dst.parent.mkdir(parents=True, exist_ok=True)
    out.save(dst)

    PREVIEWS.mkdir(parents=True, exist_ok=True)
    preview = Image.new("RGBA", (size * 8, size * 8), (40, 40, 46, 255))
    preview.alpha_composite(out.resize((size * 8, size * 8), Image.NEAREST))
    preview_path = PREVIEWS / f"{dst.stem}_x8.png"
    preview.save(preview_path)
    print(f"wrote {dst} ({size}x{size}); preview {preview_path}")


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("src")
    ap.add_argument("dst")
    ap.add_argument("--size", type=int, default=16)
    ap.add_argument("--colors", type=int, default=16)
    a = ap.parse_args()
    convert(Path(a.src), Path(a.dst), a.size, a.colors)
