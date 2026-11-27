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


def vessel_models(aid: str, texture_ref: str) -> None:
    # 5 sizes: glass cuboid grows with capacity index
    sizes = [(6, 5), (8, 7), (10, 9), (12, 11), (14, 13)]
    blockstates = {"variants": {}}
    for i, (w, h) in enumerate(sizes, start=1):
        x0, z0 = 8 - w // 2, 8 - w // 2
        x1, z1 = 8 + w // 2, 8 + w // 2
        model = {
            "parent": "block/block",
            "textures": {
                "particle": "chemical:block/plinth",
                "plinth": "chemical:block/plinth",
                "glass": texture_ref,
            },
            "elements": [
                cube_element(1, 0, 1, 15, 3, 15, "plinth"),
                cube_element(x0, 3, z0, x1, 3 + h, z1, "glass"),
            ],
        }
        write_json(RES / "models" / "block" / f"{aid}_s{i}.json", model)
        blockstates["variants"][f"size={i}"] = {"model": f"chemical:block/{aid}_s{i}"}
    write_json(RES / "blockstates" / f"{aid}.json", blockstates)
    # item form shows the middle size
    write_json(RES / "models" / "item" / f"{aid}.json",
               {"parent": f"chemical:block/{aid}_s3"})


def machine_block(bid: str, top_texture: str) -> None:
    model = {
        "parent": "block/cube_bottom_top",
        "textures": {
            "top": top_texture,
            "side": "chemical:block/plinth",
            "bottom": "chemical:block/plinth",
        },
    }
    write_json(RES / "models" / "block" / f"{bid}.json", model)
    write_json(RES / "blockstates" / f"{bid}.json",
               {"variants": {"": {"model": f"chemical:block/{bid}"}}})
    write_json(RES / "models" / "item" / f"{bid}.json",
               {"parent": f"chemical:block/{bid}"})


def make_textures() -> None:
    d = RES / "textures" / "block"
    d.mkdir(parents=True, exist_ok=True)

    def save(img: Image.Image, name: str) -> None:
        img.save(d / name)

    # plinth: grey metal base
    p = Image.new("RGBA", (16, 16), (96, 104, 112, 255))
    dr = ImageDraw.Draw(p)
    dr.rectangle((0, 0, 15, 15), outline=(40, 44, 48, 255))
    dr.line((1, 1, 14, 1), fill=(150, 158, 166, 255))
    dr.line((1, 14, 14, 14), fill=(60, 66, 72, 255))
    for x in range(2, 15, 4):
        dr.point((x, 8), fill=(120, 128, 136, 255))
    save(p, "plinth.png")

    # mantle top: dark ring
    m = Image.new("RGBA", (16, 16), (52, 56, 62, 255))
    dm = ImageDraw.Draw(m)
    dm.rectangle((2, 2, 13, 13), fill=(24, 26, 30, 255), outline=(90, 96, 104, 255))
    dm.rectangle((5, 5, 10, 10), fill=(200, 120, 60, 255))
    save(m, "heating_mantle_top.png")

    # stirrer top: plate
    s = Image.new("RGBA", (16, 16), (220, 224, 228, 255))
    ds = ImageDraw.Draw(s)
    ds.rectangle((1, 1, 14, 14), fill=(170, 176, 182, 255), outline=(110, 116, 122, 255))
    ds.ellipse((6, 6, 9, 9), fill=(40, 44, 48, 255))
    save(s, "magnetic_stirrer_top.png")


def formula_block() -> None:
    tex = RES / "textures" / "block" / "formula_block.png"
    img = Image.new("RGBA", (16, 16), (40, 34, 58, 255))
    d = ImageDraw.Draw(img)
    d.rectangle((0, 0, 15, 15), outline=(18, 14, 28, 255))
    d.rectangle((2, 2, 13, 13), outline=(120, 96, 200, 255))
    d.text((4, 5), "H2O", fill=(200, 190, 255, 255))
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
    img = Image.new("RGBA", (176, 82), (30, 30, 38, 255))
    dr = ImageDraw.Draw(img)
    dr.rectangle((0, 0, 175, 81), outline=(90, 90, 110, 255))
    dr.rectangle((3, 3, 172, 78), outline=(50, 50, 62, 255))
    dr.rectangle((19, 29, 155, 45), fill=(14, 14, 18, 255), outline=(120, 96, 200, 255))
    img.save(d / "formula.png")


LANG_EXTRA = {
    "en_us": {
        "chemical.formula.title": "Formula Dispenser",
        "chemical.formula.hint": "Type a formula, e.g. H2O or C2H5OH",
        "chemical.msg.creative_only": "Creative mode only",
        "chemical.msg.bad_formula": "Could not understand that formula",
        "chemical.msg.gave_substance": "Gave you a bottle of %s (%s)",
        "chemical.msg.sealed": "Sealed",
        "chemical.msg.unsealed": "Unsealed",
        "chemical.msg.poured_in": "Poured in %.1f mL",
        "chemical.msg.scooped": "Scooped %.1f mL",
        "chemical.msg.no_transfer": "Nothing to transfer",
        "chemical.msg.measure": "Volume %.1f / %s mL, temperature %s C, %s",
        "item.chemical.formula_block": "Formula Dispenser",
    },
    "zh_cn": {
        "chemical.formula.title": "分子式生成器",
        "chemical.formula.hint": "输入分子式，如 H2O 或 C2H5OH",
        "chemical.msg.creative_only": "仅创造模式可用",
        "chemical.msg.bad_formula": "无法理解这个分子式",
        "chemical.msg.gave_substance": "给了你一瓶 %s（%s）",
        "chemical.msg.sealed": "已密封",
        "chemical.msg.unsealed": "已打开",
        "chemical.msg.poured_in": "倒入 %.1f mL",
        "chemical.msg.scooped": "取出 %.1f mL",
        "chemical.msg.no_transfer": "没有可转移的内容",
        "chemical.msg.measure": "体积 %.1f / %s mL，温度 %s °C，%s",
        "item.chemical.formula_block": "分子式生成器",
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


def main() -> None:
    apparatus = json.loads((ROOT / "src" / "main" / "resources" / "assets" / "chemical" / "apparatus" / "builtin.json").read_text(encoding="utf-8"))
    make_textures()
    n_vessel = n_machine = 0
    for a in apparatus:
        flags = a.get("flags", [])
        aid = a["id"]
        if "PLACEABLE" in flags:
            vessel_models(aid, f"chemical:item/{aid}")
            n_vessel += 1
        elif "MANTLE" in flags:
            machine_block(aid, "chemical:block/heating_mantle_top")
            n_machine += 1
        elif "STIRRER" in flags:
            machine_block(aid, "chemical:block/magnetic_stirrer_top")
            n_machine += 1
    formula_block()
    gui_texture()
    merge_lang()
    print(f"vessel blocks: {n_vessel}, machine blocks: {n_machine}")


if __name__ == "__main__":
    main()
