# Chemical

[English](README_EN.md) | 简体中文

### !目前处于ALPHA阶段，玩法和bug尚未完善

> 在 Minecraft 里做化学实验：烧杯、烧瓶、加热、冷却、蒸馏、结晶，最后搭出能连续运行的产线。

**当前版本：`chemical-0.0.1-alpha`** · Minecraft 1.20.1 · Forge 47.3.19+（实测 47.3.19、47.4.29）· Java 17 / 18（均实测，推荐 17）

> 说明：`0.0.1-alpha` 是对外发布版本号；文档中的 V1–V7/V9 是内部里程碑编号，**内部里程碑编号 ≠ 对外版本号**。

## 这是什么

Chemical 是一个 **Forge 1.20.1 的化学实验模组**。

你把真实物质倒进玻璃仪器，控制温度和压力。它们会按化学规律反应、蒸馏、结晶。
后面还能用泵、管道、CSTR、精馏塔搭**连续产线**，用 PID 控制器自动保温。

它不要求你懂化学。第一个实验只需要：烧杯、水、盐、加热套。

> 截图在本地 `tools/gui_test/evidence/`（该目录被 `.gitignore` 忽略，不随仓库发布）；
> 验收摘要见 [07 测试与性能](../docs/07-testing-and-performance.md)。

## 能做什么

- **玻璃仪器**：99 件器材，烧杯/烧瓶/试管/冷凝管/分液漏斗/滴定管/研钵/天平，60 件可放置。
- **真实物质**：208 种物质，有密度、摩尔质量、熔沸点、颜色、危险性。
- **化学反应**：137 条反应/操作，包括酯化、皂化、硝化、氧化、发酵、聚合、沉淀、电解、燃烧。
- **连续设备**：15 个流程方块：CSTR、闪蒸罐、换热器、储罐、加热器、PFR、萃取器、结晶器、干燥器、精馏塔，以及 P4 的压缩机、吸收塔、气体分离、焙烧炉、电解槽。
- **自动控制**：泵、管道、红石、温度计开关、PID 过程控制器。
- **生存内容**：盐/石灰/硫、生物质、塑料三条链；聚合物产品可做设备、建材、回收。
- **多方块**：`chemical:multiblock_controller` 控制器 + 数据驱动图案（`data/<namespace>/multiblocks/*.json`）：大型反应器（5×5×6，17,500 mL）与多级精馏塔（3×7×3，8,500 mL / 22 板）；菜单可组装/拆解/切换图案/只读检查，并显示成熟度、端口与诊断；拆块保留内容物、补块自动恢复；JEI 图案页与手册 5.4/5.5 页提供引导。
- **教学**：实验手册（Guide 5 章 20 页 + Ponder 3 章 17 步动画）、反应路线浏览器、流股表、拓扑叠加。

## 安装

1. 准备 **Minecraft 1.20.1 Java 版** 和 **Forge 47.3.19+**（实测 47.3.19、47.4.29；低于 47.3.19 会被模组拒绝加载）。
2. 用 HMCL/PCL：安装 1.20.1 → 安装 Forge 47.3.19 或更新版本（实测 47.4.29）→ 打开游戏目录。
3. 把 **`chemical-0.0.1-alpha.jar`** 放进 `.minecraft/mods`。
4. 启动器选择 **Forge 1.20.1** 启动。
5. 主菜单 → Mods 里看到 `Chemical 0.0.1-alpha` 就装好了。

**Java**：已实测 Forge 47.3.19 在 Java 17 与 Java 18 下通过；Forge 47.4.29 在 Java 17 下通过。推荐 Java 17，Java 18 也可用，Java 19+ 未验证。PCL 等启动器请在 Java 设置里选择 17 或 18。客户端和服务端要装**同一版本**。

> 使用 PCLFE 时，如果 Forge profile 缺少顶层 `jar` 字段，会形成 vanilla + Forge 双模块，任何 mod 都无法加载。这是启动器配置问题，不是模组问题；详见 [PCLFE 说明](../docs/PCLFE-说明.md)，可运行 [tools/fix_pclfe_profile.ps1](../tools/fix_pclfe_profile.ps1) 修复。

## 5 分钟体验

> 需要创造模式 + 开启作弊（单人创建世界时勾选“允许作弊”）。

1. 进入世界，打开创造物品栏 → **“化学”** 标签。
2. 拿：烧杯、试剂瓶、温度计、电加热套。
3. 手持空烧杯，输入 `/chemical give substance water 200`，右击地面放下。
4. 手持空试剂瓶，输入 `/chemical give substance sodium_chloride 20`。
5. 手持盐瓶右击烧杯，把盐倒进去。
6. 加热套放烧杯正下方；右击加热套，设 `60 °C`、`600 W`。
7. 空手右击烧杯，看温度上升、内容物出现水和氯化钠。

更完整的图文步骤（含失败排查）见 **[00 新手入门](../docs/00-新手入门.md)**。

## 常用操作

| 你想做什么 | 怎么做 |
| --- | --- |
| 放置/打开 | 手持物品右击地面；空手右击容器打开界面 |
| 倒一部分 | **Shift + 右击** 目标容器，拖动滑杆 |
| 安装附件 | 手持温度计/冷凝管/漏斗右击容器 |
| 密封/拆附件 | **Shift + 空手** 右击容器 |
| 机器设置 | 空手或配置手杖右击加热套/搅拌器 |
| 多方块控制器 | 空手右击未成型控制器打开组装菜单；成型后空手右击打开过程菜单；潜行右击或配置手杖打开多方块菜单 |
| 流程拓扑叠加 | 按 **B** |
| 流股表 | 反应器 **S** 按钮 / 连续设备 **Streams** 按钮 / `/chemical balance ui` |
| 查配方 | 装 JEI 后按 `R` / `U`；不装也能玩 |

