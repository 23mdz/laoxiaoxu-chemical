import pathlib

ROOT = pathlib.Path(r"F:\mod\Chemical")
DOCS = ROOT / "docs"
DOCS.mkdir(exist_ok=True)

VERSION = "chemical-1.30.0（Forge 1.20.1-47.4.28，Java 17）"
DATE = "2026-11-28"


def page(title, prev, nxt, body):
    nav = "[文档库首页](README.md)"
    if prev:
        nav += f" · 上一章：[{prev[0]}]({prev[1]})"
    if nxt:
        nav += f" · 下一章：[{nxt[0]}]({nxt[1]})"
    return f"# {title}\n\n{nav}\n\n> 适用版本：`{VERSION}`　最后更新：{DATE}\n\n{body.strip()}\n"


FILES = {}

FILES["README.md"] = f"""# Chemical 文档库

> 这里是 **Chemistry（化学）** 模组的唯一文档库。所有设计、数据格式、内核数学、玩法与测试说明都在本目录，
> 不再保留一次性计划、实验记录或历史草稿。历史版本要点见 [09-changelog-and-roadmap.md](09-changelog-and-roadmap.md)。

- 当前版本：`{VERSION}`
- 内容规模：**182 种物质、122 条反应、99 件器材（60 件可放置）**
- 验证状态：**354 项游戏内检查 + 27 条流程 + 17 项渲染 + 18 项 JUnit** 全通过
- 性能：RK4 `0.58 µs/step`（0.01 B/step）；20 反应器 `20.87 µs/tick/reactor`；20 网络/100 节点 `82.21 µs/tick`

## 阅读路线

| 你是 | 建议顺序 |
| --- | --- |
| 第一次接触项目 | [01 概览](01-overview.md) → [02 架构](02-architecture.md) |
| 想玩/做实验 | [01 概览](01-overview.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) |
| 要写数据包/加反应 | [05 数据格式](05-content-schema.md) → [08 扩展指南](08-extending.md) |
| 要改内核/调性能 | [03 仿真内核](03-simulation-kernel.md) → [07 测试与性能](07-testing-and-performance.md) |
| 要改管网/装置 | [04 装置与管网](04-apparatus-network.md) → [03 仿真内核](03-simulation-kernel.md) |
| 排障/验收 | [07 测试与性能](07-testing-and-performance.md) → [09 已知限制](09-changelog-and-roadmap.md) |

## 文档地图

| 文档 | 内容 |
| --- | --- |
| [01-overview.md](01-overview.md) | 项目定位、设计原则、术语、当前能力与不变量 |
| [02-architecture.md](02-architecture.md) | 分层、包结构、tick 生命周期、注册/重载/同步边界 |
| [03-simulation-kernel.md](03-simulation-kernel.md) | `com.chemical.sim`：状态向量、质量作用/Arrhenius、能量方程、Rv4 自适应、零分配、JUnit |
| [04-apparatus-network.md](04-apparatus-network.md) | 容器、器材、端口/密封、管道节点、流量规则、蒸馏/过滤/分离、仪器、同步 |
| [05-content-schema.md](05-content-schema.md) | 物质/反应/器材/规则/content_pack 的 JSON 字段、示例、ODE 迁移状态 |
| [06-gameplay-and-instruments.md](06-gameplay-and-instruments.md) | 操作流程、配置手杖、控温/蒸馏/结晶实验、安全与诊断 |
| [07-testing-and-performance.md](07-testing-and-performance.md) | 测试分层、命令、覆盖、性能预算与实测、进游戏验收清单 |
| [08-extending.md](08-extending.md) | 加物质/反应/ODE 参数/器材/节点行为/op/内容包；API 稳定性 |
| [09-changelog-and-roadmap.md](09-changelog-and-roadmap.md) | 版本要点、当前已知限制、下一阶段路线 |

## 维护约定

1. **只保留当前有效文档**：不新增“阶段计划/调研草稿/一次性实验记录”；这类内容进 [09](09-changelog-and-roadmap.md) 的历史或路线节。
2. 每章开头必须有**上一章/下一章/首页**导航；新增章节要同时更新本页地图与前后导航。
3. 修改 JSON 字段或默认值：同步 [05-content-schema.md](05-content-schema.md)；修改内核数学/参数：同步 [03-simulation-kernel.md](03-simulation-kernel.md)。
4. 修改测试数量/性能数字：同步本页与 [07-testing-and-performance.md](07-testing-and-performance.md)。
5. 文档中的路径、类名、字段名以当前仓库为准；示例代码必须能对应真实类。
6. 版本号只在发布（准备部署 jar）时更新，格式 `chemical-X.Y.Z`。
"""

