# P7 教学、文档与多人手册

> 上一章：[14 P3.8 趋势/PID/可视化](14-p3.8-visualization.md) | [文档首页](README.md) | 下一章：无（P7 是贯穿阶段，回到首页按角色选阅读路线）

本手册覆盖 P7.1–P7.5：**「怎么想」教学章、三层文档索引、幽默命名层规则、服务器条例配置示例、双客户端验收状态**。
它同时收录本轮（P6b.6–P6c）新增的两条命令：`/chemical propose` 与 `/chemical flowsheet plan`。

> **状态声明（2026-12-12）**：本轮只做文档与命令实现，**跳过 client / 2 h soak 复跑**。
> 新命令由 JUnit 覆盖（全量 **1145 项 / 152 套件 / 0 失败**），SELFTEST **没有新增检查项**；
> `tools/verify.ps1 -SkipClient` 实测 **AUDIT/JAR/GIBBS/BUILD OK + SELFTEST 2223 checks + 29 walkthroughs**（2026-12-12）。
> 幽默命名层只冻结规则、未批量改名；P7.1/P7.2 的「无背景 30 分钟」真人验收与三人服务器 2 h session **均未做**。

## P7.1 「怎么想」：先学两条判断线

化学线不是配方表。整条主线只有两个问题：**怎么分开**、**怎么转化**。把这两个问题问对，路线浏览器和事故报告就都是教材，而不是查询工具。

### 7.1.1 分离靠物理性质

分离不靠"这瓶液体叫什么"，靠两瓶液体的物理性质差多少：

| 差异 | 装置 | 在游戏里怎么看 |
| --- | --- | --- |
| 沸点差（挥发度） | 加热套 + 分馏柱/蒸馏头 + 冷凝器 | `/chemical routes` 的 `conditions` 里有温度窗口；`/chemical flowsheet plan` 会把 `DISTILLS` 映射成蒸馏头、分馏柱、冷凝器 |
| 溶解度差（固液） | 过滤器 + 漏斗、分离漏斗 | 步骤的 `vessel_flags` 出现 `FILTERS` / `SEPARATES` |
| 相态差（气/液/固） | 冷凝器、干燥管、气体钢瓶 | 步骤的 `phase = GAS` 会额外要一个气体钢瓶；`CONDENSES` / `DRIES` 各有对应器材 |
| 凝固点差 | 冷却（冷却夹套） | 温度窗口上限低于室温时，dry-run 计划会列出 `cooling_jacket` |

教学用法：随便挑一个产物，`/chemical routes <target>` 打印每一步的 `conditions`，让学生把"为什么这一步要 110 °C、为什么那一步要抽真空"讲出来。讲不出，说明还停在背配方的层面。

### 7.1.2 转化靠反应条件

同一个反应釜里，转化率由条件决定，而不是由"反应名"决定：

- **温度窗口** `min_temperature` / `max_temperature`：窗口外反应不匹配，不是"慢一点"。
- **pH 窗口** `ph_range`：酸碱环境是硬门槛。
- **压力窗口** `pressure_range_kpa`：过压是物理后果（见 7.1.3 的事故报告）。
- **催化剂**：`catalysts[]` 的克数与活性决定速率；活性会衰减、可被毒物抑制、可被再生剂恢复。
- **容器能力** `vessel_flags`：`REACTOR`、`MIXES`、`DISTILLS`、`ELECTROLYSES` 等，决定"这一步至少需要什么器材"。

教学用法：`/chemical feasibility <reaction_id>` 给三态+平衡态（FEASIBLE / INFEASIBLE / EQUILIBRIUM / UNKNOWN）。**UNKNOWN 不是"不可行"**，是数据不足，必须原样讲。

### 7.1.3 用事故报告当教材

事故不是惩罚，是**唯一会把"当时到底发生了什么"写成数据的东西**。

