#!/usr/bin/env python3
"""Generate the V11.1 transparent pipe wall texture.

16 x 16 RGBA, deterministic (no random), rendered with Pillow:

  * 1 px copper / brass border around the tile (the pipe wall's metal rim)
  * fully transparent centre so the in-pipe liquid column shows through
  * a small diagonal white highlight in the upper-left glass area

Run from the repository root:

    python art/gen_pipe_glass.py

The output is dropped into the mod assets; rerunning overwrites the same file.
"""

from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "src" / "main" / "resources" / "assets" / "chemical" / "textures" / "block" / "pipe_glass.png"

SIZE = 16

# saturated copper / brass palette (opaque rim)
COPPER = (184, 115, 51, 255)
COPPER_HI = (232, 177, 105, 255)
COPPER_LO = (110, 66, 28, 255)
BRASS = (201, 162, 39, 255)

# semi-transparent glass glints, kept inside the transparent centre
GLINT = (255, 255, 255, 110)
GLINT_SOFT = (230, 245, 255, 55)


def build() -> Image.Image:
    img = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 0))
    px = img.load()

    # 1 px rim: top/left catch the light, bottom/right fall into shade.
    for i in range(SIZE):
        px[i, 0] = COPPER_HI if i not in (0, SIZE - 1) else BRASS
        px[i, SIZE - 1] = COPPER_LO
        px[0, i] = COPPER if i not in (0, SIZE - 1) else BRASS
        px[SIZE - 1, i] = COPPER_LO

    # brass rivets in the four corners
    for x, y in ((0, 0), (SIZE - 1, 0), (0, SIZE - 1), (SIZE - 1, SIZE - 1)):
        px[x, y] = BRASS

    # diagonal highlight just inside the upper-left rim (3 px streak + 2 px sheen)
    for step in range(3):
        px[2 + step, 2 + step] = GLINT if step == 0 else (255, 255, 255, 90 - 20 * step)
    px[2, 3] = GLINT_SOFT
    px[3, 2] = GLINT_SOFT

    return img


def main() -> None:
    img = build()
    OUT.parent.mkdir(parents=True, exist_ok=True)
    img.save(OUT, format="PNG", optimize=True)
    # self-check: 16x16, fully transparent centre, opaque rim, partial glint
    centre = img.getpixel((SIZE // 2, SIZE // 2))
    rim = img.getpixel((0, SIZE // 2))
    glint = img.getpixel((2, 2))
    assert centre[3] == 0, f"centre must be transparent, got {centre}"
    assert rim[3] == 255, f"rim must be opaque, got {rim}"
    assert 0 < glint[3] < 255, f"highlight must be semi-transparent, got {glint}"
    print(f"wrote {OUT.relative_to(ROOT)} ({img.size[0]}x{img.size[1]} RGBA)")


if __name__ == "__main__":
    main()