**按键说明**：本模组没有 F/G 默认绑定。唯一全局键是 `B`（流程拓扑叠加）。
界面内：流股表 `R` 刷新、`A` 基础/高级、`B` 叠加、`Esc` 关闭。

## 界面速览

| 界面 | 怎么打开 | 看什么 |
| --- | --- | --- |
| 反应器 `ReactorScreen` | 空手/配置手杖右击容器 | 温度、压力、pH、内容物、反应速率、通道、滴加、冷却、温度计 |
| 连续设备 `ProcessScreen` | 空手/配置手杖右击连续设备 | 温度/压力/热负荷/UA/段数/回流比；metrics；diagnostics；Streams |
| 流股表 `StreamTableScreen` | 反应器 **S** / 设备 **Streams** / `/chemical balance ui` | Streams/Devices/Balance 三页；`R/A/B/Esc` |
| 拓扑叠加 `TopologyOverlay` | 按 **B** | 设备状态、关键流股、诊断数；上限 12 设备/6 流股 |
| 过程控制器 `ControllerScreen` | 右击 `chemical:controller` | PV/SP/OUT、Kp/Ki/Kd、AUTO/MANUAL、趋势、故障确认 |
| 多方块 `MultiblockScreen` | 空手右击未成型控制器 / 成型后潜行右击或配置手杖 | 状态、成熟度、尺寸、端口、容量/板数、诊断（最多 32 条，带世界坐标）；组装/拆解/下一个图案/只读检查；滚轮翻诊断 |
| 实验手册 `GuideScreen` | 右击 `chemical:lab_manual` | 5 章 20 页；方向键翻页；粒子预览；Routes |

截图见本地 `tools/gui_test/evidence/p39/`（不随仓库发布）。

## 10 个小实验

由易到难，每个都有“点哪里、看到什么、失败怎么办”，完整版在 [00 新手入门](../docs/00-新手入门.md)。

| # | 实验 | 你练什么 |
| --- | --- | --- |
| 1 | 水 + 盐，加热到 60 °C | 装液、测温、加热套 |
| 2 | 研钵研磨后再溶解 | 研磨、固体处理 |
| 3 | 天平称量 | 质量/体积/种类读数 |
| 4 | 酸碱中和 + 酚酞 | pH、放热、指示剂 |
| 5 | 氯化银白色沉淀 | 沉淀反应、产物 |
| 6 | 碳酸钙 + 盐酸制 CO₂ | 气泡、气体泄漏 |
| 7 | 加热 80 °C 后夹套冷却 | 温度曲线、冷却夹套 |
| 8 | 蒸馏乙醇 | 蒸馏头、冷凝管、接收瓶 |
| 9 | 酯化制乙酸乙酯 | 可逆反应、回流 |
| 10 | PID 自动恒温 40 °C | 控制器、红石、趋势 |

## 截图与文档

- 新手入口：[docs/00-新手入门.md](../docs/00-新手入门.md)
- 全部文档索引：[docs/README.md](../docs/README.md)
- 玩法与仪器：[docs/06-gameplay-and-instruments.md](../docs/06-gameplay-and-instruments.md)
- 示例剧本：[docs/10-thermal-demo.md](../docs/10-thermal-demo.md)
- 连续产线：[docs/11-p3-flowsheet.md](../docs/11-p3-flowsheet.md)
- 趋势/PID/流股表：[docs/14-p3.8-visualization.md](../docs/14-p3.8-visualization.md)
- 生存经济：[docs/13-p3.7-economy.md](../docs/13-p3.7-economy.md)
- 历史里程碑与验收摘要：[docs/09-changelog-and-roadmap.md](../docs/09-changelog-and-roadmap.md)

> 截图都在本地 `tools/gui_test/evidence/**`（`.gitignore`，不随仓库发布）；
> 对应的验收摘要见 [docs/09-changelog-and-roadmap.md](../docs/09-changelog-and-roadmap.md)。

## 技术细节（开发者 / 数据包作者）

