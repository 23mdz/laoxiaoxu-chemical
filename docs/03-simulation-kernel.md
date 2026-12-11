# 03 仿真内核（ODE）

[文档库首页](README.md) · 上一章：[02 架构](02-architecture.md) · 下一章：[04 装置与管网](04-apparatus-network.md)

> 适用版本：`chemical-1.46.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-06

## 3.1 目标与硬约束

`com.chemical.sim` 是纯 Java 的连续时间反应网络求解器，设计约束：

1. **禁止 `import net.minecraft`**（当前 0 处引用）。
2. **纯数组驱动**：状态 `double[]`，化学计量矩阵 `double[][]`；热路径不允许 `Map`、不允许每步创建对象。
3. **连续浓度**：`r = k(T)·Π a_i^order`；只要浓度/活度 >0 就按速率反应，不存在“料不够一份”。
4. **数值稳定 + 质量安全**：自适应子步拒绝/重试；所有阶段 clamp 非负；NaN/Inf 守卫；任何候选步都不得凭空生成产物（见 §3.4）。
5. **微秒级**：RK4 单步目标 <5 µs；实测 0.58 µs/step。

**P2 起只有 ODE 一条化学路径**：`op == "none"` 的反应必须声明 `kinetics.solver = "ode"`，
数据注册表会拒绝缺失/非 `ode` 的条目（旧的一次性结算引擎已删除）；只有 7 条单元操作
（`op != "none"`）保留独立的“累计 `duration_ticks` 后执行一次”节拍（§3.12）。

## 3.2 类结构

| 类 | 职责 |
| --- | --- |
| `Species` | id、摩尔质量、摩尔热容、`gas` 标记（构建期） |
| `ReactionSpec` | 反应物/产物/速率指数/Arrhenius/焓/催化剂指数/失活（构建期，允许 Map） |
| `ReactionNetwork` | 编译成 `stoich[j][i]`、`order[j][i]`、`A[]`、`Ea[]`、`dH[]`、`molarMass[]`、`cp[]`、`gas[]`、`decayPre[]`/`decayEa[]` |
| `SimState` | `double[] moles`（mol）、`temperatureK`、`volumeL`；直接暴露数组 |
| `SimulationInput` | 运行时边界：`P_heater`、环境温度/散热、冷却水温度/流量/密度/Cp/UA、`injection[i]`、`injectionTemperatureK[i]`、`pressureBoostKpa` |
| `Derivatives` | RHS：填充 `dMoles[]` 并返回 `dT/dt`；含注入显热、气相活度、催化剂速率与失活 |
| `Rk4Solver` | 自适应 RK4（默认求解器）；预分配 `n/trial/delta/k1..k4` |
| `OdeSolver` | 求解器接口：`step(state, input, dt)` |
| `ImplicitEulerSolver` | BDF1 + 稠密 Newton 校正的**预研**求解器（非默认，§3.11） |
| `ChemSolver` | 门面：`newState`、`newInput`、`step`、`lastRates`、`lastReactionPowerW` |

## 3.3 方程

每个反应 j（化学计量 `ν_ji`，反应物为负、产物为正，单位 mol 每摩尔 extent）：

```
k_j(T) = A_j · exp(-Ea_j / (R·T))
a_i    = C_i = n_i / V                                （液相/固相）
a_i    = (n_i / n_gas) · P_total / P0                 （气相活度，P0 = 101.325 kPa）
r_j    = k_j(T) · Π_i a_i^{order_ji} · Π_cat C_cat^{rate_order}   [mol/(L·s)]
dn_i/dt = Σ_j ν_ji · r_j · V + injection_i - k_d,i(T)·C_i·V      [mol/s]
dT/dt   = ( Σ_j (-ΔH_j)·r_j·V + P_heater - P_cool - P_ambient + Σ_i injection_i·Cp_i·(T_inj,i - T) ) / C
C       = Σ_i n_i · Cp_i,molar                  [J/K]
```

- `P_total = max(0, pressureBoostKpa) + Σ_gas n_i·R·T / V`（V 用 L 时 `nRT/V` 直接是 kPa）；
  压缩机/密封容器只提供 `boost`，气体自身压力始终计入。
- `P_ambient = heatLoss · (T - T_ambient)`。
- `P_cool = min(flow·ρ·cp·(T - T_cool,in), UA·(T - T_cool,in))`，流量 0 即 0。
- 放热（ΔH<0）提高温度；吸热降低温度。
- 体积 `V` 目前固定（由容器总体积决定），不做体积 ODE。
- 催化剂不是计量参与者（不进入 `ν_ji`），只以浓度出现在速率律里，并按 `k_d(T)` 一阶失活（§3.9）。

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
- **质量安全兜底（P2）**：`MIN_H` 仍不通过时不再无条件接受候选值；候选步若超过“可用反应物允许量”，
  按化学计量可用量等比缩放（或继续减半），绝不通过 clamp 负摩尔数来凭空补足产物。JUnit
  `KernelPhysicsTest.stiffCandidateStepConservesMassAndStaysNonNegative` 断言极端放热 + 1e5/s 下质量守恒 ≤1e-9、非负。
- 若最小步的候选仍含 `NaN/Inf`，该步增量置 0、状态冻结，绝不把非有限值写回容器/NBT。
- 统计：`rejectedSteps / minStepHits / nanGuards / lastH`，可通过适配器暴露给调试。

## 3.5 边界条件

| 字段 | 单位 | 来源 |
| --- | --- | --- |
| `heaterPowerW` | W | 机器 `power_watts`（面板滑块；红石模式调制后为 `effectivePowerWatts()`） |
| `coolantInletTemperatureK` / `coolantFlowLPerS` / `heatExchangerUAWPerK` | K / L/s / W/K | 冷却夹套（进液流量由泵的**有效** RPM 预算决定） |
| `injection[i]` / `injectionTemperatureK[i]` | mol/s / K | 滴加漏斗储液 + 速率（MANUAL 或红石信号缩放）；含显热 |
| `pressureBoostKpa` | kPa | 压缩机写入的容器 `pressureBoostKpa`（密封时叠加在气体自身压力上） |
| `ambientTemperatureK` / `heatLossWPerK` | K / W/K | 固定房间参数（当前 293.15 K / 1.5 W/K） |

## 3.6 单位约定

| 量 | 内核单位 | 游戏侧 |
| --- | --- | --- |
| 物质量 | mol | 容器克数（除以摩尔质量） |
| 体积 | L | 容器 mL / 1000 |
| 温度 | K | °C + 273.15 |
| 速率 | mol/(L·s) | 面板显示 mol/tick（×V×0.05） |
| 时间 | s | 1 game tick = 0.05 s；容器方块每 10 game tick 调一次内核，每次积分 `DT_SECONDS = 0.5 s` |
| 压力 | kPa | 理想气体 + 压缩机 boost；P0 = 101.325 kPa |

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
input.setPressureBoostKpa(200);   // 压缩机
solver.step(state, input, 0.5);
```

