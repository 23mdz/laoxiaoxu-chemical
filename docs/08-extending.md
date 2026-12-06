# 08 扩展指南

[文档库首页](README.md) · 上一章：[07 测试与性能](07-testing-and-performance.md) · 下一章：[09 版本与路线](09-changelog-and-roadmap.md)

> 适用版本：`chemical-1.40.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-05

## 8.1 加物质

1. 在 `data/chemical/substances/` 新建 JSON（数组或 `{"substances":[...]}`）。
2. 必填：`id/formula/state/molar_mass/density/melting_c/boiling_c`；显示名/颜色/flags 可选但有默认。
3. `state` 决定 ODE 速率律：`gas` 走分压活度 `a_i = x_i·P/P0`，`solid`/`liquid` 走浓度 `C_i`。
4. 运行 `python tools/audit_data.py` 检查引用；`/chemical reload`（等价 `/chemistry reload`）热加载；`/chemical give substance <id> [克数] [纯度]` 在游戏内取用。density/molar_mass 必须有正值，否则该条目被记录并跳过。
5. 新增/改名物质或反应后运行 `python tools/gen_lang.py`：按数据里的 `name_en/name_zh` 补齐缺失的 `chemical.substance.*` / `chemical.reaction.*` 翻译（幂等，保留 UTF-8 无 BOM）。

## 8.2 加反应（只有 ODE）

**P2 起没有 legacy 路径**：`op` 缺省/`"none"` 的反应必须写 `kinetics.solver = "ode"`，
否则注册表拒绝该条目（日志 `Rejecting reaction …: op=none requires kinetics.solver=ode`）。
P3.4 的连续 CSTR 与 P3.5 的 PFR 直接复用同一份反应 JSON 与 ODE 速率内核（`WorldCstrReactionModel`），
因此新反应不需要为连续设备再写一份数据；CSTR/PFR 只额外要求 `REACTOR`/`MIXES` 与温度/催化剂门槛
（[11 §11.6](11-p3-flowsheet.md)、[11 §11.8](11-p3-flowsheet.md)）。
最小 ODE 样板：

```json
{
  "id": "my_reaction", "name_en": "My Reaction", "name_zh": "我的反应",
  "inputs": [{"id": "ethanol", "grams": 46.0, "min_purity": 0.8}],
  "catalysts": [{"id": "sulfuric_acid", "grams": 1.0,
                 "deactivation_rate_per_s": 2e-6,
                 "deactivation_energy_kj_per_mol": 80, "rate_order": 1}],
  "outputs": [{"id": "ethyl_acetate", "grams": 88.0}],
  "vessel_flags": ["REACTOR"], "min_temperature": 60,
  "enthalpy_kj_per_mol": -5.0,
  "kinetics": {
    "solver": "ode",
    "rate_constant_per_s": 0.002,
    "activation_energy_kj_per_mol": 50,
    "orders": {"ethanol": 1},
    "reversible": true, "keq": 4.0
  }
}
```

- `kinetics.solver` 必填 `"ode"`；`rate_constant_per_s`（298.15 K）必须 >0；`Ea` 0–500 kJ/mol；
  `orders` 缺省用计量系数；`keq` 是浓度基 `K_c`（旧名 `equilibrium_constant` 仍接受）。
  可逆反应自动展开正/逆两条基元反应，逆反应前因子按 298.15 K 锚定（[03 §3.8](03-simulation-kernel.md)）。
- **催化剂**：除 `id/grams/min_purity` 外可写 `deactivation_rate_per_s`（298.15 K 的 k_d，默认 1e-5）、
  `deactivation_energy_kj_per_mol`（默认 80）、`rate_order`（默认 1）。速率乘 `C_cat^rate_order`，
  催化剂按 `k_d(T)` 一阶失活；高温反应把 Ea 调低才能得到可用寿命（见 [P2 催化剂校准](p2/catalyst-tuning.md)）。
- **气相/压力**：`state:"gas"` 的物种用活度 `x_i·P/P0`；可选用 `pressure_range_kpa` 设硬门槛。
  含气相的可逆反应，适配器会自动把 `keq` 从 `K_c` 换算成 `K_a`（`K_a = K_c·(RT0/P0)^{Δν_gas}`），
  不要自己手算。体积固定，压缩机的 200 kPa 只提高 `P_total`（不改变体积/分压组成）。
- **伪反应**：`evaporate_water`/`dry_contents` 这类纯消耗反应可以没有 `outputs`，仍写 `solver:"ode"`。
- **单元操作**：`op` 取 `distill/filter/extract/...` 时不需要 kinetics，引擎按 `duration_ticks` 节拍调用一次 `OperationRegistry`；新增 op 见 §8.4。

标定方法：

1. 选定工作温度与目标 95 % 转化时间 `t95`（秒）；注意内核每 **0.5 s** 积分一次（`OdeReactionAdapter.DT_SECONDS`），`duration_ticks` 与 k0 的换算基准是 0.5 s/tick。
2. 由级数反推 `k(T)`：一级 `k≈3/t95`；二级等浓度 `k≈19/(t95·C0)`。
3. `k(298)=k(T)·exp(Ea/R·(1/T−1/298))`。
4. `A0` 不用写：适配器由 `k(298)` 与 `Ea` 计算。
5. `ΔH` 用文献/现有 `enthalpy_kj_per_mol`；没有则用 `exotherm × 批热容 / 批摩尔数` 估算（`exotherm` 字段本身已删除，只作为估算公式）。
6. 运行审计 + JUnit + 无头自测：曲线平滑、无 NaN、质量守恒 ±5 %（见 §8.9）。

批量迁移旧数据可以用 `python tools/migrate_legacy_ode.py --check/--recompute/--report`（幂等，
k0 按 `-ln(0.05)/(duration_ticks×0.5)`）；现成结果见 [P2 数据迁移报告](p2/migration-report.md)。

## 8.3 加器材

在 `assets/chemical/apparatus/builtin.json`（或内容包模组的同名文件；世界存档的 `datapacks/` 不扫描）添加：

```json
{"id":"my_flask","name_en":"My Flask","name_zh":"我的烧瓶","shape":"flask",
 "capacity":500,"capacities":[250,500,1000],"flags":["PLACEABLE","REACTOR"],
 "port_type":"GROUND_JOINT","condensing_efficiency":1.0,"behaviors":[],
 "color":"#CFE9F5","prompt":"glass flask"}
