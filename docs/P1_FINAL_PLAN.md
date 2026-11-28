# P1 收尾改动方案（只出方案，不动代码）

> 基线：`chemical-1.29.0`。本文对应四项死命令，先给设计、文件级改动、测试与风险，确认后再实现。

---

## 1. 滴加漏斗：连续源项直接进入 `SimulationInput.injection[]`

### 1.1 现状与问题

- 内核 `SimulationInput` 已有 `double[] injectionMolPerS`，`Derivatives.evaluate` 已把它加到 `dn_i/dt`：
  `dMoles[i] = injection[i]`，随后叠加反应消耗/生成。
- 但 **适配器从未设置 injection**；漏斗仍是 `VesselBlockEntity.doseTick()` 把液体滴进容器变量，引擎再读容器——就是你说的“MC 逻辑残余”。
- 能量方程没有注入显热项：`Derivatives` 里 `dT/dt = (反应热 + P_heater − P_cool − P_ambient)/C`，没有考虑注入液体的温度。

### 1.2 设计

**数据流（每个内核 tick 由适配器组装）**

1. 漏斗储液器（`VesselBlockEntity.dosingBuffer`，500 mL，NBT）保存液体/固体与温度。
2. 适配器读取：设定速率 `doseMlPerTick`（0–10）、储液器各物质质量与温度。
3. 换算为摩尔流率（SI：**mol/s**）：
   `q_i = doseMlPerTick × 20 × (w_i / Σw) × ρ_i / M_i`
   （`20` = 每秒 20 游戏 tick；按质量分数分配避免多物质时速率翻倍；储液器不足时 `q_i` 按剩余量封顶）。
4. 写入 `SimulationInput`：
   - `injectionMolPerS[i] = q_i`
   - `injectionTemperatureK[i] = T_reservoir + 273.15`（新增数组，按物种温度，先支持整体同温）
5. `Derivatives` 每个子步：
   - 质量：`dn_i/dt = 反应项 + q_i`（已存在，改为非零输入）。
   - 能量：新增注入显热项
     `dT/dt += Σ_i q_i · Cp_i,molar · (T_inject_i − T) / C`
     （注入冷液吸热、注入热液放热；`Cp_i,molar` 来自 `ReactionNetwork.molarHeatCapacity`）。
6. 储液器扣减：适配器在内核 step 后按**实际注入量** `q_i·dt` 从 `dosingBuffer` 扣除（并 clamp），保证总质量守恒。

**关键边界规则**

- ODE 反应激活时，`VesselBlockEntity.doseTick()` **不再**向主容器滴料（避免双计）；注入完全由适配器完成。
- 非 ODE 反应仍保留旧滴加路径（兼容）。
- 漏斗 GUI 里的“剩余容量”直接读储液器；速率滑块写入 `doseMlPerTick`（NBT 持久化）。
- 新增 `SimulationInput.injectionTemperatureK[]` 与 `setInjection(int, molPerS, temperatureK)`；`clear()` 一并清空。

### 1.3 测试

- JUnit：热液体注入冷容器 → T 上升；冷液体注入热容器 → T 下降；注入质量守恒（储液器+容器总量不变）。
- JUnit：`injection` 在子步内恒定（源项）与解析解 `n(t)=n0+q t` 对齐。
- 游戏自测：漏斗速率 5 mL/tick 下，10 tick 后容器增加 ≈50 mL；ODE 路径下不再有 `doseTick` 双计。

---

## 2. 自适应子步（RK4 防炸、防 NaN、防负号）

### 2.1 现状

`Rk4Solver` 目前把 `dt` 固定切成 `maxSubStepSeconds=0.02` 的子步，阶段与最终只做 `max(0,·)` clamp；没有拒绝/重试机制，没有 NaN 检测，也没有 50 % 摩尔/50 K 判据。

### 2.2 伪代码

```text
step(network, state, input, dt):
    h = min(MAX_H, dt)                      // 初始子步
    t = 0
    while t < dt:
        h = min(h, dt - t)
        attempts = 0
        accepted = false
        while attempts < MAX_RETRIES:
            y_try = rk4_stage(state, h)     // 预分配 k1..k4、trial[]，零分配
            if nonFinite(y_try) or nonFinite(dT):          // NaN / Inf 守卫
                h *= 0.5; attempts++; continue
            if |ΔT| > 50K or any |Δn_i| > max(0.5·|n_i|, ABS_FLOOR):
                h *= 0.5; attempts++; continue             // 拒绝该步
            accepted = true; break
        if not accepted and h > MIN_H:      // 仍未通过：继续减半
            continue
        // 接受（含 MIN_H 兜底）
        state.n = clamp(y_try.n, 0, +inf)
        state.T = clamp(y_try.T, 0, 1500K)
        t += h
        h = min(MAX_H, h * 1.5)            // 成功后适度放大
        if h == MIN_H: stats.minStepHits++
    stats.rejected += attempts; stats.nanGuards += ...
```

