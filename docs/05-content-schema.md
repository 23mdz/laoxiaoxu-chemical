# 05 数据格式（JSON）

[文档库首页](README.md) · 上一章：[04 装置与管网](04-apparatus-network.md) · 下一章：[06 玩法与仪器](06-gameplay-and-instruments.md)

> 适用版本：`chemical-1.46.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-26

## 5.1 目录布局

```
src/main/resources/data/chemical/
  substances/*.json        物质（数组或 {"substances":[...]}）
  properties/*.json        P3 tier-1 热力学（index.json + 每物种 Cp/Antoine/汽化焓/生成焓）
  properties/binary/*.json P3.5 二元 NRTL/ideal 数据（index + 4 pair）
  properties/solubility/*.json P3.5 溶解度数据（index + NaCl/KNO3/蔗糖）
  reactions/*.json         反应（{"reactions":[...]}；template_conditions.json 为模板条件表）
  reactions/templates/*.json 反应模板（40 个；index.json 为目录）
  content_pack.json        内置内容包清单（schema 4；显式 pack_id=chemical_official 与 version=1.0.0；声明只读 guides）
  guides/*.json            只读玩家指南（schema 4；当前 lab_manual.json）
  acidity/ thermo/ safety/ azeotropes/ passivation/ indicators/ rules/
                           规则表；rules/ 内为 decomposition.json 与 solubility_rules.json
assets/chemical/apparatus/builtin.json   器材定义（99 个变体；60 件可放置）
assets/chemical/apparatus/families.json  器材族（36 族 / 99 变体；与 builtin 合并后共 107 个 apparatus 类型）
config/chemical/**       用户覆盖（物质/反应/规则/器材）、content_pack.json 与 content_packs.json 控制面
```

默认内容也是内容包：可被 `content_pack.json` 删除/覆盖，也可被其他模组的 jar 内 `data/chemical/**` 替换。
**P3b/P4 状态（2026-12-26）**：`chemical_official` 的禁用现在同时作用于官方内容的活动视图与入口门禁（见 §5.7.6）。
默认启用时所有权 208 条、活动物质记录 270 条（208 + 62 条元素派生记录）、60 元素、147 条反应、107 个器材类型、
99 个器材变体与 1 本 guide；禁用后活动视图保留 `water` + 62 条元素派生物质（63 条）、60 元素表、
7 条单元操作 + 2 条平台伪反应、107 个注册壳与 71 个 legacy 变体，guide 为 `EMPTY`；官方 171 个配方、
5 张掉落表、8 个 worldgen JSON 在入口处门禁。`ContentOwnership`/`ContentAvailability` 查询位于 `com.chemical.content`，
不在 `com.chemical.api` 1.1.0 稳定表面；真实客户端/专用服务器/双端/在线重载仍属 P5 未验证项。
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

内置数据里 **25 种物质带 `structure`**（water、acetic_acid、ethanol、benzene、toluene、phenol、
nitrobenzene、chlorobenzene、benzoic_acid、benzaldehyde、aniline、styrene、ethylbenzene、ethene、
ethyne、ethyl_acetate、acetone、acetaldehyde、glycine、salicylic_acid、acetylsalicylic_acid、
polyethylene、glucose、fructose 等），**28 种物质带 `functional_groups`**（18 个标签：`aromatic/
carboxyl/hydroxyl/methyl/carbonyl/aldehyde/ketone/ester/nitro/amine/halo/alkene/alkyne/alkyl/polymer/
acid/base/hydroxide`）；结构必须与 `formula`/`molar_mass` 一致（审计校验），同分异构体（葡萄糖/果糖）
规范键不同。旧物质文件不带这些字段也能完整加载，未知物质仍走 `getOrFallback`。`chemistry.DataSpeciesCatalog`
把它们映射成 P3 `SpeciesDescriptor`，`SpeciesStructureIndex` 按规范结构键建立索引。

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
P2 数据迁移记录（已移出公开仓库）。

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
内置数据显式写了 34 个催化剂条目；分档校准依据与具体数值见 P2 催化剂校准。

### 5.4.1 反应通道（channels，P3.6）

多通道反应用 `channels` 替代顶层计量/动力学/焓（**不要同时写顶层与通道级动力学**，注册表会拒绝）。
父级只保留共享字段：`vessel_flags`、`min_temperature`/`max_temperature`、`requires_heat/stir/sealed`、
`priority`、`provenance`、`op`。

| 通道字段 | 默认 | 说明 |
| --- | --- | --- |
| `id` / `name_en` / `name_zh` | — / id / name_en | 通道标识与本地化名；显示为 `reaction#channel` |
| `inputs` / `outputs` | `[]` | 独立计量 `{id, grams, min_purity/max_purity}`；逐通道做质量/元素/电荷守恒 |
| `catalysts` | `[]` | 通道级催化剂，支持 §5.4 的失活字段 |
| `kinetics` | — | 必填 `solver:"ode"`、`rate_constant_per_s`、`activation_energy_kj_per_mol`、`orders`、可选 `reversible`/`keq` |
| `enthalpy_kj_per_mol` | 0 | 通道反应焓（kJ/mol），ODE 能量方程使用 |
| `conditions` | 中性 | 见下；缺省=无额外窗口 |
| `provenance` | — | 可选 `{source, confidence, note}`；父级必须有 `source` |

`conditions` 的语义：

| 键 | 语义 |
| --- | --- |
| `solvents` | 列出的已登记物质至少一种存在于容器 |
| `ph_range` | `[min,max]`；只在水相且能计算 pH 时生效（需酸/碱/水） |
| `functional_groups` | 通道输入的已登记物质必须声明这些官能团标签 |
| `temperature_c` | 通道级温度窗口，必须落在父反应 `min/max_temperature` 内 |
| `min_catalyst_activity` | 0..1，催化剂剩余活性下限 |
| `poison_ids` / `regeneration_ids` | 存在毒物且无再生剂时封锁通道；加入再生剂后恢复 |
| `phase` | `any/liquid/gas/solid/aqueous`，按质量占优相；产水反应可能从 liquid 变 aqueous，数据应避开该边界 |

示例（节选，实际值见 `p36_multichannel.json`）：

```json
{
  "id": "p36_ethanol_oxidation_aldehyde_acid",
  "name_en": "Ethanol Oxidation (aldehyde/acid channels)",
  "op": "none", "vessel_flags": ["REACTOR"],
  "min_temperature": 25, "max_temperature": 300, "requires_heat": true, "priority": -1,
  "provenance": {"source": "Weissermel & Arpe, Industrial Organic Chemistry", "confidence": 0.68},
  "channels": [
    {"id": "aldehyde", "name_en": "Aldehyde channel",
     "inputs": [{"id": "ethanol", "grams": 46.07}, {"id": "oxygen", "grams": 16.0}],
     "outputs": [{"id": "acetaldehyde", "grams": 44.05}, {"id": "water", "grams": 18.02}],
     "catalysts": [{"id": "silver", "grams": 2.0, "deactivation_rate_per_s": 1e-6,
                    "deactivation_energy_kj_per_mol": 80, "rate_order": 1}],
     "kinetics": {"solver": "ode", "rate_constant_per_s": 3.33e-4,
                  "activation_energy_kj_per_mol": 48, "orders": {"ethanol": 1, "oxygen": 1}},
     "enthalpy_kj_per_mol": -200,
     "conditions": {"temperature_c": [40, 170], "functional_groups": ["hydroxyl"],
                    "poison_ids": ["sulfur"], "regeneration_ids": ["hydrogen"]}},
    {"id": "acid", "name_en": "Acetic acid channel",
     "inputs": [{"id": "ethanol", "grams": 46.07}, {"id": "oxygen", "grams": 32.0}],
     "outputs": [{"id": "acetic_acid", "grams": 60.05}, {"id": "water", "grams": 18.02}],
     "kinetics": {"solver": "ode", "rate_constant_per_s": 2.33e-7,
                  "activation_energy_kj_per_mol": 70, "orders": {"ethanol": 1, "oxygen": 1}},
     "enthalpy_kj_per_mol": -490, "conditions": {"temperature_c": [120, 280]}}
  ]
}
```

- 两个通道的产物都由各自速率决定，数据里没有“醛 70 % / 酸 30 %”之类的固定分配。
- 通道 `kinetics.rate_constant_per_s` 仍是 298.15 K 锚定的 k0；本数据集为数量级估计（confidence 0.6–0.8）。
- 审计额外检查：通道数组非空、通道 id 唯一、逐通道守恒、solver/速率/Ea/orders、conditions 引用合法、
  条件窗口在父窗口内、父级 `provenance.source` 存在。当前结果见 §5.9。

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

### 5.7.1 v1 清单（语义不变）

```json
{"schema_version": 1, "disabled": ["some_substance"], "removed": ["some_reaction"]}
```

- 来源：各模组 jar 内 `data/chemical/content_pack.json` + `config/chemical/content_pack.json`，按顺序合并（id 并集）。
- `schema_version` 大于当前（1.46.0 为 **4**）会拒绝并告警；v1 声明 `content` 段会被拒绝。
- **核心保护（P3a/P3b-1）**：`water`、60 个元素符号与 62 条元素派生物质是 core 保留 id；`disabled`/`removed`
  里写 core id 只产生有界诊断并被忽略，不会删除/禁用。旧清单仍可解析，但“禁用水”不再生效（ADR-001 D2 的有意例外；
  core 集自 P3b-1 起为 `water` + 60 个元素 + 62 条元素派生物质；其余官方内容由 P3b-2..5 的活动视图过滤与入口门禁处理，见 §5.7.6）。
- 删除后旧容器保留 id+质量，面板 missing；`/chemical vessel export|clear` 处理。
- 同 id JSON 文件按加载顺序覆盖（内置 → config → 内容包模组）。世界存档 `datapacks/` 不参与。
- 游戏内获取试剂：`/chemical give substance <id> [克数] [纯度]`（填充手持容器或发放试剂瓶）。

### 5.7.2 v2 清单（P3.9）

```json
{
  "schema_version": 2,
  "disabled": [],
  "removed": [],
  "content": {
    "substances": ["substances.json"],
    "functional_groups": ["patterns.json"],
    "reaction_templates": ["templates.json"],
    "reactions": ["reactions.json"],
    "routes": ["routes.json"]
  }
}
```

- 路径相对 manifest 所在目录；只允许 `.json` 普通文件；绝对路径、盘符、`..`、控制字符、
  realpath 符号链接逃逸都被拒绝。
- 多个 manifest 的删除列表与内容路径按序并集去重；schema_version 大于当前上限（4）的清单在 loader 层拒绝并记录，不会按旧格式误读，也不影响启动。
- 载荷复用既有公开加载 API：substances 同 `builtin.json` 条目（`SubstanceManager.parseSubstance`
  + `DataSpeciesCatalog.parseExtras`）、functional groups 同 `PatternJson` 的 `{"patterns":[...]}`、
  reactions 同 `{"reactions":[...]}`（完整支持 `channels`）；templates/routes 为内容包小格式。
- **先全量校验再原子注册**：引用物质必须在包内或全局已注册、id 唯一、数值有限、路线步骤可达；
  校验失败时全局 `SubstanceManager`/`ReactionRegistry`/`ContentPackRegistry` 无包内残留。
- 限额：`MAX_FILES_PER_PACK=256`、`MAX_FILE_BYTES=1 MiB`、`MAX_CONTENT_ENTRIES=2000`；
  `ContentPackLoadReport` 最多 64 条并标记 `truncated`。
- 加载入口：`config/chemical/contentpacks/<name>/content_pack.json`、声明了 content 的 mod
  `data/chemical/content_pack.json`（同级文件尽力读取）、`config/chemical/content_pack.json`。
  失败只写日志/报告，不抛出；`loadDirectory(Path)` 是无 FML 的同一原子路径（JUnit 使用）。
  测试包 `src/test/resources/contentpacks/p39/`：4 物质、2 模式、1 模板、2 条反应（含 2 通道）、
  1 条两步路线。<br>**未验证**：真实客户端重启时的游戏内热注入（只做了纯 Java 目录加载）。

### 5.7.3 v3 清单（P4.4，1.46.0）

1.46.0 的 `ContentPackManifest.CURRENT_SCHEMA = 4`（schema 4 见 §5.7.4）；v3 在 v2 五类之上新增五个 content kind：

```json
{
  "schema_version": 3,
  "content": {
    "ionic_reactions":   ["ionic_reactions.json"],
    "electrolytes":      ["ions.json"],
    "equilibria":        ["equilibria.json"],
    "sandbox_templates": ["sandbox_templates.json"],
    "chains":            ["chains.json"]
  }
}
```

- v2 清单**不得**声明 v3 新键（报 `content kind '...' requires schema_version >= 3`）；v3 清单不得声明 schema 4 的 `guides`（报 `content kind 'guides' requires schema_version >= 4`）；schema 1–3 语义不变。
- 五类沿用各自的严格 JSON 校验（离子 `IonicJsonLoader`、酸碱平衡 schema、模板/链小格式），
  路径/限额/原子注册规则与 v2 相同；与 bundled/base 离子或已有模板/链 id 冲突时批量拒绝并保留旧状态。
- 运行时 overlay：`electrolytes` → `IonicRegistry`，`sandbox_templates` → `VesselSandboxRunner` 模板叠加，
  `chains` → `ContentPackRuntime` 查询；`ionic_reactions`/`equilibria` 目前只校验和计数、尚无运行时消费者。
  完整字段与测试见 ContentPack v3。

### 5.7.4 v4 清单（只读 guides，1.46.0）

schema 4 只新增一个只读 content kind：`guides`。schema 1–3 的清单与内容语义不变；schema 5+ 才拒绝。

```json
{
  "schema_version": 4,
  "content": {
    "guides": ["guides/lab_manual.json"]
  }
}
```

- guide 文件格式为 `{"schema":1,"guides":[...]}`：`schema` 可省略，存在时必须是整数 `1`；不接受裸数组；
  文档级与 guide/章/页内的未知字段都会被拒绝。
- 每个 guide 的字段：`id`（包内及已应用包之间唯一，非空）、`version`（整数，>= 1）、
  `title_key`（标题翻译键，非空）、`chapters`（1..8 章）。每章含 `title_key` 与 `pages`（1..32 页）；
  每页含 `title_key` 与 `line_keys`（1..8 行）。每 guide 总页数 <= 128。所有标题/行文本字段都是翻译键，
  不是字面文本；加载器校验非空，不解析翻译文件。
- 限额：除上述结构限额外，路径/单文件 1 MiB/内容条目等沿用 v2 规则；仍先全量校验再原子注册。
  guide id 在包内或已应用包之间重复时整包拒绝并保留旧状态。
- 运行时 overlay：`guides` → `ContentPackRuntime.guides()` / `findGuide(id)`；`ContentPackLoadReport`
  把 guide 计为 `guide(s)`。内置 `data/chemical/content_pack.json` 为 schema 4，声明
  `guides/lab_manual.json`（id `chemical_lab_manual`、version 1、当前 5 章 20 页）：`title_key` 用
  `chemical.lab_manual.title`，章节/页/行键用现有 `chemical.guide.*`；10 个语言文件均已含这些键。
- 指南只读：guide 文件本身不带进度、触发或网络同步字段，客户端不会因加载数据而向服务端发包。
  入口状态机（P2a/P2b，ADR-001 D3/D6）：至少一个可用 guide 且内容匹配 → `ContentGuideScreen`；
  显式禁用（manifest `disabled`/`removed` 命中 guide id、控制面 `disabled_guides`、或
  `guide.enabled=false`）→ 清晰 `DISABLED` 空态；guide 分区校验失败 → `ERROR` 空态；
  已声明 guides 但筛完为空 → `EMPTY` 空态。**只有**对端/当前构建从未声明 guide 能力/协议
  （`LEGACY_FALLBACK`）才使用旧 `GuideScreen`；空/坏数据不再回退旧手册。服务端通过可选
  `chemical:guide` 通道下发 `GuideState`、启用 guide 列表（id/version/page count/digest）与
  进度快照；客户端本地 `config/chemical/guide-progress.json` 只在无 guide 通道的 legacy/local
  环境使用，新服务器以服务器进度为准（详见 [API 契约 §5.2](developers/API-CONTRACT-v1.md) 与 ADR-001 §8）。
- `guides` 只能出现在 schema 4 清单；schema 2/3 清单声明会报
  `content kind 'guides' requires schema_version >= 4`。schema 4 清单仍可只声明 schema 2/3 种类。
  schema 5+ 在 `ContentPack.load` 报 `content pack schema 5 is newer than supported schema 4`；
  `SchemaVersion.contentPack(5)` 与 `migrationPlan(5)` 抛 `UNSUPPORTED_SCHEMA`。
- `ExamplePack.load` 当前按 `SchemaVersion` 接受 schema 4，但仍只解析 substances/reactions；
  guides 支持后续（见 V17 L3 §5.3/§13）。

### 5.7.5 pack identity（schema 4 加性字段，P1a/P3a）

schema 4 清单可选声明两个加性字段（**同时出现或同时不出现**；旧 schema 1–4 不写仍按原语义加载）：

```json
{
  "schema_version": 4,
  "pack_id": "chemical_official",
  "version": "1.0.0",
  "content": { "guides": ["guides/lab_manual.json"] }
}
```

- `pack_id`：符合 `[a-z][a-z0-9_.-]{1,64}` 的稳定 id，不是 `NamespacedId`（不含冒号，不授予内容命名空间）；
  `version`：严格 SemVer `MAJOR.MINOR.PATCH`，与 mod/API/guide 的整数 `version` 相互独立。只出现一个字段 → 整包拒绝并报 `pack_id`/`version` 诊断。
- 保留值：`chemical_official` 只允许 base 官方来源声明，`config_root` 只允许 `config/chemical/content_pack.json`；
  第三方（mod jar/config 目录）显式声明会按 `PackIdentity` 规则拒绝，不能冒用。`mod_*`/`dir_*` 只用于推导身份。
- 旧包未声明身份时按来源确定性推导（不重写文件）：base 官方 → `chemical_official`，mod jar → `mod_<modid>`，
  `config/chemical/contentpacks/<name>` 与热重载 `config/chemical/content` → `dir_<name>`，config 根清单 → `config_root`；
  版本缺省 `0.0.0` 且 `legacy_identity=true`。清洗/超长时追加确定性 `_<sha256-prefix>`，只影响 `pack_id`，不改内容 id。
- 同一 `pack_id` 多候选：来源优先级 `config 根 > config 目录 > mod jar > base 官方`，同优先级取 SemVer 高者，
  同版本同摘要去重、同版本不同摘要冲突且不激活（P1a 规则，见 `ContentPackLoadPlan`）。
- **内置官方清单**（`data/chemical/content_pack.json`）在 P3a 显式声明 `pack_id=chemical_official`、
  `version=1.0.0`；guide 进度键的 `pack_id` 因此延续为 `chemical_official`（与旧推导身份一致，旧进度键不迁移）。
  旧官方/第三方无字段包仍走推导路径。第三方不得声明 `chemical_official`/`config_root`（P3a 复用既有拒绝规则，测试覆盖）。
- **P3b/P4 状态（2026-12-26）**：P3b-0 的只读 ownership/availability 查询位于 `com.chemical.content`（未公开 API）；
  P3b-1 core 保护扩展；P3b-2 器材、P3b-3 反应/沙盒/路线/模板、P3b-4 物质与伴随注册表活动视图过滤已落地；
  P3b-5a 控制面驱动这些过滤器与 guide，P3b-5b 门禁 171 配方/5 掉落表/8 worldgen。`disabled_packs: ["chemical_official"]`
  已真正隐藏官方活动视图并使 guide 为 `EMPTY`，但所有权、Forge 注册壳、71 个 legacy 变体与旧 NBT fallback 保留；
  真实双端验证仍属 P5。

### 5.7.6 控制面 `config/chemical/content_packs.json`（schema 1，P3a）

```json
{
  "schema_version": 1,
  "disabled_packs": ["chemical_official"],
  "disabled_guides": ["chemical_lab_manual"],
  "guide": { "enabled": false }
}
```

- 路径 `config/chemical/content_packs.json`（与既有 config 约定一致，`FMLPaths.CONFIGDIR`）。
  字段全部可选：缺省 `disabled_packs=[]`、`disabled_guides=[]`、`guide.enabled=true`。**缺失文件**等同于默认值。
- **安全降级**：坏 JSON、非对象、字段类型错误、未知字段、`schema_version` 非 1 或无法解析时绝不抛异常/阻止启动：
  受影响字段（未知 schema 时整个文件）被忽略，回退默认值并记录**有界**诊断（文件 > 64 KiB 直接忽略；
  `disabled_packs`/`disabled_guides` 各最多 256 项；诊断最多 24 条，超出显示省略计数）。诊断进入日志与加载报告 warning，不是 error。
- id 校验：`disabled_packs` 用 `PackIdentity` 语法，`disabled_guides` 用 guide id 规则（非空、<=128 字符）；
  非法/重复项忽略并报诊断。命中 `CoreContent` 的 core 保留 id（`water`、60 个元素与 62 条元素派生物质）同样只报诊断且无效。
- `disabled_packs`：在加载身份选择计划中把该 `pack_id` 的所有候选标为 `DISABLED`（不激活、不报 error、不应用该包的清单删除项）。
  被禁用包通过内容清单加载的内容不会加载；若其清单声明了 `guides`，环境仍被视为“有 guide 能力”，所以官方 pack 被禁用且无其他 guide 时
  解析为 `EMPTY`（不是旧 `GuideScreen`）。`loadDirectory` 与热重载命令也拒绝应用被控制面禁用的 pack，避免绕过计划。
  **范围**：除加载计划外，`disabled_packs` 自 P3b-5a 起驱动官方内容的活动视图过滤（物质/反应/器材/guide）与 P3b-5b 入口门禁；
  不删除 Forge 注册、运行时 ID、旧 NBT 或存档，也不改写数据文件；活动视图计数见 §5.1 与 ADR-001 §1.8。
- **P3b-5b 入口门禁**：禁用官方包时，官方 `chemical:*` 的 171 个配方、5 张方块掉落表、8 个 worldgen JSON（4 configured + 4 placed）
  在入口处被门禁；worldgen 只拦截官方 placed feature（`chemical:resource_density` 使用方），外部 namespace 不受影响；
  已进入物品栏/存档的物品不删除；配方门禁依赖服务器资源 reload 监听器，**需要服务器 reload** 才生效/恢复；
  worldgen 对新区块读取实时控制面，已生成区块的方块保留。唯一管理员入口是 `config/chemical/content_packs.json`；
  `*ActiveFilter` 的 test setter 只是内部测试缝，不是命令、网络或 API 入口。
- `disabled_guides`：与 P2a 的“manifest `disabled`/`removed` 命中 guide id”走同一显式禁用路径；仍有可用 guide 时
  `AVAILABLE`，全部被禁用时 `DISABLED`（不是旧 fallback），服务端授权返回 `GUIDE_DISABLED`。
- `guide.enabled=false`：guide 系统显式关闭。**服务器侧（单人集成服务器或专用服务器）**关闭时，服务端
  `installedGuides()` 为空、hello 状态 `DISABLED`、所有已声明 guide 的写入/导入被拒绝；客户端显示 `DISABLED` 空态，
  不读/写/发送进度。单人＝集成服务器，服务端与客户端读同一文件；专用服务器权威，客户端本地
  `guide.enabled=false`/`disabled_guides` 不会覆盖服务器已宣告的 `AVAILABLE` 状态（P2b hello 优先），
  只在其未连接/legacy 时作为本地显示/禁用开关生效。
  即使服务器 hello 为 `LEGACY_FALLBACK`，本地显式禁用（`guide.enabled=false` 或命中 guide 的
  `disabled_guides`/manifest 禁用）也优先显示 `DISABLED` 空态，不打开旧 `GuideScreen`。
  客户端本地 `disabled_packs` 若移除了服务器仍启用的官方 guide pack，则客户端因缺少本地 guide 正文而显示
  `EMPTY`/不可用——这是 guide 正文不随进度协议同步造成的**内容不一致**，不是客户端状态覆盖服务器；
  服务端替换官方内容时客户端仍需安装匹配的替代内容（ADR-001 §3.1）。
- **未验证**：真实专用服务器的跨端网络行为（客户端/服务端混合版本、断线重连、实际 hello/snapshot 往返）未在 P3a/P3b 中用真实双端验证；
  guide 协议未新增消息/字段，只复用现有 `GuideState.EMPTY/DISABLED` 与 `GUIDE_DISABLED` 授权结果。
- **仍未做/限制**：一般内容包/资源的跨端网络同步、通过控制面直接删除任意内容 id（当前只有 pack/guide 开关）、
  运行时卸载 Forge 注册/资源（逻辑过滤不等于卸载）。只读所有权/可用性查询在 `com.chemical.content`（P3b-0），
  未公开为 `com.chemical.api` API；真实客户端/专用服务器/双端/在线重载仍属 P5 未验证项。

## 5.8 ODE 迁移状态与样板参数

**迁移完成（P2-A）**：P3.6 前是 123 条反应 = **116 条 ODE 化学 + 7 条单元操作**；P3.6 新增 13 条多通道
反应（28 通道）后为 136 条；P4 数据增补后 **当前仓库为 147 条 = 140 条 ODE 化学 + 7 条单元操作**
（多通道仍为 13 条 / 28 通道；旧文档写的 137/130 少计 10 条 legacy 反应，已校正）。140 条 ODE 反应全部 `solver:"ode"`（多通道反应则在每个通道内声明
`solver:"ode"`）；legacy 路径与字段已删除。k0 的时间基准是
**0.5 s/engine tick**（`OdeReactionAdapter.DT_SECONDS`，迁移工具 `--recompute` 覆盖 105 条）；重复的
不可逆酸水解条目已删除，酸水解由可逆 `esterification` 的逆反应表达。P2 迁移逐条表、类别关键词/参数表
与人工复核清单见 P2 数据迁移记录（已移出公开仓库）；P3.6 通道数据见 P3.6 多通道本地验证记录（未随仓库发布）。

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

P2 时代的迁移/校准工具（迁移检查、迁移记录、催化剂失活分级）已移出公开仓库；数据审计由 `tools/audit_data.py` 提供。

> P3.6 的 13 条多通道反应把 `kinetics` 放在 `channels[]` 内，P2 迁移检查仍按
> “每条反应都有顶层 kinetics”统计（并固定期待 123 反应/116 顶层 ODE），因此历史报告中会出现 15 个问题
> （历史口径 137/130 计数不符 + 13 条通道反应“缺顶层 kinetics”；当前仓库为 147 条 / 140 条 ODE，见 §5.8）。
> 它是 P2 历史守卫，不是 1.37.0 的发布门禁；
> 通道 schema 由数据审计与 JUnit `P36MultiChannelDataTest`/`ReactionChannelTest` 覆盖。
> 该检查改为通道感知前不是当前数据的验收命令。

## 5.9 审计

数据审计脚本为 `tools/audit_data.py`；以下为审计规则与历史结果。

检查：JSON 可解析、id 唯一、原子守恒（`BALANCE_WHITELIST` 例外）、引用存在、op 合法；
P2 后还强制 `op:"none"` 反应必须 `solver:"ode"`、速率/活化能/失活参数在安全范围。P3 起同时检查
物质的可选 `functional_groups/structure/properties`（结构原子/键引用有效、property 数值有限/范围合法）
以及反应的**质量-元素-电荷守恒**（与 `core/species/impl/ConservationValidator` 同一容差 2%）。
P3.6 起对 `channels` 逐通道检查结构/守恒/动力学/conditions/provenance（见 §5.4.1）；P3.7 起还校验聚合物
描述符（公式/摩尔质量/密度/DP/PDI/估算 note）；P4.0 起本地数据审计还校验离子描述符/
电解质/酸碱平衡。当前结果：
**208 substances / 147 reactions / 13 channel reactions / 28 channels / polymers=2 / 0 problems / 0 warnings**（2026-12-26 只读复核）；
P4.0 离子审计：**24 substances / 24 descriptors / 0 problems**；
本地 JAR 审计：**1647 entries / 99 apparatus / 60 placeable / 0 problems / 0 warnings**（1.40.0 实测；
1.46.0 待最终本地验证重跑）。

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
本地数据审计用同一容差复算，`BALANCE_WHITELIST` 只保留历史已核对的例外。`op!="none"` 单元操作与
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
  乙醇-乙酸乙酯（共沸锚点）。验证数值见 P3.5 热力学验证记录。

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

## 5.13 P3.7 聚合物数据与 P3.9 存档版本

### 5.13.1 聚合物描述符（`data/chemical/polymer/*.json`）

每个文件是 `{ "polymers": [ ... ] }`，一个条目对应一种已登记物质：

| 字段 | 说明 |
| --- | --- |
| `substance` | 已登记物质 id（`polyethylene` / `polystyrene`），必须与物质公式/密度一致 |
| `category` / `monomer` | `THERMOPLASTIC`/`THERMOSET`/`ELASTOMER`；单体物质 id |
| `repeat_unit_formula` / `repeat_unit_molar_mass_g_per_mol` | 重复单元；质量与公式 1 % 内一致 |
| `degree_of_polymerization` / `polydispersity_index` | DP≥1、PDI≥1 |
| `mn_basis` / `mw_basis` / `pdi_basis` | `MEASURED`/`DERIVED`/`ESTIMATED`；非 `MEASURED` 必须带 `note` |
| `crosslink_fraction` / `glass_transition_celsius` / `density_g_per_cm3` | 交联/Tg/密度，范围校验 |
| `mechanical` / `processing` / `recycling` / `note` | 力学（强度/伸长/模量+依据）、加工方式、回收路线、说明 |

- Mn/Mw 由 DP×重复单元质量与 PDI 计算；本地数据审计会重算并拒绝“无 note 的估算”冒充测量。
- 出厂两份数据：PE（DP 1200、PDI 4.0、Mn 33665、Mw 134659、Tg −120 °C、0.94 g/cm³）、
  PS（DP 800、PDI 2.2、Mn 83322、Mw 183308、Tg 100 °C、1.05 g/cm³）。
- 内容包/配置追加：`config/chemical/polymer/*.json`；坏文件记录并跳过，不修复。
- 当前审计：`polymers=2 problems=0 warnings=0`。

### 5.13.2 存档 `data_version`（P3.9）

- 五个持久化 block entity（vessel/continuous_process/controller/pump/machine_settings）在持久化 tag
  写 `data_version`；缺键 = v1，当前 v2。网络 update tag 写 `chemical_update_tag=true` 并跳过迁移。
- 迁移规则/默认值/守卫在 P3.9 存档/内容包/API 本地验证记录（未随仓库发布） §2，不改变任何 JSON schema；
  玩家内容（容器质量/纯度/溶解态/附件/设置）在迁移后保留。

## 5.14 交叉阅读

- 字段如何进入引擎：[03](03-simulation-kernel.md)
- 结构/官能团/通道/路线的完整语义：[12](12-p3.6-sandbox.md)、P3.6 多通道本地验证记录（未随仓库发布）、
  P3.6 路线浏览器记录
- P3.7 聚合物数据/产品/回收：[13](13-p3.7-economy.md)、P3.7 聚合物记录
- P3.9 内容包 v2/存档迁移/API：P3.9 存档/内容包/API 本地验证记录（未随仓库发布）、P3.9 本地验证记录（未随仓库发布）
- P3 契约/热力学/流程：[11](11-p3-flowsheet.md)、P3.5 热力学验证记录
- 如何新增内容与标定 ODE：[08](08-extending.md)
- 红石/控压等仪器操作：[06](06-gameplay-and-instruments.md)
