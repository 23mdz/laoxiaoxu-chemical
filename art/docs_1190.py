"""Update IMPLEMENTATION.md and SCHEMA.md for stage 1a (runtime apparatus)."""

from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def apply(path: Path, pairs) -> None:
    t = path.read_text(encoding="utf-8")
    for old, new in pairs:
        if old not in t:
            print(f"MISSING in {path.name}: {old[:70]!r}")
            continue
        t = t.replace(old, new, 1)
    path.write_text(t, encoding="utf-8")


def main() -> None:
    p = ROOT / "docs" / "IMPLEMENTATION.md"
    apply(p, [
        ("> **文档版本**：对应模组 `1.18.0`", "> **文档版本**：对应模组 `1.19.0`"),
        ("| `port_type` | enum | — | 按 shape | `GROUND_JOINT\\|FLANGE\\|TUBE\\|THERMOMETER\\|NONE` | 颈口连接标准（1.18.0） |",
         "| `port_type` | enum | — | 按 shape | `GROUND_JOINT\\|FLANGE\\|TUBE\\|THERMOMETER\\|NONE` | 颈口连接标准（1.18.0） |\n"
         "| `behaviors` | string[] | — | `[]` | `heatable/condensable/separable/sealable/pumpable/stirrable/reactable` | 能力组件（1.19.0，legacy flags 自动派生） |"),
        ("重载：物质、反应、规则表（上述 3）、端口表；随后**重新应用**内容包清单。",
         "重载：物质、反应、规则表（上述 3）、端口表、**器材定义**；随后**重新应用**内容包清单。"),
        ("| `ReactionEngine`、`KineticSolver`、各 Registry 内部方法 | **内部** | 可读，不承诺稳定 |",
         "| `apparatus.ApparatusBehaviors`（组件注册表） | **稳定**（1.19.0 新增） | 能力组件扩展 |\n"
         "| `block.GenericApparatusBlock`、`item.GenericApparatusItem`、`ChemicalRegistries.apparatusStack` | **稳定**（1.19.0 新增） | 运行时器材 |\n"
         "| `ReactionEngine`、`KineticSolver`、各 Registry 内部方法 | **内部** | 可读，不承诺稳定 |"),
        ("当前总量：**265 项检查 + 27 条流程 + 17 项渲染**",
         "当前总量：**271 项检查 + 27 条流程 + 17 项渲染**"),
        ("**本架构新增的 21 项检查**：",
         "**本架构新增的 27 项检查**（阶段 1-4 共 21，运行时器材 6）："),
        ("| 内容包删除 | `content_pack.json` | 引用缺失→占位 | `audit content` |",
         "| 内容包删除 | `content_pack.json` | 引用缺失→占位 | `audit content` |\n"
         "| 运行时器材 | 数据包/配置新增 PLACEABLE 器材 | 无物品→用通用物品 | `give apparatus <id>` |"),
        ("| 内容物未知 id | 数据包引用了不存在的物质 / 内容包删除 | `/chemistry audit content` |",
         "| 内容物未知 id | 数据包引用了不存在的物质 / 内容包删除 | `/chemistry audit content` |\n"
         "| 未知器材 | 器材定义被删除，旧方块保留 id | 面板 `unknown apparatus` 警告；重建定义或清空方块 |"),
    ])

    # append 19.6 + stage row
    t = p.read_text(encoding="utf-8")
    if "### 19.6 运行时器材（1.19.0）" not in t:
        t = t.replace("### 19.5 本阶段自测增量（244 → 264）",
                      """### 19.5 本阶段自测增量（244 → 264）""")
        t = t.split("### 19.5 本阶段自测增量（244 → 264）")[0]
        t += """### 19.5 本阶段自测增量（244 → 271）

三容器链成网/拆管分裂、空网休眠、活跃 tick 预算、口径配对与 LEAK、接好后重新密封、
网络蒸馏收集/接收瓶溢出、独立 op:distill 仍可用、删除物质后查找/验证/旧存档 tick/reload 恢复、
20 网络/100 节点规模预算、运行时器材（通用物品/NBT id/放置/删除降级）。

### 19.6 运行时器材（1.19.0）

- **通用方块/物品**：`GenericApparatusBlock`（继承 `VesselBlock`，SIZE 1..5）+ `GenericApparatusItem`
  各注册一次（id `chemical:apparatus`）。placeable 器材若没有专属物品，`apparatusItem(id)` 回退到
  通用物品，`apparatusStack(id, cap)` 生成带 `apparatus` NBT 的堆叠。
- **放置流程**：`VesselBlock.setPlacedBy → VesselBlockEntity.loadFromItem`，优先读 `VesselItem` 的固定
  id，其次读通用物品的 `apparatus` NBT；`saveToItem` 总是写回 `apparatus`（旧物品忽略该键）。
- **能力组件**：`ApparatusBehaviors`（`heatable/condensable/separable/sealable/pumpable/stirrable/
  reactable`），来源 = JSON `behaviors` ∪ 旧 `flags` 派生；`/chemistry audit content` 报告未知组件。
  注意：当前反应/蒸馏仍按 flags 驱动，组件目前是**声明与校验层**（行为分发在阶段 3）。
- **reload**：`/chemistry reload` 现在也重载器材定义（`ApparatusRegistry.reload`）并刷新端口表；
  已放置方块保留 id，旧存档照常加载。
- **删除降级**：定义被删后 `getVesselType()` 返回 null（调用方均已判空），
  `getTypeOrPlaceholder()` 返回占位类型，面板显示 `unknown apparatus` 警告，tick 不崩。
- **获取**：`/chemistry give apparatus <id>`（玩家权限）；创造标签页在启动时列入运行时器材的容量档。
- **限制**：内置器材仍保留各自的方块/物品（模型/配方零变化）；通用方块使用烧杯轮廓；
  非 placeable 的运行时玻璃仪器（手持）暂无可动态生成的物品（阶段 1b 处理）。

"""
        print("appended 19.5/19.6")

    t = p.read_text(encoding="utf-8")
    t = t.replace("| 4 内容包 |", "| 1a 运行时器材 | `apparatus/ApparatusBehaviors`, `block/GenericApparatusBlock`, `item/GenericApparatusItem` | `ApparatusType.behaviors`, `ApparatusRegistry.reload`, `ChemicalRegistries`, `VesselBlockEntity`, `ChemicalMod`, `ChemicalCommands`, `ReferenceValidator`, `ReactorScreen`, `gen_block_models.py`, `data_gen.py` |\n| 4 内容包 |")
    p.write_text(t, encoding="utf-8")
    print("IMPLEMENTATION updated")

    # SCHEMA
    p = ROOT / "docs" / "SCHEMA.md"
    apply(p, [
        ("| `condensing_efficiency` | number | — | `1.0` | 0..1 | 蒸馏回收率（冷凝管/柱） |",
         "| `condensing_efficiency` | number | — | `1.0` | 0..1 | 蒸馏回收率（冷凝管/柱） |\n"
         "| `port_type` | enum | — | 按 shape | 磨口/法兰/管口/温度计口 | 颈口连接标准（1.18.0） |\n"
         "| `behaviors` | string[] | — | `[]` | 能力组件名 | `heatable/condensable/separable/sealable/pumpable/stirrable/reactable`（1.19.0；未声明的旧内容按 flags 派生） |"),
    ])
    p.write_text(p.read_text(encoding="utf-8"), encoding="utf-8")
    print("SCHEMA updated")


if __name__ == "__main__":
    main()
