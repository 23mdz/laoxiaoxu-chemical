# 开发者扩展指南：V1–V6 新增扩展点（L3）

> 读者：写 Java、要复用/扩展 Chemical 的模组作者。
> 兼容承诺看 [ApiVersion.java](../src/main/java/com/chemical/api/ApiVersion.java)：稳定面 = `com.chemical.api` 的全部公共类型 + `com.chemical.core.*.*Api` 的嵌套契约（`SpeciesApi`、`StreamApi`、`FlowsheetApi`）。`core.impl`、`chemistry`、`reaction` 等实现类**不承诺**跨版本兼容。
> 本页四个扩展点分三类：真 SPI（`SearchProvider`）、纯 Java 扩展 API（`ReactionTemplateRegistry`、`AutoSpeciesRegistry`）、数据 + API（`HazardClassifier`）。示例都能在仓库测试树找到对应实现；找不到自动化测试的会明确标注。

---

## 0. 现状总表

| 扩展点 | 类型 | 入口 | 自动发现 | 当前状态 |
| --- | --- | --- | --- | --- |
| `SearchProvider` | 接口（`core.search`） | 实现 4 个方法，传给 `SearchService` | 否（命令层固定用 `DdgProvider`） | 接口 + 假 provider 测试已存在；换后端要改命令层装配 |
| `HazardClassifier` | 纯 Java 类（`chemistry.hazard`） | `classify(...)` / `applyRulesJson(...)` | 数据文件 + 显式调用 | 已可用；规则仍是内置 18 条 |
| `ReactionTemplateRegistry` | 静态注册表（`chemistry.template`） | `loadJson(...)` / `reload(Collection)` | 否 | 已可用；新增第 17 个家族不受内置 16 文件枚举限制 |
| `AutoSpeciesRegistry` | 实例 API（`core.species`） | `new AutoSpeciesRegistry(base)` + `registerProducts(run)` | 否 | 已可用；`Unnamed <formula>` 名称，物性 ESTIMATED/UNKNOWN |
| 真正的 `DeviceModelProvider` / `PropertyProvider` SPI | SPI（`com.chemical.api`） | `META-INF/services` 或 `ApiExtensions.register*` | 是（ServiceLoader） | 已有可运行示例 `src/test/java/com/chemical/api/ApiUsageExample.java` |

**javadoc 发布**：仓库当前**没有** `javadoc` jar 任务（`build.gradle` 未配置），所以 L3 的“发布 javadoc”尚未落地；本页就是当前事实来源。生成参考可用 IDE 或 `./gradlew javadoc`（未在本轮验证）。

---

## 1. `SearchProvider`：接入一个检索后端

契约（全文见 [SearchProvider.java](../src/main/java/com/chemical/core/search/SearchProvider.java)）：

- `id()` / `displayName()`：稳定 id 与展示名；
- `search(query, limit)`：**任何失败都返回空列表，不抛异常**；URL 必须是绝对 `http(s)`；
- `lastFailureReason()`：失败原因，仅诊断用；
- 实现除失败原因外无状态，可从后台线程调用。

```java
import com.chemical.core.search.SearchProvider;
import com.chemical.core.search.SearchResult;
import java.util.List;

/** Example: a custom endpoint that returns JSON. Never throws; empty list on failure. */
public final class MyEndpointProvider implements SearchProvider
{
    @Override
    public String id() { return "example.endpoint"; }

    @Override
    public String displayName() { return "Example Endpoint"; }

    @Override
    public List<SearchResult> search(String query, int limit)
    {
        // (1) validate query/limit, (2) HTTP on a worker thread with the configured
        // timeout, (3) map the response to SearchResult with absolute URLs.
        // Any failure path: remember the reason and return List.of().
        return List.of();
    }
}
```

装配到搜索门：

```java
SearchConfig config = SearchConfig.load(Path.of("config/chemical/search.json"));
SearchProvider provider = new MyEndpointProvider();
SearchService service = new SearchService(config, provider, new KnowledgeStore(Path.of("config/chemical/knowledge.json")));
```