FILES["01-overview.md"] = page("01 项目概览", None, ("02 架构", "02-architecture.md"), r"""
## 1.1 项目定位

Chemistry 是一个 **Forge 1.20.1 的“半拟真化学实验”模组**：玩家在 Minecraft 里搭建玻璃仪器、加热/冷却、
蒸馏/过滤/结晶，用 JSON 定义的物质与反应做真实感更强的实验。目标是“Create 式的空间工程乐趣 + 专业化工仿真内核”。

它同时是：

- **可扩展内容平台**：物质、反应、器材、规则、删除清单全部是 JSON；默认内容也是一个内容包。
- **纯 Java 仿真内核**：`com.chemical.sim` 不依赖 Minecraft，可单独跑 JUnit；游戏侧只是适配器。
- **可诊断的实验系统**：温度窗口、相态、纯度、副产物、过度反应、管网流量都能从面板/命令看到。

## 1.2 设计原则（不可破坏）

| 原则 | 含义 |
| --- | --- |
| 服务端权威 | 所有化学状态在服务端计算；客户端只渲染同步快照 |
| 质量守恒 | 反应/传输/注入只搬运或转化质量，不允许凭空产生或丢失（数值截断除外，需 clamp 并记录） |
| 数据驱动 | 引擎不硬编码具体物质；新增内容优先靠 JSON |
| ODE 内核 | 连续浓度/温度演化，不用“扣一份原料”的离散配方；旧反应迁移期保留 legacy 路径 |
| MC 边界 | `com.chemical.sim` 禁止 `import net.minecraft`；适配器负责单位与 NBT |
| 性能预算 | 20 网络/100 节点 <2 ms/tick；休眠、缓存、拓扑变化才重建 |
| 向后兼容 | 旧存档可读；旧 JSON 缺字段有默认值；已发布 API 不静默删除 |
| 可诊断 | 失败/超温/过度反应有阶段（phase）、速率、警告，可定位 |

## 1.3 当前能力

- 178→**182 种物质**（含乌洛托品、氨水、多聚甲醛、低聚物等），熔沸点/密度/摩尔质量/热容/颜色/状态。
- **122 条反应**：中和、沉淀、氧化还原、燃烧、酯化（可逆）、分解、电解精炼、蒸馏/过滤/萃取/结晶等。
  - 其中 **8 条**已迁移到 ODE（见 [05 §5.6](05-content-schema.md)），其余为 legacy 兼容路径。
- **99 件器材**（60 件可放置）：烧杯/烧瓶/冷凝管/分馏柱/滴加漏斗/分液漏斗/布氏漏斗/抽滤瓶/加热套/搅拌器/泵/管道/夹套等。
- **管网**：管道是节点（250 mL 缓冲），泵按 RPM 推流量，夹套换热，蒸馏经管道送到接收瓶。
- **状态机**：温度窗口、诱导期、过度反应、数据驱动副反应、过量惩罚（legacy 与 ODE 共用部分数据模型）。
- **持久化**：串联反应步骤/进度、滴加漏斗储液、冷却液、容器内容全部 NBT 持久化。
- **可视化**：反应釜面板（mol、dT/dt、主/副反应速率、漏斗/冷却）、机器功率滑块、夹套/泵状态屏。
- **可选兼容**：JEI 信息分类（compileOnly，无 JEI 不崩）、Create 映射层（无 Create 不崩）。

## 1.4 术语表

| 术语 | 定义 |
| --- | --- |
| 容器（container） | 克数/纯度/温度/体积/密封/溶解集合的数据模型；`IChemicalContainer` |
| 器材（apparatus） | JSON 定义的玻璃/金属器件；`ApparatusType` |
| 装置网络 | 由容器/泵/管道/夹套通过端口和管道组成的连通图 |
| 节点 / 边 | 网络里可 tick 的对象 / 两个节点之间的连接（管道本身也是节点） |
| 端口 / 密封 | `PortType` + `SealState`，决定能否连接与是否漏气 |
| legacy 反应 | 一次性结算的旧路径（`solver` 未声明或 `legacy`） |
| ODE 反应 | `kinetics.solver:"ode"`，由 `com.chemical.sim` 连续积分 |
| extent（反应进度） | 摩尔反应进度，用于极限试剂/部分转化（P0 状态机） |
| phase（阶段） | cold/warm/optimal/hot/over/side/ode/finished，供面板显示 |
| 热窗口 | `thermal_window` 的 optimal/safe 区间与边缘速率因子 |

## 1.5 版本与兼容

- 当前发布：`chemical-1.30.0`；历史版本见 [09](09-changelog-and-roadmap.md)。
- 旧存档：新字段有默认；删除内容时容器保留 id+质量，面板显示 missing，可用 `/chemistry vessel export|clear` 处理。
- 旧 API：保留至少一个大版本并在 [08](08-extending.md) 标注稳定性。
""")

FILES["02-architecture.md"] = page("02 架构", ("01 概览", "01-overview.md"), ("03 仿真内核", "03-simulation-kernel.md"), r"""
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

## 2.2 包结构

| 包 | 职责 |
| --- | --- |
| `com.chemical.sim` | **纯 Java 仿真内核**：`ReactionNetwork`（`double[][]` 化学计量）、`SimState`（`double[]` 摩尔数）、`Derivatives`、`Rk4Solver`、`ChemSolver`、`SimulationInput`。禁止 MC 依赖 |
| `com.chemical.api` | 公开数据记录：`Substance`、`SubstanceState` 等 |
| `com.chemical.chemistry` | 规则与辅助：热力学、pH、能量平衡、安全、溶解度、分解、溶剂、热模型、`FluidTransport` |
| `com.chemical.reaction` | `Reaction`/`ReactionRegistry`、legacy `ReactionEngine`、`OdeReactionAdapter`、`VesselReactionHost`、操作注册表 |
| `com.chemical.container` | 容器接口与实现、Capability、`ContainerTransfer` |
| `com.chemical.apparatus` | 器材类型/注册表、端口/密封、`ApparatusBehaviors`、网络（`apparatus.network`）与节点（`...nodes`） |
| `com.chemical.block` / `blockentity` | 方块与方块实体：容器、管道、泵、夹套、机器、通用器材 |
| `com.chemical.item` | 器材物品、玻璃仪器、配置手杖 |
| `com.chemical.interaction` | 倒液/舀取/滴定/附件装配等交互 |
| `com.chemical.client` / `menu` / `network` | 界面、菜单、网络包（C2S 设置；S2C 走 BE update tag） |
| `com.chemical.content` | `content_pack.json`、引用校验、缺失引用 |
| `com.chemical.command` | `/chemistry ...` 诊断与运维命令 |
| `com.chemical.debug` | 自测/性能/集成测试（无头服务端运行） |
| `com.chemical.compat` | 可选 JEI / Create 兼容层 |
| `art/`、`tools/` | 数据生成、模型生成、审计与验证脚本 |

## 2.3 Tick 生命周期

1. **服务端 Level tick** → `NetworkScheduler.tick(level)`：只处理脏网络；重建 ≤64/网络 tick，休眠中的网络跳过。
2. 每个活跃网络：
   - `ApparatusNetwork.flow()`：先算边流量（管↔管均衡、泵→管、管→容器、泵/管→夹套、夹套回水）。
   - 节点 tick：容器跑 `ReactionEngine`（legacy 或 ODE 适配器）；蒸馏/过滤/分离节点按 10 tick 节流。
3. `VesselBlockEntity.tick`（每 tick）：
   - `updateTemperature()`：legacy 收敛或 `ThermalModel`（有功率/夹套时）。
   - 反应：每 10 tick 调 `engine.tick()`；ODE 反应一次积分 0.5 s。
   - 漏斗：ODE 激活时 `doseTick` 休眠（由注入源项代替）。
   - 每 6 tick 粒子效果，每 5 tick 相邻容器热传导。
4. **同步**：每 20 tick 比较快照签名；变化时发 `getUpdateTag`（容器 + 面板字段）。客户端只更新渲染缓存。

## 2.4 数据加载与热重载

- 启动：`SubstanceManager` / `ReactionRegistry` / `ApparatusRegistry` / 规则注册表加载内置 + `config/chemical/**`；
  `ContentPackLoader` 合并各模组 `data/chemical/content_pack.json` 与配置清单后删除内容。
- `/chemistry reload`：重载物质/反应/规则/器材定义与内容包，并刷新端口表；方块/物品注册保持冻结。
- `/chemistry audit content`：手动跑 `ReferenceValidator`，启动时也会自动跑并写日志。
- 被删内容：容器保留 id+质量；`missingContentIds()`/`hasMissingContent()`；面板警告；`/chemistry vessel export|clear`。

## 2.5 同步与边界

- **服务端权威**：客户端永不推进反应；`getUpdateTag` 只发计算结果。
- `simMoles`（前 12 种 id/mol）、`simRates`（前 6 条 id/rate mol/tick）、`simDTdt`（K/tick）、`simFunnel`、`simCoolant`。
- 客户端 `VesselBlockEntity.load` 解析快照字段；`ReactorScreen` 只读这些字段，不做化学/网络计算。
- 管道/网络/端口**不写 NBT**（拓扑是瞬态的，靠脏标记重建）。

## 2.6 失败隔离

- `ReactionEngine` 抛异常时只记录一次 `engineFaultLogged`，容器内容保留，服务端 tick 不崩。
- 未知物质/器材 id：注册表 `getOrFallback`，绝不抛异常；占位显示。
- 数据包坏文件：加载时日志记录并跳过，不影响其他内容。

## 2.7 交叉阅读

- 内核数学与 API：[03-simulation-kernel.md](03-simulation-kernel.md)
- 管网/仪器细节：[04-apparatus-network.md](04-apparatus-network.md)
- JSON 字段：[05-content-schema.md](05-content-schema.md)
""")

