# 11 P3 流程仿真（Flowsheet）

[文档库首页](README.md) · 上一章：[10 实验剧本](10-thermal-demo.md) · 附录：[P3.4 里程碑报告](p3/p3.4-report.md)

> 适用版本：`chemical-1.40.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-05

本章说明 P3.1–P3.5 建立的分层流程仿真：纯 Java 的 core 契约与实现、世界装置图如何编译成
PortGraph、顺序求解器与 Wegstein 回收环、P3.4 的 5 个连续设备（CSTR/闪蒸/换热器/储罐/加热器）、
第一条乙酸乙酯完整产线，以及 P3.5 的 tier-2 热力学（NRTL/γ-φ）、PFR、多级精馏、萃取/结晶/干燥
与对应 5 个 MC 设备；最后是测试、证据与已知限制。P3.4/P3.5 只做**稳态/固定步长**流程，动态批次反应
仍由 [03 仿真内核](03-simulation-kernel.md) 的 ODE 网络负责，两者共用同一套反应数据与速率内核。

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
| `core.thermo` | `HeatCapacityModel`、`VaporPressureModel`、`EnthalpyService`、`EnergyBalanceModel`、`ActivityModel`、`VleModel`；P3.5：`NrtlActivityModel`、`GammaPhiVleModel`、`BinaryVleDataLoader`、`SolverSelector` | `TableHeatCapacityModel`、`AntoineVaporPressureModel`、`IdealEnthalpyService`、`IdealEnergyBalanceModel`、`RaoultVleModel`；`data/chemical/properties/*.json` 提供 water/ethanol/ethyl_acetate/benzene/toluene 的 Antoine、液相 Cp、汽化焓、生成焓；`properties/binary/*.json` 提供 4 个二元 pair |
| `core.stream` | `MaterialStream`/`MutableMaterialStream`（mol/s）、`Inventory`（mol）、`StreamTable`、`EnergyFlow` | `ArrayMaterialStream`、`ArrayInventory`、`SimpleStreamTable`（数组、稀疏、零分配读取） |
| `core.flowsheet` | `PortSpec`/`PortEdge`/`FlowDevice`/`DeviceContext`/`SolveReport`/`Flowsheet`/`FlowSolver`、`DeviceException`、`Diagnostic` | `CompiledFlowsheet`、`PortGraphBuilder`、`SequentialSolver`、`RecycleSolver`、`DirtyState` |
| `core.unitop` | P3.4 8 个 + P3.5 5 个纯 Java 单元操作，全部实现 `FlowDevice` | `MixerDevice`、`SplitterDevice`、`TankDevice`、`PumpDevice`、`HeaterDevice`、`HeatExchangerDevice`、`CstrDevice`、`FlashDrumDevice`；`PfrDevice`、`DistillationColumnDevice`、`ExtractorDevice`、`CrystallizerDevice`、`DryerDevice`；失败码见 `UnitOpDiagnostics`/`PfrDiagnostics`/`DistillationDiagnostics`/`SeparationDiagnostics` |

热力学有两档：**tier-1 理想模型**（Cp 常数/分段表、Antoine 只在声明的有效区间内使用、Raoult 定律做
泡点/露点/等温闪蒸）与 P3.5 **tier-2**（NRTL 活度系数 + γ-φ 泡/露点/闪蒸/共沸，φ=1 显式）。缺数据或
超范围时返回 `Optional.empty`/抛 `MissingThermoDataException`，绝不外推或静默 clamp。反应热已包含在
物种生成焓里，设备只做 `H_out = H_in ± Q`，不重复加反应热。tier-2 的数值/验证见
[thermo-validation](p3/thermo-validation.md)。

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

## 11.6 P3.4 连续设备（5 个方块 / 8 个 core 单元操作）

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

## 11.8 P3.5：热力学 tier-2、PFR、精馏、萃取 / 结晶 / 干燥

P3.5 在 P3.4 的同一套 `FlowDevice`/`PortGraph`/固定步调度上增加 5 个 core 设备、tier-2 热力学与
5 个 MC 方块。完整交付/证据/限制见 [P3.5 里程碑报告](p3/p3.5-report.md)。

### 11.8.1 热力学 tier-2（NRTL / γ-φ）

- `NrtlActivityModel`：τij = aij + bij/T（a 无量纲、b 为 K），α 固定 0.3，双向非对称；二元闭式与多元
  通式都在 JUnit 中互校。缺 pair/超温/非法组成显式失败，不静默退回 ideal；能量形式 `g_ij` 仅在加载层
  换算 `b=g/R`。
- `properties/binary/` 4 个 pair：水-乙醇（NRTL，11 点拟合 + 3 留出点 + 共沸点独立验证）、
  水-乙酸（provisional estimate，不用于设计）、苯-甲苯（ideal 基准）、乙醇-乙酸乙酯（共沸单点锚定）。
  水-乙醇独立验证最大 |ΔT| **0.152 K**、|Δy| **0.0039**；共沸 T=351.3565 K、Δx=+0.0152。详见
  [thermo-validation](p3/thermo-validation.md)。
- `GammaPhiVleModel`：`y_iP = x_iγ_iPsat_i`，φ=1 显式；泡/露点/等温闪蒸/共沸；缺参精确调用失败，
  ideal 近似是单独命名 API 且结果带 warning。
- `SolverSelector`：RK4 边界 |λ|h≤2.78、安全系数 0.5，override `auto/rk4/bdf1`，BDF2/Radau 显式拒绝；
  默认求解器仍是 RK4，选择器尚未接入默认路径。刚性 k=1e5 s⁻¹、dt=0.05 s：RK4 崩溃、BDF1 整步稳定
  （A=1/5001）。

### 11.8.2 PFR（串联 CSTR）

`PfrDevice` 把管式反应器离散成 1–100 个串联 CSTR（默认 20）；每段独立持留/温度/反应速率，复用
`CstrReactionModel`，可选等温/绝热/定热负荷；入口/出口/停留时间/压力接口与诊断齐全。
一阶 A→B（kτ=1，解析 X=0.632121）的收敛：

| 段数 N | 5 | 10 | 20 | 50 | 100 |
| --- | ---: | ---: | ---: | ---: | ---: |
| X | 0.598122 | 0.614457 | 0.623111 | 0.628525 | 0.630289 |
| \|X−X_PFR\| | 0.033998 | 0.017664 | 0.009010 | 0.003596 | 0.001832 |

误差随 N 一阶下降（err(50)/err(100)≈1.96），100 段与理想 PFR 差 **0.183 %**。
世界读数（4 节点/4 设备）：停留 **3.998289 s**、80.00 °C、持留相酯 140.9 g、产品罐酯 486.5 g、
整体 3567.92→3567.83 g；保存重进持留 751.13 g 保留。

### 11.8.3 精馏塔（CMO 平衡级）

模型等级、方程与验收冻结在 [精馏规格](p3/distillation-spec.md)：**简化平衡级 + 恒摩尔流（CMO）**，
N 只数塔内平衡级，全凝器不计、再沸器为独立部分汽化边界（总 VLE 边界 N+1）；`cmo=false`/部分冷凝/
非平衡再沸器一律 `DIST_UNSUPPORTED_MODE`。

**D 确定性扫描**（F=1、z=0.3、饱和液、1 atm、N=10、f=5、R=2）：201 个候选（含低端扩展），
**OK=106**、温度越界 85、不收敛 10；可行 **D/F ∈ [0.050, 0.260]**，上边界细化至 0.2611 mol/s；
最高 x_D=0.7613、最低 x_B=0.1379，**不存在**同时达到 x_D≥0.80 / x_B≤0.05 的稳态——这是冻结设计
（f=5）受限，不是数据缺失。冻结 **D\*=0.154 mol/s（interim）**，demo 目标标记“未达”；f=10 的
x_D≈0.8002 仅作设计改进证据。

**标准案例实测**（F=1 mol/s）：

| 项 | 值 |
| --- | --- |
| x_D / x_B | **0.759347 / 0.216384**（91.55 / 37.93 wt%） |
| T_D / T_B | 351.6131 / 356.0200 K |
| D / B；L_r / V_r / L_s / V_s | 0.154 / 0.846；0.308 / 0.462 / 1.308 / 0.462 mol/s |
| Qc / Qr / R_E / ε_E | **−18.152 / +18.485 kW / 0.303 kW / 1.64 %**（≤5%） |
| 迭代（冷/热） | 49 / 3（热启动，收敛后抛光；0 回退） |
| 诊断 | `OK` + `DIST_COMPOSITION_EXTRAPOLATION`（x_D 略超 NRTL 拟合上限 0.7482） |

R 单变量（只改 R）：x_D 0.74659 → 0.75935 → 0.77429、x_B 0.21871 → 0.21638 → 0.21366（R=1.5/2/3），
单调、不越过共沸上限。世界设备（5 节点/5 设备，feed/distillate/bottoms + 内部回流端口）现场进料
泡点 81.722 °C，F=1.418725、D=0.218484（D/F=0.154），xD/xB 与 core 一致，Qc/Qr = −25.7533/+26.2250 kW
（进料流量更大，绝对热负荷不同）；馏出液罐 17.18 g、釜液罐 57.83 g；整线 4057.40→4057.40 g；
保存重进塔持留 3000.00 g/82.87 °C 恢复。

为让 1 atm 塔温可算，乙醇数据做了显式 estimate 扩展：Cp 上限 351.5→**380 K**、汽化焓补 380 K
Watson 锚点、Antoine 上限 366.63→**373.65 K**（带 source/uncertainty/estimate）。性能：服务器 120 s
固定步 n=120 avg **0.3036 ms**、**P95 0.448 ms**、P99 0.878 ms（目标 ≤2 ms；优化前 P95 15.324 ms，
约 34×）；核心求解热路径 avg 0.17–0.19 ms、P95 0.22–0.25 ms、~28 KiB/solve（见
[performance-baseline](p3/performance-baseline.md)）。诊断：缺 VLE/超温/干板/断汽/不收敛/共沸/
过指定/能量缺数据都显式返回 `DIST_*`，不写未收敛产品。

### 11.8.4 萃取 / 结晶 / 干燥

| 设备 | 模型（简化，明确写入注释/文档） | 世界读数（`P35DevicesSelfTest`） |
| --- | --- | --- |
| `ExtractorDevice` | 错流 1–50 级 + 显式分配系数 K(T)（简化 LLE） | 7 节点，X=**0.6417**；extract 676.5 g / raffinate 658.2 g；物料闭合 0.000000 g/s；5000→5000 g；240 步差速泵长跑 drift **0.00 g** |
| `CrystallizerDevice` | 溶解度表冷却/简化蒸发；固/母液两出口；禁固定比例 | 5 节点，KNO₃/水；固体 **96.9 g/s**、生成 290.7 g；物料闭合 0；能量 −73175.66 W、残差 0.0000 W；1900→1900 g |
| `DryerDevice` | 对流干燥，蒸发最易挥发组分（水）；湿/干两出口 | 4 节点；蒸发 **148.2 g**、产品 **65.6 g NaCl**；含水率 0.88328→0.19429；能量 360000/360000 J；世界恰好失去 148.2 g 蒸汽 |

三个设备都验证 OBSERVE 不写世界、commit 输运、`PAUSED_UNLOADED`、保存重进与诊断恢复
（`SEP_EXTRACTOR_NO_SOLVENT`、`SEP_CRYSTALLIZER_NOT_AVAILABLE`/`INFEASIBLE`、`SEP_DRYER_NO_FEED`）。
P3.5 波次修复两个缺陷：`FlowPlanner` 让泵吸入/排出预算不一致导致水-only 泵罐丢弃非水余量
（extractor 120 s drift −989.51→0.0000 g）；`CrystallizerDevice.verifyMaterialBalance` 的 dt 量纲
（dt=0.1/0.5/1/2 s 现在一致，有回归 JUnit）。

### 11.8.5 5 个 MC 设备、端口与 GUI

全部复用 `ContinuousProcessBlock`/`ContinuousProcessBlockEntity` 与网络发现；blockstate 带朝向与
active，原创模型/纹理（管式 PFR、混合澄清槽、结晶罐、干燥器、精馏塔体/冷凝器/再沸器 + 发光/回流/
液位/视镜反馈，不使用 `cube_all`）。

| 方块 | 容量 | 端口（语义） | 主要参数 |
| --- | ---: | --- | --- |
| `pfr_reactor` | 3000 mL | 任意面进/出，需预充持留 | 温度、段数、压力 |
| `extractor` | 4000 mL | solvent 顶/前入口、extract 顶出口、raffinate 底出口 | 温度、级数、K、压力 |
| `crystallizer` | 4000 mL | 蒸汽顶、固体底、母液前/侧 | 温度、蒸发 g/s、压力 |
| `dryer` | 2000 mL | 湿料任意入口、蒸汽顶、干料前/侧 | 热负荷 W、压力 |
| `distillation_column` | 6000 mL | feed 任意入口、distillate 顶、bottoms 底；回流内部 | N、feedStage、R、D、压力、冷凝器温度 |

`ProcessScreen` 扩展：基础参数行（当前值、`-`/`+`）、高级 metrics/诊断；精馏塔另有逐级 x/y/T 剖面。
真实客户端验收（ch-test，51 张有效截图）：PFR 段数 20→25、产品 2816.63 g；extractor K 6→6.5、
extract 9086.79 g；crystallizer 温度 10→5 ℃、固体 729.04 g；dryer 热负荷 120→125 kW、产品 300 g NaCl
+21.95 g 水；distillation R 2→2.25、馏出液 171.51 g（88.9 wt%）；保存重进恢复。专用服务器
（6 网络/33 设备/28 边，120 s commit）：PFR +0.0122 g、extractor 0.0000 g、crystallizer 0、
dryer 开放排空 678.05 g、distillation 0；**44 项检查 / 0 FAIL**，保存重启恢复、SLP 2/2。
证据路径 `tools/gui_test/evidence/p35/**`、记录见 [gui-test-plan §17](p3/gui-test-plan.md)。

### 11.8.6 P3.5 测试与限制

- `P35DevicesSelfTest` **141**、`DistillationDeviceSelfTest` **128** 项游戏内检查；JUnit 新增 **229**
  （tier-2 46、PFR 45、精馏 36、分离 92、通用指标 10），P3.5 当时全仓 **470/470**（59 套件）/
  SELFTEST **1116 checks + 29 WF / 0 FAIL**；1.37.0 发布数字见 §11.10/§11.12。
- 限制：标准案例设计受限（xD 0.759347 < 0.80、D\* interim）；精馏是 CMO 不是 MESH（无水力学/
  液泛/压降/级效率/动态持留，φ=1、混合焓忽略）；分离是简化模型（萃取显式 K、结晶溶解度表、
  干燥只蒸发最易挥发组分）；tier-2 只有 4 个二元对且部分为 provisional/单锚点；乙醇高温物性是
  estimate 扩展；双客户端/长期浸泡/分配率未验证。完整列表见 [P3.5 报告 §8](p3/p3.5-report.md)。

## 11.9 生存用途：`chemical:protective_coating`

- 配方（无序合成）：`minecraft:iron_ingot` + 容器中的 **10 g `ethyl_acetate`**（`chemical:substance`
  配方类型，按容器内物质扣料）→ **2 × `chemical:protective_coating`**。
- 进阶材料：`chemical:flash_drum` 与 `chemical:heat_exchanger` 的配方把保护涂层作为核心件
  （其余为铁/铜/玻璃），因此产线设备需要先跑通酯化；`data/chemical/advancements/protective_coating.json`
  记录该进度。
- 配方与进度只做数据/服务端校验（自检断言配方加载、耗酯、拒空容器、产 2 个），**未在 GUI 中手工合成验证**。

## 11.10 测试、命令与证据

### 自动化

| 层 | 覆盖 | 结果 |
| --- | --- | --- |
| JUnit（`./gradlew test`） | 1.35 的 241 + P3.5 新增 229 + P3.6 新增 130 + P3.7/P3.8 用例 + P3.9 新增 119（save 29、content 47、API 11、p35 1、content reload/回归 31） | **779/779（94 套件）** |
| 无头自测 `verify.ps1 -SkipClient` | 全部游戏内检查 + 29 条 walkthrough | **2031 checks / 29 WF / 0 FAIL** |
| 其中 P3.3/P3.4 | `FlowsheetSelfTest` **61**、`ContinuousUnitSelfTest` **45**、`ProductionLineSelfTest` **86** | 全 PASS |
| 其中 P3.5 | `P35DevicesSelfTest` **141**、`DistillationDeviceSelfTest` **128** | 全 PASS |
| 其中 P3.6/P3.7 | `P36ChannelSelfTest` **70**、`WorldgenResourceSelfTest` **160**、`PolymerProductSelfTest` **221**、`SurvivalEconomySelfTest` **303** | 全 PASS |
| 其中 P3.8/P3.9 | `ControllerSelfTest` **61**（闭环 40.193 °C/±0.193）、`SaveMigrationSelfTest` **41** | 全 PASS |
| 数据审计 | 182 substances / 136 reactions / 13 channel reactions / 28 channels / polymers=2 | 0 problems / 0 warnings |
| 客户端冒烟 | 主菜单 + 22 项渲染检查 | 全过（1.40.0 含 StreamTable/TopologyOverlay 一项） |

关键自检读数：60 RPM 设计流量 200 mL/s、300 RPM 1000 mL/s 且水从 A 容器输运到 B 容器；
CSTR X=0.3368（手算 0.3440，差 0.0072）且低于批次平衡 0.6312；闪蒸 β=0.832、气相富乙醇
（y=0.534 vs x=0.332）、物料平衡差 0.002 g；换热器热侧 Q=11975 W vs UA/LMTD 11974 W；
加热器温升 5.98 K vs 预期 5.98 K；产线指标见 §11.7；P3.5 读数见 §11.8 与
[P3.5 报告](p3/p3.5-report.md)。

### 命令

```powershell
/chemical flowsheet [info|devices|edges|report|diagnostics]   # 看向产线任一设备；控制台/RCON 对已加载网络
/chemical flowsheet compile                                   # 强制重编译拓扑
/chemical flowsheet commit true|false                         # 观察/提交输运
/chemical stream                                              # 边流股摘要（mol/s、g/s、T、P、组分数）
```

### GUI / 专用服务器证据

- `tools/gui_test/evidence/line/`：79 张截图 + `latest.log` + `run.json` + `world-state.json` +
  `measurements.json`；8 设备/8 边的真实 GUI 参数修改、commit 输运、保存重进。
- `tools/gui_test/evidence/line/reverify/`：27 张截图 + `run.json`；ProcessScreen metrics/diagnostics、
  参数当前值、泵 20 RPM 显示三项修复的复测。
- `tools/gui_test/evidence/p35/`：5 个 P3.5 设备 **51 张有效截图** + `run.json` + `latest.log`；
  PFR 段数/萃取 K/结晶温度/干燥热负荷/精馏 R 的真实 GUI 修改、commit 输运、保存重进。
- `tools/gui_test/evidence/p35/server/`：专用服务器 `results.json`（**44/0**）、`rcon-transcript.txt`、
  控制台日志；首轮 2 FAIL 的基线在 `task45-baseline-server/`。
- 记录与未验证项见 [P3 GUI 测试计划 §13/§14/§17](p3/gui-test-plan.md)。

## 11.11 已知限制（如实）

| 限制 | 说明 / 影响 |
| --- | --- |
| 精馏标准案例设计受限 | 冻结 N=10/f=5/R=2/1 atm 达不到 x_D≥0.80、x_B≤0.05；D\*=0.154 mol/s 是 interim；99 wt% 需要变压/萃取/共沸精馏 |
| 精馏是 CMO 不是 MESH | 省逐级能量方程，Qc/Qr 是事后边界；无水力学/液泛/压降/级效率/HETP/动态持留/控制；φ=1、混合焓忽略 |
| 分离模型简化 | 萃取=显式 K 的错流（非严格 LLE）；结晶=溶解度表冷却/简化蒸发；干燥只蒸发最易挥发组分；无传质/传热动力学 |
| tier-2 数据覆盖有限 | 4 个二元对；水-乙酸 provisional、不得用于设计；乙醇-乙酸乙酯仅共沸锚点；乙醇 Cp/λ/Antoine 高温段是 estimate 扩展 |
| 双真实客户端未验证 | ch-test 单实例限制；P3.5 只有 SLP 2/2，客户端间同步无真实双端记录 |
| 涂层配方 GUI 未验证 | `protective_coating` 只做了数据/自检校验，没在真实 GUI 手工合成 |
| 泵滑条精确 20→x→20 未做 | `guiScale=2` 下每个物理像素约 3.49 RPM，无法精确点回 20；§14 以场景实际 20 RPM 与标签一致为准 |
| GUI 产线是单级闪蒸 | P3.4 乙酸乙酯线纯度 86.19 wt%；92.76 wt% 是两级闪蒸自动化口径；P3.5 只新增了精馏塔，未把该产线重建为精馏版 |
| 连续 CSTR 无 pH/assay 门槛 | 连续模式的 mol 基流股没有纯度；pH 窗口不评估，输入纯度门槛不应用（已在代码注释与本节记录） |
| 气相体积稀释与压力功 | 连续设备按 mol 流/持留计算，不做体积 ODE；气体体积稀释未建模；**无 EOS/Poynting/气相缔合** |
| 两相闪蒸的数值边界 | 起泡点控制器把压力保持在两相窗口内；单相/缺数据是错误诊断而不是自动退回 |
| 长期/客户端覆盖不足 | >120 s 长期浸泡、分配率插桩、GUI 概览截图相机朝向（03）、P3.5/P3.6 新面板未全部纳入 21 项客户端 render checks |

## 11.12 P3.6 通道/路线与流程层的关系

P3.6 的结构沙盒、反应通道与路线发现属于**批次/数据层**，不替代 P3 的连续流程求解器；两者关系如下：

| 问题 | 由谁回答 | 边界 |
| --- | --- | --- |
| 同一底物在什么温度/溶剂/pH/催化剂下走哪条通道、产物分布多少 | `Reaction.Channel` + `ReactionEngine`/`OdeReactionAdapter`（批次 ODE） | 通道合格性按当前容器状态筛选；不预测未来条件 |
| 从原料到目标有哪些多步路线、每步条件/催化剂是什么 | `reaction.route.RouteBrowser`（纯 Java，按查询计算） | 只保证化学计量可达性；不保证同一容器依次满足条件，也不生成 flowsheet |
| 连续产线的设备/流股/回收/热负荷怎么解 | `core.flowsheet` + `core.unitop`（P3.4/P3.5） | 与 P3.6 通道/路线互不依赖；连续设备仍用 mol/s 流股，不下沉做子图匹配 |
| 结构/官能团/模板产物映射 | `core.sandbox` + `SpeciesStructureIndex` | 编目/审计/显式模板；不在 tick 内运行 |

- P3.6 未改变 `FlowDevice`/`ThermoApi`/`PortSpec`/`SolveReport` 契约，也未在连续设备里新增通道条件评估；
  连续 CSTR 仍不评估 pH/assay 门槛（§11.11）。
- 路线浏览器与产线规划**尚未自动衔接**：路线给出“化学上可行”的步骤集合，玩家仍需据此手动搭 flowsheet；
  自动把路线转成设备图/参数不在 1.37.0 范围内。
- P3.6 最终验证（1.37.0）：JUnit **600/73 套件**、SELFTEST **1348 checks + 29 WF/0 FAIL**、
  客户端 **21 render checks**；其中 P3.6 通道 70 项、P3.7 worldgen 160 项。证据见
  [P3.6 报告](p3/p3.6-report.md) 与 [gui-test-plan §18](p3/gui-test-plan.md)。
- 通道/路线本身的限制（累计右端点、RCON 可见性、原料集合语义、芳香归一、模板非预测器）见
  [12 §12.6](12-p3.6-sandbox.md)；数据格式见 [05 §5.2/§5.4.1](05-content-schema.md)。

## 11.13 交叉阅读

- 纯 Java 内核数学、RK4、催化剂/压力：[03 仿真内核](03-simulation-kernel.md)
- 装置/管网/红石与连续设备端口：[04 装置与管网](04-apparatus-network.md)
- 数据 schema（P3 可选字段、properties、二元 VLE/溶解度、守恒）：[05 数据格式](05-content-schema.md)
- 玩法操作与产线实验：[06 玩法与仪器](06-gameplay-and-instruments.md)
- 测试细节与验收清单：[07 测试与性能](07-testing-and-performance.md)
- 扩展 unitop/新增设备：[08 扩展指南](08-extending.md)
- P3.4 里程碑报告：[p3/p3.4-report.md](p3/p3.4-report.md)
- P3.5 里程碑报告：[p3/p3.5-report.md](p3/p3.5-report.md)；精馏规格：[p3/distillation-spec.md](p3/distillation-spec.md)；
  热力学验证：[p3/thermo-validation.md](p3/thermo-validation.md)
- P3.6 结构沙盒/通道/路线：[12](12-p3.6-sandbox.md)、[P3.6 报告](p3/p3.6-report.md)、
  [route-browser](p3/route-browser.md)

## 11.14 P3.8/P3.9 对流程层的补充

### 11.14.1 流股/平衡快照（P3.8-2）

`com.chemical.network.BalanceSnapshot` 把已解 flowsheet 的只读视图固定成一份不可变快照：

- 设备行：id/kind/坐标/status、T/P、持液 mol/g、顶组分、泵 RPM、质量/焓进出（由已解边聚合）、
  该设备自己发布的 mass/energy residual、duty、最多 10 个 `MetricRow`；
- 流股行：边 id、from.port → to.port、present、总 mol/s+g/s、T/P、相态、最多 8 个组分行；
- 汇总：inventory（Σ持液）、circulation（Σ边流）、物料闭合（max |mass_balance_g_s|）、
  能量闭合（max |energy_balance_w|，单位约定“正=进入设备”）；未发布指标的设备不按 0 计入。
- 构造只读：不 solve、不 commit；找不到网络返回 `NO_NETWORK`。
- 三个查看器共用它：`StreamTableScreen`（GUI）、`TopologyOverlay`（HUD）、`/chemical balance`；
  分页/行数/字符数都有硬上限且截断显式。

这部分不改变 `FlowDevice`/`ThermoApi`/`PortSpec`/`SolveReport` 契约，也不改变求解器；
它只是把结果读出来。真实 GUI 17 张证据见 [p3.9-final](p3/p3.9-final.md)。

### 11.14.2 公共 API 与存档（P3.9）

- `com.chemical.api` 1.0.0 把 `FlowsheetApi`/`StreamApi`/`ThermoApi`/`SpeciesApi` 等纯 Java 契约
  定为稳定面，新增 `DeviceModelProvider`/`PropertyProvider` ServiceLoader 扩展；`core` 的实现包仍是内部。
- 存档 `data_version=2` 的迁移不改变 flowsheet 契约；连续设备的 `kind`/已知数值 settings/P3.5 键
  在迁移时补默认并 clamp，Holdup/面板字段保留。
- 内容包 v2 的 reactions/routes 仍走既有加载器，不进入 flowsheet 的 tick 路径。
