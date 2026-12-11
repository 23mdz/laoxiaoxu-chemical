# 09 版本与路线

[文档库首页](README.md) · 上一章：[08 扩展指南](08-extending.md) · 下一章：[10 实验剧本](10-thermal-demo.md)

> 适用版本：`chemical-1.46.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-06

## 9.1 版本要点

> 1.38.0 与 1.39.0 **未单独发行**：P3.7/P3.8/P3.9 在同一工作树开发、合并验证，1.40.0 是唯一交付版本；
> 没有 1.38/1.39 的 jar 或存档格式步骤，表中不单列这两行。

| 版本 | 要点 |
| --- | --- |
| 1.46.0 | **P4 无机与通用沙盒里程碑（发布候选，验收未全部完成）**。P4.0：24 离子描述符、Davies 活度、电解质溶液、酸碱 pH、`IonicRegistry`、ionic audit/schema。P4.1：12 类无机模型；`SandboxReactionNetwork`/`MassActionKinetics`/`SandboxRuntime` 接入 `ReactionEngine`（per-vessel opt-in）；20 条沙盒模板；真实服务器 H⁺+OH⁻、氯碱、皂化、B2/B3 数据。P4.2：Compressor/Absorber/Electrolyzer/Roaster/GasSeparation 五设备接入 `ProcessUnits`、方块、GUI 与 ServerLevel 自测。P4.3：皂化、氯碱、石灰、硫酸数据链。P4.4：ContentPack schema v3（ionic_reactions/electrolytes/equilibria/sandbox_templates/chains）与运行时 overlay。测试：895 JUnit / 2091 SELFTEST；真实 GUI 5 设备；2h soak 与双客户端仍在进行，不得标 RELEASE_VERIFIED。 |
| 1.18.0 | 装置网络骨架：`NetworkNode/ApparatusNetwork/TopologyScanner/NetworkScheduler`；端口/密封；content_pack 删除清单；连续蒸馏雏形 |
| 1.19.0 | 运行时器材：通用方块/物品 + NBT id、`ApparatusBehaviors`、reload 器材、删除降级占位 |
| 1.20.0 | 管道 BE（250 mL 缓冲）+ 管道=节点 + 流量/蒸馏经管道 |
| 1.21.0 | `NetworkNodeBehavior`/`ReactionOperation` 注册表，op 分发数据化 |
| 1.22.0 | `content_pack` schema_version/合并、启动引用校验、`vessel export/clear` |
| 1.23.0 | 浓度动力学（orders）、催化剂失活、容器间热传导 |
| 1.24.0 | 多步串联（steps）、反应图查询、`SolventSystem` |
| 1.25.0 | 增量同步、可选 JEI 信息分类、Create 映射骨架 |
| 1.26.0 | 泵 RPM→流量、冷凝冷却、同步包量有界 |
| 1.27.0 | P0 通用状态机（extent/窗口/over/side/曲线/过量）、串联持久化、`ThermalModel`、冷却夹套、配置手杖、乌洛托品数据 |
| 1.28.0 | 纯 ODE 内核 `com.chemical.sim`（double[]/double[][]、RK4、零分配）、JUnit、适配器接入 |
| 1.29.0 | P1 边界：漏斗储量/速率、夹套闭环回水、温度计红石、泵/夹套状态 |
| 1.30.0 | P1 收尾：漏斗=源项+显热、自适应 RK4 拒绝重试、多反应网络、功率/速率/漏斗仪表盘、8 条样板反应迁移 ODE、命令移除 |
| 1.30.1 | 修复泵在方块顶/底面放置时的 FACING 崩溃（改回水平朝向解析） |
| 1.30.2 | 修复夹套/泵状态屏把 int 容量传给 `%.0f` 导致的渲染崩溃（改 `%d`） |
| 1.30.3 | 泵状态屏增加转速滑块（0–1200 RPM）与 EXTRACT/INSERT 模式切换 |
| 1.31.0 | 冷却闭环：管道可接夹套、任意面进出、等量 through-flow、泵加水/水桶、泵↔管迟滞循环 |
| 1.31.1 | 管道模型变细（3 px），接头只在连接面出现且缩小为 5 px × 1 px 凸起 |
| 1.32.0 | 删除分子式生成器（方块/物品/菜单/界面/网络包/资源）；泵改为只装水，靠水源自动吸水 |
| 1.32.1 | 旧存档中的 `formula_block` 通过 MissingMappings 重映射为空气，消除缺失注册表告警 |
| 1.32.2 | 冷却夹套只经相邻管道/泵交换水（不再抽取反应釜内工艺液，也不参与通用缓冲均衡）；移除 2 条重复反应 id（122 条唯一） |
| 1.32.3 | 泵状态屏增加水桶槽（`170, 20`，面板加宽）：放入水桶向 1 L 储罐恰好注入 1000 mL 并换回空桶；不足 999 mL 空间时不消耗水桶；槽位只接受水桶，夹套面板不变 |
| 1.33.0 | 方块实体审计：泵改 2 L 储罐 + 1 L 补水线；泵面板带玩家物品栏；所有方块破坏掉落；`/chemical give substance` 恢复试剂来源、`/chemistry` 别名；夹套能蓄水并真正冷却、可倒入/舀出；温度计红石、酒精灯、服务端粒子、冷凝效率修复；纯度/溶解态/压缩压力随 NBT 持久化、倒液携带纯度；ODE 可逆平衡与纯度策略、内核缓存、无 Inf/NaN；网络重叠合并/卸载清理/512 上限淘汰；性能：单网络 1.08 µs、20 反应器 10.89 µs/tick；命令树 OP 权限、lang/JEI/配方/渲染层修复；`NodeKind`/`NetworkPorts`/`ChemConstants` 清理；反应速率本地化名、空 `apparatus` id 推导；互动可达性修复（滴定 1 mL、舀取、酚酞/甲基橙、`fritted_filter` 可贴装、倒入量选择）；研钵研磨、天平称量、阀门开关；乌洛托品 2 条 ODE 副反应（低聚/焦化）、热工况/可逆平衡场景自测、`/chemical debug panel`、示例剧本 [10](10-thermal-demo.md)；泵+夹套自动循环；有机反应类型测试 `OrganicReactionSelfTest`；可逆 ODE 逆速率 298.15 K 锚定修复（`K(353 K)` 21.96→2.92） |
| 1.34.0 | **P2：全 ODE 化 + 内核物理 + 红石自动化 + 教学手册**。数据：123 条 = 116 条 ODE 化学 + 7 条单元操作，116/116 `solver:"ode"`；删除 legacy 一次性结算引擎与字段（`steps`/`side_products`/`selectivity`/`thermal_window`/`over_reaction`/`conversion_curve`/`excess_*`/含旧 `catalyst_loss` 等）；k0 时间基准修正为 **0.5 s/engine tick**（105 条重算）；删除重复的 `ester_hydrolysis_acid`（酸水解=可逆酯化逆反应），可逆反应支持产物侧启动；催化剂失活（298.15 K 锚定）与 34 个条目显式参数 + P2-G 高温分档校准（14 条，723 K 半衰期≈100.8 min）；压力耦合：气相活度 `a_i=x_iP/P0`、压缩机 boost、Le Chatelier、`K_a` 换算；RK4 质量守恒兜底（MIN_H 不再凭空造质量）、空产物 pseudo 反应；红石控制：机器/泵 MANUAL/ANALOG/SWITCH、滴加 REDSTONE、温度计 LINEAR/SWITCH+setpoint/hysteresis、闭环控温 ±0.25 °C（自测 64.96–65.25 °C）；Ponder 式手册 `chemical:lab_manual` + 粒子全息；`ImplicitEulerSolver`（BDF1，预研非默认，`-Dchemical.solver=implicit` 入口预留）；测试：JUnit 38、SELFTEST 655 checks + 29 walkthroughs、客户端 19 render checks；迁移/校准报告见 `docs/p2/` |
| 1.35.0 | **P3.4：流程仿真 + 第一条完整产线**。core 冻结契约（species/thermo/stream/flowsheet/unitop，纯 Java）；`PortGraphBuilder` 校验 + `SequentialSolver`（无环/单回收环 Wegstein/多环阻尼 Newton）+ `RecycleSolver`；5 个连续设备（`cstr_reactor`/`flash_drum`/`heat_exchanger`/`process_tank`/`process_heater`，8 个 core unitop），CSTR 复用 ODE 速率内核；fixed step 10 tick=0.5 s、dirty 重编译、`PAUSED_UNLOADED`、OBSERVE/commit；乙酸乙酯产线（8 方块 GUI 版、两级闪蒸自动化口径 92.76 wt%、回收开/关对照、C/H/O/S 守恒、保存重进、固定步确定性）；`protective_coating` 生存材料与设备配方/进度；GUI 产线验收（单级 86.19 wt%）+ 专用服务器/GUI harness；测试：JUnit 241、SELFTEST 822 checks + 29 WF、客户端 19 render checks；文档 [11](11-p3-flowsheet.md) + [P3.4 报告](p3/p3.4-report.md) |
| 1.36.0 | **P3.5：热力学 tier-2 + PFR/多级精馏/萃取/结晶/干燥 + 5 个 MC 设备**。热力学：`NrtlActivityModel`（τ=a+b/T、α=0.3、双向非对称）、`GammaPhiVleModel`（γ-φ、φ=1 显式）、4 个二元 pair（水-乙醇拟合+独立验证、水-乙酸 provisional、苯-甲苯 ideal、乙醇-乙酸乙酯共沸锚点）、`SolverSelector`（RK4/BDF1，BDF2 未实现）；PFR 串联 CSTR 1–100 段，100 段与解析 PFR 差 0.183 %（1/N 一阶收敛）；精馏 CMO 平衡级 + Wang-Henke + D 确定性扫描（201 候选，D/F 可行 0.050–0.260），标准案例 **xD=0.759347/xB=0.216384**、D\*=0.154 mol/s（interim，**设计受限未达 0.80/0.05**）、Qc/Qr=−18.152/+18.485 kW、εE=1.64 %；萃取/结晶/干燥模型与溶解度数据；5 方块 `pfr_reactor`/`extractor`/`crystallizer`/`dryer`/`distillation_column` + 原创模型/纹理/ProcessScreen 扩展；性能 10 级精馏固定步 **P95 0.448 ms**（优化前 15.324 ms）、20 反应器 20.91 µs/tick/reactor；修复泵穿流质量守恒（extractor 120 s drift −989.5→0 g）与结晶器 dt 单位；测试：JUnit **470**、SELFTEST **1116 checks + 29 WF**、GUI 5 设备 51 图 + 专用服务器 **44/0**；文档 [P3.5 报告](p3/p3.5-report.md)、[thermo-validation](p3/thermo-validation.md)、[distillation-spec](p3/distillation-spec.md)、[performance-baseline](p3/performance-baseline.md) |
| 1.37.0 | **P3.6：结构沙盒 + 反应通道 + 路线发现**。`core/sandbox`（纯 Java）：分子图/氢归一/Kekulé 芳香规范键（1-WL+individualization）、价态/元素/质量/电荷守恒、JSON/builder 官能团子图匹配 + LRU、`ReactionTemplate`/`SandboxTemplates`（芳香氯代/烯烃加氢/醇脱水）、`MolecularGraphTransformation`、25 结构/28 官能团物质与 `SpeciesStructureIndex` 登记映射（未登记不造物性）；`Reaction.channels`（每通道独立计量/动力学/焓/催化剂/条件：溶剂/pH/官能团/温度/活性/毒物再生/相态），全部合格通道进同一 ODE 网络、无固定选择性，通道指标/中间体链/中毒再生；**13 条多通道反应/28 通道**（`p36_multichannel.json`），旧 123 条零改动；路线发现 `reaction.route`（实际网络构图、反向 DFS、条件过滤、`maxSteps`≤12/`maxRoutes`≤200/节点预算 20 万、测试/演示常以 30 条为上限）、`/chemical routes`、可选 JEI 路线类别、`RouteScreen`（基础/高级、无上限 `—`）、`/chemical vessel channels`（服务端通道表）、ReactorScreen 通道表；真实 GUI 18 图/服务器 10-0/证据 p36；测试：JUnit **600/73 套件**（P3.6 +130）、SELFTEST **1348 checks + 29 WF/0 FAIL**（`P36ChannelSelfTest` 70）、客户端 **21**；同版交付 P3.7-1 资源 worldgen（160 checks，[p3.7-worldgen](p3/p3.7-worldgen.md)）；文档 [12](12-p3.6-sandbox.md)、[P3.6 报告](p3/p3.6-report.md)、[p3.6-design](p3/p3.6-design.md)、[p3.6-data](p3/p3.6-data.md)、[route-browser](p3/route-browser.md) |

| 1.40.0 | **P3.7–P3.9 合并里程碑（1.38.0/1.39.0 未单独发行）**。P3.7：`core/polymer` 描述符（PE/PS 的 DP/PDI、模型 Mn/Mw、Tg/密度/力学/加工/回收，估算值强制 note）、10 个产品物品 + `polymer_insulation_block`、9 条设备替代配方、机械/热解/溶剂三条回收闭环、三条生存链（生物质→涂层；盐/石灰/硫→H₂SO₄/HCl；乙醇→乙烯→PE 800 g→回收）；`SurvivalEconomySelfTest` **303/0**（A/B/C=true），`PolymerProductSelfTest` **221/0**，worldgen **160/0**。P3.8：`TrendRecorder`/`TrendService`（600×1 Hz、200 样本/包、有界重同步）、`PidController` + `controller` 方块（0–15 红石、1 s 周期、无扰切换/锁存故障）、真实闭环 **40.193 °C/±0.193 °C**（61 checks）、`BalanceSnapshot` + StreamTable/Overlay/`/chemical balance`、Ponder 第 3 章（3 章/10 页）、真实 GUI **17 图**。P3.9：存档 `data_version` v1→v2 迁移（失败原样保留，合成旧 tag + 真实磁盘 round-trip **41 PASS**）、内容包 schema v2（原子注册/限额/路径守卫）、`com.chemical.api` 1.0.0 + ServiceLoader SPI、`CoreNoMinecraftTest`；测试 **779 JUnit/94 套件**、SELFTEST **2031/29**、客户端 **22**；双客户端已做 2/8→1/8→2/8 真实窗口截图（`p39/dual/02`–`04`）且 task-98 方块级同步 PASS；2 h soak 通过（6/6 每样本；raw -239.685 g = 硫酸催化剂 sink，非催化 +0.165 g）；P3.7 GUI 回收 fuel（crafted）仍 FAIL（盐链 PASS）、内容包热注入 PASS、post-fix controller/overlay 截图 PASS、reactor 条件 `c25%` PASS（高级内容 2 行）见 [p3.9-report](p3/p3.9-report.md)。 |

完整逐版 changelog 见根目录 [changelog.txt](../changelog.txt)。

## 9.2 当前已知限制

| 限制 | 影响 | 计划 |
| --- | --- | --- |
| 默认求解器仍是显式 RK4 | 极端刚性网络频繁 `MIN_H`，精度/步长受限；P3.5 `SolverSelector` 是纯策略对象，尚未接入默认路径；BDF2/Radau 未实现 | 后续把选择器接入 kernel/命令层并补 BDF2 |
| 气相/相平衡覆盖不完整 | 批次只有分压活度；流程层 γ-φ 只有 4 个二元 pair，φ=1、无 EOS/Poynting/气相缔合；水-乙酸是 provisional estimate | 补 UNIQUAC/EOS 与更多二元数据 |
| 冷却水闭环简化 | 无独立水箱/散热器；夹套 99 °C 上限；HX 是有界能量模型 | 换热网络/水箱 |
| 催化剂失活是纯经验参数 | 34 个条目显式值 + 14 条分档；没有中毒/表面积模型 | 数据驱动补更多工况 |
| P3.4 GUI 产线是单级闪蒸 | GUI 纯度 86.19 wt%；92.76 wt% 是两级闪蒸自动化口径，GUI 世界未重建第二级/回流线 | P3.5 已把精馏塔接入 GUI 世界，但乙酸乙酯线未重建为精馏版 |
| 精馏标准案例设计受限 | 冻结 N=10/f=5/R=2/1 atm 达不到 x_D≥0.80、x_B≤0.05；D\*=0.154 mol/s 是 interim；f=10 的 x_D≈0.8002 只作设计改进证据 | 重新设计进料级/级数或变压/萃取精馏；需 lead 决策后另立案例 |
| 精馏是 CMO 不是严格 MESH | 省逐级能量方程，Qc/Qr 是事后边界；无水力学/液泛/压降/级效率/HETP/动态持留/控制；φ=1、混合焓忽略 | 后续独立 MESH 模式（不得改写 CMO 语义） |
| 分离模型简化 | 萃取=显式 K 的错流近似（非严格 LLE）；结晶=溶解度表冷却/简化蒸发；干燥只蒸发最易挥发组分；无传质/传热动力学、粒度分布 | 后续严格 LLE/结晶动力学/干燥模型 |
| tier-2 数据只覆盖部分二元对 | 水-乙醇有独立验证；苯-甲苯 ideal 基准；水-乙酸 provisional（不得用于设计）；乙醇-乙酸乙酯仅共沸锚点；乙醇 Cp/λ/Antoine 高温段是 estimate 扩展 | 补独立 VLE 数据与不确定性 |
| 双真实客户端/涂层配方 GUI 未验证 | 客户端间同步只有协议级模拟（P3.5 只有 SLP 2/2）；`protective_coating` 只做了数据/自检校验 | 后续 GUI harness 扩展 |
| 泵滑条精确 20→x→20 未做 | `guiScale=2` 下每个物理像素约 3.49 RPM，合成点击无法精确回 20 | GUI 测试工具改进 |
| 连续 CSTR 无 pH/assay 门槛 | mol 基流股没有纯度；pH 窗口不评估、输入纯度门槛不应用 | 后续把纯度/离子强度带入流股 |
| P3.5 长期/客户端覆盖不足 | >120 s 长期浸泡、分配率插桩、GUI 概览截图相机朝向（03）；P3.5 设备当时未纳入 19 项客户端 render checks（1.40.0 为 22 项，仍非全覆盖） | 后续补长期/客户端测试 |
| P3.6 芳香归一只是规范键近似 | 只归一“六元全碳环 + 3 个交替双键”的 Kekulé 写法；杂芳环/稠环/Hückel/互变异构/共振形式不归一，同一化学物不同写法可能被视为不同结构 | 明确记为编目层限制；不扩展为通用芳香性模型 |
| P3.6 模板不是反应预测器 | 只执行作者显式模板；无环感知/保护基/完整立体化学；C=C 模式会匹配芳香环 Kekulé 双键（苯乙烯加氢产生未登记环加氢产物）；副产物静态声明、不追踪原子来源；未登记产物无物性 | 模板需人工审定；后续可加保护基/环感知模式 |
| P3.6 通道累计是右端点快照 | 通道累计/累计产物是会话/引擎快照值，保存重进后重新累计；GUI 通道表是 client update tag，`data get`/RCON 读不到（用 `/chemical vessel channels`） | 已记录为设计边界；跨存档历史累计未实现 |
| P3.6 route 原料集合语义 | 默认根集合是“数据中不会生成的物种”；需要外部供应的原料要显式传入集合；路线只保证化学计量可达，不保证同一容器能依次满足跨步骤条件 | 运行期条件仍由通道筛选判定；UI/JEI 用默认根集合 |
| P3.6 GUI/服务器覆盖不足 | 无双真实客户端/跨客户端同步（仅 SLP 2/2）；服务端未做通道累计保存/重启；RouteScreen 长路线/多目标可读性未压测；176 px 面板通道名截断 | 后续 GUI harness 与布局改进 |
| `migrate_legacy_ode.py --check` 未跟进通道 | 该 P2 检查仍期待 123 反应/116 顶层 ODE，把 13 条通道反应（kinetics 在通道内）报为缺失；不是发布门禁，audit/JUnit 覆盖通道 schema | 后续把脚本改为通道感知或明确标为历史检查 |
| P3.7 GUI：盐链 PASS，回收 fuel FAIL | task-94 原版 1-log 对照 + `salt_from_brine` 取物成功（playerdata salt×2）；`plastic_fuel` 仍未进背包（自动化点击残余，非 serializer）；产品用途/JEI 未完整验证；专用服务器脚本当轮失败 | 盐链已闭环；fuel/产品用途后续 GUI harness 重测（§19） |
| P3.7 聚合物 Mn/Mw/PDI 是模型值 | DP/PDI 圆整、物性为名义中值，不是 GPC/树脂 datasheet；只覆盖 PE/PS | 显式标 `ESTIMATED` + note；后续接实测数据再改 basis |
| 双真实客户端只覆盖“在线/断线/重连 + 方块放置同步” | 两个真实窗口 2/8→1/8→2/8 有截图；task-98 方块放置双向 1.06–1.43 s 可见 PASS；双在线区块卸载/恢复、客户端鼠标破坏、背包对比未验证 | 后续 GUI harness 补区块卸载/背包场景 |
| 2 h soak 通过（催化剂口径） | clean 6/33 跑 7326.7 s / 122 samples：6/6 CONVERGED 每个样本、TPS 20、MSPT 0.652 ms、NaN 0、extractor rig drift 0；raw P3.4 line drift -239.685 g 全部为硫酸催化剂 sink（-239.850 g），非催化 +0.165 g；2 h 本身未采 heap/GC，10 min 6/33 side run 补齐（heap avg 927.57 MB、YGC +7/FGC 0、NIC +24 172/+16 928） | 2 h 本身的 GC 窗口仍未采集；监控报告需标注催化剂 sink 口径 |
| P3.9 内容包热注入已验证 | `/chemical content reload` 同进程加载 1 pack/4 substances/2 reactions/2 groups/1 template/1 route，无重启；坏包拒绝、旧内容保留，10 checks/0 failed | 已闭环；`/chemical routes p39_diethylamine 6` 仍不返回声明路线（图属性，非加载失败） |
| 内置器材按 id 注册 | 外观/模型独立；运行时器材用通用方块 | 已接受 |
| 内置数据没有 `port_type` | 端口标准/漏气诊断只对自定义数据生效（默认全部 GROUND_JOINT/TUBE，彼此都能配对） | 后续为部分器材补 FLANGE/TUBE/THERMOMETER 数据 |
| 单元操作是固定节拍 | 7 条 op 按 `duration_ticks` 执行一次，不受温度/功率影响 | 后续把 op 参数化 |
| JEI 信息页无槽位 | 只读信息 | 后续联动 |
| Create 仅映射层 | 未把映射接入真实转速/流量 | 版本固定后接入 |
| 状态屏为快照刷新 | 泵/夹套每 20 tick 推送一次；反应釜/连续设备 20 tick 同步节流 | 已接受（只读仪表盘） |
| 世界存档 `datapacks/` 不扫描 | 用户内容走 `config/chemical/**` 或内容包模组 | 已记录于 05/08 |
| 1.33.0 之前的旧数据包 | legacy 字段与无 `solver` 的反应会被拒绝并打日志（数据不会静默回退） | 按 §9.4 迁移 |

## 9.3 下一阶段路线（建议）

**P3 已完成（1.35.0）**：species/thermo/stream/flowsheet/unitop 纯 Java 契约、PortGraph 顺序求解
（Wegstein/Newton）、5 个连续设备、第一条乙酸乙酯产线（两级闪蒸、回收、四指标）、GUI/专用服务器 harness。
**P3.5 已完成（1.36.0）**：NRTL/γ-φ tier-2 热力学与 SolverSelector、PFR、多级精馏（CMO，标准案例 +
D\*=0.154 设计受限）、萃取/结晶/干燥、5 个 MC 设备与原创美术；专用服务器 6 网络 44/0、精馏 P95 0.448 ms。
**P3.6 已完成（1.37.0）**：分子图结构沙盒（规范键/价态/守恒/官能团匹配/模板/变换/登记映射）、
`Reaction.channels` 多通道（13 反应/28 通道）、路线发现 + `/chemical routes` + JEI 类别 + `RouteScreen` +
`/chemical vessel channels`、ReactorScreen 通道路由；JUnit 600 / SELFTEST 1348 / 客户端 21；真实 GUI
18 图 + 服务器 10/0。
**P3.7 已完成（1.40.0）**：P3.7-1 资源世界生成（盐岩/石灰石/硫矿/泥炭 + 原料/预处理链，160 checks，
随 1.37.0 交付）、P3.7-2 聚合物/产品/回收（PE/PS 描述符、10 产品 + 绝缘块、9 条设备配方、三条闭环，
221 checks）、P3.7-3 三条生存链（303 checks，A/B/C=true）。
**P3.8 已完成（1.40.0）**：TrendRecorder/TrendService、PID 控制器与真实闭环 40.193 °C/±0.193 °C（61 checks）、
StreamTable/TopologyOverlay/Balance 快照、Ponder 第 3 章、真实 GUI 17 张 P3.8 图 + 双客户端
`p39/dual/02`–`04`；post-fix controller/overlay PASS、reactor 条件 `c25%` PASS
（`reactor-advanced-real4.png`，高级内容 2 行；见 `p39/ui-fix/`）；方块级同步 task-98 PASS
（双向 1.06–1.43 s）。
**P3.9 已完成（1.40.0）**：存档 v2 迁移（合成旧 tag + 真实磁盘 round-trip 41 PASS）、内容包 v2、
公共 API 1.0.0/SPI、`CoreNoMinecraftTest`；779 JUnit / 2031 SELFTEST / 22 客户端。
后续建议：

1. **验证补齐（优先级最高）**：P3.7 GUI 回收 fuel/产品用途（盐链已 PASS）、双在线区块卸载/恢复/
   背包对比、2 h 本身的 GC 窗口与趋势同步耗时。2 h soak 已通过（催化剂 sink 口径：
   raw -239.685 g = -239.850 g 硫酸催化剂 + 非催化 +0.165 g）；10 min side run 已给 heap/GC/NIC，
   内容包热注入、方块级同步、reactor 条件 `c25%` 均已闭环。见 [p3.9-report](p3/p3.9-report.md) 的
   未验证清单。
2. **精馏设计改进**：重新评估进料级/级数/R（当前设计受限），目标 x_D≥0.80；99 wt% 需变压/萃取/共沸精馏
   或膜/吸附，必须作为独立案例并重新做 D 扫描/验收。
3. **严格 MESH 与分离升级**：每级能量方程、塔板水力学/压降/效率、动态持留；萃取严格 LLE、
   结晶动力学/粒度、干燥传质传热。
4. **热力学补全**：UNIQUAC/EOS/Poynting/气相缔合，补独立 VLE 数据（水-乙酸、乙醇-乙酸乙酯），
   消除 provisional/单一锚点的置信度限制。
5. **求解器**：把 `SolverSelector` 接入 kernel/命令层，实现 BDF2/Radau 并保持确定性/事件重置处理。
6. **流程能力**：换热网络/水箱+散热器闭环、管道热输运、设备/流股纯度与 pH 条件进入连续 CSTR/PFR；
   把路线浏览器与 flowsheet 规划衔接（当前只做化学计量规划，不自动生成产线）。
7. **P3.6 后续**：环感知/保护基模板与芳香性扩展；通道累计跨存档持久化；`migrate_legacy_ode.py` 通道感知；
   通道表进入 JEI/更多面板。
8. **验证补齐**：双真实客户端同步、>120 s 长期浸泡、GUI 概览相机、把 P3.5/P3.6 设备/面板/路线屏纳入
   客户端 render checks；泵滑条 20→x→20。
9. **玩法/兼容**：更多 Ponder 手册章节（PFR/精馏/分离/通道/路线）、JEI 槽位联动、Create 真实转速绑定、
   客户端面板缓存。

## 9.4 迁移指南（1.33 → 1.34）

1. **补 kinetics**：所有 `op` 缺省/`"none"` 的反应写 `"kinetics": {"solver": "ode", "rate_constant_per_s": …,
   "activation_energy_kj_per_mol": …, "orders": {…}}`；缺失会被注册表拒绝（[08 §8.2](08-extending.md)）。
2. **删旧字段**：移除 `steps`、`side_products`、`selectivity`、`thermal_window`、`time_behavior`、
   `over_reaction`、`side_reactions`、`conversion_curve`、`excess_reactant_behavior`、`exotherm`。
3. **改时长基准**：旧 `duration_ticks` 的 k0 换算用 0.5 s/engine tick（`-ln(0.05)/(duration_ticks×0.5)`）；
   已有迁移数据用 `python tools/migrate_legacy_ode.py --recompute --write` 覆盖重算。
4. **催化剂**：给 `catalysts[]` 补 `deactivation_rate_per_s` / `deactivation_energy_kj_per_mol` / `rate_order`；
   高温反应按 [P2 催化剂校准](p2/catalyst-tuning.md) 分档。
5. **可逆反应**：`keq` 仍写浓度基 `K_c`；气相反应不要手算 K_a（适配器换算）。酸水解直接删条目，
   由 `esterification` 逆反应表达。
6. **验证**（当时数字）：`python tools/migrate_legacy_ode.py --check`（116/116）、`audit_data.py`（0 problems）、
   `./gradlew test`（241）、`tools/verify.ps1 -SkipClient`（822 checks + 29 walkthroughs）；当前 1.36 数字见 §9.6。
7. 逐条数值与人工复核清单见 [P2 数据迁移报告](p2/migration-report.md)；内核方程/催化剂/压力见 [03](03-simulation-kernel.md)。

## 9.5 迁移指南（1.34 → 1.35）

1. **数据无需迁移**：P3.1/3.2 新增的物质可选字段（`functional_groups`/`structure`/`properties`）与
   `properties/*.json` 都可缺省；旧物质/反应 JSON 原样加载，审计 182/123/0/0。
2. **守恒门变严**：注册表会对 `op:"none"` 且非 pseudo 的反应做质量/元素/电荷校验，违反条目被拒绝并打日志。
   旧数据包若有历史配平误差，先跑 `python tools/audit_data.py`（容差 2%，`BALANCE_WHITELIST` 例外）。
3. **连续设备是新增内容**：5 个方块/物品与 `protective_coating` 走正常注册；旧存档不受影响。
   `protective_coating` 是闪蒸罐/换热器配方材料，生存模式需先跑乙酸乙酯产线（[06 §6.14](06-gameplay-and-instruments.md)）。
4. **flowsheet 默认 OBSERVE**：放好连续设备后需 `/chemical flowsheet commit true` 才输运；旧管网 pump/pipe
   行为不变。拓扑/参数变化自动重编译/重解。
5. **旧号迁移**：1.33→1.34 的 kinetics/legacy 迁移仍见 §9.4；1.35 没有删除任何旧 JSON 字段/API。
6. **验证**（当时数字）：`./gradlew test`（241）、`tools/verify.ps1 -SkipClient`（822 + 29）、产线改动加
   [P3 GUI 测试计划](p3/gui-test-plan.md) 记录；当前 1.36 数字见 §9.6。
7. P3.4 交付/限制/证据汇总见 [P3.4 里程碑报告](p3/p3.4-report.md)。

## 9.6 迁移指南（1.35 → 1.36）

1. **数据无需迁移**：P3.5 只新增数据文件（`properties/binary/*.json`、`properties/solubility/*.json`），
   旧物质/反应/`properties/*.json` 原样加载；审计仍 182/123/0/0。
2. **乙醇热力学数据是 estimate 扩展**：液相 Cp 上限 351.5→380 K、汽化焓补 380 K Watson 锚点、
   Antoine 上限 366.63→373.65 K。字段名不变，但高温段标记 `estimate=true`；依赖这些区间的数据包
   应自行复核，不要把它当作实测精度（见 [03 §3.16](03-simulation-kernel.md)）。
3. **新设备是新增内容**：5 个方块/物品走正常注册，旧存档不受影响；`ContinuousProcessBlockEntity.Kind`
   只在末尾追加枚举，保持旧存档 ordinal 稳定。
4. **精馏默认 OBSERVE**：放好精馏塔后需 `/chemical flowsheet commit true` 才输运；`cmo=false`/部分冷凝
   会被拒绝（`DIST_UNSUPPORTED_MODE`），不是回退到其它模型。D 是必填参数，没有隐藏默认分流。
5. **API 兼容**：`FlowDevice`/`ThermoApi`/`PortSpec`/`SolveReport` 冻结契约未改；P3.5 新类是新增
   （`core.unitop.pfr`/`distillation`/`separation`、`NrtlActivityModel`、`GammaPhiVleModel`、
   `SolverSelector`），1.35 的调用方不受影响。
6. **验证**：`./gradlew test`（470，59 套件）、`python tools/audit_data.py`（0/0）、
   `tools/verify.ps1 -SkipClient`（**1116 checks + 29 walkthroughs**）；GUI/专用服务器记录见
   [P3 GUI 测试计划 §17](p3/gui-test-plan.md)。
7. P3.5 交付/限制/证据汇总见 [P3.5 里程碑报告](p3/p3.5-report.md)；热力学数值见
   [thermo-validation](p3/thermo-validation.md)，精馏冻结值见 [distillation-spec](p3/distillation-spec.md)。

## 9.7 迁移指南（1.36 → 1.37）

1. **旧数据无需迁移**：P3.6 只为物质新增可选 `structure`/`functional_groups`、为反应新增可选
   `channels`；没有这些字段的旧物质/反应原样加载，旧 123 条反应仍是单通道 ODE。
2. **带通道的反应不要写顶层计量/动力学**：`channels` 只用于声明多通道；同名反应若同时写顶层
   `inputs/outputs/kinetics` 会被注册表拒绝（避免双重计量）。每个通道必须有独立 `kinetics.solver="ode"`、
   `enthalpy_kj_per_mol` 与 `conditions`，父级要写 `provenance`；审计逐通道校验守恒/条件/来源。
3. **结构数据是可选增强**：`structure` 必须与 `formula`/`molar_mass` 一致（审计校验），
   `functional_groups` 只作为通道条件与匹配标签；缺结构不影响物质加载，也不会被猜造物性。
4. **通道条件语义**：`solvents` 至少一种存在；`ph_range` 只在水相且能计算 pH 时生效；`phase` 按质量
   占优相（产水通道不要声明 `liquid`）；`poison_ids` 无再生剂时封锁通道。数据侧应避开“产水把液相翻成
   aqueous”的边界，或改用 `any`/不声明相态。
5. **路线语义**：默认原料集合是数据推导的自然根；需要购买/外部供应的原料要在查询时显式传集合。
   `/chemical routes` 与 UI 只给化学计量可达性，不保证同一容器能依次满足跨步骤温度/pH/溶剂条件。
6. **RCON/GUI**：通道表是 client update tag，`data get` 读不到；服务端用 `/chemical vessel channels`
   （按命令触发扫描，不每 tick 扫描）。通道累计是会话/引擎快照值，重进后从当前会话重新累计。
7. **API 兼容**：`Reaction` 新增 `channels`（旧 `inputs/outputs/kinetics` 访问器仍对单通道反应有效）；
   `core/sandbox`、`reaction.route`、`species` 结构索引都是新增包/类型；既有 ODE/flow 契约未改。
8. **P3.7-1 世界生成**：新增矿物/泥炭方块与 worldgen 数据、原料物品；旧存档不回溯生成，新世界/未加载
   区块按配置生成。
9. **验证**：`./gradlew test`（**600/600，73 套件**）、`python tools/audit_data.py`（182/136/13/28，0/0）、
   `tools/verify.ps1 -SkipClient`（**1348 checks + 29 walkthroughs**）；GUI/服务器记录见
   [P3 GUI 测试计划 §18](p3/gui-test-plan.md)。注意 `tools/migrate_legacy_ode.py --check` 是 P2 检查，
   尚未跟进通道（见 §9.2 限制）。
10. P3.6 交付/限制/证据汇总见 [P3.6 里程碑报告](p3/p3.6-report.md)；细节见
    [12](12-p3.6-sandbox.md)、[p3.6-design](p3/p3.6-design.md)、[p3.6-data](p3/p3.6-data.md)、
    [route-browser](p3/route-browser.md)。P3.7-1 见 [p3.7-worldgen](p3/p3.7-worldgen.md)。

## 9.8 迁移指南（1.37 → 1.40）

1. **1.38.0/1.39.0 不存在**：直接从 1.37.0 升到 1.40.0；P3.7/P3.8/P3.9 的改动全部包含在 1.40.0。
2. **存档自动迁移**：1.35/1.36/1.37/P3.8 格式（无 `data_version`）第一次加载时按 v1→v2 迁移；
   容器内容/纯度/溶解态/附件/设置保留。迁移失败或来自更新版本时原 NBT 逐字节保留并走防御式加载。
   迁移只在服务端 `load()` 执行，update tag 不迁移。细节见 [p3.9-save-api §2](p3/p3.9-save-api.md)。
3. **数据无需迁移**：P3.7-2/P3.8/P3.9 只新增数据文件与可选字段（聚合物描述符、内容包 v2 `content` 段）；
   旧物质/反应/内容包 v1 原样加载。v1 清单声明 `content` 段会被拒绝，改用 `schema_version: 2`。
4. **新增内容**：4 资源方块/6 原料物品/worldgen（1.37 已有）、10 聚合物产品 + 绝缘块、`controller` 方块、
   StreamTable/TopologyOverlay、内容包 v2、`com.chemical.api` 1.0.0；旧存档不回溯生成资源，新世界/
   未加载区块按配置生成。
5. **API/扩展**：`com.chemical.api` 1.0.0 只增不改；ServiceLoader 文件为
   `META-INF/services/com.chemical.api.DeviceModelProvider` 与
   `.../com.chemical.core.species.SpeciesApi$PropertyProvider`；内容包/存档版本与 API 版本独立演进。
6. **验证**：`./gradlew test`（**779 项/94 套件**）、`audit_data.py`（182/136/13/28/polymers=2，0/0）、
   `tools/verify.ps1 -ClientSeconds 85`（**2031 checks + 29 walkthroughs，CLIENT OK 22 render checks**）；
   证据见 [07 §7.19](07-testing-and-performance.md) 与 [p3.9-report](p3/p3.9-report.md)。
7. 未验证项：P3.7 GUI 回收 fuel/产品用途（盐链 PASS）、双在线区块卸载/恢复/背包对比、
   2 h 本身的 GC 窗口、趋势同步耗时。方块级同步、内容包热注入、reactor 条件 `c25%` 已闭环；
   heap/GC/包量已由 10 min side run 补齐；2 h soak 已通过（raw -239.685 g 是硫酸催化剂 sink，
   非催化 +0.165 g）。见 §9.2 与 [p3.9-report](p3/p3.9-report.md)。

## 9.9 维护提醒

- 本页只写“版本要点 + 当前限制 + 路线”，不写具体实现细节；细节在 01–08、11–12 与 p3/ 报告。
- 每次发布更新版本表与根 `changelog.txt`，并同步 [README](README.md) 的当前版本/测试数字。