- 过压/点燃导致容器爆燃时，爆心会掉落 `chemical:incident_report`（事故报告物品）。
- 右键读摘要；Shift+右键读最近一段压力趋势点。
- 报告里冻结了：爆心坐标、被毁容器（`container_apparatus`）、爆燃时温度、主导物质、当时生效的压力上限 `limit_kpa`、峰值压力 `peak_pressure_kpa`、过压发生的 tick，以及爆燃前 60 s 的 `pressure_kpa` 趋势，`cause` 为 `ignition` / `overpressure` / `unknown`。
- 服务端日志同步留下：
  - `Incident report (<cause>): ... peak ... kPa, ... curve point(s) ...`
  - `Incident report dropped at ... (blast centre ...)`
  - `Blast residue: N scorched block(s) around ...`
  - `Explosion at ... (<kg> kg TNT equivalent, radius ..., preserve drops ...)`

教学流程（5 分钟一课）：

1. 先读 `limit_kpa`，再读 `peak_pressure_kpa`：判断是"没看表"还是"表都来不及看"。
2. 看 `cause`：`overpressure` 讲压力窗口，`ignition` 讲可燃物与点火源。
3. 看趋势点：压力是"慢慢爬"还是"一步顶穿"，对应操作习惯不同。
4. 让学员写一句事故结论（谁、哪台设备、哪个条件、下次怎么改），这就是"怎么想"的作业。

### 7.1.4 用路线浏览器当地图（而不是当答案）

`/chemical routes <target>` 用现有反应数据算路线，打印每一步的输入/产物、条件窗口、催化剂。它说的是"数据里能走通的路"，不是"现实里一定发生"。

`/chemical propose <target>` 是本轮新增的**候选**命令：

```
/chemical propose ester
propose ester: 1 candidate template rule(s), 0 authored reaction(s) (UNVERIFIED - not a feasibility claim)
candidate template rules: 1
  - gen_hydroxyl_carboxyl_ester target=ester requires=[HYDROXYL, CARBOXYL] source=TEMPLATE verified=false feasibility=UNKNOWN
authored data reactions producing ester: 0
  none: no hand-authored reaction declares ester as a product
note: TEMPLATE candidates are unverified proposals; UNKNOWN is not 'infeasible' and not 'feasible' either
```

读法：

- `source=TEMPLATE verified=false feasibility=UNKNOWN` = **作者写的模板候选**，没有经过任何可行性判定，**不能当"可行"用**。
- `source=DATA verified=true` = 数据表里的**手写反应**（"verified"指作者整理过，不指热力学筛查通过）。
- 两类永远分组显示，不合并；目标物质带官能团数据时，还会多一行 `ESTIMATED` 基团贡献估算（见 7.2 L3）。

`/chemical flowsheet plan <target>` 把第一条路线变成**干跑设备清单**（dry-run，不放置方块）：

```
/chemical flowsheet plan <target>
flowsheet plan (dry-run) for <target>: 1 route(s) from RouteBrowser   ← 无路线时改印 NO_ROUTE: ...
route 1: <n> step(s), raw materials: <id, ...>
  <k>. <reactants> -> <step id> -> <products>
     conditions: ...
     needs: <apparatus family, ...>
equipment requirement (dry-run, aggregate): <m> kind(s)
  <apparatus family> x<count>
  ...
dry-run: 0 blocks placed; this is a plan only (build the devices yourself)
```

无路线时第一条消息以 `NO_ROUTE` 开头（例如 `NO_ROUTE: unknown target ...` 或 `NO_ROUTE: no route to ...`）。**它只规划第一条路线、只给设备种类与数量，不校验你已经放下的设备、不算容量、不落方块。**

## P7.2 三层文档

### L1 玩家层（30 分钟上手，无化学背景）

目标：装好、进游戏、做第一个实验、看懂仪表。

| 文档 | 用途 |
| --- | --- |
| [00 新手入门](00-新手入门.md) | 安装、启动、基本操作、第一个实验、术语表、常见错误 |
| [06 玩法与仪器](06-gameplay-and-instruments.md) | 仪器与交互、GHS 危害、事故与界面 |
| [10 实验剧本](10-thermal-demo.md) | 可直接照做的热学 demo |
| [14 P3.8 可视化](14-p3.8-visualization.md) | 趋势、PID、流股表（可选） |