- 99 件数据驱动的实验室器材（试管、烧瓶、滴定管、冷凝管、漏斗、天平、电解槽等）；每个容器都可放置，另有 10 个连续流程方块（P3.4：CSTR、真空闪蒸罐、换热器、过程储罐、管道加热器；P3.5：PFR、萃取器、结晶器、干燥器、平衡精馏塔），带自制模型/贴图与实时 ProcessScreen 指标；P4.2 新增 process_compressor、process_absorber、process_gas_separation、process_roaster 与 process_electrolyzer，并提供 ProcessScreen 控制
- 208 种有化学属性的物质（固态 / 液态 / 气态，密度、摩尔质量、熔点/沸点、危险性）
- 137 条真实反应/操作（130 条连续 ODE 反应 + 7 条单元操作，包含 **13 个多通道反应体系、共 28 条通道**），受纯度（assay）、温度、压力与容器标记约束：酯化（可逆，酸水解是其逆步骤）、酯交换、Claisen 缩合、肽键、皂化、氧化、发酵、卤化、消除/水解、硝化、磺化、Friedel-Crafts 烷基化/酰基化、还原、Kolbe-Schmitt、碘量法、聚合、沉淀（溶解度规则）、金属置换、电解与精炼、热分解、气体制备、燃烧、沉淀、王水、接触法制硫酸、石灰化学、蒸馏、分级蒸馏、回流、分馏、过滤、萃取、溶解与冷却结晶
- **化学反应现在一律是连续 ODE**（P2）：旧的一次性结算引擎已移除；每条化学计量反应都必须声明 `kinetics.solver = "ode"`，并与容器内的其他反应一起积分。单元操作保留单独的持续时间节拍
- **催化剂失活**：催化剂作为速率定律中的浓度参与，并按一级动力学衰减（以 298.15 K 为锚点；`deactivation_rate_per_s` / `deactivation_energy_kj_per_mol` / `rate_order`），因此高温运行会缓慢损失活性，直到补充更多催化剂
- **压力耦合**：气相物质使用无量纲活度 `a_i = x_i P / P0`；气压始终计入，压缩机在此基础上再加 +200 kPa。加压按勒夏特列原理移动气相平衡（3A->B 转化率在 0/100/300 kPa 下为 0.50/0.70/0.83；A->2B 为 0.30/0.22/0.16）
- **流程产线（P3.4）**：`com.chemical.core` 以纯 Java 契约提供 species/thermo/stream/flowsheet/unitop；PortGraph 编译器、顺序求解器（Wegstein 循环、阻尼 Newton 多回路）以及固定 0.5 s 调度器驱动五个连续方块（CSTR、真空闪蒸罐、管壳式换热器、过程储罐、管道加热器）。第一条完整产线（乙醇 + 乙酸 -> 乙酸乙酯）在两级自动化验收运行中达到 **92.76 wt%** 产品纯度（8 方块 GUI 产线：86.19 wt%），包含循环开/关对比、元素守恒、确定性与存档/读档。`/chemical flowsheet` 与 `/chemical stream` 暴露拓扑/流股；`chemical:protective_coating`（铁 + 10 g 乙酸乙酯）是闪蒸罐与换热器配方的解锁条件
- **P3.5 热力学第二层**：NRTL 活度系数（`tau_ij = a_ij + b_ij/T`，非对称）、gamma-phi 泡点/露点/闪蒸/共沸，**明确声明 phi = 1**；四组二元对（水-乙醇用 3 个独立验证点 + 共沸点拟合，苯-甲苯为理想基线，水-乙酸为暂定估算，乙醇-乙酸乙酯以共沸点为锚点）以及溶解度数据集（NaCl、KNO3、蔗糖）。缺失的二元对/范围会显式失败；理想回退是单独命名的 API，并返回警告
- **P3.5 单元操作**：管式 PFR（串联釜模型 tanks-in-series，1-100 段；100 段时与解析 PFR 的偏差在 0.183 % 以内）、CMO 平衡级精馏（全凝器 + 独立平衡再沸器，Wang-Henke；标准案例 **xD = 0.759347, xB = 0.216384**，D\* = 0.154 mol/s，Qc/Qr = -18.152/+18.485 kW，能量残差 1.64 %）、错流萃取、冷却/蒸发结晶与对流干燥。已冻结的精馏设计**设计受限**（目标 xD < 0.80；D\* 为暂定值），如实记录而非调参美化
- **P3.5 性能**：专用服务器上 10 级精馏固定步长 **P95 0.448 ms**（原为 15.324 ms），20 个反应器 **20.91 us/tick/reactor**；泵通流质量 bug（萃取器 120 s 漂移 -989.5 g -> 0 g）与结晶器 dt 单位 bug 已修复
- **P3.6 分子图沙盒**：25 个注册结构、28 种带官能团标签的物质；确定性规范图键（Kekule 芳香归一化）、价态/元素/质量/电荷校验、JSON/builder 可扩展的官能团子图匹配、可复用的 `ReactionTemplate`（芳环氯化、烯烃加氢、醇脱水），以及把产物映射到已注册物质的 `MolecularGraphTransformation`（未注册产物不暴露编造的性质）
- **P3.6 反应通道**：同一底物可走多条通道，每条通道有独立的化学计量、动力学、焓、催化剂与条件（溶剂、pH、官能团、温度、催化剂活性、毒物/再生、相态）。所有可用通道在同一 ODE 网络中一起积分，因此产物分布随速率变化——没有固定选择性。通道级速率/累计产物/活性在反应器界面（基础/高级两档）与 `/chemical vessel channels` 中显示
- **P3.6 路线发现**：`RouteBrowser` 从实时反应网络（含通道与逆步骤）计算多步路线，而不是来自固定列表；`/chemical routes <target> [maxSteps]`、可选的 JEI “Reaction Routes” 类别，以及从实验手册进入的客户端路线界面。每步列出条件/催化剂/中间体；路线数量有上限，触顶时标记 `truncated`
- **P3.7-1 资源世界生成（也在 1.37.0 中发布）**：盐矿/岩盐、石灰石、硫矿与泥炭方块在主世界生成；原材料与预处理链（盐 -> 盐水/盐，石灰石 -> CaO/CO2，硫 -> SO2/H2SO4 原料，生物质 -> 糖/乙醇原料）闭合生存入口循环
- **P3.7 聚合物与生存经济**：纯 Java 聚合物描述符模型（PE/PS：DP/PDI、模型 Mn/Mw、Tg、密度、力学、加工、回收）加十种产品物品与一种可放置的隔热方块；九个替代的机器/建材配方消耗这些产品，三条闭环回收路线（机械再磨、热解燃料、PS 溶剂回收）在质量/元素上严格守恒。`SurvivalEconomySelfTest` 在真实服务器上闭合三条完整链：生物质 -> 乙醇 -> 乙酸乙酯 -> 涂层，盐/石灰石/硫 -> 盐水/盐/CaO/SO2/H2SO4/HCl，以及乙醇 -> 乙烯 -> 聚乙烯（800.0 g）-> 产品/回收（**303 项检查，链 A/B/C 均为 true**）
- **P3.8 趋势记录与 PID 控制器**：固定容量、零分配的 `TrendRecorder`，仅订阅式的 `TrendService`（按有界初始/增量批次推送，每包 200 个采样，400 个之后有损重新同步），以及带离散 PID 的 `controller` 方块（抗积分饱和、微分作用于测量值、自动/手动无扰切换、传感器故障锁存），输出 0-15 的模拟红石信号。经过加热套的真实方块回路稳定在 **40.193 C**（设定值 40 C，最近 60 s 波动带 **0.193 C**，61 项检查）
- **P3.8 流程可视化**：一份不可变的 `BalanceSnapshot` 供给 `StreamTableScreen`（Streams / Devices / Balance 三页，基础/高级）、`TopologyOverlay` HUD（`B` 键，12 设备 / 6 流股 / 5 s 后过期）以及 `/chemical balance [pos]|ui`；实验手册新增第 3 章（蒸馏 / PID / 诊断，共 3 章 / 10 页 / 9 个控件）。真实 GUI 证据：`tools/gui_test/evidence/p39/` 中的 17 张截图
- **P3.9 版本化存档、内容包 schema 3 与公开 API 1.1.0**：每个持久化方块实体都会写入 `data_version`，并通过纯 Java 链从 v1 -> v2 迁移（失败时原始标签保持逐字节不变；更新标签不迁移）；内容包清单可声明物质、官能团、模板、反应（含通道）与路线，采用原子化的先校验后注册；`com.chemical.api` 1.1.0，以及由 `ServiceLoader` 发现的 `DeviceModelProvider` / `PropertyProvider` 扩展。真实服务器上的旧存档往返通过 **41 项检查**
- **红石自动化**：加热套/搅拌器与泵支持 MANUAL、ANALOG（按 signal/15 缩放）或 SWITCH（通电时应用完整设置值）模式；滴液漏斗有 REDSTONE 加料模式；温度计可输出 20-400 C 的 LINEAR 电平，或带设定点 + 滞回的锁存 SWITCH。比较器/红石粉回路可将 3 L 反应器保持在 65 +/- 0.25 C（+/-0.5 C 断言带）
- 能量平衡：反应焓 × 热容驱动温度（燃烧/中和使用真实焓），而不是固定步进；RK4 回退在最小步长下也不会凭空产生质量
- 纯 ODE 模拟内核（`com.chemical.sim`）：稠密化学计量矩阵、带子步的 RK4、零分配热路径、JUnit 动力学测试（**197 个套件 1544 个测试**，0.0.1-alpha）；包含实验性的 BDF1 隐式求解器（`ImplicitEulerSolver`），但不是默认求解器，`SolverSelector`（RK4/BDF1，BDF2 未实现）可作为策略对象使用
- Ponder 风格实验手册物品（`chemical:lab_manual`）：右击打开五章指南（5 章 / 20 页，12 个控件），带 5 s 粒子全息预览；0.0.1-alpha 新增 Ponder 动画播放器（3 章 / 17 步，1220 tick，纯 Java 脚本 + 2D 界面）；完全在客户端运行
- 自测套件在 0.0.1-alpha 中是独立的 `selftest` source set：31 个 `com.chemical.debug` 文件已移至 `src/selftest/java`，且仅在 `-Pselftest` 时构建；生产 jar 只携带 `com.chemical.selftest.SelfTestHooks` 门控（0 个 `com/chemical/debug` 条目）
- **V9-a.1 多方块**：`chemical:multiblock_controller` 加 `data/<namespace>/multiblocks/*.json`（schema 1；`chemical:large_reactor` 为 5×5×6 的 CSTR，按 `per_interior` 缩放得到 17,500 mL；`chemical:distillation_tower` 为 3×7×3，8,500 mL / 22 级）。控制器通过其 update tag 同步瞬态视图（状态、成熟度、端口、最多 32 条诊断、负载报告）；`MultiblockMenu`/`MultiblockScreen` 使用原版菜单按钮通道与 64 方块的服务器端门控；JEI 为每个内置图案显示一个 `chemical:multiblock` 页面（控制器与材料方块作为催化剂/输入）；手册新增 5.4/5.5 页；带世界数据包的 `/reload` 原子覆盖图案（解析失败时保留上一份可用版本）。作者指南：[docs/multiblock-datapacks.md](../docs/multiblock-datapacks.md)
- 可设置的台面机器：加热套温度（20-400 C）与磁力加热板温度 + 搅拌转速（0-1200 RPM），通过设置界面调整
- 反应动力学：速率常数 / 活化能 / 分级速率定律 / 催化剂速率级数；可逆反应达到其 Keq 平衡（Van't Hoff 以 298.15 K 为锚点），也能从产物侧进行
- 泵流量由（有效）RPM 驱动，冷却夹套通流，有界快照同步；可选 JEI 信息类别与 Create 兼容骨架
- 溶剂体系：水中的数值 pH，有机溶剂中的酸度等级
- 浓度相关动力学（`orders`）、催化剂失活与相邻容器之间的热传导
- 内容包：`content_pack.json` schema 版本、数据包+配置清单合并、启动引用检查、`/chemical vessel export|clear` 用于已删除内容
- 可插拔节点行为与反应操作：数据包引用已注册行为，第三方模组无需改动引擎即可添加操作
- 带流体缓冲的管道方块实体：液体/气体确实沿着玩家的管道布局流动
- 蒸馏可沉积到管道中，并通过网络输送到接收器
- 流体输送原语：装置网络中质量守恒的液体/气体液位均衡
- 运行时装置：运行时由 JSON 定义的可放置装置共用同一个通用方块/物品（id 存在 NBT 中），`/chemical reload` 刷新定义，被删除的定义退化为占位符
- 装置网络：容器/管道/泵组成可发现的网络（`/chemical debug network`），空闲网络休眠
- 端口标准（磨口/法兰/管/温度计），带泄漏诊断
- 连续网络式蒸馏/过滤/分离并送入接收器
- 可删除内容：`content_pack.json` 禁用/移除 + `/chemical audit content`
- 气体压缩机：把密闭容器加压到 +200 kPa 以上，可持久化、正确泄压，现在还能移动气相平衡；运行时比较器读数为 15
- 接收器溢出：集液瓶满时会把物料留在蒸馏釜（或退回），而不是静默丢失
- 冷凝器效率：空气 < Liebig/Allihn < 蛇形冷凝管，按此缩放馏出物回收率
- 可见反应状态：气泡 / 回流滴液 / 沉淀结晶以粒子形式显示（服务端广播，因此在专用服务器上也能看到）
- 反应条件：pH 与压力窗口决定反应能否进行；多通道反应额外提供按通道的溶剂、官能团、催化剂活性、毒物/再生与相态门控
- 差异化玻璃器皿：圆柱形/梨形/恒压漏斗与带温度计口的蒸馏头
- 性能预算自测：20 个活跃反应器 **20.91 us/tick/reactor**（预算 2 ms）；20 个网络 / 100 个节点约 230 us/tick；10 级精馏塔的固定步长 **P95 0.448 ms**
- `/chemical` 调试命令（也可写作 `/chemistry`）：转储物质/反应，调试 reactor/network/panel/pour，重载数据表，用 `give substance` 发放试剂；`/chemical routes <target> [maxSteps]` 与 `/chemical vessel channels [pos]` 从服务器控制台/RCON 暴露路线发现与通道指标
- 反应器状态 GUI（空手右击）：物质、温度、压力、pH、进度、警告
- 带数值 pH 终点的滴定管滴定
- 密闭容器压力（理想气体），可配置超压泄放与过热“暴沸”（bumping）
- 每条化学计量反应都守恒元素——由数据审计强制执行
- 热分解表：物质高于其稳定温度时分解（硝酸、尿素、草酸……）
- 纯度随物料走：倒出 68 % 的酸，68 % 确实随物料进入烧杯，贯穿存档/读档与漏斗
- 钝化：铝/铁不与冷的浓硝酸或浓硫酸反应
- 最低沸点共沸物限制蒸馏（95.6 % 乙醇、68 % 硝酸、20.2 % 盐酸）
- 稀释安全：放热，以及“切勿把水倒入浓酸”的飞溅
- 放置的容器随容量缩放（100 mL - 10 L），内容物渲染为带色液面 / 气体雾气
- 内容物存于物品/方块 NBT，可在任意容器之间转移（倒入 / 舀出）；破坏容器会连同内容物一起掉落，破坏其他方块则返还其物品
- 反应只在合适的容器内运行（先有机物化学，全部数据驱动）
- 气体必须密封——否则会**泄漏，带粒子效果与危险**
- Create 风格模块化设备：安装的装置是依赖其容器的 3D 模型，容器拆解时随之掉落
- Create 风格管路：管道是缓冲（每个 250 mL），泵沿玩家的管道布局循环流体；泵的储罐可装 2 L 水，并可从相邻水方块自吸最多 1 L
- 完整文档索引：[docs/README.md](../docs/README.md)；流程/产线见 [11](../docs/11-p3-flowsheet.md)；结构沙盒/反应通道/路线见 [12](../docs/12-p3.6-sandbox.md)；聚合物/生存经济见 [13](../docs/13-p3.7-economy.md)；趋势/PID/可视化见 [14](../docs/14-p3.8-visualization.md)；存档/内容包/API 见 [05 数据格式](../docs/05-content-schema.md) 与 [08 扩展指南](../docs/08-extending.md)；开发者文档见 [docs/developers/](../docs/developers/V17-L3-开发者指南.md)；历史里程碑/报告摘要见 [09 变更与路线](../docs/09-changelog-and-roadmap.md)。
- 一切数据驱动、可替换——见 [docs/08-extending.md](../docs/08-extending.md)；JSON 字段参考在 [docs/05-content-schema.md](../docs/05-content-schema.md)；测试清单在 [docs/07-testing-and-performance.md](../docs/07-testing-and-performance.md)

