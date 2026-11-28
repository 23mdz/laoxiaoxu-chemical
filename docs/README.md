# Chemical 文档库

> 这里是 **Chemistry（化学）** 模组的唯一文档库。所有设计、数据格式、内核数学、玩法与测试说明都在本目录，
> 不再保留一次性计划、实验记录或历史草稿。历史版本要点见 [09-changelog-and-roadmap.md](09-changelog-and-roadmap.md)。

- 当前版本：`chemical-1.31.0（Forge 1.20.1-47.4.28，Java 17）`
- 内容规模：**182 种物质、124 条反应、99 件器材（60 件可放置）**
- 验证状态：**351 项游戏内检查 + 27 条流程 + 17 项渲染 + 18 项 JUnit** 全通过
- 性能：RK4 `0.58 µs/step`（0.01 B/step）；20 反应器 `20.87 µs/tick/reactor`；20 网络/100 节点 `82.21 µs/tick`

## 阅读路线

| 你是 | 建议顺序 |
| --- | --- |
| 第一次接触项目 | [01 概览](01-overview.md) → [02 架构](02-architecture.md) |
| 想玩/做实验 | [01 概览](01-overview.md) → [06 玩法与仪器](06-gameplay-and-instruments.md) |
| 要写数据包/加反应 | [05 数据格式](05-content-schema.md) → [08 扩展指南](08-extending.md) |
| 要改内核/调性能 | [03 仿真内核](03-simulation-kernel.md) → [07 测试与性能](07-testing-and-performance.md) |
| 要改管网/装置 | [04 装置与管网](04-apparatus-network.md) → [03 仿真内核](03-simulation-kernel.md) |
| 排障/验收 | [07 测试与性能](07-testing-and-performance.md) → [09 已知限制](09-changelog-and-roadmap.md) |

## 文档地图

| 文档 | 内容 |
| --- | --- |
| [01-overview.md](01-overview.md) | 项目定位、设计原则、术语、当前能力与不变量 |
| [02-architecture.md](02-architecture.md) | 分层、包结构、tick 生命周期、注册/重载/同步边界 |
| [03-simulation-kernel.md](03-simulation-kernel.md) | `com.chemical.sim`：状态向量、质量作用/Arrhenius、能量方程、RK4 自适应、零分配、JUnit |
| [04-apparatus-network.md](04-apparatus-network.md) | 容器、器材、端口/密封、管道节点、流量规则、蒸馏/过滤/分离、仪器、同步 |
| [05-content-schema.md](05-content-schema.md) | 物质/反应/器材/规则/content_pack 的 JSON 字段、示例、ODE 迁移状态 |
| [06-gameplay-and-instruments.md](06-gameplay-and-instruments.md) | 操作流程、配置手杖、控温/蒸馏/结晶实验、安全与诊断 |
| [07-testing-and-performance.md](07-testing-and-performance.md) | 测试分层、命令、覆盖、性能预算与实测、进游戏验收清单 |
| [08-extending.md](08-extending.md) | 加物质/反应/ODE 参数/器材/节点行为/op/内容包；API 稳定性 |
| [09-changelog-and-roadmap.md](09-changelog-and-roadmap.md) | 版本要点、当前已知限制、下一阶段路线 |

## 维护约定

1. **只保留当前有效文档**：不新增“阶段计划/调研草稿/一次性实验记录”；这类内容进 [09](09-changelog-and-roadmap.md) 的历史或路线节。
2. 每章开头必须有**上一章/下一章/首页**导航；新增章节要同时更新本页地图与前后导航。
3. 修改 JSON 字段或默认值：同步 [05-content-schema.md](05-content-schema.md)；修改内核数学/参数：同步 [03-simulation-kernel.md](03-simulation-kernel.md)。
4. 修改测试数量/性能数字：同步本页与 [07-testing-and-performance.md](07-testing-and-performance.md)。
5. 文档中的路径、类名、字段名以当前仓库为准；示例代码必须能对应真实类。
6. 版本号只在发布（准备部署 jar）时更新，格式 `chemical-X.Y.Z`。
