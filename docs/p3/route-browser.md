# P3.6-4 反应路线浏览器（Route Browser）

> 状态：已实现。纯 Java 路线发现 API + `/chemical routes` 命令 + 可选 JEI 类别 + 客户端路线
> 界面（手册入口）+ JUnit/命令/客户端冒烟测试。数据文件（`data/chemical/reactions/**`）只读，
> 未新增/修改任何反应；未改 `core/sandbox` 实现、既有红石/手册行为。

## 1. 目标与原则

P3.6 的多通道反应系统是**开放网络**：同一底物可以并行多条通道，条件（温度、溶剂、pH、官能团、
催化剂活性、相态）决定哪些通道真正运行。路线浏览器要回答的问题是：

- 从一组原料出发，**能不能**、以及**用哪些步骤**得到目标物质？
- 每一步需要什么条件/催化剂？中间体是什么？有没有替代路线？

因此本实现：

1. 从 `ReactionRegistry` 的实际反应数据构图（普通单通道反应 + 每条 `channels` 通道 + 可逆反应的
   逆向基元步），**不写死任何路线列表**；
2. 路线数、步数、搜索节点都有上限，结果确定且去重；
3. 纯 Java（无 Minecraft 依赖），服务端命令、客户端界面、JEI、JUnit 共用同一套代码；
4. 条件只做**声明窗口过滤**，不假装能同时满足整条路线的所有运行条件（见 §8 限制）。

## 2. 包与 API

新包 `com.chemical.reaction.route`：

| 类型 | 职责 |
| --- | --- |
| `RouteStep` | 一个动力学步骤：父反应/通道/方向（`FORWARD`/`REVERSE`）、有效输入输出（逆向时两侧互换）、催化剂、焓变、`RouteConditions`。`id()` 为 `reaction` 或 `reaction#channel`；`displayId()` 逆向加 `(reverse)`。 |
| `RouteConditions` | 步骤的条件窗口：温度区间（父反应 ∩ 通道）、pH、压力、溶剂、官能团、最低催化剂活性、毒物/再生、相态、装置 flags。`summary()` 输出英文摘要，`allowsTemperature()`/`allowsPh()` 供过滤。 |
| `Route` | 一条完整路线：`target`、依赖顺序的 `steps`、`rawMaterials`（路线自己不再生产、需要外部提供的输入）、`intermediates`（路线内部生产又消耗的物质）、`products`、`catalysts`。 |
| `RouteFilter` | 调用方实际能提供的环境：温度、pH、溶剂、装置 flags。每一步必须与声明窗口兼容；未声明窗口的步骤总是通过。 |
| `RouteQuery` | 查询参数：目标、`maxSteps`（默认 4，上限 12）、`maxRoutes`（默认 20，上限 200）、原料集合、过滤器。`rawMaterials` 为空时使用网络推导的自然根集合；非空时**以调用方集合为准**。 |
| `RouteResult` | 结果 + 状态：`FOUND` / `TARGET_IS_RAW_MATERIAL` / `NO_ROUTE` / `UNKNOWN_TARGET`；带 `truncated`（是否撞上步数/路线/节点上限）和实际使用的根集合。 |
| `RouteBrowser` | 构图与查询入口：`of(Collection<Reaction>)`、`fromRegistry()`、`naturalRawMaterials()`、`producibleSpecies()`、`routes(RouteQuery)`、`interestingTargets(maxSteps, maxRoutes, limit)`（给 UI/JEI 的有界目标列表）。 |
| `RouteReport` | 命令用纯文本渲染（可单测），每条路线按物质→步骤→物质列出条件与催化剂。 |

```java
RouteBrowser browser = RouteBrowser.fromRegistry();          // 或 of(任意反应集合)
RouteResult result = browser.routes(RouteQuery.of("ethyl_acetate")
        .withMaxSteps(6)
        .withMaxRoutes(30)
        .withRawMaterials(browser.naturalRawMaterials())    // 精确原料集合；留空=自动推导
        .withFilter(new RouteFilter(80.0, null, null, Set.of("REACTOR"))));
for (Route route : result.routes())
    System.out.println(route.stepCount() + " steps: " + route.summaryText());
```