FILES["03-simulation-kernel.md"] = page("03 仿真内核（ODE）", ("02 架构", "02-architecture.md"), ("04 装置与管网", "04-apparatus-network.md"), r"""
## 3.1 目标与硬约束

`com.chemical.sim` 是纯 Java 的连续时间反应网络求解器，设计约束：

1. **禁止 `import net.minecraft`**（当前 0 处引用）。
2. **纯数组驱动**：状态 `double[]`，化学计量矩阵 `double[][]`；热路径不允许 `Map`、不允许每步创建对象。
3. **连续浓度**：`r = k(T)·Π C_i^order`；只要浓度 >0 就按速率反应，不存在“料不够一份”。
4. **数值稳定**：自适应子步拒绝/重试；所有阶段 clamp 非负；NaN/Inf 守卫。
5. **微秒级**：RK4 单步目标 <5 µs；实测 0.58 µs/step。

## 3.2 类结构

| 类 | 职责 |
| --- | --- |
| `Species` | id、摩尔质量、摩尔热容（构建期） |
| `ReactionSpec` | 反应物/产物/速率指数/Arrhenius/焓（构建期，允许 Map） |
| `ReactionNetwork` | 编译成 `stoich[j][i]`、`order[j][i]`、`A[]`、`Ea[]`、`dH[]`、`molarMass[]`、`cp[]` |
| `SimState` | `double[] moles`（mol）、`temperatureK`、`volumeL`；直接暴露数组 |
| `SimulationInput` | 运行时边界：`P_heater`、环境温度/散热、冷却水温度/流量/密度/Cp/UA、`injection[i]`、`injectionTemperatureK[i]` |
| `Derivatives` | RHS：填充 `dMoles[]` 并返回 `dT/dt`；含注入显热 |
| `Rk4Solver` | 自适应 RK4；预分配 `n/trial/delta/k1..k4` |
| `ChemSolver` | 门面：`newState`、`newInput`、`step`、`lastRates`、`lastReactionPowerW` |

## 3.3 方程

每个反应 j（化学计量 `ν_ji`，反应物为负、产物为正，单位 mol 每摩尔 extent）：

```
k_j(T) = A_j · exp(-Ea_j / (R·T))
r_j    = k_j(T) · Π_i C_i^{order_ji}          [mol/(L·s)]
dn_i/dt = Σ_j ν_ji · r_j · V + injection_i     [mol/s]
dT/dt   = ( Σ_j (-ΔH_j)·r_j·V + P_heater - P_cool - P_ambient + Σ_i injection_i·Cp_i·(T_inj,i - T) ) / C
C       = Σ_i n_i · Cp_i,molar                  [J/K]
```

- `P_ambient = heatLoss · (T - T_ambient)`。
- `P_cool = min(flow·ρ·cp·(T - T_cool,in), UA·(T - T_cool,in))`，流量 0 即 0。
- 放热（ΔH<0）提高温度；吸热降低温度。
- 体积 `V` 目前固定（由容器总体积决定），不做体积 ODE。

## 3.4 RK4 与自适应子步

经典 RK4：

```
k1 = f(y)
k2 = f(y + h/2·k1)
k3 = f(y + h/2·k2)
k4 = f(y + h·k3)
y += h/6·(k1 + 2k2 + 2k3 + k4)
```

自适应规则（`MAX_H=0.05 s`、`MIN_H=1e-4 s`、`MAX_RETRIES=40`）：

```
h = min(MAX_H, dt)
while t < dt:
  h = min(h, dt - t)
  loop:
    candidate = RK4(y, h)
    if !finite(candidate)            -> h /= 2; retry
    if |dT| > 50 K                   -> h /= 2; retry
    if any |Δn_i| > max(0.5|n_i|,1e-12) -> h /= 2; retry
    accept; break
  y = clamp(candidate, 0, +inf) （每阶段与最终都 clamp）
  t += h; h = min(MAX_H, max(MIN_H, h*1.5))
```

- 拒绝时不推进时间，用同一状态重算；重试路径复用预分配数组（JUnit 断言 2,000 次剧烈步骤 **0 B** 分配）。
- `MIN_H` 仍不通过时接受并 clamp，计入 `minStepHits`，绝不产生 NaN/负浓度。
- 统计：`rejectedSteps / minStepHits / nanGuards / lastH`，可通过适配器暴露给调试。

## 3.5 边界条件

| 字段 | 单位 | 来源 |
| --- | --- | --- |
| `heaterPowerW` | W | 机器 `power_watts`（面板滑块） |
| `coolantInletTemperatureK` / `coolantFlowLPerS` / `heatExchangerUAWPerK` | K / L/s / W/K | 冷却夹套（进液流量由泵 RPM 预算决定） |
| `injection[i]` / `injectionTemperatureK[i]` | mol/s / K | 滴加漏斗储液 + 速率；含显热 |
| `ambientTemperatureK` / `heatLossWPerK` | K / W/K | 固定房间参数（当前 293.15 K / 1.5 W/K） |

## 3.6 单位约定

| 量 | 内核单位 | 游戏侧 |
| --- | --- | --- |
| 物质量 | mol | 容器克数（除以摩尔质量） |
| 体积 | L | 容器 mL / 1000 |
| 温度 | K | °C + 273.15 |
| 速率 | mol/(L·s) | 面板显示 mol/tick（×V×0.05） |
| 时间 | s | 1 tick = 0.05 s；适配器每 10 tick 积分 0.5 s |

## 3.7 集成示例

```java
ReactionNetwork network = new ReactionNetwork(species, specs);
ChemSolver solver = ChemSolver.defaultFor(network);
SimState state = solver.newState(volumeLitres);
state.setMoles(i, moles);
state.setTemperatureK(tempC + 273.15);
SimulationInput input = solver.newInput();
input.setHeaterPowerW(600);
input.setCoolantFlowLPerS(0.02);
input.setCoolantInletTemperatureK(293.15);
input.setHeatExchangerUAWPerK(200);
input.setInjection(i, 0.001, 320.0);
solver.step(state, input, 0.5);
```

游戏侧见 `OdeReactionAdapter`：把容器内容/温度/体积/机器功率/夹套冷却水/漏斗转成上述结构，step 后写回容器并扣减储液。

## 3.8 可逆反应

适配器把一条可逆反应展开为两个基元反应：

- 正向：`A_f, Ea_f, ΔH_f`。
- 逆向：`A_r = A_f / Keq(298)`，`Ea_r = Ea_f − ΔH_f`，`ΔH_r = −ΔH_f`。
- 逆向速率指数默认取产物计量数；两条反应在同一网络中同时推进，自动趋于平衡。

## 3.9 JUnit（不启动 Minecraft）

| 测试类 | 覆盖 |
| --- | --- |
| `Rk4AccuracyTest` | 解析衰减误差 <1e-5；子步精度；负值截断 |
| `MassActionTest` | 质量守恒；1e-9 mol 仍连续反应 |
| `EnergyBalanceTest` | 绝热放热 ΔT=−ΔH·extent/C；加热功率；冷却水 |
| `BoundaryConditionsTest` | 注入；流量 0 不冷却；流量越大越冷 |
| `InjectionSourceTest` | 注入质量；热/冷注入对 T 的影响 |
| `AdaptiveStabilityTest` | 剧烈放热/大注入无 NaN/负数；重试零分配 |
| `KernelPerformanceTest` | 10,000 步时间与分配断言 |

运行：`./gradlew test`（18 项全过；实测 0.58 µs/step、0.01 B/step）。

## 3.10 已知限制

- 显式 RK4 + 自适应；极端刚性网络可能频繁触发 `MIN_H`（隐式 BDF/Radau 未实现，`OdeSolver` 已留接口）。
- 体积固定，不做压力-体积功；多相平衡、活度系数未建模。
- 可逆反应用两条基元反应近似，`Keq(T)` 的温变通过 Arrhenius 差隐含，未单独拟合。
""")

