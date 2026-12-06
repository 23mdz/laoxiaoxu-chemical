# ContentPack schema v3 (P4.4-1)

状态：实现于 worktree `p4-inorganic`，改动仅限 `com.chemical.content`、其测试与本文档。
基线：`24522d9`（p4.3 HCl/bleach sandbox templates）。未 commit。

## 1. 版本与兼容矩阵

`ContentPackManifest.CURRENT_SCHEMA = 3`（原 2）。

| schema_version | 可声明 content kinds | 是否受支持 |
|---|---|---|
| 1 | 无 `content` 段（只做删除清单） | 是 |
| 2 | v2 五类：`substances`、`functional_groups`、`reaction_templates`、`reactions`、`routes` | 是 |
| 3 | v2 五类 + v3 五类：`ionic_reactions`、`electrolytes`、`equilibria`、`sandbox_templates`、`chains` | 是 |
| > 3 | 解析但不支持；加载器拒绝，不崩溃 | 否 |

规则：

- schema 1 带 `content` 段仍然被拒绝（原有行为不变）。
- schema 2 清单**不得**声明 v3 新键：报 `content kind '...' requires schema_version >= 3`。
- schema 3 可声明并合并全部十类；v2 清单的行为与 2 完全一致（v2 内容路径、删除列表、合并语义均未变）。
- schema > 3 依旧走 `isSupported() == false` 的拒绝路径。
- 未知 content kind 在任意 schema 下都拒绝（`unknown content kind '...'`）。
- 缺失 `schema_version` 时默认取 `CURRENT_SCHEMA`，即现在是 3。

合并（`ContentPackManifest.merge`）：各 kind 的路径按声明顺序求并集、去重；允许合并结果保留较低 schema_version（沿用 v1+v2 的既有规则，测试 `mergeKeepsV2ContentWhenCombiningWithAV1Manifest` 未变）。因此 v2 与 v3 清单合并后 `schemaVersion` 可能为 2 却携带 v3 路径；**只有实际被某个清单声明的文件才按该清单自己的 `schema_version` 校验**。合并结果不会再次作为“声明”被解析，`ContentPack.load` 只解析包目录里的单个 `content_pack.json`。

路径校验（所有 schema 共用）：必须为相对路径、不能是绝对路径、不能有 `..` 段、不能含控制字符、不能使用盘符；文件系统层再由 `ContentPack` 校验越界/symlink 逃逸、存在性与大小。

## 2. 清单格式

```json
{
  "schema_version": 3,
  "disabled": [],
  "removed": [],
  "content": {
    "ionic_reactions":   ["ionic_reactions.json"],
    "electrolytes":      ["ions.json"],
    "equilibria":        ["equilibria.json"],
    "sandbox_templates": ["sandbox_templates.json"],
    "chains":            ["chains.json"]
  }
}
```

所有路径相对清单自身目录。限额不变：每包最多 256 个文件、单文件 ≤ 1 MiB、每 kind 最多 2000 条（`ContentPack.MAX_FILES_PER_PACK/MAX_FILE_BYTES/MAX_CONTENT_ENTRIES`）。

## 3. v3 五类的格式与校验

### 3.1 `electrolytes`

复用现有离子描述符格式（与 `data/chemical/electrolytes/ions.json` 相同），由 `IonicJsonLoader.parse` 严格解析：

```json
{
  "schema": 1,
  "ions": [
    {
      "id": "hydrogen_ion",
      "formula": "H",
      "display_formula": "H+",
      "charge": 1,
      "kind": "CATION",
      "aqueous": true,
      "elements": {"H": 1},
      "source": "CRC Handbook/NIST (initial game data)",
      "valid_temperature_k": [273.15, 373.15],
      "note": "proton"
    }
  ]
}
```

校验：`IonicJsonLoader` 的全部严格规则（必填字段、charge/kind 一致、元素非空、温度区间等）；包内跨文件重复 id 拒绝；与已发布的 `IonicRegistry` 目录冲突的 id 拒绝。**当前不发布到 `IonicRegistry`**（该目录只有 `loadDirectory/loadBuiltin` 的整目录发布语义，本次范围不允许改 `chemistry.ionic` 包），因此离子数据只在包内参与 `equilibria`/`ionic_reactions` 的交叉校验，并通过 `ContentPackRegistry.electrolytes()` 可查。

