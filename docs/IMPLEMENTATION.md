# 化学（Chemistry）模组实现细节与设计接口

> 面向：想读懂、二次开发、写数据包、或对接本模组的开发者。
> 版本：`1.17.0`；Forge `1.20.1-47.4.28`；Java 17；纯 Forge，无 Create / JEI 硬依赖。

---

## 1. 一句话架构

服务端权威的**质量守恒反应仿真器**。所有内容（物质/反应/器材/规则）都是 JSON 数据，
Java 只做通用求解与交互。反应只发生在**放置好的容器方块实体**里，物品栏里的瓶子不会反应。

```
数据(JSON) ──加载──▶ 各 Registry ──▶ VesselBlockEntity ──▶ ReactionEngine ──▶ 容器(质量/温度/压力/pH)
                                                    │                            │
客户端只做显示/输入 ◀──── 周期同步(getUpdateTag) ◀────┘                            └─▶ 存档(NBT)
```

## 1.1 游戏内已实现功能（玩家可见速览）

下面是当前版本在游戏里**实际可玩到**的功能，按"玩家怎么做"描述。

| 功能 | 玩家操作 | 游戏内表现 |
| --- | --- | --- |
| 搭建实验装置 | 放置 99 种器材（59 种可放置容器 + 附件 + 机器 + 管道） | 3D 玻璃/黄铜模型，容器大小随容量档位缩放 |
| 加料 / 倒液 / 舀取 | 拿玻璃瓶右键容器 | 液体注入，质量守恒，体积按密度折算 |
| 密封 / 开盖 | 潜行 + 空手右键（或用塞子） | 气体不再逃逸，状态面板显示 Sealed |
| 加热 | 加热套（右键开设置面板，20–400°C）/ 酒精灯 | 容器温度逐渐趋近设定值，面板实时读数 |
| 搅拌 | 磁搅拌加热套（设转速 0–1200 RPM） | 搅拌桨动画旋转；`requires_stir` 反应才能进行 |
| 化学反应 | 投入反应物，满足温度/搅拌/密封/纯度/pH/压力条件 | 自动匹配反应；进度条推进；放热/吸热改变温度 |
| 副反应 / 产率 | 反应带 `selectivity` + `side_products` | 主产物按收率、副产物按 1-收率生成，质量守恒 |
| 可逆平衡 | 反应带 `kinetics.reversible` | 停在部分转化，剩余反应物保留 |
| 测状态 | 空手右键（非潜行）开**反应器面板** | 物质列表、温度、压力、pH、进度条、超压/暴沸警告 |
| 滴定 | 酸式/碱式滴定管逐毫升滴加 | 每滴显示 pH 数字，越过 7.0 提示"已达终点" |
| 测 pH | pH 试纸/指示剂滴瓶右键 | 显示颜色 + 数值 pH |
| 蒸馏 | 圆底烧瓶 + 蒸馏头 + 冷凝管 + 接收瓶 | 按沸点分离；共沸物上限、分馏柱提纯、冷凝效率、接收瓶满溢出告警 |
| 过滤 / 萃取 / 重结晶 / 精制 | 对应操作反应自动触发 | 固液分离、液液萃取、纯度提升 |
| 收集气体 | 密封集气瓶 / 排水集气 | 气体按理想气体计入，压力升高 |
| 泵 + 管道 | 泵设抽取/注入模式，接玻璃管 | Create 式压力网络：16 段内连通，超长需接力泵，死端泄漏 |
| 压缩机 | 压缩机放容器下方，右键开关 | 上方密封容器 +200 kPa 增压（面板/超压泄气都会计入） |
| 电解 | 电解槽 | 电解水等电解反应 |
| 公式分发 | 创造模式放配方分发器，输入化学式+纯度 | 生成对应物质的瓶子 |
| 可视化 | 无操作（自动） | 反应气泡、回流液滴、沉淀晶体、超压泄气云、暴沸气泡 |
| 安全事件 | 无操作（自动，可配置开关） | 超压泄气、暴沸、毒气、易燃 |
| 调试 | `/chemistry inspect / dump / debug reactor / reload` | 命令行查看/热重载数据 |

