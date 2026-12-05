# Chemical 文档库

> 这里是 **Chemical（化学）** 模组的唯一文档库。所有设计、数据格式、内核数学、玩法与测试说明都在本目录，
> 不再保留一次性计划、实验记录或历史草稿。历史版本要点见 [09-changelog-and-roadmap.md](09-changelog-and-roadmap.md)。

- 当前版本：`chemical-1.37.0（Forge 1.20.1-47.4.28，Java 17）`
- 内容规模：**182 种物质、136 条反应（129 条 ODE 化学 + 7 条单元操作；其中 13 条多通道反应 / 28 个通道）、
  99 件器材（60 件可放置）、10 个连续流程设备（P3.4：CSTR/闪蒸/换热器/储罐/加热器；P3.5：PFR/萃取器/结晶器/干燥器/精馏塔）
  与 25 种分子结构 / 28 种官能团标注（P3.6）**
- 验证状态：**1348 项游戏内检查 + 29 条流程 + 21 项渲染 + 600 项 JUnit** 全通过
- 性能：10 级精馏固定步 P95 `0.448 ms`（avg 0.3036 ms）；20 反应器 `20.91 µs/tick/reactor`；
  20 网络/100 节点 `230.07 µs/tick`（最差 1883 µs）；RK4 `0.58 µs/step`、单网络 `1.32 µs`（P2/P3.5 实测）
- 命令：`/chemical ...`（文档中的 `/chemistry ...` 是同一命令树的别名，两种写法都能用）

## 阅读路线

| 你是 | 建议顺序 |
| --- | --- |
| 第一次接触项目 | [01 概览](01-overview.md) → [02 架构](02-architecture.md) |
| 想玩/做实验 | [01 概览](01-overview.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) → [10 实验剧本](10-thermal-demo.md) |
| 要搭产线/做流程 | [11 P3 流程仿真](11-p3-flowsheet.md) → [04 装置与管网](04-apparatus-network.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) |
| 要精馏/反应器/分离建模 | [P3.5 里程碑报告](p3/p3.5-report.md) → [精馏数学规格](p3/distillation-spec.md) → [热力学验证](p3/thermo-validation.md) → [11 §11.8](11-p3-flowsheet.md) |
| 要做结构/多通道/路线 | [12 P3.6 结构沙盒/通道/路线](12-p3.6-sandbox.md) → [沙盒设计](p3/p3.6-design.md) → [多通道数据](p3/p3.6-data.md) → [路线浏览器](p3/route-browser.md) → [P3.6 报告](p3/p3.6-report.md) |
| 要写数据包/加反应 | [05 数据格式](05-content-schema.md) → [08 扩展指南](08-extending.md) → [P2 迁移报告](p2/migration-report.md) |
| 要改内核/调性能 | [03 仿真内核](03-simulation-kernel.md) → [07 测试与性能](07-testing-and-performance.md) |
| 要改管网/装置/红石 | [04 装置与管网](04-apparatus-network.md) → [03 仿真内核](03-simulation-kernel.md) |
| 排障/验收 | [07 测试与性能](07-testing-and-performance.md) → [09 已知限制](09-changelog-and-roadmap.md) |

## 文档地图