## 3. 图模型与算法

- **超边**：每个动力学步骤 `输入集合 → 输出集合`。普通反应一条；多通道反应每条通道一条；可逆
  反应额外生成一条逆向超边（产物当输入、输入当产物，焓变取反）。单元操作（`op != none`）不参与
  路线（它们不是化学转化）。
- **生产索引**：`output substance -> [steps]`，步骤按稳定 id 排序，保证确定性。
- **自然根集合**：被至少一个正向步骤生产的物质之外的物种（任何步骤都不会生成的底物），由数据
  推导。调用方也可显式传入原料集合；此时路线只允许从这些原料开始。
- **反向 DFS**：从目标出发枚举生产者的每个输入子路线，合并成步骤集合；同一路线中步骤不重复，
  总步数 ≤ `maxSteps`；按步骤 id 集合去重，合并时按“根或已产出的物质”贪心做依赖排序。
- **上限与确定性**：每个递归层最多保留 `maxRoutes` 条候选，单次查询最多探索 200 000 个节点
  （`NODE_BUDGET`，防止恶意/超大数据包卡死）；最终结果按（步数, 步骤 key）排序。撞上限时
  `RouteResult.truncated() == true`，命令会明确提示。
- **可逆反应**：逆向基元步是图中独立边，所以 `ethyl_acetate + water --(esterification reverse)-->
  ethanol` 这类路线会被找到并标明 `(reverse)`；不会把可逆反应当成只能正向。

## 4. 条件过滤语义

`RouteFilter` 逐步骤过滤（不是要求整条路线共用同一温度）：

- `temperatureC`：步骤声明窗口必须包含该温度；
- `ph`：步骤声明了非平凡 pH 窗口时必须包含该 pH；未声明则通过；
- `solvent`：步骤声明了溶剂集合时必须包含该溶剂（大小写不敏感）；未声明则通过；
- `availableVesselFlags`：步骤需要的装置 flags 必须全部在调用方集合中。

过滤失败只会剪掉该步骤，可能让路线改走替代步骤，或（无替代时）返回 `NO_ROUTE`。这符合运行期
引擎的条件筛选语义，但**不**验证同一容器能否在一条路线的不同步骤之间切换条件（§8）。

## 5. 命令：`/chemical routes <target> [maxSteps]`

控制台 / RCON / 命令方块 / 玩家均可用（父节点权限 2；不调用 `getPlayerOrException()`）：

```
/chemical routes ethyl_acetate
/chemical routes ethyl_acetate 6
/chemistry routes aniline 4
```

输出示例（每次最多打印 3 条路线，其余只计数；`maxSteps` 默认 4，范围 1–12）：

```
routes to ethyl_acetate: 7
route 1: 2 step(s), raw materials: ethanol, acetic_acid
  1. ethanol 46 g + acetic_acid 60 g -> esterification -> ethyl_acetate 88 g + water 18 g
     conditions: 60-100 C; flags REACTOR
     catalysts: sulfuric_acid 1 g
  intermediates: ...
```

- 目标不存在：`unknown target X: no reaction in the network consumes or produces it`
- 目标是本次查询的原料：`X is a raw material of this query: it has no production route`
- 有目标但无路：`no route to X from the current raw materials in <= N step(s)`
- 路线内每步显示有效输入 → 步骤 id（通道含 `#channel`，逆向含 `(reverse)`）→ 输出，并给出条件
  摘要、催化剂清单、可逆标记和路线原料/中间体。

## 6. JEI（可选）

`compat/jei/ChemicalJeiPlugin` 新增第三个类别 “Reaction Routes / 反应路线”：