游戏侧见 `OdeReactionAdapter`：把容器内容/温度/体积/机器功率/夹套冷却水/漏斗/压力转成上述结构，
step 后写回容器并扣减储液。

## 3.8 可逆反应

适配器把一条可逆反应展开为两个基元反应：

- 正向：`A_f, Ea_f, ΔH_f`。
- 逆向：`A_r = A_f / Keq(298)`，`Ea_r = Ea_f − ΔH_f`，`ΔH_r = −ΔH_f`。
- 逆向速率指数的**前因子按 298.15 K 锚定**：`A_r` 额外乘 `exp(−ΔH_f/(R·298.15))`，因此
  `K(T) = keq · exp(−ΔH_f/R · (1/T − 1/298.15))`（Van't Hoff），`keq` 就是 298 K 平衡常数，
  温度升高时平衡常数按焓变缩放（放热反应 `K` 随 T 下降）。
- 逆向速率指数默认取产物计量数；两条反应在同一网络中同时推进，自动趋于平衡。
- **产物侧可达（P2）**：可逆反应的 `outputs` 也作为候选索引键，容器只有产物（如酯 + 水）时
  仍能匹配到该反应，只激活逆向基元反应（正向速率为 0）。因此酸水解不需要单独的数据条目。
- **气相平衡常数换算（P2）**：数据里的 `keq` 是浓度基 `K_c`；气相物种用活度计算，所以适配器按
  `K_a = K_c · (R·T0/P0)^{Δν_gas}` 换算（T0 = 298.15 K，约 24.47 L/mol 每净气相摩尔）。
  不做换算时，可逆气相反应会停在错误的比例上（JUnit 用 `K_c=5.61 → K_a=0.229`、手算平衡转化率 0.5 校验）。

