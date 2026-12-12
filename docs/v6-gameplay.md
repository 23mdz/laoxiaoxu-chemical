# V6 最小可玩增量：天气、统计、挑战模式与事故档案

> 范围：V6 长期计划的第一批「速度优先」增量。本轮**跳过 client / soak 验收**，
> 只做服务端逻辑、命令、数据与 JUnit；双客户端与 2 h soak 的既有状态不变
> （见 [P7 教学与多人手册](p7-manual.md) P7.5）。
>
> 本轮提交：`V6 gameplay: weather, stats, challenge and incident archive`。

## 1. 天气联动（V6.1）

**行为**：敞口器皿在服务端天气下散热更快。

| 天气 | 乘子 |
| --- | --- |
| 干燥 | 1.0 |
| 下雨 | 1.25 |
| 雷暴 | 1.5 |

- 只有 **server level** 且 `level.canSeeSky(位置)` 为真时生效：有屋顶/方块遮挡
  的器皿保持干燥，客户端 level 不参与权威温度计算。
- 乘子与既有链条串成同一个乘积，最后统一 clamp 到
  `[0.25, 2.0]`：`保温块(0.5 或 1.0) × 材质(玻璃 1.0 / 特氟龙 0.9 / 陶瓷 1.1 / 钢 1.8) × 天气`。
  所以钢制器皿遇雷暴 `1.8 × 1.5 = 2.7` 会被 clamp 到 `2.0`。
- 两条温度路径（连续 ODE 边界修正与旧式指数冷却）共用这一个乘子。
- 纯函数：`VesselBlockEntity.weatherFactor(boolean raining, boolean thundering)`
  （雷暴优先，四组合可测）；三参数重载
  `environmentHeatLossFactor(adjacentInsulation, apparatusId, weatherFactor)`
  供测试直接传入天气值。旧的二参数重载等价于干燥天气，行为不变。
- 数据：`MaterialRegistry` 的材质热损表不变；天气不需要数据文件。

**未验证**：`canSeeSky` 的遮挡判定与真实下雨天只有服务端逻辑，本轮无游戏内
天气场景截图/日志；JUnit 只覆盖纯函数与乘积/clamp。

## 2. 统计面板（V6.2）

`/chemical stats` 输出**当前维度**的网络调度器读数：

| 字段 | 含义 | 来源 |
| --- | --- | --- |
| networks | 当前维度缓存的网络数 | `NetworkScheduler.networkCount(level)` |
| devices | 所有网络节点数 | `NetworkScheduler.networks(level)` 的 `nodeCount()` 求和 |
| active devices | 活跃网络内的节点数 | 同上，只累加 `active()` 网络 |
| last tick cost | 最近一次 tick 的耗时（ns） | `NetworkScheduler.lastTickCostNs(level)` |
| total scans | 进程启动以来的拓扑扫描数 | `NetworkScheduler.totalScans()` |
| total ticks | 进程启动以来的调度 tick 数 | `NetworkScheduler.totalTicks()` |
| avg | 最近一次 tick 的平均成本（µs） | `lastTickCostNs / 1000`（调度器只保留最近 tick，没有累计 ns） |

- 只读命令，不触发 `networkAt` 的按需扫描，不修改任何方块/网络。
- **权限**：`stats` 本身不额外加 `requires`；但 `/chemical` 根节点现有的
  `hasPermission(2)` 门槛保持不变（整棵调试树仍是管理员工具）。因此普通玩家
  仍不能执行 `/chemical stats`，这是现状而不是「无权限限制」的完整实现。
- 纯格式函数：`ChemicalCommands.networkStatsLines(dimension, NetworkStatsView)`，
  设备/活跃设备/ns/scans/ticks/µs 逐项可测。

## 3. 挑战模式（V6.3）

数据文件：`data/chemical/safety/challenge.json`

```json
{
  "enabled": false,
  "explosion_multiplier": 1.5,
  "yield_penalty": 0.1
}
```

- **默认关闭**：`enabled=false` 时爆炸倍率与产量因子都返回 1.0，标准平衡、
  既有 JUnit 与 SELFTEST 都不受影响。
- 启用后：
  - 爆炸半径 ×1.5 —— 在 `ExplosionSafety` 里对「已经过材质失效模式缩放」
    的半径再乘一次（纯函数 `challengeRadius(double)`），之后才执行爆炸与
    焦痕；玻璃/陶瓷碎壳与钢/特氟龙变形的相对差异保留。
  - 产量 ×0.9 —— 在连续产线指标 `PlantIndicators` 的产品流上乘以
    `1 - yield_penalty`，产量（molar/mass）与纯度按同一份 90% 产品流计算。
    这是**指标/统计口径的惩罚，不改反应动力学与实际投入产出**；反应引擎的
    产物质量本轮没有改。
- 读取与开关：
  - 启动后首次访问时从 classpath 读 `challenge.json`，缺失/坏文件回退到
    关闭 + 1.5/0.1，不会让服务器起不来。
  - `/chemical challenge` 打印当前状态与倍率；`/chemical challenge on|off`
    只切换**当前运行期**，不写回 JSON。
  - `/chemical reload` 会重新读取 `challenge.json`（与其他数据表一起）。
  - 数值 clamp：爆炸倍率 `1.0..4.0`（挑战不允许缩小爆炸），产量惩罚
    `0.0..0.9`；NaN 回退默认值。
- 代码：`com.chemical.chemistry.ChallengeMode`（纯 Java + Gson，无需 Forge
  启动，JUnit 可断言出厂默认与启用倍率）。

