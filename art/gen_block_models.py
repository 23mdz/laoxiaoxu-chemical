"""Generates block models, blockstates and block textures for Chemical.

- PLACEABLE apparatus (vessel blocks): 5 sizes, glass cuboid scales with the
  capacity index so a 10 L vessel is visibly bigger than a 100 mL one.
- MANTLE / STIRRER machine blocks: cube_bottom_top on a plinth texture.

Run:  python art/gen_block_models.py
"""

import json
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "src" / "main" / "resources" / "assets" / "chemical"


def write_json(path: Path, data) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def cube_element(x0, y0, z0, x1, y1, z1, tex, uv_all=None):
    faces = {}
    for face in ("down", "up", "north", "south", "west", "east"):
        uv = uv_all if uv_all else [0, 0, 16, 16]
        faces[face] = {"uv": uv, "texture": f"#{tex}"}
    return {"from": [x0, y0, z0], "to": [x1, y1, z1], "faces": faces}


BRASS = "chemical:block/brass"
COPPER = "chemical:block/copper"
CASING = "chemical:block/andesite_casing"


# ---------------------------------------------------------------- silhouettes
# All glass bodies are built from stacked boxes; since the glass texture is
# transparent except its edges, the result reads as thin-walled glassware.

def _bulb(cx: int, cy0: int, cy1: int, radius: float, steps: int = 5, tex: str = "glass"):
    """Stacked boxes approximating a sphere / round flask body."""
    boxes = []
    for i in range(steps):
        y0 = cy0 + (cy1 - cy0) * i / steps
        y1 = cy0 + (cy1 - cy0) * (i + 1) / steps
        t = (i + 0.5) / steps * 2 - 1           # -1 .. 1 through the height
        w = radius * (1 - t * t) ** 0.5          # circle profile
        w = max(1.0, w)
        boxes.append((cx - w, round(y0), cx - w, cx + w, round(y1), cx + w, tex))
    return boxes


def _tube(cx: int, y0: int, y1: int, half: float = 1.0, tex: str = "glass"):
    return [(cx - half, y0, cx - half, cx + half, y1, cx + half, tex)]


def _joint(cx: int, y: int, half: float = 2.0):
    return [(cx - half, y, cx - half, cx + half, y + 1, cx + half, "brass")]


