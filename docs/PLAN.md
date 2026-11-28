# 开发计划与架构方案（Chemistry）

本文件是阶段 1（机制审计）与阶段 2（总体架构）的落地文档，按用户要求只谈机制、
系统、数据、代码、UI、存档与测试；建模/贴图不做重做，仅给"设备外观差异化"的一处
增量方案（见 §6，基于真实玻璃仪器形态）。

## 1. 机制审计（基于当前代码，非推测）

已确认的现状（截至 `chemical-1.3.1`，178 物质 / 125 反应 / 98 器材）：

### 1.1 已实现

| 维度 | 现状 | 关键类 / 数据 |
| --- | --- | --- |
| 物质定义 | id、分子式、中英文名、相态、密度、摩尔质量、熔点/沸点、颜色、危险标签 | `api/Substance`、`data/chemical/substances/builtin.json`（178 条） |
| 相态 | SOLID/LIQUID/GAS；气体按理想气体摩尔体积(24465 mL/mol)折算体积 | `api/SubstanceState` |
| 容器模型 | 质量(克)为准，容量(mL)，体积由密度/气体摩尔体积导出；纯度 0..1；浓度 g/L | `container/SimpleChemicalContainer`、`IChemicalContainer` |
| 浓度/稀释 | 液体浓度随组成归一化（加水稀释真实降低浓度） | `ReactionEngine.normalizeConcentrations` |
| 反应 | 化学计量反应 + 操作(op)：filter/extract/distill/recrystallize/dissolve/cool_crystallize/refine；温度窗、需加热/搅拌/密封、纯度门控(min/max_purity)、产物纯度、exotherm | `reaction/Reaction`、`ReactionRegistry`（125 条） |
| 常识规则 | 水共沸(10)、金属钝化(4)、溶解度(12)、金属活动性(14)、指示剂(4)、溶解度规则(Ksp)、热分解 | `chemistry/*` 各 Registry |
| 反应优先级 | 输入/催化剂量 + 温度决定，确定性排序；匹配缓存(脏标记+60 tick) | `ReactionEngine.refreshMatch` |
| 仪器 | 加热套(可设定 20–400°C)、磁搅拌加热套(温度+0–1200 RPM)、泵(抽取/注入)、管道(每面独立连接、16 段压力)、电解槽 | `blockentity/MachineSettingsBlockEntity`、`PumpBlockEntity`、`PipeNetwork` |
| 附件 3D 建模 | 12 个模型族覆盖全部 ATTACH 器材（冷凝管/漏斗/分馏柱/Y 头/温度计/搅拌桨…） | `client/GlassGeometry`、`AttachmentModels` |
| 存档/同步 | BE 保存容器 NBT + 附件列表；`getUpdateTag/getUpdatePacket`；客户端渲染容错 | `VesselBlockEntity`、`ContainerItemBehavior` |
| 数据驱动 | 物质/器材/反应/规则全 JSON；`tools/audit_data.py` 做引用+原子守恒+沉淀一致性审计；`tools/jar_audit.py` 做资产审计 | `art/data_gen.py`、`tools/*` |
| 测试 | 182 单元/场景检查 + 27 条实验流程 + 16 项世界内集成测试 + 12 项客户端渲染自检 | `debug/*`、`ClientRenderSelfTest` |

### 1.2 缺失 / 不完善（按影响排序）

1. **动力学缺失**：反应是"固定时长 + 一次性结算"（`durationTicks`），没有速率方程、
   可逆平衡、活化能、速率常数、温度/浓度/接触面积/搅拌对速率的影响。
2. **无数值 pH**：只有 acid/base 布尔标签 + 指示剂变色点，没有 `pH` 数值、没有 pKa/pKb、
   没有滴定终点的数值判定。
3. **无压力模型**：只有"密封与否"和管道压力距离；密封容器无压力/超压/泄压概念。
4. **无能量平衡**：只有 `exotherm` 一次性温升；无反应热焓表、无吸热、无热容计算、
   无过热反馈（温度被硬钳 300°C）。
5. **无反应器 GUI**：容器只能空手右键逐条测量，无统一面板显示物质列表/温度/压力/pH/
   进度/产率/警告；进度 `getProgress()` 存在但无 UI 消费。
6. **无 JEI/REI 集成**：`build.gradle` 仅注释了 JEI 依赖，未接入。
7. **调试命令单薄**：只有 `/chemical inspect`，缺 `dump substance`、`debug reactor`、`reload`。
8. **无 Create 兼容层**：当前对 Create 无依赖（也未使用其 API）。
9. **压缩/压缩机缺失**、pH 计/压力表/温度计无独立读数物品（温度计目前是 ATTACH 附件）。

