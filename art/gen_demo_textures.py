"""Generate placeholder Minecraft textures with Pillow.

Run:  python gen_demo_textures.py

Outputs 16x16 PNGs into <project>/src/main/resources/assets/chemical/textures/...
plus 8x nearest-neighbour previews into <project>/art/previews/.
These are placeholder demos produced programmatically, not final art.
"""

from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
TEX = ROOT / "src" / "main" / "resources" / "assets" / "chemical" / "textures"
PREV = ROOT / "art" / "previews"
PREV.mkdir(parents=True, exist_ok=True)

GLASS = (207, 233, 245, 255)
GLASS_DARK = (120, 160, 180, 255)
OUTLINE = (34, 46, 56, 255)
LIQUID = (62, 165, 90, 255)
LIQUID_HI = (111, 224, 138, 255)
CORK = (138, 90, 43, 255)
METAL = (143, 154, 166, 255)
METAL_DARK = (74, 84, 94, 255)
METAL_HI = (194, 204, 214, 255)


def flask() -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)

    # bulb
    d.ellipse((1, 5, 14, 14), fill=GLASS, outline=OUTLINE)
    # neck
    d.rectangle((6, 2, 9, 6), fill=GLASS, outline=OUTLINE)
    d.line((6, 2, 6, 6), fill=OUTLINE)
    # liquid in the lower part of the bulb
    d.pieslice((2, 6, 13, 13), 0, 180, fill=LIQUID)
    d.pieslice((2, 7, 13, 13), 0, 180, fill=LIQUID)
    d.point((4, 9), fill=LIQUID_HI)
    d.point((5, 10), fill=LIQUID_HI)
    # cork
    d.rectangle((6, 0, 9, 2), fill=CORK, outline=OUTLINE)
    # glass highlight
    d.point((4, 6), fill=(255, 255, 255, 255))
    d.point((5, 5), fill=(255, 255, 255, 255))
    return img


def reactor() -> Image.Image:
    img = Image.new("RGBA", (16, 16), METAL)
    d = ImageDraw.Draw(img)
    d.rectangle((0, 0, 15, 15), outline=METAL_DARK)
    # casing shading
    d.line((1, 1, 14, 1), fill=METAL_HI)
    d.line((1, 14, 14, 14), fill=METAL_DARK)
    # glass viewport with liquid
    d.rectangle((4, 4, 11, 11), fill=GLASS, outline=OUTLINE)
    d.rectangle((5, 7, 10, 10), fill=LIQUID)
    d.point((6, 8), fill=LIQUID_HI)
    d.point((6, 5), fill=(255, 255, 255, 255))
    # rivets
    for x, y in ((1, 1), (14, 1), (1, 14), (14, 14)):
        d.point((x, y), fill=METAL_HI)
    return img


def ingot() -> Image.Image:
    img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    body = [(2, 9), (4, 6), (12, 6), (14, 9), (12, 12), (4, 12)]
    d.polygon(body, fill=LIQUID, outline=OUTLINE)
    d.line((4, 7, 12, 7), fill=LIQUID_HI)
    d.line((3, 9, 13, 9), fill=LIQUID_HI)
    return img


def preview(img: Image.Image, name: str) -> None:
    img.resize((img.width * 8, img.height * 8), Image.NEAREST).save(PREV / f"{name}_x8.png")


def main() -> None:
    items = {"chemical_flask": flask()}
    blocks = {"chemical_reactor": reactor()}
    items["toxic_ingot"] = ingot()

    for folder, mapping in ((TEX / "item", items), (TEX / "block", blocks)):
        folder.mkdir(parents=True, exist_ok=True)
        for name, image in mapping.items():
            image.save(folder / f"{name}.png")
            print("wrote", folder / f"{name}.png")
            preview(image, name)

    # contact sheet
    cells = [(n, i) for n, i in items.items()] + [(n, i) for n, i in blocks.items()]
    sheet = Image.new("RGBA", (3 * 140, 160), (24, 24, 28, 255))
    font = ImageFont.load_default()
    d = ImageDraw.Draw(sheet)
    for idx, (name, image) in enumerate(cells):
        x = idx * 140 + 8
        big = image.resize((128, 128), Image.NEAREST)
        sheet.alpha_composite(big, (x, 8))
        d.text((x, 140), name, fill=(230, 230, 230, 255), font=font)
    sheet.save(PREV / "contact_sheet.png")
    print("wrote", PREV / "contact_sheet.png")


if __name__ == "__main__":
    main()