def _shape_boxes(shape: str):
    """Glass silhouette in a 16 px design space (y = 2 is the stand plate)."""
    if shape in ("tube", "graduated_tube", "stoppered_tube", "centrifuge_tube", "colorimetric_tube"):
        return _tube(8, 2, 13, 1.5) + _joint(8, 13, 2)
    if shape in ("cylinder", "burette", "pipette", "dropper"):
        boxes = _tube(8, 2, 15, 1.5)
        if shape in ("burette", "pipette", "dropper"):
            boxes += _joint(8, 6, 2.0)
        return boxes
    if shape in ("beaker", "beaker_tall", "cup"):
        top = 12 if shape == "beaker" else 15
        a, b = 3, 13
        return [
            (a, 2, a, b, 3, b, "glass"),
            (a, 2, a, b, top, a + 1, "glass"),
            (a, 2, b - 1, b, top, b, "glass"),
            (a, 2, a + 1, a + 1, top, b - 1, "glass"),
            (b - 1, 2, a + 1, b, top, b - 1, "glass"),
            (a, top, a, b, top + 1, b, "brass"),
        ]
    if shape in ("erlenmeyer", "iodine_flask"):
        return [
            (3, 2, 3, 13, 5, 13, "glass"),
            (4, 5, 4, 12, 8, 12, "glass"),
            (5, 8, 5, 11, 11, 11, "glass"),
        ] + _tube(8, 11, 15, 1.5) + _joint(8, 14, 2.0)
    if shape == "multi_flask":
        return _bulb(8, 2, 9, 5) + _tube(4, 9, 14, 1.5) + _tube(8, 9, 14, 1.5) + _tube(12, 9, 14, 1.5)
    if shape in ("round_flask", "pear_flask", "kjeldahl", "flat_flask"):
        boxes = _bulb(8, 2, 10, 5)
        neck_top = 15 if shape != "kjeldahl" else 16
        boxes += _tube(8, 10, neck_top - 1, 1.0)
        boxes += _joint(8, neck_top - 1, 2.0)
        return boxes
    if shape == "volumetric":
        return _bulb(8, 2, 8, 4) + _tube(8, 8, 15, 1.0) + _joint(8, 14, 2.0)
    if shape in ("distill_flask", "retort"):
        boxes = _bulb(8, 2, 10, 5)
        boxes += _tube(8, 10, 15, 1.0)          # neck
        boxes += _joint(8, 14, 2.0)
        boxes += [                              # side arm out and down
            (9, 8, 7, 15, 10, 9, "glass"),
            (13, 4, 7, 15, 8, 9, "glass"),
            (12, 4, 6, 16, 5, 10, "brass"),
        ]
        return boxes
    if shape in ("sep_funnel", "funnel"):
        if shape == "funnel":
            return [
                (7, 2, 7, 9, 6, 9, "glass"),
                (5, 6, 5, 11, 8, 11, "glass"),
                (3, 8, 3, 13, 10, 13, "glass"),
            ] + _joint(8, 10, 3.0)
        return _tube(8, 2, 6, 1.0) + _joint(8, 3, 2.0) + _bulb(8, 6, 15, 5)
    if shape in ("dish", "watch_glass", "evap_dish", "crystallizing_dish"):
        return [
            (2, 2, 2, 14, 3, 14, "glass"),
            (1, 3, 1, 15, 4, 15, "brass"),
        ]
    if shape == "mortar":
        return [(4, 2, 4, 12, 7, 12, "glass")] + _joint(8, 7, 4.0)
    if shape == "lamp":
        return [
            (3, 2, 3, 13, 4, 13, "casing"),
        ] + _bulb(8, 4, 9, 3) + _joint(8, 9, 2.0)
    if shape in ("dewar", "dewar_flask"):
        return _tube(8, 2, 14, 4.5) + _joint(8, 14, 3.0)
    if shape in ("desiccator", "vacuum_desiccator"):
        return [
            (3, 2, 3, 13, 10, 13, "glass"),
            (2, 10, 2, 14, 12, 14, "brass"),
            (7, 12, 7, 9, 14, 9, "brass"),
        ]
    if shape == "wash_bottle":
        return _tube(7, 2, 10, 4.0) + _tube(8, 10, 13, 1.5) + [
            (10, 9, 6, 14, 11, 9, "glass"),
            (13, 8, 6, 15, 9, 10, "brass"),
        ]
    if shape in ("gas_bottle", "gas_generator", "gas_wash_bottle", "gas_drying_bottle", "gasholder"):
        return _bulb(8, 2, 10, 4) + _tube(8, 10, 14, 1.5) + _joint(8, 14, 2.5)
    # generic bottle / storage bottle family
    return _bulb(8, 2, 9, 4) + _tube(8, 9, 14, 1.5) + _joint(8, 13, 2.5)


def vessel_models(aid: str, texture_ref: str, shape: str = "bottle") -> None:
    """Placeable vessel: small stand plate + shape-specific glass silhouette."""
    template = _shape_boxes(shape)
    blockstates = {"variants": {}}
    for size in range(1, 6):
        f = 0.62 + 0.095 * (size - 1)  # 0.62 .. 1.00
        elements = [
            cube_element(4, 0, 4, 12, 1, 12, "casing"),   # small cast stand
            cube_element(5, 1, 5, 11, 2, 11, "brass"),    # brass ring
        ]
        for (x0, y0, z0, x1, y1, z1, tex) in template:
            cx0 = 8 + (x0 - 8) * f
            cx1 = 8 + (x1 - 8) * f
            cz0 = 8 + (z0 - 8) * f
            cz1 = 8 + (z1 - 8) * f
            cy0 = 2 + (y0 - 2) * f
            cy1 = 2 + (y1 - 2) * f
            if abs(cx1 - cx0) < 1: cx1 = cx0 + 1
            if abs(cz1 - cz0) < 1: cz1 = cz0 + 1
            if abs(cy1 - cy0) < 1: cy1 = cy0 + 1
            elements.append(cube_element(round(cx0), round(cy0), round(cz0),
                                         round(cx1), round(cy1), round(cz1), tex))
        model = {
            "parent": "block/block",
            "textures": {
                "particle": CASING,
                "casing": CASING,
                "brass": BRASS,
                "glass": "chemical:block/glass",   # transparent thin glass
            },
            "elements": elements,
        }
        write_json(RES / "models" / "block" / f"{aid}_s{size}.json", model)
        blockstates["variants"][f"size={size}"] = {"model": f"chemical:block/{aid}_s{size}"}
    write_json(RES / "blockstates" / f"{aid}.json", blockstates)
    write_json(RES / "models" / "item" / f"{aid}.json", {"parent": f"chemical:block/{aid}_s3"})

