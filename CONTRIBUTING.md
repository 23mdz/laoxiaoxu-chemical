# 贡献指南（Contributing to Chemical）

Chemical 是 Forge 1.20.1 的化学仿真模组：数据驱动、纯 Java 内核 + Minecraft 适配层。
欢迎提交 **数据、测试、文档、兼容层与 bug 修复**。提交前请先读完「必过门禁」与「内容红线」——
它们不是建议，是合并条件。

## 开发环境

| 需求 | 版本 |
| --- | --- |
| JDK | **17**（Forge 1.20.1 硬要求；`gradle.properties` 不绑定本机路径） |
| Python | 3.11+（仅审计脚本用） |
| Gradle | 项目自带 wrapper，无需安装 |
| IDE | IntelliJ IDEA / VS Code 均可；`gradlew genIntellijRuns` 生成运行配置 |

首次构建会下载 Forge/MC 依赖，耗时较长；**不要提交** `build/`、`.gradle/`、`run/` 里的任何生成物。

```bat
gradlew.bat build            :: 编译 + 出 jar
gradlew.bat runClient        :: 开发客户端
gradlew.bat runServer        :: 开发服务端
gradlew.bat test             :: JUnit
```

## 必过门禁

在提 PR 前，以下命令必须在本机全部通过（与 `.github/workflows/ci.yml` 一致）：

