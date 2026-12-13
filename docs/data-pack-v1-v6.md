# 数据格式参考：V1–V6 新增域（L2）

> 读者：想改数据、不想改 Java 的人。每个域 = **路径 + 每个字段一行说明 + 一个可运行示例**。
> 先说清读取方式，避免白改：
> - **运行时配置**（`config/chemical/`）：真正的外部覆盖入口，改完 `/chemical reload` 或重启生效。本页涉及 `search.json`、`glossary/`。
> - **内置数据文档**（`data/chemical/...`）：当前版本由类加载器从模组 jar 读取。把同名文件放进服务器 `world/datapacks/` **不会生效**；要改默认值，只有改资源后重新打包，或在模组代码里调用对应注册表的 `applyJson` / `loadJson`（见 [dev-extend-v1-v6.md](dev-extend-v1-v6.md)）。
> - 物质/反应/器材的增删仍走内容包（[05-content-schema.md](05-content-schema.md)）；本页只覆盖 V1–V6 新增的七个域。
> - 所有数值默认都是 ESTIMATED 游戏平衡值；不要当成文献值或真实毒理数据。

---

## 1. `hazards.json`（危害四维 + 物质覆盖）与 `hazards/rules.json`（自动分类规则）

**路径**：`data/chemical/hazards.json`（手写覆盖 + 四维曲线）、`data/chemical/hazards/rules.json`（规则推断）。
**语义**：先按物质 id 查手写覆盖；手写字段非空即胜出。没有手写值的字段由规则按文件顺序补齐，第一条命中的规则胜出；都没有 = `UNKNOWN`，不猜。

### 1.1 `hazards.json` 字段

| 字段 | 一行说明 |
| --- | --- |
| `schema` | 文档版本，当前 `1`。 |
| `dimensions` | 四个危害维的对象：`corrosive` / `flammable` / `toxic` / `reactive`。 |
| `dimensions.<dim>.description` | 该维的一句话说明（仅展示）。 |
| `dimensions.<dim>.levels[]` | 0–5 级曲线，每级一行；`level` 是等级本身。 |
| `levels[].damage_hp` | 该级直接伤害（生命值，0–…）。 |
| `levels[].duration_s` | 该级效果持续时间（秒）。 |
| `levels[].radius_blocks` | 该级作用/毒云半径（方块，可为 0）。 |
| `levels[].armor_damage` | 该级护甲耐久损失（0 = 不伤甲）。 |
| `levels[].penetration` | 穿透系数 0–1（越高越无视护甲/掩体）。 |
| `substances[]` | 手写覆盖数组，按物质 id 覆盖。 |
| `substances[].id` | 物质 id（对应 `substances/` 下的定义）。 |
| `substances[].source` | 来源说明（自由文本，会随审计展示）。 |
| `substances[].confidence` | 0–1 置信度，沿用数据纪律。 |
| `substances[].levels` | 四维等级对象，缺的维按 0 处理。 |

### 1.2 `hazards/rules.json` 字段

| 字段 | 一行说明 |
| --- | --- |
| `rules[].id` | 规则唯一 id。 |
| `rules[].match` | 匹配条件对象，下面五个键都是可选的。 |
| `match.ids` | 精确物质 id 列表（OR）。 |
| `match.formula_regex` | 分子式正则（与 `ids` 同一身份组，二者任一命中即可）。 |
| `match.states` | 状态列表（`solid` / `liquid` / `gas` / `plasma`，OR）。 |
| `match.flags_all` / `match.flags_any` | 物质标志必须全部 / 至少一个命中。 |
| `match.elements_all` / `match.elements_any` | 元素组成必须全部 / 至少一个包含。 |
| `rules[].output` | 命中后产出的四维等级与毒物类别。 |
| `output.toxic_class` | 六类之一：`corrosive_gas` / `asphyxiant` / `nerve_agent` / `fluoride` / `pulmonary_irritant` / `systemic_poison`；不写则 `UNKNOWN`。 |
| `output.route` | 暴露途径：`inhale` / `contact` / `ingest`（不写则未知）。 |
| `output.confidence` | `LITERATURE` 或 `ESTIMATED`。 |
| `rules[]` 无任何条件 | 非法：加载时拒绝，防止变成“全命中”规则。 |