def machine_block(bid: str, top_texture: str) -> None:
    model = {
        "parent": "block/cube_bottom_top",
        "textures": {
            "top": top_texture,
            "side": CASING,
            "bottom": CASING,
        },
    }
    write_json(RES / "models" / "block" / f"{bid}.json", model)
    write_json(RES / "blockstates" / f"{bid}.json",
               {"variants": {"": {"model": f"chemical:block/{bid}"}}})
    write_json(RES / "models" / "item" / f"{bid}.json",
               {"parent": f"chemical:block/{bid}"})


def pipe_model(aid: str) -> None:
    """Multipart copper pipe: thin core + small brass collars only at connections."""
    tex = {"particle": COPPER, "copper": COPPER, "brass": BRASS}
    # 3 px tube (6.5..9.5) instead of the previous 4 px slab
    core = {"parent": "block/block", "textures": tex,
            "elements": [cube_element(6.5, 6.5, 6.5, 9.5, 9.5, 9.5, "copper")]}
    write_json(RES / "models" / "block" / "pipe_core.json", core)

    # a 5 px collar that protrudes only 1 px, so joints read as couplings rather
    # than big blocks; the thin copper tube ends at the block boundary
    stubs = {
        "north": [cube_element(6.5, 6.5, 0, 9.5, 9.5, 6.5, "copper"), cube_element(5.5, 5.5, 0, 10.5, 10.5, 1, "brass")],
        "south": [cube_element(6.5, 6.5, 9.5, 9.5, 9.5, 16, "copper"), cube_element(5.5, 5.5, 15, 10.5, 10.5, 16, "brass")],
        "west": [cube_element(0, 6.5, 6.5, 6.5, 9.5, 9.5, "copper"), cube_element(0, 5.5, 5.5, 1, 10.5, 10.5, "brass")],
        "east": [cube_element(9.5, 6.5, 6.5, 16, 9.5, 9.5, "copper"), cube_element(15, 5.5, 5.5, 16, 10.5, 10.5, "brass")],
        "down": [cube_element(6.5, 0, 6.5, 9.5, 6.5, 9.5, "copper"), cube_element(5.5, 0, 5.5, 10.5, 1, 10.5, "brass")],
        "up": [cube_element(6.5, 9.5, 6.5, 9.5, 16, 9.5, "copper"), cube_element(5.5, 15, 5.5, 10.5, 16, 10.5, "brass")],
    }
    for name, elements in stubs.items():
        write_json(RES / "models" / "block" / f"pipe_stub_{name}.json",
                   {"parent": "block/block", "textures": tex, "elements": elements})

    multipart = [{"apply": {"model": "chemical:block/pipe_core"}}]
    for name in stubs:
        multipart.append({"when": {name: "true"}, "apply": {"model": f"chemical:block/pipe_stub_{name}"}})
    write_json(RES / "blockstates" / f"{aid}.json", {"multipart": multipart})

    # item form shows a full cross so it reads as a pipe in the inventory
    full = [cube_element(6.5, 6.5, 6.5, 9.5, 9.5, 9.5, "copper")] + [e for es in stubs.values() for e in es]
    write_json(RES / "models" / "item" / f"{aid}.json",
               {"parent": "block/block", "textures": tex, "elements": full})