**限制（重要）**：命令层 `SearchCommands.service()` 目前硬编码 `new DdgProvider(config)`，没有 provider 注册表；要真正替换后端，需要改这一段或在自己的附属模组里直接构造 `SearchService` 使用（纯 Java，可无 Minecraft 启动测试）。接口本身没有 `ServiceLoader` 约定，不要假设放一个 services 文件就会被发现。

**测试参考**：`src/test/java/com/chemical/core/search/SearchReviewGateTest.java`（假 provider + 审核门）、`SearchConfigTest.java`、`SearchUrlTest.java`。

---

## 2. `HazardClassifier`：加规则或替换规则集

这是纯 Java 的分类器，输入 `Substance`（+ 可选手写 `HazardAnnotation`），输出 `HazardAssessment`。规则优先文件顺序，第一条命中；手写字段非空即胜出；都没有 = `UNKNOWN`。

运行时加一组规则（规则 JSON 结构与 [data-pack-v1-v6.md](data-pack-v1-v6.md) §1.2 相同）：

```java
import com.chemical.chemistry.hazard.HazardAssessment;
import com.chemical.chemistry.hazard.HazardClassifier;

HazardClassifier.applyRulesJson("""
{
  "schema": 1,
  "rules": [
    {
      "id": "example_solvent",
      "match": { "formula_regex": "^C6H6$" },
      "output": {
        "corrosive": 0, "flammable": 3, "toxic": 2, "reactive": 0,
        "toxic_class": "systemic_poison", "route": "inhale", "confidence": "ESTIMATED"
      }
    }
  ]
}
""", "example-mod");

HazardAssessment assessment = HazardClassifier.classify(substance);
int toxic = assessment.toxicLevel();      // -1 when UNKNOWN (HazardAssessment.UNKNOWN_LEVEL)
boolean known = assessment.isKnown();     // false means "no honest answer"
```

**不变量**：没有条件的规则会被拒绝；手写数据永远优先；`classify(null)` 返回 `UNKNOWN`；坏 JSON 抛异常而不是静默变成“全命中”。规则 id 只用于诊断，不参与匹配。`applyRulesJson` 是**全量替换**，调用前请把内置 18 条一起带上，或先用 `ruleIds()` 做基线校验。

**测试参考**：`src/test/java/com/chemical/chemistry/hazard/HazardClassifierTest.java`（20 条教科书锚点 + 优先级）。

---

## 3. `ReactionTemplateRegistry`：新增一条反应家族模板

模板是文档化的“家族形状”，必须通过质量/元素/电荷守恒；`confidence` 只能 `ESTIMATED`、`source` 只能 `group-contribution`。内置 16 个文件按 `Family` 枚举逐一读取，所以**新增模板走 API，不要只加文件**。

```java
import com.chemical.chemistry.template.ReactionFamilyTemplate;
import com.chemical.chemistry.template.ReactionTemplateRegistry;

String document = """
{
  "schema": 1,
  "id": "tpl_example_ester",
  "name_en": "Example ester",
  "name_zh": "示例酯化",
  "family": "esterification",
  "reactants": [{"id": "acetic_acid", "coefficient": 1}, {"id": "ethanol", "coefficient": 1}],
  "products": [{"id": "ethyl_acetate", "coefficient": 1}, {"id": "water", "coefficient": 1}],
  "estimated_delta_g_kj_per_mol": -4.2,
  "confidence": "ESTIMATED",
  "source": "group-contribution",
  "notes": "Game estimate (ESTIMATED), not literature thermochemistry."
}
""";

int loaded = ReactionTemplateRegistry.loadJson(document, "example-mod");
ReactionFamilyTemplate template = ReactionTemplateRegistry.find("tpl_example_ester").orElseThrow();
int producing = ReactionTemplateRegistry.producing("ethyl_acetate").size();
```

**要点**：
- 需要守恒校验时用 `loadJson(json, source, SpeciesLookup)`；`SpeciesLookup` 用活的物质表（游戏命令）或内置测试数据。
- `reload()` 把快照恢复成内置 16 条；`reload(Collection)` 用给定快照整体替换；重复 id 会抛异常，不会半更新。
- 模板 id 必须唯一；`family` 必须是 16 个枚举之一（新家族要改代码，不能只改数据）。
- 模板只是候选，调用方必须保留 `verified=false / feasibility=UNKNOWN` 的标注。

