"""Generate the original P3.7 world-resource block and item textures.

Pure-procedural 16x16 RGBA images (no external art assets). The script is
deterministic: the same seed always produces the same pixels, so the shipped
PNGs can be regenerated and audited.

Usage: python tools/generate_p37_worldgen_assets.py
"""

from pathlib import Path
import random

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
BLOCKS = ROOT / "src/main/resources/assets/chemical/textures/block"
ITEMS = ROOT / "src/main/resources/assets/chemical/textures/item"


def clamp(value, low=0, high=255):
    return max(low, min(high, value))


def shade(color, delta, rng=None, spread=0):
    if spread:
        delta += rng.randint(-spread, spread)
    return tuple(clamp(channel + delta) for channel in color)


def noisy_field(seed, base, spread=10, dark_spread=8):
    rng = random.Random(seed)
    image = Image.new("RGBA", (16, 16))
    pixels = image.load()
    for y in range(16):
        for x in range(16):
            delta = rng.randint(-dark_spread, spread)
            pixels[x, y] = shade(base, delta) + (255,)
    return image


def scatter(image, seed, count, colors, size_range=(1, 2), cluster_chance=0.35):
    rng = random.Random(seed)
    draw = ImageDraw.Draw(image)
    for _ in range(count):
        x = rng.randint(1, 14)
        y = rng.randint(1, 14)
        size = rng.randint(*size_range)
        color = rng.choice(colors) + (255,)
        draw.rectangle([x, y, x + size - 1, y + size - 1], fill=color)
        if rng.random() < cluster_chance:
            dx = rng.choice((-1, 1))
            dy = rng.choice((-1, 1))
            draw.point((clamp(x + dx, 0, 15), clamp(y + dy, 0, 15)), fill=color)
    return image


def salt_crust(seed, base, colors):
    rng = random.Random(seed)
    image = noisy_field(seed + 1, base, spread=6, dark_spread=6)
    draw = ImageDraw.Draw(image)
    for _ in range(5):
        cx = rng.randint(3, 12)
        cy = rng.randint(3, 12)
        radius = rng.randint(2, 4)
        for dx in range(-radius, radius + 1):
            for dy in range(-radius, radius + 1):
                if dx * dx + dy * dy > radius * radius:
                    continue
                x, y = cx + dx, cy + dy
                if 0 <= x < 16 and 0 <= y < 16:
                    draw.point((x, y), fill=rng.choice(colors) + (255,))
    return image


def limestone_side(seed):
    image = noisy_field(seed, (196, 188, 166), spread=8, dark_spread=10)
    rng = random.Random(seed + 5)
    draw = ImageDraw.Draw(image)
    for y in (3, 4, 9, 10, 13):
        offset = rng.randint(0, 3)
        draw.line([(0, y), (15, y)], fill=shade((170, 160, 136), rng.randint(-6, 6)) + (255,))
        if rng.random() < 0.6:
            draw.line([(offset, y + 1), (15 - offset, y + 1)],
                      fill=shade((180, 171, 148), rng.randint(-5, 5)) + (255,))
    scatter(image, seed + 6, 6, [(208, 199, 176), (160, 148, 124)], size_range=(1, 1))
    return image


def limestone_top(seed):
    image = noisy_field(seed, (206, 198, 176), spread=7, dark_spread=8)
    rng = random.Random(seed + 7)
    draw = ImageDraw.Draw(image)
    for _ in range(3):
        cx, cy = rng.randint(3, 12), rng.randint(3, 12)
        radius = rng.randint(2, 3)
        draw.ellipse([cx - radius, cy - radius, cx + radius, cy + radius],
                     outline=shade((166, 154, 128), 0, rng, 6) + (255,))
        draw.point((cx, cy), fill=shade((150, 138, 112), 0, rng, 5) + (255,))
    scatter(image, seed + 8, 8, [(220, 211, 188), (184, 172, 146)], size_range=(1, 1))
    return image


def limestone_bottom(seed):
    image = noisy_field(seed, (178, 170, 148), spread=8, dark_spread=10)
    rng = random.Random(seed + 9)
    draw = ImageDraw.Draw(image)
    for x in range(2, 15, 4):
        draw.line([(x, 2), (x - 1, 13)], fill=shade((158, 148, 124), 0, rng, 6) + (255,))
    return image