### 1.3 可运行示例：新增一条毒性物质覆盖 + 一条规则

手写覆盖（追加到 `hazards.json` 的 `substances` 数组）：

```json
{
  "id": "example_toxic_solvent",
  "source": "example pack: GHS06 H330 analogue; level = game balance",
  "confidence": 0.5,
  "levels": {"corrosive": 0, "flammable": 0, "toxic": 4, "reactive": 0}
}
```

自动规则（追加到 `rules.json` 的 `rules` 数组；匹配任意分子式含 `Cl` 且状态为气体的物质）：

```json
{
  "id": "example_chlorine_gas",
  "comment": "Example only: chlorine-like gas gets a pulmonary-irritant class.",
  "match": {
    "formula_regex": "^Cl2$",
    "states": ["gas"]
  },
  "output": {
    "corrosive": 2,
    "flammable": 0,
    "toxic": 5,
    "reactive": 0,
    "toxic_class": "pulmonary_irritant",
    "route": "inhale",
    "confidence": "ESTIMATED"
  }
}
```

**注意**：`toxic` 维度是四维之一，不是独立文件；`hazards.toxic` 的所有等级曲线都在 `dimensions.toxic.levels` 里。

---

## 2. `drugs.json`（药物八维 + 每级剂量）

**路径**：`data/chemical/effects/drugs.json`。
**语义**：每个维度 1–5 级；每级给一个原版/模组效果 id、持续时间、放大器、代谢/成瘾/耐受增量。手写条目优先于 SAR 推断（见 §3）。缺数据时注册表为空（无效果），不崩溃。

| 字段 | 一行说明 |
| --- | --- |
| `schema` / `kind` | 文档版本 / 文档类型（`drug`）。 |
| `dose_precision_g` | 剂量精度（克），当前 `0.1`。 |
| `source` | 数据来源说明（自由文本）。 |
| `dimensions[]` | 维度数组，内置 8 个：`analgesic` / `antipyretic` / `antibiotic` / `antihistamine` / `anesthetic` / `stimulant` / `sedative` / `hallucinogen`。 |
| `dimensions[].id` | 维度 id（数据包可加新 id）。 |
| `dimensions[].label` | 展示名。 |
| `dimensions[].metabolism` | 该维度默认代谢速率（每秒）。 |
| `dimensions[].withdrawal_effect` | 戒断时施加的效果 id，可为 `null`。 |
| `dimensions[].levels[]` | 1–5 级数组；缺失的级按空效果处理。 |
| `levels[].level` | 等级 1–5。 |
| `levels[].effect` | 主效果 id（如 `minecraft:resistance`）。 |
| `levels[].duration_s` | 一剂维持该等级的秒数。 |
| `levels[].amplifier` | 效果放大器（0 = I 级）。 |
| `levels[].extra_effects[]` | 附加效果数组，元素 `{effect, amplifier}`。 |
| `levels[].cures[]` | 该剂可清除的效果 id 列表。 |
| `levels[].side_effect` / `side_duration_s` | 副作用 id 与秒数，可为 `null`/`0`。 |
| `levels[].metabolism` / `addiction` / `tolerance` | 该级每秒代谢 / 成瘾增量 / 耐受增量。 |

### 可运行示例：新增一个“example_calm”维度