- 参数：`MAX_H = 0.05 s`、`MIN_H = 1e-4 s`、`MAX_RETRIES = 40`、`ABS_FLOOR = 1e-12 mol`。
- 拒绝时**不推进** `t`，从同一状态重算；所有试探步用预分配缓冲，零分配。
- 统计：`rejectedSteps / minStepHits / nanGuards / lastH` 暴露给面板与调试命令。
- 若 `MIN_H` 仍失败：接受并 clamp（记录 `minStepHits`），确保永不 NaN/负数；可选返回 `StepDiagnostics` 供面板显示“数值受限”。

### 2.3 测试

- 极小体积 + 10 mol/s 注入 + 强放热 → 无 NaN、无负摩尔数、`minStepHits > 0`。
- 注入量超过容器容量 → 质量不凭空增加（注入封顶）。
- 自适应开启后 10,000 步零分配与性能仍达标（目标 <5 µs/step）。

---

## 3. `ReactorScreen` 面板与网络同步

### 3.1 服务端快照（每 20 tick，签名变化才发）

`VesselBlockEntity.getUpdateTag()` 增加：

| 键 | 类型 | 内容 |
| --- | --- | --- |
| `simMoles` | ListTag | 每项 `{id, mol, purity}`；只发前 12 种 + `simMore` 计数 |
| `simTempC` | double | 当前温度 °C |
| `simDTdt` | double | **K/tick**（ODE：`dT/dt(K/s)×0.05`；legacy 给 0） |
| `simMainId` / `simMainRate` | string / double | 主反应 id 与 **mol/tick**（ODE：`rate·V×0.05`；legacy：按进度估算） |
| `simSides` | ListTag | 副反应 `{id, molPerTick}`（ODE 网络里被消耗/生成的反应；legacy 的 side_products） |
| `simPhase` | string | cold/warm/optimal/over/side/ode |
| `simFunnel` | CompoundTag | `{ml, dose, capacity}`（有漏斗附件时） |
| `simCoolant` | CompoundTag | `{tempC, flowLps}`（相邻夹套时） |

- 包体控制：最多 12 种物质、副反应最多 4 条、速率保留 6 位有效数字；单容器 < 1 KB。
- 签名包含这些字段，沿用现有 20 tick 增量同步。
- 客户端 `VesselBlockEntity` 侧解析到只读快照字段，`ReactorScreen` 直接读，不在渲染循环解析 NBT。

### 3.2 UI 布局（220×190）

```
┌ Chemistry Reactor ─────────────────────┐
│ 主反应: esterification       [optimal] │
│ 温度 62.4 °C      dT/dt +0.15 K/tick   │
│ 主速率 ████████░░ 0.042 mol/tick       │
│ 副反应: hydrolysis 0.001 mol/tick      │
│ ─ 物质 (mol) ───────────────────────── │
│ ethanol        0.512   acetic_acid 0.512│
│ ethyl_acetate  0.041   water       0.041│
│ … +3 more                              │
│ ─ 漏斗 ─ 储液 212 mL  速率 [====] 5.0  │
│ ─ 冷却 ─ 水 21.3 °C   流量 0.42 L/s    │
│ ⚠ 超温 / 过度反应（若 phase=over）      │
└────────────────────────────────────────┘
```

- 漏斗滑块 0–10 mL/tick；冷却区域只读；主/副速率条按最大速率归一。
- 点击物质行可选（P2 跳转），P1 只读。

### 3.3 配置手杖路由（废弃命令）

| 右键目标 | 打开 |
| --- | --- |
| 加热套/磁力搅拌器（机器） | `MachineSettingsScreen`：温度滑块 + RPM + **功率 0–2000 W 滑块** |
| 反应釜（容器） | `ReactorScreen`（含漏斗/冷却区块） |
| 冷却夹套 | `CoolantScreen`：冷却液温度/体积/流量（RPM 映射），只读 |
| 泵 | `PumpScreen`：转速（若下方机器）、流量预算 mL/tick |
| 带滴加漏斗的容器 | 同 `ReactorScreen`（漏斗滑块在面板内） |

