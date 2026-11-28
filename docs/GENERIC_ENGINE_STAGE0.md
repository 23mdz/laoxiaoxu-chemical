# 通用反应状态机与多反应物接入清单（阶段 0 / 只读调研）

> 版本基线：`chemical-1.26.0`（Forge 1.20.1-47.4.28，Java 17）。
> 本文是**方案文档**，不含代码改动。所有结论均来自当前仓库源码与数据（行号为当前工作区）。
> 目标：把引擎从“一次性反应 + 固定克数”升级为“N 元反应物 + 通用状态机 + 可持久化”，并用乌洛托品做垂直切片验证。

---

## 0. 结论摘要

| 问题 | 结论 |
| --- | --- |
| `inputs` 支持 N>2？ | **形状上支持**（`List<Amount>` 任意长度；现有 125 条反应中 99 条 2 元、1 条 3 元、18 条 1 元、7 条 0 元），但**语义上不支持摩尔比**：引擎只做“每种至少 `grams` 克”（`hasInput`），执行时每种各消耗 `grams × conversion`，没有极限试剂、没有过量、没有按反应进度（extent）推进。**必须改**为 extent 模型。 |
| `steps` 是否持久化？ | **否**。`progress / stepIndex / activeReaction` 全是内存字段（`ReactionEngine` 55–70 行），`VesselBlockEntity` 只存容器/器材/灯/附件（`saveAdditional` 565–575 行）；区块卸载或重进世界后串联反应从第 0 步重来。**必须改**（你已裁定）。 |
| 状态机字段已有？ | 已有：`min/max_temperature`（匹配门槛）、`requires_heat/stir/sealed`、`duration_ticks`、`exotherm`/`enthalpy_kj_per_mol`（一次性 ΔT）、`kinetics`（k0/Ea/reversible/keq/catalyst_factor/stir_factor/orders/catalyst_loss）、`selectivity`+`side_products`、`steps`、`ph_range`/`pressure_range_kpa`、分解规则表。**缺少**：`thermal_window`、`time_behavior`、`over_reaction`、`side_reactions`、`conversion_curve`、`excess_reactant_behavior`、每步焓/选择性、状态持久化。 |
| 冷却水网络 + 功率加热距离？ | 管道/节点侧已有“可搬运流体 + 泵流量预算”的骨架（管道为节点、泵按 RPM 定量），但**没有热量模型**：温度仍是“向目标温度按 5%/tick 指数收敛”，没有功率、没有热容动态、没有冷却水吸热；冷凝器只是给收敛速率加 2%×效率的“假冷却”。附件（冷凝管/温度计/滴加漏斗）**不是网络节点、没有流体端口**。到“搭冷却水管控温”还差：连续热平衡模型、可放置的换热器/冷却夹套节点、冷却液回路与流量、温度探头读数/红石、滴加速率与局部过热。 |
| 数据现状 | 125 条反应中 `steps/orders/selectivity/side_products/thermal_window/...` 全部 **0 条**使用（`kinetics` 1 条、`enthalpy` 3 条、`exotherm` 9 条）。乌洛托品**物质不存在**，甲醛、氨存在（均为气体）。 |

---

## 1. 现有引擎事实（接入前必须知道的边界）

### 1.1 反应定义（`reaction/Reaction.java`）

- record 字段：`id, nameEn, nameZh, op, inputs, catalysts, vesselFlags, minTemperature, maxTemperature, requiresHeat, requiresStir, requiresSealed, durationTicks, exotherm, enthalpyKj, kinetics, conditions, selectivity, sideProducts, outputs, steps`（36–58 行）。
- `Amount(id, grams, purity, maxPurity, route)`（118 行）——**只有克数，没有摩尔数/比例字段**。
- `Step(inputs, outputs, durationTicks)`（107–109 行）——每步也不带焓/选择性。
- `Kinetics(order, k0, eaKj, reversible, keq, catalystFactor, stirFactor, orders, catalystLoss)`（75–77 行）。
- `Condition(minPh, maxPh, minPressureKpa, maxPressureKpa)`（98 行）。

### 1.2 匹配与执行（`reaction/ReactionEngine.java`）