### Addon 开发

面向第三方模组的公开扩展面（API `1.1.0`，内容包 schema 3）：

- [V17-L3-开发者指南.md](../docs/developers/V17-L3-开发者指南.md)：从零注册物质/设备/求解器、`DeviceSpi` 端口与 `modelId` 绑定、方块/BE/GUI/NBT、addon 研究记录、headless 产线、schema 迁移。
- [API-CONTRACT-v1.md](../docs/developers/API-CONTRACT-v1.md)：公开 API 契约、错误码、scope 与非目标（V17.1 更新）。
- [docs/developers/example-pack/](../docs/developers/example-pack/)：只读示例包；`line/` 是 V17.1 产线示例，`research/` 是 addon 自建研究 JSON。

## 游玩循环（创造模式）

1. 用 `/chemical give substance <id> [grams] [purity]` 把试剂装入手持容器（或者直接发一瓶装好的试剂瓶）；常用 id 可用 `python tools/audit_data.py` 或 `/chemical dump substance <id>` 列出。
2. 放置烧杯，手持试剂瓶右击倒入，空手右击测量，潜行右击密封/解除密封。
3. 在下方放加热套并组合物质进行反应，例如乙醇 + 乙酸 + 少量硫酸在 70 C 下生成乙酸乙酯（可逆反应会停在平衡点；逆步骤是酸水解）。
4. 产气时（如发酵）保持未密封并观察泄漏效果；用排水集气法收集到集气瓶中。密封后加压缩机可移动气相平衡。
5. 自动化：泵（抽取）-> 连接管道网络 -> 泵（注入）到另一容器。泵按有效 RPM 在管道缓冲中循环；在加热套上放 SWITCH 温度计 + 比较器/红石粉回路即可自动保温。
6. 右击实验手册查看 Ponder 风格的安装/读数教程（含反应器粒子预览）；手册的“Routes”按钮打开路线浏览器，用于多步合成规划。