## 3.9 催化剂失活（P2）

数据 `catalysts[]` 条目可声明三个可选字段（缺省值 1e-5 /s、80 kJ/mol、1）：

| 字段 | 含义 |
| --- | --- |
| `deactivation_rate_per_s` | **298.15 K 参考**下的一阶失活速率 k0（1/s） |
| `deactivation_energy_kj_per_mol` | 失活的 Arrhenius 活化能（kJ/mol） |
| `rate_order` | 催化剂浓度在速率律里的指数（0..8，默认 1） |

- 速率乘子：`C_cat^{rate_order}`；失活：`dn_cat/dt = −k_d(T)·C_cat·V`，
  `k_d(T) = k0 · exp[−Ea/R · (1/T − 1/298.15)]`（与反应速率常数同一 298.15 K 锚定）。
- 示例（默认 k0=1e-6、Ea=80）：353.15 K 时 `k_d = 1.52e-4 /s`，半衰期 **75.8 min**；
  k0=1e-5 时半衰期 **7.6 min**（JUnit `KernelPhysicsTest.deactivationIsAnchoredAtReferenceTemperature`）。
- 匹配门槛只要求剩余催化剂 > 声明质量的 1 %（`ReactionEngine.catalystPresent`），所以失活表现为
  **速率逐渐变慢**而不是反应突然中断；补加催化剂试剂即恢复活性（§6.7）。
- 内置数据把参数显式写在 34 个催化剂条目上；P2-G 按反应温度分档校准（`docs/p2/catalyst-tuning.md`）：
  过程温度 ≥150 °C 用 Ea=20 kJ/mol，100–150 °C 用 Ea=40 kJ/mol，<100 °C 保持 80 kJ/mol，
  保证 450 °C 参考点 `k_d≈1.15e-4 /s`、半衰期 ≈100 min，高温反应不会在毫秒内烧掉催化剂。

## 3.10 压力耦合与 Le Chatelier（P2）

- 气相物种的速率驱动值是**无量纲活度** `a_i = x_i·P_total/P0 = C_i·R·T/P0`；液相/固相仍用 `C_i`。
  正/逆基元反应使用同一套活度。
- `P_total` 含气体自身压力与压缩机 `pressureBoostKpa`；无气相物种的网络完全跳过这段计算（零开销）。
- 增压对气相摩尔数减少（Δν_gas<0）的反应提高平衡转化率，对 Δν_gas>0 的反应降低——Le Chatelier。
  JUnit `KernelPhysicsTest.pressureShiftsGasEquilibriumMonotonically` 实测（0/100/300 kPa）：
  Δν=-2 转化率 **0.50 / 0.70 / 0.83**，Δν=+1 转化率 **0.30 / 0.22 / 0.16**。
- 反应数据仍可用 `pressure_range_kpa` 做硬门槛（超范围不匹配），与上面的平衡移动是两回事。
- 当前模型不含蒸汽压/多相平衡，也不做压力-体积功（体积固定）；压缩机只加 `boost`，不会改变体积。

## 3.11 隐式求解器预研（P2-C）

`ImplicitEulerSolver` 是 BDF1（后向欧拉）+ 稠密 Newton 校正的预研实现：

- 未知量 `x = [n_0..n_s-1, T]`；每步解 `F(x) = x − x_n − dt·f(x) = 0`。
- 前向差分数值 Jacobian、带主元高斯消元、折半线搜索；负摩尔/负温不被接受；
  `NaN/Inf` 或奇异 Jacobian 时把步长减半（最多 8 次），仍失败退回缓存的 `Rk4Solver` 一小步。