def pump_models(aid: str) -> None:
    """Andesite casing body, brass front plate, copper nozzle, brass gauge."""
    for mode in ("extract", "insert"):
        model = {
            "parent": "block/block",
            "textures": {
                "particle": CASING,
                "casing": CASING,
                "brass": BRASS,
                "nozzle": f"chemical:block/pump_nozzle_{mode}",
            },
            "elements": [
                cube_element(2, 2, 2, 14, 14, 14, "casing"),
                # front nozzle (FACE-oriented): brass plate + mode-coloured tip
                cube_element(3, 3, 0, 13, 13, 2, "brass"),
                cube_element(6, 6, 0, 10, 10, 3, "nozzle"),
                # pipe sockets on every other casing face (pump_socket)
                cube_element(3, 3, 14, 13, 13, 16, "brass"),
                cube_element(0, 3, 3, 2, 13, 13, "brass"),
                cube_element(14, 3, 3, 16, 13, 13, "brass"),
                cube_element(3, 0, 3, 13, 2, 13, "brass"),
                cube_element(6, 14, 6, 10, 16, 10, "brass"),
            ],
        }
        write_json(RES / "models" / "block" / f"{aid}_{mode}.json", model)

    variants = {}
    for mode in ("extract", "insert"):
        for facing, rot in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
            variants[f"facing={facing},extract={'true' if mode == 'extract' else 'false'}"] = {
                "model": f"chemical:block/{aid}_{mode}", "y": rot
            }
    write_json(RES / "blockstates" / f"{aid}.json", {"variants": variants})
    write_json(RES / "models" / "item" / f"{aid}.json", {"parent": f"chemical:block/{aid}_extract"})


def make_textures() -> None:
    """Create-style palette: andesite casing, brass, copper."""
    d = RES / "textures" / "block"
    d.mkdir(parents=True, exist_ok=True)

    def save(img: Image.Image, name: str) -> None:
        img.save(d / name)

    # andesite casing: grey stone plate with a dark frame and corner rivets
    a = Image.new("RGBA", (16, 16), (138, 138, 138, 255))
    da = ImageDraw.Draw(a)
    da.rectangle((0, 0, 15, 15), outline=(58, 58, 58, 255))
    da.rectangle((1, 1, 14, 14), outline=(104, 104, 104, 255))
    for (x, y) in ((2, 2), (13, 2), (2, 13), (13, 13)):
        da.point((x, y), fill=(196, 196, 196, 255))
        da.point((x, y + 1), fill=(74, 74, 74, 255))
    for y in range(4, 13, 3):
        da.line((4, y, 11, y), fill=(120, 120, 120, 255))
    save(a, "andesite_casing.png")

    # brass: golden plate, darker frame, highlight on the upper edge
    b = Image.new("RGBA", (16, 16), (198, 158, 78, 255))
    db = ImageDraw.Draw(b)
    db.rectangle((0, 0, 15, 15), outline=(112, 84, 34, 255))
    db.line((1, 1, 14, 1), fill=(232, 200, 128, 255))
    db.line((1, 14, 14, 14), fill=(150, 112, 44, 255))
    for (x, y) in ((2, 2), (13, 2), (2, 13), (13, 13)):
        db.point((x, y), fill=(246, 222, 160, 255))
    save(b, "brass.png")

    # copper: orange-brown plate with a dull sheen
    c = Image.new("RGBA", (16, 16), (184, 115, 51, 255))
    dc = ImageDraw.Draw(c)
    dc.rectangle((0, 0, 15, 15), outline=(104, 60, 24, 255))
    dc.line((1, 1, 14, 1), fill=(216, 146, 78, 255))
    dc.line((1, 14, 14, 14), fill=(140, 82, 34, 255))
    for (x, y) in ((2, 2), (13, 2), (2, 13), (13, 13)):
        dc.point((x, y), fill=(228, 168, 104, 255))
    save(c, "copper.png")

    # heating mantle top: brass ring with a glowing coil
    m = Image.new("RGBA", (16, 16), (138, 138, 138, 255))
    dm = ImageDraw.Draw(m)
    dm.rectangle((0, 0, 15, 15), outline=(58, 58, 58, 255))
    dm.ellipse((2, 2, 13, 13), fill=(198, 158, 78, 255), outline=(112, 84, 34, 255))
    dm.ellipse((5, 5, 10, 10), fill=(226, 122, 52, 255))
    dm.point((7, 7), fill=(255, 196, 120, 255))
    save(m, "heating_mantle_top.png")

    # stirrer top: andesite casing with a steel plate and a dark boss
    s = Image.new("RGBA", (16, 16), (138, 138, 138, 255))
    ds = ImageDraw.Draw(s)
    ds.rectangle((0, 0, 15, 15), outline=(58, 58, 58, 255))
    ds.rectangle((2, 2, 13, 13), fill=(176, 180, 186, 255), outline=(96, 100, 106, 255))
    ds.ellipse((6, 6, 9, 9), fill=(40, 44, 48, 255))
    save(s, "magnetic_stirrer_top.png")

    # compressor top: brass plate with a pressure port
    comp = Image.new("RGBA", (16, 16), (176, 154, 106, 255))
    cd = ImageDraw.Draw(comp)
    cd.rectangle((2, 2, 13, 13), outline=(80, 64, 40, 255))
    cd.rectangle((5, 5, 10, 10), fill=(200, 178, 130, 255))
    cd.ellipse((6, 6, 9, 9), fill=(70, 55, 35, 255))
    save(comp, "compressor_top.png")

    # thin laboratory glass: transparent body, light rim + highlight (cutout layer)
    g = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
    dg = ImageDraw.Draw(g)
    dg.rectangle((0, 0, 15, 15), outline=(206, 232, 244, 210))
    dg.line((2, 2, 13, 2), fill=(255, 255, 255, 150))
    dg.line((2, 2, 2, 13), fill=(255, 255, 255, 110))
    dg.point((13, 13), fill=(255, 255, 255, 90))
    dg.line((4, 12, 8, 8), fill=(255, 255, 255, 60))
    save(g, "glass.png")