| 文档 | 内容 |
| --- | --- |
| [01-overview.md](01-overview.md) | 项目定位、设计原则、术语、当前能力与不变量 |
| [02-architecture.md](02-architecture.md) | 分层、包结构、tick 生命周期、注册/重载/同步边界 |
| [03-simulation-kernel.md](03-simulation-kernel.md) | `com.chemical.sim`：状态向量、质量作用/Arrhenius、能量方程、RK4 自适应、零分配、催化剂失活、压力耦合、隐式求解器预研、P3 分层/单位/求解器、P3.5 tier-2 热力学/PFR/精馏/分离、P3.6 通道如何编译进 ODE 网络、JUnit |
| [04-apparatus-network.md](04-apparatus-network.md) | 容器、器材、端口/密封、管道节点、流量规则、蒸馏/过滤/分离、仪器、红石控制、连续设备（P3.4 5 个 + P3.5 5 个）与流程命令、P3.6 通道面板同步、`vessel channels`/`routes` 命令、同步 |
| [05-content-schema.md](05-content-schema.md) | 物质/反应/器材/规则/content_pack 的 JSON 字段、结构/官能团、反应通道（计量/动力学/条件/催化剂）、催化剂失活字段、ODE 迁移状态、P3 properties/守恒门、P3.5 二元 VLE/溶解度数据、通道审计 |
| [06-gameplay-and-instruments.md](06-gameplay-and-instruments.md) | 操作流程、配置手杖、控温/蒸馏/结晶实验、红石闭环、控压、安全与诊断、实验手册、P3.4/P3.5 连续设备操作、P3.6 通道面板/路线屏/路线命令 |
| [07-testing-and-performance.md](07-testing-and-performance.md) | 测试分层、命令、600 项 JUnit、性能预算与实测（P3.5 P95 0.448 ms）、进游戏验收清单、P2/P3.4/P3.5/P3.6 新测试与校准、1.37.0 验证 |
| [08-extending.md](08-extending.md) | 加物质/结构/官能团/ODE 反应/通道/催化剂/压力/器材/节点行为/op/内容包/unitop 设备/路线扩展；API 稳定性与测试要求 |
| [09-changelog-and-roadmap.md](09-changelog-and-roadmap.md) | 版本要点、当前已知限制、下一阶段路线、1.33→1.34/1.34→1.35/1.35→1.36/1.36→1.37 迁移指南 |
| [10-thermal-demo.md](10-thermal-demo.md) | 示例剧本：乌洛托品冰火两重天（热工况/低聚副反应）、乙酸乙酯动态平衡（可逆 + 移走产物）；复现命令与坐标 |
| [11-p3-flowsheet.md](11-p3-flowsheet.md) | P3 分层架构/单位契约、PortGraph 与求解器、P3.4 五设备与乙酸乙酯产线、P3.5 tier-2 热力学/PFR/精馏/萃取/结晶/干燥、P3.6 通道/路线与流程层的关系、测试与限制 |
| [12-p3.6-sandbox.md](12-p3.6-sandbox.md) | P3.6：结构沙盒（规范图/价态/守恒/官能团匹配/模板/变换/登记映射）、反应通道与 28 通道数据、路线发现/命令/JEI/RouteScreen/vessel channels、测试证据与限制 |
| [p2/migration-report.md](p2/migration-report.md) | P2 数据迁移报告：123/116/7、类别参数表、逐条 duration→k0、催化剂显式参数、人工复核 |
| [p2/catalyst-tuning.md](p2/catalyst-tuning.md) | P2-G 高温催化剂失活校准：分档规则、14 条受影响反应、半衰期与 723 K 参考 |
| [p3/p3.4-report.md](p3/p3.4-report.md) | P3.4 里程碑报告：交付清单、822/29 与 241 JUnit 验证、产线读数、GUI 证据、未验证项 |
| [p3/p3.5-report.md](p3/p3.5-report.md) | P3.5 里程碑报告：tier-2 热力学、PFR/精馏/分离、1116/29 与 470 JUnit、GUI/服务器 44/0、性能与限制 |
| [p3/p3.6-report.md](p3/p3.6-report.md) | P3.6 里程碑报告：结构沙盒/通道/路线交付、1348/29 与 600 JUnit、GUI/服务器证据、限制与 P3.7 状态 |
| [p3/p3.6-design.md](p3/p3.6-design.md) | P3.6-1 结构沙盒设计：图/规范化/价态/守恒/匹配/模板/变换/目录映射的 API、语义、测试与限制 |
| [p3/p3.6-data.md](p3/p3.6-data.md) | P3.6-3 多通道数据：13 反应/28 通道逐条表、条件/速率校准口径、路线可达性、模板落地、审计扩展 |
| [p3/route-browser.md](p3/route-browser.md) | P3.6-4 路线浏览器：图/算法/条件过滤、`/chemical routes`、JEI 类别、RouteScreen、JUnit 与限制 |
| [p3/p3.7-worldgen.md](p3/p3.7-worldgen.md) | P3.7-1 资源世界生成：盐岩/石灰石/硫矿/泥炭分布、掉落、原料物品/预处理链、世界生成自测与限制 |
| [p3/thermo-validation.md](p3/thermo-validation.md) | P3.5 热力学 tier-2 验证：NRTL 参数/拟合/独立验证、γ-φ VLE 数值案例、求解器选择与刚性证据 |
| [p3/distillation-spec.md](p3/distillation-spec.md) | P3.5 精馏数学规格（CMO 平衡级）与冻结结果：D 扫描、D*=0.154、标准案例 xD/xB、Qc/Qr、限制 |
| [p3/performance-baseline.md](p3/performance-baseline.md) | P3.5 性能基线：10 级精馏 P95 0.448 ms、6 网络固定步、GC/堆、提取器质量回归 |
| [p3/baseline.md](p3/baseline.md) | P3 起点基线（1.34.0）与当时的环境/数字，供历史对照 |
| [p3/gui-test-plan.md](p3/gui-test-plan.md) | P3 GUI/专用服务器测试计划与记录；§13 产线 GUI、§14 面板复测、§17 P3.5 五设备、§18 P3.6 通道/路线 |

## 维护约定

1. **只保留当前有效文档**：不新增“阶段计划/调研草稿/一次性实验记录”；这类内容进 [09](09-changelog-and-roadmap.md) 的历史或路线节。
2. 每章开头必须有**上一章/下一章/首页**导航；新增章节要同时更新本页地图与前后导航。
3. 修改 JSON 字段或默认值：同步 [05-content-schema.md](05-content-schema.md)；修改内核数学/参数：同步 [03-simulation-kernel.md](03-simulation-kernel.md)。
4. 修改测试数量/性能数字：同步本页与 [07-testing-and-performance.md](07-testing-and-performance.md)。
5. 文档中的路径、类名、字段名以当前仓库为准；示例代码必须能对应真实类。
6. 版本号只在发布（准备部署 jar）时更新，格式 `chemical-X.Y.Z`。
