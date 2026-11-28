# 04 装置与管网

[文档库首页](README.md) · 上一章：[03 仿真内核](03-simulation-kernel.md) · 下一章：[05 数据格式](05-content-schema.md)

> 适用版本：`chemical-1.30.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-11-28

## 4.1 容器模型

`IChemicalContainer`（`SimpleChemicalContainer`）：

- 内容：`Map<String, Double>` 克数 + 每种纯度；`capacity` mL；`temperature` °C；`sealed`；`pressureBoostKpa`；`dissolved` 集合。
- 体积：固体/液体按密度，气体按 `24465 mL/mol @25°C`。
- 密封：`sealed && !sealLeaking`；`sealLeaking` 是瞬态（附件不匹配/缺件），不写 NBT。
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
| `VesselBlockEntity` | 容器；跑反应引擎；附件/密封/温度；漏斗储液；同步快照 |
| `PipeBlockEntity` | 管道节点；250 mL 缓冲；六面 TUBE 端口 |
| `PumpBlockEntity` | 泵；储罐；RPM 决定流量预算；可作网络节点 |
| `CoolingJacketBlockEntity` | 冷却夹套；500 mL 冷却液；与相邻容器换热；进液/回水 |
| `MachineSettingsBlockEntity` | 加热套/搅拌器设置：目标温度、RPM、功率；配置手杖打开 GUI |

## 4.4 管网

- **节点**：容器、泵、管道、夹套（`NetworkNode`）。**边**：两个节点端口互相连接且标准相容。
- 发现：`TopologyScanner` 从脏位置 BFS；`NetworkScheduler` 只重建脏网络（≤64/网络 tick），活跃网络才 tick，空网络休眠。
- 流量（`ApparatusNetwork.flow`，每条边每 tick 预算）：
  - 管↔管：液体按体积均衡；
  - 管→容器：仅当容器液体更少（防回流）；
  - 泵→管：`50 mL/tick × RPM/300`（上限 400）；
  - 泵↔管/容器：泵 <40% 容量时吸液，否则推液（迟滞，避免同 tick 往返）；泵只接受水；
  - 管/泵→夹套：只交换**水**，从相邻管/泵进水，夹套把**等量**冷却液从另一个相邻管/泵推出（through-flow）；反应容器不是冷却液来源/去向，无有效进出口时夹套只缓冲；
  - 任意边：气体按质量均衡（夹套边除外）。
- 所有传输走 `FluidTransport`，质量守恒；`PipeBlockEntity` 无流体时不活跃。

## 4.5 连续节点（节流 10 tick）

- `DistillationNode`：容器有冷凝管/分馏柱 + 相邻接收瓶或管道 → 每 10 tick 转移 ≤2 g；冷凝效率来自附件；无接收/无管道不运行。
- `FilterNode`：有固体+液体且带过滤附件。
- `SeparatorNode`：分液漏斗/萃取。
- 这些节点通过 `NetworkNodeBehaviorRegistry` 分发；`op:distill/filter/extract` 保留为单机兼容模式。

## 4.6 仪器

| 仪器 | 机制 |
| --- | --- |
| 加热套/搅拌器 | 目标温度 + RPM + **功率 0–2000 W**；功率进入 ODE `P_heater` |
| 冷却夹套 | 六面 TUBE；**通过式**换热：只经相邻管道/泵进、另一相邻管道/泵出等量水；不与反应容器交换冷却液；冷却液不蒸发，热量随回水带走；进液流量/温度作为 ODE 冷却边界 |
| 滴加漏斗 | `drop_funnel`/`pressure_equalizing_funnel` 附件；倒入储液（500 mL）；面板滑块 0–10 mL/tick → `injection[]` 源项（含显热） |
| 温度计 | `thermometer` 附件；容器方块按温度输出 0–15 红石 |
| 泵 | **只装水**的 1 L 储罐；放在任意水面旁自动补水 20 mL/tick；水桶/仅水容器可加放；任意面可进/出；状态屏可调转速与模式 |

## 4.7 配置手杖与面板

- 配置手杖右键：
  - 机器 → `MachineSettingsScreen`（温度/RPM/功率滑杆）；
  - 容器 → `ReactorScreen`（温度、dT/dt、主/副速率、mol 列表、漏斗滑杆、冷却水）；
  - 夹套/泵 → `StatusScreen`（只读仪表盘）。
- 命令 `/chemistry machine power`、`/chemistry vessel dose` 已删除；请用 GUI。
- 同步：`getUpdateTag` 发送 `container + simMoles/simRates/simDTdt/simFunnel/simCoolant`；20 tick 签名节流；客户端不跑化学。

## 4.8 性能（实测）

| 场景 | 结果 |
| --- | --- |
| 单网络 tick | avg 4.33 µs，worst 52 µs |
| 20 网络 / 100 节点 | avg 82.21 µs/tick，worst 906 µs（预算 2000） |
| 20 反应器 × 100 tick | 20.87 µs/tick/reactor |
| RK4 | 0.58 µs/step，0.01 B/step |

## 4.9 交叉阅读

- 反应如何决定速率/温度：[03](03-simulation-kernel.md) 与 [05](05-content-schema.md)
- 仪器操作流程：[06](06-gameplay-and-instruments.md)
- 如何新增器材/节点行为：[08](08-extending.md)