- **一次只跑一个反应**：`findMatching()` 按优先级返回第一个满足条件的反应（`ReactionRegistry` 50–58 行：输入+催化剂数量降序、`min_temperature` 降序、`max_temperature` 升序、id）。
- 匹配门槛：`min/max_temperature`、`requires_heat/stir/sealed`、pH/压力窗口、钝化、各 op 的特判分支（`findMatching` 774–855 行）、`hasInput()` 对每种输入做“≥ grams（0.1% 容差）+ 纯度窗口”检查。
- 执行（`execute` 268 行起）：`conversion = conversionFraction(reaction)`（可逆时为 `Keq/(Keq+1)`，否则 1）；每种输入消耗 `grams × conversion`；主产物按 `conversion × selectivity` 放大，副产物按 `conversion × (1-selectivity)`；催化剂按 `catalystLoss` 消耗；最后用 `EnergyBalance.temperatureDelta(...) × conversion` **一次性**改温度。
- 串联（145–160 行）：`stepIndex` 只消耗当前步输入、产出当前步输出；`progress` 到 `step.durationTicks` 推进下一步；**状态不落盘**。
- 采样缓存：`refreshMatch` 在内容脏、温度变化 ≥3°C、每 60 tick 时重新匹配（195 行左右）。

### 1.3 动力学（`reaction/KineticSolver.java`）

- `durationTicks = clamp(20 / rate, 10, 12000)`，`rate = k0·exp(-Ea/R·(1/T-1/298))`，再乘催化剂/搅拌/浓度因子；浓度因子 `Π(c_i^order_i)`，`c_i` 为 mol/L（28–80 行）。
- 可逆转化率 `conversionFraction` 只有 `Keq/(Keq+1)`，**与计量系数无关**（82–89 行）。

### 1.4 温度与能量（`blockentity/VesselBlockEntity.java`、`chemistry/EnergyBalance.java`）

- 温度不是能量平衡，而是**向 `heatTarget` 指数收敛**：`next = temp + (target-temp) × coolingRate()`，`coolingRate` 基础 0.05，每个 `CONDENSES` 附件加 `0.02 × 效率`，上限 0.2（356–383 行）。
- `heatTarget`：下方机器 `MachineSettingsBlockEntity.targetTemperature`（20–400°C，默认 250）> 酒精灯 250°C > 室温 20°C（385–419 行）。
- 反应焓只在**反应完成瞬间**由 `EnergyBalance.temperatureDelta` 转成一次性 ΔT；`heatCapacity` 只在这里被调用（`EnergyBalance` 20–60 行）。
- 相邻容器热传导已存在（每 5 tick，热容加权平均，10%/次，273–298 行）。
- 机器只有“目标温度 + RPM”，**没有功率字段**（`MachineSettingsBlockEntity` 24–42 行）。

### 1.5 管道 / 节点 / 附件

- 管道是节点：`PipeBlockEntity`（250 mL 缓冲，NBT `buffer`），端口为六面连接臂、`TUBE/OPEN`；容器端口也是 `TUBE`（`VesselBlockEntity.getPorts`），所以容器可直接接入管网。
- 网络 tick：`ApparatusNetwork.flow` 先算边流量（管道↔管道液体均衡；泵→管道按 `50 mL/tick × RPM/300`（上限 400）；管道→容器仅当容器液体更少；任意边气体均衡），再 tick 节点（`ApparatusNetwork` 流量常数 50 mL / 2 g）。
- 流体传输只搬质量：`FluidTransport` 没有任何温度混合/热传递；每个管道缓冲有独立温度，但流量搬运不改变它。
- 蒸馏：`DistillationNode` 每 10 tick 搬 ≤2 g，冷凝效率来自附件；无冷却水、无温差换热。
- 附件（`thermometer`、`liebig_condenser`、`drop_funnel` 等）只是 `attachments` 字符串列表，**没有端口、不是节点**；`thermometer` 的 `MEASURES` flag 在 Java 代码中**完全没有使用**。
- 仪器数据现状：`thermometer`(MEASURES/ATTACH)、`liebig_condenser`(CONDENSES/ATTACH, eff 0.95)、`fractionating_column`(DISTILLS/FRACTIONATES/ATTACH)、`drop_funnel`(SEPARATES/ATTACH, cap 100)、`buchner_funnel`(FILTERS/ATTACH)、`filter_flask`(FILTERS/SEALED/PLACEABLE, 250 mL)、四种分液漏斗(SEPARATES/PLACEABLE, 250 mL)。
- 结晶：已有 `dissolve / cool_crystallize / recrystallize / filter` 四个 op + 溶解度表；`evaporate_water`（EVAPORATES，80°C，300 tick）与 `dry_contents`（DRIES，20°C，200 tick）是“无产物”的伪反应（审计白名单），可做浓缩。