- 新增/修改包：`SetMachinePowerC2S`（或扩展现有 `sendMachineSettings` 增加 power 字段）、`SetDoseC2S`；服务端校验范围。
- **删除** `/chemistry machine power` 与 `/chemistry vessel dose` 命令；`/chemistry reload` 等诊断命令保留。
- 机器设置菜单需同步 `powerWatts` 字段（`getUpdateTag`/菜单元数据）。

### 3.4 测试

- 自测：设置功率/速率后，`getUpdateTag` 的 `simDTdt`、`simFunnel.dose`、`simMoles` 与容器一致；包大小上限断言。
- 客户端渲染冒烟（现有 CLIENT 17 项）不变；新增屏幕不参与无头自测，仅编译+启动冒烟。

---

## 4. 旧反应迁移样板（8 条，含参数草案）

> 方法：保留 JSON 克数；补齐 `kinetics {solver:"ode", order, rate_constant_per_s, activation_energy_kj_per_mol, orders}` 与 `enthalpy_kj_per_mol`。
> `A0 = k(298K)·exp(Ea/(R·298.15))`；`k(298)` 由“工作温度下 95 % 转化时间 ≈ 旧 duration/20 s”反推；
> `ΔH` 优先用现有 `enthalpy_kj_per_mol`，否则由 `exotherm × 批热容 / 批摩尔数` 估算。

| # | id | 类型 / 方程 | 现状 | 草案 Ea | 草案 k(298) | 草案 A0 | 草案 ΔH | 阶数 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | `neutralization_hcl_naoh` | 强酸强碱中和 HCl+NaOH→NaCl+H2O | 200 tick，ΔH −57.3 | 15 kJ/mol | 0.5 L/mol/s | ≈2.13e2 | −57.3 kJ/mol | 2（各 1） |
| 2 | `esterification` | 可逆酯化 EtOH+AcOH⇌EtOAc+H2O | 600 tick，min 70°C | 50 kJ/mol（正） | 2.0e-3 L/mol/s | ≈1.15e6 | −5 kJ/mol（正） | 2（各 1） |
| 3 | `barium_sulfate_precipitation`（round14 版，去重） | 复分解沉淀 BaCl2+Na2SO4→BaSO4+2NaCl | 300 tick | 10 kJ/mol | 5 L/mol/s | ≈2.8e2 | ≈−100 kJ/mol（估） | 2（各 1） |
| 4 | `silver_nitrate_chloride` | 沉淀 AgNO3+NaCl→AgCl+NaNO3 | 200 tick | 12 kJ/mol | 3 L/mol/s | ≈3.8e2 | ≈−65 kJ/mol（估） | 2（各 1） |
| 5 | `methane_combustion` | 强放热燃烧 CH4+2O2→CO2+2H2O | 60 tick，ΔH −890.3 | 180 kJ/mol | 0.5（1000K 标定） | ≈1.25e9 | −890.3 kJ/mol | 2（CH4 1、O2 1） |
| 6 | `hydrogen_peroxide_decomposition` | 一级分解 2H2O2→2H2O+O2 | 200 tick | 75 kJ/mol | 1.0e-3 /s | ≈1.38e10 | −98 kJ/mol（每 mol H2O2） | 1 |
| 7 | `copper_silver_nitrate` | 置换 Cu+2AgNO3→Cu(NO3)2+2Ag | 400 tick，exo 15 | 30 kJ/mol | 0.05 L/mol/s | ≈9.0e3 | ≈−150 kJ/mol（估） | 2（Cu 1、AgNO3 1） |
| 8 | `fuming_nitric_acid` | 复分解 KNO3+H2SO4→HNO3+KHSO4 | 400 tick，min 50°C | 60 kJ/mol | 5.0e-3 L/mol/s | ≈1.6e8 | ≈+20 kJ/mol（吸热，估） | 2（各 1） |

**可逆处理（esterification）**

- 方案 A（推荐，P1）：适配器把一条可逆反应展开成两条 `ReactionSpec`：正向 `A_f,Ea_f,ΔH_f`；逆向 `A_r=A_f/Keq(298)`、`Ea_r=Ea_f−ΔH_f`、`ΔH_r=+5 kJ`。内核本来就是多反应网络，天然收敛到平衡。
- 方案 B（P2）：内核原生支持 `Keq(T)` 的可逆项（减少数据条目）。
- 验收：70°C 下乙酯浓度曲线平滑趋于平衡（≈60–70 %），无 NaN；升温/降温曲线连续。

**去重**

- `hydrogen_peroxide_decomposition` 在 `inorganic.json` 与 `round13.json` 重复；`barium_sulfate_precipitation` 在 `inorganic.json` 与 `round14.json` 重复。
- 迁移时保留一份（建议 `round13`/`round14` 的版本），另一份重命名或删除；审计与引用校验会提示。

