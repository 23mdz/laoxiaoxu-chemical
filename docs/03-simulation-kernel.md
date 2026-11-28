# 03 仿真内核（ODE）

[文档库首页](README.md) · 上一章：[02 架构](02-architecture.md) · 下一章：[04 装置与管网](04-apparatus-network.md)

> 适用版本：`chemical-1.30.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-11-28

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
