# 09 版本与路线

[文档库首页](README.md) · 上一章：[08 扩展指南](08-extending.md) · 下一章：[10 实验剧本](10-thermal-demo.md)

> 适用版本：`chemical-1.35.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-05

## 9.1 版本要点

| 版本 | 要点 |
| --- | --- |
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

完整逐版 changelog 见根目录 [changelog.txt](../changelog.txt)。

## 9.2 当前已知限制

| 限制 | 影响 | 计划 |
| --- | --- | --- |
| 默认求解器仍是显式 RK4 | 极端刚性网络频繁 `MIN_H`，精度/步长受限；BDF1 只完成预研与 JUnit | P3.5 求解器选择器 + BDF2/Radau |
| 气相模型简化 | 只有分压活度；无蒸汽压/相平衡/体积功，压缩机的 200 kPa 只改 `P_total` | P3.5 相平衡/体积 ODE |
| 冷却水闭环简化 | 无独立水箱/散热器；夹套 99 °C 上限；P3.4 的 HX 是有界能量模型 | P3.5 换热网络/水箱 |
| 催化剂失活是纯经验参数 | 34 个条目显式值 + 14 条分档；没有中毒/表面积模型 | 数据驱动补更多工况 |
| P3.4 GUI 产线是单级闪蒸 | GUI 纯度 86.19 wt%；92.76 wt% 是两级闪蒸自动化口径，GUI 世界未重建第二级/回流线 | P3.5 把两级/精馏接入 GUI 世界 |
| 专用服务器未重跑 P3.4 产线 | P3.3 专用服务器结论不能直接外推到连续产线 | P3.5 补 dedicated server 产线验收 |
| 双真实客户端/涂层配方 GUI 未验证 | 客户端间同步只有协议级模拟；`protective_coating` 只做了数据/自检校验 | P3.5 harness 扩展 |
| 泵滑条精确 20→x→20 未做 | `guiScale=2` 下每个物理像素约 3.49 RPM，合成点击无法精确回 20 | GUI 测试工具改进 |
| P3 热力学是 tier-1 理想模型 | Raoult/Antoine 无活度系数/共沸精馏；单级闪蒸，非精馏塔 | P3.5 多级精馏/活度模型 |
| 连续 CSTR 无 pH/assay 门槛 | mol 基流股没有纯度；pH 窗口不评估、输入纯度门槛不应用 | 后续把纯度/离子强度带入流股 |
| P3.4 未重跑性能基准 | 沿用 P2 的 21.79 µs/tick/reactor、0.58 µs/step 等数字 | 性能守护时重跑并更新 |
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
P3.5 及后续建议：

1. **P3.5 单元操作**：活塞流反应器（PFR）、多级精馏/提馏塔、液液萃取、结晶器；把两级闪蒸升级为
   精馏段/提馏段并接入 GUI 世界，目标纯度 ≥99 wt%（当前两级闪蒸 92.76 wt%）。
2. **P3.5 热力学**：活度系数（NRTL/UNIQUAC 至少二元）、共沸/多相闪蒸、体积/压力功，替换 tier-1 理想假设。
3. **流程能力**：换热网络/水箱+散热器闭环、管道热输运、设备/流股纯度与 pH 条件进入连续 CSTR。
4. **求解器**：`-Dchemical.solver` 选择器 + BDF2/Radau，给刚性网络整步选项。
5. **验证补齐**：专用服务器重跑 P3.4 产线、双真实客户端同步、涂层配方 GUI、泵滑条 20→x→20。
6. **性能**：重跑 20 反应器/20 网络/100 节点基准并更新 [07 §7.4](07-testing-and-performance.md)；
   P3.4 目前沿用 P2 数字。
7. **玩法/兼容**：更多 Ponder 手册章节（蒸馏/连续产线）、JEI 槽位联动、Create 真实转速绑定、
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
6. **验证**：`python tools/migrate_legacy_ode.py --check`（116/116）、`audit_data.py`（0 problems）、
   `./gradlew test`（241）、`tools/verify.ps1 -SkipClient`（822 checks + 29 walkthroughs）。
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
6. **验证**：`./gradlew test`（241）、`tools/verify.ps1 -SkipClient`（822 + 29）、产线改动加
   [P3 GUI 测试计划](p3/gui-test-plan.md) 记录。
7. P3.4 交付/限制/证据汇总见 [P3.4 里程碑报告](p3/p3.4-report.md)。

## 9.6 维护提醒

- 本页只写“版本要点 + 当前限制 + 路线”，不写具体实现细节；细节在 01–08、11 与 p3/ 报告。
- 每次发布更新版本表与根 `changelog.txt`，并同步 [README](README.md) 的当前版本/测试数字。