- 所有工作缓冲在构造期分配，stepping 不分配 `double[]`。
- **非默认**：`ImplicitEulerSolver.fromSystemProperty(network)` 读取 `-Dchemical.solver=implicit|bdf1`
  作为未来选择器的入口，当前没有调用点，默认仍走 RK4。
- JUnit `ImplicitSolverTest` 6 项：刚性衰变一步收敛（解析解 1 % 内）、20 个刚性大步有界单调、
  强放热有限、RK4 需要子步而隐式可整步、最长 50 s 大步可接受。

## 3.12 单元操作节拍

7 条 `op != "none"`（distill/filter/extract/refine/recrystallize/dissolve/cool_crystallize）不是
ODE 化学：`ReactionEngine` 在匹配后累计 `duration_ticks`，到达周期时通过 `OperationRegistry`
执行一次操作并重置，不消耗/生成化学计量产物。旧存档里的 legacy 引擎状态机 NBT（reaction/step/
progress/elapsed/cooldown）在加载时被忽略并重置（`LegacyRemovalTest` 覆盖）。

## 3.13 JUnit（不启动 Minecraft）

| 测试类 | 数量 | 覆盖 |
| --- | ---: | --- |
| `Rk4AccuracyTest` | 3 | 解析衰减误差 <1e-5；子步精度；负值截断 |
| `MassActionTest` | 2 | 质量守恒；1e-9 mol 仍连续反应 |
| `EnergyBalanceTest` | 3 | 绝热放热 ΔT=−ΔH·extent/C；加热功率；冷却水 |
| `BoundaryConditionsTest` | 3 | 注入；流量 0 不冷却；流量越大越冷 |
| `InjectionSourceTest` | 3 | 注入质量；热/冷注入对 T 的影响 |
| `AdaptiveStabilityTest` | 3 | 剧烈放热/大注入无 NaN/负数；重试零分配 |
| `KernelPerformanceTest` | 1 | 10,000 步时间与分配断言 |
| `KernelPhysicsTest` | 14 | 催化剂失活/速率线性、压力平衡、气相活度与 K_a、刚性质量守恒、可逆产物侧、pseudo 空产物、旧字段解析 |
| `ImplicitSolverTest` | 6 | BDF1 刚性/大步长/解析对比/强放热 |
| `SubstanceIngredientTest`（P3.4） | 6 | `protective_coating` 配方谓词：物质/质量/多条目/JSON 往返/非法拒绝 |
| `ContinuousRatesApiTest`（P3.4） | 2 | `ratesMolPerSecond` 不改变容器；CSTR 耦合从五物种状态生成酯 |
| `UnitsTest` | 3 | 单位换算与有限值/开尔文校验 |
| `core.species`（4 类） | 29 | catalog/未知 id、异构体与官能团、property range/confidence、旧 JSON 兼容、守恒正反例 |
| `core.thermo`（11 类） | 102 | tier-1：Antoine 有效区间、Cp 表/常数、焓积分/潜热、能量守恒、Raoult 泡露点/闪蒸、缺数据失败；**tier-2（P3.5）**：二元数据加载/NRTL 二元与多元/γ-φ 泡露点闪蒸共沸/独立验证/SolverSelector 共 46 项 |
| `core.stream`（4 类） | 19 | 流股/持留非负、T/P 校验、clear、稀疏增长 |
| `core.flowsheet`（5 类） | 32 | 拓扑校验、顺序求解、Wegstein 单环、多环 Newton、设备失败报告、参数变化 |
| `core.unitop`（22 类） | 229 | P3.4 10 类 56：混合/分流守恒、Tank 容量、泵空转、加热器/换热器能量、CSTR 解析对比、闪蒸物料衡算/单相失败；**P3.5 新增**：PFR 45、精馏 36、萃取/结晶/干燥 92 |
| `MetricSpecTest`（P3.4-G） | 10 | 产线四指标通用化：不依赖乙酸乙酯的反应/产物配置 |

