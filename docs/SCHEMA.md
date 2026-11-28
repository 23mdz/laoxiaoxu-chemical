# 数据包 Schema 参考（Chemistry）

所有游戏内容都是 JSON，无需改 Java。内置数据在 `src/main/resources/`（`data/chemical/**` 与
`assets/chemical/apparatus/**`），打包后数据包/配置可覆盖 `data/chemical/**` 目录。
`/chemistry reload` 可热重载除**器材**外的所有表（器材方块/物品注册表在启动时冻结，需重启）。

## 1. 物质 `data/chemical/substances/*.json`

```json
{
  "id": "water",
  "formula": "H2O",
  "name_en": "Water",
  "name_zh": "水",
  "state": "liquid",
  "color": "#3F76E4",
  "density": 1.0,
  "molar_mass": 18.02,
  "melting_c": 0,
  "boiling_c": 100,
  "flags": ["solvent"]
}
```

| 字段 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| `id` | string | ✓ | 唯一 id，被反应/规则引用 |
| `formula` | string | ✓ | 化学式，audit 用其做原子守恒 |
| `name_en` / `name_zh` | string | ✓ | 显示名 |
| `state` | `solid`/`liquid`/`gas` | ✓ | 相态；气体按理想气体摩尔体积折算体积 |
| `color` | `#RRGGBB` | — | 内容渲染色 |
| `density` | number | ✓ | g/mL（固/液）；气体可省略 |
| `molar_mass` | number | ✓ | g/mol |
| `melting_c` / `boiling_c` | number | ✓ | 熔点/沸点 °C（暴沸/蒸馏用） |
| `flags` | string[] | — | 标签：`acid` `base` `toxic` `flammable` `corrosive` `solvent` `catalyst` `oxidizer` `reducer` `organic` 等 |

## 2. 反应 `data/chemical/reactions/*.json`

```json
{
  "id": "neutralization_hcl_naoh",
  "name_en": "Hydrochloric acid + sodium hydroxide",
  "name_zh": "盐酸与氢氧化钠中和",
  "op": "none",
  "inputs":  [{"id": "hydrochloric_acid", "grams": 36.5}],
  "catalysts": [{"id": "sulfuric_acid", "grams": 1.0, "min_purity": 0.9}],
  "vessel_flags": ["REACTOR", "MIXES"],
  "min_temperature": 20, "max_temperature": 1200,
  "requires_heat": false, "requires_stir": false, "requires_sealed": false,
  "duration_ticks": 100,
  "exotherm": 0, "enthalpy_kj_per_mol": -57.3,
  "kinetics": {
    "order": 1, "rate_constant_per_s": 0.05,
    "activation_energy_kj_per_mol": 5.0,
    "reversible": true, "equilibrium_constant": 0.5,
    "catalyst_factor": 3.0, "stir_factor": 1.5
  },
  "ph_range": [0, 2],
  "pressure_range_kpa": [0, 300],
  "selectivity": 0.7,
  "outputs": [{"id": "sodium_chloride", "grams": 58.5, "purity": 1.0}],
  "side_products": [{"id": "carbon_dioxide", "grams": 44, "purity": 1.0}]
}
```

### 2.1 通用字段

| 字段 | 说明 |
| --- | --- |
| `op` | 单元操作：`none`(化学计量) / `filter` / `extract` / `distill` / `recrystallize` / `dissolve` / `cool_crystallize` / `refine` |
| `inputs` / `catalysts` | `Amount` 列表：`id` `grams` `min_purity` `max_purity` |
| `outputs` / `side_products` | `Amount` 列表：`id` `grams` `purity` `route`(`container`/`neighbor`/`leak`) |
| `vessel_flags` | 反应所需容器标志（`REACTOR` `MIXES` `ELECTROLYZER`…，由器材 flags 提供） |
| `min/max_temperature` | 温度窗 °C |
| `requires_heat/stir/sealed` | 加热/搅拌/密封条件 |

### 2.2 能量与动力学（可选，缺省回退固定时长）

