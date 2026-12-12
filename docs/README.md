# Chemical 文档库

> **历史版本说明（2026-12-13）**：本文件为历史版本索引，内容以仓库根 `README.md` 为准；文中 JUnit **895 tests / 119 suites** 为旧数字，当前最终口径为 **1403 tests / 184 suites**。旧内容保留不改。

> **第一次玩？** 先看 [00 新手入门](00-新手入门.md)，10 分钟装好并做完第一个实验。
>
> 这里是 **Chemical（化学）** 模组的唯一文档库。所有设计、数据格式、内核数学、玩法与测试说明都在本目录，
> 不再保留一次性计划、实验记录或历史草稿。历史版本要点见 [09-changelog-and-roadmap.md](09-changelog-and-roadmap.md)。

- 当前版本：`chemical-1.46.0（Forge 1.20.1-47.4.28，Java 17）`，**release candidate**（2 h soak 与
  双客户端联机验收进行中，未标 `RELEASE_VERIFIED`）
- 内容规模：**208 种物质、137 条反应（130 条 ODE 化学 + 7 条单元操作；其中 13 条多通道反应 / 28 个通道）、
  20 条沙盒模板、99 件器材（60 件可放置）、15 个连续流程设备（P3.4 5 个 + P3.5 5 个 + P4.2 5 个：
  压缩机/吸收塔/气体分离/焙烧炉/电解槽）、
  4 种资源方块 + 6 种原料物品（P3.7）、10 个聚合物产品 + 1 个建筑方块（P3.7）、1 个 PID 控制器方块（P3.8）
  与 25 种分子结构 / 28 种官能团标注（P3.6）**
- 验证状态：**2223 项游戏内检查 + 29 条流程 + 1145 项 JUnit（152 套件）** 全通过；P4.0 离子审计 24/24、
  P4.2 五设备真实 GUI、P4.3 专用服务器单步证据；P3.7 economy 303、P3.8 controller 61、
  P3.9 合成旧 tag+磁盘 round-trip 41、1.40.0 的 22 项渲染与双客户端真实截图 02–04、
  17 张 P3.9 GUI 截图；1.40.0 的 2 h soak（7326.7 s，6/6 每样本，催化剂 sink 口径）与 10 min heap/GC/NIC
  （heap avg 927.57 MB、YGC +7/FGC 0、+24 172/+16 928 包）通过
- 性能：10 级精馏固定步 P95 `0.448 ms`（avg 0.3036 ms）；20 反应器 `20.91 µs/tick/reactor`；
  20 网络/100 节点 `230.07 µs/tick`（最差 1883 µs）；RK4 `0.58 µs/step`、单网络 `1.32 µs`（P2/P3.5 实测；
  P3.9 的 2 h/10 min 实测 TPS 20、MSPT 0.652/0.849 ms）
- 命令：`/chemical ...`（文档中的 `/chemistry ...` 是同一命令树的别名，两种写法都能用）
- 已知未验证/未通过：**P4（1.46.0）**的 2 h soak 与双客户端联机未完成；B2/B3 是单步 `sandboxat` 证据，
  不是完整 10 步链；ContentPack v3 的 `ionic_reactions`/`equilibria` 只校验、未被运行时消费。
  **1.40.0 遗留**：双客户端方块级同步 PASS，但双在线区块卸载/恢复、客户端鼠标破坏、背包对比
  未测；P3.7 GUI 回收 fuel（crafted）仍 FAIL（盐链 PASS）；2 h 本身的 GC 窗口/趋势同步耗时。
  内容包游戏内热注入已验证（无重启、坏包拒绝）；post-fix controller/overlay 截图 PASS、
  reactor 条件 `c25%` PASS（高级内容 2 行）；2 h clean soak 本身通过
  （6/6 CONVERGED 每样本；raw -239.685 g 是硫酸催化剂 sink，非催化 +0.165 g）；
  见 [p3.9-report](p3/p3.9-report.md)