### 1.6 现存硬编码（与“拒绝特判”冲突，需一并清理）

- 引擎里对 **op** 的特判分支：`findMatching` 774–855 行（filter/extract/distill/recrystallize/refine/dissolve/cool_crystallize）。
- 引擎里对 **物质** 的硬编码：`"water"` 作为溶剂/水置换/归一化（309、318、340、368、382、412、437、486、489、508–509、560、563、569、727–731 行）；`"copper"` 电解精炼（396–399、822–827 行）。
- 容器/化学工具里：`PhCalculator`、`SolventSystem`、`DilutionSafety` 用 `"water"` 判定水相；酒精灯烧 `"ethanol"`（Vessel 164、460 行）。
- 这些不影响阶段 0 结论，但新状态机不应继续复制这种写法；计划见 §4（P0/P1）。

---

## 2. 问题 1：N 元反应物与摩尔比

### 2.1 现状能不能算摩尔比？

**不能，虽然“形状”上支持。** 具体：

1. `inputs` 是列表，长度任意；`aqua_regia_gold` 有 3 种输入（125 条中唯一 3 元）。
2. 匹配只检查“每种输入质量 ≥ JSON 里的 `grams`（0.1% 容差）”，不比较彼此比例。
3. 执行不是“按反应进度推进”，而是“每样各消耗 `grams × conversion`”。这意味着：
   - 若实际投料比例与 JSON 不同，多出来的那种**不会**被正确保留（它只按 `grams` 扣，不按极限试剂扣）；
   - `conversion` 是全局标量，和“哪一种是极限试剂”无关；
   - 不存在“过量惩罚/过量副产物”的语义；
   - `hasInput` 保证每样都够一份，所以不会负质量，但会**在非化学计量投料下多扣或少扣**（多扣：比如 2 元反应中 A 实际只有 1.2 份、B 有 5 份时，`hasInput` 要求 A≥1 份、B≥1 份，执行扣 A 1 份、B 1 份——B 过量部分留在容器里，这是对的；但若 conversion<1，扣 A/B 各 conversion 份，仍按 1:1 扣，与真实平衡/极限试剂比例无关）。
4. 审计（`tools/audit_data.py`）只用 `grams / molar_mass` 算原子守恒，**不检查摩尔比**，也不检查“输入摩尔比是否与输出计量一致”。
5. `steps` 的每一步同样是克数语义，且没有持久化。

### 2.2 改造方案：`Stoich` + extent（反应进度）模型

**不改变 JSON 的 `inputs/outputs` 克数格式**（兼容 125 条旧数据与审计），在加载时派生化学计量，执行时按 extent：

1. 加载时（`ReactionRegistry.parse`）为每条反应（含每个 `Step`）计算：
   - `moles_i = grams_i / M_i`（`M_i` 用 `Substance.molarMass`，已有）；
   - `ratio_i = moles_i / min(moles)`，`limitingIndex`；
   - `batchExtentMol = min(moles)`：一份“反应式”对应的摩尔进度。
2. 执行时：
   - `availableMoles_i = container.getMass(i) / M_i`；
   - `maxExtent = min_i(availableMoles_i / ratio_i)`（极限试剂，含过量输入时自动受限）；
   - `extent = maxExtent × conversionFactor`（`conversionFactor` 来自 kinetics/曲线/状态机）；
   - 每种输入扣 `extent × ratio_i × M_i`；
   - 每种输出加 `extent × outRatio_j × M_j`（`outRatio_j = outMoles_j / batchExtentMol`，等价于 `grams_j × extent / batchExtentMol`）；
   - 副产物同理。
   - **旧行为兼容**：当投料恰好等于 JSON 计量比且 `conversion=1` 时，`extent = batchExtentMol`，扣/加与旧逻辑完全相同；只有非计量投料、部分转化、过量时才不同（这正是要修的部分）。
3. 匹配：`hasInput` 从“质量 ≥ grams”改为“摩尔 ≥ 一份”（等价）；额外可配置每输入 `min_purity/max_purity`（已有）。
4. 优先级：当前“输入+催化剂数量多者优先”对 N 元体系会误伤（3 元反应永远压过 2 元）。计划给 `Reaction.priority`（JSON `priority`，默认 0）并改为 **priority 降序 → 输入数降序 → min_temperature 降序 → max_temperature 升序 → id**；旧数据 priority=0，行为与现在等价（输入数仍优先），但数据作者可用 priority 覆盖竞争。
5. 审计增强（P1）：`audit_data.py` 增加“输入摩尔比 vs 输出摩尔比”的检查（对 `steps` 逐步检查），并提示 `ratio` 非整数比的可疑数据；仍保留原子守恒为硬错误。
6. `steps`：每步同样按 extent 执行；每步可带 `enthalpy_kj_per_mol`（缺省继承反应级或 0），并持久化步骤进度（见 §3.3）。

