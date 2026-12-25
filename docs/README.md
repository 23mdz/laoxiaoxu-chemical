# Chemical 文档库

> **测试口径（2026-12-26）**：本文件是文档总索引，内容以仓库根 `README.md` 为准；当前测试基线为 JUnit **2710 tests / 346 suites**、SELFTEST **2571 checks + 29 walkthroughs**。

> **第一次玩？** 先看 [00 新手入门](00-新手入门.md)，10 分钟装好并做完第一个实验。
>
> 这里是 **Chemical（化学）** 模组的唯一文档库。所有设计、数据格式、内核数学、玩法与测试说明都在本目录，
> 不再保留一次性计划、实验记录或历史草稿。历史版本要点见 [09-changelog-and-roadmap.md](09-changelog-and-roadmap.md)。

- 当前版本：`chemical-1.46.0（Forge 1.20.1-47.4.28，Java 17）`，**release candidate**（2 h soak 与
  双客户端联机验收进行中，未标 `RELEASE_VERIFIED`）
- 内容规模：**208 种物质、147 条反应（140 条 ODE 化学 + 7 条单元操作；其中 13 条多通道反应 / 28 个通道；20 个根反应文件 / 40 个反应模板）、
  20 条沙盒模板、99 件器材（60 件可放置）、15 个连续流程设备（P3.4 5 个 + P3.5 5 个 + P4.2 5 个：
  压缩机/吸收塔/气体分离/焙烧炉/电解槽）、
  4 种资源方块 + 6 种原料物品（P3.7）、10 个聚合物产品 + 1 个建筑方块（P3.7）、1 个 PID 控制器方块（P3.8）
  与 25 种分子结构 / 28 种官能团标注（P3.6）**
- 验证状态：**2571 项游戏内检查 + 29 条流程 + 2710 项 JUnit（346 套件）** 全通过（含 P3b 官方边界/P4b 世界设备测试）；P4.0 离子审计 24/24、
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
  见 [09 已知限制](09-changelog-and-roadmap.md)
- **P6b.6–P7（2026-12-12）**：`/chemical propose` 只有 5 条 TEMPLATE 规则，输出 `verified=false / feasibility=UNKNOWN`，
  不做可行性判定；`/chemical flowsheet plan` 只规划第一条路线、只给干跑设备清单，不校验已放置设备；
  幽默命名层只冻结规则未批量改名；无背景 30 分钟真人验收、三人服务器 2 h session 未做；
  本轮跳过 client/soak，双客户端三项未验证与 2 h soak ABORTED 的状态不变，见 [00 §0.10 P7 教学与多人手册](00-新手入门.md)。

## 阅读路线

