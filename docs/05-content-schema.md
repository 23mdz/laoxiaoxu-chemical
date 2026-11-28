# 05 数据格式（JSON）

[文档库首页](README.md) · 上一章：[04 装置与管网](04-apparatus-network.md) · 下一章：[06 玩法与仪器](06-gameplay-and-instruments.md)

> 适用版本：`chemical-1.30.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-11-28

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
