# 02 架构

[文档库首页](README.md) · 上一章：[01 概览](01-overview.md) · 下一章：[03 仿真内核](03-simulation-kernel.md)

> 适用版本：`chemical-1.36.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-05

## 2.1 分层

```
data/*.json  ──►  registries (Substance/Reaction/Apparatus/Rules/ContentPack)
                      │
                      ▼
              com.chemical.sim  (纯 Java ODE 内核, 无 MC)
                      ▲
                      │ 状态数组 + 边界条件
              reaction/OdeReactionAdapter (MC 适配器)
                      │
                      ▼
       blockentity/* (容器/泵/管道/夹套/机器) ──►  apparatus/network (节点/调度/流量)
                      │
                      ▼
          client/* (面板/状态屏)  ◄── getUpdateTag 快照（20 tick 节流）
```

P3 起在同一张图上多一条**流程仿真**分支（批次 ODE 与连续 flow 并行，互不替代）：

```
apparatus/network (世界节点/边)
        │ FlowsheetCompiler：世界图 → PortGraph，按泵朝向定向
        ▼
apparatus/flowsheet (FlowsheetScheduler 固定 10 tick = 0.5 s；OBSERVE/commit；PAUSED_UNLOADED)
        │ FlowDevice.evaluate(DeviceContext)
        ▼
core/{flowsheet,unitop} (SequentialSolver / Wegstein / Newton；P3.4 8 个 + P3.5 PFR/精馏/萃取/结晶/干燥)
        │ MaterialStream (mol/s) + Inventory (mol)
        ▼
core/{species,thermo,stream} (catalog、tier-1 + tier-2 NRTL/γ-φ 热力学、数组流股)
```

连续方块（P3.4：`cstr_reactor/flash_drum/heat_exchanger/process_tank/process_heater`；
P3.5：`pfr_reactor/extractor/crystallizer/dryer/distillation_column`）既是 `NetworkNode`
（继承六面 TUBE 端口/拓扑发现），又由 `ContinuousProcessBlockEntity` 保存世界侧 Holdup 与面板；
物理计算全部在 core，边界只做单位换算与 Holdup 同步（[11](11-p3-flowsheet.md)）。

P3.5 的 core 扩展保持同一方向：`core.thermo` 新增 NRTL/γ-φ/求解器选择，`core.unitop.pfr`、
`core.unitop.distillation`、`core.unitop.separation` 只依赖 core 契约与注入的 VLE/焓服务，
不 import Minecraft；MC 侧仍只做端口映射、参数/面板与 Holdup 同步（§2.2）。

## 2.2 包结构

| 包 | 职责 |
| --- | --- |
| `com.chemical` | `ChemicalMod` 入口、`ChemicalRegistries`、`ChemConstants`（tick 秒数/开尔文偏移/温度上限/气体常数/快照上限） |
| `com.chemical.sim` | **纯 Java 仿真内核**：`ReactionNetwork`（`double[][]` 化学计量）、`SimState`（`double[]` 摩尔数）、`Derivatives`、`Rk4Solver`、`OdeSolver`、`ImplicitEulerSolver`（BDF1 预研，非默认）、`ChemSolver`、`SimulationInput`。含催化剂一阶失活（298.15 K 锚定）、气相活度 `a_i=x_iP/P0` 与压力 boost；禁止 MC 依赖 |
| `com.chemical.core` | **P3 纯 Java 流程契约**：`Units` 单位约定、`species`（SpeciesId/Phase/Descriptor/Catalog）、`thermo`（Cp/Antoine/焓/能量/VLE；P3.5 的 NRTL/γ-φ/`SolverSelector`）、`stream`（流股 mol/s、持留 mol）、`flowsheet`（PortSpec/FlowDevice/SolveReport/FlowSolver）、`unitop`（P3.4 8 个设备 + P3.5 PFR/精馏/萃取/结晶/干燥模型）。禁止 MC 依赖 |
| `com.chemical.api` | 公开数据记录：`Substance`、`SubstanceState` 等 |
| `com.chemical.chemistry` | 规则与辅助：热力学、pH、能量平衡、安全、溶解度、分解、溶剂、热模型、`FluidTransport`、`Effects`（服务端粒子）；`DataSpeciesCatalog` 把 182 种物质映射为 P3 descriptor 并在注册表/审计中执行质量-元素-电荷守恒门 |
| `com.chemical.reaction` | `Reaction`/`Reaction.Kinetics`/`Reaction.Catalyst`、`ReactionRegistry`（含物质候选索引；可逆反应同时按产物建索引）、ODE-only `ReactionEngine`（单元操作独立节拍）、`OdeReactionAdapter`（内核缓存）、`VesselReactionHost`、操作注册表 |
| `com.chemical.container` | 容器接口与实现、Capability、`ContainerTransfer`（携带纯度） |
| `com.chemical.apparatus` | 器材类型/注册表、端口/密封、`ApparatusBehaviors`、网络与节点；网络内用 `NodeKind` 做类型分发、`NetworkPorts` 生成六面端口 |
| `com.chemical.apparatus.flowsheet` | **P3 MC 适配层**：`FlowsheetCompiler`（世界图→PortGraph）、`FlowsheetScheduler`（固定步长/dirty/未加载暂停/commit）、`WorldFlowDevice`（三阶段 Holdup 同步）、`ProcessUnits`（P3.4 5 个 + P3.5 5 个连续方块的单元操作）、`WorldCstrReactionModel`（ODE 速率注入）、`ThermoAdapters` |
| `com.chemical.block` / `blockentity` | 方块与方块实体：容器、管道、泵、夹套、机器、通用器材、P3.4 5 个 + P3.5 5 个连续流程设备；每个方块 `getDrops` 保证掉落。机器/泵带 `ControlMode`（MANUAL/ANALOG/SWITCH），容器带 `ThermoMode`（LINEAR/SWITCH）与 `DoseControlMode`（MANUAL/REDSTONE），信号瞬态、不入 NBT |
| `com.chemical.item` | 器材物品、玻璃仪器、配置手杖、实验手册（`LabManualItem`） |
| `com.chemical.interaction` | 倒液/舀取/滴定/附件装配等交互 |
| `com.chemical.client` / `menu` / `network` | 界面（含 `GuideScreen` 手册、`ProcessScreen` 连续设备面板、`PourScreen` 倒入量）、菜单（`ProcessMenu` 参数按钮/当前值）、网络包（C2S 设置/红石配置；S2C 走 BE update tag） |
| `com.chemical.content` | `content_pack.json`、引用校验、缺失引用 |
| `com.chemical.command` | `/chemical ...` 诊断与运维命令（`/chemistry ...` 为同一命令树的别名） |
| `com.chemical.debug` | 自测/性能/集成测试（无头服务端运行） |
| `com.chemical.compat` | 可选 JEI / Create 兼容层 |
| `art/`、`tools/` | 数据生成、模型生成、审计与验证脚本 |

## 2.3 Tick 生命周期

1. **服务端 Level tick** → `NetworkScheduler.tick(level)`：只处理脏网络；重建 ≤64/网络 tick；节点存在性每 20 tick 巡检一次，休眠中的网络跳过 flow/节点 tick。
2. 每个活跃网络：
   - `ApparatusNetwork.flow()`：先算边流量（管↔管均衡、管→容器、泵↔管/容器按 40 % 工作体积迟滞、泵↔泵均衡、管/泵↔夹套先蓄水再等量通过流）。`commit` 模式下该 pass 暂停，由 flowsheet 设备接管输运。
   - 节点 tick：容器跑 `ReactionEngine`（只有 ODE；7 条单元操作按 `duration_ticks` 节拍执行一次）；蒸馏/过滤/分离节点按 10 tick 节流。
3. **P3 flowsheet**：`FlowsheetScheduler.tick(level)` 在每 10 game tick 的固定步上求解一次（0.5 s）：
   dirty 网络重编译、参数变化重解、未加载设备整网络 `PAUSED_UNLOADED`、空闲休眠；每 tick 最多 4 个补算步。
4. `VesselBlockEntity.tick`（每 tick）：
   - `updateTemperature()`：无 ODE 激活时走 `ThermalModel`（有功率/夹套时）。**ODE 反应激活时跳过**，由内核统一积分加热/环境/冷却（避免双倍能量）。
   - 反应：每 10 tick 调 `engine.tick()`；ODE 反应一次积分 0.5 s，内核（物种/矩阵/求解器/临时数组）按内容集合缓存复用。
   - 漏斗：ODE 激活时 `doseTick` 休眠（由注入源项代替）。
   - 每 6 tick 粒子效果（服务端广播），每 5 tick 相邻容器热传导；温度计变化时推送红石更新。
5. **同步**：每 20 tick 比较容器 revision + 温度/密封/反应/附件签名；变化时发 `getUpdateTag`（容器 + 面板字段）。客户端只更新渲染缓存。
   连续设备的 `getUpdateTag` 额外带 `settings/metrics/diagnostics`，客户端 `load()` 恢复面板，重进存档不丢显示。

## 2.4 数据加载与热重载

- 启动：`SubstanceManager` / `ReactionRegistry` / `ApparatusRegistry` / 规则注册表加载内置 + `config/chemical/**`；
  `ContentPackLoader` 合并各模组 `data/chemical/content_pack.json` 与配置清单后删除内容。
- `/chemical reload`（等价 `/chemistry reload`）：重载物质/反应/规则/器材定义与内容包，清空 ODE 内核缓存并刷新端口表；方块/物品注册保持冻结。
- `/chemical audit content`：手动跑 `ReferenceValidator`，启动时也会自动跑并写日志。
- 被删内容：容器保留 id+质量；`missingContentIds()`/`hasMissingContent()`；面板警告；`/chemical vessel export|clear`。

## 2.5 同步与边界

- **服务端权威**：客户端永不推进反应；`getUpdateTag` 只发计算结果。
- `simMoles`（前 12 种 id/mol，`ChemConstants.SNAPSHOT_SPECIES`）、`simRates`（前 6 条 id/rate mol/tick，`SNAPSHOT_RATES`）、`simDTdt`（K/tick）、`simFunnel`、`simCoolant`、`reactionProgress/activeReaction/reactionPhase`；机器/泵的控制模式、温度计（模式/设定值/回差）与滴加配置也走 update tag。
- 客户端 `VesselBlockEntity.load` 解析快照字段（包括反应进度），`getReactionProgress()/getActiveReaction()` 在客户端返回快照，不做化学/网络计算。
- 管道/网络/端口**不写 NBT**（拓扑是瞬态的，靠脏标记重建）。

## 2.6 失败隔离

- `ReactionEngine` 抛异常时只记录一次 `engineFaultLogged`，容器内容保留，服务端 tick 不崩。
- 未知物质/器材 id：注册表 `getOrFallback`，绝不抛异常；占位显示。
- 数据包坏文件：加载时日志记录并跳过，不影响其他内容。

## 2.7 交叉阅读

- 内核数学与 API：[03-simulation-kernel.md](03-simulation-kernel.md)
- 流程分层/unitop/求解器：[11-p3-flowsheet.md](11-p3-flowsheet.md)
- 管网/仪器细节：[04-apparatus-network.md](04-apparatus-network.md)
- JSON 字段：[05-content-schema.md](05-content-schema.md)
