# 02 架构

[文档库首页](README.md) · 上一章：[01 概览](01-overview.md) · 下一章：[03 仿真内核](03-simulation-kernel.md)

> 适用版本：`chemical-1.46.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-06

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

P3.6 在批次侧增加两条与流程层并列的纯 Java 分支（都不进 tick 热路径做图搜索/预测）：

```
substances/*.json ──► DataSpeciesCatalog ──► SpeciesStructureIndex（规范结构键 → descriptor）
                                                 ▲
reactions/*.json ──► ReactionRegistry ──► Reaction.Channel[] + 反应模板（编目期校验）
                                                 │
                        reaction.route.RouteBrowser（实际网络构图，按查询计算）
                                                 │
                        command / JEI / RouteScreen / vessel channels（只读展示）
```

- `ReactionRegistry` 解析 `channels` 并逐通道校验计量/动力学/条件/守恒；`ReactionEngine`/
  `OdeReactionAdapter` 每 tick 只把**当前合格**通道编译进 ODE 网络，通道指标随容器快照导出。
- `core.sandbox`（分子图/匹配/模板/变换）与 `reaction.route`（路线发现）都是纯 Java、无 MC 依赖；
  它们只在数据加载/命令/UI 时调用，不会在 tick 内做子图同构或路线搜索（见 [12](12-p3.6-sandbox.md)）。

P3.7–P3.9 继续沿“纯 Java 契约 + MC 适配层”分层，新增三条互不侵入的边界：

```
P3.7  data/chemical/polymer/*.json ──► core.polymer.PolymerDescriptor/Catalog（纯 Java）
      资料/产品/配方仍走 item/block + RecipeManager；生存链由 debug 自测在 ServerLevel 上验证

P3.8  Vessel/Process/Controller BE ──► core.telemetry.TrendRecorder/PidController（纯 Java）
      telemetry.TrendService 只做订阅/采样/打包；network.BalanceSnapshot 只读 flowsheet
      client 只渲染 TrendClientCache / StreamClientCache，不推进任何化学或控制

P3.9  旧 NBT ──► blockentity.load() 前置 core.save 迁移（scratch copy，失败原样保留）
      content.ContentPackManifest v2 ──► 原子校验/注册；api.ApiExtensions ← ServiceLoader SPI
```

共同约束：`core.polymer`、`core.telemetry`、`core.save`、`content`、`com.chemical.api` 都不 import
Minecraft（`CoreNoMinecraftTest` 扫描）；迁移/趋势/快照都不在 ODE 热路径上。

## 2.2 包结构

| 包 | 职责 |
| --- | --- |
| `com.chemical` | `ChemicalMod` 入口、`ChemicalRegistries`、`ChemConstants`（tick 秒数/开尔文偏移/温度上限/气体常数/快照上限） |
| `com.chemical.sim` | **纯 Java 仿真内核**：`ReactionNetwork`（`double[][]` 化学计量）、`SimState`（`double[]` 摩尔数）、`Derivatives`、`Rk4Solver`、`OdeSolver`、`ImplicitEulerSolver`（BDF1 预研，非默认）、`ChemSolver`、`SimulationInput`。含催化剂一阶失活（298.15 K 锚定）、气相活度 `a_i=x_iP/P0` 与压力 boost；禁止 MC 依赖 |
| `com.chemical.core` | **P3 纯 Java 流程契约**：`Units` 单位约定、`species`（SpeciesId/Phase/Descriptor/Catalog）、`thermo`（Cp/Antoine/焓/能量/VLE；P3.5 的 NRTL/γ-φ/`SolverSelector`）、`stream`（流股 mol/s、持留 mol）、`flowsheet`（PortSpec/FlowDevice/SolveReport/FlowSolver）、`unitop`（P3.4 8 个设备 + P3.5 PFR/精馏/萃取/结晶/干燥模型）、`sandbox`（P3.6 分子图/规范键/价态守恒/官能团匹配/反应模板/图变换/结构索引）、`electrolyte`（P4.0 电解质溶液/Davies 活度）、`reaction.sandbox`（P4.1 能力目录/模板/质量作用动力学/沙盒运行）、`polymer`（P3.7 描述符/目录）、`telemetry`（P3.8 TrendRecorder/PidController）、`save`（P3.9 SaveData/SaveSchema/MigrationRegistry/报告）。禁止 MC 依赖 |
| `com.chemical.reaction.route` | **P3.6 路线发现（纯 Java）**：`RouteBrowser`/`RouteQuery`/`RouteFilter`/`RouteResult`/`RouteReport`；从 `ReactionRegistry` 的实际反应+通道+可逆逆向构图，反向 DFS 枚举多步路线（有上限/确定性） |
| `com.chemical.api` | **公共稳定 API 1.0.0（P3.9）**：`Substance`、`SubstanceState`、`ApiVersion`、`ApiExtensions`（ServiceLoader 发现/隔离）、`DeviceModelProvider`、`SpeciesApi.PropertyProvider`；兼容策略只增不改 |
| `com.chemical.chemistry` | 规则与辅助：热力学、pH、能量平衡、安全、溶解度、分解、溶剂、热模型、`FluidTransport`、`Effects`（服务端粒子）；`DataSpeciesCatalog` 把 208 种物质映射为 P3 descriptor 并在注册表/审计中执行质量-元素-电荷守恒门；P3.6 结构图/官能团也经该 catalog 进入 `SpeciesStructureIndex`；P4.0 起 `ionic.IonicRegistry` 管理离子目录与内容包 overlay |
| `com.chemical.reaction` | `Reaction`/`Reaction.Kinetics`/`Reaction.Catalyst`/`Reaction.Channel`（P3.6，含 `ChannelConditions`）、`ReactionRegistry`（含物质候选索引；可逆反应同时按产物建索引；逐通道校验）、ODE-only `ReactionEngine`（单元操作独立节拍；每 tick 筛选合格通道）、`OdeReactionAdapter`（内核缓存；通道映射为独立步骤）、`VesselReactionHost`、操作注册表 |
| `com.chemical.container` | 容器接口与实现、Capability、`ContainerTransfer`（携带纯度） |
| `com.chemical.apparatus` | 器材类型/注册表、端口/密封、`ApparatusBehaviors`、网络与节点；网络内用 `NodeKind` 做类型分发、`NetworkPorts` 生成六面端口 |
| `com.chemical.apparatus.flowsheet` | **P3 MC 适配层**：`FlowsheetCompiler`（世界图→PortGraph）、`FlowsheetScheduler`（固定步长/dirty/未加载暂停/commit）、`WorldFlowDevice`（三阶段 Holdup 同步）、`ProcessUnits`（P3.4 5 个 + P3.5 5 个 + P4.2 5 个连续方块的单元操作）、`WorldCstrReactionModel`（ODE 速率注入）、`ThermoAdapters` |
| `com.chemical.block` / `blockentity` | 方块与方块实体：容器、管道、泵、夹套、机器、通用器材、P3.4 5 个 + P3.5 5 个 + P4.2 5 个连续流程设备、P3.7 资源方块/聚合物产品/绝缘块、P3.8 `controller`；每个方块 `getDrops` 保证掉落。机器/泵带 `ControlMode`（MANUAL/ANALOG/SWITCH），容器带 `ThermoMode`（LINEAR/SWITCH）与 `DoseControlMode`（MANUAL/REDSTONE），信号瞬态、不入 NBT；五个持久化 BE 在 `load()` 前置 P3.9 迁移 |
| `com.chemical.item` | 器材物品、玻璃仪器、配置手杖、实验手册（`LabManualItem`） |
| `com.chemical.interaction` | 倒液/舀取/滴定/附件装配等交互 |
| `com.chemical.client` / `menu` / `network` | 界面（含 `GuideScreen` 三章手册、`ProcessScreen` 连续设备面板、`StreamTableScreen` 流股/设备/平衡三页、`TopologyOverlay` HUD、`ControllerScreen`、`PourScreen` 倒入量）、菜单（`ProcessMenu` 参数按钮/当前值、`ControllerMenu` 参数按钮）、网络包（C2S 设置/红石/流股快照请求；S2C 趋势批次/流股快照；其余 BE 状态走 update tag） |
| `com.chemical.content` | `content_pack.json`（P3.9 schema v2；P4.4 schema v3 追加 ionic_reactions/electrolytes/equilibria/sandbox_templates/chains；schema 4 追加只读 guides）、`ContentPackManifest`/`ContentPackLoader`/`ContentPackRegistry`、引用校验、缺失引用、原子注册与有界 `ContentPackLoadReport` |
| `com.chemical.command` | `/chemical ...` 诊断与运维命令（`/chemistry ...` 为同一命令树的别名）；P3.6 增加 `routes` 与 `vessel channels`，P3.8 增加 `balance [pos]|ui` |
| `com.chemical.debug` | 自测/性能/集成测试（无头服务端运行）：P3.7 worldgen/polymer/economy、P3.8 controller、P3.9 save migration、P4.0 ionic、P4.1 sandbox、P4.2 process devices 等 |
| `com.chemical.compat` | 可选 JEI / Create 兼容层 |

数据审计、JAR 审计、语言检查、艺术样式检查与无头验证脚本位于 `tools/`；数据/模型生成、GUI 实机、基准与证据脚本不随仓库发布。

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
6. **P3.8 服务端附加 tick**：`TrendService` 挂在既有 `LevelTickEvent` 上，每 tick 推进 0.05 s 时钟，
   只对“有玩家 GUI 订阅”的设备每 20 tick 采一个点并限量发 `TrendDataS2C`；
   `/chemical balance`/流股 GUI 走请求-应答（`StreamSnapshotRequestC2S` → `StreamSnapshotS2C`），
   没有订阅时不计算、不推送。控制器的 PID 每 20 tick 跑一次，步长取自身模拟时钟差。

## 2.4 数据加载与热重载

- 启动：`SubstanceManager` / `ReactionRegistry` / `ApparatusRegistry` / 规则注册表加载内置 + `config/chemical/**`；
  `ContentPackLoader` 合并各模组 `data/chemical/content_pack.json` 与配置清单后删除内容。P3.9 起
  schema v2 清单还会按文件声明加载 substances/functional_groups/reaction_templates/reactions/routes，
  先全量校验再原子注册；v1 清单的 disabled/removed 语义不变。
- 聚合物数据（P3.7）：`PolymerCatalog` 读取 `data/chemical/polymer/*.json` 与
  `config/chemical/polymer/*.json`，校验失败只记录并跳过，不修复、不猜。
- `/chemical reload`（等价 `/chemistry reload`）：重载物质/反应/规则/器材定义与内容包，清空 ODE 内核缓存并刷新端口表；方块/物品注册保持冻结。
- `/chemical audit content`：手动跑 `ReferenceValidator`，启动时也会自动跑并写日志。
- 被删内容：容器保留 id+质量；`missingContentIds()`/`hasMissingContent()`；面板警告；`/chemical vessel export|clear`。

## 2.5 同步与边界

- **服务端权威**：客户端永不推进反应；`getUpdateTag` 只发计算结果。
- `simMoles`（前 12 种 id/mol，`ChemConstants.SNAPSHOT_SPECIES`）、`simRates`（前 6 条 id/rate mol/tick，`SNAPSHOT_RATES`）、`simDTdt`（K/tick）、`simFunnel`、`simCoolant`、`reactionProgress/activeReaction/reactionPhase`；机器/泵的控制模式、温度计（模式/设定值/回差）与滴加配置也走 update tag。
- P3.6 通道表也走 update tag，但**有界**：每容器最多若干通道行（名称中英、净速率、累计产物 g、催化剂活性、条件摘要），
  100 vessel tick 最多 6 次标签更新；客户端 `ReactorScreen` 基础层显示名称/速率/累计，高级层显示条件/活性。
  通道表不写进 `data get`/RCON 可读的容器 NBT，服务端查询用 `/chemical vessel channels`。
- 客户端 `VesselBlockEntity.load` 解析快照字段（包括反应进度），`getReactionProgress()/getActiveReaction()` 在客户端返回快照，不做化学/网络计算。
- 管道/网络/端口**不写 NBT**（拓扑是瞬态的，靠脏标记重建）。
- P3.8 趋势与流股快照都不写存档：趋势是实时诊断，流股快照按请求实时构造；客户端缓存
  （`TrendClientCache`/`StreamClientCache`）过期后显示 stale，不冒充实时值。
- P3.9 存档版本：服务端 `load()` 先迁移 `data_version`，网络 update tag 打
  `chemical_update_tag=true` 并**跳过迁移**（面板瞬态值不属于存档格式）。

## 2.6 失败隔离

- `ReactionEngine` 抛异常时只记录一次 `engineFaultLogged`，容器内容保留，服务端 tick 不崩。
- 未知物质/器材 id：注册表 `getOrFallback`，绝不抛异常；占位显示。
- 数据包坏文件：加载时日志记录并跳过，不影响其他内容。
- 存档迁移失败/未来版本：原 NBT 逐字节保留，只记有界错误，随后走防御式 load；绝不半写。
- 内容包 v2 校验失败：全局注册表无包内残留（先校验后原子注册）。
- API 扩展抛异常/返回非法值：`ApiExtensions` 隔离该 provider 并写入有界 `ExtensionReport`，查询路径不崩。

## 2.7 交叉阅读

- 内核数学与 API：[03-simulation-kernel.md](03-simulation-kernel.md)
- 流程分层/unitop/求解器：[11-p3-flowsheet.md](11-p3-flowsheet.md)
- 管网/仪器细节：[04-apparatus-network.md](04-apparatus-network.md)
- JSON 字段与内容包 v2：[05-content-schema.md](05-content-schema.md)
- P3.7 聚合物/经济：[13-p3.7-economy.md](13-p3.7-economy.md)
- P3.8 趋势/PID/可视化：[14-p3.8-visualization.md](14-p3.8-visualization.md)
- P3.9 存档/内容包/API：见 [09 变更与路线](09-changelog-and-roadmap.md)