---

## 2. 包结构与类清单

```
com.chemical
├── ChemicalMod              入口：加载数据、注册内容、挂事件、clientSetup
├── ChemicalRegistries       DeferredRegister 句柄 + 器材 id→方块/物品映射
│
├── api/                    公共 API（供其他模组）
│   ├── Substance           物质不可变记录（公式/相态/密度/摩尔质量/熔点沸点/颜色/标签）
│   └── SubstanceState      SOLID / LIQUID / GAS
│
├── apparatus/
│   ├── ApparatusType       器材记录（id/形状/容量/容量档/标志/颜色/冷凝效率）
│   ├── ApparatusRegistry   器材 JSON 加载 + parseApparatus + get/getOrFallback
│   └── AttachmentShape     附件"形状→Kind"映射（服务器安全，不引客户端类）
│
├── chemistry/              数据表与求解器
│   ├── SubstanceManager    物质注册/加载/getOrGuess(持久化猜测)/getOrFallback(占位)
│   ├── FormulaParser        "H2O"→元素组成 + 相态启发
│   ├── SubstanceResolver    公式→物质查找
│   ├── AcidityRegistry      酸碱性(pKa/强弱)         ├── ThermoRegistry  比热容
│   ├── PhCalculator         数值 pH（强酸完全电离 / 弱酸 Henderson-Hasselbalch）
│   ├── EnergyBalance        焓 × 热容 → 温度变化
│   ├── PressureModel        理想气体 p=nRT/V（+压缩机增压）
│   ├── Safety               超压泄气 / 暴沸判定       ├── Overflow        接收瓶溢出
│   ├── VisualState          可视状态分类(气泡/回流/沉淀)
│   ├── Titration            滴定终点(pH 越界)
│   ├── AzeotropeRegistry    共沸物  ├── PassivationRegistry 钝化
│   ├── SolubilityRegistry   溶解度  ├── SolubilityRules  Ksp 沉淀规则
│   ├── Indicators           指示剂变色 ├── DecompositionRegistry 热分解
│   └── DilutionSafety       稀释安全(浓酸入水警告)
│
├── container/
│   ├── IChemicalContainer   容器接口（容量/质量内容/温度/密封/纯度/溶解/增压）
│   ├── SimpleChemicalContainer  实现 + NBT 持久化 + fromNbt/serializeNBT
│   ├── ContainerTransfer    倒液/舀取质量守恒转移
│   └── ChemicalContainerCapability  Forge 能力（物品栏瓶子）
│
├── reaction/
│   ├── Reaction            反应记录（完整字段见 §5.2）
│   ├── ReactionRegistry    反应加载 + register + 确定性优先级
│   ├── KineticSolver        动力学：Arrhenius 时长 + 可逆转化率
│   ├── ReactionEngine      核心：匹配/推进/执行单元操作/气体捕获/泄漏/安全
│   ├── VesselReactionHost   容器→引擎环境（标志/加热/搅拌/冷凝效率）
│   └── (GasEffects 为 ReactionEngine 内嵌静态)
│
├── block/ + blockentity/
│   ├── VesselBlock/Entity   放置的容器（附件、温度、增压、引擎宿主）
│   ├── PipeBlock/PipeNetwork 玻璃管（每面独立连接，BFS 16 段压力）
│   ├── PumpBlock/Entity     泵（抽取/注入，1 L 缓冲）
│   ├── HeatingMantleBlock / MagneticStirrerBlock + MachineSettingsBlockEntity
│   ├── CompressorBlock/Entity  压缩机（+200 kPa 增压）
│   └── FormulaBlock         创造模式配方分发器
│
├── item/            GlasswareItem / VesselItem / FormulaBlockItem
├── interaction/     VesselInteractions（所有右键行为，单一 dispatch 链）
├── menu/ + client/  FormulaMenu/Screen、MachineSettingsMenu/Screen、ReactorMenu/Screen
│                    VesselBlockEntityRenderer、PumpBlockEntityRenderer、
│                    AttachmentModels、GlassGeometry、ClientRenderSelfTest
├── network/         ChemicalNetwork（SimpleChannel，2 条 C2S 包）
├── command/         ChemicalCommands（inspect/dump/debug/reload）
└── debug/           ContainerSelfTest / ChemistrySelfTest / WorkflowSelfTest /
                     WorldIntegrationSelfTest / PerfSelfTest / StubHost
```