def fill_texture() -> None:
    """Plain white texture for tinted translucent fills (vertex colour tints it)."""
    d = RES / "textures" / "block"
    d.mkdir(parents=True, exist_ok=True)
    img = Image.new("RGBA", (16, 16), (255, 255, 255, 255))
    img.save(d / "fill.png")


def formula_block() -> None:
    """Brass bezel with a dark purple screen - Create-ish control panel."""
    tex = RES / "textures" / "block" / "formula_block.png"
    img = Image.new("RGBA", (16, 16), (198, 158, 78, 255))
    d = ImageDraw.Draw(img)
    d.rectangle((0, 0, 15, 15), outline=(112, 84, 34, 255))
    d.rectangle((2, 2, 13, 13), fill=(40, 34, 58, 255), outline=(84, 62, 26, 255))
    d.rectangle((3, 3, 12, 12), outline=(120, 96, 200, 255))
    d.text((4, 5), "H2O", fill=(206, 196, 255, 255))
    for (x, y) in ((1, 1), (14, 1), (1, 14), (14, 14)):
        d.point((x, y), fill=(246, 222, 160, 255))
    img.save(tex)

    model = {
        "parent": "block/cube_all",
        "textures": {"all": "chemical:block/formula_block"},
    }
    write_json(RES / "models" / "block" / "formula_block.json", model)
    write_json(RES / "blockstates" / "formula_block.json",
               {"variants": {"": {"model": "chemical:block/formula_block"}}})
    write_json(RES / "models" / "item" / "formula_block.json",
               {"parent": "chemical:block/formula_block"})


def gui_texture() -> None:
    d = RES / "textures" / "gui"
    d.mkdir(parents=True, exist_ok=True)
    img = Image.new("RGBA", (176, 100), (30, 30, 38, 255))
    dr = ImageDraw.Draw(img)
    dr.rectangle((0, 0, 175, 99), outline=(90, 90, 110, 255))
    dr.rectangle((3, 3, 172, 96), outline=(50, 50, 62, 255))
    # formula input
    dr.rectangle((19, 29, 156, 47), fill=(14, 14, 18, 255), outline=(120, 96, 200, 255))
    # purity input
    dr.rectangle((19, 59, 67, 77), fill=(14, 14, 18, 255), outline=(120, 96, 200, 255))
    img.save(d / "formula.png")

    # machine settings screen (176 x 120): panel + slider wells
    machine = Image.new("RGBA", (176, 120), (30, 30, 38, 255))
    md = ImageDraw.Draw(machine)
    md.rectangle((0, 0, 175, 119), outline=(90, 90, 110, 255))
    md.rectangle((3, 3, 172, 116), outline=(50, 50, 62, 255))
    md.rectangle((7, 30, 169, 53), fill=(14, 14, 18, 255), outline=(120, 96, 200, 255))
    md.rectangle((7, 60, 169, 83), fill=(14, 14, 18, 255), outline=(120, 96, 200, 255))
    machine.save(d / "machine.png")

    # reactor status screen (176 x 166)
    reactor = Image.new("RGBA", (176, 166), (30, 30, 38, 255))
    rd = ImageDraw.Draw(reactor)
    rd.rectangle((0, 0, 175, 165), outline=(90, 90, 110, 255))
    rd.rectangle((3, 3, 172, 162), outline=(50, 50, 62, 255))
    rd.rectangle((7, 70, 169, 90), fill=(14, 14, 18, 255), outline=(120, 96, 200, 255))
    reactor.save(d / "reactor.png")