> 结论：**`inputs`/`steps` 的克数格式可以保留；引擎必须新增 extent 层**。这是 N 元反应、极限试剂、过量、部分转化、串联、状态机（under/over）共同的底座。

---

## 3. 问题 2：状态机接入与串联持久化

### 3.1 字段对照（已有 / 新增）

| 需求字段 | 现状 | 计划 |
| --- | --- | --- |
| `thermal_window {optimal_min, optimal_max, safe_min, safe_max}` | 只有全局 `min/max_temperature` 硬门槛 | 新增 record；匹配用 `safe_min/safe_max`（缺省回退 min/max）；`kinetics` 速率乘窗口因子（optimal 内 1.0，optimal→safe 线性降到 `edge_factor`，默认 0.25）；`> safe_max` 触发 `over_reaction` 接管；`< safe_min` 不反应或只走 under |
| `time_behavior {under_reaction_ticks, optimal_ticks, over_reaction_ticks}` | 只有 `duration_ticks` / kinetics 时长 | 新增；引擎记 `elapsed`；under 前不产主产物；`elapsed > optimal_ticks` 进入 over 窗口；`over_reaction_ticks` 是 over 窗口长度（或“开始 over 的时刻”，见 §3.2 语义） |
| `over_reaction {outputs, selectivity_loss, side_products}` | 无 | 新增；over 窗口内按 extent 消耗剩余反应物，主产物收率乘 `(1-selectivity_loss)`，产出 over outputs + side_products；面板显示“过度反应” |
| `side_reactions [{trigger, substance, threshold, outputs, priority}]` | 无（只有 selectivity/side_products 静态副产物） | 新增；每 tick 评估触发器，命中则作为**候选反应**参与调度（见 §3.2） |
| `conversion_curve {incomplete_below_ticks, full_at_ticks}` | 只有 Keq 常数转化率 | 新增；用于“时间决定转化率”的反应（无 kinetics 时）；线性插值，`< incomplete` 为 0，`≥ full_at` 为 1 |
| `excess_reactant_behavior {substance, max_molar_ratio, over_excess_side_products}` | 无 | 新增；每次执行前算该物质与极限试剂的摩尔比，超过 `max_molar_ratio` 时按比例产出过量副产物（可同时降低主速率，字段 `main_rate_factor` 默认 0.5） |
| 每步焓/选择性 | `Step` 只有 inputs/outputs/duration | 新增可选字段，缺省继承反应级 |
| 持久化 | 无 | 新增 `ReactionEngine.save/load` + NBT `engine`，见 §3.3 |

已有可复用：`min/max_temperature`、`requires_*`、`exotherm`/`enthalpy_kj_per_mol`、`kinetics`（含 `orders`/`catalyst_loss`）、`selectivity`/`side_products`、`steps`、`conditions`、分解规则表（可作为 `thermal_window.safe_max` 的“分解接管”实现之一）。

### 3.2 语义与优先级（避免歧义）

建议按以下**确定性顺序**实现，写进 SCHEMA 与文档：

1. **匹配层**：按 `priority` 排序，依次检查 safe 温度窗口、`requires_*`、pH/压力、各输入是否够一份（extent ≥ 0）。命中即成为“候选主反应”。
2. **触发层（side/over）**：对候选主反应，计算当前 `elapsed`、温度位置、过量比例；若 `elapsed > optimal_ticks` 或 `T > safe_max`，激活 `over_reaction`（伪反应，消耗主反应剩余反应物，产出 over 产物）；若任一条 `side_reactions` 触发器命中，按 `priority` 取最高者，作为当前“接管反应”。
3. **结算层**：每 tick 只结算**一个**“当前反应”（主/over/side 三选一），用 extent 模型推进 `dt` 对应的进度；这样保持“一次一个反应”的既有性能模型，也避免同 tick 多反应相互踩质量。
4. **完成/切换**：当前反应完成（extent 到 0 或达到该反应时长）后，回到第 1 步重新匹配；`over_reaction` 完成或反应物耗尽后结束。
5. **诊断**：引擎暴露 `getPhase()`（under/optimal/over/side）、`getWindowState()`（cold/optimal/hot）、`getConversion()`、`getOverByproducts()`、`getSideTrigger()`，面板显示“温度偏低/在窗口内/超温→油状聚合物”“过度缩合”等。