FILES["04-apparatus-network.md"] = page("04 装置与管网", ("03 仿真内核", "03-simulation-kernel.md"), ("05 数据格式", "05-content-schema.md"), r"""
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
  - 管/泵→夹套：补冷却液；夹套 >60% 满时回水到管道；
  - 任意边：气体按质量均衡。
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
| 冷却夹套 | 相邻容器换热；冷却液按换热量蒸发；进液流量/温度作为 ODE 冷却边界；满 60% 回水 |
| 滴加漏斗 | `drop_funnel`/`pressure_equalizing_funnel` 附件；倒入储液（500 mL）；面板滑块 0–10 mL/tick → `injection[]` 源项（含显热） |
| 温度计 | `thermometer` 附件；容器方块按温度输出 0–15 红石 |
| 泵 | 储罐 + RPM→流量预算；面板显示储罐/转速/预算 |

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
""")

FILES["05-content-schema.md"] = page("05 数据格式（JSON）", ("04 装置与管网", "04-apparatus-network.md"), ("06 玩法与仪器", "06-gameplay-and-instruments.md"), r"""
## 5.1 目录布局

```
src/main/resources/data/chemical/
  substances/*.json        物质（数组或 {"substances":[...]}）
  reactions/*.json         反应（{"reactions":[...]}）
  acidity/ thermo/ safety/ azeotropes/ passivation/
  solubility/ solubility_rules/ indicators/ decomposition/
assets/chemical/apparatus/builtin.json   器材定义（99 件）
config/chemical/**       用户覆盖与 content_pack.json
```

默认内容也是内容包：可被 `content_pack.json` 删除/覆盖，也可被数据包替换。

## 5.2 物质（substance）

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `id` | string | 唯一 id |
| `formula` | string | 化学式（审计用） |
| `name_en` / `name_zh` | string | 显示名 |
| `state` | string | `solid` / `liquid` / `gas` |
| `color` | string `#RRGGBB` | 渲染色 |
| `density` | double | g/mL（气体可给很小值） |
| `molar_mass` | double | g/mol |
| `melting_c` / `boiling_c` | double | °C |
| `flags` | string[] | `toxic/flammable/corrosive/base/solvent/...` |

示例：

```json
{"id": "urotropine", "formula": "C6H12N4", "name_en": "Urotropine", "name_zh": "乌洛托品",
 "state": "solid", "color": "#EDEDE6", "density": 1.33, "molar_mass": 140.19,
 "melting_c": 280, "boiling_c": 280, "flags": ["flammable"]}
```

## 5.3 反应（reaction）

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `id` / `name_en` / `name_zh` | — | 标识与显示 |
| `inputs` / `catalysts` / `outputs` / `side_products` | — | `{id, grams, min_purity/max_purity 或 purity, route}` |
| `vessel_flags` | `[]` | 需要的容器/附件能力（`REACTOR` 等） |
| `min_temperature` / `max_temperature` | 20 / ∞ | 匹配硬门槛（°C） |
| `requires_heat` / `requires_stir` / `requires_sealed` | false | 环境要求 |
| `duration_ticks` | 100 | legacy 结算时长；ODE 下作为参考 |
| `exotherm` / `enthalpy_kj_per_mol` | 0 | 一次性 ΔT / 有符号反应焓（负=放热）；ODE 用后者 |
| `selectivity` / `side_products` | 1.0 / [] | legacy 主/副产物比例 |
| `kinetics` | null | 见 5.4 |
| `ph_range` / `pressure_range_kpa` | — | 条件窗口 |
| `steps` | [] | 多步串联；每步 `{inputs, outputs, duration_ticks}` |
| `priority` | 0 | 匹配优先级（大者先） |
| `thermal_window` | null | `{optimal_min,optimal_max,safe_min,safe_max,edge_factor}` |
| `time_behavior` | null | `{under_reaction_ticks,optimal_ticks,over_reaction_ticks}` |
| `over_reaction` | null | `{outputs,selectivity_loss,side_products}` |
| `side_reactions` | [] | `[{trigger,substance,threshold,outputs,priority}]`，trigger: temperature_above/below、time_over、excess、ph_above/below |
| `conversion_curve` | null | `{incomplete_below_ticks,full_at_ticks}` |
| `excess_reactant_behavior` | null | `{substance,max_molar_ratio,over_excess_side_products,main_rate_factor}` |

## 5.4 动力学（kinetics）

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `order` | 1 | 总级数（兼容字段） |
| `rate_constant_per_s` | 0.01 | k(298 K)，单位随级数 |
| `activation_energy_kj_per_mol` | 0 | Ea |
| `orders` | `{}` | 每种反应物的指数；空则用计量系数 |
| `reversible` / `keq` | false / 1 | 可逆与 Keq(298) |
| `catalyst_factor` / `stir_factor` | 1 | legacy 速率乘子 |
| `catalyst_loss` | 0 | 每次消耗的催化剂比例 |
| `solver` | `legacy` | `legacy` 或 `ode`；`ode` 由 `com.chemical.sim` 连续积分 |

`A0 = k(298)·exp(Ea/(R·298.15))`；适配器自动换算，无需写 A0。

## 5.5 器材（apparatus）

| 字段 | 说明 |
| --- | --- |
| `shape` | 几何族（beaker/flask/condenser/column/funnel/sep_funnel/...） |
| `capacity` / `capacities` | mL |
| `flags` | 见 [04 §4.2](04-apparatus-network.md) |
| `port_type` | 端口标准；缺省按 shape |
| `condensing_efficiency` | 0..1 |
| `behaviors` | 能力/网络行为名数组 |
| `color` / `prompt` | 渲染色 / 生成提示词 |

## 5.6 规则表

| 目录 | 内容 |
| --- | --- |
| `acidity/` | 酸/碱强度、pKa、指示剂响应 |
| `thermo/` | 比热容（J/g/K），缺省按状态 |
| `safety/` | 压力上限、超压/暴沸/毒气/腐蚀开关 |
| `azeotropes/` | 共沸组成与沸点 |
| `passivation/` | 钝化金属与酸 |
| `solubility/` + `solubility_rules/` | 溶解度与规则 |
| `indicators/` | 指示剂颜色 |
| `decomposition/` | 高于某温度分解（物质、amount、outputs、min_purity） |

## 5.7 内容包（content_pack.json）

```json
{"schema_version": 1, "disabled": ["water"], "removed": ["some_reaction"]}
```

- 来源：各模组 `data/chemical/content_pack.json` + `config/chemical/content_pack.json`，按顺序合并（id 并集）。
- `schema_version` 大于当前（1）会拒绝并告警。
- 删除后旧容器保留 id+质量，面板 missing；`/chemistry vessel export|clear` 处理。
- 同 id JSON 文件按加载顺序覆盖（内置 → config → 数据包）。

## 5.8 ODE 迁移状态与样板参数

已迁移 8 条（其余 legacy），参数见下表；`solver` 置为 `ode` 后由适配器连续积分。

| id | Ea | k(298) | ΔH |
| --- | --- | --- | --- |
| `neutralization_hcl_naoh` | 15 kJ | 0.5 L/mol/s | −57.3 kJ/mol |
| `esterification` | 50 kJ | 2e-3 L/mol/s | −5 kJ/mol（可逆 Keq≈4） |
| `barium_sulfate_precipitation` | 10 kJ | 5 L/mol/s | −100 kJ/mol |
| `silver_nitrate_chloride` | 12 kJ | 3 L/mol/s | −65 kJ/mol |
| `methane_combustion` | 80 kJ | 1e-6（1000 K 标定） | −890.3 kJ/mol |
| `hydrogen_peroxide_decomposition` | 75 kJ | 1e-3 /s | −98 kJ/mol |
| `copper_silver_nitrate` | 30 kJ | 0.05 L/mol/s | −150 kJ/mol |
| `fuming_nitric_acid` | 60 kJ | 5e-3 L/mol/s | 0 |

重复 id 已去重：保留 `round13/hydrogen_peroxide_decomposition` 与 `round14/barium_sulfate_precipitation`。

## 5.9 审计

```
python tools/audit_data.py
```

检查：JSON 可解析、id 唯一、原子守恒（`BALANCE_WHITELIST` 例外）、引用存在、op 合法。
当前结果：**182 substances / 122 reactions / 0 problems / 0 warnings**。

## 5.10 交叉阅读

- 字段如何进入引擎：[03](03-simulation-kernel.md)
- 如何新增内容与标定 ODE：[08](08-extending.md)
""")