```json
{
  "schema": 1,
  "kind": "drug",
  "dose_precision_g": 0.1,
  "source": "example pack; every value is an ESTIMATED game-balance approximation",
  "dimensions": [
    {
      "id": "example_calm",
      "label": "Example calm",
      "metabolism": 0.04,
      "withdrawal_effect": null,
      "levels": [
        {"level": 1, "effect": "minecraft:slowness", "duration_s": 20, "amplifier": 0, "extra_effects": [], "cures": [], "side_effect": null, "side_duration_s": 0, "metabolism": 0.04, "addiction": 0.0, "tolerance": 0.01},
        {"level": 2, "effect": "minecraft:slowness", "duration_s": 25, "amplifier": 0, "extra_effects": [], "cures": [], "side_effect": null, "side_duration_s": 0, "metabolism": 0.04, "addiction": 0.01, "tolerance": 0.02},
        {"level": 3, "effect": "minecraft:slowness", "duration_s": 30, "amplifier": 1, "extra_effects": [], "cures": [], "side_effect": null, "side_duration_s": 0, "metabolism": 0.04, "addiction": 0.02, "tolerance": 0.03},
        {"level": 4, "effect": "minecraft:slowness", "duration_s": 40, "amplifier": 1, "extra_effects": [], "cures": [], "side_effect": null, "side_duration_s": 0, "metabolism": 0.04, "addiction": 0.04, "tolerance": 0.05},
        {"level": 5, "effect": "minecraft:slowness", "duration_s": 50, "amplifier": 2, "extra_effects": [], "cures": [], "side_effect": null, "side_duration_s": 0, "metabolism": 0.04, "addiction": 0.06, "tolerance": 0.08}
      ]
    }
  ]
}
```

**注意**：效果 id 必须是已注册的 `minecraft:*` 或模组效果；数据加载失败只会让该文档不生效（旧表保留），不会崩服。

---

## 3. `sar_rules.json`（结构 → 药物维度推断）

**路径**：`data/chemical/effects/sar_rules.json`。
**语义**：V7.4 起 **18 条规则 / 18 个效果维度**：前 8 个是 `drugs.json` 的剂量维度（保持原设计顺序），后 10 个是仅用于推断的类别（抗炎/止咳/抗胆碱/利尿/β 阻断/抗抑郁/抗癫痫/抗凝/降糖/局麻），**不写剂量行、不进 `drugs.json`**。结构匹配优先（分子图存在时用 `match`）；没有图时退回官能团标签（`tags`）。手写 `drugs.json` 条目永远胜出。无规则命中 = 全部等级 0 + `UNKNOWN`，不猜。除 aspirin / paracetamol / benzocaine / caffeine 四个教科书锚点外，V7.4 新增规则一律 `ESTIMATED`。

| 字段 | 一行说明 |
| --- | --- |
| `schema` / `kind` | 版本 / 类型（`sar`）。 |
| `dimensions[]` | 效果维度声明：`id`（必填）+ 可选 `label`。文档声明时定义完整维度集（替换）或追加缺失 id（数据包合并）；省略时保留 8 个剂量维度。`rules[].effects` 里的维度必须在此声明。 |
| `patterns` | 可复用子图定义（原子 `element`/`degree`/`implicit_h`、键 `order`/`orders`）。 |
| `rules[]` | 规则数组，按文件顺序匹配；V7.4 内置 18 条。 |
| `rules[].id` / `comment` / `reference` | 规则 id / 备注 / 文献锚点（如 `aspirin`），可为空。 |
| `rules[].confidence` | `LITERATURE` 或 `ESTIMATED`；新增类别全部 `ESTIMATED`，禁止把脚手架近似写成文献结论。 |
| `rules[].match` | 结构条件：`aromatic_rings` 最少芳环数、`min_atoms` 最少重原子数、`elements` 元素最少个数、`subgraphs` 必须全部命中的 `patterns` id。 |
| `rules[].tags` | 无图回退：`all` 全要、`any` 至少一个、`none` 都不能有（大小写不敏感）。 |
| `rules[].effects` | 维度 id → 等级 1–5；0 不写。18 个内置类别 id：`analgesic` `antipyretic` `anti_inflammatory` `antibiotic` `antihistamine` `anesthetic` `stimulant` `sedative` `hallucinogen` `antitussive` `anticholinergic` `diuretic` `beta_blocker` `antidepressant` `anticonvulsant` `anticoagulant` `hypoglycemic` `local_anesthetic`。 |
| `rules[].handwritten` | 物种 id → 手写药物 id 的映射；命中后该物种直接用手写条目，不再推断。 |