> 选择“一次一个反应”而不是“同 tick 多反应并存”，是为了守住 20 网络/100 节点 <2 ms 的预算（引擎每 tick 每容器只做一次匹配/结算），同时满足“可见因果链”。真正的多反应并行（extent 向量）放 P2。

### 3.3 串联持久化（你已裁定必须做）

现状（事实）：

- `ReactionEngine` 的 `progress / totalDuration / stepIndex / lastReactionId / matched / over*` 都是实例字段，**没有序列化**。
- `VesselBlockEntity.saveAdditional` 只存 `container / apparatus / lampLit / attachments`；`getUpdateTag` 额外发 `reactionProgress / activeReaction` 给客户端（565–590 行）。
- 因此区块卸载/重进/服务器重启：容器和温度在，**反应从第 0 步/0% 重来**；串联反应会重复消耗第一步原料。

方案：

1. `ReactionEngine.save(CompoundTag)` / `load(CompoundTag)`：
   ```json
   engine: {
     "data_version": 1,
     "reaction": "urotropine_synthesis",
     "step": 1,
     "progress": 840,
     "elapsed": 1200,
     "phase": "over",
     "side": "",
     "extent_mol": 0.42
   }
   ```
   - `data_version` 用于迁移；缺字段 → 从 0 开始（旧存档兼容）。
   - `matched` 缓存不存，加载后重算。
2. `VesselBlockEntity.saveAdditional` 写入 `engine`；`load` 时恢复（服务器侧）；`getUpdateTag` 只带客户端需要的 `reactionProgress / activeReaction / phase / windowState`（不把 server-only 的 extent 发给客户端，控制包量）。
3. 客户端 `load` 忽略 `engine`（`level.isClientSide` 守卫），避免客户端覆盖。
4. 区块卸载后**暂停**（与原版方块实体语义一致：未加载区块不 tick）；重进后从存档的 `progress/step/elapsed` 继续，并可用 `level.getGameTime()` 计算“离线期间不推进”。
5. 版本/内容变更：若 `reaction` 已不存在（内容包删除）或 `step` 超出新定义步数 → 清空 engine 状态、保留容器内容（与缺失内容策略一致）。
6. 测试：保存 NBT → 新建 BE 加载 → 断言 step/progress/phase 一致并继续推进；断言旧存档（无 engine）从 0 开始；断言步骤状态不再重来（这正是你要求修的回归点）。

---

## 4. 问题 3：距“冷却水网络 + 功率加热”还有多远

### 4.1 现状与差距

| 需求 | 现状 | 差距 |
| --- | --- | --- |
| 功率加热 | 机器设置 **目标温度**（20–400°C），容器按 5%/tick 指数逼近 | 无功率、无热容、无稳态热平衡；`MachineSettingsBlockEntity` 没有功率字段/UI |
| 冷却水网络 | 冷凝器附件只把收敛速率 +2%×效率；管道搬质量但**不搬热**；泵按 RPM 推体积；容器/管道缓冲各有温度但互不混合 | 没有冷却液回路、没有换热节点、没有流量-吸热关系、没有水箱/排水 |
| 温度计探头 | `thermometer` 只是附件形状 + `MEASURES` flag（**Java 未使用**）；无读数、无红石 | 需要探头方块/读数 + 面板 + 红石输出 |
| 滴加漏斗 | `drop_funnel`/`pressure_equalizing_funnel` 只是附件（cap 100），无加料速率逻辑 | 需要逐 tick 加料、局部过热/浓度峰、与过量行为联动 |
| 结晶纯化 | 有 `dissolve/cool_crystallize/recrystallize/filter` + 溶解度 + `evaporate_water/dry_contents` 伪反应；有布氏漏斗/抽滤瓶 | 缺“浓缩→冷却结晶→抽滤”的连续状态机与产率/纯度数据；冷却速率对晶体的影响未建模 |
| 可见因果链 | 面板显示温度/压力/pH/进度/内容/警告；引擎只有 `activeReaction/progress` | 缺窗口状态（偏低/窗口内/超温）、转化率、过度副产物、触发原因、热量收支 |