运行：`./gradlew test`（**1.46.0 合计 895 项 / 119 个套件全过**；下表是 P3.6 基线 600 项；RK4 实测
0.58 µs/step、0.01 B/step）。P3.4 的 241 项
（P3 新增 203：`core` 下 195 + `SubstanceIngredientTest` 6 + `ContinuousRatesApiTest` 2；原有 38）
之上，P3.5 新增 **229** 项（`core.thermo` 46、PFR 45、精馏 36、分离 92、`MetricSpecTest` 10），
P3.6 新增 **130** 项（sandbox 67、结构数据 6、通道 12、多通道数据 9、路线 30、vessel channels 命令 6）；
P3.7–P3.9 与 P4 的新增见 [07](07-testing-and-performance.md)。全部不加载 Minecraft；游戏内适配由
§3.18 的 P3.5/P3.6 自测与 P4 设备自测覆盖。

## 3.14 P3 分层架构与单位契约

P3 在批次 ODE 内核之外增加了一条**纯 Java 流程仿真层**，两者共用物质/反应数据，但状态对象不同：

| 层 | 入口 | 状态 | 用途 |
| --- | --- | --- | --- |
| 批次 ODE | `sim.ChemSolver` / `reaction.OdeReactionAdapter` | `double[] moles`（mol）、K、L；每 0.5 s 积分 | 容器内的连续反应/温度 |
| 流程 | `core.stream.MaterialStream`（mol/s） + `core.stream.Inventory`（mol） | 设备持留与边流股 | 多设备连续产线（CSTR/闪蒸/换热） |
| 单元操作 | `core.unitop.*`（13 个 `FlowDevice`） | 各自持留 + 进/出流股 | 混合/分流/储罐/泵/加热/换热/CSTR/闪蒸；P3.5 PFR/精馏/萃取/结晶/干燥 |
| 求解器 | `core.flowsheet.SequentialSolver` | 编译图 + `SolveReport` | 拓扑序/回收环/多环 |

**单位契约**（`com.chemical.core.Units`）：物质量 mol、摩尔流率 mol/s、质量 kg、温度 K、压力 Pa、
体积 m³、能量 J、功率 W、摩尔焓 J/mol；固定步 10 game tick = 0.5 s。GUI/存档边界转成游戏单位
（g/mL/°C/kPa）。`Units.requireFinite/requireKelvin` 拒绝 NaN/Inf 与非正温度，core 不把非有限值
写回世界。完整表与分层图见 [11 §11.1–§11.2](11-p3-flowsheet.md)。

**热力学**：`core.thermo` 提供 **tier-1 理想模型**（Cp 表、Antoine 蒸气压、`H=H_ref+∫Cp dT`、
`dU/dt` 能量平衡、Raoult 泡/露点/等温闪蒸）与 **P3.5 tier-2**（NRTL 活度系数、γ-φ 泡/露点/闪蒸/共沸、
`SolverSelector`）。数据只在声明有效区间内使用，缺数据/超范围返回 `Optional.empty` 或抛明确异常，
不静默 clamp；反应热已包含在物种生成焓中，设备不重复添加。
热力学数据文件为 `data/chemical/properties/*.json`（water/ethanol/ethyl_acetate/benzene/toluene）
与 P3.5 的 `properties/binary/*.json`、`properties/solubility/*.json`。

## 3.15 P3 flowsheet 求解器

- **固定步**：`FlowsheetScheduler` 每 10 game tick（0.5 s）求解一次；模拟时间只随完成的 tick 前进，
  每 server tick 最多 4 个补算步，超出丢弃并记诊断，因此结果与服务器帧率无关。
- **PortGraph**：`PortGraphBuilder` 验证端口存在、`OUT→IN` 方向、类型兼容、重复边、同端口多连接策略、
  自环开关；失败返回 `INVALID_TOPOLOGY` + 逐条 `Diagnostic`，不抛异常。
- **求解**：无环图按拓扑序一次 evaluate；单回收环用 `RecycleSolver` 的 Wegstein（默认 100 次、
  1e-10、阻尼 0.5、`q∈[−5,0.99]`）；多环用有限差分 Jacobian + 高斯消元的阻尼 Newton。
  `SolveReport` 状态：`CONVERGED / MAX_ITERATIONS / DEVICE_FAILED / INVALID_TOPOLOGY / PAUSED_UNLOADED`；
  公共 API 不抛未捕获异常。
