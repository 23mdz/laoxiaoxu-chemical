# 化学（Chemistry）模组 —— 实现细节与设计接口

> **文档版本**：对应模组 `1.17.0`（Forge `1.20.1-47.4.28`，Java 17，纯 Forge，无 Create / JEI 硬依赖）。
> **读者**：想读懂实现、二次开发、编写数据包、或从其他模组对接本模组的开发者。
> **非目标**：本文件不重复逐行源码注释，不做量子化学/CFD 说明，不承诺任何未经代码验证的行为。

---

## 目录

1. [术语与单位](#1-术语与单位)
2. [快速开始](#2-快速开始)
3. [架构总览与数据流](#3-架构总览与数据流)
4. [内容包与可删除性](#4-内容包与可删除性)
5. [注册表与加载生命周期](#5-注册表与加载生命周期)
6. [核心数据模型 Schema](#6-核心数据模型-schema)
7. [反应引擎](#7-反应引擎)
8. [容器与能力](#8-容器与能力)
9. [器材 / 方块 / 附件 / 管道](#9-器材--方块--附件--管道)
10. [交互 / UI / 网络 / 命令](#10-交互--ui--网络--命令)
11. [API 与扩展点](#11-api-与扩展点)
12. [第三方内容包开发步骤](#12-第三方内容包开发步骤)
13. [测试与验收矩阵](#13-测试与验收矩阵)
14. [性能预算与基准](#14-性能预算与基准)
15. [故障排查与日志](#15-故障排查与日志)
16. [版本迁移与兼容](#16-版本迁移与兼容)
17. [文档索引与速查](#17-文档索引与速查)
18. [游戏内功能速览（含前置/失败/诊断）](#18-游戏内功能速览)

---

## 1. 术语与单位

| 术语 | 含义 |
| --- | --- |
| 物质 Substance | 一种化学物质（id 唯一），见 §6.1 |
| 反应 Reaction | 一条反应规则或单元操作，见 §6.3 |
| 器材 Apparatus | 一块可放置/可挂接的玻璃仪器或机器，见 §6.2 |
| 容器 Vessel | 一个装有 `SimpleChemicalContainer` 的方块实体 |
| 内容包 Content Pack | `data/chemical/**` 或 `config/chemical/**` 下的一组 JSON（目录式，无独立清单文件） |
| 纯度 purity | 化验值 0..1 |
| 溶解态 dissolved | 热溶液中已溶解的固体 |

**单位**：质量一律**克 (g)**；体积一律**毫升 (mL)**；容量 **mL**；温度 **°C**；压力 **kPa**；转速 **RPM**；焓 **kJ/mol**；比热容 **J/(g·K)**；时间 **tick**（20 tick = 1 秒）。

---

## 2. 快速开始

1. **安装**：把 `chemical-<版本>.jar` 放入 `mods/`（Forge 1.20.1），无需 Create/JEI。
2. **进游戏最小验证**：创造模式拿出一个烧杯放置 → 空手右键打开**反应器面板**（应显示"空 / 温度 20 / pH 7"）。
3. **第一条反应**：烧杯装 1 L 水 → 投 3.65 g 盐酸 + 4 g 氢氧化钠 → 面板温度升至 ~33°C，内容物出现氯化钠。
4. **常用命令**：`/chemistry inspect`、`/chemistry dump substance water`、`/chemistry reload`（详见 §10.4）。

**一键构建/自测**（开发环境）：
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools\verify.ps1            # 全量
powershell -NoProfile -ExecutionPolicy Bypass -File tools\verify.ps1 -SkipClient # 仅服务端
```

---

## 3. 架构总览与数据流

**核心原则**：服务端权威的**质量守恒反应仿真器**。所有内容（物质/反应/器材/规则）都是 JSON；
Java 只做通用求解与交互。反应只发生在**放置好的容器方块实体**里，物品栏瓶子不反应。

```
数据(JSON) ──加载──▶ Registry ──▶ VesselBlockEntity ──▶ ReactionEngine ──▶ 容器(质量/温度/压力/pH/纯度)
                                      │                         │
客户端只读/输入 ◀── 周期同步(getUpdateTag) ◀──┘                         └─▶ 存档(NBT)
```

### 3.1 服务端 tick 流程（`VesselBlockEntity.tick`）

1. 空容器 && 无附件 && 无灯 && 无热源 && 温度 ≤ 20.5°C → **完全休眠**（不做事）
2. `tickCounter++`；`updateTemperature()`（朝热目标趋近）；`updatePressureBoost()`（读下方压缩机）
3. 酒精灯 `burnFuel()`；每 **10 tick** `runReactionTick()`（引擎推进一次）
4. `markForSync()` 时每 **20 tick** 发一次块更新

### 3.2 同步流程

`getUpdateTag()` 携带：容器 NBT、器材 id、灯、附件列表、`reactionProgress`、`activeReaction`。
客户端只渲染这些快照；反应计算只在服务端。

### 3.3 存档流程

`SimpleChemicalContainer.serializeNBT()` 保存 `contents / temperature / sealed / capacity /
pressureBoostKpa`；`fromNbt(tag, defaultCapacity)` 读取，**缺字段给默认值**（向后兼容）。

### 3.4 线程模型

单服务端主线程，无自建线程池。反应计算在服务端 tick 内同步执行；网络包 `enqueueWork` 回主线程处理。

---

## 4. 内容包与可删除性

**核心不认具体 ID**：所有物质/反应/器材都经 `getOrFallback` 或注册表查找；未知 id 走占位，
任何代码路径不抛异常。默认内容与第三方内容共用同一套加载器，**默认内容也是内容包**。

| 操作 | 是否支持 | 机制 |
| --- | --- | --- |
| 覆盖默认物质/反应 | ✅ | `config/chemical/<kind>/` 同名 JSON 在内置之后加载，`Map.put` 后写覆盖（同 id 后者胜） |
| 新增内容 | ✅ | 放入 `config/chemical/<kind>/`（器材需重启，见 §5） |
| 删除单条默认内容 | ❌ [待确认] | 无 `enabled:false` 字段；内置总是先加载，config 只能覆盖不能移除 |
| 引用完整性验证 | ✅（构建时） | `tools/audit_data.py` 检查未知 substance 引用 + 原子守恒（非运行时、非 `/chemistry reload`） |
| 优雅降级 | ✅ | `getOrFallback` 占位；渲染/工具提示/引擎带一次性故障标志，单帧跳过不崩 |
| 存档迁移 | 部分 | NBT 缺字段给默认；**无显式 schema 版本号 / 迁移框架** [待确认] |
| 验证命令 | ✅ | `tools/verify.ps1`、`tools/audit_data.py`、`/chemistry reload` |

---

## 5. 注册表与加载生命周期

- **加载顺序**（构造期，`ChemicalMod` 构造函数内）：`SubstanceManager` → 反应 → 各规则表
  （共沸/钝化/溶解度/指示剂/溶解度规则/分解/酸碱性/比热容/安全）。器材在 `ChemicalRegistries` 注册块。
- **启动冻结**：方块/物品/方块实体类型在注册阶段一次性注册；器材 JSON 决定的方块种类不可热改。
- **数据 reload 边界**：`/chemistry reload` 只重载纯数据表（物质/反应/规则）；**器材方块/物品不重载**。
- **优先级/去重**：`ReactionRegistry.register` 存 `Map<id,Reaction>`（同 id 后者覆盖），并 `rebuildPriority()`。
  125 条反应 JSON 中 4 个 id 跨文件重复（`hydrogen_peroxide_decomposition`、`barium_sulfate_precipitation`、
  `isopropanol_oxidation`、`ethene_bromination`），去重后注册表 121 条。
- **失败策略**：单文件解析失败记 `LOGGER.error` 并跳过该文件（不整体失败）；引用缺失由 `getOrFallback` 兜底。

---

## 6. 核心数据模型 Schema

### 6.1 物质 `Substance`（`data/chemical/substances/*.json`）

| 字段 | 类型 | 必填 | 默认 | 约束 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `id` | string | ✓ | — | 唯一 | 被反应/规则引用 |
| `formula` | string | ✓ | — | 化学式 | audit 用它做原子守恒 |
| `name_en` | string | ✓ | — | — | 英文名 |
| `name_zh` | string | ✓ | — | — | 中文名 |
| `state` | enum | ✓ | — | `solid\|liquid\|gas` | 气体按理想气体摩尔体积折算体积 |
| `color` | `#RRGGBB` | — | [待确认] | — | 内容渲染色 |
| `density` | number | 固/液必填 | — | g/mL | 气体可省 |
| `molar_mass` | number | ✓ | — | g/mol | 换算摩尔量 |
| `melting_c` | number | ✓ | — | °C | 暴沸/蒸馏用 |
| `boiling_c` | number | ✓ | — | °C | 暴沸/蒸馏用 |
| `flags` | string[] | — | `[]` | 见 §9.1 | 行为标签 |

```json
{"id":"water","formula":"H2O","name_en":"Water","name_zh":"水","state":"liquid",
 "color":"#3F76E4","density":1.0,"molar_mass":18.02,"melting_c":0,"boiling_c":100,
 "flags":["solvent"]}
```

### 6.2 器材 `ApparatusType`（`assets/chemical/apparatus/*.json`）

| 字段 | 类型 | 必填 | 默认 | 约束 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `id` | string | ✓ | — | 唯一 | 物品/方块注册 id |
| `name_en` / `name_zh` | string | ✓ | — | — | 显示名 |
| `shape` | string | ✓ | — | 已知形状族 | 决定 3D 几何 |
| `capacity` | int | — | `0` | mL | 0 = 不能装内容 |
| `capacities` | int[] | — | `[]` | 升序 | 容量档位（决定 SIZE 1..5） |
| `flags` | string[] | — | `[]` | 见 §9.1 | 行为标签 |
| `color` | `#RRGGBB` | — | `#cfe9f5` | — | 玻璃色调 |
| `prompt` | string | — | id | — | 建模提示词 |
| `condensing_efficiency` | number | — | `1.0` | 0..1 | 蒸馏回收率（冷凝管/柱） |

```json
{"id":"beaker","name_en":"Beaker","name_zh":"烧杯","shape":"beaker","capacity":500,
 "capacities":[100,250,500,1000,5000],"flags":["MEASURES","CAN_HEAT","REACTOR","MIXES"],
 "color":"#cfe9f5","prompt":"glass beaker"}
```

### 6.3 反应 `Reaction`（`data/chemical/reactions/*.json`）

| 字段 | 类型 | 必填 | 默认 | 约束 | 说明 |
| --- | --- | --- | --- | --- | --- |
| `id` | string | ✓ | — | 唯一 | 注册表按 id 去重 |
| `name_en` / `name_zh` | string | — | `""` | — | 显示名 |
| `op` | string | — | `none` | 见 §7.3 | 单元操作 |
| `inputs` / `catalysts` | Amount[] | — | `[]` | — | `{id,grams,min_purity,max_purity}` |
| `outputs` / `side_products` | Amount[] | — | `[]` | — | `{id,grams,purity,route}` |
| `vessel_flags` | string[] | — | `[]` | 见 §9.1 | 所需容器标志 |
| `min_temperature` / `max_temperature` | number | — | 0 / ∞ | °C | 温度窗 |
| `requires_heat` / `requires_stir` / `requires_sealed` | bool | — | false | — | 条件 |
| `duration_ticks` | int | — | [待确认] | ≥0 | 固定时长（无 kinetics） |
| `exotherm` | number | — | 0 | °C | 旧式温升（无焓时回退） |
| `enthalpy_kj_per_mol` | number | — | 0 | 负=放热 | 每摩尔反应焓 |
| `kinetics` | object | — | null | 见下 | 动力学 |
| `ph_range` | number[2] | — | null | 0..14 | pH 门控 |
| `pressure_range_kpa` | number[2] | — | null | ≥0 | 压力门控 |
| `selectivity` | number | — | 1.0 | 0..1 | 主产物收率 |

`kinetics`：`{order, rate_constant_per_s, activation_energy_kj_per_mol, reversible,
equilibrium_constant, catalyst_factor, stir_factor}`（均可选，缺省回退固定 `duration_ticks`）。

```json
{"id":"neutralization_hcl_naoh","name_en":"...","name_zh":"...","op":"none",
 "inputs":[{"id":"hydrochloric_acid","grams":36.5},{"id":"sodium_hydroxide","grams":40}],
 "vessel_flags":["REACTOR","MIXES"],"min_temperature":20,"max_temperature":1200,
 "enthalpy_kj_per_mol":-57.3,
 "outputs":[{"id":"sodium_chloride","grams":58.5,"purity":1.0},{"id":"water","grams":18,"purity":1.0}]}
```

### 6.4 容器 `Vessel`（方块实体 NBT，非 JSON）

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `contents` | ListTag | 空 | 每条 `{id, mass, purity, dissolved}` |
| `temperature` | double | 20.0 | °C |
| `sealed` | bool | false | 是否密封 |
| `capacity` | int | 放置时 | mL |
| `pressureBoostKpa` | double | 0.0 | 压缩机增压 |

### 6.5 内容包 ContentPack

**无独立清单文件**：内容包 = `data/chemical/**`（内置）或 `config/chemical/**`（覆盖/新增）下的
目录树。`SubstanceManager` 会把运行时猜出的物质写回 `config/chemical/substances/generated.json`。

---

## 7. 反应引擎

### 7.1 匹配优先级（确定性）

`findMatching()` 按 `ReactionRegistry.all()` 顺序（已排序）返回第一个满足全部条件的反应：
`输入+催化剂量 降序 → min_temperature 降序 → max_temperature 升序 → id`。
匹配缓存：内容脏 / 温度移动 ≥3°C / 每 60 tick 重扫。

### 7.2 10 tick 步进与执行

`tick()`：安全步（超压泄气/暴沸）→ `refreshMatch` → 按 `KineticSolver.durationTicks` 推进
`progress` → 到时长后 `execute()`：
1. `conversion = 可逆 ? Keq/(Keq+1) : 1.0`
2. `heatDelta = EnergyBalance.temperatureDelta × conversion`（**在扣反应物之前**算）
3. 扣反应物 `grams × conversion`；产主产物 `× conversion × selectivity`、副产物 `× conversion × (1-selectivity)`
4. 应用温度（钳 0–1500°C）

### 7.3 单元操作（`op`）

| op | 行为 |
| --- | --- |
| `none` | 化学计量反应 |
| `filter` | 固液分离（液体移到邻接容器，固体留下） |
| `extract` | 非水液体萃取到邻接容器 |
| `distill` | 沸点分离到接收瓶；共沸上限、分馏柱提纯、冷凝效率、接收瓶溢出告警 |
| `dissolve` / `cool_crystallize` / `recrystallize` / `refine` | 溶解 / 冷却结晶 / 重结晶 / 精制（纯度提升） |

### 7.4 质量守恒审计

`tools/audit_data.py`：对每个 `op:none` 反应，按 `formula` 解析元素，校验 inputs ↔ outputs
（及 side_products）原子守恒，误差 >5% 报警。**构建期脚本，非运行时**。

### 7.5 安全事件（可配置开关）

`data/chemical/safety.json`（config 覆盖）：`pressure_limit_kpa`(默认 300)、
`enable_overpressure / bumping / toxic_gas / corrosion`。超压→泄气；暴沸→未密封沸液未搅拌时冒泡；
毒气/易燃→泄漏时 `GasEffects` 粒子/伤害。

---

## 8. 容器与能力

- **质量优先**：存储克；体积派生。液/固 `体积 = 质量/密度`；气 `体积 = 质量/摩尔质量 × 24465 mL/mol`。
- **纯度**：液体浓度归一化按质量分数；固体是杂质含量；产物不自动为纯。
- **溶解态**：热溶液中溶解的固体，冷却后析出。
- **密封**：气体不逃逸；密封才有压力。
- **压力**：`p = nRT/V + 压缩机增压`（仅密封）。
- **能力接口**：`ChemicalContainerCapability.CAPABILITY`（Forge Capability），物品栏瓶子读写同一 NBT。

---

## 9. 器材 / 方块 / 附件 / 管道

### 9.1 flags 词汇表

器材标志（实测 26 个）：`ATTACH, CAN_HEAT, COMPRESSOR, CONDENSES, CONNECTOR, DISTILLS, DRIES,
ELECTROLYSES, EVAPORATES, FILTERS, FRACTIONATES, GAS_CONTAINER, GRINDS, MANTLE, MEASURES, MIXES,
PIPE, PLACEABLE, PUMP, REACTOR, REFLUX, SEALED, SEPARATES, STIRRER, STORAGE, VALVE`。
反应 `vessel_flags` 实测用到：`CONDENSES, DISTILLS, DRIES, ELECTROLYSES, EVAPORATES, FILTERS,
MIXES, REACTOR, SEPARATES`。

### 9.2 方块类型

| 类别 | 判定 | 方块类 |
| --- | --- | --- |
| 容器 | `PLACEABLE` + `capacity>0` | `VesselBlock`（SIZE 1..5 随容量档） |
| 附件 | `ATTACH` | 无独立方块，挂接在容器颈口 |
| 机器 | `MANTLE/STIRRER/COMPRESSOR` | `HeatingMantleBlock`/`MagneticStirrerBlock`/`CompressorBlock` |
| 管道/泵 | `PIPE`/`PUMP` | `PipeBlock`/`PumpBlock` |

- **附件归属**：附件归父容器，`VesselBlock.onRemove` 拆容器时掉落；物品不携带附件。
- **容量档**：SIZE 1..5 对应 `capacities` 档位（如存储瓶 100/500/1000/5000/10000）。
- **管道**：`PipeBlock` 每面一个布尔属性，`PipeNetwork` BFS，`MAX_PRESSURE_DISTANCE=16`，
  超长需接力泵，死端泄漏。

---

## 10. 交互 / UI / 网络 / 命令

### 10.1 交互（`VesselInteractions`）

单一 `handle()` dispatch 链（优先级）：放置/拆卸 → 密封/开盖 → 滴定管滴加 → 倒液/舀取 →
稀释安全 → 指示剂 → 加热/搅拌 → 空手开状态面板。
**不变量**：`use()` 永不返回 `null`（原版 `ServerPlayerGameMode` 会 NPE）；拿方块物品返回 PASS 允许贴管。

### 10.2 UI

| 界面 | 菜单/屏 | 说明 |
| --- | --- | --- |
| 反应器状态 | `ReactorMenu`/`ReactorScreen` | 只读；空手右键打开 |
| 机器设置 | `MachineSettingsMenu`/`MachineSettingsScreen` | 温度/转速滑条 |
| 配方分发 | `FormulaMenu`/`FormulaScreen` | 创造模式输入化学式+纯度 |

### 10.3 网络（`ChemicalNetwork`，协议 "1"）

| 包 | 方向 | 校验 |
| --- | --- | --- |
| `FormulaC2S` | C2S | 服务端处理，无距离校验 [待确认] |
| `MachineSettingsC2S` | C2S | 距离 ≤ 64² 校验 |

### 10.4 命令（`/chemistry`）

| 命令 | 作用 | 权限 |
| --- | --- | --- |
| `inspect` | 手持物品 + 所视容器 | 玩家 |
| `dump substance <id>` / `dump reaction <id>` | 打印完整定义 | 玩家 |
| `debug reactor` | 所视容器进度/附件/pH/压力 | 玩家 |
| `debug network` | 所视方块所在网络的节点/边/角色/密封态/tick 开销 | 玩家 |
| `audit content` | 引用完整性报告（缺失物质/端口） | 玩家 |
| `reload` | 热重载数据表（器材除外），并重新应用内容包清单 | 等级 2 |

---

## 11. API 与扩展点

| API | 稳定性 | 说明 |
| --- | --- | --- |
| `api/Substance`、`api/SubstanceState` | **稳定** | 公共记录 |
| `SubstanceManager.register/get/getOrGuess/getOrFallback` | **稳定** | 物质扩展 |
| `ReactionRegistry.register/get/all` | **稳定** | 反应扩展 |
| `ApparatusRegistry.register/get/getOrFallback` | **稳定** | 器材扩展 |
| `IChemicalContainer`、`SimpleChemicalContainer` | **稳定** | 容器模型 |
| `ChemicalContainerCapability` | **稳定** | 能力接口 |
| `ReactionEngine`、`KineticSolver`、各 Registry | **内部** | 可读，不承诺稳定 |
| `debug/`、`client/`、`menu/` | **内部** | 测试/渲染/UI |

**弃用策略**：无正式弃用机制 [待确认]。第三方扩展首选 JSON 数据包（§12），Java API 用于无法数据化的行为。

---

## 12. 第三方内容包开发步骤

1. **最小可运行示例**：新建 `config/chemical/reactions/my.json`：
```json
{"reactions":[{"id":"my_reaction","inputs":[{"id":"water","grams":18}],
 "vessel_flags":["REACTOR"],"outputs":[{"id":"hydrogen","grams":2,"route":"leak"}]}]}
```
   游戏内 `/chemistry reload` 生效。
2. **覆盖默认内容**：`config/chemical/substances/override.json` 写与内置同 `id` 的条目（后写覆盖）。
3. **删除默认内容后的降级**：当前无删除机制（§4）；引用缺失由 `getOrFallback` 兜底——面板/工具提示显示 id 占位，不崩。
4. **新器材**：改 `art/data_gen.py` APPARATUS + `art/mcgen.py` 形状 + `art/gen_block_models.py` 模型，重跑三个脚本（需重启）。

---

## 13. 测试与验收矩阵

| 维度 | 方式 | 现状 |
| --- | --- | --- |
| 单元/场景 | `ContainerSelfTest`、`ChemistrySelfTest`(244 项)、`WorkflowSelfTest`(27 流程) | ✅ |
| 世界集成 | `WorldIntegrationSelfTest`（真实服务器世界：机器加热/搅拌、管道每面、超压、sync 标签） | ✅ |
| 渲染 | `ClientRenderSelfTest`(17 项) | ✅ |
| 性能 | `PerfSelfTest`(20 反应器) | ✅ |
| 专用服务器 | `verify.ps1` 无头自测 | ✅ |
| GameTest | **无原版 GameTest**，用无头专用服务器自测替代 | [待确认] |
| 覆盖配方 / 缺失引用 / 存档重进 | 部分覆盖（NBT 往返、`getOrFallback`）；无系统化删除包测试 | [待确认] |

---

## 14. 性能预算与基准

- 预算：20 个活跃反应器，服务端每 tick 模拟开销 **< 2 ms**（`PerfSelfTest.BUDGET_US_PER_TICK`）。
- 实测（`PerfSelfTest`，20 反应器 × 100 tick）：**20.30 µs/tick/反应器**；单反应器空转 8.4 µs/tick。
- 休眠：空容器 && 无附件 && 无灯 && 无热源 && 温度 ≤ 20.5°C → 不做事。
- 缓存失效：反应匹配在内容脏 / 温度移动 ≥3°C / 60 tick 重扫；pH/能量按需计算不缓存。

---

## 15. 故障排查与日志

| 症状 | 排查 | 恢复 |
| --- | --- | --- |
| 反应不进行 | 温度/搅拌/密封/纯度/pH/压力未满足 | `/chemistry debug reactor` 看进度与条件 |
| 面板秒关 | 旧机器无方块实体（1.3.0 前放置） | 右键一次补建 BE（`ensure`） |
| 气体"丢失" | 未密封（泄漏）或接收瓶满（溢出告警） | 密封 / 换大接收瓶 |
| 蒸馏收率低 | 空气冷凝管效率 0.5 / 接收瓶满 | 换 Liebig/蛇形冷凝管 |
| 内容物未知 id | 数据包引用了不存在的物质 | `tools/audit_data.py` 定位 |

日志关键字：`[PASS]` `[FAIL]` `[PERF]` `[CLIENT-PASS]`、`Receiver overflow`、`unknown substance`。

---

## 16. 版本迁移与兼容

- **NBT 向后兼容**：读时缺字段给默认，旧存档可读。
- **数据包版本**：无版本号字段 [待确认]；靠字段缺省向后兼容。
- **API 弃用**：无正式弃用策略 [待确认]。

---

## 17. 文档索引与速查

| 文档 | 内容 |
| --- | --- |
| [ARCHITECTURE.md](ARCHITECTURE.md) | 高层架构与不变量 |
| [SCHEMA.md](SCHEMA.md) | 数据包字段参考 |
| [TESTING.md](TESTING.md) | 验收→证据、游戏内清单 |
| [EXTENDING.md](EXTENDING.md) | 扩展指南 |
| [EXPERIMENTS.md](EXPERIMENTS.md) | 实验手册 |
| [PLAN.md](PLAN.md) | 审计+架构+里程碑 |

**数据文件速查**：`data/chemical/{substances,reactions,acidity,thermo,safety,azeotropes,passivation,
solubility,solubility_rules,indicators,decomposition}/*.json`；器材 `assets/chemical/apparatus/builtin.json`。

---

## 18. 游戏内功能速览

| 功能 | 前置条件 | 失败表现 | 诊断方式 |
| --- | --- | --- | --- |
| 搭建 | 器材物品 | — | — |
| 加料/倒液 | 目标容器有自由体积 | 塞不下（返回溢出量） | 面板体积 |
| 密封 | 潜行+空手 | 未密封→气体泄漏 | 面板 Sealed |
| 加热 | 加热套/酒精灯 | 温度不升→无热源 | 面板温度 |
| 搅拌 | 磁搅拌台设 RPM>0 | `requires_stir` 反应不进行 | 面板/反应进度 |
| 反应 | 满足全部条件 | 不匹配（条件未满足） | `/chemistry debug reactor` |
| 副反应 | 反应带 `selectivity` | — | 面板产物/副产物 |
| 可逆 | 反应带 `kinetics.reversible` | 停在部分转化 | 面板剩余反应物 |
| 状态面板 | 空手右键（非潜行） | 容器不可用 | — |
| 滴定 | 滴定管装液 | 酸/碱不相容提示 | 逐滴 pH 读数 |
| 测 pH | 试纸/指示剂 | 非水体系无 pH | 显示 "--" |
| 蒸馏 | 蒸馏头+冷凝管+接收瓶 | 无接收瓶/接收瓶满 | 溢出告警/收率 |
| 收集气体 | 密封/排水集气 | 未密封→泄漏 | 面板压力 |
| 装置网络 | 容器/泵 + 管道 | 口径不匹配→接不上 | `/chemistry debug network` |
| 网络蒸馏 | 冷凝管/分馏柱 + 相邻接收瓶，加热到沸点 | 无接收瓶/满 | 面板/溢出日志 |
| 内容包删除 | `config/chemical/content_pack.json` | 引用缺失→占位 | `/chemistry audit content` |
| 泵+管道 | 泵设模式，管道 ≤16 段 | 超长不连通/死端泄漏 | 管道连接状态 |
| 压缩机 | 压缩机在容器下方，右键开 | 未密封→无增压 | 面板压力 +200 kPa |
| 电解 | 电解槽 | — | 面板产物 |
| 公式分发 | 创造模式 | 未知式→占位物质 | `/chemistry dump substance` |
| 可视化 | 反应/回流/沉淀 | — | 粒子 |
| 安全 | 超压/暴沸/毒气（可配置） | 泄气/冒泡 | 日志/粒子 |
| 调试 | `/chemistry` 命令 | reload 器材不生效 | 需重启 |

---

## 19. 装置网络与内容包（1.18.0 架构）

### 19.1 网络模型

`apparatus/network/`：容器与泵是**节点**（`NetworkNode`），管道是**边**（无 BlockEntity）。
`TopologyScanner` 用 BFS 按管道每面连接臂 + 端口配对发现网络；`NetworkScheduler` 每 level
缓存网络，仅对**被 invalidate 的位置**重建（≤64/tick），只 tick **活跃**网络，空网络完全休眠。

- 节点实现：`VesselBlockEntity`、`PumpBlockEntity`（`getNodePos/getPorts/onNetworkTick/
  onTopologyChanged/getNodeState/isNetworkActive`）。
- 拓扑失效：`PipeBlock.onPlace/onRemove/neighborChanged`、`VesselBlock.onRemove`、
  节点 `onLoad`。
- `/chemistry debug network` 打印节点、边、角色、密封态、活跃与 tick 耗时。
- 实测：网络 tick 最差 23 µs（预算 2000 µs）。

### 19.2 端口与密封

`PortType`（`GROUND_JOINT` 磨口 / `FLANGE` 法兰 / `TUBE` 管口 / `THERMOMETER` 温度计口 / `NONE`）
+ `Port` 接口 + `PortRegistry`（器材 `port_type` 字段，缺省按 shape 推导）。

- 配对规则：同类型可接；温度计口可接磨口；其余不匹配。
- 不匹配 → 该容器 `SealState.LEAK`：`SimpleChemicalContainer.isSealed()` 变为 `false`
  （气体逃逸/无压力），反应器面板显示 `WARNING: joint leak`。
- `sealed` 仍是玩家设置的聚合值；泄漏是**瞬态派生**（不写 NBT，加载后重算）。

### 19.3 网络蒸馏/过滤/分液

`apparatus/network/nodes/`：`NodeRole`（从附件 flags 推导）、`DistillationNode`、`FilterNode`、
`SeparatorNode`、`NetworkVisualState`。

- 蒸馏：容器有 `CONDENSES`/`FRACTIONATES` 附件且有相邻接收瓶时，每 10 tick 物理推进一次
  （2 g/步 × 冷凝效率，分馏柱回流 0.6，共沸上限，接收瓶溢出告警并记 `overflowEvents`）。
- 引擎互斥：`VesselReactionHost` 暴露 `NETWORK_DISTILL/NETWORK_FILTER/NETWORK_SEPARATE`；
  `ReactionEngine.findMatching` 在这些标志为真时跳过对应一次性 op，**独立装置仍走旧 op**。
- `NetworkVisualState` 为 `debug network` 提供每节点角色/密封/温度/内容描述。

### 19.4 可删除内容包

`config/chemical/content_pack.json`：

```json
{"disabled": ["water"], "removed": ["some_apparatus"]}
```

- `ContentPackManifest` + `ContentPackLoader`：在所有数据加载后应用，`disabled` 与 `removed`
  语义相同（从物质/反应/器材注册表移除）。
- `MissingReferences`：`getOrFallback` 不再静默，记录缺失 id 与次数。
- `ReferenceValidator` + `/chemistry audit content`：检查反应引用的物质、器材端口类型。
- 旧存档：容器保留未知 id + 质量，面板显示 `id (missing)`，继续 tick 不崩。
- `/chemistry reload` 重载数据后**重新应用**清单。

### 19.5 本阶段自测增量（244 → 264）

三容器链成网/拆管分裂、空网休眠、活跃 tick 预算、口径配对与 LEAK、接好后重新密封、
网络蒸馏收集/接收瓶溢出、独立 op:distill 仍可用、删除物质后查找/验证/旧存档 tick/reload 恢复。