### 4.2 建议的技术路径

1. **连续热模型（P0 核心）**：新 `chemistry/ThermalModel`：
   - `C dT/dt = P_heater − P_coolant − k_loss (T − T_env) − P_endotherm`；
   - `C = EnergyBalance.heatCapacity(container)`（已有，J/K）；
   - `P_heater`：机器/加热套的 `power_watts`（新字段，缺省时回退旧“目标温度收敛”，保证 125 条旧内容行为不变）；
   - `P_coolant`：冷却夹套/换热器节点按 `ΔT` 和流量算 `Q = m_dot·cp·(T_out−T_in)`，受 `UA` 与 `T−T_coolant_in` 限制；
   - `k_loss`：环境散热系数（数据/默认）；反应焓在**每 tick 按 extent 增量**计入（替换“完成瞬间一次性 ΔT”，但保留 `exotherm` 作为兼容模式的瞬间变化）。
   - 旧模式保留：无 `power_watts` 且无冷却回路时，继续用现有 `updateTemperature`（零回归）。
2. **冷却水回路（P0/P1）**：
   - 新可放置方块 `cooling_jacket`（或 `heat_exchanger`）：`TUBE` 进/出水口（与现有管网 mated），`SimpleChemicalContainer` 冷却液缓冲 + `HeatExchangerNode`（实现 `NetworkNode`，`flowContainer` 暴露冷却液；`onNetworkTick` 算换热量并写入相邻容器的温度）；
   - 冷却液：水（已有，`ThermoRegistry` 有 4.18 J/g/K）；流量 = 泵预算（已有 `50 mL/tick × RPM/300`）；流量 0 → 不冷却；水可回到水箱/排出；
   - 换热器与容器的耦合：相邻（六面之一）或“容器放在夹套里”用相邻判定；面板显示 coolant 流量/进出口温度/换热量；
   - 冷凝器：短期让 `CONDENSES` 附件继续做“蒸馏回收率”，冷却水改造 P1（把冷凝器改为可放置、带冷却液端口，或给附件增加“冷却回路端口”的旁路方块）。
3. **温度计探头（P1）**：新方块 `thermometer_probe`（或让附件在相邻方块上读温度）+ `getAnalogOutputSignal`（0–15 映射 0–400°C）+ 面板；`MEASURES` flag 从装饰变成真实读数。
4. **滴加漏斗（P1）**：给 `drop_funnel` 附件加 `dose_ml_per_tick`（JSON/UI），`VesselBlockEntity` 每 tick 从漏斗库存向容器加料；加料速率 × 局部混合系数产生“局部温度峰”用于 `excess_reactant_behavior` 的触发；过快 → 局部过热 → over/side。
5. **结晶纯化（P1/P2）**：新增 `concentrate`（蒸发浓缩，可由 `EVAPORATES` 伪反应扩展为带速率/终点）→ 冷却结晶（已有 `cool_crystallize`，加冷却速率/晶种）→ `filter` 抽滤（已有布氏漏斗 + 抽滤瓶）；数据字段：`crystal_growth_rate`、`cooling_rate_dependence`、`purity_gain`。

### 4.3 距离判断（可执行粒度）

- **已有可复用**：热容/焓换算、溶解度/结晶 op、管道节点/泵流量、附件 flag、面板温度与警告、能量守恒测试框架。
- **必须新建**：ThermalModel（功率/散热/冷却）、可放置换热器节点与冷却液回路、热电偶/红石、滴加速率、浓缩/结晶状态机、状态机持久化。
- **不需要推翻**：管道“节点 + 边流量”模型、`NetworkScheduler` 休眠/缓存、质量守恒容器、JSON 内容体系。
- 工作量比例（估算）：引擎状态机与 extent ~40%，热模型 + 冷却回路 ~30%，仪器（探头/滴加）+ 结晶 ~15%，数据（乌洛托品切片 + 新物质）~10%，测试/文档 ~5%。

---

## 5. 问题 4：改造计划（P0/P1/P2）

### P0（本轮必须，先让“通用状态机 + N 元 + 持久化 + 乌洛托品”跑通）

1. **数据模型与解析**
   - `Reaction`：新增 `thermalWindow, timeBehavior, overReaction, sideReactions, conversionCurve, excessBehavior, priority`；`Step` 增加 `enthalpyKj`/`selectivity`（可空）；新增 `Stoich`（moles/ratio/limiting/batchExtent）派生对象。
   - `ReactionRegistry`：解析上述字段（全部有默认值）、`priority` 排序、`Stoich` 计算；容错（缺字段/非法值 → 默认 + 日志）。
   - `SCHEMA.md` / `audit_data.py`：字段与摩尔比检查。