- **未加载/commit**：任一必需设备所在区块未加载时整网络 `PAUSED_UNLOADED`，保留 Holdup、不强制加载；
  默认 OBSERVE 只求解/报告，`/chemical flowsheet commit true` 才真正输运并暂停旧管网 flow pass。
- 设备端口、CSTR ODE 速率注入与产线读数见 [11 §11.4–§11.7](11-p3-flowsheet.md)；
  P3.5 的 PFR/精馏/分离设备与读数见 [11 §11.8](11-p3-flowsheet.md)。

## 3.16 P3.5 热力学 tier-2 与单元操作

### 3.16.1 NRTL 活度模型

- `core/thermo/impl/NrtlActivityModel`：`tau_ij = a_ij + b_ij/T`（a 无量纲、b 为 K），
  `alpha_ij = alpha_ji`，G_ij = exp(−alpha_ij·tau_ij)；**双向非对称**，二元闭式与多元通式一律支持。
- 数据可以写 `g_ij_j_per_mol`（能量形式），加载层换算为 `b_ij = g_ij/R`、`a_ij = 0`；
  同一方向同时给 g 与 a/b 会被拒绝，避免隐式重复换算。
- 覆盖检查：三元及以上缺任一 pair 即显式失败并列出缺失 pair（如 `water/ethyl_acetate`），
  不把缺失 pair 当 ideal；pair 声明的温度窗口外抛 `MissingThermoDataException`；`G` 非有限/非正抛
  `VleConvergenceException`。相态：LIQUID/AQUEOUS 返回 γx，GAS 显式返回 x（理想气体参考态），
  SOLID 抛 `UnsupportedOperationException`。

### 3.16.2 二元数据与验证

`data/chemical/properties/binary/`（`index.json` + 4 个 pair 文件，含 source/单位/T 范围/confidence，
`fit` 与 `validation` 分开）：

| pair | 模型 | T 窗口 / K | 依据 | confidence |
| --- | --- | --- | --- | --- |
| 水-乙醇 | NRTL | 351.0–369.0 | 11 点拟合 4 个 τ；3 个留出点 + 1 atm 共沸点独立验证 | 0.75 |
| 水-乙酸 | NRTL（provisional） | 298.15–391.0 | 临时 estimate，0 拟合点、0 验证点（不得用于设计） | 0.2 |
| 苯-甲苯 | ideal 基准 | 300.0–390.0 | τ=0，严格退化为 Raoult；40 kPa 与 Raoult 差 ≤1e−9 | 0.9 |
| 乙醇-乙酸乙酯 | NRTL | 292.77–350.3 | 1 atm 共沸锚点单点标定（b 不可辨识） | 0.4 |

水-乙醇独立验证：3 个留出点最大 |ΔT| **0.152 K**、最大 |Δy| **0.0039**；共沸点
（x_乙醇 = 0.8943）模型 T = **351.3565 K**、ΔT **+0.0365 K**、Δx **+0.0152**（声明容差 0.5 K / 0.03）。
拟合残差 max |Δy| **0.0079**、max |ΔP/P| **0.0171**。详细数值/限制见
[thermo-validation.md](p3/thermo-validation.md)。

### 3.16.3 γ-φ VLE 与求解器选择

- `GammaPhiVleModel`：`y_i·P = x_i·γ_i(T,x)·Psat_i(T)`，气相逸度系数 **φ = 1**（无 EOS、无气相缔合，
  `ASSUMPTIONS`/`assumptions()` 明文写出）；泡点/露点/等温闪蒸/共沸检测；缺 pair/缺 Antoine/超窗口
  一律抛 `MissingThermoDataException`；显式 ideal 近似是另一个命名 API（`*IdealFallback`），
  返回结果带 `EXPLICIT IDEAL APPROXIMATION` warning，精确调用本身不会走该路径。
- `SolverSelector`（纯策略对象，不 import `com.chemical.sim`）：RK4 稳定性边界 `|λ|·h ≤ 2.78`、
  安全系数 0.5；override 词汇 `auto/rk4/bdf1`，`bdf2`/`radau` 显式拒绝（未实现）；
  `chemical.solver` 系统属性是未来入口。刚性证据（k=1e5 s⁻¹、dt=0.05 s）：
  RK4 命中限幅、A 被 clamp 到 0；BDF1 整步 A = 1/5001 ≈ 1.9996e−4。**默认仍是 RK4**，BDF1 非默认。