| # | 命令 | 通过标准 | 何时必须 |
| --- | --- | --- | --- |
| 1 | `.\gradlew.bat test --console=plain` | `BUILD SUCCESSFUL`，0 failures / 0 errors | **每次** |
| 2 | `python tools/audit_data.py` | `problems=0 warnings=0` | 改数据/内容包/**每次** |
| 3 | `.\gradlew.bat build --console=plain` | `BUILD SUCCESSFUL` 且 `build/libs/chemical-*.jar` 生成 | **每次** |
| 4 | `pwsh -File tools/verify.ps1 -SkipClient` | `AUDIT/JAR/GIBBS/ART-LINT/LANG/BUILD/SELFTEST` 全 OK；`SELFTEST` 0 FAIL | 改数据、设备、网络、存档、内核、方块实体、语言文件 |
| 5 | `python tools/jar_audit.py` | `problems=0 warnings=0`（jar 条目/模型/语言键） | 改注册表/模型/语言/配方 |
| 6 | `python tools/check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn` | 所有语言 `RESULT: OK`；`en_us`/`zh_cn` 100% 且 0 占位符错误；其他现有语言 ≥95%、0 空值 | 改语言文件/新增语言**每次** |

- 只改纯文档时，至少跑 1–6 中的 1（JUnit）并确认改动不涉及构建；改 `.github` 工作流时说明未在 CI 实跑。
- 客户端界面改动额外要求：`gradlew runClient` 实际打开界面截图；只跑无头自检不算 GUI 验收。
- **不得**通过删除测试、弱化断言、写死返回值来“通过”。测试失败就修实现。

`verify.ps1` 会用 `tools/logs/` 存日志（已被 `.gitignore` 忽略）；`-SkipClient` 跳过客户端启动烟测，
GUI/渲染改动不能只用 `-SkipClient` 证明。

## 数据审计（Data audit）

所有物质/反应/规则 JSON 必须能被 `tools/audit_data.py` 和游戏内加载器接受：

- 引用必须存在：物质 id、反应产物、通道、催化剂、模板/路线步骤；缺引用 = 拒绝合并。
- `op:none` 的反应必须 `solver:"ode"`；多通道反应的动力学写在每个 `channel.kinetics` 内，不写顶层。
- 新增 `structure`/`functional_groups` 必须与 `formula`/`molar_mass`/元素计数一致；
  未登记产物必须显式 `UNREGISTERED`，**不得伪造物性**。
- 热力学/溶解度/VLE 数据只能来自可引用来源，并写 `source`；缺数据要返回失败，不要 clamp 造值。
- 内容包先全量校验后原子注册；限额（≤256 文件、单文件 ≤1 MiB、≤2000 条目）不得绕过。
- 审计输出示例（1.50.0 基线）：`substances=208 reactions=138 channel_reactions=13 channels=28
  polymers=2 problems=0 warnings=0`。

数据格式见 [05 数据格式](docs/05-content-schema.md)，扩展步骤见 [08 扩展指南](docs/08-extending.md)。

## 内容红线（Content rules）

Chemical 的定位是**合成器/拟真器，不是合成指南**（设计定调见
`design-docs/design-master-plan.md` 的内容边界原则）。以下红线适用于代码、数据、文档、截图、issue 与 PR：

1. **不写“怎么做”的操作指南**：教程/界面/文档不提供试剂清单、配比、温度/压力条件、操作步骤、收率、提纯流程。
   反应/物性数据按 schema 声明是**仿真输入**，不等于可执行操作指南；不得把数据整理成“照着做”的步骤。
2. **不做违禁品封禁与提示**：游戏机制不翻译现实法律，不添加“这是违法的/危险分子”式提示，也不做现实法律判定。
3. **药物只做游戏内语义**：药物维度只表示游戏内效果摘要，不写剂量、用法、给药途径、真实生理/医疗指导，
   不宣传真实毒品/管制物质的制备或使用。
4. **不提供可执行危害指南**：不写真实爆炸物/武器化/毒剂/危险化学品的制造、放大、投放步骤；
   事故效果只作为可配置（`SafetyRegistry`）的游戏机制存在。
5. **第三方素材必须有来源与许可**：不得提交从其他模组、Minecraft 本体、网络抓取的贴图/音效/模型/字体；
   自产素材按 `ASSET_NOTICE.txt` 记录；新增第三方素材先更新 ASSET_NOTICE 再合并。
6. **不提交敏感内容**：jar/二进制（`release/*.jar` 已被忽略）、私钥/令牌、个人信息、真实住址、
   未脱敏日志、用户数据。

违反红线的 PR 会被直接关闭，不进入代码审查。

## 代码约定

- **Java 17**，保持现有风格；最小改动，不顺手重构无关代码。
- **不新增硬依赖**：JEI/Create 等兼容层必须条件加载，类只在依赖存在时加载；`libs/` 的 jar 只做编译期 API，
  不打包进发布 jar。
- `core/**` 与 `com.chemical.api/**` 禁止引用 Minecraft（`CoreNoMinecraftTest` 会扫描）。
- 公共 API 只增不改：删改需 `@Deprecated` 至少保留一个 MINOR，破坏性变更升 MAJOR（[08 §8.8](docs/08-extending.md)）。
- 存档 schema：新增字段按分类升版并写迁移 + defaults；不得改旧版语义；补迁移 fixture/round-trip 测试。
- 新反应/物质/设备必须带测试：至少 1 条守恒/行为断言；新设备补纯 Java JUnit + `ServerLevel` 自检用例。
- 性能敏感路径（tick、网络重建、求解器）不得引入每 tick 分配；先看 [07 §7.4](docs/07-testing-and-performance.md) 的预算。

## 文档与多语言

- 新功能同步更新 `docs/`（索引 `docs/README.md` 由 `art/build_docs.py` 生成，不要手改生成结果）。
- 新增 UI 文案：先 `en_us.json` 再 `zh_cn.json`，两文件键必须一一对应；**禁止机器翻译/占位翻译**。
- 截图证据放 `tools/gui_test/evidence/`（被 ignore，不入库）；需要入库的发布素材放 `docs/images/`（需另开 PR 说明来源）。
- 本文与 [多语言现状](docs/localization.md)、[JEI 现状](docs/jei-integration.md) 是相关口径的参考。

## 翻译指南（Translations）

`en_us`（基准/回退）与 `zh_cn` 已随首发提供；`ja_jp`、`ko_kr`、`ru_ru`、`de_de`、`fr_fr`、`es_es`、`pt_br`、`zh_tw`
欢迎按本指南提交（是否已存在以 `lang/` 目录为准）。术语基准见 [LANG-GLOSSARY.md](design-docs/归档/阶段报告/LANG-GLOSSARY.md)（**状态：社区校对中**）。

### 文件与键

- 语言文件位于 `src/main/resources/assets/chemical/lang/<locale>.json`，文件名小写 `语言_地区`，例如 `ja_jp.json`、
  `pt_br.json`、`zh_tw.json`；不要使用 `ja_JP`、`zh-CN` 之类的变体。
- 复制 `en_us.json` 后只翻译**值**，不改键名、不删键、不新增无关键。`en_us` 与 `zh_cn` 必须保持 **100%** 完整；
  其他新增语言首次提交 **≥95%**，占位符错误与空值必须为 **0**。
- 缺键在游戏内**回退 `en_us`**（不是崩溃，也不是静默忽略）；`check_lang.py` 会报告缺键（文本模式列前 20 个，
  `--json` 给全量），低于 `--min` 会退出非 0。不要用英文原文、`TODO` 或空字符串填缺键，宁可留缺并继续补。
- 不要用机器翻译/占位翻译批量填充；新语言 PR 请注明**译者与审校者**（PR 或 CREDITS），并由能审校的人确认关键界面。

### 占位符

- Java 格式占位符原样保留：`%s`、`%1$s`、`%d`、`%.1f`、`%n`、`%%` 等；不要翻译、删除、改写或调换参数类型。
- 需要调整语序时使用定位索引（如 `%2$s … %1$s`）；`check_lang.py --strict-placeholders` 会检查每个参数位置的
  转换类型与精度，并允许用定位索引的合法重排。`%%` 是字面百分号，不是参数。
- 普通文本中的 `%`（如 `20%,`、`10%;`、`0 %.`）按字面量处理，不需要写成 `%%`；不要为了过检查改坏句子。
- 自检命令：

  ```powershell
  python tools/check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn
  python tools/test_check_lang.py            # 检查器自身回归测试
  pwsh -File tools/check_lang.ps1            # 等价的 PowerShell 包装
  ```

  `verify.ps1` 会以同样参数跑 `LANG` 阶段（`--min 0.95 --strict-placeholders --require-complete en_us,zh_cn`），
  日志在 `tools/logs/lang.log`；目录里没有的其他语言不会被强行要求存在。

### 术语

- 先读 [LANG-GLOSSARY.md](design-docs/归档/阶段报告/LANG-GLOSSARY.md)：元素、官能团、单元操作、危害类别、药物 8 维、
  事故术语与常见 UI 动词都有 `en`/`zh_cn` 对照与“定义 / 禁用译法”。
- 同一概念全语言保持区分（如 `hydroxyl` 羟基 / `hydroxide` 氢氧根、`extract` 泵模式抽取 / `extraction` 萃取、
  `distillation` 蒸馏 / `fractional distillation` 精馏）；不要把“现有待校对写法”当成新语言的基准，先看表内定义。
- 术语表处于社区校对中：发现错译/更好写法请在 PR 或 issue 提出，并同步更新表；不要只在一个语言文件里私下改口径。
- 危害、事故、药物词只表达游戏内抽象语义；不要补现实剂量、用法、医疗/毒理指导或危险品操作内容（见“内容红线”）。

### 提交前

1. 跑上节命令与 `python tools/test_check_lang.py`，附真实输出；再跑 `pwsh -File tools/verify.ps1 -SkipClient`，
   确认 `LANG: OK` 且 `SELFTEST` 0 FAIL。
2. 新语言至少切一次目标语言检查反应釜/连续设备面板/手册关键界面是否有溢出或未翻译；`-SkipClient` 不能替代目视检查。
3. 同步 `docs/localization.md` 的语言/键数表和 `CREDITS.txt`（如适用）；在 PR 里写清未验证项（例如未逐语言客户端验收）。

## PR 流程

1. Fork/分支开发；一个 PR 只做一件事（数据、修复、文档分开）。
2. Commit message 用祈使句、说明“为什么”，例如 `Fix pump edge flow when tank is empty`。
3. 填 [PR 模板](.github/PULL_REQUEST_TEMPLATE.md)：命令与真实结果、测试证据、影响面、未验证项。
4. UI 改动附截图；数据改动附 `audit_data.py` 输出；翻译改动附 `check_lang.py` 输出与译者/审校者；API/存档改动附兼容性说明。
5. 维护者可能要求补测试或拆分 PR；不要 force-push 到共享分支。

## 行为准则

- 对事不对人；不人身攻击、不歧视、不骚扰。
- 不发布真实危险化学品的操作内容；发现此类内容请报告维护者。
- Issue/PR 里贴日志前先脱敏（路径、IP、UUID、令牌）。

## 问题反馈

- Bug：用 [bug_report](.github/ISSUE_TEMPLATE/bug_report.md) 模板，附版本/Forge/JEI/日志。
- 功能：用 [feature_request](.github/ISSUE_TEMPLATE/feature_request.md) 模板，先说明是否符合内容红线。
- 安全问题（崩溃/存档损坏/权限绕过）：不要公开利用细节，先私下联系维护者。