```

- 内置器材随 jar 注册方块/物品；**运行时新增**的 `PLACEABLE` 器材使用通用方块 `chemical:apparatus`（NBT id），`/chemical give apparatus <id>` 获取。
- 外观由 `shape` 与生成脚本决定；新 shape 需要模型/贴图管线。
- 删除/覆盖：`content_pack.json` 或同名覆盖文件。

## 8.4 加节点行为 / 反应操作

```java
NetworkNodeBehaviorRegistry.register(new NetworkNodeBehavior() {
    public String id() { return "my_behavior"; }
    public void onNetworkTick(NetworkNode node, ApparatusNetwork net) { /* ... */ }
});
```

- 器材 JSON `behaviors:["my_behavior"]` 即启用（内置行为仍要求对应物理附件/器材 flags，例如蒸馏需要冷凝管）；容器类型自身的 flags 也会映射为行为。未知行为被忽略并记录。内置行为列表在容器上缓存，附件变化时重建。
- 反应操作：`OperationRegistry.register("my_op", (engine, reaction) -> { ... });`，JSON `op:"my_op"` + `duration_ticks`（节拍）。
- 行为/操作实现需要 Java；**使用**完全由 JSON 决定。

## 8.5 规则扩展

- `thermo/`：给物质补比热（J/g/K）。
- `acidity/`：pKa/酸碱强度；`indicators/` 颜色。
- `solubility/`：溶解度曲线；`rules/solubility_rules.json` 规则开关。
- `azeotropes/`：共沸组成/沸点。
- `passivation/`：钝化金属（只阻断同时消耗该金属与该酸的反应）。
- `rules/decomposition.json`：高温分解（`amount` 必须 > 0）。
- `safety/`：压力/暴沸/毒气/腐蚀开关（都会生效）。

字段细节见 [05-content-schema.md](05-content-schema.md)。

## 8.6 内容包与删除

```json
{"schema_version":1,"disabled":["water"],"removed":["some_reaction"]}
```

- 可来自任意模组 jar 的 `data/chemical/content_pack.json` 或 `config/chemical/content_pack.json`；按顺序合并。
- `schema_version` 大于当前会被拒绝。
- 删除后旧存档安全（missing 标记 + 导出/清除）。
- `/chemical audit content` 报告引用缺失。

## 8.7 可选兼容

- **JEI**：`compat/jei` 信息分类，compileOnly 本地 jar；无 JEI 不加载。
- **Create**：`compat/CreateCompat` 仅做存在性/条件映射（config/chemical/compat/create.json），当前未把映射接入泵转速/流量（见 09 已知限制），无 Create 不崩。
- 新增兼容层必须条件加载，不能成为硬依赖。

## 8.8 API 稳定性

| API | 状态 |
| --- | --- |
| `SubstanceManager`、`ReactionRegistry`、`ApparatusRegistry`、`PortType/PortRegistry` | 稳定 |
| `IChemicalContainer`、`ContainerTransfer`、Capability | 稳定 |
| `Reaction` / `Reaction.Kinetics` / `Reaction.Catalyst`、`OdeReactionAdapter` | 1.34 起稳定（legacy 字段已删除） |
| `chemistry.ThermalModel`、`chemistry.PressureModel` | 稳定（1.27+ / 1.34 压力耦合） |
| `sim.*` 内核（`OdeSolver`、`Rk4Solver`） | 实验（1.28+，接口可能扩展） |
| `sim.ImplicitEulerSolver` | 实验（1.34 预研，非默认；`-Dchemical.solver=implicit` 入口预留） |
| `NetworkNodeBehavior`、`ReactionOperation` | 稳定（1.21+） |
| `core.species` / `core.thermo` / `core.stream` / `core.flowsheet` 契约 | **稳定（P3 冻结）**：`SpeciesCatalog`、`ThermoApi.*`、`MaterialStream/Inventory`、`PortSpec/FlowDevice/SolveReport` |
| `core.unitop.impl.*` 设备与 `CstrReactionModel` | 实验（1.35 P3.4）：可新增设备/参数，接口扩展会标注 |
| `core.unitop.pfr` / `distillation` / `separation`（P3.5） | 实验（1.36）：模型/诊断码可扩展，`FlowDevice`/`ThermoApi` 契约不变 |
| P3.5 二元 VLE / 溶解度数据（`properties/binary`、`properties/solubility`） | 稳定 schema（1.36）：新增数据只需加文件，不改加载器 |
| `Reaction.Channel` / `ChannelConditions`（P3.6） | 稳定 schema（1.37）：新增通道只需数据；带通道反应不写顶层动力学 |
| `core.sandbox.*`（P3.6） | 实验（1.37）：图/模式/模板/变换 API 可扩展，行为确定性不保证跨大版本 |
| `reaction.route.*`（P3.6） | 实验（1.37）：路线 API/上限可调整，`RouteResult` 状态语义保持 |
| 物质 `structure`/`functional_groups`（P3.6） | 稳定 schema（1.37）：可选字段，缺省不影响加载；结构必须与分子式一致 |
| `core.polymer` 描述符/目录（P3.7） | 稳定 schema：新增聚合物只需 `data/chemical/polymer/*.json`；描述符字段校验失败拒绝，不造物性 |
| `core.telemetry`（`TrendRecorder`/`PidController`，P3.8） | 稳定（纯 Java，构造期校验；容量/通道上限固定） |
| 控制器 PV 源/菜单按钮（P3.8） | 实验：PV 源枚举与按钮 id 可扩展；先用 `ControllerSelfTest` 覆盖 |
| `com.chemical.api` 1.0.0、`DeviceModelProvider`/`PropertyProvider` SPI（P3.9） | **稳定**：只增不改；破坏性变更升 MAJOR；ServiceLoader 文件 + 手工注册 + 有界报告 |
| `core.save` schema/迁移（P3.9） | 稳定（纯 Java）：新增字段按分类加 v2→v3 迁移；禁止缺口/重复 fromVersion |
| 内容包 schema v2（P3.9） | 稳定：`content` 段声明文件；v1 disabled/removed 语义不变 |
| `apparatus.flowsheet.*`（`FlowsheetScheduler`/`WorldFlowDevice`/`ProcessUnits`） | 实验（1.35 P3.4，MC 适配层可随方块模型演进） |
| `compat.jei.*`、`compat.CreateCompat` | 实验 |

已发布 API 删除前需标注 `@Deprecated` 并保留至少一个大版本。1.34.0 删除的旧 API：
`reaction.KineticSolver`、`reaction.Stoichiometry`、legacy `ReactionEngine` 状态机方法。

## 8.9 测试要求

- 纯数据：`audit_data.py`（0 problems / 0 warnings）+ 游戏 `/chemical dump ...`；新增 `op:none` 反应必须
  `solver:"ode"`（多通道反应在每个 `channel.kinetics` 里写，不写顶层动力学）。
- ODE 参数：JUnit 固定/变温曲线 + 质量/能量守恒；催化剂参数补失活半衰期断言；气相反应补压力平衡断言（参考 `KernelPhysicsTest`）。
- 结构/官能团（P3.6）：新增 `structure` 必须与 `formula`/`molar_mass`/元素计数一致（审计 + `OrganicStructureDataTest`）；
  新增官能团用 pattern/JSON，不要改固定 enum；模板产物必须映射已登记物质或显式 `UNREGISTERED`，不得造物性。
- 通道（P3.6）：逐通道守恒/动力学/条件校验；补一条条件切换或产物分布变化的 JUnit/ServerLevel 用例
  （参考 `ReactionChannelTest`/`P36ChannelSelfTest`），并验证旧单通道数据不回归。
- 路线（P3.6）：新增可生产反应/通道后，检查 `/chemical routes` 与 `RouteBrowserTest` 的目标路线不写死；
  路线数量/上限变化要记录，不要把开放网络改回固定配方表。
- P3 数据：物质可选 `functional_groups/structure/properties` 必须通过 catalog/守恒校验；热力学数据只能写在有效区间内，
  缺数据要返回失败而不是 clamp（`core/thermo` 测试）。
- 新单元操作/设备：在 `core/unitop/impl` 实现 `FlowDevice` 并补纯 Java JUnit（守恒/失败诊断）；MC 侧在
  `ProcessUnits`/`ContinuousProcessBlockEntity.Kind` 注册，补 `ContinuousUnitSelfTest` 的 ServerLevel 用例。
- 新器材/行为：自测（无头）暴露最小用例在 `com.chemical.debug`；新控制/红石逻辑参考 `RedstoneControlTest`。
- 新流程/产线：至少一条 `ProductionLineSelfTest` 端到端用例（指标、回收对照、守恒、确定性、保存重进、诊断）。
- 兼容层：无依赖环境启动冒烟 + 条件加载日志。
- 发布前：`./gradlew test`（779 项/94 套件）、`python tools/audit_data.py`、`tools/verify.ps1 -ClientSeconds 85`
  （2031 checks + 29 walkthroughs，客户端 22 render checks）全绿；产线/设备/通道/路线/存档/内容包改动
  再加 GUI/专用服务器验收记录。

## 8.10 P3 流程扩展（unitop / 设备 / 产线）

P3 的 core 是**冻结契约**，扩展点有意留了三层：

1. **纯 Java 设备**（`src/main/java/com/chemical/core/unitop/impl`）：
   - 继承 `AbstractFlowDevice` 或直接实现 `FlowDevice`，端口用 `PortSpec`（`LIQUID/GAS/SOLID/ENERGY`，
     `IN/OUT`，容量/阀位）；`evaluate(DeviceContext)` 读进料流/写出口流/更新 `Inventory`。
   - 失败用 `UnitOpException`（带 `UnitOpDiagnostics` 代码）或 `DeviceException`，不要抛未声明异常；
     数值问题返回诊断，不静默 clamp。
   - 有热/能量需求的设备应注入 `ThermoApi.EnthalpyService`/`EnergyBalanceModel`，不要自己写 Cp 表。
2. **反应耦合**：CSTR 通过 `CstrReactionModel.react(T, inventory, dt)` 注入速率（mol/s）；
   新连续反应器可复用 `WorldCstrReactionModel` 的注册表/门槛/ODE 缓存逻辑，或实现同一回调。
   不要在 unitop 里复制反应匹配/Arrhenius；`OdeReactionAdapter.ratesMolPerSecond` 是唯一速率入口。
3. **世界设备**：新方块用 `ContinuousProcessBlockEntity.Kind` + `ProcessUnits.create` 映射到 core 设备；
   端口按方块面命名，`FlowsheetCompiler`/`PortGraphBuilder` 自动编译。参数通过
   `ContinuousProcessBlockEntity` 的 settings/`ProcessMenu` 暴露，面板值走 update tag，持久化只写 settings/holdup。
4. **测试要求**：新增设备至少覆盖守恒/能量、失败诊断、`ServerLevel` 编译/求解、保存重进；
   新产线补四指标（单程/总流程转化率、收率、选择性、纯度）与回收开/关对照，并把读数写进文档，
   不放宽断言糊弄。环境限制（专用服务器/双客户端/GUI）要如实标注“未验证”。

## 8.11 P3.5 扩展点（热力学 / PFR / 精馏 / 分离）

1. **二元活度数据**（`data/chemical/properties/binary/*.json`）：新增 pair 只需加文件并在 `index.json`
   登记；必须双向、写明 `a`/`b`（或能量形式 g）、α、T 窗口、source/confidence，`fit`/`validation` 分开；
   不要为了“能算”把缺参数写成 ideal。加载器的严格校验与拒绝规则见 [05 §5.11](05-content-schema.md)。
2. **溶解度数据**（`data/chemical/properties/solubility/*.json`）：新增溶质要给出 `points`
   （温度-溶解度点表）、单位、来源、有效区间；`CrystallizerDevice` 缺数据时显式失败，不用固定比例。
3. **新 VLE/活度实现**：实现 `ThermoApi.VleModel`/`ActivityModel`，通过构造注入设备，不要复制公式到
   设备内部；缺数据必须抛 `MissingThermoDataException`/`VleConvergenceException`，ideal 近似只能走
   单独命名 API 并在结果里带 warning。
4. **新反应器/分离设备**：PFR 可换用新的离散/求解策略，但必须保留 `FlowDevice` 契约、物料/能量闭合、
   确定性；精馏若扩展为严格 MESH 必须新增独立模式（**不得原地改写 CMO 语义**），并继续用
   [精馏规格](p3/distillation-spec.md) 的 D 扫描/验收框架做确定性验证。
5. **新 MC 设备**：在 `ContinuousProcessBlockEntity.Kind` 追加枚举（保持旧存档 ordinal 稳定）、
   `ProcessUnits.create` 映射、`ProcessScreen` 参数行/高级指标、recipes/lang/JEI；方块要有原创模型/
   纹理与朝向/active 状态，禁止 `cube_all` 占位；测试至少覆盖放置/参数/commit/保存重进/诊断。
6. **性能**：精馏类设备的热路径不要每次 `new` Map/对象；优先复用数组与确定性热启动。
   10 级塔固定步预算 ≤2 ms（P3.5 实测 P95 0.448 ms），新增设备要报告 avg/P95 与精度是否变化。

## 8.12 P3.6 扩展点（结构 / 通道 / 路线）

1. **结构数据**（`substances/*.json` 的可选 `structure`/`functional_groups`）：按 §5.2 写
   `atoms:[{element,formal_charge,implicit_hydrogens?,mass_number?}]` 与 `bonds:[{first,second,order}]`；
   芳香环按项目约定写交替单/双键。结构必须与 `formula`/`molar_mass` 对得上，否则审计/JUnit 拒绝；
   同分异构体靠不同规范键区分。**不要**在 Java 里为某个物质 id 写特殊分支。
2. **官能团/子结构模式**：`FunctionalGroupPattern.builder(...)` 或 `PatternJson.parse(...)`；原子约束
   （元素集合/电荷区间/隐式 H 区间/度区间）+ 键约束（允许键级集合）。新增模式不需要改 matcher；
   缓存 key 是 `(pattern, 规范化 host 图)`，热路径不要每次重建 pattern。
3. **反应模板**：`ReactionTemplate`（槽/映射/新原子/键编辑/原子编辑/副产物/条件）在构造期校验；
   `MolecularGraphTransformation` 负责位点枚举/守恒/去重/目录映射。模板是**显式作者规则**，不是预测器：
   必须人工确认它只匹配目标局部环境；未登记产物保留 `UNREGISTERED`、`properties()` 为空。
   当前限制：无环感知/保护基/立体化学；C=C 模式会匹配芳香环 Kekulé 双键（需在设计模板时规避）。
4. **反应通道**（`reactions/*.json` 的 `channels`）：每条通道给独立 `inputs/outputs/catalysts/kinetics/
   enthalpy_kj_per_mol/conditions`；父级不写顶层动力学。条件用 `solvents/ph_range/functional_groups/
   temperature_c/min_catalyst_activity/poison_ids/regeneration_ids/phase`；通道温度窗口必须包含在父窗口内。
   数据审计逐通道守恒/引用；新增通道要补 `P36MultiChannelDataTest` 风格的解析 + 引擎条件用例。
5. **路线**：`reaction.route.RouteBrowser` 自动读取 `ReactionRegistry`（含通道/可逆逆向），**不要**维护
   固定路线列表。新增可生产反应后，JUnit `RouteBrowserTest` 的目标路线集合/上限断言可能变化，按实际
   数据更新并记录；路线只保证化学计量可达，不能据此声称过程可行。
6. **命令/UI**：`/chemical routes`、`/chemical vessel channels` 是只读查询入口；通道表只走有界 update tag，
   不要每 tick 扫描全服或把通道指标写进持久 NBT。GUI/CLI 文本用 lang key/`RouteConditions.summary(...)`，
   无上限用 `—`/本地化“无上限”。
7. **测试要求**：结构/模板 → `core.sandbox` JUnit + `ReactionTemplateDataTest`；通道 → 解析/条件/守恒/
   分布 JUnit + `P36ChannelSelfTest` ServerLevel；路线 → 数据/算法/命令 JUnit；UI → `ClientRenderSelfTest`。
   全部改动跑 `audit_data.py` + `gradlew test` + `verify.ps1 -ClientSeconds 85`（779/2031 基线）。

## 8.13 P3.9 扩展点：内容包 v2、公共 API 与存档 schema

### 8.13.1 内容包 v2

- 在内容包目录写 `content_pack.json`：`schema_version: 2` + `content` 段声明文件（见
  [05 §5.7.2](05-content-schema.md)）；文件必须同目录、`.json`、无路径逃逸。
- 反应条目复用 `{"reactions":[...]}`（支持 `channels`）；物质同 `builtin.json` 条目；
  官能团用 `{"patterns":[...]}`；模板/路线用内容包小格式。
- 校验是**先全量后原子注册**：任一引用/数值/步骤错误 → 整包拒绝且无残留；报告最多 64 条。
- 不要用 v1 清单写 `content` 段（会被明确拒绝）；不要依赖 `datapacks/` 目录。

### 8.13.2 公共 API 与 ServiceLoader

- 稳定面：`com.chemical.api` 全包 + `core.*.*Api`（`SpeciesApi`/`StreamApi`/`FlowsheetApi`/`ThermoApi`）；
  `core` 的 impl/unitop/thermo 实现与数据适配器是内部实现。
- 新增设备模型：实现 `DeviceModelProvider`（`modelId()` 合法 id + `create(deviceId, parameters)` 返回纯 Java
  `FlowsheetApi.FlowDevice`），在 `META-INF/services/com.chemical.api.DeviceModelProvider` 注册；
  不需要 import Minecraft。`ApiExtensions.deviceModel(id)` 查询。
- 新增物性：实现 `SpeciesApi.PropertyProvider` 并注册 `META-INF/services/com.chemical.core.species.SpeciesApi$PropertyProvider`；
  provider 抛异常/返回非有限值会被隔离并写 `ExtensionReport`，不会拖垮查询。
- 手工注册 `registerDeviceModel`/`registerPropertyProvider` 可用于测试；重复 id 取第一个并记 failure。
- 版本策略：`ApiVersion` 1.0.0；只增不改不删，弃用至少保留一个 MINOR，破坏性变更升 MAJOR。
  `CoreNoMinecraftTest` 会扫描 `core/**` 与 `api/**` 禁止 MC 引用（唯一豁免 `PolymerCatalog`，历史数据资源适配器）。

### 8.13.3 存档 schema 扩展

- 新增持久字段：在对应分类把 `SaveSchema` 升到 v3 并写 v2→v3 迁移 + defaults（只填缺失键）；
  不要直接改 v2 语义。
- 瞬态字段不要写 NBT；网络 update tag 已带 `chemical_update_tag`，迁移会跳过。
- 迁移失败/未来版本必须原样保留原 tag；新迁移要补 `LegacySaveMigrationTest` 风格 fixture 与
  `SaveMigrationSelfTest` 的真实 ServerLevel round-trip。

## 8.14 P3.7/P3.8 扩展点

- **资源 worldgen**：新增资源按 `configured_feature`/`placed_feature`/`forge:biome_modifier`/loot table/
  `RawMaterials` 五件套添加；密度从 `ResourceDensityConfig` 读，不要硬编码在 JSON。
- **聚合物**：往 `data/chemical/polymer/*.json` 加描述符；必须与已登记物质公式/密度一致，
  非实测 Mn/Mw/PDI 必须标 `ESTIMATED` 并写 note；产品配方用 `PolymerProductSelfTest` 的守恒断言。
- **趋势/控制器**：`TrendSources.resolve` 添加新设备类型；控制器 PV 源在 `PvSource` 枚举/菜单按钮扩展，
  并补 `ControllerSelfTest`（闭环、故障、趋势、update tag）用例。
- **流程查看器**：新指标/诊断应进入 `BalanceSnapshot` 的设备行/诊断行并保持每包上限；GUI/叠加/命令
  必须共用同一快照，不允许各自重新求解。