- **P6b.6–P7（2026-12-12）**：`/chemical propose` 只有 5 条 TEMPLATE 规则，输出 `verified=false / feasibility=UNKNOWN`，
  不做可行性判定；`/chemical flowsheet plan` 只规划第一条路线、只给干跑设备清单，不校验已放置设备；
  幽默命名层只冻结规则未批量改名；无背景 30 分钟真人验收、三人服务器 2 h session 未做；
  本轮跳过 client/soak，双客户端三项未验证与 2 h soak ABORTED 的状态不变，见 [P7 教学与多人手册](p7-manual.md)。

## 阅读路线

| 你是 | 建议顺序 |
| --- | --- |
| **完全新手** | [00 新手入门](00-新手入门.md) → [06 §6.0 第一次进游戏](06-gameplay-and-instruments.md#60-第一次进游戏做什么) → [10 实验剧本](10-thermal-demo.md) |
| 第一次接触项目 | [01 概览](01-overview.md) → [02 架构](02-architecture.md) |
| 想玩/做实验 | [01 概览](01-overview.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) → [10 实验剧本](10-thermal-demo.md) |
| 要搭产线/做流程 | [11 P3 流程仿真](11-p3-flowsheet.md) → [04 装置与管网](04-apparatus-network.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) |
| 要精馏/反应器/分离建模 | [P3.5 里程碑报告](p3/p3.5-report.md) → [精馏数学规格](p3/distillation-spec.md) → [热力学验证](p3/thermo-validation.md) → [11 §11.8](11-p3-flowsheet.md) |
| 要做结构/多通道/路线 | [12 P3.6 结构沙盒/通道/路线](12-p3.6-sandbox.md) → [沙盒设计](p3/p3.6-design.md) → [多通道数据](p3/p3.6-data.md) → [路线浏览器](p3/route-browser.md) → [P3.6 报告](p3/p3.6-report.md) |
| 要做生存经济/聚合物/回收 | [13 P3.7 聚合物/产品/生存经济](13-p3.7-economy.md) → [资源 worldgen](p3/p3.7-worldgen.md) → [聚合物模型](p3/p3.7-polymer.md) → [三链验收](p3/p3.7-economy.md) |
| 要做过程控制/流程可视化 | [14 P3.8 趋势/PID/可视化](14-p3.8-visualization.md) → [趋势与 PID](p3/p3.8-telemetry-pid.md) → [流股表/叠加/Ponder](p3/p3.8-streams-art.md) → [P3.9 GUI 验收](p3/p3.9-final.md) |
| 要做存档/内容包/API | [P3.9 最终报告](p3/p3.9-report.md) → [P3.9-1 存档/内容包/API](p3/p3.9-save-api.md) → [05 §5.7/§5.13](05-content-schema.md) → [08 §8.13](08-extending.md) |
| 要教人玩/搭服务器/看多人验收 | [P7 教学与多人手册](p7-manual.md) → [00 新手入门](00-新手入门.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) |
| 刚玩 V1–V6 新内容 | [L1 玩家手册](player-guide-v1-v6.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) |
| 要改 V1–V6 新数据/写扩展 | [L2 数据格式](data-pack-v1-v6.md) → [L3 扩展指南](dev-extend-v1-v6.md) → [平台质量](quality-platform.md) |
| 要做无机离子/沙盒/ContentPack v3 | [1.46.0 发布候选](p4/release-1.46.0.md) → [ContentPack v3](p4/contentpack-v3.md) → [05 §5.7.3/§5.9](05-content-schema.md) |
| 要写数据包/加反应 | [05 数据格式](05-content-schema.md) → [08 扩展指南](08-extending.md) → [P2 迁移报告](p2/migration-report.md) |
| 要改内核/调性能 | [03 仿真内核](03-simulation-kernel.md) → [07 测试与性能](07-testing-and-performance.md) |
| 要改管网/装置/红石 | [04 装置与管网](04-apparatus-network.md) → [03 仿真内核](03-simulation-kernel.md) |
| 排障/验收 | [07 测试与性能](07-testing-and-performance.md) → [09 已知限制](09-changelog-and-roadmap.md) |

## 文档地图

| 文档 | 内容 |
| --- | --- |
| [00-新手入门.md](00-新手入门.md) | 从零开始：安装、启动、基本操作、第一个实验、界面速览、术语表、10 个小实验、常见错误 |
| [01-overview.md](01-overview.md) | 项目定位、设计原则、术语、当前能力与不变量 |
| [02-architecture.md](02-architecture.md) | 分层、包结构、tick 生命周期、注册/重载/同步边界 |
| [03-simulation-kernel.md](03-simulation-kernel.md) | `com.chemical.sim`：状态向量、质量作用/Arrhenius、能量方程、RK4 自适应、零分配、催化剂失活、压力耦合、隐式求解器预研、P3 分层/单位/求解器、P3.5 tier-2 热力学/PFR/精馏/分离、P3.6 通道如何编译进 ODE 网络、P4.1 沙盒网络、JUnit |
| [04-apparatus-network.md](04-apparatus-network.md) | 容器、器材、端口/密封、管道节点、流量规则、蒸馏/过滤/分离、仪器、红石控制、连续设备（P3.4 5 个 + P3.5 5 个 + P4.2 5 个）与流程命令、P3.6 通道面板同步、`vessel channels`/`routes` 命令、同步 |
| [05-content-schema.md](05-content-schema.md) | 物质/反应/器材/规则/content_pack 的 JSON 字段、结构/官能团、反应通道（计量/动力学/条件/催化剂）、催化剂失活字段、ODE 迁移状态、P3 properties/守恒门、P3.5 二元 VLE/溶解度数据、通道审计、ContentPack v3（P4.4） |
| [06-gameplay-and-instruments.md](06-gameplay-and-instruments.md) | 操作流程、配置手杖、控温/蒸馏/结晶实验、红石闭环、控压、安全与诊断、实验手册、P3.4/P3.5/P4.2 连续设备操作、P3.6 通道面板/路线屏/路线命令 |
| [07-testing-and-performance.md](07-testing-and-performance.md) | 测试分层、命令、895 项 JUnit、性能预算与实测（P3.5 P95 0.448 ms）、进游戏验收清单、P2/P3.4/P3.5/P3.6/P3.7/P3.8/P3.9 新测试与校准、1.40.0 验证、P4/1.46.0 验证（§7.20） |
| [08-extending.md](08-extending.md) | 加物质/结构/官能团/ODE 反应/通道/催化剂/压力/器材/节点行为/op/内容包/unitop 设备/路线扩展；P3.9 公共 API/SPI/内容包 v2/存档 schema 扩展；API 稳定性与测试要求 |
| [09-changelog-and-roadmap.md](09-changelog-and-roadmap.md) | 版本要点（1.46.0 P4 发布候选；1.40.0 合并 P3.7–P3.9；1.38/1.39 未单独发行）、当前已知限制、下一阶段路线、1.33→1.34/…/1.37→1.40 迁移指南 |
| [10-thermal-demo.md](10-thermal-demo.md) | 示例剧本：乌洛托品冰火两重天（热工况/低聚副反应）、乙酸乙酯动态平衡（可逆 + 移走产物）；复现命令与坐标 |
| [11-p3-flowsheet.md](11-p3-flowsheet.md) | P3 分层架构/单位契约、PortGraph 与求解器、P3.4 五设备与乙酸乙酯产线、P3.5 tier-2 热力学/PFR/精馏/萃取/结晶/干燥、P3.6 通道/路线与流程层的关系、测试与限制 |
| [12-p3.6-sandbox.md](12-p3.6-sandbox.md) | P3.6：结构沙盒（规范图/价态/守恒/官能团匹配/模板/变换/登记映射）、反应通道与 28 通道数据、路线发现/命令/JEI/RouteScreen/vessel channels、测试证据与限制 |
| [13-p3.7-economy.md](13-p3.7-economy.md) | P3.7：资源 worldgen/预处理、聚合物描述符、10 产品 + 绝缘方块、三条回收闭环、生存三链读数、GUI 部分通过与限制 |
| [14-p3.8-visualization.md](14-p3.8-visualization.md) | P3.8：TrendRecorder/TrendService、PID 控制器与 40.193 °C 闭环、StreamTable/Overlay/Balance 快照、Ponder 第 3 章、17 张 GUI 证据与限制 |
| [p7-manual.md](p7-manual.md) | **P7 教学、文档与多人手册**：两条判断线（分离靠物性/转化靠条件）、事故报告与路线浏览器教材、三层文档索引（L1/L2/L3）、幽默命名层规则、`config/chemical/safety.json` 服务器条例示例、双客户端与 soak 验收状态、`/chemical propose` 与 `/chemical flowsheet plan` 速查 |
| [player-guide-v1-v6.md](player-guide-v1-v6.md) | **V1–V6 玩家手册（L1）**：药物/危害/感染/单位/词典/搜索/挑战/天气/统计/事故档案，每项“是什么 + 怎么用”，无开发术语、无合成/收率内容 |
| [data-pack-v1-v6.md](data-pack-v1-v6.md) | **V1–V6 数据格式（L2）**：`hazards.toxic`、`drugs.json`、`sar_rules`、`infection`、`materials`、`templates`、`search` 配置的每个字段一行说明 + 可运行 JSON 示例，含覆盖方式与限制 |
| [dev-extend-v1-v6.md](dev-extend-v1-v6.md) | **V1–V6 扩展指南（L3）**：`SearchProvider`、`HazardClassifier`、`ReactionTemplateRegistry`、`AutoSpeciesRegistry` 的 javadoc/API 示例、依赖方向与“还没做的 SPI” |
| [quality-platform.md](quality-platform.md) | **平台质量落地**：五类可读性审计、依赖方向实测、预算表、1000 设备压测方法（当前未执行）、文档门禁、新人半天演练计时表 |
| [p4/release-1.46.0.md](p4/release-1.46.0.md) | **1.46.0 发布候选说明（P4.0–P4.4）**：范围、已验证数字（208/137/895/2091）、验收状态（2 h soak/双客户端进行中）、限制与产物策略 |
| [p4/contentpack-v3.md](p4/contentpack-v3.md) | P4.4 ContentPack schema v3：ionic_reactions/electrolytes/equilibria/sandbox_templates/chains、合并/校验规则、运行时 overlay 与测试 |
| [p2/migration-report.md](p2/migration-report.md) | P2 数据迁移报告：123/116/7、类别参数表、逐条 duration→k0、催化剂显式参数、人工复核 |
| [p2/catalyst-tuning.md](p2/catalyst-tuning.md) | P2-G 高温催化剂失活校准：分档规则、14 条受影响反应、半衰期与 723 K 参考 |
| [p3/p3.4-report.md](p3/p3.4-report.md) | P3.4 里程碑报告：交付清单、822/29 与 241 JUnit 验证、产线读数、GUI 证据、未验证项 |
| [p3/p3.5-report.md](p3/p3.5-report.md) | P3.5 里程碑报告：tier-2 热力学、PFR/精馏/分离、1116/29 与 470 JUnit、GUI/服务器 44/0、性能与限制 |
| [p3/p3.6-report.md](p3/p3.6-report.md) | P3.6 里程碑报告：结构沙盒/通道/路线交付、1348/29 与 600 JUnit、GUI/服务器证据、限制与 P3.7 状态 |
| [p3/p3.6-design.md](p3/p3.6-design.md) | P3.6-1 结构沙盒设计：图/规范化/价态/守恒/匹配/模板/变换/目录映射的 API、语义、测试与限制 |
| [p3/p3.6-data.md](p3/p3.6-data.md) | P3.6-3 多通道数据：13 反应/28 通道逐条表、条件/速率校准口径、路线可达性、模板落地、审计扩展 |
| [p3/route-browser.md](p3/route-browser.md) | P3.6-4 路线浏览器：图/算法/条件过滤、`/chemical routes`、JEI 类别、RouteScreen、JUnit 与限制 |
| [p3/p3.7-worldgen.md](p3/p3.7-worldgen.md) | P3.7-1 资源世界生成：盐岩/石灰石/硫矿/泥炭分布、掉落、原料物品/预处理链、世界生成自测与限制 |
| [p3/p3.7-polymer.md](p3/p3.7-polymer.md) | P3.7-2 聚合物模型/产品/回收：PolymerDescriptor API、PE/PS 数据、10 产品 + 绝缘块、三条闭环、JUnit/自测 |
| [p3/p3.7-economy.md](p3/p3.7-economy.md) | P3.7-3 生存经济端到端验收：三条链 A/B/C 的逐步读数、元素守恒、303 checks、限制 |
| [p3/p3.7-4 见 gui-test-plan §19](p3/gui-test-plan.md) | P3.7-4 真实 GUI：资源挖掘 pass、盐链/回收未确认、服务器脚本失败、证据索引 |
| [p3/p3.8-telemetry-pid.md](p3/p3.8-telemetry-pid.md) | P3.8-1 趋势记录 + PID 控制器：TrendRecorder/TrendService/线协议、PidController、controller 方块、61 checks |
| [p3/p3.8-streams-art.md](p3/p3.8-streams-art.md) | P3.8-2 流股表 GUI/拓扑叠加/Ponder 第 3 章：BalanceSnapshot、请求/应答协议、三个查看器、预算与限制 |
| [p3/p3.9-save-api.md](p3/p3.9-save-api.md) | P3.9-1 存档迁移 v2、内容包 v2、公共 API 1.0.0/SPI：格式、迁移规则、测试内容包、779 JUnit/41 PASS |
| [p3/p3.9-final.md](p3/p3.9-final.md) | P3.9 GUI/多人/soak 验收记录：真实 GUI 通过（post-fix controller/overlay、reactor 条件 `c25%` PASS）、双客户端真实窗口 02–04 + block-sync 01–06、true-2h soak（催化剂 sink 口径）、性能/限制 |
| [p3/p3.9-report.md](p3/p3.9-report.md) | **P3.9 最终报告（1.40.0）**：交付清单、2031/29、779、22、41、版本/jar/diff、旧表述修订、未验证项 |
| [p3/thermo-validation.md](p3/thermo-validation.md) | P3.5 热力学 tier-2 验证：NRTL 参数/拟合/独立验证、γ-φ VLE 数值案例、求解器选择与刚性证据 |
| [p3/distillation-spec.md](p3/distillation-spec.md) | P3.5 精馏数学规格（CMO 平衡级）与冻结结果：D 扫描、D*=0.154、标准案例 xD/xB、Qc/Qr、限制 |
| [p3/performance-baseline.md](p3/performance-baseline.md) | P3.5 性能基线：10 级精馏 P95 0.448 ms、6 网络固定步、GC/堆、提取器质量回归 |
| [p3/baseline.md](p3/baseline.md) | P3 起点基线（1.34.0）与当时的环境/数字，供历史对照 |
| [p3/gui-test-plan.md](p3/gui-test-plan.md) | P3 GUI/专用服务器测试计划与记录；§13 产线 GUI、§14 面板复测、§17 P3.5 五设备、§18 P3.6 通道/路线、§19 P3.7-4 资源/产品、§20 P3.9 流股/PID/叠加验收 |

## 维护约定

1. **只保留当前有效文档**：不新增“阶段计划/调研草稿/一次性实验记录”；这类内容进 [09](09-changelog-and-roadmap.md) 的历史或路线节。
2. 每章开头必须有**上一章/下一章/首页**导航；新增章节要同时更新本页地图与前后导航。
3. 修改 JSON 字段或默认值：同步 [05-content-schema.md](05-content-schema.md)；修改内核数学/参数：同步 [03-simulation-kernel.md](03-simulation-kernel.md)。
4. 修改测试数量/性能数字：同步本页与 [07-testing-and-performance.md](07-testing-and-performance.md)。
5. 文档中的路径、类名、字段名以当前仓库为准；示例代码必须能对应真实类。
6. 版本号只在发布（准备部署 jar）时更新，格式 `chemical-X.Y.Z`。