### 3.16.4 P3.5 单元操作

| 设备 | 模型 | 关键约束 |
| --- | --- | --- |
| `PfrDevice` | 串联 CSTR（1–100 段，默认 20），逐段持留/温度/反应速率，复用 `CstrReactionModel` | 等温/绝热/定热负荷；误差随 N 一阶收敛（100 段与解析 PFR 差 0.183 %） |
| `DistillationColumnDevice` | CMO 平衡级 + 全凝器 + 独立部分汽化再沸器；Wang-Henke 三对角 + 逐级泡点 | N 只数塔内级（总 VLE 边界 N+1）；`cmo=false`/部分冷凝 `DIST_UNSUPPORTED_MODE`；D 运行时只读参数、不扫描 |
| `ExtractorDevice` | 错流 1–50 级 + 显式分配系数 K(T)；简化 LLE | 逐级/总物料闭合；缺溶剂/缺参显式诊断 |
| `CrystallizerDevice` | 溶解度表冷却/简化蒸发；固/母液两出口 | 结晶量由 T/组成/溶解度与物料衡算计算；dt 归一化后任意固定步一致 |
| `DryerDevice` | 对流干燥，蒸发最易挥发组分（水） | 湿/干两出口，物料/能量闭合；缺数据失败 |

精馏的数学规格、D 扫描与标准案例冻结值见 [distillation-spec.md](p3/distillation-spec.md)；
PFR 收敛表与分离模型读数见 [p3.5-report.md](p3/p3.5-report.md)。

## 3.17 P3.6 反应通道与结构沙盒（批次侧）

### 3.17.1 通道如何进入 ODE 网络

- `Reaction` 可带 `channels`；每个通道有自己的输入/输出计量、`kinetics`（solver=ode）、
  `enthalpy_kj_per_mol` 和 `ChannelConditions`。带通道的反应没有顶层动力学，避免双重计量。
- `OdeReactionAdapter` 每次编译/更新时，先按容器当前状态筛选**合格通道**（温度窗口、pH、溶剂、
  官能团、催化剂活性、毒物/再生、相态），再把每条合格通道作为网络中的独立动力学步骤；同一反应的多条
  通道共享一个 `ReactionNetwork`，产物分布完全由各步骤速率积分决定，代码中没有固定比例或优先级抢占。
- 可逆通道展开成正/逆两条基元步骤；正向输入齐全或（可逆时）产物侧齐全都可以启动，与单通道可逆语义一致。
- 通道不引入新的状态数组：仍用 `SimState` 的物种摩尔数；通道仅贡献化学计量列与速率。通道级“累计产物”
  是引擎按通道速率积分得到的累计进度（mol）换算的质量，属于会话/快照指标，不是独立持久状态。
- 通道级指标：`channelMetrics()`（名称/净速率 mol/tick/累计 g/催化剂活性/条件摘要）与
  `getChannelCumulativeMol()`；GUI 通过有界 update tag 读取，服务端命令 `/chemical vessel channels` 按需读取。
- P3.6 数据：13 条多通道反应 / 28 个通道（见 [12 §12.3](12-p3.6-sandbox.md) 与
  [p3.6-data](p3/p3.6-data.md)）；旧 123 条保持单通道 ODE。

### 3.17.2 结构沙盒/路线发现不在 tick 热路径

- `core.sandbox`（分子图、规范键、价态/守恒、官能团匹配、模板/变换）是**纯 Java 编目层**：
  只在数据加载、审计、命令/测试时调用；tick 内不跑子图同构/规范标签。`ReactionEngine` 的运行时匹配
  仍只按数据里已声明的反应/通道，不做自动候选生成。
- `reaction.route` 同样纯 Java，只在命令/JEI/客户端界面查询时构图与搜索；有步数/路线数/节点预算上限，
  不参与 tick。
- 因此 P3.6 没有改变批次 ODE 的数值路径：状态向量、RK4/自适应、能量方程、催化剂失活、压力耦合和
  `MIN_H` 兜底都与 P2/P3.5 相同；通道只是同一网络里的更多列/更严格的合格筛选。