### 可运行示例：一条纯标签规则

```json
{
  "id": "example_phenol_analgesic",
  "comment": "Example only: a phenol tag gives a weak analgesic estimate. No literature claim.",
  "confidence": "ESTIMATED",
  "tags": {"all": ["phenol"], "any": ["hydroxyl", "aromatic"], "none": []},
  "effects": {"analgesic": 1}
}
```

（放进 `rules` 数组即可；`tags.all` 里的名字必须真的出现在物质官能团数据里。）

### 可运行示例：数据包追加一个维度 + 一条规则

`SarEngine.addRulesJson` 会把文档里的 `dimensions` 追加到当前维度集、把规则追加到当前规则表；`applyRulesJson` 则是整表替换（声明了 `dimensions` 就只保留声明的维度，因此替换文档必须声明它用到的所有维度）。

```json
{
  "dimensions": [{"id": "radiation", "label": "Radiation"}],
  "rules": [
    {
      "id": "example_radiation_probe",
      "confidence": "ESTIMATED",
      "tags": {"all": ["radioactive"]},
      "effects": {"radiation": 2}
    }
  ]
}
```

（内置表仍是 18 维；追加后 `dimensionCount()` 变成 19，`reload()` 恢复 18。SAR 维度只用于推断/展示，不在 `drugs.json` 里产生剂量行。）

---

## 4. `infection.json`（感染规则）

**路径**：`data/chemical/effects/infection.json`。
**语义**：触发概率/增幅、三级阈值、自然衰减、消毒与抗生素参数、症状表；`levels[]` 只写 1–3 级。

| 字段 | 一行说明 |
| --- | --- |
| `schema` / `kind` / `source` | 版本 / 类型（`infection`）/ 来源说明。 |
| `trigger.chance.blade` / `.chemical_burn` / `.other` | 剑斧伤 / 化学灼伤 / 其他伤害的感染概率（0–1）。 |
| `trigger.gain.min` / `.max` | 每次感染的感染度增量范围。 |
| `trigger.cooldown_ticks` | 各伤害类型的触发冷却（tick）。 |
| `thresholds` | 三个等级阈值（默认 `[25, 55, 85]`），必须严格递增。 |
| `decay.interval_seconds` / `decay.amount` | 每隔多少秒自然下降多少点。 |
| `symptom_interval_seconds` | 症状结算间隔（秒）。 |
| `disinfect.window_seconds` | 消毒后的免疫窗口（秒，默认 120）。 |
| `disinfect.chance_multiplier` | 窗口内感染概率乘数（0 = 完全免疫）。 |
| `disinfect.dose_g` | 每次消毒消耗的药液克数。 |
| `disinfect.substances[]` / `.flags[]` | 视为消毒剂的物质 id / 物质标志（任一命中即可）。 |
| `antibiotic.courses_by_level[]` | 各感染等级需要几个疗程（默认 1/2/3 剂）。 |
| `antibiotic.immune_seconds` | 痊愈后的免疫秒数（默认 30）。 |
| `chemical_burn_messages` | 识别“化学灼伤”的死亡消息 id 列表。 |
| `ignored_damage_types` | 永不触发感染的伤害类型 id 列表。 |
| `levels[].level` / `damage_hp_per_second` | 等级 / 每秒伤害。 |
| `levels[].effects[]` | 常驻效果数组，元素 `{effect, amplifier}`。 |
| `levels[].blindness_chance_per_symptom` / `.blindness_duration_s` | 每次症状的失明概率 / 失明秒数（可选）。 |

### 可运行示例：把感染调得更慢