L1 阅读顺序：00 → 06 §6.0 → 10。看仪表卡住时回 06 查键位与交互。

### L2 数据包作者层（每字段一行说明 + 示例）

目标：加一条物质、改一条反应、加一条模板规则，不需要读 Java。

主文档：[05 数据格式](05-content-schema.md)（字段全表）、[08 扩展指南](08-extending.md)（流程）、[12 P3.6 沙盒](12-p3.6-sandbox.md)（模板与通道）、[P4.4 ContentPack v3](p4/contentpack-v3.md)（内容包清单）。

必会字段速查（完整说明以 05 为准）：

| 文件 | 字段 | 一行说明 |
| --- | --- | --- |
| `substances/*.json` | `id` / `formula` | 唯一 id 与化学式（审计用，不能与结构矛盾） |
| | `state` | `solid` / `liquid` / `gas`；`gas` 走分压活度 |
| | `functional_groups` | 可选官能团标签；缺省=无数据，**不会**被猜出来 |
| `reactions/*.json` | `op` | `none`=ODE 反应；`distill/filter/...`=单元操作 |
| | `inputs` / `outputs` | `{id, grams, ...}`，克数必须 > 0 |
| | `vessel_flags` | 容器/附件能力（`REACTOR`、`DISTILLS` 等） |
| | `min_temperature` / `max_temperature` | 匹配硬门槛（°C），窗口外不反应 |
| | `kinetics` | `op` 为 `none` 时必填，`solver` 必须是 `"ode"` |
| `generator/rules.json` | `id` | 规则唯一 id |
| | `target` | 产物类别 token（`salt` / `ester` / `carboxyl` / `dihalide` / `amide`） |
| | `required_capabilities` | 反应物需要的官能团/能力标签 |
| | `source` | 必须是 `"TEMPLATE"`（候选，不是已验证反应） |

生成器规则示例（`data/chemical/generator/rules.json`，本轮落地 5 条）：

```json
{"schema": 1, "rules": [
  {"id": "gen_acid_base_salt", "target": "salt",
   "required_capabilities": ["ACID", "BASE"], "source": "TEMPLATE"},
  {"id": "gen_hydroxyl_carboxyl_ester", "target": "ester",
   "required_capabilities": ["HYDROXYL", "CARBOXYL"], "source": "TEMPLATE"},
  {"id": "gen_aldehyde_oxidizer_carboxyl", "target": "carboxyl",
   "required_capabilities": ["ALDEHYDE", "OXIDIZER"], "source": "TEMPLATE"},
  {"id": "gen_alkene_halogen_dihalide", "target": "dihalide",
   "required_capabilities": ["ALKENE", "HALOGEN"], "source": "TEMPLATE"},
  {"id": "gen_amine_acyl_chloride_amide", "target": "amide",
   "required_capabilities": ["AMINE", "ACYL_CHLORIDE"], "source": "TEMPLATE"}
]}
```

纪律：`target` 与 `required_capabilities` 只是**数据声明的类别**，不会从名称或化学式推断；规则缺字段、多字段、`source` 非 `TEMPLATE`、id 重复都会被 `ProposalEngine` 直接拒绝（宁可加载失败，也不静默丢弃）。

### L3 开发者层（javadoc + SPI 示例）

目标：改内核、加设备、写测试。入口文档：[02 架构](02-architecture.md)、[03 仿真内核](03-simulation-kernel.md)、[04 装置与管网](04-apparatus-network.md)、[07 测试与性能](07-testing-and-performance.md)。类级契约看 javadoc（例如 `RouteBrowser`、`RouteQuery`、`ProposalEngine`、`GroupContribution`、`ReactionRegistry#parse`）。

不启动游戏也能算路线（JUnit 就是这么测的）：