---

## 3. 核心数据模型：质量优先的容器

所有数量以**克**为准，体积由密度/气体摩尔体积**派生**，容量单位为**毫升**。

- 液体/固体体积：`体积(mL) = 质量(g) / 密度(g/mL)`
- 气体体积：`体积(mL) = 质量/摩尔质量 × 24465`（25°C / 1 atm 理想气体摩尔体积）
- `getFreeVolume() = 容量 - 已占体积`；`insert()` 塞不下的量作为返回值（溢出/损失）

每条内容物附带：
- **纯度 purity**（0..1，化验值）：液体浓度归一化时按质量分数重算；固体是杂质含量；产物不自动为纯
- **溶解态 dissolved**：热溶液中已溶解的固体（冷却后析出）

`SimpleChemicalContainer` 的 NBT 保存：`contents`（id/mass/purity/dissolved）、`temperature`、
`sealed`、`capacity`、`pressureBoostKpa`。所有字段向后兼容（缺省给默认）。

---

## 4. 物质系统

`Substance` 字段：`id / formula / nameEn / nameZh / state / color / density / molarMass /
meltingC / boilingC / flags`。

- `flags` 标签：`acid base salt oxidizer reducer catalyst solvent organic gas toxic flammable corrosive`
- `SubstanceManager.get(id)` → 精确；`getOrGuess(id)` → 未注册则按化学式**猜测**并持久化到
  `config/chemical/substances/generated.json`；`getOrFallback(id)` → 占位物质（保证任何未知 id 都不抛异常）
- 附带规则表：`AcidityRegistry`(pKa/强弱)、`ThermoRegistry`(比热容 J/g·K)、
  `SolubilityRegistry`(20/100°C 内插)、`SolubilityRules`(Ksp)、`DecompositionRegistry`(热分解)、
  `Indicators`(变色点)、`AzeotropeRegistry`(共沸)、`PassivationRegistry`(钝化)

---

## 5. 反应系统

### 5.1 匹配与优先级（确定性）

`ReactionEngine.findMatching()` 按优先级从高到低扫 `ReactionRegistry.all()`：
`输入+催化剂量 降序 → 最小温度 降序 → 最大温度 升序 → id`。匹配缓存：
内容脏标记 / 温度移动 ≥3°C / 每 60 tick 重扫。

### 5.2 `Reaction` 完整字段

| 字段 | 含义 |
| --- | --- |
| `inputs` / `catalysts` | `Amount{id, grams, purity(最低), maxPurity(上限)}` |
| `outputs` / `side_products` | `Amount{id, grams, purity(产物), route(container/neighbor/leak)}` |
| `vessel_flags` | 所需容器标志（REACTOR/MIXES/DISTILLS/CONDENSES/…） |
| `min/max_temperature` | 温度窗 |
| `requires_heat / stir / sealed` | 加热/搅拌/密封条件 |
| `op` | `none`(计量) / `filter` / `extract` / `distill` / `recrystallize` / `dissolve` / `cool_crystallize` / `refine` |
| `duration_ticks` | 固定时长（无 kinetics 时） |
| `exotherm` | 旧式固定温升（无焓时回退） |
| `enthalpy_kj_per_mol` | 每摩尔"按克数书写的反应"焓变，负=放热（优先于 exotherm） |
| `kinetics` | `{order, rate_constant_per_s, activation_energy_kj_per_mol, reversible, equilibrium_constant, catalyst_factor, stir_factor}` |
| `conditions` | `{minPh, maxPh, minPressureKpa, maxPressureKpa}` 门控 |
| `selectivity` + `side_products` | 主产物收率 0..1，余量进副产物 |

### 5.3 执行流程（每 10 tick 一步）

