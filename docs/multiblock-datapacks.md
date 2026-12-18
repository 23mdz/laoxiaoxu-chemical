# 多方块数据包作者指南（V9-a.1，schema 1）

本文说明如何编写/覆盖 `chemical:multiblock_controller` 的结构图案（pattern），以及游戏内如何加载、诊断和验证它们。运行时权威是 `MultiblockPatternJson`，JSON Schema 在 `src/main/resources/schema/multiblock_pattern.schema.json`；`tools/audit_multiblocks.py` 在 `verify.ps1` 中做同一套静态校验。

## 1. 文件位置与 id

```
数据包/
  pack.mcmeta
  data/<namespace>/multiblocks/<path>.json
```

- 图案 id 必须等于资源路径：`<namespace>:<path>`。例如 `data/examplepack/multiblocks/small_reactor.json` 的 `id` 必须是 `examplepack:small_reactor`。
- 随模组内置的图案在 `data/chemical/multiblocks/`：`chemical:large_reactor`、`chemical:distillation_tower`。
- 加载时机：服务端资源重载（启动、原版 `/reload`）。`/chemical reload` **不会**重读图案。
- 同名资源路径由高优先级数据包覆盖（包括 `chemical` 命名空间的内置图案）。
- 失败策略：已有图案的新文件解析失败时，保留上一次成功定义并报告 `PATTERN_STALE` 警告；新文件首次失败被跳过并记录 `PATTERN_*` 错误；文件被删除后引用它的控制器在下一次校验转为 `BROKEN`（内容物保留，补回/恢复定义后可自动恢复）。
- 控制器方块固定为 `chemical:multiblock_controller`。`controller` 字段必须写这个 id；图案 id 的命名空间可以是任意值（例如 `examplepack:small_reactor`）。v1 不支持一个图案指向别的控制器方块。

## 2. 字段

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `schema` | 是 | 必须为 `1`。其他值被拒绝。 |
| `id` | 是 | `<namespace>:<path>`，必须与资源路径一致，≤128 字符。 |
| `controller` | 是 | 必须是 `chemical:multiblock_controller`。 |
| `base_kind` | 是 | `cstr_reactor`（基础容量 4,000 mL、基础 10 板）或 `distillation_column`（基础容量 6,000 mL、基础 10 板）。 |
| `maturity` | 是 | `EXPERIMENTAL` 或 `STABLE`。显示在菜单、命令和 JEI；`STABLE` 是验收承诺，不会改变解析。 |
| `bounds` | 是 | `{ "min": [x,y,z], "max": [x,y,z] }`；每轴跨度 ≤ 7，总格数 ≤ 343，必须包含 `(0,0,0)`。 |
| `layers` | 是 | 每个 y 一项 `{ "y": <int>, "rows": [ "...", ... ] }`；见 §3。 |
| `legend` | 是 | 符号到规则的映射（1–64 个单字符符号）；见 §4。 |
| `ports` | 是 | 1–6 个端口；见 §5。 |
| `scaling` | 否 | 容量/板数缩放；见 §6。 |

未知字段会被静态审计判为错误（schema 使用 `additionalProperties: false`）；运行时解析器只读取已知字段。

### 坐标约定

- 局部坐标原点 `(0,0,0)` 是控制器，`+Y` 向上，`+Z` 是控制器正面（`FACING` 指向），`+X` 是控制器左侧。
- 图案只按控制器 `FACING` 水平旋转四向，不做镜像、不上下翻转。端口 `face` 也是相对控制器的 `front/back/left/right/up/down`。

## 3. layers（层表）

- 每个 y 从 `bounds.min.y` 到 `bounds.max.y` 必须恰好出现一次。
- 每个 `rows` 数组按 `z = min.z .. max.z` 排列，行数必须等于 `max.z - min.z + 1`。
- 每行按 `x = min.x .. max.x` 排列，行宽必须等于 `max.x - min.x + 1`。
- 行内每个字符必须是 `legend` 中存在的符号。
- 必须恰好一个 `controller` 格，并且位于 `(0,0,0)`。