## 4. 事故档案（V6.4）

`/chemical incidents`：以玩家为中心、半径 **32 格**内，列出**可读的
`incident_report` 掉落物**（`IncidentReportItem.isReport`），按距离由近到远，
最多显示 **10 条**，只读，不消耗/不改写物品 NBT。

- 每条一行：距离、事故 game tick、原因（`ignition`/`overpressure`/`unknown`）、
  峰值压力、器皿 apparatus id、主要物质与温度。
- 没有可读报告时：首行 `0 of 0`，第二行提示「事故爆炸中心会掉落报告」。
- 控制台/RCON 没有玩家时明确报错，不会退回全局扫描。
- 纯格式：`com.chemical.command.IncidentArchive.lines(List<Found>)`；世界扫描
  只在 `ChemicalCommands.incidents` 里，读 `ItemEntity` 栈、排序、取前 10。
- **边界**：只列**掉落物**（ItemEntity），箱子/背包里的报告不会出现；原版
  掉落物 5 分钟消失，所以这个「档案」本质是临时现场视图，不是持久档案库；
  真正的长期档案仍依赖玩家把报告收进容器或复制 NBT。

## 5. 图鉴（现状与缺口）

- 现有「图鉴」是两条独立的文字入口，不是统一收集系统：
  - `/chemical glossary ...`：客户端本地化学词典（`data/chemical/glossary/terms.json`，
    V3.3），支持 `--lang en|zh` 与可点击跳转；由客户端命令树注册，服务器不参与。
  - `chemical:lab_manual` 实验手册（3 章 10 页，粒子预览、Routes）以及
    `docs/ponder-chapters.md` 的 Ponder 章节文本。
- 缺口：
  - 没有「首次合成/首次目击自动解锁」的图鉴收集与持久化；没有统一的 GUI
    图鉴目录（术语、器材、反应、事故报告各自为政）。
  - `incident_report` 的可读内容目前只在物品 tooltip/右键聊天里出现，未进入
    图鉴条目。
  - 没有图鉴完成度、成就联动或服务器共享进度。

## 6. 多人协作现状与缺口（V6.5）

**现状**：

- 网络拓扑/反应/温度都是服务端权威；`NetworkScheduler` 按 level 缓存，
  区块卸载时丢弃状态（`unload`），多人同服不会各算一套。
- 双真实客户端同服：单次 **PASS**（2/8 在线、两端 flowsheet 报告一致、
  kick 后重连；见 [P4.5 双客户端证据](p4/p4.5-dual-client-evidence.md)），
  但**只跑过一次**。
- 双在线时的区块卸载/恢复、双在线背包对比、客户端鼠标破坏方块：**未验证**
  （本轮跳过 client）。
- 2 h soak：此前 **ABORTED**（4020.8 s），不能当 2 h 验收。
- 事故报告是普通物品：任何玩家都能捡起、右键读、放进箱子，天然可共享；
  `/chemical incidents` 对当前维度所有玩家生效（只读）。
- 天气、挑战模式、安全开关都是**服务器全局**配置，没有按玩家/按队伍覆盖。

**缺口**：

- 没有权限/归属系统：谁都能拆别人的装置、改公共产线、读所有事故；
  没有「这条产线属于谁」的元数据。
- 没有共享 KPI/统计面板（`/chemical stats` 是全局网络统计，不按玩家分）。
- 没有并发编辑保护或协作锁；两台玩家同时改同一网络时仍以服务端 tick 为准。
- 挑战模式/天气影响所有玩家，不能按队伍开启。

## 7. 命令速查（V6 新增）

| 命令 | 作用 | 只读 |
| --- | --- | --- |
| `/chemical stats` | 当前维度网络数/设备数/活跃设备/tick 成本/scans/ticks/平均 µs | 是 |
| `/chemical incidents` | 玩家 32 格内最近 10 条事故报告摘要 | 是 |
| `/chemical challenge` | 打印挑战模式状态与倍率 | 是 |
| `/chemical challenge <true\|false>` | 运行期开关挑战模式（不持久化） | 否 |

## 8. 验证与测试

- JUnit：新增 4 个测试类 / 12 个用例
  - `VesselWeatherHeatLossTest`：`weatherFactor` 四组合 + 天气×材质×保温的乘积与 clamp（2）
  - `ChallengeModeTest`：出厂默认关闭、启用后 1.5/0.9、半径纯函数、数值 clamp（4）
  - `NetworkStatsFormatTest`：7 行格式与零值（2）
  - `IncidentArchiveTest`：空列表、null、单条摘要、10 条上限（4）
- 全量 `gradlew test`：**1378 tests / 180 suites**（原 1366 / 176，+12 / +4）。
- `tools/verify.ps1 -SkipClient`：AUDIT / JAR / GIBBS / BUILD / SELFTEST 结果见
  本轮执行记录；SELFTEST 保持 **2322 checks + 29 walkthroughs，0 FAIL**。
- 本轮**未跑** client 与 2 h soak；天气遮挡、真实天气画面、GUI 内事故档案
  展示均未做游戏内验证。

## 9. 交叉阅读

- 安全与事故报告：[06 玩法与仪器](06-gameplay-and-instruments.md)、
  [P7 教学与多人手册](p7-manual.md)
- 网络与性能：[04 装置网络](04-apparatus-network.md)、
  [07 测试与性能](07-testing-and-performance.md)
- 数据格式：[05 数据格式](05-content-schema.md)
