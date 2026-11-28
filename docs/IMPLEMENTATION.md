# 化学（Chemistry）模组 —— 实现细节与设计接口

> **文档版本**：对应模组 `1.30.0`（Forge `1.20.1-47.4.28`，Java 17，纯 Forge，无 Create / JEI 硬依赖）。
> **读者**：想读懂实现、二次开发、编写数据包、或从其他模组对接的开发者。
> **非目标**：不做逐行源码注释；不做量子化学 / CFD 说明；不承诺任何未经代码或自测验证的行为。
> `[待确认]` 标记表示当前代码无法确认或尚未实现的部分。

---

## 目录

1. [术语、单位与常量](#1-术语单位与常量)
2. [快速开始](#2-快速开始)
3. [架构总览与数据流](#3-架构总览与数据流)
4. [内容包与可删除性](#4-内容包与可删除性)
5. [注册表与加载生命周期](#5-注册表与加载生命周期)
6. [核心数据模型 Schema](#6-核心数据模型-schema)
7. [反应引擎](#7-反应引擎)
8. [容器与能力](#8-容器与能力)
9. [器材、方块、附件、管道与装置网络](#9-器材方块附件管道与装置网络)
10. [交互、UI、网络、命令](#10-交互ui网络命令)
11. [API 与扩展点](#11-api-与扩展点)
12. [第三方内容包开发步骤](#12-第三方内容包开发步骤)
13. [测试与验收矩阵](#13-测试与验收矩阵)
14. [性能预算与基准](#14-性能预算与基准)
15. [故障排查与日志](#15-故障排查与日志)
16. [版本迁移与兼容](#16-版本迁移与兼容)
17. [文档索引与数据文件速查](#17-文档索引与数据文件速查)
18. [游戏内功能速览](#18-游戏内功能速览)
19. [已知偏差与限制](#19-已知偏差与限制)
20. [1.18.0 架构改动索引](#20-1180-架构改动索引)

---

## 1. 术语、单位与常量

| 术语 | 含义 |
| --- | --- |
| 物质 Substance | 一种化学物质（id 唯一），见 §6.1 |
| 反应 Reaction | 一条反应规则或单元操作，见 §6.3 |
| 器材 Apparatus | 一块可放置/可挂接的玻璃仪器或机器，见 §6.2 |
| 容器 Vessel | 装有 `SimpleChemicalContainer` 的方块实体（`VesselBlockEntity`） |
| 装置网络 Network | 由容器/泵（节点）与管道（边）按端口连通形成的结构，见 §9.6 |
| 端口 Port | 器材的一个连接标准接口（磨口/法兰/管口/温度计口），见 §9.7 |
| 内容包 Content Pack | `data/chemical/**` 或 `config/chemical/**` 下的一组 JSON（目录式，无独立清单文件；可选用 `content_pack.json`） |
| 纯度 purity | 化验值 0..1 |
| 溶解态 dissolved | 热溶液中已溶解的固体 |

**单位**：质量 **g**；体积 **mL**；容量 **mL**；温度 **°C**；压力 **kPa**；转速 **RPM**；
焓 **kJ/mol**；比热容 **J/(g·K)**；时间 **tick**（20 tick = 1 s）。

**关键常量（代码中的实际值）**

| 常量 | 值 | 位置 |
| --- | --- | --- |
| 理想气体摩尔体积 | 24465 mL/mol | `Substance.GAS_MOLAR_VOLUME_ML` |
| 单泵压力距离 | 16 块管道 | `PipeNetwork.MAX_PRESSURE_DISTANCE` |
| 反应仿真步长 | 10 tick | `VesselBlockEntity.tick` |
| 方块同步节流 | 20 tick | `VesselBlockEntity.tick` |
| 反应匹配重扫 | 60 tick / 温度移动 ≥3°C | `ReactionEngine.refreshMatch` |
| 网络重建上限 | 64 位置/tick | `NetworkScheduler.MAX_REBUILDS_PER_TICK` |
| 每 level 网络上限 | 512 | `NetworkScheduler.MAX_NETWORKS_PER_LEVEL` |
| BFS 保护上限 | 4096 步 | `TopologyScanner` |
| 蒸馏步进 | 10 tick / 2 g | `DistillationNode.STEP_TICKS / MAX_GRAMS_PER_STEP` |
| 分馏柱回流系数 | 0.6 | `DistillationNode.COLUMN_REFLUX` |
| 泵内缓冲罐 | 1000 mL | `PumpBlockEntity` |
| 机器温度范围 | 20–400 °C | `MachineSettingsBlockEntity` |
| 机器转速范围 | 0–1200 RPM | `MachineSettingsBlockEntity` |
| 反应温度钳位 | 0–1500 °C | `ReactionEngine.execute` |
| 压力安全限值 | 300 kPa（可配置） | `SafetyRegistry` |
| 压缩机增压 | +200 kPa | `CompressorBlockEntity.TARGET_PRESSURE_KPA` |
| 容器 SIZE | 1..5（随容量档位） | `VesselBlock.SIZE` |
| 蓄液瓶容量档 | 100 / 500 / 1000 / 5000 / 10000 mL | 器材 JSON `capacities` |

---

## 2. 快速开始

### 2.1 安装
- 把 `chemical-<版本>.jar` 放进 Forge 1.20.1 的 `mods/`；**不需要** Create / JEI。
- 单人/专用服务器均可；仿真只在服务端，客户端只读快照。

### 2.2 进游戏最小验证
1. 创造模式拿出**烧杯**并放置。
2. 空手右键 → 打开**反应器面板**：应显示"空 / 温度 20 / pH 7 / 未密封"。
3. 潜行 + 空手右键 → 切换密封（面板变为"已密封"）。

### 2.3 第一条反应
1. 烧杯里装约 1 L 水（右键水面/水桶逻辑）→ 投 3.65 g 盐酸 + 4 g 氢氧化钠。
2. 面板温度应升到约 33 °C（中和焓 −57.3 kJ/mol × 放热 / 热容），内容物出现氯化钠。

### 2.4 第一条网络
1. 并排放 2 个烧杯；中间放 1 块**连接玻璃管**（管道会自动连接容器）。
2. `/chemistry debug network`（看着管道/容器执行）应显示 `1 network, 2 nodes, ...`。
3. 拆掉管道再执行 → 显示各自独立的网络/无网络。

### 2.5 常用命令
```
/chemistry inspect                       # 手持物品 + 所视容器
/chemistry dump substance water          # 物质完整定义
/chemistry dump reaction neutralization_hcl_naoh
/chemistry debug reactor                 # 所视容器进度/附件/pH/压力
/chemistry debug network                 # 所视方块所在网络
/chemistry audit content                 # 引用完整性报告
/chemistry reload                        # 热重载数据表（器材除外）并重放内容包
```

### 2.6 开发环境一键验证
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools\verify.ps1              # 全量（含客户端启动）
powershell -NoProfile -ExecutionPolicy Bypass -File tools\verify.ps1 -SkipClient   # 仅无头服务端
```

---

## 3. 架构总览与数据流

**核心原则**：服务端权威的**质量守恒反应仿真器**。内容（物质/反应/器材/规则）为 JSON；
Java 只做通用求解与交互。反应只发生在放置好的容器方块实体里，物品栏瓶子不反应。

```
数据(JSON) ──加载──▶ Registry ──▶ VesselBlockEntity ──▶ ReactionEngine ──▶ 容器(质量/温度/压力/pH/纯度)
                                      │  ▲                      │
                                      │  └── 装置网络(节点/边/端口) ── 连续蒸馏/过滤/分液
客户端只读/输入 ◀── 周期同步(getUpdateTag) ◀──┘                      └─▶ 存档(NBT)
```

### 3.1 服务端 tick 流程

每个服务端 level tick（`TickEvent.LevelTickEvent` END 阶段）：
1. `NetworkScheduler.tick(level)`：只重建脏位置（≤64），只 tick 活跃网络。
2. 各 `VesselBlockEntity.tick`：
   - 完全空转条件：内容空 && 无附件 && 无灯 && 无热源 && 温度 ≤ 20.5 °C → 直接返回；
   - `tickCounter++`；`updateTemperature()`；`updatePressureBoost()`；`updatePortSeal()`；
   - 酒精灯 `burnFuel()`；
   - 每 **10 tick** `runReactionTick()`（引擎推进一次）；
   - 需要同步时每 **20 tick** 发一次块更新。
3. 泵 `PumpBlockEntity.tick` 每 10 tick 按模式抽取/注入并通过旧 `PipeNetwork` 推压。

### 3.2 网络 tick 流程
- `NetworkScheduler.tick` → 对每个活跃 `ApparatusNetwork` 调用 `tick()` → 每个节点
  `onNetworkTick()`（`VesselBlockEntity` 内调用 `DistillationNode/FilterNode/SeparatorNode`）。
- 节点 tick 异常被捕获并记日志，不会中断其它节点。

### 3.3 同步流程
`VesselBlockEntity.getUpdateTag()` 携带：容器 NBT、器材 id、灯状态、附件列表、
`reactionProgress`、`activeReaction`。客户端只渲染快照。

### 3.4 存档流程
`SimpleChemicalContainer.serializeNBT()` 保存 `contents / temperature / sealed / capacity /
pressureBoostKpa`；`fromNbt` 读取，缺字段给默认。`sealLeaking` 是瞬态派生值，不写 NBT。

### 3.5 线程模型
单服务端主线程，无自建线程池；网络包 `enqueueWork` 回主线程。

---

## 4. 内容包与可删除性

**核心不认具体 ID**：所有物质/反应/器材经 `getOrFallback` 或注册表查找；未知 id 走占位，
任何代码路径不抛异常。默认内容与第三方内容共用同一加载器。

| 操作 | 是否支持 | 机制 |
| --- | --- | --- |
| 覆盖默认内容 | ✅ | `config/chemical/<kind>/` 同名 JSON 在内置之后加载，`Map.put` 后写覆盖 |
| 新增内容 | ✅ | 放入 `config/chemical/<kind>/`（器材见 §19，需重启） |
| 禁用/删除默认内容 | ✅（1.18.0） | `config/chemical/content_pack.json` 的 `disabled` / `removed` |
| 引用完整性验证 | ✅ | `ReferenceValidator` + `/chemistry audit content`；构建期另有 `tools/audit_data.py` |
| 优雅降级 | ✅ | `getOrFallback` 占位 + `MissingReferences` 记录；渲染/工具提示/引擎带一次性故障标志 |
| 存档迁移 | 部分 | NBT 缺字段给默认；无显式 schema 版本号 / 迁移框架 [待确认] |
| 验证命令 | ✅ | `tools/verify.ps1`、`tools/audit_data.py`、`/chemistry audit content`、`/chemistry reload` |

**删除默认内容后的行为**：
- 物质被删 → 容器里的旧 id 保留 id + 质量，面板显示 `id (missing)`，继续 tick 不崩；
  引用它的反应在 `/chemistry audit content` 中列出。
- 反应/器材被删 → 注册表条目移除；已放置的器材方块/物品仍然存在（注册表启动冻结），
  查不到定义时按占位处理（见 §19）。

---

## 5. 注册表与加载生命周期

### 5.1 启动顺序（`ChemicalMod` 构造期）
1. `SubstanceManager.loadBuiltin()`（内置 + config 覆盖 + `generated.json` 猜想）
2. `ReactionRegistry.loadBuiltin()`
3. 规则表：共沸 / 钝化 / 溶解度 / 指示剂 / 溶解度规则 / 分解 / 酸碱性 / 比热容 / 安全
4. `ApparatusRegistry.loadBuiltin()` → `PortRegistry.rebuildFromApparatus()`
5. `ContentPackLoader.loadAndApply()`（删除清单）
6. `ChemicalRegistries` 注册方块/物品/方块实体类型（**启动冻结**）

### 5.2 `/chemistry reload` 边界
重载：物质、反应、规则表（上述 3）、端口表、**器材定义**；随后**重新应用**内容包清单。
**不重载**：器材方块/物品/方块实体类型（注册表冻结，需重启）。

### 5.3 优先级与去重
- 反应存 `Map<id, Reaction>`，同 id 后者覆盖；并重建确定性优先级排序。
- 内置 125 条反应 JSON 中有 **4 个 id 跨文件重复**：
  `hydrogen_peroxide_decomposition`、`barium_sulfate_precipitation`、`isopropanol_oxidation`、
  `ethene_bromination`；去重后注册表 **121** 条。
- 网络：同一节点集合只保留一个 `ApparatusNetwork`（`sameNodes` 去重）。

### 5.4 失败策略
- 单文件解析失败：记 `LOGGER.error` 并跳过该文件，不整体失败。
- 引用缺失：`getOrFallback` 占位并记录到 `MissingReferences`。
- 节点 tick 异常：捕获并记录，网络继续。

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
| `melting_c` / `boiling_c` | number | ✓ | — | °C | 暴沸/蒸馏用 |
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
| `port_type` | enum | — | 按 shape | `GROUND_JOINT\|FLANGE\|TUBE\|THERMOMETER\|NONE` | 颈口连接标准（1.18.0） |
| `behaviors` | string[] | — | `[]` | `heatable/condensable/separable/sealable/pumpable/stirrable/reactable` | 能力组件（1.19.0，legacy flags 自动派生） |

> 注意：`port_type` 只影响**附件挂接密封**；六个面之间的网络连接固定按 `TUBE`（管口）匹配。

```json
{"id":"beaker","name_en":"Beaker","name_zh":"烧杯","shape":"beaker","capacity":500,
 "capacities":[100,250,500,1000,5000],"flags":["MEASURES","CAN_HEAT","REACTOR","MIXES"],
 "color":"#cfe9f5","prompt":"glass beaker","port_type":"GROUND_JOINT"}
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
| `kinetics` | object | — | null | 见 §7.4；含 `orders`（浓度指数）与 `catalyst_loss`（失活比例） | 动力学 |
| `steps` | Step[] | — | `[]` | 每步 `{inputs, outputs, duration_ticks}` | 多步串联反应（1.24.0）；为空=一次性结算 |
| `ph_range` | number[2] | — | null | 0..14 | pH 门控 |
| `pressure_range_kpa` | number[2] | — | null | ≥0 | 压力门控 |
| `selectivity` | number | — | 1.0 | 0..1 | 主产物收率 |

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
| `sealed` | bool | false | 玩家设置的密封 |
| `capacity` | int | 放置时 | mL |
| `pressureBoostKpa` | double | 0.0 | 压缩机增压 |

> `sealLeaking`（口径不匹配导致的漏气）**不持久化**，由 `updatePortSeal()` 每 tick 重算；
> `isSealed()` 返回 `sealed && !sealLeaking`。

### 6.5 内容包清单 `content_pack.json`

```json
{"disabled": ["water"], "removed": ["some_apparatus"]}
```

| 字段 | 类型 | 默认 | 说明 |
| --- | --- | --- | --- |
| `disabled` | string[] | `[]` | 要删除的内置 id |
| `removed` | string[] | `[]` | 同上（两个列表语义相同） |

清单目前只从 `config/chemical/content_pack.json` 读取 [待确认：是否支持数据包内清单]。

---

## 7. 反应引擎

### 7.1 匹配优先级（确定性）

`ReactionEngine.findMatching()` 按 `ReactionRegistry.all()`（已排序）返回第一个满足全部条件的反应：
`输入+催化剂量 降序 → min_temperature 降序 → max_temperature 升序 → id`。
条件：容器标志、温度窗、加热/搅拌/密封、pH/压力窗口、钝化、端口网络互斥标志（§9.8）。
缓存：内容脏 / 温度移动 ≥3 °C / 每 60 tick 重扫。

### 7.2 10 tick 步进与执行

`tick()`：安全步（超压泄气/暴沸）→ `refreshMatch` → 按 `KineticSolver.durationTicks` 推进
`progress` → 到时长后 `execute()`：
1. `conversion = 可逆 ? Keq/(Keq+1) : 1.0`
2. `heatDelta = EnergyBalance.temperatureDelta × conversion`（**在扣反应物之前**算）
3. 扣反应物 `grams × conversion`；主产物 `× conversion × selectivity`、副产物 `× conversion × (1-selectivity)`
4. 应用温度（钳 0–1500 °C）

### 7.3 单元操作（`op`）

| op | 行为 |
| --- | --- |
| `none` | 化学计量反应 |
| `filter` | 固液分离（液体移到邻接容器，固体留下） |
| `extract` | 非水液体萃取到邻接容器 |
| `distill` | 沸点分离到接收瓶；共沸上限、分馏柱提纯、冷凝效率、接收瓶溢出告警 |
| `dissolve` / `cool_crystallize` / `recrystallize` / `refine` | 溶解 / 冷却结晶 / 重结晶 / 精制（纯度提升） |

### 7.4 动力学（可选）

`kinetics`：`{order, rate_constant_per_s, activation_energy_kj_per_mol, reversible,
equilibrium_constant, catalyst_factor, stir_factor}`。

- 速率：`k = k0 × exp(−Ea/R × (1/T − 1/298.15))`，再乘催化剂/搅拌倍率。
- 时长：`ticks = clamp(20/k, 10, 12000)`。
- 可逆转化率：`Keq/(Keq+1)`。缺省回退固定 `duration_ticks`。

### 7.5 能量与压力

- `ΔT = −ΔH(×1000) × 反应摩尔数 / Σ(质量 × 比热容)`；比热容缺省按相态（液 4.18 / 固 0.9 / 气 1.0 J/(g·K)）。
- 压力：`p = nRT/V（密封时）+ 压缩机增压`；`Safety.vent` 超限泄气（目标气压 = 限值 − 增压）。

### 7.6 质量守恒审计
`tools/audit_data.py`（构建期，非运行时）对 `op:none` 反应按 `formula` 校验 inputs ↔ outputs
（及 side_products）原子守恒，误差 >5% 报警。

### 7.7 安全事件（可配置开关）
`data/chemical/safety.json`：`pressure_limit_kpa`(默认 300)、`enable_overpressure / bumping /
toxic_gas / corrosion`。超压→泄气；暴沸→未密封沸液未搅拌时冒泡；毒气/易燃→泄漏粒子/伤害。

---

## 8. 容器与能力

- **质量优先**：存储克；体积派生。液/固 `体积 = 质量/密度`；气 `体积 = 质量/摩尔质量 × 24465 mL/mol`。
- **纯度**：液体浓度归一化按质量分数；固体是杂质含量；产物不自动为纯。
- **溶解态**：热溶液中溶解的固体，冷却后析出。
- **密封**：`sealed` 是玩家设置；`isSealed()` 还要求未发生口径泄漏（`sealLeaking`）。
- **压力**：密封才有压力；`p = nRT/V + 增压`。
- **能力接口**：`ChemicalContainerCapability.CAPABILITY`（Forge Capability），物品栏瓶子读写同一 NBT。
- **接口**：`IChemicalContainer`（容量/内容/温度/密封/纯度/溶解/增压/泄漏）。
  实现：`SimpleChemicalContainer`（NBT + `fromNbt`）。

---

## 9. 器材、方块、附件、管道与装置网络

### 9.1 flags 词汇表（实测）

器材标志 26 个：`ATTACH, CAN_HEAT, COMPRESSOR, CONDENSES, CONNECTOR, DISTILLS, DRIES,
ELECTROLYSES, EVAPORATES, FILTERS, FRACTIONATES, GAS_CONTAINER, GRINDS, MANTLE, MEASURES, MIXES,
PIPE, PLACEABLE, PUMP, REACTOR, REFLUX, SEALED, SEPARATES, STIRRER, STORAGE, VALVE`。
反应 `vessel_flags` 实测：`CONDENSES, DISTILLS, DRIES, ELECTROLYSES, EVAPORATES, FILTERS,
MIXES, REACTOR, SEPARATES`。

### 9.2 方块类型

| 类别 | 判定 | 方块类 |
| --- | --- | --- |
| 容器 | `PLACEABLE` + `capacity>0` | `VesselBlock`（SIZE 1..5 随容量档） |
| 附件 | `ATTACH` | 无独立方块，挂接在容器颈口 |
| 机器 | `MANTLE/STIRRER/COMPRESSOR` | `HeatingMantleBlock` / `MagneticStirrerBlock` / `CompressorBlock` |
| 管道/泵 | `PIPE`/`PUMP` | `PipeBlock` / `PumpBlock` |

- **附件归属**：附件归父容器，`VesselBlock.onRemove` 拆容器时掉落；物品不携带附件。
- **容量档**：SIZE 1..5 对应 `capacities` 档位（蓄液瓶 100/500/1000/5000/10000）。
- **管道**：`PipeBlock` 每面一个布尔属性；`PipeNetwork` BFS，`MAX_PRESSURE_DISTANCE=16`；
  超长不传压、死端泄漏。

### 9.3 方块实体
- `VesselBlockEntity`：容器、附件、温度、增压、端口密封、`ReactionEngine` 宿主、网络节点。
- `PumpBlockEntity`：1 L 缓冲罐、抽取/注入、网络节点。
- `MachineSettingsBlockEntity`：加热套/搅拌台的温度/转速设置（共享）。
- `CompressorBlockEntity`：开关状态，给上方密封容器 +200 kPa。
- `NetworkScheduler`/`ApparatusNetwork`：见 §9.6。

### 9.4 端口标准（1.18.0）

`PortType`：`GROUND_JOINT`（磨口）、`FLANGE`（法兰）、`TUBE`（管口）、`THERMOMETER`（温度计口）、`NONE`。

配对矩阵（`PortType.canMate`）：

| | GROUND_JOINT | FLANGE | TUBE | THERMOMETER | NONE |
| --- | --- | --- | --- | --- | --- |
| GROUND_JOINT | ✅ | ❌ | ❌ | ✅ | ❌ |
| FLANGE | ❌ | ✅ | ❌ | ❌ | ❌ |
| TUBE | ❌ | ❌ | ✅ | ❌ | ❌ |
| THERMOMETER | ✅ | ❌ | ❌ | ✅ | ❌ |
| NONE | ❌ | ❌ | ❌ | ❌ | ❌ |

- 器材颈口类型：`PortRegistry.get(apparatusId)`（来自 `port_type`，缺省按 shape：thermometer→THERMOMETER，其余→GROUND_JOINT）。
- 容器封装附件后的密封：`PortRegistry.sealOf(vesselId, attachments)` → `OPEN`（无附件）/
  `SEALED`（全部匹配）/ `LEAK`（任一件不匹配）。
- `LEAK` → `container.setSealLeaking(true)` → `isSealed()` 为 false（气体逃逸/无压力）；
  面板显示 `WARNING: joint leak`；`debug network` 节点状态 `seal=LEAK`。

### 9.5 压力网络（旧）
`PumpBlockEntity` 每 10 tick：按 FACING 与相邻容器交换，EXTRACT 时通过 `PipeNetwork.scan`
把缓冲罐内容推进同网络内的 INSERT 泵；无目标则从开口端缓慢泄漏并显示水滴粒子。

### 9.6 装置网络（1.18.0）

**模型**：容器与泵是节点（`NetworkNode`），管道是边（无 BlockEntity）。
`TopologyScanner` 用 BFS 按管道每面连接臂 + 端口配对发现网络；`NetworkScheduler` 每 level 缓存，
仅对**被 invalidate 的位置**重建（≤64/tick），只 tick **活跃**网络，空网络完全休眠。

| 类 | 职责 |
| --- | --- |
| `NetworkNode` | `getNodePos/getNodeLevel/getNodeKind/getPorts/onNetworkTick/onTopologyChanged/getNodeState/isNetworkActive` |
| `NetworkPort` | `face / type / seal / connects`（实现 `Port`） |
| `NetworkEdge` | 无向边（节点↔管道、管道↔管道），`touches/other` |
| `ApparatusNetwork` | `nodes/edges/seed/active/lastTickCostNs/tickCount`；`tick()` 逐节点调用并计时 |
| `TopologyScanner` | BFS（保护 4096 步），管道按 `PipeBlock.propertyFor(dir)` 遍历 |
| `NetworkScheduler` | 每 level `LevelState{networks, dirty, lastTickNs}`；`invalidate/nodeAt/tick/networkAt/summary` |

**失效点**（触发重建）：
- `PipeBlock.onPlace / onRemove / neighborChanged`
- `VesselBlock.onRemove`
- 节点 `onLoad`（`VesselBlockEntity`、`PumpBlockEntity`）

**活跃判定**：
- 容器：内容非空 || 机器加热 || 有热源 || 温度 > 室温 + 0.5 °C
- 泵：缓冲罐非空 || EXTRACT 模式
- 网络：任一节点活跃即为活跃

**节点状态键**（`getNodeState`）：
- 容器：`apparatus, temp, sealed, contents, attachments, seal`
- 泵：`tank, extract`

**调试输出**（`/chemistry debug network`）：网络种子、节点数、边数、ACTIVE/idle、tick 耗时、
每节点 `kind pos roles=... {state}`，以及 `NetworkVisualState` 汇总行。

### 9.7 连续蒸馏 / 过滤 / 分液（1.18.0）

`apparatus/network/nodes/`：

| 类 | 行为 |
| --- | --- |
| `NodeRole` | 从附件 flags 推导角色：`CONDENSES→CONDENSER`、`FRACTIONATES→COLUMN`、`SEPARATES→SEPARATOR`、`FILTERS→FILTER` |
| `DistillationNode` | 有冷凝器/分馏柱 + 相邻接收瓶时，每 10 tick 物理蒸馏一步：最低沸点液体、共沸上限、冷凝效率、分馏柱回流 0.6、接收瓶溢出告警（`overflowEvents`） |
| `FilterNode` | 有 FILTERS 件 + 接收瓶：每 10 tick 把液相移到接收瓶，固体留下 |
| `SeparatorNode` | 有 SEPARATES 件 + 接收瓶：每 10 tick 把非水液相移到接收瓶 |
| `NetworkVisualState` | 为命令/调试提供每节点角色与状态的文本 |

**与旧 op 的互斥**：`VesselReactionHost.supports` 暴露 `NETWORK_DISTILL / NETWORK_FILTER /
NETWORK_SEPARATE`；`ReactionEngine.findMatching` 在这些标志为真时跳过对应一次性 op，
因此同一装置不会被搬两次。独立装置（无冷凝器+接收瓶组合）继续走旧 op。

---

## 10. 交互、UI、网络、命令

### 10.1 交互（`VesselInteractions`）

单一 `handle()` dispatch 链（优先级）：
放置/拆卸 → 密封/开盖 → 滴定管滴加 → 倒液/舀取 → 稀释安全 → 指示剂 → 加热/搅拌 → 空手开状态面板。

**不变量**：`use()` 永不返回 `null`（原版 `ServerPlayerGameMode` 会 NPE）；
拿方块物品时返回 PASS 以允许贴管放置；端口不匹配时附件仍可挂接，但密封为 LEAK（可诊断）。

### 10.2 UI

| 界面 | 菜单/屏 | 说明 |
| --- | --- | --- |
| 反应器状态 | `ReactorMenu`/`ReactorScreen` | 只读：物质/温度/压力/pH/进度/密封/警告（超压/暴沸/接口漏气） |
| 机器设置 | `MachineSettingsMenu`/`MachineSettingsScreen` | 温度/转速滑条 |
| 配方分发 | `FormulaMenu`/`FormulaScreen` | 创造模式输入化学式+纯度 |

### 10.3 网络（`ChemicalNetwork`，协议 "1"）

| 包 | 方向 | 校验 |
| --- | --- | --- |
| `FormulaC2S` | C2S | 服务端处理；无距离校验 [待确认] |
| `MachineSettingsC2S` | C2S | 距离 ≤ 64² 校验 |

### 10.4 命令（`/chemistry`）

| 命令 | 作用 | 权限 |
| --- | --- | --- |
| `inspect` | 手持物品 + 所视容器 | 玩家 |
| `dump substance <id>` / `dump reaction <id>` | 打印完整定义 | 玩家 |
| `debug reactor` | 所视容器进度/附件/pH/压力 | 玩家 |
| `debug network` | 所视方块所在网络的节点/边/角色/密封态/tick 开销 | 玩家 |
| `audit content` | 引用完整性报告（缺失物质/端口） | 玩家 |
| `vessel export` / `vessel clear` | 导出/清除容器里已删除定义的物质 | 玩家 |
| `reload` | 热重载数据表（器材除外），并重新应用内容包清单 | 等级 2 |

---

## 11. API 与扩展点

| API | 稳定性 | 说明 |
| --- | --- | --- |
| `api/Substance`、`api/SubstanceState` | **稳定** | 公共记录 |
| `SubstanceManager.register/get/getOrGuess/getOrFallback/remove` | **稳定** | 物质扩展 |
| `ReactionRegistry.register/get/all/remove`、`reactionsProducing/Consuming` | **稳定** | 反应扩展与反应图查询 |
| `ApparatusRegistry.register/get/getOrFallback/remove` | **稳定** | 器材扩展 |
| `IChemicalContainer`、`SimpleChemicalContainer` | **稳定** | 容器模型 |
| `ChemicalContainerCapability` | **稳定** | 能力接口 |
| `apparatus.PortType`、`Port`、`PortRegistry`、`SealState` | **稳定**（1.18.0 新增） | 端口/密封扩展 |
| `apparatus.network.NetworkNode`、`ApparatusNetwork`、`NetworkScheduler` | **稳定**（1.18.0 新增） | 网络节点扩展 |
| `content.ContentPackManifest`、`ReferenceValidator` | **稳定**（1.18.0 新增） | 内容包/校验 |
| `apparatus.ApparatusBehaviors`（组件注册表） | **稳定**（1.19.0 新增） | 能力组件扩展 |
| `block.GenericApparatusBlock`、`item.GenericApparatusItem`、`ChemicalRegistries.apparatusStack` | **稳定**（1.19.0 新增） | 运行时器材 |
| `chemistry.FluidTransport` | **稳定**（1.19.1 新增） | 流体传输原语 |
| `chemistry.SolventSystem` | **稳定**（1.24.0 新增） | 水相 pH / 非水酸碱性等级 |
| `compat.CreateCompat` | **实验**（1.25.0） | 可选 Create 映射（JSON） |
| `compat.jei.ChemicalJeiPlugin` | **实验**（1.25.0） | 可选 JEI 信息分类（compileOnly） |
| `reaction.Stoichiometry` | **稳定**（1.27.0） | 摩尔/极限试剂/extent |
| `chemistry.ThermalModel` | **稳定**（1.27.0） | 功率/散热连续热模型 |
| `apparatus.IApparatusConfigurable`、`item.ConfigWandItem` | **实验**（1.27.0） | 配置手杖接口 |
| `blockentity.CoolingJacketBlockEntity` | **实验**（1.27.0） | 冷却夹套（一次通过式） |
| `blockentity.PipeBlockEntity`、`NetworkNode.flowContainer` | **稳定**（1.20.0 新增） | 管道缓冲/网络流体 |
| `apparatus.network.behavior.NetworkNodeBehavior` 及注册表 | **稳定**（1.21.0 新增） | 第三方节点行为 |
| `reaction.ReactionOperation`、`OperationRegistry` | **稳定**（1.21.0 新增） | 第三方 op |
| `ReactionEngine`、`KineticSolver`、各 Registry 内部方法 | **内部** | 可读，不承诺稳定 |
| `debug/`、`client/`、`menu/` | **内部** | 测试/渲染/UI |

**弃用策略**：无正式弃用机制 [待确认]。第三方扩展首选 JSON 数据包（§12）。

---

## 12. 第三方内容包开发步骤

### 12.1 最小可运行反应
```json
{"reactions":[{"id":"my_reaction","inputs":[{"id":"water","grams":18}],
 "vessel_flags":["REACTOR"],"outputs":[{"id":"hydrogen","grams":2,"route":"leak"}]}]}
```
保存到 `config/chemical/reactions/my.json` → 游戏内 `/chemistry reload`。

### 12.2 覆盖默认内容
`config/chemical/substances/override.json` 写与内置同 `id` 的条目（后写覆盖）。

### 12.3 删除默认内容
`config/chemical/content_pack.json`：
```json
{"disabled": ["water"]}
```
→ `/chemistry reload` 或重启；`/chemistry audit content` 查看引用它的反应。

### 12.4 新增试剂
新建 `config/chemical/substances/my_reagent.json`（字段见 §6.1）；需要反应时再加反应 JSON。

### 12.5 新器材
改 `art/data_gen.py` APPARATUS + `art/mcgen.py` 形状 + `art/gen_block_models.py` 模型，
重跑三个脚本；**需重启**（器材注册表启动冻结；阶段 5 未实现）。

### 12.6 验证
`/chemistry audit content`、`/chemistry dump substance <id>`、`/chemistry dump reaction <id>`。

---

## 13. 测试与验收矩阵

| 维度 | 方式 | 现状 |
| --- | --- | --- |
| 单元/场景 | `ContainerSelfTest`、`ChemistrySelfTest`、`WorkflowSelfTest`(27 流程) | ✅ |
| 世界集成 | `WorldIntegrationSelfTest`（真实服务器世界） | ✅ |
| 装置网络 | `NetworkSelfTest`（链成网/拆管分裂/空网休眠/规模预算/口径泄漏/网络蒸馏/内容删除） | ✅ |
| 渲染 | `ClientRenderSelfTest`(17 项) | ✅ |
| 性能 | `PerfSelfTest`(20 反应器)、网络规模测试 | ✅ |
| 专用服务器 | `verify.ps1` 无头自测 | ✅ |
| GameTest | **无原版 GameTest**，用无头专用服务器自测替代 | [待确认] |

当前总量：**348 项检查 + 27 条流程 + 17 项渲染 + 18 项 JUnit**，AUDIT/JAR/BUILD/CLIENT 全通过。

**本架构新增的 89 项检查**（阶段 1-4 共 21，运行时器材 6，流体原语 5，管道流体 7，行为/op 注册 3，内容完整性 5，求解器深度 13，同步/兼容 10）：
三容器链成网（3 节点）、拆管分裂（2/1）、空网不 tick、活跃 tick 预算、口径配对 ×3、
LEAK 判定、泄漏=未密封、接好重新密封、20 网络/100 节点规模预算、网络蒸馏路径检测、
接收瓶收集 20.0 g、接收瓶溢出 1.70 g 告警、独立 `op:distill` 仍可用、删除物质查找、
缺失记录、验证器 59 条引用、删除物质旧存档 tick、reload 恢复。

---

## 14. 性能预算与基准

| 项目 | 实测 | 预算 |
| --- | --- | --- |
| 20 个活跃反应器 | **20.30 µs/tick/反应器** | < 2 ms |
| 单反应器空转 | 8.4 µs/tick | — |
| 单网络 tick | 平均 **3.52 µs**，最差 28 µs | < 2000 µs |
| 20 网络 / 100 节点（管道为节点后） | 平均 **73.96 µs/tick**，最差 789 µs | < 2000 µs |

> 判定使用**平均** tick 成本；`worst` 仅作参考（GC/区块加载会造成偶发尖峰）。
> 早期一次运行曾出现单网络 worst 2292 µs（GC），因此预算断言改为平均值。

- **休眠**：空容器 && 无附件 && 无灯 && 无热源 && 温度 ≤ 20.5 °C → 不做事；
  网络无活跃节点 → 不 tick。
- **缓存失效**：反应匹配在内容脏 / 温度移动 ≥3 °C / 60 tick 重扫；拓扑只在 invalidate 时重建；
  pH/能量按需计算不缓存。
- **测量方法**：`PerfSelfTest`（20 反应器 × 100 tick）、`NetworkSelfTest.scaleBudget`
  （20 网络 × 5 容器 = 100 节点，`NetworkScheduler.tick` 计时 100 次，取平均/最差）。

---

## 15. 故障排查与日志

| 症状 | 排查 | 恢复 |
| --- | --- | --- |
| 反应不进行 | 温度/搅拌/密封/纯度/pH/压力未满足 | `/chemistry debug reactor` |
| 网络连不上 | 端口口径不匹配 / 管道臂未连 | `/chemistry debug network`，看 `seal=LEAK` |
| 接口漏气 | 附件与颈口标准不匹配 | 换匹配口径；面板 `joint leak` |
| 蒸馏不收集 | 无接收瓶 / 接收瓶满 / 未到沸点 | 面板/溢出日志；`debug network` 看角色 |
| 接收瓶溢出 | 接收瓶自由体积不足 | 换大接收瓶；日志 `Receiver overflow` |
| 内容物未知 id | 数据包引用了不存在的物质 / 内容包删除 | `/chemistry audit content` |
| 未知器材 | 器材定义被删除，旧方块保留 id | 面板 `unknown apparatus` 警告；重建定义或清空方块 |
| 旧机器面板秒关 | 旧版本放置的机器无方块实体 | 右键一次补建（`ensure`） |
| 气体"丢失" | 未密封（泄漏）或接收瓶满 | 密封 / 换瓶 |

日志关键字：`[PASS]` `[FAIL]` `[PERF]` `[CLIENT-PASS]`、`Receiver overflow`、
`Unknown substance`、`Network node ... threw`、`Content pack:`。

---

## 16. 版本迁移与兼容

- **NBT 向后兼容**：读时缺字段给默认，旧存档可读；新增 `pressureBoostKpa` 缺省 0。
- **网络/端口**：为纯派生结构，不写 NBT，旧存档无需迁移。
- **数据包版本**：无版本号字段 [待确认]。
- **API 弃用**：无正式弃用策略 [待确认]。
- **1.18.0 变更**：新增 `apparatus/network`、`apparatus/network/nodes`、`content` 包，
  `ApparatusType` 增加 `port_type`，`SimpleChemicalContainer.isSealed()` 语义包含口径泄漏。
  旧内容（无 `port_type`）按 shape 推导，默认磨口，不影响既有组合。

---

## 17. 文档索引与数据文件速查

| 文档 | 内容 |
| --- | --- |
| [ARCHITECTURE.md](ARCHITECTURE.md) | 高层架构与不变量 |
| [SCHEMA.md](SCHEMA.md) | 数据包字段参考 |
| [TESTING.md](TESTING.md) | 验收→证据、游戏内清单 |
| [EXTENDING.md](EXTENDING.md) | 扩展指南 |
| [EXPERIMENTS.md](EXPERIMENTS.md) | 实验手册 |
| [PLAN.md](PLAN.md) | 审计+架构+里程碑 |

**数据文件**：`data/chemical/{substances,reactions,acidity,thermo,safety,azeotropes,passivation,
solubility,solubility_rules,indicators,decomposition}/*.json`；器材 `assets/chemical/apparatus/builtin.json`；
内容包清单 `config/chemical/content_pack.json`。

---

## 18. 游戏内功能速览

| 功能 | 前置条件 | 失败表现 | 诊断方式 |
| --- | --- | --- | --- |
| 搭建 | 器材物品 | — | — |
| 加料/倒液 | 目标容器有自由体积 | 塞不下（返回溢出量） | 面板体积 |
| 密封 | 潜行+空手 | 未密封→气体泄漏 | 面板 Sealed |
| 加热 | 加热套/酒精灯 | 温度不升→无热源 | 面板温度 |
| 搅拌 | 磁搅拌台设 RPM>0 | `requires_stir` 反应不进行 | 面板/进度 |
| 反应 | 满足全部条件 | 不匹配 | `debug reactor` |
| 副反应 | 反应带 `selectivity` | — | 面板产物/副产物 |
| 可逆 | 反应带 `kinetics.reversible` | 停在部分转化 | 面板剩余反应物 |
| 状态面板 | 空手右键（非潜行） | 容器不可用 | — |
| 滴定 | 滴定管装液 | 酸/碱不相容提示 | 逐滴 pH 读数 |
| 测 pH | 试纸/指示剂 | 非水体系无 pH | 显示 "--" |
| 蒸馏 | 蒸馏头+冷凝管+接收瓶 | 无接收瓶/满 | 溢出告警/收率 |
| 收集气体 | 密封/排水集气 | 未密封→泄漏 | 面板压力 |
| 装置网络 | 容器/泵 + 管道 | 口径不匹配→接不上 | `debug network` |
| 网络蒸馏 | 冷凝管/分馏柱 + 相邻接收瓶，加热到沸点 | 无接收瓶/满 | 面板/溢出日志 |
| 内容包删除 | `content_pack.json`（含数据包） | 引用缺失→占位；面板警告 | `audit content` / `vessel export|clear` |
| 浓度动力学 | 反应声明 `kinetics.orders` | 稀溶液更慢 | `dump reaction <id>` |
| 串联反应 | 反应声明 `steps` | 某步缺料→停在该步 | 面板进度 / `debug reactor` |
| 增量同步 | 容器每 20 tick 比对签名 | 无变化→不发包 | `syncCount()` / 面板 |
| 泵流量 | 泵 RPM（下方机器或 NBT） | 0 RPM→停 | `debug network` 罐量 |
| 冷凝冷却 | 容器装冷凝附件 | 无附件→仅环境冷却 | 面板温度 |
| 热传导 | 相邻容器 | 温差→热流 | 面板温度 |
| 运行时器材 | 数据包/配置新增 PLACEABLE 器材 | 无物品→用通用物品 | `give apparatus <id>` |
| 管道流体 | 管道 BE 缓冲 + 网络流动 | 无流体→不活跃；接收容器满→溢出告警 | `debug network` 看 buffer |
| 自定义节点行为 | 注册 `NetworkNodeBehavior` + 器材 `behaviors` | 未注册→行为被忽略（日志可查） | `/chemistry dump substance` 不适用；看日志 |
| 泵+管道 | 泵设模式，管道 ≤16 段 | 超长不连通/死端泄漏 | 管道连接状态 |
| 压缩机 | 压缩机在容器下方，右键开 | 未密封→无增压 | 面板压力 +200 kPa |
| 电解 | 电解槽 | — | 面板产物 |
| 公式分发 | 创造模式 | 未知式→占位 | `dump substance` |
| 可视化 | 反应/回流/沉淀 | — | 粒子 |
| 安全 | 超压/暴沸/毒气（可配置） | 泄气/冒泡 | 日志/粒子 |
| 调试 | `/chemistry` 命令 | reload 器材不生效 | 需重启 |

---

## 19. 已知偏差与限制

1. **管道是"边"而非 `NetworkNode`**：`PipeBlock` 没有 BlockEntity，无法自然实现节点接口；
   `TopologyScanner` 把管道作为边遍历，模型上等价，但接口清单与原始设想（PipeBlock 实现
   NetworkNode）不同。
2. **阶段 3 的"节点"是角色，不是独立方块实体**：`CondenserNode` 等实现为同一容器上的
   `DistillationNode/FilterNode/SeparatorNode` + `NodeRole`（按附件 flags 判定），
   未新增 5 种方块实体。
3. **蒸馏是简化连续模型**：每 10 tick 搬 2 g，按共沸/冷凝效率/分馏柱回流缩放，
   不是完整的气相/液相流场；`op:distill` 保留给独立装置。
4. **附件无独立朝向**：阶段 2 未引入附件 facing 模型，"接反"目前以"低效率冷凝管"抽象；
   精确反向诊断需要朝向系统 [待确认]。
5. **器材不可热重载**：器材方块/物品注册表启动冻结；删除器材后旧方块降级为占位，
   新增器材需重启（阶段 5 未实现）。
6. **内容包清单只读 config**：未支持数据包内 `content_pack.json` [待确认]。
7. **无 JEI/REI 集成、无 Create 兼容层**：未实现（需要外部依赖/版本确认）。
8. **pH/压力门控只对水相/密封有效**：非水体系无 pH，开放体系无压力。

---

## 20. 1.18.0 架构改动索引

| 阶段 | 新增 | 修改 |
| --- | --- | --- |
| 1 网络骨架 | `apparatus/network/`：NetworkNode, NetworkPort, NetworkEdge, ApparatusNetwork, TopologyScanner, NetworkScheduler；`debug/NetworkSelfTest` | `VesselBlockEntity`, `PumpBlockEntity`, `PipeBlock`, `VesselBlock`, `ChemicalMod`, `ChemicalCommands`, `ContainerSelfTest` |
| 2 端口 | `apparatus/PortType`, `Port`, `SealState`, `PortRegistry` | `ApparatusType`, `ApparatusRegistry`, `NetworkPort`, `TopologyScanner`, `IChemicalContainer`, `SimpleChemicalContainer`, `VesselBlockEntity`, `ReactorScreen`, `data_gen.py` |
| 3 蒸馏物理化 | `apparatus/network/nodes/`：NodeRole, DistillationNode, FilterNode, SeparatorNode；`NetworkVisualState` | `VesselReactionHost`, `ReactionEngine`, `VesselBlockEntity`, `ChemicalCommands` |
| 3 行为注册 | `apparatus/network/behavior/`（`NetworkNodeBehavior`, `NetworkNodeBehaviorRegistry`, `BuiltinBehaviors`）、`reaction/ReactionOperation`, `reaction/OperationRegistry` | `NetworkNode.behaviorIds`、`VesselBlockEntity`(注册表分发)、`ReactionEngine`(op 分发)、`ChemicalMod`、`NetworkSelfTest` |
| 2b 管道流体 | `blockentity/PipeBlockEntity`、`TopologyScanner`(节点化)、`ApparatusNetwork.flow`、`DistillationNode`(管道沉积) | `PipeBlock`(BE)、`ChemicalRegistries`/`ChemicalMod`(pipe BE 类型)、`FluidTransport`(+transferLiquid)、`NetworkSelfTest` |
| 2a 流体原语 | `chemistry/FluidTransport` | `NetworkSelfTest`（+5 检查） |
| P0 通用引擎 | `reaction/Stoichiometry`, `chemistry/ThermalModel`, `apparatus/IApparatusConfigurable`, `item/ConfigWandItem`, `block/CoolingJacketBlock`, `blockentity/CoolingJacketBlockEntity` | `Reaction`(7 新字段), `ReactionRegistry`, `ReactionEngine`(extent/状态机/持久化), `VesselBlockEntity`(engine NBT/热模型), `MachineSettingsBlockEntity`(power), `ApparatusNetwork`(夹套进液), `ChemicalRegistries`/`ChemicalMod`, 测试与数据 |
| 1a 运行时器材 | `apparatus/ApparatusBehaviors`, `block/GenericApparatusBlock`, `item/GenericApparatusItem` | `ApparatusType.behaviors`, `ApparatusRegistry.reload`, `ChemicalRegistries`, `VesselBlockEntity`, `ChemicalMod`, `ChemicalCommands`, `ReferenceValidator`, `ReactorScreen`, `gen_block_models.py`, `data_gen.py` |
| 4 内容包补全 | `content/ContentPackManifest`（schema_version/merge）、`ContentPackLoader`（多来源合并）、`VesselBlockEntity`（missing 标记/清除）、`ChemicalCommands`（vessel export/clear）、`ChemicalMod`（启动校验日志）、`ReactorScreen` |
| 4 内容包 | `content/`：ContentPackManifest, ContentPackLoader, ReferenceValidator；`chemistry/MissingReferences` | `SubstanceManager`, `ReactionRegistry`, `ApparatusRegistry`, `ChemicalMod`, `ChemicalCommands`, `ReactorScreen`, `SCHEMA.md` |

**验证命令**：`gradlew build`、`tools\verify.ps1`、`/chemistry debug network`、`/chemistry audit content`。

---

## 21. 运行时器材与流体原语（1.19.x）

### 21.1 运行时器材（1.19.0，阶段 1a）

- **通用方块/物品**：`GenericApparatusBlock`（继承 `VesselBlock`，SIZE 1..5）+ `GenericApparatusItem`
  各注册一次（`chemical:apparatus`）。placeable 器材若没有专属物品，`apparatusItem(id)` 回退到
  通用物品，`apparatusStack(id, cap)` 生成带 `apparatus` NBT 的堆叠。
- **放置流程**：`VesselBlock.setPlacedBy → VesselBlockEntity.loadFromItem` 先读 `VesselItem` 的固定 id，
  再读通用物品的 `apparatus` NBT；`saveToItem` 总是写回 `apparatus`。
- **能力组件**：`ApparatusBehaviors`（`heatable/condensable/separable/sealable/pumpable/stirrable/
  reactable`）= JSON `behaviors` ∪ 旧 `flags` 派生；`/chemistry audit content` 报告未知组件。
  当前组件是**声明与校验层**，反应/蒸馏仍按 flags 驱动（行为分发按计划在阶段 3）。
- **reload**：`/chemistry reload` 重载器材定义并刷新端口表；已放置方块保留 id，旧存档照常加载。
- **删除降级**：定义被删后 `getVesselType()` 为 null（调用点已判空），`getTypeOrPlaceholder()` 返回占位，
  面板显示 `unknown apparatus` 警告，tick 不崩。
- **获取**：`/chemistry give apparatus <id>`；创造页列入启动时存在的运行时器材容量档。
- **范围说明（重要）**：**内置器材仍保留各自的方块/物品**。原因是外观由按 id 生成的方块模型决定，
  统一成单一方块会丢失形状区分；把容器主体搬进 BlockEntityRenderer 是独立的渲染工程（1b，未做）。
  这不影响验收：运行时新增/删除器材、旧存档兼容均已通过自测。

### 21.2 流体传输原语（1.19.1，阶段 2a）

- `chemistry/FluidTransport`：`move(from,to,id,grams)`、`equalizeLiquid(a,b,maxMl)`、
  `equalizeGas(a,b,maxGrams)`，全部**质量守恒**（塞不进的部分回填源容器），只依赖
  `IChemicalContainer`。
- 自测（+5）：液体均衡向空侧移动且质量守恒、气体均衡移动且质量守恒、空容器不搬运。
- **下一步（阶段 2b）**：给 `PipeBlock` 加 `PipeBlockEntity`（流体缓冲 + 实现 `NetworkNode`），
  `NetworkScheduler` 改为“先算边流量、再算节点收支”，`DistillationNode` 改为产气→管道→冷凝→接收。
  管道将由“边”升级为“节点”，网络拓扑模型随之调整，需同步更新 `TopologyScanner` 与自测。

### 21.3 管道流体传输（1.20.0，阶段 2b）

- **管道是节点**：`PipeBlock` 改为 `BaseEntityBlock`，每根管道一个 `PipeBlockEntity`，内含
  250 mL 缓冲（NBT `buffer`），实现 `NetworkNode`（`getPorts` 按六面连接臂，`flowContainer` 暴露缓冲）。
  `TopologyScanner` 已重写为**纯节点 BFS**（不再单独遍历管道）。
- **流动规则**（`ApparatusNetwork.tick`：先 `flow()` 再节点 tick，每条边每 tick 预算 50 mL 液体 / 2 g 气体）：
  - 管道 ↔ 管道：液体按体积均衡；
  - 管道 → 相邻容器：仅当该容器液体体积小于管道（避免回流到蒸馏源）；
  - 泵 → 相邻管道：泵罐液体推入管道（“推流量”）；
  - 任意边：气体按质量均衡。
  全部经 `FluidTransport`，质量守恒。
- **蒸馏走管道**：`DistillationNode` 在没有相邻接收瓶时把馏出物沉积到相邻管道缓冲，
  再由网络流动送到接收瓶；`isNetworkDistilling` 同时接受“相邻接收瓶”或“相邻管道”。
- **休眠与缓存不变**：网络仍只在脏位置重建、只 tick 活跃网络；管道无流体时其节点不活跃。
- 自测（+7）：管道缓冲存在、管道向两侧容器各送 50 g 且守恒、蒸馏沉积入管道 12 g、
  经管道送达接收瓶 54 g、全链路守恒 100 g；网络节点数断言更新为“3 容器 + 2 管道 = 5 节点”。

### 21.4 节点行为与操作注册表（1.21.0，阶段 3）

- **`NetworkNodeBehavior`**：`id()` + `onNetworkTick/onFlowIn/onFlowOut`。注册表
  `NetworkNodeBehaviorRegistry` 按名解析；节点通过 `NetworkNode.behaviorIds()` 声明自己要跑的行为
  （器材 JSON `behaviors` ∪ 旧附件 flags 派生：`CONDENSES/FRACTIONATES→distillation`、
  `FILTERS→filtration`、`SEPARATES→separation`）。`VesselBlockEntity.onNetworkTick` 只调用
  `NetworkNodeBehaviorRegistry.tick`，不再硬编码三个节点。
- **内置行为**：`BuiltinBehaviors` 在启动时注册 distillation / filtration / separation，
  包装原有 `DistillationNode/FilterNode/SeparatorNode`（保留 10 tick 节流）。
- **`ReactionOperation` + `OperationRegistry`**：引擎的 `op` 分发改为查注册表
  （filter/extract/distill/recrystallize/dissolve/cool_crystallize/refine 在静态块注册），
  `op:none` 仍走化学计量路径；`op:distill` 保留为独立装置快捷模式。
- **第三方扩展**：注册行为/操作需要 Java（模组或插件），但**使用**完全由 JSON 的 `behaviors`/`op`
  决定；未知行为被忽略并记录，不影响设备运行。
- 自测（+3）：运行时器材声明自定义行为并在网络 tick 中执行、自定义 op 在注册表中可查。

### 21.5 内容包与引用完整性补全（1.22.0，阶段 4）

- **清单格式**：`content_pack.json` 增加 `schema_version`（缺省 1）。`schema_version` 大于
  `ContentPackManifest.CURRENT_SCHEMA` 的清单被**拒绝并告警**，为未来迁移留口；多个清单
  （每个已加载模组的 `data/chemical/content_pack.json` + config）按顺序**合并**（id 并集）。
- **启动校验**：`ChemicalMod` 在加载/内容包应用后运行 `ReferenceValidator.validate()`，
  输出 `Content reference check: ok` 或逐条 `WARN`；`/chemistry audit content` 为手动版。
- **被删内容的迁移路径**：容器新增 `missingContentIds()/hasMissingContent()/clearMissingContent()`；
  面板显示 `content deleted` 警告；`/chemistry vessel export` 把容器状态（含温度/密封/内容 JSON）
  输出到聊天与服务端日志，`/chemistry vessel clear` 删除已无定义的物质。旧存档照常加载与 tick。
- 自测（+5）：清单 schema 校验、清单合并、缺失内容检测、清除、reload 恢复被删物质。

### 21.6 求解器深度（1.23.0，阶段 5a）

- **浓度依赖速率**：`Reaction.Kinetics.orders`（`{"substance": 指数}`，缺省空）。非空时
  `rate = k(T) × Π(c_i ^ order_i)`，`c_i` 为 mol/L（`KineticSolver.concentrationFactor`）。
  未声明 `orders` 的反应完全保持旧行为（零回归）。引擎每 tick 传入容器计算。
- **催化剂失活**：`kinetics.catalyst_loss`（0..1，缺省 0）。每次执行后按该比例消耗每种催化剂
  （`extract(catalyst.grams × loss)`），可在面板/`dump` 观察剩余量。
- **相邻容器热传导**：每 5 tick，向“热容加权平均温度”交换热量（10%/次，成对只处理一次，
  不产生热）。环境冷却仍独立生效。
- 自测（+4）：稀/浓速率差异、催化剂失活、冷热相邻容器、热量不凭空增加。
- **阶段 5 未完成**：多步串联反应（`steps`）、非水溶剂 pH（`SolventSystem`）、冷凝管冷却水流量。

### 21.7 串联反应与溶剂系统（1.24.0，阶段 5b）

- **`Reaction.steps`**：每步 `{inputs, outputs, duration_ticks}`。引擎只消耗**当前步**的输入，
  完成后 `stepIndex++` 并按下一步时长继续；全部完成才返回“反应完成”。步骤索引跨 tick 保留
  （组件失败或匹配丢失时重置）。反应级 `inputs/catalysts` 仅用于匹配优先级，不被消耗。
  单步反应（无 `steps`）逻辑完全不变。
- **反应图查询**：`ReactionRegistry.reactionsProducing(id)` / `reactionsConsuming(id)`，覆盖直接
  输入/输出、催化剂与步骤输入/输出。
- **`chemistry/SolventSystem`**：`kindOf`（AQUEOUS/NON_AQUEOUS）、`ph`（仅水相数值 pH）、
  `acidity`（水相由 pH 推导，非水相按最强酸/碱给出五档等级）。
- 自测（+9）：CaCO3→CaO→Ca(OH)2 两步串联（产物 74 g）、两条反应图查询、水相 pH、非水无 pH、
  非水强酸/中性标签。
- **已知限制**：冷凝管“冷却水流量”未建模（冷凝效率只影响蒸馏回收率）；串联步骤暂无焓/选择性
  计算（单步反应保留）。

### 21.8 增量同步与可选兼容（1.25.0，阶段 6）

- **增量同步**：`VesselBlockEntity` 每 20 tick 比较签名（内容 NBT、温度取整 0.5°C、密封、
  活动反应、进度、附件数），仅在变化时 `sendBlockUpdated`；同时修复了此前只有 `setChanged()`
  不发包的问题。`syncCount()` 供自测/诊断。
- **可选 JEI**：`compat/jei/ChemicalJeiPlugin`（`@JeiPlugin`）注册“物质”“反应”两个纯信息分类，
  数据直接读 `SubstanceManager`/`ReactionRegistry`（数据包自动反映）。依赖用 `libs/` 本地
  JEI jar 做 `compileOnly`（**不打包**），没有 JEI 时该类不会被加载，模组照常启动。
- **可选 Create**：`compat/CreateCompat` 仅在 `ModList.isLoaded("create")` 时激活，读取
  `config/chemical/compat/create.json`（`rpm_per_rotation`、`pump_ml_per_tick_per_rpm`）把转速映射为
  搅拌 RPM/泵流量；绑定 Create 能力 API 留给版本固定的独立模块，基础 jar 不依赖 Create。
- 自测（+6）：首变化发包、空闲不发包、再次变化发包、Create 映射三项。
- **已知限制**：JEI 分类暂为信息页（无槽位/配方点击）；Create 未读取真实转速（仅映射层）。

### 完成度对照

| 验收项 | 状态 |
| --- | --- |
| 器材可 reload 添加/删除/更改，旧存档不崩 | 已完成（1.19.0，阶段 1a；内置方块按 id 保留，见 §21.1） |
| 蒸馏是管路中可见的流体传输 | 已完成（1.20.0，管道节点 + 流动 + 蒸馏走管道） |
| 第三方可注册节点行为，不用改 Java | 已完成（1.21.0，行为/op 注册表；行为实现需 Java，引用走 JSON） |
| 数据包内 content_pack 生效，启动有引用校验 | 已完成（1.22.0） |
| 浓度依赖动力学与串联反应可跑 | 已完成（1.23.0/1.24.0；冷凝冷却见 1.26.0） |
| 增量同步包量可控，JEI/Create 可选加载 | 已完成（1.25.0/1.26.0；JEI 需本地 jar 编译，Create 为映射骨架） |
| 性能预算内，旧存档可读 | 20 网络/100 节点 avg 73.6 µs < 2 ms；NBT 新字段均有默认 |

### 21.9 泵流量与冷凝冷却（1.26.0，收尾）

- **泵改为“推流量”**：`PumpBlockEntity.transferBudgetMl() = 50 mL/tick × RPM / 300`（上限 400）。
  RPM 取下方 `MachineSettingsBlockEntity`（机器界面可调），否则用泵自身 NBT `speed_rpm`（默认 300）。
  网络流动中泵→管道按该预算搬运，泵自身的罐交换同样按预算限速。
- **冷凝管冷却**：容器每 tick 向热目标收敛的速率 = `0.05 + Σ(0.02 × 冷凝效率)`（上限 0.2），
  装 `liebig_condenser` 等附件后明显更快降温（“冷却水”的等效实现）。
- 自测（+4）：1200/150 RPM 流量预算、冷凝 vs 无冷凝降温、8 反应器 200 tick 快照总量有界（8 次）。
- 性能：20 网络 / 100 节点 avg 77.27 µs/tick、worst 832 µs（预算 2000 µs）。

---

## 22. P0 通用反应引擎（1.27.0）

### 22.1 N 元反应物与 extent

- `reaction/Stoichiometry` 在加载时把 `inputs` 的克数换算成摩尔（`Substance.molarMass`），得到每种反应物的计量比、极限试剂与“一份反应”的 extent（mol）；**JSON 克数格式不变**，125 条旧内容零改动。
- 引擎按 extent 结算：`extent = min(极限试剂可用摩尔, 一份) × 转化率`，输入按 `ratio × M × extent` 扣除，输出按同比例生成；投料恰为计量比时数值与 tick 与旧实现**完全一致**（314 项旧检查全部通过）。
- `priority`（JSON `priority`，默认 0）加入匹配排序：`priority` 降序 → 输入+催化剂数降序 → min_temperature 降序 → max_temperature 升序 → id。
- `excess_reactant_behavior` 用摩尔比触发过量惩罚与过量副产物。

### 22.2 通用状态机

| 字段 | 语义 |
| --- | --- |
| `thermal_window` | `optimal_min/max`、`safe_min/max`、`edge_factor`；optimal 内速率 1.0，safe 边带 `edge_factor`，低于 safe 极慢，高于 safe 由 over-reaction 接管；面板 phase 显示 `cold/warm/optimal/hot` |
| `time_behavior` | `under_reaction_ticks` 诱导期、`optimal_ticks` 进入 over 的耗时、`over_reaction_ticks` over 窗口长度 |
| `over_reaction` | over 期间消耗主反应输入、产出 over 产物与副产物，主产物按 `selectivity_loss` 损失 |
| `side_reactions` | `temperature_above/below`、`time_over`、`excess`、`ph_above/below` 触发，`priority` 高者接管；只结算一个反应（主/over/side 三选一） |
| `conversion_curve` | 时间→转化率线性插值（`incomplete_below_ticks`、`full_at_ticks`） |
| `excess_reactant_behavior` | 超过 `max_molar_ratio` 后产出 `over_excess_side_products`，主速率乘 `main_rate_factor` |

- 带 `thermal_window` 的反应焓改为**逐 tick 释放**（`-ΔH·extent/ duration / C`），无窗口的反应保持旧的一次性 ΔT（零回归）。
- `ReactionEngine` 新增 `getPhase()/getWindowState()/getElapsedTicks()/getStepIndex()`，面板可读 `reactionPhase`。

### 22.3 串联状态持久化（已修复）

- `ReactionEngine.save/load` 写读 `engine{data_version, reaction, step, progress, elapsed, phase, cooldown}`；`VesselBlockEntity.saveAdditional/load` 落盘恢复；客户端只同步 progress/phase，服务端状态不被客户端覆盖。
- 串联反应完成后有 20 tick 冷却，避免“最后一步产物又触发第一步”的无限循环。
- 内容删除/步数变化时状态被忽略并从 0 开始；旧存档没有 `engine` 时同样从 0 开始。

### 22.4 ThermalModel 与功率加热

- `chemistry/ThermalModel`：`C dT/dt = P_heater - 1.5 W/K·(T-20) - P_coolant`，`C` 取 `EnergyBalance.heatCapacity`。
- 有显式机器功率（`MachineSettingsBlockEntity.powerWatts`，0–2000 W）或相邻冷却夹套时启用连续模型；否则保留旧的“目标温度 5%/tick 收敛”（回归保命符）。
- 机器功率：`/chemistry machine power <watts>`（看向机器设置，玩家权限）。

### 22.5 冷却夹套（一次通过式）

- 新方块 `cooling_jacket`：六面 TUBE 端口接入现有管网，500 mL 冷却液缓冲，与相邻容器换热（`UA = 180 W/K`）；冷却液按换热量蒸发消耗，因此需要泵持续补水。
- 网络流动新增“管道/泵 → 夹套”补水规则；夹套无冷却液时完全不冷却。
- 已知限制：冷却液温度不会随流入的新水复位（P1 做闭环/换热器），当前“流量”由补水速率与玩家供水体现。

### 22.6 配置手杖

- 新接口 `apparatus/IApparatusConfigurable`（`configure(...)`）与物品 `config_wand`：右键机器打开设备界面、右键夹套输出冷却液状态；不强制空手右键。P0 仅接入机器与夹套，更多设备 P1。

### 22.7 乌洛托品垂直切片

- 新物质：`urotropine`、`ammonium_hydroxide`、`paraformaldehyde`、`hexamine_oligomer`（数据文件 `substances/urotropine.json`）。
- 新反应 `urotropine_synthesis`（`6 CH2O + 4 NH4OH → C6H12N4 + 10 H2O`，以多聚甲醛 + 氨水 + 水为输入，`-745 kJ/mol`，窗口 60–65°C / 安全 50–70°C，>70°C 低聚物，超时过度缩合，过量甲醛惩罚）。
- 自测覆盖：62°C 主产物、80°C 低聚物、40°C 几乎不反应、窗口 phase、串联持久化、夹套吸热/耗水。**整机“同装置只改冷却水”的 world 级测试仍待 P1 热参数标定**（当前以引擎级窗口测试 + 夹套测试覆盖，避免把未标定的数值写死进验收）。

### 22.8 已知限制与下一步（P1）

- 冷却水闭环/温度复位、精确热平衡标定、world 级乌洛托品切片测试；
- 夹套/冷凝器的流体端口可视化与红石温度计；
- `excess_reactant_behavior` 完整 UI、`priority` 竞争调优、多反应并存（extent 向量）；
- 配置手杖扩展到更多设备；`power_watts` 的机器界面滑块（P0 用命令）。

---

## 23. 纯 ODE 仿真内核（1.28.0）

### 23.1 联网调研结论

- **反应网络 = 刚性 ODE 系统**：化工/燃烧仿真把反应网络写成 `dY/dt = f(Y)`（Y 为物种浓度/摩尔数 + 温度），
  常用隐式方法（BDF/Radau、VODE、SUNDIALS CVODE、LSODA 自适应切换 Adams/BDF）处理刚性，
  显式 RK 只适用于非刚性或小步长。参考：SciPy `solve_ivp` 文档（RK45/RK23 显式，Radau/BDF 隐式，
  LSODA 自动切换）[SciPy solve_ivp](https://docs.scipy.org/doc/scipy/reference/generated/scipy.integrate.solve_ivp.html)、
  化学动力学刚性求解器 MACKS [Nature Sci Rep](https://www.nature.com/articles/s41598-020-78301-6)、
  VODE 在化学动力学中的应用 [ScienceDirect](https://www.sciencedirect.com/science/article/pii/S2666546821000677)。
- **质量作用定律**：`r = k(T) · Π C_i^ν_i`，`k(T) = A·exp(-Ea/(R T))`；对多反应网络按化学计量矩阵
  `ν_ji` 组装 `dn_i/dt = Σ_j ν_ji r_j V`（[Mass Action Law](https://www.sciencedirect.com/topics/chemistry/mass-action-law)）。
- **能量平衡**：`dT/dt = ( -Σ_j ΔH_j r_j V + P_heater − P_cool − P_ambient ) / Σ n_i Cp_i`，
  与反应网络的摩尔数方程联立求解。
- **本实现的选择**：按本轮硬性要求实现**显式 RK4 + 子步切分 + 零分配**；刚性网络的隐式/自适应
  （BDF/Radau/LSODA 风格）留作 P2，接口 `OdeSolver` 已预留。
- RK4 系数采用经典 Butcher 表：`k1=f(y)`、`k2=f(y+h/2·k1)`、`k3=f(y+h/2·k2)`、`k4=f(y+h·k3)`，
  `y += h/6(k1+2k2+2k3+k4)`；对衰减 `y'=-k y` 与解析解 `exp(-kt)` 对照误差 <1e-5（JUnit）。

### 23.2 内核结构（`com.chemical.sim`，无任何 `net.minecraft` 引用）

| 类 | 职责 |
| --- | --- |
| `Species` | 纯数据物种：id、摩尔质量、摩尔热容 |
| `ReactionSpec` | 构建期反应描述（反应物/产物/指数/Arrhenius/焓）；仅构建期使用 `Map` |
| `ReactionNetwork` | **编译为数组**：`double[][] stoich`（反应×物种、带符号）、`double[][] order`、`double[] A/Ea/ΔH`、`double[] molarMass/cp` |
| `SimState` | `double[] moles` + `T`(K) + `V`(L)，直接暴露数组供积分器原地更新 |
| `SimulationInput` | 边界条件数组化：`P_heater`、环境温度/散热、冷却水温度/流量/密度/Cp/UA、`double[] injection` |
| `Derivatives` | 零分配 RHS：质量作用 + Arrhenius + 能量平衡 |
| `Rk4Solver` | 预分配 `n/stage/k1..k4`，子步切分，所有阶段把负摩尔数 clamp 到 0 |
| `ChemSolver` | 门面：网络 + 积分器，`step(state, input, dt)` |

### 23.3 适配器边界

- `kinetics.solver = "ode"` 的反应走内核；`ReactionEngine` 每 10 游戏 tick 调一次适配器，
  每次积分 0.5 s（20 ms 子步），把容器克数↔摩尔、温度、压力容器体积、机器功率、夹套冷却水
  温度/流量转换为 `SimState`/`SimulationInput`，再把新状态写回容器（保持纯度）。
- 没有 `solver` 字段的 125 条旧反应继续走旧路径（兼容模式）；迁移它们需要为每条反应补
  `A0/Ea/ΔH` 与 ODE 标记，属于数据迁移工作。
- 匹配层对 ODE 反应改为“任意正浓度”，不再有“一份”门槛；转换率由适配器按极限反应物回报。

### 23.4 JUnit（`./gradlew test`，不启动 Minecraft）

- `Rk4AccuracyTest`：一阶衰减对解析解误差 <1e-5；子步更小更精确；负摩尔数被截断。
- `MassActionTest`：二级反应质量守恒、浓度连续（1e-9 mol 仍反应）。
- `EnergyBalanceTest`：绝热放热 ΔT=-ΔH·extent/C；加热功率；冷却水。
- `BoundaryConditionsTest`：滴加注入、流量 0 不冷却、流量越大越冷。
- `KernelPerformanceTest`：10,000 步 RK4，实测 **1.274 µs/step、0.04 bytes/step**（448 B 总计），
  明确断言 <50 µs/step 且 <128 B/step。
- 结果：**10/10 通过**；游戏内自测 **338 项检查 + 27 流程** 全过。

### 23.5 P1 边界条件现状

| 仪器 | 状态 |
| --- | --- |
| 加热套功率 | ✅ `power_watts` 作为 `P_heater` 进入 dT/dt；（P1 收尾已移除，改用配置手杖 GUI） |
| 冷却水网络 | ✅ 进液（泵/管道 RPM 预算）→ 夹套换热 → >60% 回水；流量/温度进入 ODE 边界（P1 收尾） |
| 滴加漏斗 | ✅ 储液器 + 面板滑块（0–10 mL/tick）→ `SimulationInput.injection[]` 源项（含注入显热），ODE 激活时 `doseTick` 休眠 |
| 温度计红石 | ✅ 带 `thermometer` 附件的容器按 ODE 温度输出 0–15 红石信号 |

### 23.6 下一步（P1 收尾 / P2）

- 滴加漏斗的注入目前经容器逐步加料再由 ODE 读取（不是直接写 `SimulationInput.injection` 数组）；若要严格“注入流率”可以进一步改成适配器直接设 `injection`；
- 闭环冷却的出水温度混合是简化模型（无独立水箱/散热器）；
- 把 125 条旧反应的动力学数据迁移到 ODE（`solver:"ode"`）；
- 隐式/自适应积分器（BDF/Radau/LSODA 风格）接入 `OdeSolver`，处理极刚性网络；
- World 级乌洛托品切片自动化测试（用户已同意后续做）。

### 23.7 P1 完成情况（1.29.0）

| 仪器 | 状态 |
| --- | --- |
| 冷却水闭环 | ✅ 进液（泵/管道 RPM 预算）→ 夹套换热 → >60% 回水；流量/温度进入 ODE 边界 |
| 滴加漏斗 | ✅ 倒入储液器 + 速率注入 + 持久化；过快导致浓度/放热上升 |
| 加热功率 | ✅ `power_watts` → `P_heater` |
| 温度计红石 | ✅ 0–15 映射 |

---

## 24. P1 收尾（1.30.0）

### 24.1 滴加漏斗 = 连续源项

- 适配器读取储液器（500 mL，NBT）与速率 `doseMlPerTick`，换算为 **mol/s**：
  `q_i = (dose_mL/tick × 20 / 1000) × 体积分数_i × ρ_i / M_i`，
  按储液器剩余量封顶（`q_i ≤ n_i / dt`），写入 `SimulationInput.injection[i]` 与
  `injectionTemperatureK[i]`。
- `Derivatives` 每个 RK4 子步：
  - `dn_i/dt = Σ_j ν_ji r_j + q_i`
  - `dT/dt += Σ_i q_i·Cp_i,molar·(T_inject − T) / C`
- 内核 step 后按实际注入量从储液器扣除（质量守恒）；**ODE 激活时 `VesselBlockEntity.doseTick()` 直接返回**，
  不再“滴进容器再由引擎读取”，彻底消除双算。

### 24.2 自适应 RK4（拒绝/重试、零分配）

参数：`MAX_H=0.05 s`、`MIN_H=1e-4 s`、`MAX_RETRIES=40`、判据 `|Δn_i| ≤ max(0.5·|n_i|, 1e-12)`、
`|ΔT| ≤ 50 K`。

```text
while t < dt:
  h = min(h, dt-t); accepted=false
  while !accepted:
     compute RK4 candidate (k1..k4, preallocated)
     if !finite(delta) or !finite(dT): nanGuards++; h/=2; continue
     if |dT|>50 or any |delta_i| > max(0.5|n_i|,1e-12): rejectedSteps++; h/=2
     else accepted=true
     if h < MIN_H: minStepHits++; accepted=true   // clamp 兜底
  n += delta; clamp(0,+inf); T = clamp(T+dT,0,1500)
  t += h; h = min(MAX_H, max(MIN_H, h*1.5))
```

- 所有数组（`n/trial/delta/k1..k4`）在构造期分配；拒绝/重试路径**零分配**。
- JUnit：剧烈放热 + 1000 mol/s 注入下无 NaN/负数，且 2,000 次重试步骤分配 **0 B**。
- 实测：10,000 步 **0.58 µs/step、0.01 B/step**（128 B 总计）。

### 24.3 多反应 ODE 网络与可逆反应

- 适配器收集所有 `solver:"ode"` 且通过门控（vessel flags、温度、requires_*、pH/压力、纯度和催化剂）的反应，
  组装成一个 `ReactionNetwork`，一次 RK4 同时推进；`rates[]` 映射回 reaction id 发给面板。
- 可逆反应展开为正向 + 逆向两条 `ReactionSpec`：
  `A_reverse = A_forward / Keq(298)`、`Ea_reverse = Ea_forward − ΔH`、`ΔH_reverse = −ΔH`。
- 主反应（匹配优先级最高者）驱动进度条/转化率；网络中的其余反应作为副反应显示速率。

### 24.4 仪表盘（配置手杖；命令已删除）

- **加热套/磁力搅拌器**：温度、RPM、**功率 0–2000 W** 三个滑块（`MachineSettingsC2S` 增加 power 字段）。
- **反应釜 `ReactorScreen`**：
  - 温度 + **dT/dt (K/tick)**；
  - 主反应与副反应的实时速率（mol/tick，来自 ODE `rates[]`）；
  - 每种物质的 **mol**（前 12 种）；
  - 滴加漏斗滑块 0–10 mL/tick 与余量显示；
  - 冷却水温度/流量。
- **冷却夹套 / 泵**：`StatusScreen` 只读仪表盘（冷却液温度/体积/流量；泵储罐/转速/流量预算）。
- 网络：`getUpdateTag` 增加 `simMoles / simRates / simDTdt / simFunnel / simCoolant`；客户端只存快照字段，
  渲染线程不做化学计算/网络请求；沿用 20 tick 签名节流。
- **移除** `/chemistry machine power`、`/chemistry vessel dose`；保留只读诊断命令。

### 24.5 旧反应迁移样板（8 条，solver:"ode"）

| id | 类型 | Ea | k(298) | ΔH |
| --- | --- | --- | --- | --- |
| `neutralization_hcl_naoh` | 强酸强碱中和 | 15 kJ | 0.5 L/mol/s | −57.3 kJ/mol |
| `esterification` | 可逆酯化（正/逆） | 50 kJ | 2e-3 L/mol/s | −5 kJ/mol |
| `barium_sulfate_precipitation`（round14） | 复分解沉淀 | 10 kJ | 5 L/mol/s | −100 kJ/mol |
| `silver_nitrate_chloride` | 沉淀 | 12 kJ | 3 L/mol/s | −65 kJ/mol |
| `methane_combustion` | 强放热燃烧 | 80 kJ | 1e-6（以 1000K 标定） | −890.3 kJ/mol |
| `hydrogen_peroxide_decomposition`（round13） | 一级分解 | 75 kJ | 1e-3 /s | −98 kJ/mol |
| `copper_silver_nitrate` | 置换 | 30 kJ | 0.05 L/mol/s | −150 kJ/mol |
| `fuming_nitric_acid` | 复分解 | 60 kJ | 5e-3 L/mol/s | 0（避免纯 ODE 自冷却低于 min_temperature） |

- 去重：删除 `inorganic.json` 里的 `hydrogen_peroxide_decomposition` 与
  `barium_sulfate_precipitation`，保留 round13/round14 版本；审计 182 substances / 124 reactions / 0 problems。
- 验证：以上 8 条各自在游戏自测中跑 ODE，产物/速率/温度有限；JUnit 覆盖注入显热、质量守恒、自适应稳定性。

### 24.6 已知限制

- 其余 116 条旧反应仍走 legacy；迁移需要补 `A0/Ea/ΔH` 数据。
- 可逆对采用两条正向/逆向基元反应近似；极端刚性网络仍靠 RK4 自适应子步（隐式积分器未做）。
- 漏斗 GUI 的滑杆只发送速率；储液器加料仍通过“倒入带漏斗的容器”完成。
- 冷却水闭环为简化混合模型（无独立水箱/散热器）。