### 3.2 `equilibria`

对应 `src/main/resources/schema/acid_base.schema.json` 的字段：

```json
{
  "schema": 1,
  "equilibria": [
    {
      "id": "acetic_acid_dissociation",
      "acid": "acetic_acid",
      "conjugate_base": "acetate",
      "type": "acid",
      "strength": "weak",
      "pka": 4.756,
      "enthalpy_kj_mol": -0.4,
      "reference_temperature_k": 298.15,
      "valid_temperature_k": [273.15, 373.15],
      "source": "CRC Handbook/NIST (initial game data)",
      "note": "CH3COOH <=> CH3COO- + H+"
    }
  ]
}
```

校验：

- 文档必须是 `{"schema":1,"equilibria":[...]}`；`schema` 可省略，出现时必须为 1；未知文档字段拒绝。
- 必填 `id`、`acid`、`type`（`acid`/`base`）、`strength`（`strong`/`weak`）、`valid_temperature_k`（两个 > 0 的数，max ≥ min）、`source`。
- `pka`、`enthalpy_kj_mol`、`reference_temperature_k`、`conjugate_base`、`note` 可选；出现时分别要求有限数、> 0 K、非空串。
- 比 JSON schema 更严的一点：`weak` 必须给 `pka`（否则求解器无法使用该平衡；错误信息 `weak equilibrium '...' needs a finite pKa`）。
- `acid`/`conjugate_base` 必须能在“包内物质 + 包内离子 + 全局物质表 + 全局离子目录”中解析；未知物种拒绝。
- 包内重复 `id` 拒绝。

### 3.3 `ionic_reactions`

离子级反应声明（目前没有离子反应运行时注册表，因此只校验与计数）：

```json
{
  "schema": 1,
  "ionic_reactions": [
    {
      "id": "strong_acid_base_neutralization",
      "name_en": "Strong acid/base neutralisation",
      "name_zh": "强酸强碱中和",
      "note": "H+ + OH- -> H2O",
      "inputs":  [{"species": "hydrogen_ion", "coefficient": 1},
                  {"species": "hydroxide", "coefficient": 1}],
      "outputs": [{"species": "water", "coefficient": 1}]
    }
  ]
}
```

校验：

- 必填 `id`、非空 `inputs`/`outputs`；每项必须恰为 `{"species": string, "coefficient": >0 finite}`，未知字段/重复物种/空数组拒绝。
- `species` 必须解析为包内或全局离子描述符，或已知物质（物质按 `FormulaParser` 元素组成、电荷按 0 处理；带电荷的离子必须走 `electrolytes`）。未知物种拒绝。
- 必须元素守恒（容差 1e-6）且净电荷守恒（容差 1e-9）；否则报 `not element/charge balanced`。
- 包内重复 `id` 拒绝。

### 3.4 `sandbox_templates`

复用现有能力模板格式（与 `data/chemical/templates/sandbox.json` 相同），由 `TemplateJsonLoader.parse` 严格解析：

```json
{
  "schema": 1,
  "templates": [
    {
      "id": "p4_strong_acid_base_water",
      "family": "ACID_BASE",
      "slots": [
        {"key": "acid", "role": "REACTANT", "capabilities": ["STRONG_ACID"], "stoichiometry": 1},
        {"key": "base", "role": "REACTANT", "capabilities": ["STRONG_BASE"], "stoichiometry": 1}
      ],
      "products": [{"species": "water", "stoichiometry": 1}]
    }
  ]
}
```

校验：`TemplateJsonLoader` 的严格规则（family/role/capability 枚举、slot key 唯一、正值化学计量等）；包内跨文件重复 `id` 拒绝；每个固定产物 `species` 必须是包内或全局已知物质。

### 3.5 `chains`

沙盒模板的有序链（route 的沙盒版本）：

```json
{
  "schema": 1,
  "chains": [
    {
      "id": "p4_brine_bleach_chain",
      "name_en": "Brine to bleach",
      "name_zh": "盐水制漂白液",
      "target": "sodium_hypochlorite",
      "raw_materials": ["sodium_chloride", "water"],
      "steps": ["p4_brine_electrolysis", "p4_bleach_formation"],
      "note": "same-vessel chain"
    }
  ]
}
```