def peat_side(seed):
    image = noisy_field(seed, (74, 54, 36), spread=10, dark_spread=12)
    rng = random.Random(seed + 11)
    draw = ImageDraw.Draw(image)
    for _ in range(12):
        x = rng.randint(0, 15)
        length = rng.randint(2, 5)
        y = rng.randint(0, 15 - length)
        color = rng.choice([(96, 72, 46), (58, 41, 26), (112, 86, 54)])
        draw.line([(x, y), (x + rng.choice((-1, 0, 1)), y + length)], fill=color + (255,))
    scatter(image, seed + 12, 6, [(126, 108, 62), (92, 120, 58)], size_range=(1, 1))
    return image


def peat_top(seed):
    image = noisy_field(seed + 13, (68, 56, 34), spread=9, dark_spread=10)
    rng = random.Random(seed + 14)
    draw = ImageDraw.Draw(image)
    for _ in range(6):
        cx, cy = rng.randint(2, 13), rng.randint(2, 13)
        radius = rng.randint(1, 3)
        draw.ellipse([cx - radius, cy - radius, cx + radius, cy + radius],
                     fill=rng.choice([(78, 98, 46), (58, 78, 34), (96, 116, 58)]) + (255,))
    scatter(image, seed + 15, 5, [(140, 120, 70), (108, 88, 50)], size_range=(1, 1))
    return image


def crystal_nub(seed, colors):
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    rng = random.Random(seed)
    draw = ImageDraw.Draw(image)
    draw.polygon([(7, 1), (13, 6), (9, 14), (3, 9)], fill=colors[0] + (255,))
    draw.line([(7, 1), (9, 14)], fill=colors[1] + (255,), width=1)
    draw.line([(3, 9), (13, 6)], fill=colors[1] + (255,), width=1)
    draw.point((7, 5), fill=colors[2] + (255,))
    for _ in range(4):
        x, y = rng.randint(4, 11), rng.randint(3, 12)
        draw.point((x, y), fill=colors[2] + (255,))
    return image


def item_crystals(seed):
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    rng = random.Random(seed)
    draw = ImageDraw.Draw(image)
    crystals = [
        ((3, 12), (4, 4), (7, 9), (6, 13)),
        ((6, 13), (8, 2), (11, 7), (10, 13)),
        ((10, 13), (11, 5), (14, 9), (13, 13)),
    ]
    for index, polygon in enumerate(crystals):
        fill = [(238, 230, 234), (226, 214, 222), (246, 240, 244)][index]
        draw.polygon(polygon, fill=fill + (255,))
        draw.line([polygon[0], polygon[3]], fill=(198, 184, 196, 255))
        draw.line([polygon[1], polygon[2]], fill=(255, 255, 255, 255))
    scatter(image, seed + 1, 4, [(255, 255, 255), (214, 200, 210)], size_range=(1, 1))
    return image


def item_powder(seed, base, highlight):
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    rng = random.Random(seed)
    draw = ImageDraw.Draw(image)
    draw.polygon([(2, 14), (5, 8), (9, 6), (13, 9), (14, 14)], fill=base + (255,))
    draw.polygon([(4, 14), (7, 9), (11, 8), (13, 12), (12, 14)], fill=shade(base, 10) + (255,))
    for _ in range(14):
        x, y = rng.randint(4, 12), rng.randint(8, 14)
        draw.point((x, y), fill=rng.choice([highlight, shade(base, 18)]) + (255,))
    draw.line([(5, 7), (9, 5)], fill=highlight + (255,))
    return image


def item_peat(seed):
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    rng = random.Random(seed)
    draw = ImageDraw.Draw(image)
    draw.polygon([(3, 13), (2, 7), (6, 3), (12, 4), (14, 9), (11, 14)], fill=(74, 53, 34, 255))
    draw.polygon([(5, 12), (4, 8), (7, 5), (11, 6), (12, 10), (9, 13)], fill=(92, 68, 44, 255))
    for _ in range(8):
        x, y = rng.randint(4, 12), rng.randint(6, 12)
        draw.point((x, y), fill=rng.choice([(56, 38, 24), (120, 96, 58), (84, 112, 52)]) + (255,))
    return image