2. **引擎**
   - extent 执行层（`execute`/`executeStep` 改为 extent）；`conversion_curve` + `time_behavior` + `thermal_window` 速率因子；`over_reaction` 与 `side_reactions` 的最小调度器；`excess_reactant_behavior`。
   - 诊断访问器 + 面板/命令显示（窗口状态、转化率、over/side 原因、过量比例）。
   - `ReactionEngine.save/load` + `VesselBlockEntity` NBT + 客户端守卫；测试“重启不重来”。
3. **热模型（第一步）**
   - `ThermalModel`：环境散热 + 加热功率（机器 `power_watts`，缺省回退目标温度模式）+ 反应焓按 extent 计入；`condenser` 旧冷却逻辑保留为回退。
   - 机器设置 UI/命令加 `power_watts`（默认 0 = 旧模式）。
4. **冷却水（最小闭环）**
   - `cooling_jacket`（或 `heat_exchanger`）可放置方块 + `HeatExchangerNode`；冷却液端口走现有管网；泵 RPM → 流量 → 吸热；测试“流量 0 不冷却、流量大压低温度”。
5. **数据切片（乌洛托品）**
   - 新物质：`urotropine`（固，M 140.19）、`ammonium_hydroxide`（液，M 35.05）、`hexamine_oligomer`（油状/低聚物，用于超温副产物）。
   - 反应 `urotropine_synthesis`：`6 HCHO + 4 NH4OH → C6H12N4 + 10 H2O`（甲醛 180.2 g + 氢氧化铵 140.2 g → 乌洛托品 140.2 g + 水 180.2 g，需审计原子守恒），`enthalpy_kj_per_mol = -745`，`thermal_window {optimal 60–65, safe 50–70}`，`time_behavior`（under 慢、optimal、over 过度缩合），`over_reaction`（油状低聚物 + 选择性损失），`side_reactions`（>70°C 油状聚合物、过量甲醛 → 低聚物），`conversion_curve`。
   - 验证脚本/自测：同装置只改“冷却水流量/加热功率/反应时间”，产物分布不同；60–65°C 收率最高；>70°C 油状；<50°C 转化低；超时过度缩合；重启后步骤续跑。
6. **测试与文档**
   - 自测：N 元极限试剂、extent 质量守恒、窗口速率、over、side、过量、持久化、冷却水、乌洛托品四种工况。
   - 文档：SCHEMA/IMPLEMENTATION/TESTING 更新；给出进游戏验证步骤。

### P1（状态机稳定后）

- `excess_reactant_behavior` 完整化 + `catalyst_selectivity`；
- 滴加漏斗（速率/局部过热）、温度计探头（读数 + 红石）、冷凝器冷却水回路完整化（可放置冷凝器/换热器）；
- 浓缩→冷却结晶→抽滤状态机与纯度/晶型数据；`concentrate` op；
- 反应竞争：`side_reactions` 多触发时的优先级/共存策略调优；`reactionsProducing/Consuming` 与 UI/JEI 联动；
- 移除引擎硬编码：op 匹配统一进 `OperationRegistry`（带 `match()` 谓词）、`"water"` 抽象为 `SolventSystem`/`solvent` 数据、`"copper"` 精炼改为数据 `targets`、酒精灯燃料改为数据 `fuel`。

### P2（长期）

- 多反应同时进行的 extent 向量求解（同 tick 多反应，ODE/半隐式）；可逆反应按计量系数的通用平衡求解（替代 `Keq/(Keq+1)` 的 1:1 限制）；
- 相分离（两层液体）、压力-温度-体积耦合、气体在液体中的溶解平衡；
- 管道内热输运（流动携带温度）、换热器 UA/结垢；
- Create 联动真实转速（取代映射）、JEI 槽位联动；
- 性能优化（节点休眠/缓存、状态机增量）。

---

## 6. 风险与不变量