**多反应网络**

- 当前适配器只把“当前匹配的一条反应”喂给内核。样板房要显示主/副反应速率并支持可逆对，适配器需扩展为：
  收集所有 `solver:"ode"` 且通过 vessel flags / 温度 / 条件门控、且任一反应物 >0 的反应，组装成一个 `ReactionNetwork`（多行化学计量矩阵），一次 RK4 同时演化；`rates[]` 映射回反应 id 供面板显示。
- 与 legacy 反应共存：同一容器内若 ODE 反应与 legacy 反应都匹配，优先 ODE 网络；legacy 不再执行（避免双计），并在面板标注“兼容模式反应跳过”。

**验证（每条）**

- 纯 JUnit：固定温度与变温曲线，浓度平滑、无 NaN、质量守恒（±0.5 %）、温度有界。
- 游戏自测：8 条各自在 ODE 下跑 300 tick，产物 >0、温度有限、无负摩尔数；可逆反应达到近似平衡。
- 性能：单容器 8 条反应网络，10,000 步仍 <5 µs/step。

---

## 5. 文件级改动清单

**内核 `com.chemical.sim`**
- `SimulationInput`：`injectionTemperatureK[]`、`setInjection(i,mol/s,T)`、`clear()`。
- `Derivatives`：注入显热项；注入贡献热容（自然包含）。
- `Rk4Solver`：自适应子步、拒绝/重试、NaN 守卫、statistics；零分配缓冲。
- `ChemSolver`：暴露 `SolverStats`。

**适配器 / 服务端**
- `OdeReactionAdapter`：漏斗→`injection[] + T_inject`；多反应网络组装；可逆对展开；储液器扣减；速率→id 映射。
- `VesselBlockEntity`：ODE 激活时跳过 `doseTick`；保存 `lastRates/lastDTdt` 快照；`getUpdateTag` 扩展；实现 `IApparatusConfigurable` 打开反应釜面板。
- `MachineSettingsBlockEntity`/菜单/包：功率滑块；删除命令。
- `CoolingJacketBlockEntity`/`PumpBlockEntity`：实现配置接口，状态屏数据。
- `ReactorScreen`：新布局与数据源；新增 `CoolantScreen`、`PumpScreen`（或合并为一个状态面板）。
- 网络包：`SetPowerC2S`、`SetDoseC2S`；菜单元数据同步。

**数据**
- 8 条反应补 kinetics/enthalpy 并设 `solver:"ode"`；去重两个重复 id。
- `audit_data.py`：增加“ODE 反应必须有 kinetics/enthalpy”检查；摩尔比与原子守恒保持。

**测试**
- JUnit：注入显热/质量、自适应稳定性、NaN/负数、可逆平衡、8 条迁移反应曲线、性能。
- 游戏自测：面板快照字段、漏斗/功率/夹套接口、Ode 迁移反应 300 tick 无 NaN。

---

## 6. 风险与回滚

| 风险 | 处理 |
| --- | --- |
| 单位混乱（mol/s vs mol/tick vs mL/tick） | 适配器统一 SI（mol/s、K、L），面板再换算 mol/tick；单测断言 |
| 可逆反应数据双计 | 用两个 `ReactionSpec` 明确正/逆向，避免同一反应同时出现在正向与逆向列表 |
| 自适应步长性能抖动 | 统计 `lastH/rejected`，必要时提高 `MAX_H` 下限；性能测试守护 |
| 包体增大 | 12 种物质 + 4 副反应上限；签名节流；无变化不发 |
| 删除命令破坏脚本 | 明确 breaking；保留 `/chemistry audit` 等只读诊断命令 |
| 旧反应迁移参数不准 | 只迁 8 条样板，JUnit 曲线与质量/能量守恒把关；其余仍 legacy |
| 多反应网络与 legacy 竞争 | ODE 网络优先、legacy 跳过并标注；后续逐条迁移 |

---

## 7. 需要你确认的三件事

1. **可逆酯化**：P1 用“正/逆两条 `ReactionSpec`”（推荐，改动小、内核不变）还是等 P2 内核原生 `Keq(T)`？
2. **漏斗 GUI**：放在 `ReactorScreen` 内嵌区块（推荐，一次右键完成；带漏斗附件时显示滑块）还是单独 `DosingScreen`？
3. **样板反应名单**：上表 8 条是否 OK？重复 id（`hydrogen_peroxide_decomposition`、`barium_sulfate_precipitation`）建议保留 `round13/round14` 版本并删除另一份——是否同意？