FILES["06-gameplay-and-instruments.md"] = page("06 玩法与仪器", ("05 数据格式", "05-content-schema.md"), ("07 测试与性能", "07-testing-and-performance.md"), r"""
## 6.1 基础操作

| 操作 | 说明 |
| --- | --- |
| 放置容器/机器 | 手持器材物品右键；容器外观按容量档位变化 |
| 装液/倒液 | 手持容器物品右键容器：倒入/舀出；分液漏斗按密度分层 |
| 加热/搅拌 | 容器下方放加热套/磁力搅拌器；空手或配置手杖右键机器打开设置 |
| 密封 | 带密封附件（塞子/冷凝管等）；`sneak + 空手` 切换密封或拆最后附件 |
| 管道 | 管道自动连接相邻管道/泵/容器；泵按朝向抽/送 |
| 反应面板 | 空手右键容器，或配置手杖右键 |

## 6.2 配置手杖

- 机器：温度、RPM、**功率 0–2000 W** 三个滑杆。
- 容器：`ReactorScreen`
  - 温度 + **dT/dt（K/tick）**；
  - 主反应/副反应的实时速率（mol/tick）；
  - 每种物质的 mol（前 12 种）；
  - 滴加漏斗滑块 0–10 mL/tick 与余量；
  - 冷却水温度/流量。
- 冷却夹套/泵：只读状态屏（冷却液/储罐/流量/RPM）。

## 6.3 控温实验：乌洛托品

装置：反应瓶（≥1000 mL，5000 mL 更稳） + 加热套（下方） + 冷却夹套（侧面） + 管道/泵供水。

1. 夹套灌水（泵或倒入），确认面板冷却水流量 > 0。
2. 加热套功率设 600 W（需求 0–2000）。
3. 投入多聚甲醛 180.2 g + 氨水 140.2 g + 水 3000 mL。
4. 面板温度应稳定在 **60–65°C**（optimal），dT/dt 接近 0，主反应速率 >0，产物为乌洛托品。
5. 清空/断水：温度冲高，主产物下降，出现乌洛托品低聚物；降温到 40°C 则几乎不反应。
6. 反应超时（超过 optimal_ticks）会进入过度缩合。

> 当前乌洛托品已走 ODE；其余表 5.8 的样板反应也走 ODE，面板可见连续速率曲线。

## 6.4 蒸馏

1. 烧瓶装混合液 + 蒸馏头 + 冷凝管/分馏柱。
2. 接收瓶放在烧瓶相邻（或通过管道连接）。
3. 加热；`DistillationNode` 每 10 tick 转移轻组分，冷凝效率由附件决定。
4. 无接收瓶且无管道时不会连续蒸馏；`op:distill` 是单机兼容模式。

## 6.5 过滤/萃取/结晶

- 过滤：漏斗/布氏漏斗 + 抽滤瓶；固体+液体时 `FilterNode`/`op:filter` 分离。
- 萃取：分液漏斗（`SEPARATES`），按密度分层舀出。
- 结晶：加热浓缩（`evaporate_water` 伪反应/蒸馏）→ 冷却到 30°C 以下（`cool_crystallize`）→ 过滤。
- 重结晶：`recrystallize` 需要水 + 过饱和 + 纯度 <0.98。

## 6.6 滴加漏斗

1. 给容器装 `drop_funnel`/`pressure_equalizing_funnel` 附件。
2. 手持装有试剂的容器右键 → 试剂进入 500 mL 储液器（不立即进反应器）。
3. 配置手杖打开反应釜面板 → 拖滴加速率 0–10 mL/tick。
4. 速率过快 → 注入流率大 → ODE 中浓度/放热上升，可能超温；速率 0 停止。

## 6.7 温度计红石

- 容器装 `thermometer` 附件后，容器方块输出 0–15 红石（20–400°C 线性映射）。
- 无附件输出 0。

## 6.8 安全与诊断

- 超压：密封容器压力 >300 kPa 会排气并提示。
- 暴沸：未搅拌液体超过沸点会暴沸。
- 毒气/腐蚀：泄漏对附近玩家造成伤害/中毒。
- 诊断命令：
  - `/chemistry inspect` 手持物品 + 看向容器；
  - `/chemistry debug reactor` 容器详细状态；
  - `/chemistry debug network` 网络节点/边/流量；
  - `/chemistry dump substance <id>` / `dump reaction <id>`；
  - `/chemistry audit content`；
  - `/chemistry reload`。

## 6.9 常见问题

| 现象 | 检查 |
| --- | --- |
| 反应不开始 | 容器 flags、温度门槛、附件（冷凝/搅拌）、纯度、`solver` 数据 |
| 温度压不住 | 冷却水流量/温度、夹套是否贴容器、加热功率是否过高 |
| 滴加没反应 | 附件是否是 drop_funnel、储液器是否为空、速率是否为 0 |
| 面板无速率 | 该反应仍为 legacy；只有 `solver:"ode"` 显示连续速率 |
| 旧存档显示 missing | 内容被删除；用 `vessel export/clear` 处理 |

## 6.10 下一步实验

- 用 8 条样板反应（中和/酯化/沉淀/燃烧/H2O2 分解/置换/发烟硝酸）观察连续曲线。
- 修改冷却水流量与加热功率，记录同一装置的产物分布差异。
""")