LANG_EXTRA = {
    "en_us": {
        "chemical.formula.title": "Formula Dispenser",
        "chemical.formula.hint": "Formula or name, e.g. H2O or ethanol",
        "chemical.msg.guessed_substance": "Unknown name/formula - guessed the substance",
        "chemical.msg.dilution_heat": "Dilution heat released - vessel is now %s C",
        "chemical.msg.dilution_danger": "Wrong order! Never pour water into concentrated acid - it boils and splatters",
        "chemical.msg.endpoint": "Endpoint reached - the mixture is now %s",
        "chemical.msg.indicator_colour": "%s turns %s",
        "chemical.indicator.colorless": "colourless",
        "chemical.indicator.pink": "pink",
        "chemical.indicator.red": "red",
        "chemical.indicator.yellow": "yellow",
        "chemical.indicator.blue": "blue",
        "chemical.indicator.orange": "orange",
        "chemical.indicator.purple": "purple",
        "chemical.indicator.violet": "violet",
        "chemical.indicator.green": "green",
        "chemical.msg.burette_incompatible": "Wrong burette: glass stopcocks cannot hold alkali, rubber tubes cannot hold acid",
        "chemical.formula.formula_label": "Formula",
        "chemical.formula.purity_label": "Purity % (0-100)",
        "chemical.formula.purity_hint": "100",
        "chemical.msg.gave_purity": "Purity %s%%",
        "chemical.msg.creative_only": "Creative mode only",
        "chemical.msg.bad_formula": "Could not understand that formula",
        "chemical.msg.gave_substance": "Gave you a bottle of %s (%s)",
        "chemical.msg.sealed": "Sealed",
        "chemical.msg.unsealed": "Unsealed",
        "chemical.msg.poured_in": "Poured in %.1f mL",
        "chemical.msg.scooped": "Scooped %.1f mL",
        "chemical.msg.no_transfer": "Nothing to transfer (held %s mL, target free %s mL)",
        "chemical.msg.measure": "Volume %.1f / %s mL, temperature %s C, %s",
        "chemical.msg.pump_extract": "Pump mode: EXTRACT",
        "chemical.msg.pump_insert": "Pump mode: INSERT",
        "chemical.msg.attached": "Attached: %s",
        "chemical.msg.detached": "Removed: %s",
        "chemical.msg.no_port": "No free neck on this vessel",
        "chemical.msg.ports": "Attachments: %s / %s necks",
        "chemical.msg.indicator": "%s: %s",
        "chemical.ph.acid": "acidic (red)",
        "chemical.ph.base": "basic (blue)",
        "chemical.ph.neutral": "neutral",
        "chemical.ph.buffer": "neutralized mixture",
        "chemical.msg.lamp_on": "Alcohol lamp lit under the vessel",
        "chemical.msg.lamp_off": "Alcohol lamp put out",
        "chemical.tooltip.mass": "Total mass: %s g",
        "chemical.msg.titrate": "Added %s mL. Vessel is now %s",
        "chemical.msg.density": "Density of %s: %s g/mL",
        "chemical.msg.sugar": "Sugar concentration: %s g/L",
        "chemical.msg.no_liquid": "No liquid to measure",
        "chemical.msg.no_capacity": "This apparatus cannot hold chemicals",
        "chemical.msg.target_full": "Target container is full",
        "chemical.tooltip.concentration": "%s g/L, purity %s%%",
        "advancements.chemical.root.title": "Chemical",
        "advancements.chemical.root.description": "Laboratory glassware, chemistry and a lot of glass",
        "advancements.chemical.bottle.title": "First Bottle",
        "advancements.chemical.bottle.description": "Obtain a reagent bottle",
        "advancements.chemical.reaction.title": "It's Alive!",
        "advancements.chemical.reaction.description": "Run your first reaction in a vessel",
        "advancements.chemical.distill.title": "Pure Chemistry",
        "advancements.chemical.distill.description": "Set up a distillation",
        "advancements.chemical.gas.title": "Catch It!",
        "advancements.chemical.gas.description": "Collect a gas in a sealed bottle",
        "advancements.chemical.fuming.title": "Fuming Nitric Acid",
        "advancements.chemical.fuming.description": "Break the water azeotrope with concentrated sulfuric acid",
        "advancements.chemical.soap.title": "Saponification",
        "advancements.chemical.soap.description": "Boil fat with lye and make soap",
        "advancements.chemical.salicylic.title": "Kolbe-Schmitt",
        "advancements.chemical.salicylic.description": "Make salicylic acid from phenol",
        "advancements.chemical.fraction.title": "Fractional Distillation",
        "advancements.chemical.fraction.description": "Separate two liquids that boil close together",
        "item.chemical.formula_block": "Formula Dispenser",
        "block.chemical.formula_block": "Formula Dispenser",
    },
    "zh_cn": {
        "chemical.formula.title": "分子式生成器",
        "chemical.formula.hint": "分子式或名称，如 H2O、乙醇",
        "chemical.msg.guessed_substance": "未匹配到名称/分子式，已按分子式猜测",
        "chemical.msg.dilution_heat": "稀释放热，容器温度升到 %s °C",
        "chemical.msg.dilution_danger": "错误操作！不能把水倒进浓酸，会沸腾飞溅",
        "chemical.msg.endpoint": "已达终点：混合物现在呈%s",
        "chemical.msg.indicator_colour": "%s 变色：%s",
        "chemical.indicator.colorless": "无色",
        "chemical.indicator.pink": "粉红",
        "chemical.indicator.red": "红色",
        "chemical.indicator.yellow": "黄色",
        "chemical.indicator.blue": "蓝色",
        "chemical.indicator.orange": "橙色",
        "chemical.indicator.purple": "紫色",
        "chemical.indicator.violet": "紫罗兰色",
        "chemical.indicator.green": "绿色",
        "chemical.msg.burette_incompatible": "滴定管用错：酸式管不能装碱液，碱式管不能装酸液",
        "chemical.formula.formula_label": "分子式",
        "chemical.formula.purity_label": "纯度 %（0-100）",
        "chemical.formula.purity_hint": "100",
        "chemical.msg.gave_purity": "纯度 %s%%",
        "chemical.msg.creative_only": "仅创造模式可用",
        "chemical.msg.bad_formula": "无法理解这个分子式",
        "chemical.msg.gave_substance": "给了你一瓶 %s（%s）",
        "chemical.msg.sealed": "已密封",
        "chemical.msg.unsealed": "已打开",
        "chemical.msg.poured_in": "倒入 %.1f mL",
        "chemical.msg.scooped": "取出 %.1f mL",
        "chemical.msg.no_transfer": "没有可转移的内容（手中 %s mL，容器剩余 %s mL）",
        "chemical.msg.measure": "体积 %.1f / %s mL，温度 %s °C，%s",
        "chemical.msg.pump_extract": "泵模式：抽取",
        "chemical.msg.pump_insert": "泵模式：充入",
        "chemical.msg.attached": "已安装：%s",
        "chemical.msg.detached": "已取下：%s",
        "chemical.msg.no_port": "这个容器没有空闲的瓶口了",
        "chemical.msg.ports": "附件：%s / %s 个瓶口",
        "chemical.msg.indicator": "%s：%s",
        "chemical.ph.acid": "酸性（红色）",
        "chemical.ph.base": "碱性（蓝色）",
        "chemical.ph.neutral": "中性",
        "chemical.ph.buffer": "酸碱混合液",
        "chemical.msg.lamp_on": "酒精灯已点燃",
        "chemical.msg.lamp_off": "酒精灯已熄灭",
        "chemical.tooltip.mass": "总质量: %s g",
        "chemical.msg.titrate": "滴加 %s mL，容器现在是%s",
        "chemical.msg.density": "%s 的密度: %s g/mL",
        "chemical.msg.sugar": "糖浓度: %s g/L",
        "chemical.msg.no_liquid": "没有可测量的液体",
        "chemical.msg.no_capacity": "这个器材不能盛装化学品",
        "chemical.msg.target_full": "目标容器已满",
        "chemical.tooltip.concentration": "浓度 %s g/L，纯度 %s%%",
        "advancements.chemical.root.title": "化学",
        "advancements.chemical.root.description": "实验器材、化学反应，和数不清的玻璃",
        "advancements.chemical.bottle.title": "第一瓶试剂",
        "advancements.chemical.bottle.description": "获得一个试剂瓶",
        "advancements.chemical.reaction.title": "它活了！",
        "advancements.chemical.reaction.description": "在反应容器里完成第一次反应",
        "advancements.chemical.distill.title": "纯净化学",
        "advancements.chemical.distill.description": "搭起一套蒸馏装置",
        "advancements.chemical.gas.title": "抓住它！",
        "advancements.chemical.gas.description": "用密封瓶收集一种气体",
        "advancements.chemical.fuming.title": "发烟硝酸",
        "advancements.chemical.fuming.description": "用浓硫酸突破水的共沸限制",
        "advancements.chemical.soap.title": "皂化",
        "advancements.chemical.soap.description": "把油脂和碱一起煮，做出肥皂",
        "advancements.chemical.salicylic.title": "Kolbe-Schmitt 反应",
        "advancements.chemical.salicylic.description": "从苯酚制出水杨酸",
        "advancements.chemical.fraction.title": "分馏",
        "advancements.chemical.fraction.description": "把沸点相近的两种液体分开",
        "item.chemical.formula_block": "分子式生成器",
        "block.chemical.formula_block": "分子式生成器",
    },
}