- 每个有路线的目标一页，页面显示目标、路线数、前两条路线摘要、首条路线的原料、逐步条件、步骤/
  通道 id 与催化剂；
- 页面由 `RouteBrowser.fromRegistry()` 在 JEI 注册阶段计算一次，最多 80 个目标、每目标最多 3 条
  路线（有界，避免 JEI 启动卡顿）；
- JEI 是 `compileOnly` 可选依赖：插件类只在 JEI 存在时被 `@JeiPlugin` 扫描加载；JEI 缺失时模组
  完全不引用该类，不影响启动。计算异常会记录日志并返回空类别，不会让 JEI/游戏崩溃。

## 7. 客户端界面

- 入口：**化学实验手册**（`GuideScreen`）标题栏右侧新增 “Routes / 反应路线” 按钮，打开
  `RouteScreen`；原有两章 7 页保持不变。
- `RouteScreen`（`client/RouteScreen.java`）：
  - 左侧选择目标（按路线数降序的 30 个目标内循环），按钮切换目标/路线；
  - 路线区域显示：原料、中间体、催化剂行；按依赖顺序的步骤树
    `1. 输入 → 步骤名 → 输出`；
  - **基础/高级分层**：基础模式只看物质与步骤；高级模式增加每步的条件窗口、催化剂、通道 id、
    焓变和可逆标记；
  - 语言：界面标签与按钮走 lang key（中英双语）；物质/反应名按客户端语言取
    `Substance.nameZh/nameEn`、`Reaction/Channel.nameZh/nameEn`。
- `ClientRenderSelfTest` 新增两个客户端冒烟检查：手册控件数（7）+ `RouteScreen` 构建控件、
  从真实网络计算目标/路线并取到首条路线的步数。

## 8. 测试与结果

### JUnit（`gradlew test`，基线 564 → **586/586**）

新增 22 个用例（9 真实数据 + 8 合成算法 + 5 命令）：

| 测试类 | 用例 | 覆盖 |
| --- | --- | --- |
| `RouteBrowserTest` | 9 | 实际数据装载（生产 `ReactionRegistry.parse`）：10 个目标各 ≥2 条路线（`ethyl_acetate`、`ethene`、`aniline`、`ethanol`、`acetic_acid`、`phenol`、`nitrobenzene`、`chlorobenzene`、`diethyl_ether`、`styrene`）；路线步骤/原料/中间体不变量；通道步骤参与；原料集合限制；温度/溶剂/pH 过滤；可逆逆向路线；无路线/未知目标/上限；确定性与去重；UI 有界查询（5 ms）。 |
| `RouteBrowserAlgorithmTest` | 8 | 合成网络：共享步骤的多路线、上限与显式状态、环终止、条件/装置过滤、通道溶剂+pH 过滤、可逆逆向、多输入依赖排序、重复查询确定性。 |
| `RouteCommandTest` | 5 | 真实 Brigadier 命令树 + 权限 2 的**无玩家控制台源**（null level/server）：多步路线输出、`maxSteps` 生效、未知目标/原料提示、通道/条件/催化剂显示、越界参数被参数类型拒绝。 |

实际数据计算输出（JUnit 日志，根集合 = 文档化平台原料 ∪ 数据推导自然根）：

```
ethyl_acetate: 30 routes (cap)   ethene: 11    aniline: 4     ethanol: 30 (cap)
acetic_acid:   30 routes (cap)   phenol: 4     nitrobenzene: 2  chlorobenzene: 2
diethyl_ether: 30 routes (cap)   styrene: 18   [interestingTargets(3,2,8): 8 targets in 5 ms]
```

### 命令/服务端源

`RouteCommandTest` 直接构造 `new CommandDispatcher<>()` + `ChemicalCommands.register()`，用
`new CommandSourceStack(commandSource, Vec3.ZERO, Vec2.ZERO, null, 2, "console", ...)`（无玩家、
无 ServerLevel、无 MinecraftServer）执行 `/chemical routes ...`，断言输出文本而不只是解析成功：
证明命令可在专用服务器控制台/RCON 场景工作。