FILES["07-testing-and-performance.md"] = page("07 测试与性能", ("06 玩法与仪器", "06-gameplay-and-instruments.md"), ("08 扩展指南", "08-extending.md"), r"""
## 7.1 测试分层

| 层 | 命令 | 覆盖 | 当前 |
| --- | --- | --- | --- |
| JUnit（纯 Java） | `./gradlew test` | 内核数学、自适应、注入、守恒、性能/分配 | **18/18** |
| 数据审计 | `python tools/audit_data.py` | JSON、引用、原子守恒、op | 182 substances / 122 reactions / 0 problems |
| 构建 + JAR 审计 | `./gradlew build` + `python tools/jar_audit.py` | 编译、jar 条目、资源/注册 | 通过 |
| 无头服务端自测 | `tools/verify.ps1 -SkipClient` | 354 项检查 + 27 流程 | 全过 |
| 客户端冒烟 | `tools/verify.ps1 -ClientSeconds 85` | 主菜单 + 17 项渲染 | 全过 |
| 游戏内验收 | [§7.5](#75-进游戏验收清单) | 仪器/面板/反应曲线 | 人工 |

## 7.2 关键命令

```powershell
./gradlew test
./gradlew build
powershell -ExecutionPolicy Bypass -File tools/verify.ps1 -SkipClient
powershell -ExecutionPolicy Bypass -File tools/verify.ps1 -ClientSeconds 85
python tools/audit_data.py
python tools/jar_audit.py
```

## 7.3 内核 JUnit 明细

| 测试 | 断言 |
| --- | --- |
| `Rk4AccuracyTest` | 衰减对解析解 <1e-5；子步精度；负摩尔数截断 |
| `MassActionTest` | 质量守恒；1e-9 mol 连续反应 |
| `EnergyBalanceTest` | ΔT=−ΔH·extent/C；功率；冷却 |
| `BoundaryConditionsTest` | 注入；流量 0/大流量 |
| `InjectionSourceTest` | 注入质量；热/冷注入改变 T |
| `AdaptiveStabilityTest` | 剧烈放热/大注入有限；重试 **0 B** 分配 |
| `KernelPerformanceTest` | 10,000 步性能与分配 |

## 7.4 性能预算与实测

| 场景 | 预算 | 实测（1.30.0） |
| --- | --- | --- |
| RK4 单步 | <5 µs | **0.58 µs**（0.01 B/step） |
| 单网络 tick | <2 ms | avg **4.33 µs** / worst 52 µs |
| 20 网络 / 100 节点 | <2 ms | avg **82.21 µs** / worst 906 µs |
| 20 反应器 × 100 tick | <2 ms/tick/reactor | **20.87 µs**/tick/reactor |

保持性能的机制：网络脏重建/休眠、20 tick 签名同步、ODE 只对 `solver:"ode"` 反应运行、内核零分配 RK4。

## 7.5 进游戏验收清单

1. 启动无崩溃，主菜单/世界加载正常。
2. 配置手杖右键加热套 → 功率滑块改变后反应速率/温度变化。
3. 反应釜面板：mol、dT/dt、主/副反应速率实时变化；漏斗滑块可调。
4. 乌洛托品切片：冷却水在 60–65°C 得高收率；断水超温出低聚物；<50°C 慢。
5. 夹套/泵状态屏显示冷却液/储罐/流量。
6. 温度计附件红石随温度变化。
7. 蒸馏：烧瓶→蒸馏头→冷凝管→接收瓶可见产物收集。
8. 旧存档加载不崩；删除内容后面板提示 missing，可 export/clear。

## 7.6 回归策略

- 每次改动跑完整 `verify.ps1`；旧检查不得删除，只能新增。
- 数据迁移（如 `solver:"ode"`）要同时跑：JUnit、审计、354 项自测；若旧测试依赖 legacy 行为，调整测试或数据并说明。
- 性能回退 >20% 需要定位：网络重建、ODE 网络规模、同步包量、渲染。

## 7.7 可观察诊断

- 面板：`phase`（cold/warm/optimal/hot/over/side/ode）、dT/dt、主/副速率、mol、漏斗/冷却。
- 命令：`/chemistry debug reactor|network`，`dump`；服务端日志中 `[PASS]/[FAIL]/[PERF]`。
- 内核统计：`rejectedSteps/minStepHits/nanGuards/lastH`（调试/异常时）。
""")