| 你是 | 建议顺序 |
| --- | --- |
| **完全新手** | [00 新手入门](00-新手入门.md) → [06 §6.0 第一次进游戏](06-gameplay-and-instruments.md#60-第一次进游戏做什么) → [10 实验剧本](10-thermal-demo.md) |
| 第一次接触项目 | [01 概览](01-overview.md) → [02 架构](02-architecture.md) |
| 想玩/做实验 | [01 概览](01-overview.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) → [10 实验剧本](10-thermal-demo.md) |
| 要搭产线/做流程 | [11 P3 流程仿真](11-p3-flowsheet.md) → [04 装置与管网](04-apparatus-network.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) |
| 要精馏/反应器/分离建模 | [03 仿真内核](03-simulation-kernel.md) → [11 P3 流程仿真](11-p3-flowsheet.md) → [07 测试与性能](07-testing-and-performance.md) |
| 要做结构/多通道/路线 | [12 P3.6 结构沙盒/通道/路线](12-p3.6-sandbox.md) → [05 数据格式](05-content-schema.md) → [07 测试与性能](07-testing-and-performance.md) |
| 要做生存经济/聚合物/回收 | [13 P3.7 聚合物/产品/生存经济](13-p3.7-economy.md) → [05 数据格式](05-content-schema.md) → [07 测试与性能](07-testing-and-performance.md) |
| 要做过程控制/流程可视化 | [14 P3.8 趋势/PID/可视化](14-p3.8-visualization.md) → [04 装置与管网](04-apparatus-network.md) → [07 测试与性能](07-testing-and-performance.md) |
| 要做存档/内容包/API | [05 §5.7/§5.13](05-content-schema.md) → [08 §8.13](08-extending.md) → [开发者指南](developers/V17-L3-开发者指南.md) |
| 要做 core/official 边界、pack identity、guide 服务器同步或世界设备 SPI | [ADR-001](developers/ADR-001-core-official-boundary.md) → [API 契约](developers/API-CONTRACT-v1.md) |
| 要教人玩/搭服务器/看多人验收 | [00 §0.10 P7 教学与多人手册](00-新手入门.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) → [07 测试与性能](07-testing-and-performance.md) |
| 刚玩 V1–V6 新内容 | [00 §0.9 玩家手册](00-新手入门.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) |
| 要改 V1–V6 新数据/写扩展 | [L2 数据格式](data-pack-v1-v6.md) → [L3 扩展指南](dev-extend-v1-v6.md) → [平台质量](quality-platform.md) |
| 要做无机离子/沙盒/ContentPack v3/v4 | [05 §5.7.3–§5.7.4/§5.9](05-content-schema.md) → [09 变更与路线](09-changelog-and-roadmap.md) |
| 要写数据包/加反应 | [05 数据格式](05-content-schema.md) → [08 扩展指南](08-extending.md) |
| 要改内核/调性能 | [03 仿真内核](03-simulation-kernel.md) → [07 测试与性能](07-testing-and-performance.md) |
| 要改管网/装置/红石 | [04 装置与管网](04-apparatus-network.md) → [03 仿真内核](03-simulation-kernel.md) |
| 排障/验收 | [07 测试与性能](07-testing-and-performance.md) → [09 已知限制](09-changelog-and-roadmap.md) |

## 文档地图

| 文档 | 内容 |
| --- | --- |
| [00-新手入门.md](00-新手入门.md) | 从零开始：安装、启动、基本操作、第一个实验、界面速览、术语表、10 个小实验、V1–V6 玩家手册（§0.9）、P7 教学/文档/多人手册（§0.10）、常见错误 |
| [PCLFE-说明.md](PCLFE-说明.md) | PCLFE 启动 Forge 时 profile 缺少顶层 `jar` 字段导致双模块/模块解析失败：原因、确认方法与手动修复 |
| [01-overview.md](01-overview.md) | 项目定位、设计原则、术语、当前能力与不变量 |
| [02-architecture.md](02-architecture.md) | 分层、包结构、tick 生命周期、注册/重载/同步边界 |
| [03-simulation-kernel.md](03-simulation-kernel.md) | `com.chemical.sim`：状态向量、质量作用/Arrhenius、能量方程、RK4 自适应、零分配、催化剂失活、压力耦合、隐式求解器预研、P3 分层/单位/求解器、P3.5 tier-2 热力学/PFR/精馏/分离、P3.6 通道如何编译进 ODE 网络、P4.1 沙盒网络、JUnit |
| [04-apparatus-network.md](04-apparatus-network.md) | 容器、器材、端口/密封、管道节点、流量规则、蒸馏/过滤/分离、仪器、红石控制、连续设备（P3.4 5 个 + P3.5 5 个 + P4.2 5 个）与流程命令、P3.6 通道面板同步、`vessel channels`/`routes` 命令、同步 |
| [05-content-schema.md](05-content-schema.md) | 物质/反应/器材/规则/content_pack 的 JSON 字段、结构/官能团、反应通道（计量/动力学/条件/催化剂）、催化剂失活字段、ODE 迁移状态、P3 properties/守恒门、P3.5 二元 VLE/溶解度数据、通道审计、ContentPack v3/v4（P4.4；v4 只读 guides） |
| [06-gameplay-and-instruments.md](06-gameplay-and-instruments.md) | 操作流程、配置手杖、控温/蒸馏/结晶实验、红石闭环、控压、安全与诊断、实验手册、P3.4/P3.5/P4.2 连续设备操作、P3.6 通道面板/路线屏/路线命令 |
| [07-testing-and-performance.md](07-testing-and-performance.md) | 测试分层、命令、JUnit 明细、性能预算与实测（P3.5 P95 0.448 ms）、进游戏验收清单、P2/P3.4/P3.5/P3.6/P3.7/P3.8/P3.9 新测试与校准、1.40.0 验证、P4/1.46.0 验证（§7.20） |
| [08-extending.md](08-extending.md) | 加物质/结构/官能团/ODE 反应/通道/催化剂/压力/器材/节点行为/op/内容包/unitop 设备/路线扩展；P3.9 公共 API/SPI/内容包 v2/存档 schema 扩展；API 稳定性与测试要求 |
| [09-changelog-and-roadmap.md](09-changelog-and-roadmap.md) | 版本要点（1.46.0 P4 发布候选；1.40.0 合并 P3.7–P3.9；1.38/1.39 未单独发行）、当前已知限制、下一阶段路线、1.33→1.34/…/1.37→1.40 迁移指南 |
| [10-thermal-demo.md](10-thermal-demo.md) | 示例剧本：乌洛托品冰火两重天（热工况/低聚副反应）、乙酸乙酯动态平衡（可逆 + 移走产物）；复现命令与坐标 |
| [11-p3-flowsheet.md](11-p3-flowsheet.md) | P3 分层架构/单位契约、PortGraph 与求解器、P3.4 五设备与乙酸乙酯产线、P3.5 tier-2 热力学/PFR/精馏/萃取/结晶/干燥、P3.6 通道/路线与流程层的关系、测试与限制 |
| [12-p3.6-sandbox.md](12-p3.6-sandbox.md) | P3.6：结构沙盒（规范图/价态/守恒/官能团匹配/模板/变换/登记映射）、反应通道与 28 通道数据、路线发现/命令/JEI/RouteScreen/vessel channels、测试证据与限制 |
| [13-p3.7-economy.md](13-p3.7-economy.md) | P3.7：资源 worldgen/预处理、聚合物描述符、10 产品 + 绝缘方块、三条回收闭环、生存三链读数、GUI 部分通过与限制 |
| [14-p3.8-visualization.md](14-p3.8-visualization.md) | P3.8：TrendRecorder/TrendService、PID 控制器与 40.193 °C 闭环、StreamTable/Overlay/Balance 快照、Ponder 第 3 章、17 张 GUI 证据与限制 |
| [developers/ADR-001-core-official-boundary.md](developers/ADR-001-core-official-boundary.md) | **ADR-001 边界契约**：core/official 逻辑解耦、pack identity/装载事务、guide 状态与服务器进度、water 核心、世界设备 SPI、兼容矩阵与 P0–P5 计划（设计基线；P0–P4b-2b 已落地，P5 真实客户端/专用服务器验收未验证；实现状态与兼容矩阵见 ADR §1.8/§11.5） |
| [developers/V17-L3-开发者指南.md](developers/V17-L3-开发者指南.md) | **L3 开发者指南**：从零注册物质/设备/求解器、`DeviceSpi`、方块/BE/GUI/NBT、addon 研究记录、headless 产线 |
| [developers/API-CONTRACT-v1.md](developers/API-CONTRACT-v1.md) | 公开 API 契约、错误码、scope 与非目标（P3b/P4 实现状态与剩余缺口见 §5.4） |
| [developers/LANG-GLOSSARY.md](developers/LANG-GLOSSARY.md) | 中英术语表（社区校对中） |
| [developers/example-pack/](developers/example-pack/README.md) | 只读示例内容包（`line/` 产线示例、`research/` 研究 JSON） |

> P2–P4 的历史阶段记录、证据与测试记录已移出公开仓库；里程碑摘要见 [09 变更与路线](09-changelog-and-roadmap.md)。

## 维护约定

1. **只保留当前有效文档**：不新增“阶段计划/调研草稿/一次性实验记录”；这类内容进 [09](09-changelog-and-roadmap.md) 的历史或路线节。
2. 每章开头必须有**上一章/下一章/首页**导航；新增章节要同时更新本页地图与前后导航。
3. 修改 JSON 字段或默认值：同步 [05-content-schema.md](05-content-schema.md)；修改内核数学/参数：同步 [03-simulation-kernel.md](03-simulation-kernel.md)。
4. 修改测试数量/性能数字：同步本页与 [07-testing-and-performance.md](07-testing-and-performance.md)。
5. 文档中的路径、类名、字段名以当前仓库为准；示例代码必须能对应真实类。
6. 版本号只在发布（准备部署 jar）时更新，格式 `chemical-X.Y.Z`。