## 4. legend（图例）

每个图例项是单字符键，值只能是以下规则的组合（无未知字段）：

| 规则 | 例子 | 含义 |
| --- | --- | --- |
| 普通方块 | `"S": { "blocks": ["minecraft:iron_block", "chemical:polymer_insulation_block"] }` | 必须是列表中的一种方块；多个方块是“或”关系。 |
| 可选方块 | `"O": { "optional": true, "blocks": ["minecraft:iron_block"] }` | 空气可以通过；放了方块就必须在列表中。 |
| 空气 | `".": { "air": true }` | 必须是空气。 |
| 内部空间 | `"I": { "air": true, "interior": true }` | 必须是空气并计入 `per_interior` 容量缩放；不能与 `optional` 或 `blocks` 混用。 |
| 控制器 | `"C": { "controller": true }` | 必须是控制器方块；不能与其它规则混用；全图案恰好一格且在 `(0,0,0)`。 |

- `blocks` 中不能写 `minecraft:air`（空气/内部/可选规则已覆盖它）。
- `chemical:` 方块必须真实注册（`BLOCKS.register` 或 blockstate 文件）；否则静态审计报错。非 `chemical:` 方块必须安装在服务端/客户端；审计对不在白名单中的外部方块只给警告。
- 壳层方块不会放置、替换或掉落；它们只是被读取。壳层格上不能有方块实体（`SHELL_HAS_BLOCK_ENTITY`）。

## 5. ports（端口）

```json
"ports": [
  { "name": "feed", "face": "front", "type": "LIQUID", "direction": "IN" },
  { "name": "product", "face": "right", "type": "LIQUID", "direction": "OUT" }
]
```

- 1–6 个；`name` 匹配 `[a-z0-9_]{1,32}`，名字和面都不能重复。
- `face`：`front/back/left/right/up/down`（相对控制器）；`type` 目前只能是 `LIQUID`；`direction` 是 `IN` 或 `OUT`。
- 端口只位于控制器六个面。端口面相邻格必须是空气或可接管管网的方块（管、泵、容器、夹套、连续设备、已成型的控制器）；其它方块造成 `PORT_BLOCKED`。
- 端口仅在 `FORMED` 时对外开放；`IDLE`/`BROKEN`/`UNLOADED` 时 `getPorts()` 为空，`getNodeState()` 在 `BROKEN` 时输出 `INVALID` 触发网络告警。
- 过程单元通过语义端口名消费：`feed`、`product`（CSTR）；`feed`、`distillate`、`bottoms`（精馏塔，固定优先于 `up`/`down`）。

## 6. scaling（缩放）

```json
"scaling": {
  "capacity_ml": { "mode": "per_interior", "base": 4000, "value": 500, "min": 1, "max": 1000000 },
  "stage_count": { "mode": "per_shell_layer", "base": 8, "value": 2, "min": 10, "max": 40 }
}
```

- `capacity_ml`：
  - `{ "mode": "fixed", "value": 17500 }`：固定值，`1..1,000,000`，不能带 `base/min/max`。
  - `{ "mode": "per_interior", "value": 500, "base": 4000, "min": 1, "max": 1000000 }`：`clamp(base + value * interiorCount, min, max)`；`base` 默认按 `base_kind`（CSTR 4000 / 精馏塔 6000），`min/max` 默认 1 / 1,000,000。
- `stage_count`（只允许 `base_kind: "distillation_column"`）：
  - `{ "mode": "fixed", "value": 22 }`：固定 1..100。
  - `{ "mode": "per_shell_layer", "base": 8, "value": 2, "min": 10, "max": 40 }`：`clamp(base + value * shellLayerCount, min, max)`；`base` 默认 10，`shellLayerCount` 是含方块/可选方块格的 y 层数量；`min/max` 默认 1/100。
