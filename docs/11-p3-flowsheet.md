# 11 P3 流程仿真（Flowsheet）

[文档库首页](README.md) · 上一章：[10 实验剧本](10-thermal-demo.md) · 附录：[P3.4 里程碑报告](p3/p3.4-report.md)

> 适用版本：`chemical-1.35.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-05

本章说明 P3.1–P3.4 建立的分层流程仿真：纯 Java 的 core 契约与实现、世界装置图如何编译成
PortGraph、顺序求解器与 Wegstein 回收环、5 个连续设备（CSTR/闪蒸/换热器/储罐/加热器）、第一条
乙酸乙酯完整产线，以及测试、证据与已知限制。P3.4 只做**稳态/固定步长**流程，动态批次反应仍由
[03 仿真内核](03-simulation-kernel.md) 的 ODE 网络负责，两者共用同一套反应数据与速率内核。

## 11.1 分层架构与硬边界

```
data/*.json  ──►  SubstanceManager / ReactionRegistry  ──►  chemistry.DataSpeciesCatalog
                                                               │  SpeciesDescriptor + 守恒门
                                                               ▼
core/species  core/thermo  core/stream  core/flowsheet  core/unitop
        ▲             ▲            ▲             ▲            ▲
        └──── 纯 Java 契约层（按包依赖，不 import net.minecraft）────┘
                                                               │
apparatus/flowsheet: FlowsheetCompiler / FlowsheetScheduler / WorldFlowDevice / ProcessUnits
                                                               │
blockentity/ContinuousProcessBlockEntity ──► menu/ProcessMenu ──► client/ProcessScreen
```

| 层 | 位置 | 职责 | 是否允许 Minecraft |
| --- | --- | --- | --- |
| 数据 | `data/chemical/**`、`assets/chemical/apparatus/**` | 物质/反应/器材/热力学数据 | 否（JSON） |
| 契约 | `com.chemical.core.{species,thermo,stream,flowsheet,unitop}` | 稳定接口、单位契约、纯 Java 模型 | **禁止** |
| 适配 | `com.chemical.apparatus.flowsheet`、`chemistry.DataSpeciesCatalog` | 世界图→PortGraph、Holdup 同步、ODE 速率注入、单位换算 | 是 |
| 表现 | `block/ContinuousProcessBlock`、`blockentity/ContinuousProcessBlockEntity`、`menu/ProcessMenu`、`client/ProcessScreen` | 方块/存档/面板/同步 | 是 |
| 调度 | `apparatus/flowsheet/FlowsheetScheduler` | 固定步长、dirty 重编译、未加载暂停 | 是 |

**核心不变量**：

1. `core/**` 不 import `net.minecraft`；由 `ThermoAdapters`、`WorldFlowDevice`、`ProcessUnits` 在边界转换。
2. 流股是**流率**（`MaterialStream`，mol/s），持留是**存量**（`Inventory`，mol），二者永不混用。
3. 每个设备一次 `evaluate(DeviceContext)` 读入流股、更新持留/输出流，失败时返回
   `DeviceException`/`SolveReport`，不让世界容器半更新（`WorldFlowDevice` 的 begin/evaluate/commit 三段式）。
4. 设备不知道反应网络；CSTR 通过注入的 `CstrReactionModel` 回调取得 mol/s 净生成速率。
5. 所有失败都是**可见诊断**（代码 + 消息 + 设备 id），不静默 clamp 或伪造分流。

## 11.2 单位契约

P3 core 统一使用 SI 形式（`com.chemical.core.Units`），GUI/存档边界才转成游戏单位：

| 量 | core 单位 | 游戏侧显示 | 转换 |
| --- | --- | --- | --- |
| 物质量 | mol | 克数 / mL | 除以摩尔质量 / 密度 |
| 摩尔流率 | mol/s | g/s 或 mL/s | ×摩尔质量 |
| 质量 | kg | g | ×1000 |
| 体积 | m³ | L / mL | `Units.litresToCubicMetres` / `millilitresToCubicMetres` |
| 温度 | K | °C | `+273.15` |
| 压力 | Pa | kPa | `/1000` |
| 能量 / 功率 | J / W | J / W | — |
| 摩尔焓 | J/mol | kJ/mol | `/1000` |
| 时间 | s | game tick | 1 tick = 0.05 s；固定步 **10 tick = 0.5 s** |

- `Units.requireFinite/requireKelvin` 拒绝 NaN/Inf 与非正温度，core 代码不允许把非有限值写回容器/NBT。
- 固定步 `FlowsheetScheduler.STEP_TICKS = 10`、`FIXED_STEP_SECONDS = 0.5`；一个 tick 最多补
  `MAX_SUBSTEPS_PER_TICK = 4` 步，超出部分丢弃并产生诊断，防止服务器卡顿后的无界补算。
- 模拟时间只随**完成的 game tick** 前进，不读墙钟，因此相同输入逐 tick 可复现（自检直接断言
  `delta = 0`）。

## 11.3 核心契约与实现

| 包 | 关键契约 | 主要实现 / 数据 |
| --- | --- | --- |
| `core.species` | `SpeciesId`、`Phase`、`FunctionalGroup`、`MolecularGraph`、`PropertyValue`、`SpeciesDescriptor`、`SpeciesCatalog` | `chemistry.DataSpeciesCatalog`（把 182 种物质映射为 descriptor，旧 JSON 缺字段仍可加载）；`core/species/impl/DataSpeciesCatalog`、`ConservationValidator` |
| `core.thermo` | `HeatCapacityModel`、`VaporPressureModel`、`EnthalpyService`、`EnergyBalanceModel`、`ActivityModel`、`VleModel` | `TableHeatCapacityModel`、`AntoineVaporPressureModel`、`IdealEnthalpyService`、`IdealEnergyBalanceModel`、`RaoultVleModel`；`data/chemical/properties/*.json` 提供 water/ethanol/ethyl_acetate/benzene/toluene 的 Antoine、液相 Cp、汽化焓、生成焓 |
| `core.stream` | `MaterialStream`/`MutableMaterialStream`（mol/s）、`Inventory`（mol）、`StreamTable`、`EnergyFlow` | `ArrayMaterialStream`、`ArrayInventory`、`SimpleStreamTable`（数组、稀疏、零分配读取） |
| `core.flowsheet` | `PortSpec`/`PortEdge`/`FlowDevice`/`DeviceContext`/`SolveReport`/`Flowsheet`/`FlowSolver`、`DeviceException`、`Diagnostic` | `CompiledFlowsheet`、`PortGraphBuilder`、`SequentialSolver`、`RecycleSolver`、`DirtyState` |
| `core.unitop` | 8 个纯 Java 单元操作，全部实现 `FlowDevice` | `MixerDevice`、`SplitterDevice`、`TankDevice`、`PumpDevice`、`HeaterDevice`、`HeatExchangerDevice`、`CstrDevice`、`FlashDrumDevice`；失败码见 `UnitOpDiagnostics` |

热力学是 **tier-1 理想模型**：Cp 用常数/分段表，Antoine 只在声明的有效区间内使用，
Raoult 定律做泡点/露点/等温闪蒸；缺数据或超范围时返回 `Optional.empty`/抛
`MissingThermoDataException`，绝不外推或静默 clamp。反应热已包含在物种生成焓里，设备只做
`H_out = H_in ± Q`，不重复加反应热。

## 11.4 世界装置图 → PortGraph

1. **世界图**：容器、管道、泵、冷却夹套与连续设备都暴露六面 TUBE 端口，`TopologyScanner`/`NetworkScheduler`
   先把它们发现成 `ApparatusNetwork`（与 P2 管网完全同一套）。
2. **编译**：`FlowsheetCompiler` 把每个节点包装成 `WorldFlowDevice`，端口按方块面命名
   （`north/south/east/west/up/down`），边来自端口配对；`PortGraphBuilder` 校验：
   端口存在、方向 `OUT→IN`、类型兼容、edge id 不重复、同一端点多条连接策略、自环开关。
   失败返回 `SolveStatus.INVALID_TOPOLOGY` + 逐条 `Diagnostic`，不抛异常。
3. **定向**：世界图是无向的，顺序流程需要无环方向。编译器对节点建立确定性全序（泵的吸入子树
   far→near、泵居中、排出侧 near→far），每条边从较小键指向较大键，因此不可能产生有向环。
   泵的边按物理朝向定向：所选吸入口流入泵，其余邻居为排出；回收线因此形成一条经原料罐的
   反向边，由求解器的 Wegstein 回收环收敛。
4. **dirty**：拓扑变化（方块放置/破坏）标记 `topologyRevision` 并重建图；仅参数变化标记
   `parameterRevision` 并原地重解；空闲网络休眠。
5. **自检计数**：基础装置（2 容器 + 1 泵 + 1 管道）编译成 **4 设备 / 3 边**、
   `CONVERGED iterations=1`；P3.4 GUI 产线 **8 设备 / 8 边**（6 vessel + 2 pump）。

## 11.5 求解器

`SequentialSolver`（顺序模块法）：

- **无环**：按拓扑序一次 evaluate。
- **单回收环**：`RecycleSolver` 的 Wegstein 加速（默认 100 次、容差 1e-10、阻尼 0.5、
  `q ∈ [−5, 0.99]`；非有限/过短割线回退阻尼迭代）。
- **多环**：有限差分数值 Jacobian + 高斯消元的阻尼 Newton（小规模系统），可配置迭代/容差/阻尼。
- 热启动：边流股与设备持留跨 solve 复用，改参数后通常一个 pass 收敛。
- 结果：`SolveReport(status, iterations, residual, elapsedNanos, failedDevices, diagnostics)`，
  状态 `CONVERGED / MAX_ITERATIONS / DEVICE_FAILED / INVALID_TOPOLOGY / PAUSED_UNLOADED`；
  公共 API 不因设备/拓扑/数值问题抛未捕获异常。

`FlowsheetScheduler`：

| 行为 | 规则 |
| --- | --- |
| 固定步 | 每 10 game tick 求解一次 0.5 s；tick 数只随完成的 tick 增加 |
| 补算上限 | 每 server tick 最多 4 个固定步，超出丢弃并记诊断 |
| 拓扑变化 | 下一个固定步前重编译，保留每设备 `holdup` |
| 参数变化 | 立即重解（GUI 改温度/压力/RPM 后 `/chemical flowsheet` 能看到新解） |
| 未加载 | 任一必需设备所在区块未加载 → 整网络 `PAUSED_UNLOADED`，保留 Holdup、不强制加载；区块恢复后校验拓扑继续 |
| 空闲 | 无变化/无流动时休眠，不推进固定步 |
| 模式 | 默认 **OBSERVE**（只求解/报告，不搬物料）；`/chemical flowsheet commit true` 交给设备模型真正输运，并暂停旧管网 flow pass |

## 11.6 连续设备（5 个方块 / 8 个 core 单元操作）

| 方块 id | 容量 | 端口约定 | 参数 | 对应 core 设备 |
| --- | ---: | --- | --- | --- |
| `chemical:cstr_reactor` | 4000 mL | 每个连接面都是进料；其余连接面为溢流出口（出口组成=持留组成） | 目标温度、控制器上限 W、压力 | `CstrDevice` + `WorldCstrReactionModel` |
| `chemical:flash_drum` | 2000 mL | `up` 面为气相出口，其余出口为液相；所有入口为进料 | 温度、压力（真空） | `FlashDrumDevice` + `RaoultVleModel` |
| `chemical:heat_exchanger` | 1000 mL | 所有入口为工艺流，所有出口为工艺出口；冷却剂走壳程设置 | 冷却剂温度/流量、UA W/K | `HeatExchangerDevice`（逆流 LMTD，能量闭合） |
| `chemical:process_tank` | 10000 mL | 六面 TUBE，按液位吸收/排出 | 设计流量 | 通用储罐行为（`ArrayInventory`） |
| `chemical:process_heater` | 1000 mL | 入口工艺流 → 出口工艺流 | 热负荷 W | `HeaterDevice`（定热负荷，出口温度由焓服务反解） |

- CSTR 的 ODE 耦合：`WorldCstrReactionModel` 按与批次容器相同的注册表/门槛规则筛选反应
  （ODE kinetics、vessel flags、温度窗口、热/搅拌/密封、催化剂存在、可逆产物侧），调用
  `OdeReactionAdapter.ratesMolPerSecond` 取净 mol/s；内核缓存复用，一个子步一次导数评估。
  CSTR 支持的 flags 是 `REACTOR`/`MIXES`；加热/搅拌/密封在连续模式下恒为真。
- 闪蒸：VLE 数据只覆盖部分物种，没有 Antoine 数据的物种（无机酸/催化剂等）按**不挥发**随液相离开，
  不会让整个闪蒸失败；单相进料抛 `FLASH_SINGLE_PHASE`（诊断包含 T/P/组成/流量），缺失数据抛
  `FLASH_NOT_AVAILABLE`，非 0<β<1 抛 `FLASH_INVALID_SPLIT`。
- 换热器：给定 `duty_w` 或 `ua_w_per_k`，逆流对数平均温差迭代求两侧出口温度，
  `H_hot,out = H_hot,in − Q`、`H_cold,out = H_cold,in + Q`，能量闭合；不收敛报诊断。
- 加热器：`Σ out ṅh(T_out) = Σ in ṅh(T_in) + Q`；tier-1 模型不跨相变（相变交给闪蒸），
  超出物性区间报错而不外推。
- 储罐：有限摩尔容量，候选向量先算后提交；超容 `TANK_OVERFLOW`，抽空 `TANK_INSUFFICIENT_HOLDUP`。
- 面板：`ProcessScreen`（300×176）显示参数行（当前值随 `-`/`+` 实时刷新）与 metrics/diagnostics
  两栏；`ContinuousProcessBlockEntity` 的 `getUpdateTag` 只同步瞬时面板，`saveAdditional` 只存
  `settings/container/holdup`，重进存档后面板仍能恢复。

## 11.7 第一条产线：乙醇 + 乙酸 → 乙酸乙酯

### 流程与设备

```
原料罐 --进料泵--> 加热器 --> CSTR(80 °C) --> 闪蒸 1(20 °C, 真空) --气相--> 闪蒸 2(20 °C, 真空)
   ^                                              | 液相                     | 气相 --> HX --> 产品罐
   +---------------------- 回收泵 ----------------+                          | 液相(回流) --> CSTR
```

- GUI 验收用的 8 方块版本：原料罐、进料泵、加热器、CSTR、闪蒸、回收泵、HX、产品罐；
  `/chemical flowsheet` 报 `devices=8 (6 vessel, 2 pump, 0 pipe, 0 jacket) edges=8`、`CONVERGED`。
- 自动化产线自检（`ProductionLineSelfTest`）在 GUI 版基础上加**第二级闪蒸**、回流泵与对照组废液罐，
  一次放置 6 条线并行：主回收线、回收关闭对照、重复线（确定性）、等摩尔进料、CSTR 72 °C、
  短停留时间。
- 进料：乙醇:乙酸摩尔比 1:3（乙酸过量），H₂SO₄ 5 g/46 g 乙醇；原料罐 8000 mL；CSTR 3 L
  **80 °C 平衡液预充**（自检可从平衡态启动）；闪蒸 20 °C 真空。
- 闪蒸压力由**起泡点跟踪控制器**每个固定步设定为当前 CSTR 液起泡点的 93–95%，第二级为第一级
  气相起泡点的 90%（不是硬编码产品组成）；两级都是同一套 tier-1 Raoult/Antoine 平衡级。

### 指标口径（全部由模型状态计算）

| 指标 | 定义（摩尔基准，除非注明） | 读数 |
| --- | --- | --- |
| 单程转化率 `Xsp` | `1 − x_ethanol(CSTR 出口)/x_ethanol(CSTR 进料)`，从求解后的边流股读取 | **0.7069** |
| 总流程转化率 `Xov` | 整线反应消耗的乙醇 / 初始装料乙醇 | **0.4076** |
| 收率 `Y` | 产品罐回收的乙酸乙酯 / 初始装料乙醇（mol 与 g 双口径） | **8.03 mol%（246.8 g）** |
| 选择性 `S` | 生成的乙酸乙酯 / 消耗的乙醇（数据反应 1:1 化学计量） | **1.0003** |
| 纯度 `P` | 产品罐中乙酸乙酯质量 / 产品罐总质量 | **92.76 wt%** |

产品罐：**266.02 g**（酯 246.77 g、乙醇 13.27 g、水 5.99 g、酸/催化剂 0.00 g）。

### 两级闪蒸组成（主回收线）

| 级 | 进料（摩尔分数） | 气相 | 液相 | 气相酯纯度 |
| --- | --- | --- | --- | ---: |
| 闪蒸 1 | 乙酸 0.520、乙醇 0.039、酯 0.206、水 0.209 | 乙醇 0.088、酯 0.710、水 0.202 | 酸 0.554、乙醇 0.036、酯 0.174、水 0.209 | **89.08 wt%** |
| 闪蒸 2 | 乙醇 0.088、酯 0.710、水 0.202 | 乙醇 0.079、酯 0.823、水 0.099 | 回流液：乙醇 0.096、酯 0.600、水 0.303 | **93.08 wt%** |

第一级气相 89.08 wt% 低于 90 wt%，第二级把气相提到 93.08 wt%、回流液 84.22 wt% 返回 CSTR；
产品 92.76 wt% 是两级平衡级 + 回流共同作用的结果，不是截断或硬编码。闪蒸 1 压力 5.75 kPa、
β₁=0.060；闪蒸 2 压力 7.18 kPa、β₂=0.495。

### 回收开/关对照

| 指标 | 回收 ON（主） | 回收 OFF（对照） |
| --- | ---: | ---: |
| 产品罐 | 266.0 g | 280.9 g |
| 产品纯度 | 92.76 wt% | 92.15 wt% |
| 线内可回收酯 | **2289.8 g** | 1214.4 g |
| 废液罐 | — | 5853.6 g（含乙醇 203.2 g、酯 1547.6 g） |
| 闪蒸液相去向 | 回收泵 → 原料罐 | 废液罐 |

回收关闭时单程转化率看起来更高（0.7949），但那是因为未反应物被直接排掉；按“线内保留的酯 + 未反应
乙醇”比较，回收线多保留 **1075.4 g 酯**。两条线都通过元素/质量守恒与催化剂失活有界检查
（H₂SO₄ 497.35 → 493.30 g，失活的 4.06 g 是唯一允许的汇）。

### 守恒、确定性与敏感性

- 非催化剂 C/H/O/S 元素守恒与质量平衡逐条 PASS；催化剂失活是显式数据行为，单独作为有界汇检查。
- 固定步确定性：两条相同线 `worst species delta = 0.000e+00 g`、`CSTR T delta = 0.000e+00 K`。
- 保存重进：CSTR 持留 3005.13 g / 80.00 °C、产品罐产品完整恢复，重载后重新编译并求解。
- 敏感性（同一 100 s 窗口）：等摩尔进料 Xsp=0.5701、P=82.57 wt%；CSTR 72 °C Xsp=0.6310、
  P=85.91 wt%；短停留时间 Xsp=0.6885、P=88.26 wt%。方向与物理一致：温度/停留时间降低 →
  单程转化率与纯度下降；乙酸过量 → 转化率与纯度提高。

### GUI 实机读数（与自动化口径分开）

真实客户端（§13/§14，`tools/gui_test/evidence/line/**`）验收的是 **8 方块单级闪蒸**版本：
产品罐最终 2530.18 g、纯度 **86.19 wt%**、Xsp 成对采样 0.752–0.803、Xov 0.8412；
保存重进后参数/持留/Holdup 恢复；ProcessScreen 的 metrics/diagnostics 与参数值标签在 §14 复测通过。
GUI 世界没有重建两级闪蒸，因此 **92.76 wt% 只由 `ProductionLineSelfTest` 自动化口径给出**，
不要把它说成 GUI 实测值。

## 11.8 生存用途：`chemical:protective_coating`

- 配方（无序合成）：`minecraft:iron_ingot` + 容器中的 **10 g `ethyl_acetate`**（`chemical:substance`
  配方类型，按容器内物质扣料）→ **2 × `chemical:protective_coating`**。
- 进阶材料：`chemical:flash_drum` 与 `chemical:heat_exchanger` 的配方把保护涂层作为核心件
  （其余为铁/铜/玻璃），因此产线设备需要先跑通酯化；`data/chemical/advancements/protective_coating.json`
  记录该进度。
- 配方与进度只做数据/服务端校验（自检断言配方加载、耗酯、拒空容器、产 2 个），**未在 GUI 中手工合成验证**。

## 11.9 测试、命令与证据

### 自动化

| 层 | 覆盖 | 结果 |
| --- | --- | --- |
| JUnit（`./gradlew test`） | P3 新增 203 项（core 195：species 29、thermo 56、stream 19、flowsheet 32、unitop 56、Units 3；及 `SubstanceIngredientTest` 6、`ContinuousRatesApiTest` 2）+ 原有 38 项 | **241/241** |
| 无头自测 `verify.ps1 -SkipClient` | 全部游戏内检查 + 29 条 walkthrough | **822 checks / 29 WF / 0 FAIL** |
| 其中 P3.3/P3.4 | `FlowsheetSelfTest` **48**、`ContinuousUnitSelfTest` **45**、`ProductionLineSelfTest` **74** | 全 PASS |
| 数据审计 | 182 substances / 123 reactions | 0 problems / 0 warnings |
| 客户端冒烟 | 主菜单 + 19 项渲染检查 | 全过（历史运行，P3.4 未把 ProcessScreen/设备加入 ClientRenderSelfTest） |

关键自检读数：60 RPM 设计流量 200 mL/s、300 RPM 1000 mL/s 且水从 A 容器输运到 B 容器；
CSTR X=0.3368（手算 0.3440，差 0.0072）且低于批次平衡 0.6312；闪蒸 β=0.832、气相富乙醇
（y=0.534 vs x=0.332）、物料平衡差 0.002 g；换热器热侧 Q=11975 W vs UA/LMTD 11974 W；
加热器温升 5.98 K vs 预期 5.98 K；产线指标见 §11.7。

### 命令

```powershell
/chemical flowsheet [info|devices|edges|report|diagnostics]   # 看向产线任一设备
/chemical flowsheet compile                                   # 强制重编译拓扑
/chemical flowsheet commit true|false                         # 观察/提交输运
/chemical stream                                              # 边流股摘要（mol/s、g/s、T、P、组分数）
```

### GUI / 专用服务器证据

- `tools/gui_test/evidence/line/`：79 张截图 + `latest.log` + `run.json` + `world-state.json` +
  `measurements.json`；8 设备/8 边的真实 GUI 参数修改、commit 输运、保存重进。
- `tools/gui_test/evidence/line/reverify/`：27 张截图 + `run.json`；ProcessScreen metrics/diagnostics、
  参数当前值、泵 20 RPM 显示三项修复的复测。
- 记录与未验证项见 [P3 GUI 测试计划 §13/§14](p3/gui-test-plan.md)。

## 11.10 已知限制（如实）

| 限制 | 说明 / 影响 |
| --- | --- |
| 专用服务器未重跑 P3.4 产线 | P3.3 的专用服务器验收不能直接外推到连续产线；标记未验证 |
| 双真实客户端未验证 | ch-test 单实例限制；客户端间同步只有协议级模拟记录 |
| 涂层配方 GUI 未验证 | `protective_coating` 只做了数据/自检校验，没在真实 GUI 手工合成 |
| 泵滑条精确 20→x→20 未做 | `guiScale=2` 下每个物理像素约 3.49 RPM，无法精确点回 20；§14 以场景实际 20 RPM 与标签一致为准 |
| GUI 产线是单级闪蒸 | GUI 纯度 86.19 wt%；92.76 wt% 是两级闪蒸自动化口径，GUI 世界未重建第二级 |
| 连续 CSTR 无 pH/assay 门槛 | 连续模式的 mol 基流股没有纯度；pH 窗口不评估，输入纯度门槛不应用（已在代码注释与本节记录） |
| tier-1 理想热力学 | Raoult/Antoine 无活度系数、无共沸精馏；两级平衡级不等于精馏塔 |
| 无 PFR/多级精馏/萃取/结晶 | 列入 P3.5：活塞流反应器、多级精馏、液液萃取、结晶器 |
| 气相体积稀释与压力功 | 连续设备按 mol 流/持留计算，不做体积 ODE；气体体积稀释未建模 |
| 性能数字沿用 P2 | 20 反应器 `21.79 µs/tick/reactor`、RK4 `0.58 µs/step`、单网络 `1.32 µs` 保留；P3.4 未做独立性能基准 |
| 两相闪蒸的数值边界 | 起泡点控制器把压力保持在两相窗口内；单相/缺数据是错误诊断而不是自动退回 |

## 11.11 交叉阅读

- 纯 Java 内核数学、RK4、催化剂/压力：[03 仿真内核](03-simulation-kernel.md)
- 装置/管网/红石与连续设备端口：[04 装置与管网](04-apparatus-network.md)
- 数据 schema（P3 可选字段、properties、守恒）：[05 数据格式](05-content-schema.md)
- 玩法操作与产线实验：[06 玩法与仪器](06-gameplay-and-instruments.md)
- 测试细节与验收清单：[07 测试与性能](07-testing-and-performance.md)
- 扩展 unitop/新增设备：[08 扩展指南](08-extending.md)
- P3.4 里程碑报告：[p3/p3.4-report.md](p3/p3.4-report.md)