## 实验索引

可直接照做的配方在 [docs/06-gameplay-and-instruments.md](../docs/06-gameplay-and-instruments.md)。精选如下：

| 实验 | 链 |
| --- | --- |
| 95 % 乙醇 | 葡萄糖 -> 发酵 -> 蒸馏（受共沸点限制） |
| 乙酸乙酯 | 乙醇 + 乙酸 + 浓硫酸 -> 酯化（Keq ~ 4） |
| 肥皂 | 三硬脂酸甘油酯 + 碱液 + 加热/搅拌 -> 肥皂 + 甘油 |
| 硝基苯 | 苯 + 68 % 硝酸 + 浓硫酸 |
| 发烟硝酸 | 硝酸钾 + 浓硫酸 -> 98 % 酸 |
| 王水 | 金 + 硝酸 + 盐酸 -> 氯金酸 |
| 水杨酸 / 阿司匹林 | 苯酚 -> 苯酚盐 -> Kolbe-Schmitt -> 酸化 -> 乙酰化 |
| 硫酸 | S -> SO2 -> SO3（接触法）-> H2SO4 |
| 电解 | 水、硫酸铜、熔盐、盐水（电解槽） |
| 提纯 | 过滤、萃取、蒸发、重结晶、冷却结晶 |
| 多通道硝化 | 甲苯 + 硝酸在 85 C：邻/对位通道竞争（邻位约 1.5 倍）；冷却到 22 C 只剩邻位通道，加热到 96 C 只剩对位通道 |
| 通道切换 | 乙醇 + 氧气在 60 C -> 乙醛（Ag）；在 130 C -> 乙酸（MnO2）；葡萄糖发酵在乙醇（pH 4-5.5）与乳酸（pH 5.5-7.5）之间切换 |
| 催化剂中毒 | 银催化剂 + 硫会阻断醛通道；加入氢气可使其再生 |
| 路线规划 | `/chemical routes ethyl_acetate 4` 或实验手册 -> Routes 界面列出多步路线的原料、中间体、条件与催化剂 |
| 盐 / 硫 / 石灰 | 开采 salt_ore/limestone/sulfur_ore -> 研磨 -> 盐水/电解、煅烧、接触法（SO2 -> SO3 -> H2SO4）、HCl |
| 生物质 -> 涂层 | 泥炭/秸秆 -> 生物质 -> 葡萄糖 -> 乙醇 -> 乙酸乙酯 -> `protective_coating`（生存链 A） |
| 聚合物 / 回收 | 乙烯 -> 聚乙烯 -> 薄板/管道/纤维/过滤层/隔热层；废料 -> 再磨、热解燃料或 PS 溶剂回收 |
| PID 温度回路 | 控制器紧邻加热套，容器作传感器，设定 40 C -> 0-15 红石保持 40.19 C / +/-0.19 C |

