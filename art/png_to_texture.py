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


def convert(src: Path, dst: Path, size: int, colors: int, grid: bool = True) -> None:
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
    # despill: kill saturated magenta left over from the chroma-key prompt
    rgb = arr[..., :3].astype(int)
    magenta = (rgb[..., 0] > 120) & (rgb[..., 2] > 120) & (
        rgb[..., 1] < np.minimum(rgb[..., 0], rgb[..., 2]) - 40
    )
    arr[..., 3][magenta] = 0
    arr[..., 3] = np.where(arr[..., 3] < 128, 0, 255)
    subject = Image.fromarray(arr, "RGBA")

    side = max(subject.size)
    canvas = Image.new("RGBA", (side, side), (0, 0, 0, 0))
    canvas.alpha_composite(subject, ((side - subject.width) // 2, (side - subject.height) // 2))

    tiny = canvas.resize((size, size), Image.BOX)
    if grid:
        # sample one colour per logical pixel cell (medians), keeping edges crisp
        arr_c = np.asarray(canvas)
        h_c, w_c, _ = arr_c.shape
        cell_h, cell_w = h_c / size, w_c / size
        sampled = np.zeros((size, size, 4), dtype=np.uint8)
        for gy in range(size):
            for gx in range(size):
                y0 = int(gy * cell_h + cell_h * 0.25)
                y1 = int((gy + 1) * cell_h - cell_h * 0.25)
                x0 = int(gx * cell_w + cell_w * 0.25)
                x1 = int((gx + 1) * cell_w - cell_w * 0.25)
                block = arr_c[y0:y1, x0:x1]
                if block.size == 0:
                    continue
                coverage = (block[..., 3] > 127).mean()
                if coverage < 0.5:
                    continue
                rgb_med = np.median(block[..., :3][block[..., 3] > 127], axis=0)
                sampled[gy, gx] = (*rgb_med.astype(np.uint8), 255)
        tiny = sampled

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
    ap.add_argument("--no-grid", action="store_true", help="plain BOX downscale instead of per-cell medians")
    a = ap.parse_args()
    convert(Path(a.src), Path(a.dst), a.size, a.colors, grid=not a.no_grid)