FILES["08-extending.md"] = page("08 扩展指南", ("07 测试与性能", "07-testing-and-performance.md"), ("09 版本与路线", "09-changelog-and-roadmap.md"), r"""
## 8.1 加物质

1. 在 `data/chemical/substances/` 新建 JSON（数组或 `{"substances":[...]}`）。
2. 必填：`id/formula/state/molar_mass/density/melting_c/boiling_c`；显示名/颜色/flags 可选但有默认。
3. 运行 `python tools/audit_data.py` 检查引用；`/chemistry reload` 热加载。

## 8.2 加反应（legacy 或 ODE）

**legacy**：只写 `inputs/outputs/duration_ticks/min_temperature` 等，引擎一次性结算。

**ODE**：补 `kinetics` 并设 `"solver":"ode"`：

```json
"kinetics": {
  "order": 2,
  "rate_constant_per_s": 0.5,
  "activation_energy_kj_per_mol": 15,
  "orders": {"hydrochloric_acid": 1, "sodium_hydroxide": 1},
  "solver": "ode"
},
"enthalpy_kj_per_mol": -57.3
```

标定方法：

1. 选定工作温度与目标 95% 转化时间 `t95`（秒）。
2. 由级数反推 `k(T)`：一级 `k≈3/t95`；二级等浓度 `k≈19/(t95·C0)`。
3. `k(298)=k(T)·exp(Ea/R·(1/T−1/298))`。
4. `A0` 不用写：适配器由 `k(298)` 与 `Ea` 计算。
5. `ΔH` 用文献/现有 `enthalpy_kj_per_mol`；没有则用 `exotherm × 批热容 / 批摩尔数` 估算。
6. 运行 JUnit/自测：曲线平滑、无 NaN、质量守恒 ±0.5%。

可逆反应：设 `reversible:true` 与 `keq`；适配器自动展开正/逆两条基元反应。

## 8.3 加器材

在 `assets/chemical/apparatus/builtin.json`（或数据包同名文件）添加：

```json
{"id":"my_flask","name_en":"My Flask","name_zh":"我的烧瓶","shape":"flask",
 "capacity":500,"capacities":[250,500,1000],"flags":["PLACEABLE","REACTOR"],
 "port_type":"GROUND_JOINT","condensing_efficiency":1.0,"behaviors":[],
 "color":"#CFE9F5","prompt":"glass flask"}
```

- 内置器材随 jar 注册方块/物品；**运行时新增**的 `PLACEABLE` 器材使用通用方块 `chemical:apparatus`（NBT id），`/chemistry give apparatus <id>` 获取。
- 外观由 `shape` 与生成脚本决定；新 shape 需要模型/贴图管线。
- 删除/覆盖：`content_pack.json` 或同名覆盖文件。

## 8.4 加节点行为 / 反应操作

```java
NetworkNodeBehaviorRegistry.register(new NetworkNodeBehavior() {
    public String id() { return "my_behavior"; }
    public void onNetworkTick(NetworkNode node, ApparatusNetwork net) { /* ... */ }
});
```

- 器材 JSON `behaviors:["my_behavior"]` 即启用；未知行为被忽略并记录。
- 反应操作：`OperationRegistry.register("my_op", (engine, reaction) -> { ... });`，JSON `op:"my_op"`。
- 行为/操作实现需要 Java；**使用**完全由 JSON 决定。

## 8.5 规则扩展

- `thermo/`：给物质补比热（J/g/K）。
- `acidity/`：pKa/酸碱强度；`indicators/` 颜色。
- `solubility/`：溶解度曲线；`solubility_rules/` 规则开关。
- `azeotropes/`：共沸组成/沸点。
- `passivation/`：钝化金属。
- `decomposition/`：高温分解。
- `safety/`：压力/暴沸/毒气开关。

字段细节见 [05-content-schema.md](05-content-schema.md)。

## 8.6 内容包与删除

```json
{"schema_version":1,"disabled":["water"],"removed":["some_reaction"]}
```

- 可来自任意模组数据包或 `config/chemical/content_pack.json`；按顺序合并。
- `schema_version` 大于当前会被拒绝。
- 删除后旧存档安全（missing 标记 + 导出/清除）。
- `/chemistry audit content` 报告引用缺失。

## 8.7 可选兼容

- **JEI**：`compat/jei` 信息分类，compileOnly 本地 jar；无 JEI 不加载。
- **Create**：`compat/CreateCompat` 条件映射（config/chemical/compat/create.json），无 Create 不崩。
- 新增兼容层必须条件加载，不能成为硬依赖。

## 8.8 API 稳定性

| API | 状态 |
| --- | --- |
| `SubstanceManager`、`ReactionRegistry`、`ApparatusRegistry`、`PortType/PortRegistry` | 稳定 |
| `IChemicalContainer`、`ContainerTransfer`、Capability | 稳定 |
| `reaction.Stoichiometry`、`chemistry.ThermalModel` | 稳定（1.27+） |
| `sim.*` 内核 | 实验（1.28+，接口可能扩展） |
| `NetworkNodeBehavior`、`ReactionOperation` | 稳定（1.21+） |
| `compat.jei.*`、`compat.CreateCompat` | 实验 |

已发布 API 删除前需标注 `@Deprecated` 并保留至少一个大版本。

## 8.9 测试建议

- 纯数据：`audit_data.py` + 游戏 `/chemistry dump ...`。
- ODE 参数：JUnit 固定/变温曲线 + 质量/能量守恒。
- 新器材/行为：自测（无头）暴露最小用例在 `com.chemical.debug`。
- 兼容层：无依赖环境启动冒烟 + 条件加载日志。
""")

