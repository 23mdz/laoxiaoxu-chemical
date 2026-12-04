# 03 仿真内核（ODE）

[文档库首页](README.md) · 上一章：[02 架构](02-architecture.md) · 下一章：[04 装置与管网](04-apparatus-network.md)

> 适用版本：`chemical-1.35.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-05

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
| `core.thermo`（6 类） | 56 | Antoine 有效区间、Cp 表/常数、焓积分/潜热、能量守恒、Raoult 泡露点/闪蒸、缺数据失败 |
| `core.stream`（4 类） | 19 | 流股/持留非负、T/P 校验、clear、稀疏增长 |
| `core.flowsheet`（5 类） | 32 | 拓扑校验、顺序求解、Wegstein 单环、多环 Newton、设备失败报告、参数变化 |
| `core.unitop`（10 类） | 56 | 混合/分流守恒、Tank 容量、泵空转、加热器/换热器能量、CSTR 解析对比、闪蒸物料衡算/单相失败 |

运行：`./gradlew test`（**241 项全过**；RK4 实测 0.58 µs/step、0.01 B/step）。P3 新增 203 项
（`core` 下 195 + `SubstanceIngredientTest` 6 + `ContinuousRatesApiTest` 2），不加载 Minecraft；
原有 38 项；游戏内适配由 §3.15 的 flowsheet 自测覆盖。

## 3.14 P3 分层架构与单位契约

P3 在批次 ODE 内核之外增加了一条**纯 Java 流程仿真层**，两者共用物质/反应数据，但状态对象不同：

| 层 | 入口 | 状态 | 用途 |
| --- | --- | --- | --- |
| 批次 ODE | `sim.ChemSolver` / `reaction.OdeReactionAdapter` | `double[] moles`（mol）、K、L；每 0.5 s 积分 | 容器内的连续反应/温度 |
| 流程 | `core.stream.MaterialStream`（mol/s） + `core.stream.Inventory`（mol） | 设备持留与边流股 | 多设备连续产线（CSTR/闪蒸/换热） |
| 单元操作 | `core.unitop.*`（8 个 `FlowDevice`） | 各自持留 + 进/出流股 | 混合/分流/储罐/泵/加热/换热/CSTR/闪蒸 |
| 求解器 | `core.flowsheet.SequentialSolver` | 编译图 + `SolveReport` | 拓扑序/回收环/多环 |

**单位契约**（`com.chemical.core.Units`）：物质量 mol、摩尔流率 mol/s、质量 kg、温度 K、压力 Pa、
体积 m³、能量 J、功率 W、摩尔焓 J/mol；固定步 10 game tick = 0.5 s。GUI/存档边界转成游戏单位
（g/mL/°C/kPa）。`Units.requireFinite/requireKelvin` 拒绝 NaN/Inf 与非正温度，core 不把非有限值
写回世界。完整表与分层图见 [11 §11.1–§11.2](11-p3-flowsheet.md)。

**热力学**：`core.thermo` 提供 tier-1 理想模型（Cp 表、Antoine 蒸气压、`H=H_ref+∫Cp dT`、
`dU/dt` 能量平衡、Raoult 泡/露点/等温闪蒸）。数据只在声明有效区间内使用，缺数据/超范围返回
`Optional.empty` 或抛明确异常，不静默 clamp；反应热已包含在物种生成焓中，设备不重复添加。
热力学数据文件为 `data/chemical/properties/*.json`（water/ethanol/ethyl_acetate/benzene/toluene）。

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
- 设备端口、CSTR ODE 速率注入与产线读数见 [11 §11.4–§11.7](11-p3-flowsheet.md)。

## 3.16 已知限制

- 默认仍是显式 RK4 + 自适应；极端刚性网络会频繁触发 `MIN_H`，隐式 BDF1 只完成预研与 JUnit（§3.11）。
- 体积固定，不做压力-体积功；多相平衡、活度系数、蒸汽压未建模（气相只用分压活度）。
- 可逆反应用两条基元反应近似；`Keq(T)` 由 Van't Hoff 锚定到 298.15 K（见 §3.8），不是独立拟合的实验关联式。
- `min_purity`/`max_purity` 是**匹配门槛**（assayer 判据），不进入速率律；速率由 `orders` 浓度/活度表达。
- ODE 反应激活时，方块侧 `ThermalModel` 与冷却夹套的直接换热让位给内核（加热功率由机器目标温度换算成比例功率），保证能量只应用一次。
- `OdeReactionAdapter` 按（物种集合+反应集合+数据版本）缓存编译后的内核；`/chemical reload` 清空缓存。
- P3 流程层是 tier-1 理想热力学：无活度系数/共沸精馏，只有单级等温闪蒸；连续 CSTR 不评估 pH 窗口、
  不应用输入纯度门槛（mol 基流股无纯度），详见 [11 §11.10](11-p3-flowsheet.md)。
- P3.4 的 92.76 wt% 纯度来自两级闪蒸自动化自检；GUI 验收世界仍是单级闪蒸（86.19 wt%），两者不能混写。