- 识别/匹配的边界见 [12 §12.6](12-p3.6-sandbox.md)：芳香性近似、模板非预测器、未登记不造物性。

## 3.18 P3.8 控制器与趋势（纯 Java 侧）

P3.8 不在批次 ODE 里加新状态，但把“测量/趋势/控制”做成可独立测试的纯 Java 组件：

- `core.telemetry.TrendRecorder`：固定容量环形缓冲（默认 600×1 Hz、1–16 通道），`sample` 按间隔
  节流、`append` 无条件写；时间倒退清空窗口；非有限值/通道数不符/坏时间戳一律拒绝。
  每样本零分配，`readSince`/`Subscription` 提供带绝对 sequence 的增量读取。
- `core.telemetry.PidController`：`update(pv, dtSeconds)` / `updateAt(pv, simulationSeconds)` 用
  显式模拟时间步长；输出限幅、条件积分抗饱和、对测量微分、无扰手动/自动切换、锁存传感器故障
  与安全输出。所有输入必须有限、`min<max`、`dt>0`。
- 控制器方块只做“取最近传感器 → 每秒跑一次 PID → 量化成 0–15 红石”的编排；步长取自身模拟时钟差
  （0.05 s/tick，clamp 0.05–5 s），不读墙钟。被控对象仍是真实方块（加热套按 `signal/15` 缩放功率），
  因此闭环带宽受执行器量化（600 W 加热套一档 40 W）限制：实测 40.193 °C、±0.193 °C（§14.2/14.3）。
- 趋势/快照都不写 NBT，也不改变 ODE 数值路径。

## 3.19 已知限制

- 默认仍是显式 RK4 + 自适应；极端刚性网络会频繁触发 `MIN_H`，隐式 BDF1 只完成预研与 JUnit（§3.11）；
  P3.5 的 `SolverSelector` 是策略对象，尚未接入默认求解器，BDF2/Radau 未实现。
- 体积固定，不做压力-体积功；批次气相只用分压活度。P3.5 的相平衡在流程层用于精馏/闪蒸/结晶，
  但不改变批次 ODE 的均相假设。
- 可逆反应用两条基元反应近似；`Keq(T)` 由 Van't Hoff 锚定到 298.15 K（见 §3.8），不是独立拟合的实验关联式。
- `min_purity`/`max_purity` 是**匹配门槛**（assayer 判据），不进入速率律；速率由 `orders` 浓度/活度表达。
- ODE 反应激活时，方块侧 `ThermalModel` 与冷却夹套的直接换热让位给内核（加热功率由机器目标温度换算成比例功率），保证能量只应用一次。
- `OdeReactionAdapter` 按（物种集合+反应集合+数据版本）缓存编译后的内核；`/chemical reload` 清空缓存。
- P3 流程层：tier-2 只覆盖 4 个二元对（水-乙酸是 provisional、乙醇-乙酸乙酯只有共沸锚点），
  精馏是 CMO 不是严格 MESH、无塔板水力学/液泛/压降/级效率；精馏标准案例受冻结设计限制
  （xD=0.759347 < 0.80 目标，D\*=0.154 mol/s 为 interim）；连续 CSTR 不评估 pH 窗口、
  不应用输入纯度门槛（mol 基流股无纯度），详见 [11 §11.11](11-p3-flowsheet.md)。
- P3.4 的 92.76 wt% 纯度来自两级闪蒸自动化自检；GUI 验收世界仍是单级闪蒸（86.19 wt%），两者不能混写。
- P3.6 通道：合格条件按当前容器状态筛选，**不预测**未来条件变化；通道累计是会话/引擎快照右端点
  （保存重进后重新累计），RCON/`data get` 读不到通道表（用 `/chemical vessel channels`）；
  通道数据中的速率是数量级估计，不是实验拟合（`provenance.confidence` 已标注）。
- P3.6 沙盒：规范键只做图连接/键级层面（芳香性仅六元全碳 Kekulé 环），模板是作者显式规则而非反应预测；
  未登记产物没有物性；路线只保证化学计量可达，不代表过程可行（详见 [12](12-p3.6-sandbox.md)）。