```java
// 用当前注册的反应表构路线浏览器
RouteBrowser browser = RouteBrowser.of(ReactionRegistry.all());
RouteResult result = browser.routes(RouteQuery.of("ethyl_acetate")
        .withMaxSteps(4).withMaxRoutes(1));
if (result.hasRoutes())
    System.out.println(RouteReport.summary(result.routes().get(0)));
```

读生成器规则与基团估算：

```java
ProposalEngine engine = ProposalEngine.load();                 // 读 data/chemical/generator/rules.json
List<ProposalRule> rules = engine.candidates("ester");         // 产物类别匹配
GroupContribution.Estimate e = GroupContribution.estimate(List.of("hydroxyl", "carboxyl"));
// e.known() == true -> ESTIMATED（Ea=73.0 kJ/mol, log10(k0)=12.8），否则 UNKNOWN 且数值为 NaN
```

SPI/数据边界的现有约定：`com.chemical.api` 的稳定接口 + 数据 JSON（数据包）优先于代码分支；任何新规则先进 JSON，再加 javadoc 说明解析纪律，最后才进 Java。

## P7.3 幽默命名层

P7.3 的原则是**命名承载机制记忆**，不是单纯搞笑。规则冻结如下：

1. **只改显示名，不改 id**：物品/成就/事件的中英显示名可以玩梗，`id`、JSON 字段、命令参数、存档键**永不变**。数据包与旧存档因此永远不受影响。
2. **不可误导**：名字不得暗示不存在的机制。反例：把普通烧杯叫"反应釜"、把冷却夹套叫"压缩机"。命名可以好笑，但玩家照名字操作必须不出错。
3. **双语同步**：`assets/chemical/lang/{en_us,zh_cn}.json` 成对新增，键数对齐；成就名在 `data/chemical/advancements/`，事件名随事故报告/日志文案走。
4. **一条梗记一条机制**：候选示例（**尚未落地**，仅说明方向）——
   - 事故报告 → 「压力表的最后读数」：提醒"先看表"。
   - 冷却夹套 → 「别让它烧起来」：提醒温度窗口上限。
   - 分馏柱 → 「沸点排队」：提醒分离靠沸点差。
   - 干燥管 → 「水汽止步」：提醒除水是独立一步。
5. **默认描述性命名**：拿不准就不改名。当前发布数据里的物品、成就、事件仍是描述性命名；P7.3 只完成了规则与示例，**没有批量改名，也没有做"幽默是否误导"的真人测试**。

## P7.4 服务器条例配置示例

### 7.4.1 安全开关：`config/chemical/safety.json`

内置默认在 `data/chemical/safety/builtin.json`，服务器可用 `config/chemical/safety.json` 覆盖（同名字段，后读覆盖前读）。改完执行 `/chemical reload`（权限 2）即可重新加载，无需重启（`ChemicalMod.reloadData()` → `SafetyRegistry.reload()`）。

```json
{
  "pressure_limit_kpa": 300.0,
  "enable_overpressure": true,
  "enable_bumping": true,
  "enable_toxic_gas": true,
  "enable_corrosion": true,
  "explosion_enabled": true,
  "explosion_radius_cap": 3.0,
  "preserve_explosion_drops": true,
  "hazards": {
    "corrosive": {"enabled": true, "max_level": 5},
    "flammable": {"enabled": true, "max_level": 5},
    "toxic":     {"enabled": true, "max_level": 5},
    "reactive":  {"enabled": true, "max_level": 5}
  }
}
```

字段含义与条例建议：

| 字段 | 作用 | 条例建议 |
| --- | --- | --- |
| `pressure_limit_kpa` | 压力上限；超过后过压后果生效 | 公共服可降到 250 留缓冲；教学服保持 300 |
| `enable_overpressure` | 超压后果总开关 | 新手周开 `false`，活动周恢复 |
| `enable_bumping` | 暴沸后果开关 | 与搅拌器/加热套教学一起开 |
| `enable_toxic_gas` | 有毒气体后果开关 | 有未成年人时先关 |
| `enable_corrosion` | 腐蚀后果开关 | 与防腐涂层教学一起开 |
| `explosion_enabled` | **爆炸权限总闸** | 活动服务器开，休闲服可关 |
| `explosion_radius_cap` | 爆炸半径上限（1..8 格，默认 3） | 主基地旁建议 2；野外矿区可 4 |
| `preserve_explosion_drops` | 爆炸保留掉落 | 开：事故可回收；关：惩罚更重 |
| `hazards.<维度>.enabled` | 单维 GHS 危害开关（corrosive/flammable/toxic/reactive） | 按周目主题逐维开 |
| `hazards.<维度>.max_level` | 单维等级上限（0..5，0 保留数据但禁用该维） | 新手服 2；标准服 5 |