```json
{
  "schema": 1,
  "kind": "infection",
  "source": "example pack: slower infection, otherwise shipped values",
  "trigger": {
    "chance": {"blade": 0.10, "chemical_burn": 0.05, "other": 0.01},
    "gain": {"min": 10, "max": 20},
    "cooldown_ticks": {"blade": 0, "chemical_burn": 200, "other": 20}
  },
  "thresholds": [30, 60, 90],
  "decay": {"interval_seconds": 60, "amount": 8},
  "symptom_interval_seconds": 2,
  "disinfect": {
    "window_seconds": 120,
    "chance_multiplier": 0.0,
    "dose_g": 5.0,
    "substances": ["hydrogen_peroxide", "iodine", "sodium_hypochlorite"],
    "flags": ["disinfectant"]
  },
  "antibiotic": {"courses_by_level": [1, 2, 3], "immune_seconds": 30},
  "chemical_burn_messages": ["chemical.chemical_burn", "chemical:chemical_burn"],
  "ignored_damage_types": ["in_fire", "on_fire", "lava", "drown", "freeze", "fall"],
  "levels": [
    {"level": 1, "damage_hp_per_second": 0.25, "effects": [{"effect": "minecraft:weakness", "amplifier": 0}]},
    {"level": 2, "damage_hp_per_second": 0.5, "effects": [{"effect": "minecraft:weakness", "amplifier": 0}, {"effect": "minecraft:slowness", "amplifier": 0}]},
    {"level": 3, "damage_hp_per_second": 1.0, "effects": [{"effect": "minecraft:weakness", "amplifier": 1}], "blindness_chance_per_symptom": 0.05, "blindness_duration_s": 10}
  ]
}
```

**注意**：示例里的 `ignored_damage_types` 是节选；完整限制请照抄内置文件，否则某些伤害会开始触发感染。

---

## 5. `materials.json`（容器材质）

**路径**：`data/chemical/apparatus/materials.json`。
**语义**：每台器材按 `apparatus` 映射解析外壳材质；未知器材/材质回落 `default`（玻璃）。

| 字段 | 一行说明 |
| --- | --- |
| `default` | 默认材质 id（缺省 `glass`）。 |
| `materials.<id>.max_pressure_difference_kpa` | 压差承受上限（kPa，超限走破坏/变形）。 |
| `materials.<id>.conductivity_w_mk` | 导热系数（W/(m·K)，用于热损倍率的参考）。 |
| `materials.<id>.transparent` | 是否透明（渲染/观察用）。 |
| `materials.<id>.blocks[]` | 建筑方块 id 列表（拿什么方块当外壳）。 |
| `materials.<id>.failure` | 失效方式：`shatter`（碎）或 `deform`（变形）。 |
| `apparatus.<apparatusId>` | 器材 id → 材质 id 的映射，未列出的用 `default`。 |

### 可运行示例：新增“copper”并给泵换壳

```json
{
  "default": "glass",
  "materials": {
    "glass": {
      "max_pressure_difference_kpa": 100.0,
      "conductivity_w_mk": 1.0,
      "transparent": true,
      "blocks": ["glass"],
      "failure": "shatter"
    },
    "copper": {
      "max_pressure_difference_kpa": 400.0,
      "conductivity_w_mk": 20.0,
      "transparent": false,
      "blocks": ["copper_block"],
      "failure": "deform"
    }
  },
  "apparatus": {
    "pump": "copper"
  }
}
```

**注意**：这是**整文件替换**语义，示例只列了两种材质；直接覆盖会让钢/特氟龙/陶瓷的映射消失（回落玻璃）。实际使用请在内置文件基础上加行，而不是丢掉其它材质。

---

## 6. `reactions/templates/*.json`（反应家族模板）

**路径**：`data/chemical/reactions/templates/<family>.json`，每个 `Family` 恰好一个文件、一个模板。
**语义**：模板只是“这一族反应长什么样”的文档化形状，不是已验证路线；必须通过质量/元素/电荷守恒校验才载入。

