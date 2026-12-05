# 05 数据格式（JSON）

[文档库首页](README.md) · 上一章：[04 装置与管网](04-apparatus-network.md) · 下一章：[06 玩法与仪器](06-gameplay-and-instruments.md)

> 适用版本：`chemical-1.36.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-05

## 5.1 目录布局

```
src/main/resources/data/chemical/
  substances/*.json        物质（数组或 {"substances":[...]}）
  properties/*.json        P3 tier-1 热力学（index.json + 每物种 Cp/Antoine/汽化焓/生成焓）
  properties/binary/*.json P3.5 二元 NRTL/ideal 数据（index + 4 pair）
  properties/solubility/*.json P3.5 溶解度数据（index + NaCl/KNO3/蔗糖）
  reactions/*.json         反应（{"reactions":[...]}）
  acidity/ thermo/ safety/ azeotropes/ passivation/ indicators/ rules/
                           规则表；rules/ 内为 decomposition.json 与 solubility_rules.json
assets/chemical/apparatus/builtin.json   器材定义（99 件）
config/chemical/**       用户覆盖（物质/反应/规则/器材）与 content_pack.json
```

默认内容也是内容包：可被 `content_pack.json` 删除/覆盖，也可被其他模组的 jar 内 `data/chemical/**` 替换。
**注意**：世界存档的 `datapacks/` 不会被扫描；用户改内容请改 `config/chemical/**` 或另装内容包模组。

## 5.2 物质（substance）

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `id` | string | 唯一 id |
| `formula` | string | 化学式（审计用） |
| `name_en` / `name_zh` | string | 显示名 |
| `state` | string | `solid` / `liquid` / `gas`（`gas` 让该物种在 ODE 里走分压活度） |
| `color` | string `#RRGGBB` | 渲染色 |
| `density` | double | g/mL（气体可给很小值；`<= 0` 会被修正为 1.0） |
| `molar_mass` | double | g/mol（可省略，由 `formula` 推算；无有效值时整条物质被记录并跳过） |
| `melting_c` / `boiling_c` | double | °C |
| `flags` | string[] | `toxic/flammable/corrosive/base/solvent/...` |
| `functional_groups` | string[] | **P3 可选**：官能团标签（如 `hydroxyl/ester/aromatic/carboxyl`）；缺省为空，旧文件不变 |
| `structure` | object | **P3 可选**：`atoms:[{element,formal_charge}]` + `bonds:[{first,second,order}]`；用于图/电荷校验，不进入每 tick 热路径 |
| `properties` | object[] | **P3 可选**：`{name,value,unit,source,confidence,temperature_min_k,temperature_max_k,estimate}`；缺省条目仍加载 |

示例：

```json
{"id": "urotropine", "formula": "C6H12N4", "name_en": "Urotropine", "name_zh": "乌洛托品",
 "state": "solid", "color": "#EDEDE6", "density": 1.33, "molar_mass": 140.19,
 "melting_c": 280, "boiling_c": 280, "flags": ["flammable"]}
```

内置数据里 `functional_groups` 写在 14 种物质上，`structure`/`properties` 各 8 种（water、acetic_acid、
ethanol、benzene、acetone、methane、ethyl_acetate、phenol）；旧物质文件不带这些字段也能完整加载，
未知物质仍走 `getOrFallback`。`chemistry.DataSpeciesCatalog` 把它们映射成 P3 `SpeciesDescriptor`。

## 5.3 反应（reaction）

**P2 起化学路径只有 ODE**：`op` 缺省/`"none"` 的条目必须声明 `kinetics.solver = "ode"`，
否则注册表拒绝并打错误日志（旧的一次性结算引擎已删除）。`op != "none"` 的 7 条单元操作不需要 kinetics。

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `id` / `name_en` / `name_zh` | — | 标识与显示 |
| `op` | `none` | `none` = ODE 化学；`distill/filter/extract/refine/recrystallize/dissolve/cool_crystallize` = 单元操作 |
| `inputs` / `catalysts` / `outputs` | `[]` | `{id, grams, min_purity/max_purity 或 purity, route}`；`grams` 必须 > 0，纯度会被 clamp 到 0..1；`catalysts` 另支持失活字段（§5.4） |
| `vessel_flags` | `[]` | 需要的容器/附件能力（`REACTOR` 等） |
| `min_temperature` / `max_temperature` | 20 / ∞ | 匹配硬门槛（°C） |
| `requires_heat` / `requires_stir` / `requires_sealed` | false | 环境要求：`requires_heat` 表示**下方/本格有正在工作的热源**（加热套/热板/点燃的酒精灯），不是“液体温度 > 60 °C” |
| `enthalpy_kj_per_mol` | 0 | 有符号反应焓（负=放热，按 mol 计）；ODE 直接用它做热源 |
| `kinetics` | — | **op:none 必填**，见 §5.4 |
| `ph_range` / `pressure_range_kpa` | — | 条件窗口；任一侧设置即生效（如 `[0, 50]` 的上限有效）；压力门槛用容器理想气体压力 + 压缩机 boost（[03 §3.10](03-simulation-kernel.md)） |
| `priority` | 0 | 匹配优先级（大者先；同优先级下输入/催化剂更多、温度窗口更窄者先） |
| `duration_ticks` | 100 | 只对单元操作有效：累计到该 tick 数后执行一次；ODE 反应忽略 |

`min_purity`/`max_purity` 是**匹配门槛**（assayer 判据）：ODE 反应在匹配时检查输入/催化剂的纯度，
但速率由 `orders` 的浓度/活度决定，不会因为反应生成水而把自己判死。若容器里已有任一产物，
该门槛自动放行（可逆反应的产物侧通路）。

**P2 删除的 legacy 字段**（写了也不会解析）：`steps`、`side_products`、`selectivity`、
`thermal_window`、`time_behavior`、`over_reaction`、`side_reactions`、`conversion_curve`、
`excess_reactant_behavior`、`exotherm`、`catalyst_factor`、`stir_factor`、`catalyst_loss`。
旧数据包/存档升级时请删除这些键，迁移步骤见 [09 §9.4](09-changelog-and-roadmap.md) 与
[P2 迁移报告](p2/migration-report.md)。

## 5.4 动力学（kinetics）

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `solver` | — | **必填 `"ode"`**；缺失或其它值 → 整条反应被拒绝 |
| `rate_constant_per_s` | — | k(298.15 K)，必须 >0；clamp 到 1e6 |
| `activation_energy_kj_per_mol` | 0 | Ea（kJ/mol，0..500；写出界/非有限值会被 clamp，避免 Inf 前因子） |
| `reversible` / `keq` | false / 1 | 可逆与 Keq(298)；旧名 `equilibrium_constant` 仍然接受；`keq` 是浓度基 K_c |
| `orders` | `{}` | 每种反应物的指数（0..8）；空则用计量系数；催化剂指数来自 `catalysts[].rate_order` |

`A0 = k(298)·exp(Ea/(R·298.15))`；适配器自动换算，无需写 A0。可逆 ODE 会展开成两条基元反应并正确交换逆反应级数，趋于 Keq 平衡；逆反应前因子按 **298.15 K 锚定**（额外乘 `exp(−ΔH/(R·298.15))`），因此 `K(T) = keq · exp(−ΔH/R · (1/T − 1/298.15))`（Van't Hoff，见 [03 §3.8](03-simulation-kernel.md#38-可逆反应)）。含气相物种的可逆反应会再按 `K_a = K_c·(R·T0/P0)^{Δν_gas}` 换算成活度基（[03 §3.8](03-simulation-kernel.md#38-可逆反应)）。

### 催化剂失活字段（P2）

`catalysts[]` 条目除 `id/grams/min_purity/max_purity` 外可写：

| 字段 | 默认 | 说明 |
| --- | --- | --- |
| `deactivation_rate_per_s` | 1e-5 | 298.15 K 参考下的一阶失活速率（1/s，0..1e3） |
| `deactivation_energy_kj_per_mol` | 80 | 失活 Arrhenius 活化能（kJ/mol，0..500） |
| `rate_order` | 1 | 催化剂浓度在速率律里的指数（0..8） |

```json
"catalysts": [
  {"id": "sulfuric_acid", "grams": 5.0, "min_purity": 0.8,
   "deactivation_rate_per_s": 2e-6, "deactivation_energy_kj_per_mol": 80, "rate_order": 1}
]
```

失活按 `k_d(T) = k0·exp[−Ea/R·(1/T − 1/298.15)]` 衰减催化剂质量，速率乘 `C_cat^rate_order`；
催化剂剩余质量低于声明值 1 % 时反应不再匹配（表现为逐渐变慢，补加催化剂即恢复）。
内置数据显式写了 34 个催化剂条目；分档校准依据与具体数值见 [P2 催化剂校准](p2/catalyst-tuning.md)。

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
| `safety/` | 压力上限、超压/暴沸/毒气/腐蚀开关（四个开关都会生效） |
| `azeotropes/` | 共沸组成与沸点 |
| `passivation/` | 钝化金属与酸（只阻断**同时**消耗该金属与该酸的反应） |
| `solubility/` + `rules/solubility_rules.json` | 溶解度与规则 |
| `indicators/` | 指示剂颜色 |
| `rules/decomposition.json` | 高于某温度分解（物质、amount>0、outputs、min_purity） |

> 目录名以加载器实际扫描路径为准：`rules/`（不是文档旧版写的 `solubility_rules/`、`decomposition/`）。

## 5.7 内容包（content_pack.json）

```json
{"schema_version": 1, "disabled": ["water"], "removed": ["some_reaction"]}
```

- 来源：各模组 jar 内 `data/chemical/content_pack.json` + `config/chemical/content_pack.json`，按顺序合并（id 并集）。
- `schema_version` 大于当前（1）会拒绝并告警。
- 删除后旧容器保留 id+质量，面板 missing；`/chemical vessel export|clear` 处理。
- 同 id JSON 文件按加载顺序覆盖（内置 → config → 内容包模组）。世界存档 `datapacks/` 不参与。
- 游戏内获取试剂：`/chemical give substance <id> [克数] [纯度]`（填充手持容器或发放试剂瓶）。

## 5.8 ODE 迁移状态与样板参数

**迁移完成（P2-A）**：123 条反应 = **116 条 ODE 化学 + 7 条单元操作**；116/116 条 `op:"none"`
全部 `solver:"ode"`，legacy 路径与字段已删除。k0 的时间基准是 **0.5 s/engine tick**
（`OdeReactionAdapter.DT_SECONDS`，迁移工具 `--recompute` 覆盖 105 条）；重复的不可逆酸水解条目
已删除，酸水解由可逆 `esterification` 的逆反应表达。完整逐条迁移表、类别关键词/参数表与人工复核清单见
[P2 数据迁移报告](p2/migration-report.md)。

下表是早期 9 条样板反应的标定值，保留作新增反应的参照（其余反应参数由迁移脚本按类别给出）：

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
| `urotropine_synthesis` | 60 kJ | 0.01 L/mol/s | −745 kJ/mol |

迁移/校准工具（都幂等，可重复运行）：

```powershell
python tools/migrate_legacy_ode.py --check   # 116/116 solver=ode，123 条总数
python tools/migrate_legacy_ode.py --report  # 重新生成 docs/p2/migration-report.md
python tools/tune_catalyst_deactivation.py --check --report
python tools/audit_data.py                   # 0 problems / 0 warnings
```

## 5.9 审计

```
python tools/audit_data.py
```

检查：JSON 可解析、id 唯一、原子守恒（`BALANCE_WHITELIST` 例外）、引用存在、op 合法；
P2 后还强制 `op:"none"` 反应必须 `solver:"ode"`、速率/活化能/失活参数在安全范围。P3 起同时检查
物质的可选 `functional_groups/structure/properties`（结构原子/键引用有效、property 数值有限/范围合法）
以及反应的**质量-元素-电荷守恒**（与 `core/species/impl/ConservationValidator` 同一容差 2%）。
当前结果：**182 substances / 123 reactions / 0 problems / 0 warnings**。

## 5.10 P3 热力学数据（properties，schema 1）与守恒门

`data/chemical/properties/` 是 P3 tier-1 热力学数据集（`index.json` 声明 schema/单位/文件列表）。
P3.1 把物质内容 schema 扩到 v2（新增可选 `functional_groups/structure/properties`），而 properties
数据文件自身的 `schema: 1` 是**数据集版本**，两者独立演进。

| 字段 | 说明 |
| --- | --- |
| `schema` / `dataset` | 数据集版本与名称（当前 1 / `tier1_thermo_properties`） |
| `properties.liquid_heat_capacity` | `form: constant` + `a`，或 `form: table` + 分段点；单位 `J/(mol*K)` |
| `properties.antoine` | `form: log10(P_bar) = A - B/(C + T_K)` + A/B/C |
| `properties.vaporization` | `form: linear_between_anchors` + `anchors:[{temperature_k, delta_h_vap_j_per_mol}]` |
| `properties.formation_enthalpy` | `phase` + `reference_temperature_k` + `delta_h_f_j_per_mol` |

每一项都必须带 `unit`、`source`、`confidence`（0..1）、`estimate`，可选 `valid_min_k/valid_max_k`、
`uncertainty`。模型在有效区间外或缺少数据时返回 `Optional.empty`/抛 `MissingThermoDataException`，
**不静默 clamp、不外推**；当前覆盖 water/ethanol/ethyl_acetate/benzene/toluene 5 个物种。

**守恒门**：`core/species/impl/ConservationValidator` 对反应两侧做总质量、逐元素、形式电荷三项校验
（默认相对容差 2%），数据加载路径（`ReactionRegistry`）拒绝违反的条目并写 `Rejecting reaction …`；
`audit_data.py` 用同一容差复算，`BALANCE_WHITELIST` 只保留历史已核对的例外。`op!="none"` 单元操作与
`evaporate_water`/`dry_contents` 两条纯消耗 pseudo 反应不参与化学计量守恒门。

## 5.11 P3.5 二元 VLE 与溶解度数据

P3.5 新增两类热力学数据文件，均由对应的纯 Java 加载器严格校验；缺文件/缺方向/越界都显式失败，
设备不会静默退回 ideal 或伪造产率。

### 5.11.1 二元活度数据（`properties/binary/`）

`index.json` 声明 `schema/dataset/units/pairs`；每个 pair 文件包含：

| 字段 | 说明 |
| --- | --- |
| `pair` / `species` | 两个物种 id（顺序与方向有关，NRTL 非对称） |
| `model` | `nrtl` 或 `ideal`（ideal 必须 τ=0，非零 τ 被拒绝） |
| `alpha` | NRTL 非对称参数（内置数据固定 0.3；ideal 下无效） |
| `directions` | `first->second` 与 `second->first` 两个方向，各含 `a`/`b`（τ = a + b/T）或能量形式 `g_ij_j_per_mol` |
| `temperature_min_k` / `temperature_max_k` | pair 的有效温度窗口；与两个物种 Antoine 窗口取交集 |
| `source` / `confidence` / `uncertainty` | 来源与置信度（0..1） |
| `fit` / `validation` | 分开记录：拟合点/方法，与独立验证点（`independent: true/false`） |

- 同一方向同时写 `g_ij_j_per_mol` 与 `a`/`b` 会被拒绝；能量形式只在加载层换算 `b = g/R`。
- 缺方向、缺来源、单位错误、α 非法、T 范围反置、重复 pair、ideal 带非零 τ 都会拒绝加载。
- 内置 4 对：水-乙醇（NRTL，拟合+独立验证）、水-乙酸（provisional estimate）、苯-甲苯（ideal 基准）、
  乙醇-乙酸乙酯（共沸锚点）。验证数值见 [thermo-validation.md](p3/thermo-validation.md)。

```json
{"pair": ["water", "ethanol"], "model": "nrtl", "alpha": 0.3,
 "directions": {"first->second": {"a": -5.281482, "b": 1786.681176},
                "second->first": {"a": 4.883421, "b": -1000.072519}},
 "temperature_min_k": 351.0, "temperature_max_k": 369.0,
 "source": "...", "confidence": 0.75, "fit": {"...": "..."}, "validation": [{"...": "..."}]}
```

### 5.11.2 溶解度数据（`properties/solubility/`）

`index.json` + 每物质一个文件（`sodium_chloride`/`potassium_nitrate`/`sucrose`）：

| 字段 | 说明 |
| --- | --- |
| `solute` / `solvent` / `unit` | 溶质/溶剂与单位（g solute / 100 g solvent 等，按文件声明） |
| `points` | `{temperature_k, solubility}` 点表；模型在点之间插值，范围外显式失败 |
| `source` / `confidence` / `uncertainty` | 来源/置信度/不确定度 |
| `temperature_min_k` / `temperature_max_k` | 有效区间 |

- `CrystallizerDevice` 用该表计算饱和浓度与冷却/蒸发结晶量；没有该溶质数据时返回
  `SEP_CRYSTALLIZER_NOT_AVAILABLE`，不得用固定比例或估计值蒙混。
- 数据只覆盖 NaCl/KNO₃/蔗糖三种溶质；其它溶质要新增数据文件后才能建结晶流程。

## 5.12 交叉阅读

- 字段如何进入引擎：[03](03-simulation-kernel.md)
- P3 契约/热力学/流程：[11](11-p3-flowsheet.md)、[thermo-validation](p3/thermo-validation.md)
- 如何新增内容与标定 ODE：[08](08-extending.md)
- 红石/控压等仪器操作：[06](06-gameplay-and-instruments.md)