### 7.4.2 权限、事故日志与化工区标记

- **权限**：整棵 `/chemical` 命令树要求权限等级 2（op）。`/chemical give`、`/chemical content reload`、`/chemical reload` 同样在 2 级；普通玩家不该有。
- **事故日志**：服务端日志里的 `Incident report (...)`、`Incident report dropped at ...`、`Blast residue: ...`、`Explosion at ...` 就是审计流水；事故现场还会留 `chemical:incident_report` 物品（7.1.3）。
- **化工区标记**：模组**没有**专门的"区域标记方块"，别把告示牌说成机制。可行做法是原版手段 + 本模组的只读诊断：
  1. 用原版告示牌/旗帜/地图标记四区边界（生活区、储存区、反应区、试验区），并拉一条物理缓冲带（爆炸半径上限 + 缓冲距离）。
  2. 反应区集中放反应釜/蒸馏/电解，储存区只放**常压**容器，生活区与反应区之间禁止共用走廊。
  3. 用 `/chemical flowsheet`（拓扑/设备/边/诊断）、`/chemical debug network`（泵/夹套）、`/chemical balance`（物料/能量守恒）核对现场状态，而不是靠记忆。
- **三人服务器条例示例**（机制钩子全部对应上面的真实开关）：
  1. 开反应釜需在聊天报备：目标产物 + 温度窗口 + 压力预期。
  2. 压力表读数 `> 0.8 × pressure_limit_kpa` 必须停火泄压；`> 1.0 ×` 视为事故，保留 `incident_report` 复盘。
  3. 爆破类物品只在划定的试验区内使用；`explosion_radius_cap` 周末活动版 2，工作日 3。
  4. 每次事故后由非操作者读 `incident_report` 写三行结论（设备、条件、下次改动），贴到告示牌。
  5. 化工区内的管线改动前先跑 `/chemical flowsheet diagnostics` 截图。

> 以上条例是**给服务器管理员的示例模板**，不是模组内置规则；本轮没有做三人服务器 2 h 真人 session（见 7.5）。

## P7.5 双客户端与多人验收状态

| 项目 | 结论 | 证据 |
| --- | --- | --- |
| 双真实客户端同时进同一专用服务器 | **PASS**（单次运行） | [P4.5 双客户端证据](p4/p4.5-dual-client-evidence.md)：2026-12-06，客户端 A `laoxiaoxu` 19:37:41 加入、客户端 B `p3client3` 19:40:04 加入，`list` 显示 2/8，A 看到 B 加入聊天，B 被 RCON kick 后重新加入；两端均为真实 Forge 47.4.x 客户端 + 同一 `chemical-1.46.0.jar` |
| 同世界 flowsheet 同步 | **PASS**（单次运行） | 同上：`/chemical flowsheet report` 每 tick 推进、`devices=4 ... edges=3`、`last solve: CONVERGED iterations=1 residual=0.00`；服务器 `forge tps` 20.000 |
| 双在线时的区块卸载/恢复 | **未验证** | 本轮未跑 client；README「已知未验证」仍保留该项 |
| 双在线背包对比 | **未验证** | 同上 |
| 客户端鼠标破坏方块 | **未验证** | 同上 |
| 2 h 专用服务器 soak | **未通过（ABORTED）** | [P4.5 soak 证据](p4/p4.5-soak-evidence.md)：实际 4020.8 s（约 67 分钟），watch 4040 s，未达 7200 s；TPS 20.000、FGC 0、6/6 CONVERGED 每样本，但**不能替代 2 h 验收** |

