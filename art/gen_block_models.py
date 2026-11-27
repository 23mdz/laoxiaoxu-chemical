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


def fill_texture() -> None:
    """Plain white texture for tinted translucent fills (vertex colour tints it)."""
    d = RES / "textures" / "block"
    d.mkdir(parents=True, exist_ok=True)
    img = Image.new("RGBA", (16, 16), (255, 255, 255, 255))
    img.save(d / "fill.png")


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
    img = Image.new("RGBA", (176, 100), (30, 30, 38, 255))
    dr = ImageDraw.Draw(img)
    dr.rectangle((0, 0, 175, 99), outline=(90, 90, 110, 255))
    dr.rectangle((3, 3, 172, 96), outline=(50, 50, 62, 255))
    # formula input
    dr.rectangle((19, 29, 156, 47), fill=(14, 14, 18, 255), outline=(120, 96, 200, 255))
    # purity input
    dr.rectangle((19, 59, 67, 77), fill=(14, 14, 18, 255), outline=(120, 96, 200, 255))
    img.save(d / "formula.png")


LANG_EXTRA = {
    "en_us": {
        "chemical.formula.title": "Formula Dispenser",
        "chemical.formula.hint": "Type a formula, e.g. H2O or C2H5OH",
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
        "item.chemical.formula_block": "Formula Dispenser",
        "block.chemical.formula_block": "Formula Dispenser",
    },
    "zh_cn": {
        "chemical.formula.title": "分子式生成器",
        "chemical.formula.hint": "输入分子式，如 H2O 或 C2H5OH",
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


def pipe_model(aid: str) -> None:
    """Cross pipe with 6 stubs, one texture."""
    tex = f"chemical:item/{aid}"
    elements = [
        cube_element(5, 5, 5, 11, 11, 11, "pipe"),
        cube_element(6, 0, 6, 10, 5, 10, "pipe"),
        cube_element(6, 11, 6, 10, 16, 10, "pipe"),
        cube_element(6, 6, 0, 10, 10, 5, "pipe"),
        cube_element(6, 6, 11, 10, 10, 16, "pipe"),
        cube_element(0, 6, 6, 5, 10, 10, "pipe"),
        cube_element(11, 6, 6, 16, 10, 10, "pipe"),
    ]
    model = {"parent": "block/block", "textures": {"pipe": tex, "particle": tex}, "elements": elements}
    write_json(RES / "models" / "block" / f"{aid}.json", model)
    write_json(RES / "blockstates" / f"{aid}.json", {"variants": {"": {"model": f"chemical:block/{aid}"}}})
    write_json(RES / "models" / "item" / f"{aid}.json", {"parent": f"chemical:block/{aid}"})


def pump_models(aid: str) -> None:
    """Directional pump with extract/insert front textures."""
    extract = {
        "parent": "block/block",
        "textures": {
            "particle": "chemical:block/pump_body",
            "body": "chemical:block/pump_body",
            "nozzle": "chemical:block/pump_nozzle_extract",
        },
        "elements": [
            cube_element(3, 2, 3, 13, 14, 13, "body"),
            cube_element(6, 6, 0, 10, 10, 3, "nozzle"),
        ],
    }
    insert = {
        "parent": "block/block",
        "textures": {
            "particle": "chemical:block/pump_body",
            "body": "chemical:block/pump_body",
            "nozzle": "chemical:block/pump_nozzle_insert",
        },
        "elements": [
            cube_element(3, 2, 3, 13, 14, 13, "body"),
            cube_element(6, 6, 0, 10, 10, 3, "nozzle"),
        ],
    }
    write_json(RES / "models" / "block" / f"{aid}_extract.json", extract)
    write_json(RES / "models" / "block" / f"{aid}_insert.json", insert)

    variants = {}
    for mode in ("extract", "insert"):
        for facing, rot in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
            variants[f"facing={facing},extract={'true' if mode == 'extract' else 'false'}"] = {
                "model": f"chemical:block/{aid}_{mode}", "y": rot
            }
    write_json(RES / "blockstates" / f"{aid}.json", {"variants": variants})
    write_json(RES / "models" / "item" / f"{aid}.json", {"parent": f"chemical:block/{aid}_extract"})


def pump_textures() -> None:
    d = RES / "textures" / "block"
    body = Image.new("RGBA", (16, 16), (140, 146, 154, 255))
    dr = ImageDraw.Draw(body)
    dr.rectangle((0, 0, 15, 15), outline=(56, 60, 66, 255))
    dr.line((1, 1, 14, 1), fill=(190, 196, 204, 255))
    body.save(d / "pump_body.png")

    for name, color in (("extract", (60, 190, 120, 255)), ("insert", (80, 140, 220, 255))):
        nozzle = Image.new("RGBA", (16, 16), (86, 90, 98, 255))
        dn = ImageDraw.Draw(nozzle)
        dn.rectangle((4, 4, 11, 11), fill=(36, 40, 46, 255))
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
            vessel_models(aid, f"chemical:item/{aid}")
            n_vessel += 1
        elif "MANTLE" in flags:
            machine_block(aid, "chemical:block/heating_mantle_top")
            n_machine += 1
        elif "STIRRER" in flags:
            machine_block(aid, "chemical:block/magnetic_stirrer_top")
            n_machine += 1
        elif "PIPE" in flags:
            pipe_model(aid)
            n_pipe += 1
        elif "PUMP" in flags:
            pump_models(aid)
            n_pump += 1
    formula_block()
    fill_texture()
    gui_texture()
    merge_lang()
    print(f"vessel: {n_vessel}, device: {n_device}, machine: {n_machine}, pipe: {n_pipe}, pump: {n_pump}")


if __name__ == "__main__":
    main()