| 字段 | 说明 |
| --- | --- |
| `enthalpy_kj_per_mol` | 每摩尔"按克数书写的反应"焓变，负=放热；取代 `exotherm` |
| `exotherm` | 旧式固定温升（仅当无焓时生效） |
| `kinetics.order` | 反应级数（schema 完整性） |
| `kinetics.rate_constant_per_s` | 298 K 速率常数 |
| `kinetics.activation_energy_kj_per_mol` | 活化能（Arrhenius 温度依赖） |
| `kinetics.reversible` + `equilibrium_constant` | 可逆平衡，转化率 = Keq/(Keq+1) |
| `kinetics.catalyst_factor` / `stir_factor` | 催化剂/搅拌速率倍率 |
| `selectivity` | 0..1，主产物收率；`1-selectivity` 进入 `side_products` |
| `kinetics.orders` | 物质→浓度指数，缺省空；非空时速率乘 `Π(c_i^order_i)`（mol/L） |
| `kinetics.catalyst_loss` | 0..1，每次执行消耗的催化剂比例，缺省 0（1.23.0） |
| `kinetics.solver` | `legacy`（缺省）或 `ode`；`ode` 走 `com.chemical.sim` 连续 ODE 内核（1.28.0） |
| `priority` | 匹配排序权重，整数，缺省 0（大者先匹配） |
| `thermal_window` | `{optimal_min,optimal_max,safe_min,safe_max,edge_factor}`，缺省无（旧行为） |
| `time_behavior` | `{under_reaction_ticks,optimal_ticks,over_reaction_ticks}`，缺省无 |
| `over_reaction` | `{outputs,selectivity_loss,side_products}`，缺省无 |
| `side_reactions` | `[{trigger,substance,threshold,outputs,priority}]`，缺省空 |
| `conversion_curve` | `{incomplete_below_ticks,full_at_ticks}`，缺省无 |
| `excess_reactant_behavior` | `{substance,max_molar_ratio,over_excess_side_products,main_rate_factor}`，缺省无 |
| `steps` | 多步串联反应：`[{"inputs":[...],"outputs":[...],"duration_ticks":50}]`，缺省空（1.24.0） |
| `ph_range` / `pressure_range_kpa` | 反应允许的 pH / 压力区间（缺省=任意） |

## 3. 器材 `assets/chemical/apparatus/*.json`

```json
{"id": "test_tube", "name_en": "Test Tube", "name_zh": "试管", "shape": "tube",
 "capacity": 25, "capacities": [10, 25],
 "flags": ["MEASURES", "CAN_HEAT", "PLACEABLE"], "color": "#cfe9f5", "prompt": "glass test tube"}
```

| 字段 | 说明 |
| --- | --- |
| `shape` | 几何族（`beaker` `flask` `condenser` `column` `funnel` `sep_funnel` `y_tube`…），决定 3D 模型 |
| `capacity` / `capacities` | 容量 mL / 可选容量档位 |
| `flags` | `PLACEABLE`(可放置) `ATTACH`(可挂接) `MEASURES` `CAN_HEAT` + 反应器标志 `REACTOR` `MIXES` 等 |
| `prompt` | 建模提示词（工具用） |
| `port_type` | 颈口连接标准：`GROUND_JOINT`/`FLANGE`/`TUBE`/`THERMOMETER`/`NONE`，缺省按 shape（thermometer→THERMOMETER，其余→GROUND_JOINT） |
| `condensing_efficiency` | 0..1，缺省 1.0；蒸馏回收率（冷凝管/分馏柱） |
| `behaviors` | 能力组件名数组，缺省 `[]`：`heatable` `condensable` `separable` `sealable` `pumpable` `stirrable` `reactable`；旧内容未声明时由 `flags` 自动派生 |

**运行时器材**：数据包/配置里新加的 `PLACEABLE` 器材如果启动时没有专属方块/物品，
`/chemistry reload` 后可通过通用器材（`chemical:apparatus`，id 存在 NBT）获得并放置，
无需重启；删除定义后已放置方块降级为占位并显示 `unknown apparatus`。