## 构建

```bat
gradlew.bat build        :: jar 位于 build\libs
gradlew.bat runClient    :: 开发客户端
```

## 验证（自管理）

```powershell
powershell -NoProfile -File tools\verify.ps1            :: 审计 + 构建 + 无头自测 + 客户端看门狗
powershell -NoProfile -File tools\verify.ps1 -SkipClient :: 不启动客户端
python tools\audit_data.py                              :: 仅数据审计
python tools\jar_audit.py                               :: 检查 jar 内的模型 / 贴图 / 语言文件 / 配方
python tools\check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn
                                                        :: 语言键完整度 + Java 占位符一致性
python tools\migrate_legacy_ode.py --check              :: P2 时代的 ODE 迁移检查（见下方说明）
python tools\tune_catalyst_deactivation.py --check      :: 催化剂失活分级
```

脚本会终止残留的游戏服务器进程，运行无头化学自测（服务器会自行停止），通过反应引擎重放每个文档化实验；客户端冒烟测试则等待主菜单出现后结束游戏——无需人工监督。日志位于 `tools\logs\`。
当前一次通过的运行会报告 `SELFTEST: OK (2571 checks + 29 walkthroughs)`；`./gradlew test` 在 290 个套件中运行 2296 个 JUnit 测试，客户端冒烟测试报告 22 项渲染检查。
V9-a.1 证据（`verify.ps1 -SkipClient`）：`MULTIBLOCK: OK` + `MULTIBLOCK-TESTS: OK`（36 个 Python 审计测试）、5 个新 JUnit 套件，以及世界内的 `MultiblockSelfTest`（place -> form -> break -> BROKEN -> replace -> recover -> save/unload/reload -> drop/place -> `/reload` 数据包覆盖）。本轮无头运行未执行客户端冒烟、JEI 渲染和菜单点击测试。
带保留条件的已验证项：两个真实游戏客户端（2/8 -> 1/8 -> 2/8，服务端权威流股表）的方块级同步 PASS（放置物在两个窗口中均于 1.06-1.43 s 内可见），以及一次真正的 2 小时干净 6/33 浸泡测试（7326.7 s，每个采样均为 6/6 CONVERGED，TPS 20.000，MSPT 0.652 ms，无 NaN）。该测试中原始 P3.4 产线漂移 -239.685 g 完全来自硫酸催化剂汇（-239.850 g）；非催化漂移为 +0.165 g（PASS）。一次 10 分钟 6/33 旁路运行补充了堆/GC/NIC 数据（堆均值 927.57 MB，YGC +7 / FGC 0，TPS 20，+24,172 rx / +16,928 tx），游戏内内容包热注入现在无需重启即可通过（坏包被拒绝，旧内容保留）。
仍未验证：P3.7 在 GUI 中取出合成塑料燃料（在 task-94 配方诊断后盐链本身已通过：playerdata salt x2；`/give` 证明物品存在，但普通结果槽点击仍然失败；产物用途/JEI 未完全验证）、双客户端在线时的区块卸载/重载、2 小时专项 GC 窗口，以及趋势同步时序。修复后的 UI 截图在 `evidence/p39/ui-fix/`：controller/overlay PASS，反应器条件文本现在完整显示为 `T15-95C · c25%` / `T25-110C · c25%`（高级内容按设计为 2 行；验收摘要见 [09 变更与路线](../docs/09-changelog-and-roadmap.md)）。

1.46.0 中的 P4.5 状态：五个新流程设备已在真实客户端中打开并调整；P4.4 ContentPack v3 与 P4.3 B2/B3 数据有自动化与专用服务器证据。P4 的 2 小时浸泡测试与 P4 双客户端运行仍在进行，尚未宣称通过；1.46.0 是发布候选，不是 `RELEASE_VERIFIED`。见 [09 变更与路线](../docs/09-changelog-and-roadmap.md)。

> `tools/migrate_legacy_ode.py --check` 是 P2 时代的迁移守卫：其固定基线是 P3.6 之前的 123 条反应 / 116 个顶层 ODE 条目，而 1.46.0 发布 137 条反应 / 130 个顶层 ODE 条目，因此它会报告数量漂移，并把 13 条多通道反应（其 `kinetics` 位于各通道内部）报为缺失。它不属于发布门槛；数据审计与 JUnit `P36MultiChannelDataTest`/`ReactionChannelTest` 覆盖通道 schema。见 [docs/05 §5.8](../docs/05-content-schema.md)。

## 数据文件

| 内容 | 位置 |
| --- | --- |
| 器材 | `assets/chemical/apparatus/builtin.json`（由 `art/data_gen.py` 生成） |
| 物质 | `data/chemical/substances/builtin.json` |
| 反应 | `data/chemical/reactions/organic.json` + `p36_multichannel.json`（13 条多通道反应 / 28 条通道） |
| 聚合物 | `data/chemical/polymer/polyethylene.json` + `polystyrene.json`（描述符） |
| 世界生成资源 | `data/chemical/worldgen/{configured_feature,placed_feature}/*.json` + `data/chemical/forge/biome_modifier/*.json` + 战利品表/标签；密度在 `config/chemical-common.toml` |
| 热力学 | `data/chemical/properties/*.json`（第一层 Cp / Antoine / 汽化 / 生成焓）、`properties/binary/*.json`（P3.5 NRTL/理想对）、`properties/solubility/*.json`（P3.5 溶解度表） |
| 贴图 / 模型 | 由 `art/mcgen.py apparatus` + `art/gen_block_models.py` 生成 |
| 多方块图案 | `data/<namespace>/multiblocks/*.json`（schema `schema/multiblock_pattern.schema.json`；作者指南：[docs/multiblock-datapacks.md](../docs/multiblock-datapacks.md)） |

## 项目结构

```
com.chemical
  ChemConstants 共享的物理/协议常量
  core          P3 纯 Java 契约：Units、species、thermo（第一层 + P3.5 NRTL/gamma-phi）、stream、flowsheet、unitop（P3.4 + P3.5 PFR/精馏/分离）；P3.6 沙盒（分子图规范化、官能团匹配器、反应模板、图变换）；P3.7 聚合物描述符；P3.8 遥测（TrendRecorder/PidController）；P3.9 存档 schema/迁移
  api           稳定版 1.1.0：Substance, SubstanceState, DeviceModelProvider/PropertyProvider SPI, ApiVersion, DeviceSpi, FlowsheetBuilder, SimpleMaterialStream/SimpleInventory
  content       内容包清单/加载器 schema 3（物质、图案、模板、反应、路线；schema 3 类别）
  chemistry     SubstanceManager, FormulaParser, FluidTransport, PressureModel, rules, DataSpeciesCatalog
  apparatus     ApparatusType, ApparatusRegistry（数据驱动）, NodeKind
  apparatus/flowsheet  FlowsheetCompiler, FlowsheetScheduler, WorldFlowDevice, ProcessUnits, WorldCstrReactionModel
  container     IChemicalContainer, SimpleChemicalContainer, capability
  reaction      Reaction(.Kinetics/.Catalyst/.Channel), ReactionRegistry, ReactionEngine, OdeReactionAdapter；路线发现（RouteBrowser/RouteQuery/RouteReport）
  sim           OdeSolver, Rk4Solver, ImplicitEulerSolver（实验性）, ChemSolver, Derivatives, ReactionNetwork
  telemetry     TrendService, TrendSources, TrendClientCache, S2C 趋势数据包
  block         VesselBlock, PipeBlock, PumpBlock, HeatingMantleBlock, ContinuousProcessBlock, ControllerBlock, 资源方块, 聚合物产品
  blockentity   VesselBlockEntity, PumpBlockEntity, CoolingJacketBlockEntity, MachineSettingsBlockEntity, ContinuousProcessBlockEntity, ControllerBlockEntity
  apparatus/network  NetworkScheduler, TopologyScanner, NetworkPorts, BalanceSnapshot, nodes
  item          GlasswareItem, VesselItem, ConfigWandItem, LabManualItem, 防护涂层, 原材料, 聚合物产品
  menu/client   ReactorMenu / MachineSettingsMenu / StatusMenu / ProcessMenu / ControllerMenu / MultiblockMenu, GuideScreen, ProcessScreen, MultiblockScreen, StreamTableScreen, TopologyOverlay, PourScreen
  command       /chemical（别名 /chemistry）诊断 + /chemical flowsheet|stream|balance|routes|vessel channels
  network       ChemicalNetwork（C2S 设置/红石/流股快照 + S2C 趋势/流股快照数据包）
  selftest      独立的自测 source set（31 个文件，0.0.1-alpha 中移出生产代码；main 中只保留 SelfTestHooks 门控）
```

## 欢迎翻译

`en_us` 是基础语言与运行时回退：**缺键回退到 `en_us`**，因此不完整的翻译不会让游戏崩溃——但未翻译的条目会一直显示英文 UI，直到补全。

`en_us` 与 `zh_cn` 保持 100% 完整。欢迎其他语言（`ja_jp`、`ko_kr`、`ru_ru`、`de_de`、`fr_fr`、`es_es`、`pt_br`、`zh_tw`；当前实际发布哪些请查看 lang 目录）。
复制 `src/main/resources/assets/chemical/lang/en_us.json` 为 `<locale>.json`（小写 `language_region`，例如 `ja_jp.json`），只翻译值，保留每个键和每个占位符（`%s`、`%1$s`、`%d`、`%.1f`、`%%`）。
新语言需要至少 95% 键覆盖率且占位符错误为零。

```powershell
python tools\check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn
pwsh -File tools\check_lang.ps1   # 通过 PowerShell 包装器执行同样的检查
```

术语遵循 [LANG-GLOSSARY.md](../docs/developers/LANG-GLOSSARY.md)（**社区校对中**）。
不要机器翻译、占位文本或空值；在 PR 中写明译者和审校者。
完整指南见 [CONTRIBUTING.md](../CONTRIBUTING.md)（“翻译指南（Translations）”一节）。

## 许可证

Chemical 以 MIT 许可证发布。

Copyright (c) 2026 laoxiaoxu

全文见 [LICENSE.txt](../LICENSE.txt)。MIT 许可证覆盖本仓库中编写的源代码、数据文件和文档。视觉、音频与模型素材按 [ASSET_NOTICE.txt](../ASSET_NOTICE.txt) 所述为项目原创；Minecraft、Minecraft Forge 及其素材仍归各自所有者所有，不在本许可证覆盖范围内。

## 项目链接

- GitHub：<https://github.com/23mdz/laoxiaoxu-chemical>
- 问题追踪：<https://github.com/23mdz/laoxiaoxu-chemical/issues>
- 更新记录：[changelog.txt](../changelog.txt)

## 作者与致谢

- 作者 / 维护者：laoxiaoxu（`mod_authors`，显示于 Forge 模组列表）
- 第三方署名、Forge / FML / MCP 声明与致谢：[CREDITS.txt](../CREDITS.txt)

## 素材声明

- [ASSET_NOTICE.txt](../ASSET_NOTICE.txt)：本项目贴图、模型、界面美术与音效的
  来源和授权范围；仓库不包含第三方素材。
- 若后续引入任何第三方素材，必须先在 `ASSET_NOTICE.txt` 记录来源与许可证。

## V20/V21 状态（2026-12-19）

- **V20 基础版（NeoForge 21.1.268 / MC 1.21.1 / Java 21）**：独立 `neoforge/` 工程，
  P0–P3 完成（208 物质/147 反应/60 元素/8 矿种迁移；reactor/tank/pump/mantle；
  `esterification` 真实 ODE；`/chemical uses`、`/chemical route`；Screen 实机截图）。
  仅 1 条反应接入真实引擎，其余 146 条只做查询，未追平 V19 全量。
- **V21 收口**：可安装示例内容包 `release/chemical-example-pack-0.1.0.zip` 已完成并验证
  加载；客户端目视清单已完成。V21 时点的
  V17 testmod addon 未 reobf 导致世界内加载 FAIL、JEI 物质页 `routes:` 行未实机看到，
  均已在 V21.1/V21.2 修复。
- **0.0.1-alpha 尚未发布**：V19-03 真人 30 分钟为 `PENDING_REAL_HUMAN`，。当前 1.20.1 发布候选 jar 以 `release/` 下文件为准。
- **V21.1 技术收尾**：testmod reobf jar 真实服务端加载 PASS；GuideScreen 英文裁字修复；
  ALARM 0.5s 闪烁；JEI 物质页 `Chemical Substances` 类别仍不可达（按已知限制记录）。
  集成 JUnit 290 套件/2284 测试、SELFTEST 2571+29。
- **V21.2 技术收尾**：9 个容器 catalyst 注册（`visible=8 all=9`），U 页可达
  `Chemical Substances`；RetortScreen 实机 PASS；ALARM 两帧 PASS；JUnit 290/2287。
- **V21.3 最后收尾**：JEI routes 行页宽 176→212，`score=37.50, evidence=DATA_SUPPORTED`
  同一行，删除 `ROUTE_MAX_LINES=4`、超长链显式 `...` 保留链头/链尾/步数（不静默截断、
  不越界）；flask/test_tube U 页实机（共 4/9 catalyst 实机、5 个仅启动诊断）；
  `process_heater` continuous 设备 ALARM 两相实机；中文 GuideScreen 实机。集成 JUnit
  290 套件/**2296** 测试、SELFTEST 2571+29。
  技术残余清零；仅剩 V19-03 真人 30 分钟（`PENDING_REAL_HUMAN`）与 0.0.1-alpha 发布；
  JEI 类别内翻页、其余接入点实机等为 V21 之后长期可选增强。