校验：必填 `id`、`target`、非空 `steps`；`raw_materials` 可选；`target`/`raw_materials` 必须是已知物质；每个 `step` 必须是**同一包内** `sandbox_templates` 声明的模板 id；`target` 必须出现在最后一个模板的固定产物中。能力型输入无法在没有实际容器库存时校验逐步连通性，故只校验上述关系（文档中已注明）。包内重复 `id` 拒绝。

## 4. 加载、原子性与 LoadReport

- `ContentPack.load(directory)` 先完成全部解析/校验，再 `apply()` 原子注册物质与反应；v3 五类在 `load` 阶段严格解析，**任何一条错误都会让整包被拒**，全局表与 `ContentPackRegistry` 不受影响。
- `ContentPackLoadReport` 新增常量与 `loadedCounts` 计数：`IONIC_REACTIONS`、`ELECTROLYTES`、`EQUILIBRIA`、`SANDBOX_TEMPLATES`、`CHAINS`。v3 包若声明了这些内容，报告里必定非零（`summary()` 在存在 v3 内容时追加对应计数），满足“不得静默忽略”。
- 没有全局运行时注册表的类别不写任何全局表：`electrolytes` 不进 `IonicRegistry`，`sandbox_templates` 不进 `TemplateRegistry`，`ionic_reactions`/`equilibria`/`chains` 无注册表。它们通过 `ContentPackRegistry.electrolytes()/equilibria()/ionicReactions()/sandboxTemplates()/chains()` 暴露给命令/GUI/测试，便于后续 P4.4/P4.5 接入运行时。
- `ContentPackLoader.loadAndApply()` 无需改动：schema 判定沿用 `isSupported()`，v3 通过后由 `ContentPack.load` 走新类别。
- 热重载 `ContentReload` 无需改动：其计数只覆盖原有 v2 五类；v3 计数在 `ContentPackLoadReport` 中完整保留。

## 5. 测试覆盖与实测结果

新增 `src/test/java/com/chemical/content/ContentPackV3Test.java`（22 个测试方法）：

- 清单：`CURRENT_SCHEMA=3`、schema 2 拒绝全部五个 v3 键、schema 1 拒绝 content、schema 3 接受十类并按序、未知 kind、schema 4 不支持、v3 路径穿越/绝对路径、v3 合并并集与低版本合并语义。
- 加载器：完整 v3 包成功且五类计数/`ContentPackRegistry` 可见、v2 声明 v3 键原子拒绝、电荷不平衡拒绝、元素不平衡拒绝、离子反应未知物种拒绝、平衡未知字段/缺 pKa/未知酸物种拒绝、模板未知产物拒绝、链未知步/target 不匹配拒绝、未知文档字段拒绝、非法离子文档拒绝、重复 id 拒绝、v3 包不触碰物质/反应表。

实测（2026-12-06，worktree `p4-inorganic`）：

```
.\gradlew.bat test --tests "com.chemical.content.*" --console=plain
BUILD SUCCESSFUL
EXIT=0
```

`build/test-results/test` 汇总：

| 测试类 | tests | failures | errors |
|---|---|---|---|
| ContentPackManifestTest | 18 | 0 | 0 |
| ContentPackV3Test | 22 | 0 | 0 |
| ContentPackValidationTest | 21 | 0 | 0 |
| ContentReloadCommandTest | 4 | 0 | 0 |
| ContentReloadTest | 7 | 0 | 0 |
| P39ContentPackDataTest | 8 | 0 | 0 |
| **合计** | **80** | **0** | **0** |

## 6. 未完成 / 后续

- v3 五类尚无运行时消费者：`IonicRegistry`、`TemplateRegistry`、电解平衡求解器仍只读内置数据。接入属于 P4.4 后续或 P4.5。
- 本改动不改 `docs/p3/*` 等历史文档；它们是当时 schema v2 的记录。
- 未 commit。只改了 `com.chemical.content`（`ContentPack`、`ContentPackManifest`、`ContentPackLoadReport`、`ContentPackRegistry` 及新增的 `ContentPackJson`、`ContentPackIonicReaction`、`ContentPackEquilibrium`、`ContentPackChain`）、`src/test/java/com/chemical/content` 与本文档。