FILES["09-changelog-and-roadmap.md"] = page("09 版本与路线", ("08 扩展指南", "08-extending.md"), None, r"""
## 9.1 版本要点

| 版本 | 要点 |
| --- | --- |
| 1.18.0 | 装置网络骨架：`NetworkNode/ApparatusNetwork/TopologyScanner/NetworkScheduler`；端口/密封；content_pack 删除清单；连续蒸馏雏形 |
| 1.19.0 | 运行时器材：通用方块/物品 + NBT id、`ApparatusBehaviors`、reload 器材、删除降级占位 |
| 1.20.0 | 管道 BE（250 mL 缓冲）+ 管道=节点 + 流量/蒸馏经管道 |
| 1.21.0 | `NetworkNodeBehavior`/`ReactionOperation` 注册表，op 分发数据化 |
| 1.22.0 | `content_pack` schema_version/合并、启动引用校验、`vessel export/clear` |
| 1.23.0 | 浓度动力学（orders）、催化剂失活、容器间热传导 |
| 1.24.0 | 多步串联（steps）、反应图查询、`SolventSystem` |
| 1.25.0 | 增量同步、可选 JEI 信息分类、Create 映射骨架 |
| 1.26.0 | 泵 RPM→流量、冷凝冷却、同步包量有界 |
| 1.27.0 | P0 通用状态机（extent/窗口/over/side/曲线/过量）、串联持久化、`ThermalModel`、冷却夹套、配置手杖、乌洛托品数据 |
| 1.28.0 | 纯 ODE 内核 `com.chemical.sim`（double[]/double[][]、RK4、零分配）、JUnit、适配器接入 |
| 1.29.0 | P1 边界：漏斗储量/速率、夹套闭环回水、温度计红石、泵/夹套状态 |
| 1.30.0 | P1 收尾：漏斗=源项+显热、自适应 RK4 拒绝重试、多反应网络、功率/速率/漏斗仪表盘、8 条样板反应迁移 ODE、命令移除 |

完整逐版 changelog 见根目录 [changelog.txt](../changelog.txt)。

## 9.2 当前已知限制

| 限制 | 影响 | 计划 |
| --- | --- | --- |
| 122 条反应中仅 8 条 ODE | 其余仍是 legacy 一次性结算，面板无连续速率 | 逐条补 A0/Ea/ΔH 迁移 |
| RK4 显式 + 自适应 | 极端刚性网络频繁 MIN_H，性能/精度受限 | P2 隐式 BDF/Radau |
| 漏斗储液靠“倒入” | 没有独立漏斗方块/容量等级 | P2 专用漏斗设备 |
| 冷却水闭环简化 | 无独立水箱/散热器；温度混合近似 | P2 换热器/水箱 |
| 体积固定 | 无压力-体积功、无相平衡 | P3 |
| 内置器材按 id 注册 | 外观/模型独立；运行时器材用通用方块 | 已接受 |
| JEI 信息页无槽位 | 只读信息 | 后续联动 |
| Create 仅映射层 | 未读真实转速 | 版本固定后接入 |
| World 级乌洛托品切片自动化未做 | 依赖人工验收 | 后续 |

## 9.3 下一阶段路线（建议）

**P2（内核与内容）**
1. 继续迁移旧反应到 ODE（每批 8–10 条 + JUnit 曲线 + 审计）。
2. 隐式/自适应高阶积分器（BDF/Radau 风格），处理刚性网络。
3. 体积/压力耦合、气体溶解、相分离（两层液体）。
4. 管道热输运（流体携带温度）、换热器 UA/结垢。

**P3（玩法与兼容）**
5. 专用滴加漏斗方块/等级、漏斗加料 UI 增强。
6. 闭环冷却：水箱 + 散热器 + 泵 RPM 直接映射流量。
7. World 级乌洛托品切片自动化测试；更多“温度窗口”合成配方。
8. JEI 槽位联动；Create 真实转速绑定。
9. 性能持续守护（20 网络/100 节点 <2 ms；RK4 <5 µs/step）。

## 9.4 迁移指南（legacy → ODE）

1. 在反应 JSON 补 `kinetics.solver="ode"` 与 `A0/Ea/ΔH`（见 [08 §8.2](08-extending.md)）。
2. 明确 `orders`：固体的活度不进入速率时只给溶液组分。
3. 可逆反应设 `reversible/keq`。
4. 跑 `./gradlew test` + `tools/verify.ps1 -SkipClient`；曲线无 NaN、质量/能量守恒。
5. 若旧测试依赖一次性结算，调整测试断言并记录在版本要点。

## 9.5 维护提醒

- 本页只写“版本要点 + 当前限制 + 路线”，不写具体实现细节；细节在 01–08。
- 每次发布更新版本表与根 `changelog.txt`，并同步 [README](README.md) 的当前版本/测试数字。
""")


def main():
    for name, content in FILES.items():
        (DOCS / name).write_text(content.rstrip() + "\n", encoding="utf-8")
        print("wrote", name)
    old = ["ARCHITECTURE.md", "EXPERIMENTS.md", "EXTENDING.md", "GENERIC_ENGINE_STAGE0.md",
           "IMPLEMENTATION.md", "P1_FINAL_PLAN.md", "PLAN.md", "SCHEMA.md", "TESTING.md"]
    for name in old:
        p = DOCS / name
        if p.exists():
            p.unlink()
            print("deleted", name)


if __name__ == "__main__":
    main()
