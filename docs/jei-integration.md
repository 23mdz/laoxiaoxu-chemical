# JEI 集成现状与缺口（V5 5.2）

> 本文件记录 **1.50.0 / V5** 时 JEI 集成的真实状态，供后续深度集成任务参照。
> 本轮（V5 社区生态最小版）没有改 Java 源码：新增/修改范围限定为 docs、`.github` 与
> `CONTRIBUTING.md`，因此没有在 `ReactionCategory` 里新增催化剂/副产物槽位，只在此说明现状与缺口。

## 加载方式与依赖

| 项 | 值 | 来源 |
| --- | --- | --- |
| JEI 目标版本 | `jei-1.20.1-forge-15.20.0.129` | `build.gradle` 的 `compileOnly fg.deobf(files("libs/jei-1.20.1-forge-15.20.0.129.jar"))` |
| 依赖类型 | **可选、编译期仅**，不打包、不入 `mods.toml` 依赖 | `build.gradle`、`src/main/resources/META-INF/mods.toml` |
| 无 JEI 时 | 插件类不被加载，模组正常启动 | `ChemicalJeiPlugin` 类注释（JEI 扫描 `@JeiPlugin`，基模不依赖 JEI） |
| 主类 | [`ChemicalJeiPlugin.java`](../src/main/java/com/chemical/compat/jei/ChemicalJeiPlugin.java) | — |

## 已实现的内容（3 个只读信息分类）

| RecipeType | UID | 页面尺寸 | 内容 |
| --- | --- | --- | --- |
| `SubstanceCategory` | `chemical:substance` | 176 × 122 | 化学名（英/中）、俗称 `common:`、危险类别/暴露途径 `class/route:`、C/F/T/R 四级、药物维度摘要 `effects:`、状态/密度/摩尔质量/沸点/熔点、flags |
| `ReactionCategory` | `chemical:reaction` | 220 × 92 | 反应标题、`in:` / `out:` 克数、温度区间与 `op`、`catalyst:` 文本、ODE 参数（k0/Ea/可逆）、右下角三态 Gibbs 徽标（UNKNOWN 画 `?`，**不会**画成不可行） |
| `RouteCategory` | `chemical:route` | 256 × 96 | 第一条完整路线（步骤、原料、条件、通道 id）+ 其余备选摘要；由开放网络计算，不是固定配方表 |

注册与数据来源：

- 分类注册：`registerCategories` 一次注册三个 `IRecipeCategory`。
- 条目注册：`registerRecipes` 从 `SubstanceManager.all()`、`ReactionRegistry.all()` 直接读注册表，
  数据包/内容包内容会反映到 JEI，无需额外代码。
- 路线：`RouteBrowser.interestingTargets(4, 3, 80)`（最多 4 个目标 × 3 条备选、80 节点预算），
  计算失败只记日志，不崩 JEI。

### 已满足 V5 5.2 的部分

- **信息页（化学名 + 俗称 + 类别 + 效果）已做**：`SubstanceIdentity`（V1.6）为 JEI 物质页提供
  `chemicalName/commonName/category/effects`，并规定了未知数据的显示约定：
  `UNKNOWN`（字段未知）、`未命名/UNKNOWN`（未注册物种），不猜数据。
- **UNKNOWN 态不显示为不可行**：反应页的 Gibbs 徽标在表缺失/异常时回退 UNKNOWN（`?`），
  只有确定 INFEASIBLE 才显示不可行（P6b.5b）。
- **未知/错误不拖垮游戏**：路线计算异常被捕获并记日志。

## 缺口（按优先级）

| # | 缺口 | 现状证据 | 影响 | 后续 |
| --- | --- | --- | --- | --- |
| 1 | **没有槽位（slot）**：三个分类的 `setRecipe` 全是空实现，背景是 `createBlankDrawable` | `ChemicalJeiPlugin` 内三处注释 `// pure information page: no slots` | 催化剂、副产物、输入/输出都只是文本；不能点物品查配方，也没有 U/R 联动 | 在 `ReactionCategory.setRecipe` 里为输入/催化剂/副产物建 slot，`getBackground` 改带槽底板，`draw` 坐标重排 |
| 2 | **催化剂/副产物未独立展示** | 反应页只有一行 `catalyst: ...` 文本；副产物混在 `out:` 克数里 | 玩家看不出哪个是催化剂、哪个是副产物，也不能点催化剂物品 | 增加 catalyst slot 与 byproduct 行/槽 |
| 3 | **没有 REI/EMI** | `compat/jei` 之外无对应实现 | 使用 EMI/REI 的整合包看不到任何条目 | 另立兼容层，保持可选加载 |
| 4 | **物质页无“来源/用途”** | 设计上有意只做身份页（`SubstanceIdentity` 注释：回答“这是什么”，不是“怎么做”） | 符合内容边界，不是缺陷；但玩家要自己找路线 | 用 `RouteCategory` 承接“怎么得到”，不写操作步骤 |
| 5 | **无游戏内断言 JEI 槽位/点击** | 只有纯 Java 的 `IdentityDisplayTest` 覆盖身份页字符串 | 槽位一旦加上，缺少自动化回归 | 加客户端人工验收清单（见下） |

已知限制也登记在 [09 已知限制](09-changelog-and-roadmap.md)（`JEI 信息页无槽位 | 只读信息 | 后续联动`）。

## 为什么本轮没加槽位

不是“技术上不可行”，而是本轮写入范围是文档/模板（见任务约束），且加槽位属于**代码改动**：

- 需要同时改 `setRecipe`、`getBackground`、`draw` 三处坐标，并为“物质 id → 物品/试剂瓶”建立映射；
- JEI 的 focus/点击行为只能在真实客户端 + JEI 环境下验收，现有 `IdentityDisplayTest` 覆盖不到；
- 槽位一旦成为“可点击配方”，会与内容边界（模组不写“怎么做”的操作指南）产生语义冲突，
  需要先定“槽位只表示识别关系、不表示操作步骤”的展示口径。

因此 V5 只记录现状与缺口；深度集成拆到后续代码任务。

## 后续代码任务的验收标准（建议）

1. `ReactionCategory` 有可点击的输入 / 催化剂 / 副产物槽位；槽位只展示“参与/生成”，不写步骤与收率。
2. 点击物品能联动 JEI 的 Uses/Recipes（或至少能跳转到对应反应页）。
3. 未知/缺数据仍显示 UNKNOWN，不显示为不可行；表缺失不崩。
4. 无 JEI 时照常启动；`compileOnly` 依赖不进入发布 jar。
5. 客户端验收：`gradlew runClient` + 真实 JEI 进 `mods`，检查三个分类、槽位点击、页面不溢出。
6. 补纯 Java 测试（身份页/文本断言）+ 至少一条客户端人工截图记录。

## 本地查看现状的方法

1. 把 JEI 15.20.0.129 的 forge 完整 jar 放进开发实例 `mods`（仓库只在 `libs/` 放编译期 API）。
2. `gradlew.bat runClient`，进世界后打开 JEI，搜索 `chemical` 相关条目。
3. 预期：能看到 `chemical:substance` / `chemical:reaction` / `chemical:route` 三类只读信息页；
   点击物品不会出现模组配方联动（当前缺口）。

> 本文件只描述代码现状，不代表 JEI 深度集成已完成。`docs/09` §9.2 的“JEI 信息页无槽位”仍是当前事实。