- 生效时机：只在“成型/恢复成型”时应用一次；之后玩家在过程菜单里的修改不会被覆盖。`BROKEN` 恢复或再次组装会重新应用当前图案的缩放。
- 容量绝不小于当前内容物体积：目标值更小时取 `ceil(contents)` 并记录 `CAPACITY_CLAMPED` 警告；主动拆解时仅在内容物放得下基础容量时回缩。超出新容量的内容不会被删掉。
- 示例：`chemical:large_reactor` 27 个内部格 × 500 + 4000 = **17,500 mL**；`chemical:distillation_tower` 5 个内部格 × 500 + 6000 = **8,500 mL**，7 个壳层 × 2 + 8 = **22 板**。

## 7. 最小完整示例

`data/examplepack/multiblocks/small_reactor.json`（3×3×2；14 个壳层格、1 个内部格、1 个控制器；容量 4000 + 100×1 = 4100 mL）：

```json
{
  "schema": 1,
  "id": "examplepack:small_reactor",
  "controller": "chemical:multiblock_controller",
  "base_kind": "cstr_reactor",
  "maturity": "EXPERIMENTAL",
  "bounds": { "min": [-1, 0, -1], "max": [1, 2, 0] },
  "layers": [
    { "y": 0, "rows": ["SSS", ".C."] },
    { "y": 1, "rows": ["SSS", "SIS"] },
    { "y": 2, "rows": ["SSS", "SSS"] }
  ],
  "legend": {
    "S": { "blocks": ["minecraft:iron_block"] },
    "I": { "air": true, "interior": true },
    ".": { "air": true },
    "C": { "controller": true }
  },
  "ports": [
    { "name": "feed", "face": "front", "type": "LIQUID", "direction": "IN" },
    { "name": "product", "face": "right", "type": "LIQUID", "direction": "OUT" }
  ],
  "scaling": {
    "capacity_ml": { "mode": "per_interior", "base": 4000, "value": 100 }
  }
}
```

说明：

- 第 0 层 `".C."` 位于 `z=0`，控制器在 `(0,0,0)`；`z=-1` 是后墙。正面 `z=+1` 在 bounds 外，需保持空气作为 `feed` 端口邻格；右侧端口邻格是 `(x=+1, y=0, z=0)` 的局部格，它在 `".C."` 里是空气。
- 控制器朝向决定旋转；上例按“正面朝北”搭即控制器 `facing=north`，局部 `+z` 对应世界 `-z`。

## 8. 控制器方块与资产

- 方块/物品：`chemical:multiblock_controller`；blockstate 有 `facing`（水平四向）与 `formed`（boolean）。`formed=true` 使用 `chemical:block/controller_active` 模型。
- 配方：`data/chemical/recipes/multiblock_controller.json`（铁锭/铜锭/玻璃/`chemical:controller`，不消耗 V18 产物）。
- 语言键（10 个随包语言都已覆盖；自定义图案名称可加在数据包的 `assets/<ns>/lang/*.json`，或使用 `en_us` 回退）：
  - 图案名：`chemical.multiblock.pattern.<pattern id>`（缺省显示图案 id）。
  - 菜单/按钮/状态：`chemical.multiblock.button.*`、`chemical.multiblock.state.*`、`chemical.multiblock.maturity.*`、`chemical.multiblock.ui.*`。
  - 诊断：`chemical.multiblock.diag.<CODE>`（见 §9）。

## 9. 诊断与排查

游戏内：

- `/chemical multiblock list`：已加载图案、revision、加载报告。
- `/chemical multiblock status [pos]` / `inspect [pos]` / `pos <pos>`：状态、图案、成熟度、板数、容量/内容物、诊断。
- `/chemical multiblock validate [pos]`：只读校验，不改状态。
- `/chemical multiblock assemble [pos]`：组装（无选择时自动匹配已加载图案）；`disassemble [pos]`：拆解（保留内容物）。
- 空手右击未成型/损坏控制器：打开 `MultiblockScreen`（组装/拆解/下一个图案/只读检查，状态/成熟度/端口/诊断/加载报告）；成型后空手右击：过程菜单；成型后潜行右击或配置手杖：`MultiblockScreen`。
- `/reload` 后控制器在下一 tick 比较 revision 自动复核；已成型结构不会被打断（除非新定义不再匹配）。