def item_straw(seed):
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    rng = random.Random(seed)
    draw = ImageDraw.Draw(image)
    for index in range(3):
        base_x = 4 + index * 4
        draw.line([(base_x, 15), (base_x + 2, 2)], fill=(214, 180, 86, 255), width=1)
        draw.line([(base_x + 1, 15), (base_x + 3, 3)], fill=(190, 156, 68, 255), width=1)
    draw.rectangle([3, 8, 12, 10], fill=(160, 120, 52, 255))
    draw.line([(3, 9), (12, 9)], fill=(190, 152, 72, 255))
    for _ in range(6):
        x, y = rng.randint(3, 12), rng.randint(1, 14)
        draw.point((x, y), fill=(232, 204, 120, 255))
    return image


def item_biomass(seed):
    image = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    rng = random.Random(seed)
    draw = ImageDraw.Draw(image)
    draw.ellipse([2, 4, 14, 14], fill=(96, 116, 56, 255))
    draw.ellipse([4, 5, 12, 12], fill=(116, 136, 66, 255))
    for _ in range(10):
        x, y = rng.randint(4, 12), rng.randint(6, 12)
        draw.line([(x, y), (x + rng.choice((-2, 2)), y + rng.choice((-2, 2)))],
                  fill=rng.choice([(74, 94, 42), (146, 160, 82), (100, 84, 48)]) + (255,))
    for _ in range(4):
        draw.point((rng.randint(5, 11), rng.randint(3, 6)), fill=(168, 152, 96, 255))
    return image


def save(image, directory, name):
    directory.mkdir(parents=True, exist_ok=True)
    image.save(directory / name)
    print("wrote", (directory / name).relative_to(ROOT))


def main():
    stone = (112, 112, 112)
    save(scatter(noisy_field(101, stone, spread=9, dark_spread=12), 102, 8,
                 [(238, 234, 236), (226, 214, 220), (200, 192, 198)], size_range=(1, 2)),
         BLOCKS, "salt_ore_side.png")
    save(salt_crust(103, (98, 96, 98), [(238, 234, 236), (226, 214, 220), (246, 242, 244)]),
         BLOCKS, "salt_ore_top.png")
    save(noisy_field(104, (100, 100, 100), spread=8, dark_spread=12), BLOCKS,
         "salt_ore_bottom.png")
    save(crystal_nub(105, [(244, 238, 242), (214, 200, 210), (255, 255, 255)]), BLOCKS,
         "salt_ore_crystal.png")

    save(limestone_side(201), BLOCKS, "limestone_side.png")
    save(limestone_top(202), BLOCKS, "limestone_top.png")
    save(limestone_bottom(203), BLOCKS, "limestone_bottom.png")

    save(scatter(noisy_field(301, (96, 92, 88), spread=7, dark_spread=10), 302, 9,
                 [(238, 208, 40), (214, 180, 22), (246, 224, 96)], size_range=(1, 2)),
         BLOCKS, "sulfur_ore_side.png")
    save(salt_crust(303, (86, 82, 78), [(238, 208, 40), (214, 180, 22), (246, 224, 96)]),
         BLOCKS, "sulfur_ore_top.png")
    save(crystal_nub(304, [(244, 224, 72), (206, 170, 18), (255, 246, 160)]), BLOCKS,
         "sulfur_ore_crystal.png")

    save(peat_side(401), BLOCKS, "peat_side.png")
    save(peat_top(402), BLOCKS, "peat_top.png")

    save(item_crystals(501), ITEMS, "rock_salt.png")
    save(item_powder(502, (242, 242, 238), (255, 255, 255)), ITEMS, "salt.png")
    save(item_powder(503, (226, 190, 28), (252, 238, 130)), ITEMS, "sulfur.png")
    save(item_peat(504), ITEMS, "peat.png")
    save(item_straw(505), ITEMS, "straw.png")
    save(item_biomass(506), ITEMS, "biomass.png")


if __name__ == "__main__":
    main()