### 1.3 冲突 / 高风险点

- **纯度语义双载**：液体浓度归一化把"化验纯度"当"质量分数"，固体纯度是杂质含量，
  两者在 `purity` 同一字段，重结晶/稀释边界已多次踩坑（已修）。扩展 pH/动力学时不要再
  往 `purity` 塞新语义，改用显式字段。
- **`getUpdateTag` 与增量同步**：目前每次改动全量 `sendBlockUpdated`（flag 3），多反应器
  同时出气体/升温时可能造成包量上升；计划改用周期性同步 + 变更标记。
- **反应匹配每 60 tick 重扫全部 125 条**：目前用缓存压住，但引入动力学后反应集合会更大，
  需要按"物质签名"索引反应，避免线性扫描。
- **固定 tick 步长**：引擎每 10 tick 调一次 `tick()`（`VesselBlockEntity`），但 `ReactionEngine`
  自身无固定仿真步长抽象；引入动力学时统一到可配置 `simulation_step_ticks`。

## 2. 总体架构方案

### 2.1 包结构增量

```
com.chemical
├── chemistry/
│   ├── AcidityRegistry      (本阶段新增) pKa/pKb/强弱酸碱性数据
│   ├── PhCalculator         (本阶段新增) 由组成估算 pH（缓存）
│   └── ... 现有 Registry 不变
├── sim/                    (阶段 4 新增，动力学求解核心，服务端权威)
│   ├── SimulationStep      固定步长的一次推进：能量、反应进度、相平衡
│   ├── KineticsRegistry    反应 JSON 的速率字段(k0,Ea,order,reversible,Keq) 加载
│   ├── KineticSolver        由浓度/温度/搅拌/压力算 dξ/dt，推进进行度
│   └── EnergyBalance        反应热 + 热容 → 温度反馈（替代 exotherm 硬加）
├── reactor/                (阶段 3 起：把 ReactionEngine 迁到更可维护的求解器接口)
├── menu/  + client/        ReactorMenu + ReactorScreen（统一面板）
├── network/                增量/周期同步包（新增 ReactorSyncS2C）
├── compat/                 Create 兼容层（可选、反射/条件类加载，无硬依赖）
└── jei/                    JEI 插件（可选 compileOnly）
```

### 2.2 数据流与 tick 流程（目标态）

```
VesselBlockEntity.tick (每 tick)
  └─ 若 (dirty 或 simStep 到点 且 未休眠)
       └─ SimulationStep.step(container, env)
            ├─ EnergyBalance.apply    // 热源/环境/反应热 → 新温度
            ├─ KineticSolver.advance  // 每个进行中反应推进 dξ，扣除反应物/加入产物
            ├─ PhCalculator.invalidate
            └─ Safety.check          // 暴沸/超压/毒气/腐蚀，可配置
       └─ markDirtyForSync（非每 tick 全量包）
```

- **服务端权威**：`SimulationStep` 只在服务端跑；客户端仅收到周期性 `ReactorSyncS2C` 快照。
- **休眠**：`container 空 && 无热源 && 无进行中反应 && 温度≈室温` 时完全跳过（现有早期返回
  已具备雏形，扩展为"休眠级别"）。
- **缓存**：`KineticSolver` 按"物质签名(contents hash)+温度"缓存反应速率；`PhCalculator`
  按 dirty 标记缓存 pH。

### 2.3 存档/同步方案

- 存档：`SimpleChemicalContainer.serializeNBT` 已存 contents/purity/dissolved；新增字段直接
  加进该 NBT（`progress`、`pressure`、`temperature` 已有），保持向后兼容（缺字段给默认）。
- 同步：加"快照版本号"；容器变化时 `setChanged()` + 每 `sync_interval_ticks`（默认 20）发一次
  `ClientboundBlockEntityDataPacket`，而非每次操作 `sendBlockUpdated`。大包风险用"只发变化
  的物质列表"压缩。

### 2.4 数据驱动 schema（增量）

- `substances`：加 `specific_heat_capacity`(J/g·K)、`formation_enthalpy`(kJ/mol)（可选，缺省给
  经验值）、`ph_contribution` 可选。
- `reactions`：加 `kinetics: {order, k0, activation_energy_kj, reversible, equilibrium_constant,
  solvent, ph_range, pressure_range, catalyst_factor}`（可选，缺省退回当前 duration 模式，
  保证 125 条旧反应无感升级）。
- 新增 `data/chemical/acidity/*.json`（本阶段）。
- 所有 schema 写进 `docs/SCHEMA.md`；`tools/audit_data.py` 加字段校验。