| 字段 | 一行说明 |
| --- | --- |
| `schema` | 文档版本，当前 `1`。 |
| `id` | 模板唯一 id（`[a-z0-9_]+`）。 |
| `name_en` / `name_zh` | 中英文家族名。 |
| `family` | 16 个家族之一：`esterification` / `saponification` / `nitration` / `sulfonation` / `halogenation` / `hydrolysis` / `hydrogenation` / `dehydration` / `oxidation` / `reduction` / `neutralization` / `precipitation` / `polymerization` / `cracking` / `complexation` / `combustion`。 |
| `reactants[]` / `products[]` | 反应物 / 产物数组，元素 `{id, coefficient}`；两边都不能空、系数 > 0、不能重复物种。 |
| `estimated_delta_g_kj_per_mol` | 标准吉布斯能变化的**游戏估算值**（kJ/mol）。 |
| `confidence` | 只能 `ESTIMATED`。 |
| `source` | 只能 `group-contribution`。 |
| `notes` | 作者备注；必须以估算声明开头，写明“不是文献热化学”。 |

### 可运行示例：替换酯化模板（保持 family 与文件名不变）

文件名 `data/chemical/reactions/templates/esterification.json`：

```json
{
  "schema": 1,
  "id": "tpl_esterification",
  "name_en": "Esterification",
  "name_zh": "酯化",
  "family": "esterification",
  "reactants": [
    {"id": "acetic_acid", "coefficient": 1},
    {"id": "ethanol", "coefficient": 1}
  ],
  "products": [
    {"id": "ethyl_acetate", "coefficient": 1},
    {"id": "water", "coefficient": 1}
  ],
  "estimated_delta_g_kj_per_mol": -4.2,
  "confidence": "ESTIMATED",
  "source": "group-contribution",
  "notes": "Game estimate (ESTIMATED), not literature thermochemistry."
}
```

**注意**：要**新增**第 17 个家族，不能只加文件；内置加载按 16 个 `Family` 逐一读取。新增模板走 `ReactionTemplateRegistry.loadJson(String, String, SpeciesLookup)`（见 [dev-extend-v1-v6.md](dev-extend-v1-v6.md)）。

---

## 7. `config/chemical/search.json`（联网搜索，默认关闭）

**路径**：`config/chemical/search.json`（首次使用命令时自动写出默认模板）。
**语义**：只有 `enabled` 与 `allow_network` 同时为 `true` 才会联网；否则永远离线。改完需重启服务器（本版本无热重载）。

| 字段 | 一行说明 |
| --- | --- |
| `enabled` | 是否启用搜索功能，默认 `false`。 |
| `allow_network` | 是否允许真正发起网络请求，默认 `false`。 |
| `provider` | 提供方 id，内置 `ddg_ia`（DuckDuckGo Instant Answer）。 |
| `endpoint` | 端点 URL；默认 `https://api.duckduckgo.com/`，可换自定义 JSON 端点。 |
| `max_results` | 单次结果上限，钳制到 1–20，默认 5。 |
| `timeout_ms` | 请求超时（毫秒），钳制到 1000–30000，默认 10000。 |

### 可运行示例：开启搜索

```json
{
  "enabled": true,
  "allow_network": true,
  "provider": "ddg_ia",
  "endpoint": "https://api.duckduckgo.com/",
  "max_results": 5,
  "timeout_ms": 10000
}
```

**注意**：文件缺失/损坏/字段越界都会回落默认值（`enabled=false`、`allow_network=false`），不会因为坏配置自动联网。搜索结果只是引用链接；采纳由 `/chemical knowledge adopt` 显式触发。

---

## 附：最常改错的三件事

1. 把 `data/chemical/...` 丢进 `world/datapacks/` 期待生效：**不会**。这些文件走类加载器。
2. 改 `materials.json`/`infection.json` 时只留自己关心的几行：**整文件替换**，未写的回落默认或校验失败，先复制内置文件再改。
3. 给模板写 `confidence: "LITERATURE"`：会被拒绝；模板只允许 `ESTIMATED` + `group-contribution`。