`tick()`：安全步（超压泄气/暴沸）→ `refreshMatch` → 按 `KineticSolver.durationTicks` 推进
`progress` → 到时长后 `execute()`：
1. `conversion = 可逆 ? Keq/(Keq+1) : 1.0`
2. `heatDelta = EnergyBalance.temperatureDelta × conversion`（在扣除反应物**之前**算）
3. 扣反应物 `grams × conversion`；产主产物 `× conversion × selectivity`、副产物 `× conversion × (1-selectivity)`
4. 应用温度（钳 0–1500°C）

### 5.4 单元操作

- `distill`：按沸点分离最低沸点液体到邻接接收瓶；共沸物上限、分馏柱(FRACTIONATES)提纯、冷凝效率缩放、接收瓶溢出告警
- `filter`：固液分离（液体移到邻接容器，固体留下）
- `extract`：非水液体萃取到邻接容器
- `dissolve` / `cool_crystallize` / `recrystallize` / `refine`：溶解/冷却结晶/重结晶/精制（纯度提升）
- 气体产物：`route:"leak"` 或密封捕获；`captureGas` 排水集气

---

## 6. 能量 / 压力 / pH / 安全

- **能量**：`ΔT = -ΔH(×1000) × 反应摩尔数 / Σ(质量×比热容)`；比热容缺省按相态（液 4.18 / 固 0.9 / 气 1.0 J/g·K）
- **压力**：`p = nRT/V + 压缩机增压`（仅密封时有值）；`Safety.vent` 超限泄气（目标气压 = 限值 − 增压）
- **pH**：强酸完全电离 `-log10([H+])`、强碱 `14+log10([OH-])`、弱酸/弱碱 Henderson-Hasselbalch；非水体系无 pH
- **安全开关**：`data/chemical/safety.json`（压力限值、超压/暴沸/毒气/腐蚀开关），`config/chemical/safety.json` 覆盖
- **可视化**：`VisualState` 分类 → 反应气泡/回流液滴/沉淀晶体粒子

---

## 7. 器材与方块

- 器材由 JSON 描述（`shape` 决定 3D 几何族），`flags` 决定行为：
  `PLACEABLE / ATTACH / MEASURES / CAN_HEAT / REACTOR / MIXES / MANTLE / STIRRER / PUMP / PIPE / COMPRESSOR / …`
- **容器**（PLACEABLE + capacity>0）：`VesselBlock` + `VesselBlockEntity`，大小随容量档位缩放
- **附件**（ATTACH）：挂接在容器颈口，归父容器所有（拆容器一起掉落，物品不携带）
- **机器**：加热套/搅拌台（共享 `MachineSettingsBlockEntity`，温度/转速可设定）；压缩机（开关式 +200 kPa）
- **管道**：`PipeBlock` 每面一个布尔属性，`PipeNetwork` BFS，泵推 16 段，超长需接力泵，死端泄漏
- 渲染：`GlassGeometry` 即时模式原语（盒/锥/球/环/齿轮）；`AttachmentModels` 按形状渲染，附件 id 再细分
  （空气/直形/球形/蛇形冷凝管、圆筒/梨形/恒压分液漏斗、带温度计口的蒸馏头）

---

## 8. 交互（`VesselInteractions`）

单一 `handle()` dispatch 链，按优先级：
放置/拆卸 → 密封/开盖 → 滴定管滴加 → 倒液/舀取 → 稀释安全 → 指示剂 → 加热/搅拌 → 空手开状态面板。
**不变量**：`use()` 永不返回 `null`（否则原版 `ServerPlayerGameMode` 会 NPE）；拿方块物品时返回 PASS 以允许贴管放置。

---

## 9. UI 与网络

| 界面 | 菜单类 | 说明 |
| --- | --- | --- |
| 反应器状态 | `ReactorMenu`/`ReactorScreen` | 只读：物质/温度/压力/pH/进度/警告，空手右键打开 |
| 机器设置 | `MachineSettingsMenu`/`MachineSettingsScreen` | 温度/转速滑条 |
| 配方分发 | `FormulaMenu`/`FormulaScreen` | 创造模式输入化学式+纯度 |

