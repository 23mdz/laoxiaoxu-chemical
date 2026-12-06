# ContentPack schema v3 (P4.4-1 / P4.4-2)

状态：P4.4-1（schema 与加载器）与 P4.4-2（运行时接入）实现于 worktree `p4-inorganic`，改动仅限 `com.chemical.content`、`com.chemical.reaction.sandbox`、`com.chemical.chemistry.ionic`、对应测试与本文档。
基线：`a9f9a9e`（content pack schema v3 and load report）。未 commit。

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

校验：`IonicJsonLoader` 的全部严格规则（必填字段、charge/kind 一致、元素非空、温度区间等）；包内跨文件重复 id 拒绝；与 bundled/base 离子目录冲突的 id 拒绝。加载阶段只看 `IonicRegistry.baseCatalog()`（`loadBuiltin/loadDirectory` 发布的数据）：另一 pack 已发布的 id 由运行时注册中心在 apply 时原子拒绝，因此热重载重新加载同一个包时不会把自己的离子误判成“已全局注册”。apply 成功后离子进入 `IonicRegistry` 的 pack overlay（`published()`/`catalog()` 可见，`baseCatalog()` 不变）。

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
- 没有运行时消费者的类别不写任何全局表：`ionic_reactions`/`equilibria` 仍只是声明（通过 `ContentPackRegistry` 可查）。P4.4-2 起 `electrolytes`、`sandbox_templates`、`chains` 分别进入 `IonicRegistry` overlay、`VesselSandboxRunner` 模板叠加与 `ContentPackRuntime` 查询（见第 5 节）。`ContentPackRegistry` 始终保留最近一个成功应用包的只读快照，供命令/GUI/测试审计。
- `ContentPackLoader.loadAndApply()` 无需改动：schema 判定沿用 `isSupported()`，v3 通过后由 `ContentPack.load` 走新类别。
- 热重载 `ContentReload` 无需改动：其计数只覆盖原有 v2 五类；v3 计数在 `ContentPackLoadReport` 中完整保留。
- apply 顺序（P4.4-2）：注册物质/反应 → `ContentPackRuntime.install(this)`（可失败，失败即回滚物质/反应）→ `ContentPackRegistry.install(this)`（只读快照）。因此重复 id 被拒绝时，`ContentPackRegistry` 仍指向上一个成功应用的包。

## 5. P4.4-2 运行时接入

### 5.1 `sandbox_templates` → `VesselSandboxRunner`

- `VesselSandboxRunner` 仍加载内置 `data/chemical/templates/sandbox.json`；在内置模板之上按 id 叠加 `ContentPackRuntime.sandboxTemplates()`：
  - pack 模板 id 与内置相同 → **覆盖**内置模板（保持内置中的位置）；
  - 新 id → 按内容包应用顺序**追加**。
- 缓存：`runtime()` 以 `ContentPackRuntime.generation()` 为键，内容包安装/重载/回滚后自动重建 `SandboxRuntime`，不会继续用旧模板。
- 查询 API：`VesselSandboxRunner.templates()`（有效模板按序）与 `findTemplate(id)`；调试命令/测试可直接枚举。
- 已知限制：新 id 的 pack 模板没有 mass-action 参数（`VesselSandboxRunner.PARAMETERS` 按内置 id 硬编码），会被 `SandboxRuntime` 以 `MISSING_THERMO` 报告并跳过；覆盖内置 id 的模板沿用该 id 的参数。模板级速率参数不属于 P4.4-1 数据格式，留给后续 schema。

### 5.2 `electrolytes` → `IonicRegistry`

- `IonicRegistry` 拆成 **base catalog**（`loadDirectory/loadBuiltin` 发布，`baseCatalog()`）+ **pack overlay**（`setPublished(Collection)`，`published()`）；`catalog()` 始终是两者合并后的有效目录。
- `setPublished` 整批原子替换：批内重复 id、shadow 内置 id 都在交换前拒绝；失败时 catalog 与 `generation()` 不变。
- `generation()` 单调递增（全量加载、publish、clear 都 +1）。`ContentPackRuntime` 观察到全量加载（如热重载里的 `IonicRegistry.loadBuiltin()`）会丢弃 pack 贡献，由 loader 在新鲜 base 上重新应用。
- 加载期冲突检查改为只看 `baseCatalog()`，跨包重复由运行时注册中心拒绝，保证同一个包可被热重载重新加载。

### 5.3 `chains` → `ContentPackRuntime` 查询

- `ContentPackRuntime.chains()`：已应用链（应用顺序）。
- `ContentPackRuntime.findChain(id)`：链声明（target / rawMaterials / steps / note）。
- `ContentPackRuntime.chainSteps(id)`：**有序步骤 id**（`Optional<List<String>>`）。
- `ContentPackRuntime.describeChains()`：命令/诊断用单行描述，例如 `chain p4_x target=water raw=[water] steps=[a, b]`（`ContentPackChain.summary()`）。
- 这些 API 是 `/chemical content ...` 命令与诊断输出的查询面；本次文件范围不含 `com.chemical.command`，实际命令子项留给后续任务接入。