**测试参考**：`src/test/java/com/chemical/chemistry/template/ReactionTemplateRegistryTest.java`。

---

## 4. `AutoSpeciesRegistry`：让沙盒产物进入物种表

把一次结构变换的产物自动登记成 `chem:auto:<sha256-prefix>` 物种，后续变换就能把它当反应物用。守恒/价态失败时整批拒绝，绝不半提交。

```java
import com.chemical.core.species.AutoSpeciesRegistry;
import com.chemical.core.species.AutoSpeciesRegistry.Registration;
import com.chemical.core.sandbox.Product;
import com.chemical.core.sandbox.TransformationRun;
import com.chemical.core.species.SpeciesApi.SpeciesCatalog;

AutoSpeciesRegistry auto = new AutoSpeciesRegistry(baseCatalog); // baseCatalog = 手写物种表
TransformationRun run = auto.registerProducts(rawRun);          // 全有或全无

if (run.hasFailures())
{
    // 用 run.violationKinds() 报告守恒/价态/模板错误，不要吞掉。
    return;
}
for (Product product : run.registeredProducts())
{
    product.speciesId().flatMap(auto::name).ifPresent(name -> System.out.println(name));
}
SpeciesCatalog chained = auto.catalogSnapshot(); // 下一次变换的输入
```

**不变量**：
- 手写目录已有的 canonical key 不会重复登记（返回 `BASE_CATALOG`）；同一结构重复登记是幂等的（`EXISTING`）；
- 自动物种只带计算/估算数据：摩尔质量是“由图计算”，密度是 ESTIMATED，**不写任何吉布斯/焓数据**（缺失 = UNKNOWN，诚实）；
- 非线程安全：`register` 与快照都在拥有沙盒运行的服务端线程上做。

**测试参考**：`src/test/java/com/chemical/core/sandbox/AutoSpeciesRegistryTest.java`（注意历史包位置在 `core.sandbox`，类本身在 `core.species`）。

---

## 5. 依赖方向与可运行性

四层依赖只许向下：`sim`（纯内核）→ `core`（纯 Java 契约）→ `apparatus/chemistry`（MC 适配）→ `blockentity/client`（世界层）。

- 新增 V1–V6 的 5 个包全部满足“不 import Minecraft”：
  `com.chemical.core.effect`、`com.chemical.core.search`、`com.chemical.chemistry.hazard`、`com.chemical.chemistry.template`、`com.chemical.reaction.generator`（本轮逐一 grep 验证，见 `docs/quality-platform.md` §2）。
- 门禁测试：`src/test/java/com/chemical/api/CoreNoMinecraftTest.java` 扫描 core 源集，禁止 `net.minecraft` / `com.mojang` 引用；新增 core 代码要过它。
- 纯 Java 扩展点（本页 §1–§4）都能在无游戏启动的 JUnit JVM 里跑；带 `net.minecraft` 的装配代码不能。

**验证命令**：

```bash
./gradlew test --tests "com.chemical.chemistry.hazard.HazardClassifierTest"
./gradlew test --tests "com.chemical.core.search.*"
./gradlew test --tests "com.chemical.api.CoreNoMinecraftTest"
```

（本轮只验证了 `compileJava`；上述定向测试未重跑，见 [quality-platform.md](quality-platform.md) §5。）

---

## 6. 还没做的扩展面（别按设计文档假设存在）

| 设计文档目标 | 当前现实 |
| --- | --- |
| 约 8 个 SPI 家族（`HazardProvider`、`ReactionRuleProvider`、`UnitOpBehaviorProvider`、`IndicatorProvider`、`RecipeConditionProvider`、`IncidentHook`） | **不存在**；危害/模板/自动物种是类 API + 数据，不是 SPI |
| 反应前/后、收敛、事故的事件钩子 | 未实现 |
| japicmp 二进制兼容 CI | 未接入 |
| 每个 SPI 的示例插件 + 版本兼容矩阵 | 只有 `ApiUsageExample`（DeviceModel/Property 两个） |
| javadoc 发布 | 未配置 |