| 风险 | 说明 | 对策 |
| --- | --- | --- |
| 质量守恒 | extent 模型改变扣料比例，旧测试/旧数据可能“质量对不上” | 保留审计原子守恒；extent 只按极限试剂扣；加“总质量前后差 <1e-6”的自测 |
| 旧内容回归 | 125 条反应、9 条 exotherm、3 条 enthalpy、1 条 kinetics | 无新字段 → 旧路径；`power_watts` 缺省 → 旧温度模式；先跑全量 314 项检查 |
| 性能预算 | 每 tick 状态机 + 换热计算 | 保持“一次一个反应”、缓存匹配、只在脏/温度变化/60 tick 重算；换热按 10 tick 或网络 tick |
| 持久化兼容 | 旧存档无 `engine` | 缺字段从 0 开始；`data_version` 迁移；客户端不覆盖 |
| 数据作者误配 | 新字段组合出负数/除零 | 解析期默认值 + 校验（safe_min<safe_max、over 产物合法、molar_mass>0）；`/chemistry audit content` 报告 |
| 网络/附件模型 | 冷却水需要“附件端口”或新方块 | P0 用可放置换热器（TUBE 端口）而不是改附件；冷凝器冷却水 P1 |

---

## 7. 需要你拍板的三件事

1. **冷却水载体的第一位实现**：我建议 **可放置 `cooling_jacket`（六面 TUBE 端口，接现有管网）**，容器相邻即换热；冷凝器继续用“冷凝效率”直到 P1。是否接受？（备选：直接做“可放置冷凝器 + 冷却液端口”，工作量更大。）
2. **过热/超时副产物的“油状聚合物”**：需要新增一个通用占位物质 `hexamine_oligomer`（液体、低价值、可丢弃），还是复用现有“tar/树脂”类物质？建议新增，命名可由数据包覆盖。
3. **`time_behavior` 语义**：`optimal_ticks` 我按“进入 over 窗口的耗时”实现（`over_reaction_ticks` 为 over 窗口长度）；`under_reaction_ticks` 为“最短诱导期”。是否按此语义？

---

## 附：乌洛托品切片的数据草案（供审阅，未落盘）

```json
{
  "id": "urotropine_synthesis",
  "inputs": [
    {"id": "formaldehyde", "grams": 180.2, "min_purity": 0.3},
    {"id": "ammonium_hydroxide", "grams": 140.2, "min_purity": 0.2}
  ],
  "outputs": [
    {"id": "urotropine", "grams": 140.2, "purity": 0.99},
    {"id": "water", "grams": 180.2}
  ],
  "vessel_flags": ["REACTOR"],
  "kinetics": {"order": 2, "rate_constant_per_s": 0.02, "activation_energy_kj_per_mol": 80,
               "orders": {"formaldehyde": 1, "ammonium_hydroxide": 1}},
  "enthalpy_kj_per_mol": -745.0,
  "thermal_window": {"optimal_min": 60, "optimal_max": 65, "safe_min": 50, "safe_max": 70},
  "time_behavior": {"under_reaction_ticks": 200, "optimal_ticks": 2400, "over_reaction_ticks": 1200},
  "conversion_curve": {"incomplete_below_ticks": 200, "full_at_ticks": 2400},
  "over_reaction": {
    "outputs": [{"id": "hexamine_oligomer", "grams": 60.0}],
    "selectivity_loss": 0.6,
    "side_products": [{"id": "water", "grams": 12.0}]
  },
  "side_reactions": [
    {"trigger": "temperature_above", "threshold": 70, "outputs": [{"id": "hexamine_oligomer", "grams": 40.0}], "priority": 10},
    {"trigger": "excess", "substance": "formaldehyde", "threshold": 1.2, "outputs": [{"id": "hexamine_oligomer", "grams": 20.0}], "priority": 5}
  ],
  "excess_reactant_behavior": {"substance": "formaldehyde", "max_molar_ratio": 1.05,
                               "over_excess_side_products": [{"id": "hexamine_oligomer", "grams": 10.0}]},
  "min_temperature": 50, "max_temperature": 70, "duration_ticks": 2400
}
```

> 注意：上表克数已按 `6 CH2O + 4 NH4OH → C6H12N4 + 10 H2O` 配平（甲醛 6×30.03=180.18、NH4OH 4×35.05=140.2、乌洛托品 140.19、水 10×18.02=180.2），落盘前需跑 `tools/audit_data.py` 核对原子守恒与摩尔比；`hexamine_oligomer` 为新增占位物质，需在 `substances` 中定义（固/液、无毒或低毒、可焚烧/丢弃）。

---

**停机等待确认。** 确认后我按 P0 先落地：extent + 状态机 + 持久化 + ThermalModel + `cooling_jacket` + 乌洛托品数据与测试，再进入 P1。