### 5.4 原子性与重载

- 每个 pack 的安装先完成跨包重复检查（template / chain / electrolyte id），再 `IonicRegistry.setPublished`，最后一次性替换 `ContentPackRuntime` 快照；任一步抛错时前置状态不变。
- 同一目录重复 apply（`ContentReload`/`loadAndApply` 在热重载中会再次加载）按**替换该包自己的贡献**处理，不报重复；磁盘内容变化时也会得到新的模板/链/离子。
- 无 v3 内容的 v1/v2 包：安装为 no-op，不触碰模板/离子/链，也不 bump `IonicRegistry.generation()`。

## 6. 测试覆盖与实测结果

新增 `src/test/java/com/chemical/content/ContentPackV3Test.java`（22 个测试方法）：

- 清单：`CURRENT_SCHEMA=3`、schema 2 拒绝全部五个 v3 键、schema 1 拒绝 content、schema 3 接受十类并按序、未知 kind、schema 4 不支持、v3 路径穿越/绝对路径、v3 合并并集与低版本合并语义。
- 加载器：完整 v3 包成功且五类计数/`ContentPackRegistry` 可见、v2 声明 v3 键原子拒绝、电荷不平衡拒绝、元素不平衡拒绝、离子反应未知物种拒绝、平衡未知字段/缺 pKa/未知酸物种拒绝、模板未知产物拒绝、链未知步/target 不匹配拒绝、未知文档字段拒绝、非法离子文档拒绝、重复 id 拒绝、v3 包不触碰物质/反应表。

新增/更新测试（P4.4-2）：

- `src/test/java/com/chemical/content/ContentPackRuntimeTest.java`（7 个测试方法）：pack 模板被 `VesselSandboxRunner` 枚举（bundled id 覆盖、新 id 追加、数量/顺序）、覆盖模板真实改变 runner 执行结果（bundled 时 extent>0，覆盖成不可匹配槽后 `no sandbox reaction matched`，reset 后恢复）、electrolyte 进入 `IonicRegistry.catalog()` 但不进 `baseCatalog()`、链查询返回 target 与有序步骤、跨包重复 template/chain/electrolyte id 原子拒绝且首个包状态与 `ContentPackRegistry` 快照不变、同目录重复加载替换而不重复、v1 包不触碰运行时/离子 generation。
- `src/test/java/com/chemical/chemistry/ionic/IonicRegistryPublishTest.java`（5 个测试方法）：overlay 发布不改变 base、shadow bundled id 原子拒绝、批内重复拒绝、整批替换与清空、全量数据加载丢弃 overlay。
- `ContentPackV3Test` 的 `@BeforeAll/@AfterEach` 增加 `ContentPackRuntime.reset()`，避免 v3 电解质的 overlay 在测试间泄漏。

实测（2026-12-06，worktree `p4-inorganic`）：

```
.\gradlew.bat test --tests "com.chemical.content.*" --tests "com.chemical.reaction.sandbox.*" --tests "com.chemical.core.reaction.sandbox.*" --tests "com.chemical.core.sandbox.*" --tests "com.chemical.chemistry.ionic.*" --tests "com.chemical.core.electrolyte.*" --console=plain
BUILD SUCCESSFUL
```

`build/test-results/test` 汇总（27 个测试类，0 failures / 0 errors / 0 skipped）：

| 测试组 | tests | failures | errors |
|---|---|---|---|
| `com.chemical.content.*`（ContentPackManifest/V3/Validation/Reload/ReloadCommand/P39 + 新增 ContentPackRuntimeTest） | 87 | 0 | 0 |
| `com.chemical.chemistry.ionic.*`（IonicJsonLoader + 新增 IonicRegistryPublishTest） | 9 | 0 | 0 |
| `com.chemical.core.electrolyte.*` | 24 | 0 | 0 |
| `com.chemical.core.reaction.sandbox.*` | 24 | 0 | 0 |
| `com.chemical.core.sandbox.*` | 67 | 0 | 0 |
| `com.chemical.reaction.sandbox.*`（含 VesselSandboxRunnerTest） | 4 | 0 | 0 |
| **合计** | **215** | **0** | **0** |

## 7. 未完成 / 后续

- `ionic_reactions`/`equilibria` 仍无运行时消费者（只做加载校验与 `ContentPackRegistry` 可见）：电解平衡求解器仍只读内置平衡表，属于后续任务。
- 新 id 的 pack sandbox template 没有 mass-action 参数（见 5.1 已知限制）；模板级速率参数需要 schema 扩展。
- `/chemical content chains` 命令子项（`com.chemical.command`）不在本次文件范围；`ContentPackRuntime.describeChains()/chainSteps()` 已提供查询面。
- 本改动不改 `docs/p3/*` 等历史文档；它们是当时 schema v2 的记录。
- 未 commit。改动：`com.chemical.content`（`ContentPack`、`ContentPackChain`、新增 `ContentPackRuntime` 等）、`com.chemical.reaction.sandbox.VesselSandboxRunner`、`com.chemical.chemistry.ionic.IonicRegistry`、对应测试与本文档。
