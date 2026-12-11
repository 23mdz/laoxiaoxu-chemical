# 04 装置与管网

[文档库首页](README.md) · 上一章：[03 仿真内核](03-simulation-kernel.md) · 下一章：[05 数据格式](05-content-schema.md)

> 适用版本：`chemical-1.46.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-06

## 4.1 容器模型

`IChemicalContainer`（`SimpleChemicalContainer`）：

- 内容：`Map<String, Double>` 克数 + 每种纯度；`capacity` mL；`temperature` °C；`sealed`；`pressureBoostKpa`；`dissolved` 集合。
- 纯度/溶解态/压缩压力**参与序列化并在 `deserializeNBT` 中恢复**（旧版本会丢，导致读档后试剂变 100 %）；`insert` 的混合纯度按质量加权，`ContainerTransfer` 倒液时把源纯度带到目标。
- 体积：固体/液体按密度，气体按 `24465 mL/mol @25°C`。
- 密封：`sealed && !sealLeaking`；`sealLeaking` 是瞬态（附件不匹配/缺件），不写 NBT；卸下附件时按剩余密封件重算，多口瓶不会因拆一个塞子而全开。
- 插入/取出保持质量；塞不下的部分返回源（由调用方回填）。

## 4.2 器材类型（`ApparatusType`）

JSON 字段：`id/name_en/name_zh/shape/capacity/capacities/flags/color/prompt/condensing_efficiency/port_type/behaviors`。

- `flags`：`PLACEABLE`、`ATTACH`、`REACTOR`、`MIXES`、`SEALED`、`CONDENSES`、`FRACTIONATES`、`DISTILLS`、`FILTERS`、`SEPARATES`、`MEASURES`、`CAN_HEAT`、`GAS_CONTAINER`、`STORAGE` 等。
- `behaviors`：能力组件声明（`heatable/condensable/...`）与网络行为名（`distillation/filtration/separation` 或第三方注册名）；未声明时由 flags 派生。
- `port_type`：`GROUND_JOINT/FLANGE/TUBE/THERMOMETER/NONE`；端口配对矩阵在 `PortType.canMate`。
- 内置器材保留各自方块/物品（外观模型）；数据包/配置运行时新增的 `PLACEABLE` 器材走通用方块 `chemical:apparatus`（NBT `apparatus` id）。
- 删除定义后已放置方块降级为占位（保留 NBT，面板显示 `unknown apparatus`），不崩。

## 4.3 方块实体

| BE | 角色 |
| --- | --- |
| `VesselBlockEntity` | 容器；跑 ODE 反应引擎；附件/密封/温度；漏斗储液；滴加速率（MANUAL/REDSTONE）；温度计输出（LINEAR/SWITCH + 设定值/回差）；同步快照（含反应进度，客户端可读） |
| `PipeBlockEntity` | 管道节点；250 mL 缓冲；六面 TUBE 端口 |
| `PumpBlockEntity` | 泵；2 L 储罐（自动补水到 1 L，留水桶空间）；控制模式 MANUAL/REDSTONE_ANALOG/REDSTONE_SWITCH；有效 RPM 决定流量预算；可作网络节点 |
| `CoolingJacketBlockEntity` | 冷却夹套；500 mL 冷却液；与相邻容器换热；可倒入/舀出冷却水；进液/回水；泵循环读泵的**有效** RPM |
| `MachineSettingsBlockEntity` | 加热套/搅拌器设置：目标温度、RPM、功率、控制模式；配置手杖打开 GUI；读档时 clamp |
| `ContinuousProcessBlockEntity` | **P3.4 + P3.5 + P4.2 连续设备**：CSTR/闪蒸/换热器/储罐/加热器与 PFR/萃取器/结晶器/干燥器/精馏塔共用；P4.2 的压缩机/吸收塔/气体分离/焙烧炉/电解槽复用同一方块实体与 `ProcessScreen`；六面 TUBE 端口（`NetworkNode`）；保存 Holdup/settings，同步 metrics/diagnostics 面板；参数按钮显示当前值 |
| `ControllerBlockEntity` | **P3.8 PID 控制器**：扫描自身 5×5×5 内最近容器/连续设备读 PV（5 种源）；每 20 tick 跑一次 PID，输出量化成 0–15 模拟红石；锁存传感器故障；保存 SP/增益/模式/限幅/PV 源/积分/步数，信号与趋势是瞬态；`getUpdateTag` 推送面板值 |

## 4.4 管网

- **节点**：容器、泵、管道、夹套（`NetworkNode`，类型用 `NodeKind` 枚举分发）。**边**：两个节点端口互相连接且标准相容。
- 发现：`TopologyScanner` 从脏位置 BFS（每个节点端口表只解析一次）；`NetworkScheduler` 只重建脏网络（≤64/网络 tick），并**合并重叠网络**（同一节点/边不会再被两个网络同时 tick）；节点存在性每 20 tick 巡检；超过 512 个网络时淘汰最旧的而不是清空。
- 流量（`ApparatusNetwork.flow`，每条边每 tick 预算）：
  - 管↔管：液体按体积均衡；
  - 管→容器：管道有液体且容器有空间就注入（不再受“容器液体更少”限制，所以 1 L 烧杯能经管道装满）；
  - 泵→管：`50 mL/tick × 有效RPM/300`（1200 RPM 时 200 mL/tick；红石 ANALOG 信号 8 时 640 RPM → 106.7 mL/tick）；
  - 泵↔管/容器：泵低于其**工作体积的 40%**（工作体积 = 1 L 补水线，不是 2 L 总容量）时吸液，否则推液（迟滞，闭环单泵即可循环）；泵只接受水；
  - 泵↔泵：按体积均衡（串联泵可接力）；
  - 管/泵→夹套：只交换**水**。夹套先由相邻管/泵蓄到工作液位（≥100 mL 才外送），再从另一个相邻管/泵等量通过流；反应容器不是冷却液来源/去向；无有效进出口时夹套只缓冲；
  - 任意边：气体按质量均衡（夹套边除外）。
- 泵+夹套自动循环：泵相邻夹套、`effectiveSpeedRpm() > 0` 且泵储罐有水（或能自吸相邻水源）时，夹套按
  `flow = min(2 L/s, 有效RPM × 2 / 300)` 循环，**与 EXTRACT/INSERT 模式无关**；外部水箱经泵储罐补水即可。
  红石 ANALOG 把泵调到 160 RPM 时夹套流量 1.067 L/s；300 RPM 及以上被 2.0 L/s 的管道上限饱和。
- 所有传输走 `FluidTransport`（热路径复用 id 列表，零逐边分配），质量守恒；`PipeBlockEntity` 无流体时不活跃。
- **设计说明**：泵的 EXTRACT/INSERT 模式决定它与**相邻容器**的直接抽取/送入（每 10 tick 一次），管道网络本身按液位迟滞循环；这样单个泵也能推动闭环冷却水。
- 冷却夹套可以像容器一样用只装水的容器倒入/舀出冷却水（水桶对 500 mL 夹套会浪费，故不支持）。

## 4.5 连续节点（节流 10 tick）

- `DistillationNode`：容器有冷凝管/分馏柱 + 相邻接收瓶或管道 → 每 10 tick 转移 ≤2 g；**冷凝效率按附件缩放**（空气 0.5 < Liebig/Allihn 0.95 < 蛇形 0.98）；未冷凝部分回到烧瓶而不是消失；接收瓶满时蒸馏物回到烧瓶。
- `FilterNode`：有固体+液体且带过滤附件。
- `SeparatorNode`：分液漏斗/萃取。
- 这些节点通过 `NetworkNodeBehaviorRegistry` 分发（行为列表在容器上缓存，附件变化才重建）；`op:distill/filter/extract` 保留为单机兼容模式。器材类型自身的 flags 现在也会映射为行为（例如 filter flask 的 FILTERS）。

## 4.6 仪器

| 仪器 | 机制 |
| --- | --- |
| 加热套/搅拌器 | 目标温度 + RPM + **功率 0–2000 W**；功率进入 ODE `P_heater`；读档会 clamp；控制模式 MANUAL/ANALOG/SWITCH（§4.7） |
| 冷却夹套 | 六面 TUBE；先蓄冷却水到工作液位，再**通过式**换热：只经相邻管道/泵进、另一相邻管道/泵出等量水；不与反应容器交换冷却液；可用只装水的容器倒入/舀出；冷却到 99 °C 上限后不再吸热；进液流量/温度作为 ODE 冷却边界；泵循环使用泵的有效 RPM |
| 滴加漏斗 | `drop_funnel`/`pressure_equalizing_funnel` 附件；倒入储液（500 mL）；速率 MANUAL 0–10 mL/tick 或 REDSTONE `信号/15 × max` → `injection[]` 源项（含显热，保留试剂纯度）；破坏容器时储液随物品保留，卸下漏斗时倒回漏斗物品 |
| 温度计 | `thermometer` 附件；LINEAR：20–400 °C → 0–15；SWITCH：带设定值/回差/锁存的阈值开关（默认 65 °C、0.5 °C）；温度变化时推送比较器更新（§4.7） |
| 阀门 | `valve` 附件；反应面板右上角切换开/关；关闭时该容器六面端口按 `SEALED` 处理（与容器密封等效），网络拓扑重建后不再进/出液；状态随方块 NBT 保存 |
| 泵 | **只装水**的 2 L 储罐；放在任意水面旁自动吸水 20 mL/tick，**补到 1 L 即停**，因此水桶永远放得进去；水桶/仅水容器可加放；任意面可进/出；状态屏可调转速、EXTRACT/INSERT 与控制模式 |
| 压缩机 | 开关密封容器上方的压力（+200 kPa）；上方没有密封容器时拒绝启动；比较器读到开启状态；压力参与气相平衡（[03 §3.10](03-simulation-kernel.md#310-压力耦合与-le-chatelierp2)） |
| 实验手册 | `chemical:lab_manual`（纸 + 书合成）；右键打开 Ponder 式两章教学界面，带粒子全息预览（§6.13） |

## 4.7 红石控制（P2）

所有红石输入在服务端每 tick 采样一次（`level.getBestNeighborSignal(pos)`），只在值变化时写 `setChanged`
并推 `sendBlockUpdated`；信号本身是瞬态，不写进存档 NBT，但会进 `getUpdateTag` 供面板显示。

### 机器（加热套/搅拌器）

`MachineSettingsBlockEntity.ControlMode`：

| 模式 | 行为 |
| --- | --- |
| `MANUAL` | 永远使用面板设定值（旧行为） |
| `REDSTONE_ANALOG` | 设定值 × `信号/15`（功率、RPM、目标温度都按比例缩放；目标温度从 20 °C 起算） |
| `REDSTONE_SWITCH` | `信号 > 0` 时用满设定值，无信号待机（不加热；容器平滑冷却而不是瞬间回到室温） |

模式随方块 NBT 保存（`controlMode`），信号只随 update tag 同步。面板可切换模式并显示当前信号等级。

### 泵

`PumpBlockEntity` 复用同一 `ControlMode`：ANALOG 用 `设定RPM × 信号/15`，SWITCH 有信号时满设定 RPM，
MANUAL 忽略信号；`effectiveSpeedRpm()` 同时驱动管道流量、泵↔容器传输和冷却夹套循环（§4.4）。
例：设定 300 RPM、ANALOG 信号 8 → 160 RPM → 夹套 1.067 L/s；信号 15 → 300 RPM → 2.0 L/s 上限饱和。

### 滴加漏斗

`VesselBlockEntity.DoseControlMode`：

- `MANUAL`：面板速率 0–10 mL/tick；
- `REDSTONE`：`信号/15 × maxDose`（`maxDose` 由 C2S 包设置并 clamp），信号 0 停止滴加。

有效剂量同时供反应宿主（ODE `injection` 源项）和滴加 tick 使用，所以红石控速会真实改变浓度/放热曲线。

### 温度计开关

`VesselBlockEntity.ThermoMode`：

| 模式 | 输出 |
| --- | --- |
| `LINEAR` | `20–400 °C` 线性映射到 `0–15`（20 °C→0，400 °C→15） |
| `SWITCH` | 阈值开关：`T ≥ setpoint + hysteresis/2` 输出 15，`T ≤ setpoint − hysteresis/2` 输出 0，回差带内保持锁存 |

默认 setpoint 65 °C、hysteresis 0.5 °C；配置 clamp 到 0–400 °C / 0–50 °C。配置通过
`ThermometerConfigC2S`（模式、setpoint、hysteresis）下发，服务端校验距离 ≤8 并 clamp/忽略 NaN。

### 闭环控温示例

把 5 L 烧瓶（3 L 水）放在 400 W 加热套上，装温度计并切到 SWITCH（65 °C / 0.5 °C），
温度计旁放比较器、比较器输出接红石粉回到加热套（加热套设 `REDSTONE_SWITCH`、功率 400 W）：

- 高于 65.25 °C → 比较器断电 → 加热停止 → 温度回落；
- 低于 64.75 °C → 比较器上电 → 恢复 400 W；
- 自测 3600 tick，最后 60 s 每 tick 都在 **64.96–65.25 °C**（最差偏差 0.252 °C，区间跨度 0.293 K 不是死值），
  从 64.9 °C 起也能拉到 65.0 °C。

机器/泵/温度计/滴加的模式与数值都可以被比较器/红石粉直接驱动，所以不需要命令就能搭自动控温、
自动滴加或按温度启停冷却泵。

## 4.8 配置手杖与面板

- 配置手杖**直接右键**（先于方块交互执行）：
  - 机器 → `MachineSettingsScreen`（温度/RPM/功率滑杆、控制模式、当前红石等级）；
  - 容器 → `ReactorScreen`（温度、dT/dt、主/副速率、mol 列表、漏斗滑杆与模式、冷却水、温度计模式/设定值/回差）；
  - 夹套/泵 → `StatusScreen`（夹套只读；泵有转速/模式控制和**水桶槽 + 玩家物品栏**）。
- 命令 `/chemical machine power`、`/chemical vessel dose` 已删除；请用 GUI。
- P3.6 起，多通道反应的 `ReactorScreen` 增加通道表：基础层显示通道名/净速率/累计产物，点“高级”后显示
  条件窗口与催化剂活性；无通道的旧容器保持原界面。通道表通过有界 update tag 同步，不是持久 NBT。
- 同步：`getUpdateTag` 发送 `container + simMoles/simRates/simDTdt/simFunnel/simCoolant/reactionProgress`、
  温度计/滴加配置与机器/泵的控制模式；20 tick 签名节流（容器 revision 比较，不再每次序列化整个容器）；
  泵/夹套每 20 tick 在有变化时推送面板快照；客户端不跑化学。

## 4.9 连续流程设备（P3.4）

5 个 P3.4 连续设备与容器/泵/管道共用同一套六面 TUBE 端口和网络发现，区别是物料以 **mol/s 流股**在设备间
输运，而不是批次容器内容；物理模型在 `core/unitop`，世界侧只保存 Holdup/参数/面板。

| 方块 | 容量 | 端口约定 | 面板参数 | 物理 |
| --- | ---: | --- | --- | --- |
| `cstr_reactor` | 4000 mL | 每个连接面都是进料；其余面为溢流出口（出口=持留组成） | 目标温度、控制器上限、压力 | 理想 CSTR，ODE 速率回调，80 °C 等温控制 |
| `flash_drum` | 2000 mL | `up` 面=气相出口，其余出口=液相；所有入口=进料 | 温度、压力 | Raoult/Antoine 等温闪蒸，单相报 `FLASH_SINGLE_PHASE` |
| `heat_exchanger` | 1000 mL | 所有入口=工艺流，所有出口=工艺出口；冷却剂走壳程设置 | 冷却剂温度/流量、UA W/K | 逆流 LMTD，`H_out = H_in ± Q`，能量闭合 |
| `process_tank` | 10000 mL | 六面 TUBE，按液位吸收/排出 | 设计流量 | 有限容量持留罐 |
| `process_heater` | 1000 mL | 入口→出口 | 热负荷 W | 定热负荷，出口温度由焓服务反解 |

- 端口按方块面命名（`north/south/up/...`）；`ProcessUnits` 把世界面映射到 core 端口并负责
  流股合并/分配，CSTR 的反应速率来自 `WorldCstrReactionModel`（同一套反应注册表/门槛/ODE 内核）。
- 打开面板：空手或配置手杖右键设备；`ProcessScreen`（300×176）参数行带当前值（`-`/`+` 即时刷新），
  右栏显示 `metrics`/`diagnostics`，健康设备显示“无诊断信息”。
- 破坏方块掉落带 `process` NBT 的自身，内容/参数随物品保留；重放/读档恢复 Holdup。
- 与旧管网的关系：默认 **OBSERVE** 只求解/显示，旧 `ApparatusNetwork.flow()` 继续搬运批次容器；
  `/chemical flowsheet commit true` 后由连续设备模型真正输运，旧 flow pass 暂停，避免同一物料被搬两次。
  完整产线示例见 [11](11-p3-flowsheet.md)。

## 4.10 P3.5 连续流程设备

P3.5 新增 5 个连续设备，复用同一 `ContinuousProcessBlock`/`ContinuousProcessBlockEntity` 与 flowsheet
调度路径；区别是 blockstate 带水平朝向 `facing` 与 `active`，模型/纹理为原创（非 `cube_all`），
`ProcessScreen` 增加对应参数/高级指标区。

| 方块 | 容量 | 端口约定 | 面板参数 | 物理 |
| --- | ---: | --- | --- | --- |
| `pfr_reactor` | 3000 mL | 任意面进/出；需预充持留 | 温度、段数 1–100、压力 | `PfrDevice` 串联 CSTR，逐段反应/能量 |
| `extractor` | 4000 mL | solvent 顶/前入口、extract 顶出口、raffinate 底出口 | 温度、级数 1–50、分配 K、压力 | 错流萃取 + 显式 K(T)，物料闭合 |
| `crystallizer` | 4000 mL | 蒸汽顶、固体底、母液前/侧 | 温度、蒸发 g/s、压力 | 溶解度表冷却/简化蒸发，固/母液两出口 |
| `dryer` | 2000 mL | 湿料任意入口、蒸汽顶、干料前/侧 | 热负荷 W、压力 | 对流干燥，湿/干两出口与能量账 |
| `distillation_column` | 6000 mL | feed 任意入口、distillate 顶、bottoms 底；回流为内部端口 | N、feedStage、R、D、压力、冷凝器温度、CMO/全凝/平衡再沸器 | CMO 平衡级 + Wang-Henke，逐级 x/y/T |

- 5 个设备都默认 **OBSERVE**，`/chemical flowsheet commit true` 后输运；区块卸载整网络
  `PAUSED_UNLOADED`；破坏掉落带 `process` NBT、重放/读档恢复 Holdup/settings。
- 精馏塔的 `reflux` 是**设备内部 CMO 流股**（全凝器在模型内部返回），不是外部边；把内部回流
  再接一条外部边会重复计质量。`cmo=false`/部分冷凝/非平衡再沸器返回 `DIST_UNSUPPORTED_MODE`。
- 设备读数、端口证据与专用服务器结果见 [11 §11.8](11-p3-flowsheet.md) 与
  [P3.5 报告](p3/p3.5-report.md)。

### 4.10.1 P4.2 流程设备（1.46.0）

P4.2 追加 5 个流程设备，复用 `ContinuousProcessBlock`/`ContinuousProcessBlockEntity` 与 flowsheet
调度路径，并由 `ProcessUnits` 适配 core 模型；方块、GUI 与 ServerLevel 自测同时交付：

| 方块 | 设备 |
| --- | --- |
| `process_compressor` | 压缩机 |
| `process_absorber` | 吸收塔 |
| `process_gas_separation` | 气体分离 |
| `process_roaster` | 焙烧炉 |
| `process_electrolyzer` | 电解槽 |

五设备的 `ProcessScreen` 已在真实客户端逐台打开并调整参数（1.46.0 发布候选证据）；完整范围与
验收状态见 [release-1.46.0](p4/release-1.46.0.md)。

## 4.11 流程命令与诊断

```powershell
/chemical flowsheet [info|devices|edges|report|diagnostics]   # 看向产线任一设备；控制台/RCON 对已加载网络
/chemical flowsheet compile                                   # 强制拓扑重编译
/chemical flowsheet commit true|false                         # OBSERVE / commit 输运
/chemical stream                                              # 边流股摘要（mol/s、g/s、T、P、组分数）
/chemical routes <target> [maxSteps]                          # P3.6 路线发现（控制台/RCON/玩家）
/chemical vessel channels [pos]                               # P3.6 按容器输出通道名称/速率/累计/活性/条件
/chemical balance [pos]                                       # P3.8 流程快照文本（与 GUI 同一 BalanceSnapshot）
/chemical balance ui [pos]                                    # P3.8 打开 StreamTableScreen（仅玩家）
```

- `report` 打印 `SolveReport`：status/iterations/residual/耗时/failedDevices；`diagnostics` 打印
  `NO_FLOW`、`FLASH_SINGLE_PHASE`、`TANK_OVERFLOW`、`PUMP_DRY_RUN`、`SEP_EXTRACTOR_NO_SOLVENT`、
  `SEP_CRYSTALLIZER_NOT_AVAILABLE`、`SEP_DRYER_NO_FEED`、`DIST_*` 等玩家可见诊断。
- 参数变化（GUI 温度/压力/RPM/UA/段数/级数/K/N/f/R/D）会在下个固定步自动重解；拓扑变化重编译并保留 Holdup。
- 设备所在区块卸载时整网络 `PAUSED_UNLOADED`（不强制加载），恢复后校验拓扑继续。
- 无玩家时（控制台/RCON）`flowsheet`/`stream`/`commit` 对当前已加载的所有网络操作，输出格式与玩家路径兼容。
- P3.6：`routes` 由实际反应网络计算（不是固定配方表），`maxSteps` 默认 4、范围 1–12，每次最多打印 3 条；
  `vessel channels` 按命令触发扫描（玩家看向/最近 16 格，控制台按坐标或所有已加载容器），
  不每 tick 扫描；通道表是 client update tag，因此这是服务端读取通道指标的唯一入口。
- P3.8：`balance` 只读地构造 `BalanceSnapshot`（不 solve/commit）；锚点须在玩家 64 格内、每玩家
  10 tick 最多一次请求；输出与 GUI/叠加层完全一致。`balance ui` 必须在客户端线程打开屏幕，
  因此仅玩家可用；控制台/RCON 用坐标形式。

## 4.13 P3.7/P3.8 新方块、控制器与流程面板

### 4.13.1 P3.7 资源与产品方块

- 资源方块：`salt_ore`、`limestone`、`sulfur_ore`、`peat_block`——完整方块、手写 `elements` 模型
  （非 `cube_all`），真实 loot table（盐/硫/泥炭每块 2 件，石灰石 1 件），挖掘工具标签
  `mineable/pickaxe|shovel`，`RawMaterials` 声明成分并参与元素守恒。
- 产品方块：`polymer_insulation_block`（200 g PE + 100 g PS + 100 g 丙酮）可放置、掉落自身，
  并作为 `distillation_column_polymer`/`dryer_polymer` 的材料。
- 产品物品（10 个）都不是装饰：9 条设备/建筑替代配方会真实消耗；`plastic_fuel` 是可燃 1600 tick
  的熔炉燃料。

### 4.13.2 `controller` 方块（P3.8）

- 水平朝向仪表面板，`active` 状态有亮屏模型；六个面都返回 0–15 模拟信号（方块状态/比较器）。
- 传感器：每 control step 扫描自身 5×5×5 内最近的容器或连续流程设备；PV 源
  `VESSEL_TEMPERATURE`（默认）/`VESSEL_PRESSURE`/`VESSEL_MASS`/`PROCESS_TEMPERATURE`/`PROCESS_LEVEL`；
  无设备=无传感器（故障）。
- 控制：每 20 tick 一次 PID，步长取自身模拟时钟（0.05 s/tick，clamp 0.05–5 s）；输出
  `round(out×15/100)` 写入方块并通知邻居；下方加热套在 `REDSTONE_ANALOG` 模式按 `signal/15`
  缩放功率。600 W 加热套一档 40 W，实测闭环 40.193 °C / ±0.193 °C。
- 面板（`ControllerMenu`/`ControllerScreen`）：SP ±5 °C、Kp ±0.5、Ki ±0.05、Kd ±0.5、
  手动输出 ±5 %、AUTO/MANUAL、故障确认、PV 源切换；显示 PV/SP/OUT 趋势与信号条。
  持久化 SP/增益/模式/限幅/PV 源/积分/步数；信号、PV/OUT 面板与趋势是瞬态。

### 4.13.3 流程查看器（P3.8）

- `StreamTableScreen`：380×216，Streams/Devices/Balance 三页，基础/高级两层；入口是连续设备
  ProcessScreen 的 **Streams** 按钮、反应釜 **S** 按钮或 `/chemical balance ui`。
- `TopologyOverlay`：屏幕空间 HUD（不画世界几何/方块标签），`B` 键或流程表 Overlay 按钮开关；
  12 设备/6 流股/22 行上限，数据每 20 tick 请求一次、5 s 后标记 stale。
- 两者与 `/chemical balance` 共用 `BalanceSnapshot`：同一数值不会在 GUI/叠加/命令之间分叉；
  预算截断显式显示（`+N more`/`N device(s) not shown`）。

## 4.12 性能（实测 1.34.0；P3.4/P3.5 未重跑该管网基准）

| 场景 | 结果 |
| --- | --- |
| 单网络 tick | avg 1.32 µs，worst 19 µs |
| 20 网络 / 100 节点 | avg 60.68 µs/tick，worst 992 µs（预算 2000） |
| 20 反应器 × 100 tick | 21.79 µs/tick/reactor（P3.5 复测 20.91） |
| 空闲容器 | 3.5 µs/tick |
| RK4 | 0.58 µs/step，0.01 B/step |
| 10 级精馏固定步 | P95 0.448 ms（P3.5 服务器实测，见 [performance-baseline](p3/performance-baseline.md)） |

## 4.14 交叉阅读

- 反应如何决定速率/温度/压力：[03](03-simulation-kernel.md) 与 [05](05-content-schema.md)
- 连续设备/PortGraph/产线：[11](11-p3-flowsheet.md)
- P3.5 设备/精馏/分离：[P3.5 报告](p3/p3.5-report.md)、[精馏规格](p3/distillation-spec.md)
- P3.6 结构沙盒/反应通道/路线：[12](12-p3.6-sandbox.md)、[P3.6 报告](p3/p3.6-report.md)、[路线浏览器](p3/route-browser.md)
- P3.7 资源/聚合物/经济：[13](13-p3.7-economy.md)、[p3.7-worldgen](p3/p3.7-worldgen.md)
- P3.8 趋势/PID/流程可视化：[14](14-p3.8-visualization.md)、[p3.8-telemetry-pid](p3/p3.8-telemetry-pid.md)
- P3.9 存档/内容包/API：[p3.9-report](p3/p3.9-report.md)
- 仪器操作流程与红石实验：[06](06-gameplay-and-instruments.md)
- 如何新增器材/节点行为：[08](08-extending.md)