def merge_lang() -> None:
    for lang, extra in LANG_EXTRA.items():
        p = RES / "lang" / f"{lang}.json"
        data = {}
        if p.exists():
            data = json.loads(p.read_text(encoding="utf-8"))
        data.update(extra)
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("lang merged with formula/msg keys")


def pump_textures() -> None:
    """Green/blue direction nozzles for the pump front plate."""
    d = RES / "textures" / "block"
    d.mkdir(parents=True, exist_ok=True)
    for name, color in (("extract", (72, 196, 128, 255)), ("insert", (88, 148, 224, 255))):
        nozzle = Image.new("RGBA", (16, 16), (198, 158, 78, 255))
        dn = ImageDraw.Draw(nozzle)
        dn.rectangle((0, 0, 15, 15), outline=(112, 84, 34, 255))
        dn.rectangle((4, 4, 11, 11), fill=(44, 36, 24, 255))
        dn.polygon([(7, 2), (9, 2), (11, 8), (7, 14), (5, 8)], fill=color)
        nozzle.save(d / f"pump_nozzle_{name}.png")

def main() -> None:
    apparatus = json.loads((ROOT / "src" / "main" / "resources" / "assets" / "chemical" / "apparatus" / "builtin.json").read_text(encoding="utf-8"))
    make_textures()
    pump_textures()
    n_vessel = n_machine = n_pipe = n_pump = n_device = 0
    for a in apparatus:
        flags = a.get("flags", [])
        aid = a["id"]
        if "PLACEABLE" in flags and a.get("capacity", 0) <= 0:
            # decorative device block: top face shows the item art
            machine_block(aid, f"chemical:item/{aid}")
            n_device += 1
        elif "PLACEABLE" in flags:
            vessel_models(aid, f"chemical:item/{aid}", a.get("shape", "bottle"))
            n_vessel += 1
        elif "MANTLE" in flags:
            machine_block(aid, "chemical:block/heating_mantle_top")
            n_machine += 1
        elif "STIRRER" in flags:
            machine_block(aid, "chemical:block/magnetic_stirrer_top")
            n_machine += 1
        elif "COMPRESSOR" in flags:
            machine_block(aid, "chemical:block/compressor_top")
            n_machine += 1
        elif "PIPE" in flags:
            pipe_model(aid)
            n_pipe += 1
        elif "PUMP" in flags:
            pump_models(aid)
            n_pump += 1
    # generic runtime apparatus block: neutral beaker silhouette, size variants
    vessel_models("apparatus", "chemical:item/beaker", "beaker")
    formula_block()
    fill_texture()
    gui_texture()
    merge_lang()
    print(f"vessel: {n_vessel}, device: {n_device}, machine: {n_machine}, pipe: {n_pipe}, pump: {n_pump}")


if __name__ == "__main__":
    main()