### 客户端 / JEI

- `verify.ps1`（不带 `-SkipClient`）实测客户端日志：
  `[CLIENT-PASS] guide screen built - 7 control(s), 2 chapter(s), 7 page(s)` 与
  `[CLIENT-PASS] route screen built - 6 control(s), 30 target(s), 4 step(s) in the first route`，
  全部 20 个客户端渲染检查通过、0 failure。
- JEI 为可选依赖：`gradlew build` 用本地 `libs/jei-*.jar` 编译插件；JEI 不存在时该类不会被加载，
  因此无需在无 JEI 的验证环境跑 JEI 用例（防止把可选兼容变成硬依赖）。

### 最终验证

> 以下数字是 P3.6-4 任务当时的快照（586 JUnit / SELFTEST 1117 / 20 render checks）。1.37.0 发布时
> 全仓为 **600 JUnit / 1348 SELFTEST + 29 WF / 21 render checks**（P3.6-7 追加
> `RouteConditionFormatTest` 7 项与 `VesselChannelsCommandTest` 6 项，并修复无上限条件格式化）；
> 发布数字以 [P3.6 报告](p3.6-report.md) 与 [07 §7.18](../07-testing-and-performance.md) 为准。

- `gradlew test`：**586/586** 通过（0 failure）。
- `powershell -File tools/verify.ps1 -SkipClient`：
  **AUDIT OK（182 substances / 136 reactions / 13 channel reactions / 28 channels / 0 problems）/
  JAR OK（1363 entries）/ BUILD OK / SELFTEST 1117 PASS + 29 WF，0 FAIL**。
- `powershell -File tools/verify.ps1`（含客户端）：在上一行基础上
  **CLIENT OK（main menu，20 render checks）**，客户端日志无 `[CLIENT-FAIL]`。

## 9. 已知限制

1. **化学计量可达性，不是过程可行性**：路线只保证每步的输入可由前序步骤/原料提供，不保证同一
   容器能依次满足不同步骤的温度/pH/溶剂/催化剂窗口；真正的条件判定仍在运行期引擎
   （`ReactionEngine`/`OdeReactionAdapter`）。
2. 默认根集合是“数据中不会生成的物种”；要让某条需要购买原料的路线出现，调用方应显式传入原料
   集合（例如文档化的平台原料集合）。UI/JEI 使用默认根集合。
3. 催化剂作为辅助项列出，不进入路线依赖图（不会被“生产”），也未建模催化剂再生路线的完整调度。
4. 路线上限/节点上限是有意的保护；命中时结果标记 `truncated`，命令提示，不静默截断。
5. 未做立体化学/量子预测/完整工艺优化；与 P3.6-1 sandbox 的模板系统互不依赖。

## 10. 文件

新增：

- `src/main/java/com/chemical/reaction/route/{RouteStep,RouteConditions,Route,RouteFilter,RouteQuery,RouteResult,RouteBrowser,RouteReport}.java`
- `src/main/java/com/chemical/client/RouteScreen.java`
- `src/test/java/com/chemical/reaction/route/{RouteBrowserTest,RouteBrowserAlgorithmTest,RouteCommandTest}.java`
- `docs/p3/route-browser.md`（本文件）

修改：

- `src/main/java/com/chemical/command/ChemicalCommands.java`（`routes` 子命令）
- `src/main/java/com/chemical/compat/jei/ChemicalJeiPlugin.java`（可选路线类别）
- `src/main/java/com/chemical/client/GuideScreen.java`（手册入口按钮，原页面不变）
- `src/main/java/com/chemical/client/ClientRenderSelfTest.java`（客户端冒烟）
- `src/main/resources/assets/chemical/lang/{en_us,zh_cn}.json`（路线 UI/JEI 文案）