本轮（P6b.6–P7）**没有复跑 client 与 soak**，所以上表状态不变：双客户端是单次 PASS + 三项未验证；2 h soak 仍是 ABORTED。任何"双客户端/2 h 已验收"的说法都超出了现有证据。

## P7.6 P6b.6–P6c 命令速查

| 命令 | 做什么 | 输出纪律 |
| --- | --- | --- |
| `/chemical propose <target>` | 列出 `data/chemical/generator/rules.json` 里匹配目标类别（或已注册物质 id / 其官能团与能力标签）的候选规则；目标为已注册物质时附加基团贡献估算 | 每条候选 `source=TEMPLATE verified=false feasibility=UNKNOWN`；手写反应单独 `source=DATA verified=true`；估算非数据时 `UNKNOWN` 且不编数字 |
| `/chemical flowsheet plan <target>` | 用 `RouteBrowser` 第一条路线输出步骤 + 设备需求（dry-run，不放置） | 无路线首行 `NO_ROUTE: ...`；有路线最后一行 `dry-run: 0 blocks placed` |
| `/chemical routes <target> [maxSteps]` | 现有路线浏览器：路线、条件窗口、催化剂 | 仍是"数据里能走通"，不是可行性承诺 |
| `/chemical feasibility <reaction_id> [--electrolysis]` | 三态+平衡态 Gibbs 判定 | `UNKNOWN` 不当"不可行" |

代码位置：

- `com.chemical.reaction.generator.ProposalEngine` / `ProposalRule` / `ProposalReport`（规则与双标渲染）
- `com.chemical.reaction.generator.GroupContribution`（5 个基团贡献，ESTIMATED/UNKNOWN）
- `com.chemical.command.FlowsheetPlan`（P6c 纯文本干跑计划）
- 数据：`src/main/resources/data/chemical/generator/rules.json`

## P7.7 已知未验证 / 未实现

- **P6b.6 规则只有 5 条**（酸+碱→盐、醇+酸→酯、醛+氧化剂→羧酸、烯烃+卤素→二卤代、胺+酰氯→酰胺），且**不做可行性判定**：`/chemical propose` 的候选永远是 `UNKNOWN`。
- **P6b.7 的 Ea/k0 是 ESTIMATED 工程估计**，没有文献来源，不得当实测常数使用；物质没有官能团数据时返回 `UNKNOWN`（数值为 `NaN`，不伪造）。
- **P6c 只规划第一条路线**，只给设备种类与数量；不校验已放置设备、不算容量、不落方块；`NO_ROUTE` 只说明当前数据与默认 raw materials 下没算到路线。
- **P7.1/P7.2**：没有做"无化学背景玩家 30 分钟按文档出产物"的真人计时验收。
- **P7.3**：幽默命名规则已冻结，未批量落地，未做"是否误导"的真人测试。
- **P7.4**：三人服务器 2 h 条例 session 未做；条例为示例模板。
- **P7.5**：双客户端三项未验证、2 h soak ABORTED，本轮未复跑。
- **SELFTEST 未新增检查项**；新命令的验证来自 JUnit（`ProposalEngineTest`、`ProposalCommandTest`、`GroupContributionTest`、`FlowsheetPlanTest`、`FlowsheetPlanCommandTest`）。

## P7.8 交叉阅读

- 路线与条件：[P3.6 路线浏览器](p3/route-browser.md)、[03 仿真内核 §3.8](03-simulation-kernel.md)
- 数据字段：[05 数据格式](05-content-schema.md)
- 事故与安全：[06 玩法与仪器](06-gameplay-and-instruments.md)、[02 架构](02-architecture.md)
- 测试与性能：[07 测试与性能](07-testing-and-performance.md)
- 多人证据：[P4.5 双客户端证据](p4/p4.5-dual-client-evidence.md)、[P4.5 soak 证据](p4/p4.5-soak-evidence.md)