- 网络 `ChemicalNetwork`（`SimpleChannel`，协议 "1"）：2 条 C2S 包（公式、机器设置），均服务端校验距离
- 同步：`VesselBlockEntity.getUpdateTag()` 携带容器/附件/反应进度/当前反应；`markForSync()` 节流到每 20 tick
- 服务端权威：仿真只在服务端跑，客户端只读快照

---

## 10. 命令（`/chemistry`）

| 命令 | 作用 |
| --- | --- |
| `inspect` | 手持物品 + 所视容器状态 |
| `dump substance <id>` | 物质完整定义（含酸碱性/比热容） |
| `dump reaction <id>` | 反应完整定义（含动力学/焓/选择性） |
| `debug reactor` | 所视容器进度/附件/pH/压力 |
| `reload`（权限 2） | 热重载数据表（**器材除外**，方块/物品注册表启动即冻结） |

---

## 11. 设计接口（二次开发/其他模组对接）

```java
// 注册物质（也可 JSON）
SubstanceManager.register(new Substance(...));

// 注册反应（也可 JSON；register 会自动重建优先级）
ReactionRegistry.register(new Reaction(...));

// 注册器材（数据驱动为主）
ApparatusRegistry.register(new ApparatusType(...));

// 查询容器能力
itemStack.getCapability(ChemicalContainerCapability.CAPABILITY).ifPresent(c -> ...);

// 查询反应器（只读快照字段）
vessel.getReactionProgress(); vessel.getActiveReaction();
vessel.getContainer().getContents(); getTemperature(); isSealed(); getPressureBoostKpa();
```

扩展新机制最常用的四个入口：
1. **新反应** → `data/chemical/reactions/*.json`（无需 Java）
2. **新物质/规则** → `data/chemical/substances|acidity|thermo|.../*.json`
3. **新器材** → `art/data_gen.py` APPARATUS + `art/mcgen.py` 形状 + `art/gen_block_models.py` 模型
4. **新交互** → `VesselInteractions.handle()` 加一个方法并入 dispatch 链

---

## 12. 性能设计

- 固定仿真步长 10 tick；容器空且无热源时**完全休眠**
- 反应匹配缓存（脏标记 + 60 tick 重扫）；`PhCalculator`/`EnergyBalance` 按需计算不缓存
- 实测（`PerfSelfTest`）：20 个活跃反应器 = **20.30 µs/tick/反应器**（预算 2000 µs，~100 倍余量）；
  单反应器空转 8.4 µs/tick
- 同步节流 20 tick，只发变更；渲染用即时模式原语，无逐帧模型分配

---

## 13. 关键常量与不变量

- 理想气体摩尔体积 24465 mL/mol（`Substance.GAS_MOLAR_VOLUME_ML`）
- 管道压力距离 16 段（`PipeNetwork.MAX_PRESSURE_DISTANCE`）
- 温度范围：室温 20°C；机器 20–400°C；反应器温度钳 0–1500°C
- 容量档位：100/500/1000/5000/10000 mL（大小随档位缩放）
- 质量守恒：audit 强制 inputs ↔ outputs（及 side_products）原子守恒，误差 >5% 报警
- 未知 id 一律 `getOrFallback` 占位，任何代码路径不得抛异常

---

## 14. 数据文件速查

| 路径 | 内容 |
| --- | --- |
| `data/chemical/substances/builtin.json` | 178 物质 |
| `data/chemical/reactions/*.json` | 125 反应（注册表去重后 121） |
| `data/chemical/{acidity,thermo,safety,azeotropes,passivation,solubility,solubility_rules,indicators,decomposition}/*.json` | 规则表 |
| `assets/chemical/apparatus/builtin.json` | 99 器材 |
| `config/chemical/` | 用户覆盖（含 `substances/generated.json`、`safety.json`） |

完整字段参考见 [docs/SCHEMA.md](SCHEMA.md)；验收/测试清单见 [docs/TESTING.md](TESTING.md)；
架构说明见 [docs/ARCHITECTURE.md](ARCHITECTURE.md)；里程碑见 [docs/PLAN.md](PLAN.md)。