## 4. 规则表（均 `data/chemical/<kind>/*.json`，可热重载）

| 文件 | 用途 |
| --- | --- |
| `acidity/*.json` | 酸碱性：`{"substance","type":"acid|base","strength":"strong|weak","pka"}` |
| `thermo/*.json` | 比热容：`{"substance","specific_heat_j_per_g_K"}` |
| `safety.json` | `pressure_limit_kpa` + `enable_overpressure/bumping/toxic_gas/corrosion` |
| `azeotropes/*.json` | 共沸物（蒸馏） |
| `passivation/*.json` | 金属钝化 |
| `solubility/*.json` | 溶解度（20/100 °C） |
| `solubility_rules/*.json` | Ksp 沉淀规则 |
| `indicators/*.json` | 指示剂变色点 |
| `decomposition/*.json` | 热分解规则 |

## 5. 配置覆盖

`config/chemical/` 下同名目录/文件覆盖内置数据（`substances/generated.json` 记录运行时猜出的物质；
`safety.json` 覆盖安全开关）。`/chemistry reload` 重读这些目录。


## 6. 内容包清单 `config/chemical/content_pack.json`

```json
{"schema_version": 1, "disabled": ["water", "some_reaction"], "removed": ["some_apparatus"]}
```

内置 → 数据包 → config 依序加载，该清单最后应用，可删除/禁用一个内置 id（三种注册表都会尝试移除）。
`schema_version` 缺省 1，超过当前版本的清单被拒绝；清单可来自各模组数据包与 config，按顺序合并。
被删物质在容器中仍保留 id+质量，查找回退为占位并记录到 `MissingReferences`；
`/chemistry audit content` 报告引用缺失，启动时也会自动校验并写日志；
`/chemistry vessel export|clear` 可导出或清除容器中已删除定义的物质；`/chemistry reload` 后重新应用清单。


## 7. 流体原语（1.19.1）

`chemistry/FluidTransport` 提供 `move`、`equalizeLiquid`、`equalizeGas`，
全部质量守恒，供阶段 2 的管道/容器传输使用（当前未接入管道方块）。


## 8. 管道缓冲（1.20.0）

管道方块实体 NBT：`buffer`（`SimpleChemicalContainer`，容量 250 mL，含 contents/temperature/sealed）。
管道参与网络流动，液体按 `FluidTransport` 在管道↔管道、管道→容器、泵→管道间转移，全部质量守恒。

## 9. P0 通用反应引擎（1.27.0）

- 反应新增字段见上表；全部有缺省值，旧内容行为不变。
- 新物质文件：`data/chemical/substances/urotropine.json`（乌洛托品、氨水、多聚甲醛、低聚物）。
- 新方块 `cooling_jacket`（六面 TUBE 端口，500 mL 冷却液）、新物品 `config_wand`。
- `priority` 参与匹配：priority 降序 → 输入/催化剂数量降序 → min_temperature 降序 → max_temperature 升序 → id。

## 10. ODE 内核（1.28.0）

`com.chemical.sim` 为纯 Java（禁止 import `net.minecraft`）：数组化状态与化学计量矩阵、RK4 子步、
零分配热路径、边界条件（加热功率/冷却水/滴加注入）。反应 JSON 用 `kinetics.solver: "ode"` 选择内核；
缺省 `legacy` 保持旧的一次性结算，迁移按反应逐步进行。

## 11. P1 收尾（1.30.0）

- `kinetics.solver: "ode"` 的反应走多反应 ODE 网络；可逆反应自动展开为正/逆两条基元反应。
- 已迁移 8 条样板反应（见 IMPLEMENTATION §24.5）；重复的 `hydrogen_peroxide_decomposition` /
  `barium_sulfate_precipitation` 已去重（保留 round13/round14）。
- 命令 `/chemistry machine power`、`/chemistry vessel dose` 已移除；改用配置手杖 GUI。
- 新增状态菜单 `StatusMenu`（夹套/泵）与反应釜面板字段（mol、dT/dt、主/副反应速率、漏斗）。