常见诊断码（全部有 `chemical.multiblock.diag.*` 文本）：

| 码 | 触发 |
| --- | --- |
| `PATTERN_SCHEMA_UNSUPPORTED` / `PATTERN_MALFORMED` | 版本/JSON 错误 |
| `PATTERN_ID_MISMATCH` | `id` 与资源路径不一致 |
| `PATTERN_BAD_CONTROLLER` / `PATTERN_UNSUPPORTED_BASE` / `PATTERN_BAD_MATURITY` | 字段取值错误 |
| `PATTERN_BAD_BOUNDS` / `PATTERN_BAD_LAYERS` / `PATTERN_BAD_LEGEND` / `PATTERN_CONTROLLER_CELL` / `PATTERN_BAD_PORT` / `PATTERN_BAD_SCALING` | 结构定义错误 |
| `PATTERN_UNKNOWN` | 图案未加载/选择失效 |
| `PATTERN_STALE` | 重载失败，保留上次成功定义 |
| `UNKNOWN_BLOCK` | 图案引用了未注册方块 |
| `MISSING_BLOCK` / `WRONG_BLOCK` / `UNEXPECTED_BLOCK` | 壳层/空气格不匹配（带世界坐标与期望/实际方块） |
| `PORT_BLOCKED` | 端口面被非管网方块挡住 |
| `SHELL_HAS_BLOCK_ENTITY` | 壳层格上有方块实体 |
| `MEMBERS_UNLOADED` | 成员区块未加载（不报错、不破坏，靠近后复核） |
| `STRUCTURE_BROKEN` | 已成型结构损坏；内容物保留、端口关闭 |
| `PORT_DIRECTION_MISMATCH` | 管网方向与端口 IN/OUT 冲突 |
| `CAPACITY_CLAMPED` | 目标容量小于内容物体积，按内容物保留容量 |
| `INVALID_FACING` | 控制器朝向不是水平四向 |
| `NOT_SERVER` | 在客户端触发了只读校验（正常不会出现） |

## 10. 提交前检查清单

1. `python tools/audit_multiblocks.py`（`verify.ps1` 也会跑；`RESULT: OK`）。
2. `python tools/test_audit_multiblocks.py`（审计回归，36 个用例）。
3. `GRADLE_OPTS=-Dnet.minecraftforge.gradle.check.certs=false gradlew test`（图案若随模组发布，JUnit 的 `MultiblockAssetsTest` / `MultiblockAuditTest` 会检查内置资产与语言键）。
4. 十种语言键补齐（`python tools/check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn`）；至少 `en_us` 与 `zh_cn` 要 100% 完整。
5. 实机：放壳 → 右键组装 → 拆一块壳 → 补回 → 保存退出重进 → 掉落控制器再放置 → `/reload` 覆盖并恢复。自动化覆盖见 `src/selftest/java/com/chemical/debug/MultiblockSelfTest.java`（`verify.ps1` 的 SELFTEST）。

## 11. v1 限制

- 只支持控制器六个面上的端口（≤6 个），端口类型只有 `LIQUID`；不支持在多块结构上另开端口舱口。
- 只有水平四向旋转，无镜像/上下翻转。
- 服务端数据包新增/覆盖的图案会出现在菜单和命令里（视图随控制器 update tag 同步），但 **JEI 图案页只读取客户端自己的资源**（模组 jar + 已启用的客户端资源包）。多人服务器想让 JEI 显示自定义图案，需要把它同时作为客户端资源包提供；该限制未做运行时验证。
- 成熟度 `STABLE` 目前只是展示与验收标记，不改变运行行为；内置示例保持 `EXPERIMENTAL`。
- 不支持结构打包物品、跨维度/移动结构（Create 等兼容不在 v1）。