### 2.5 与 Create 兼容层（可关闭，无硬依赖）

- 用 `ModList.get().isLoaded("create")` 判断；`compat/` 内代码通过条件加载/反射访问
  `create` 的 `RotationSpeedHelper`/`KineticBlockEntity`（具体 API 待接入时再核对，不臆造）。
- 旋转动力 → 搅拌 RPM、泵流量、压缩机压缩比的映射表做成 JSON；不满足即回退到默认值。
- 兼容层类只在 Create 存在时才注册，避免 `NoClassDefFoundError`。

## 3. 开发里程碑（最小可玩闭环排序）

- **M0（已完成）**：物质→容器→加料→加热/搅拌→固定时长反应→产物/温度→工具提示/存档。
- **M1 本阶段**：数值 pH + 酸碱性数据 + 指示剂数值化（服务于测 pH 与滴定）。
- **M2**：反应动力学核心（`sim/KineticSolver` + 能量平衡），旧反应兼容；反应器 GUI 面板。
- **M3**：气体压力模型（密封容器 pV 简化）+ 压缩机 + 超压/泄压安全开关。
- **M4**：蒸馏/冷凝/回流细化 + 滴定终点数值判定 + 分液/萃取读数。
- **M5**：JEI 集成（物质/反应信息）、调试命令（dump/debug/reload）、数据包冲突检测完善。
- **M6**：Create 兼容层（可选）+ 性能验收（20 反应器基准）。

## 4. 性能预算与测试

- 目标：20 个活跃反应器，服务端每 tick 模拟开销 < 1 ms 总量（现有空转 ~8 µs/tick/反应器）。
- 手段：固定 `simulation_step_ticks`（默认 10，可配置）、按签名缓存速率、休眠分级、
  离屏反应器降低到 40 tick 一次。
- 测试：`ChemistrySelfTest`（单元）、`WorldIntegrationSelfTest`（真实世界放置/tick）、
  `ClientRenderSelfTest`（渲染）、`verify.ps1`（审计+构建+无头自测+客户端看门狗）。

## 5. 验收标准映射

| 标准 | 落地方式 |
| --- | --- |
| 完整实验流程 | `WorkflowSelfTest` 27 条 + `EXPERIMENTS.md` 31 节 |
| 质量守恒/化学计量 | `tools/audit_data.py` 原子守恒硬门槛 |
| 存档恢复 | BE NBT 往返测试（`ChemistrySelfTest` + 世界集成测试） |
| 多人一致 | 服务端权威 + 快照同步（M2/M3 落地） |
| 20 反应器无卡顿 | 性能基准 `[PERF]`（现有 8 µs/tick，随 M2 复测） |
| 数据包扩展 | 全 JSON + 审计（不写 Java） |
| 清晰日志/提示 | `chemical.msg.*` 全量 + 日志级别（已有） |

## 6. 设备外观差异化（增量，不重做建模）

基于真实玻璃仪器的形态差异（本地检索确认，供后续 `art/mcgen.py` 微调）：

- **蒸馏烧瓶(distillation flask)**：圆底 + 瓶颈中部伸出一根**下斜侧管(side arm)**，用于接
  冷凝管——区别于"圆底烧瓶 + 外接蒸馏头"的组合。参见
  [sciencing.com: uses of a distilling flask](https://sciencing.com/uses-distilling-flask-8111625.html)。
- **蒸馏头(distillation head / three-way adapter / Claisen head)**：独立三通/双颈件，主口插
  温度计、支管接冷凝管；**Claisen 头**是双颈 + Vigreux 凹齿，可同时装温度计和加料。
  参见 [chemicalbook.com Claisen head](https://www.chemicalbook.com/ProductChemicalPropertiesCB52099575.htm)。
- **冷凝管三种**：Liebig（直形，内管直通外套）；Allihn（球形，内管带泡，回流/冷却面积大）；
  Graham/coil（蛇形盘管）。参见 [Merriam-Webster Allihn](https://www.merriam-webster.com/dictionary/allihn)。
- **分液漏斗(separatory funnel) vs 滴液漏斗(dropping/addition funnel)**：前者球形+下旋塞，
  用于萃取分液；后者带**恒压支管**，用于控制滴加。参见
  [bing dict separatory funnel](https://www.bing.com/dict/separatory-funnel)。
- 落地：把 `distill_flask` 与 `y_tube`（蒸馏头/克氏头）在 `AttachmentModels`/`mcgen` 中拆成
  不同几何：侧管角度、双颈、Vigreux 齿；`sep_funnel` 与 `drop_funnel` 区分球形/恒压支管。
