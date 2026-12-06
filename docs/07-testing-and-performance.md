# 07 测试与性能

[文档库首页](README.md) · 上一章：[06 玩法与仪器](06-gameplay-and-instruments.md) · 下一章：[08 扩展指南](08-extending.md)

> 适用版本：`chemical-1.46.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-06

## 7.1 测试分层

| 层 | 命令 | 覆盖 | 当前 |
| --- | --- | --- | --- |
| JUnit（纯 Java） | `./gradlew test` | 内核数学、自适应、注入、守恒、性能/分配、催化剂/压力/可逆、隐式刚性；P3 species/thermo/stream/flowsheet/unitop；P3.5 tier-2/PFR/精馏/分离；P3.6 sandbox/通道/路线；P3.7 polymer；P3.8 telemetry；P3.9 save/content/API + content reload/trend bounds/reactor line/blockentity；P4 ionic/sandbox/ContentPack v3/process devices | **895/895（119 套件）** |
| 数据审计 | `python tools/audit_data.py` | JSON、引用、原子/质量/电荷守恒、op、ODE 必填字段、P3 properties、P3.6 结构/通道、P3.7 聚合物、P4 离子 | 208 substances / 137 reactions / 13 channel reactions / 28 channels / polymers=2 / 0 problems / 0 warnings；离子 24/24 |
| 构建 + JAR 审计 | `./gradlew build` + `python tools/jar_audit.py` | 编译、jar 条目、资源/注册 | 通过（1.40.0 实测：1649 entries / 99 apparatus / 60 placeable；1.46.0 待最终 verify） |
| 无头服务端自测 | `tools/verify.ps1 -ClientSeconds 85` | **SELFTEST: OK (2091 checks + 29 walkthroughs)** | 全过 |
| 客户端冒烟 | `tools/verify.ps1 -SkipClient` 或 `-ClientSeconds 85` | 主菜单 + 22 项渲染 | 全过（1.40.0 发布跑；1.46.0 五设备 GUI 见 §7.20） |
| 游戏内验收 | [§7.5](#75-进游戏验收清单) | 仪器/面板/反应曲线/红石闭环/连续产线/P3.5 设备/P3.6 通道与路线/P4.1 沙盒/P4.2 五设备 | 人工 + 脚本辅助 |

## 7.2 关键命令

```powershell
./gradlew test
./gradlew build
powershell -ExecutionPolicy Bypass -File tools/verify.ps1 -SkipClient
powershell -ExecutionPolicy Bypass -File tools/verify.ps1 -ClientSeconds 85
python tools/audit_data.py
python tools/jar_audit.py
python tools/migrate_legacy_ode.py --check
python tools/tune_catalyst_deactivation.py --check
```

## 7.3 JUnit 明细（P3.6 基线 600 项；1.46.0 合计 895/119）

| 测试类 | 数量 | 断言 |
| --- | ---: | --- |
| `Rk4AccuracyTest` | 3 | 衰减对解析解 <1e-5；子步精度；负摩尔数截断 |
| `MassActionTest` | 2 | 质量守恒；1e-9 mol 连续反应 |
| `EnergyBalanceTest` | 3 | ΔT=−ΔH·extent/C；功率；冷却 |
| `BoundaryConditionsTest` | 3 | 注入；流量 0/大流量 |
| `InjectionSourceTest` | 3 | 注入质量；热/冷注入改变 T |
| `AdaptiveStabilityTest` | 3 | 剧烈放热/大注入有限；重试 **0 B** 分配 |
| `KernelPerformanceTest` | 1 | 10,000 步性能与分配 |
| `KernelPhysicsTest` | 14 | 催化剂失活（298.15 K 锚定、半衰期、速率线性）、压力平衡（Δν=±）、气相活度与 K_a 换算、刚性步质量守恒、可逆产物侧、pseudo 空产物、旧 NBT |
| `ImplicitSolverTest` | 6 | BDF1 刚性衰变/20 个刚性大步/解析对比 1 %/强放热/50 s 大步/RK4 对照 |
| `SubstanceIngredientTest`（P3.4） | 6 | `protective_coating` 配方谓词：物质/质量/多条目/JSON 往返/非法拒绝 |
| `ContinuousRatesApiTest`（P3.4） | 2 | `ratesMolPerSecond` 不改变容器；CSTR 耦合从五物种状态生成酯 |
| `UnitsTest`（P3） | 3 | 单位换算、有限值/开尔文校验 |
| `MetricSpecTest`（P3.4-G） | 10 | 产线四指标通用化（任意 reaction/产物，不依赖乙酸乙酯） |
| `core.species`（P3+P3.6，5 类） | 35 | catalog/未知 id、异构体/官能团、property 范围/置信度、旧 JSON 兼容、守恒正反例；P3.6 结构-分子式一致/规范键稳定/同分异构区分 6 项 |
| `core.thermo`（P3+P3.5，11 类） | 102 | tier-1：Antoine 有效区间、Cp 表、焓积分/潜热、能量守恒、Raoult 泡露点/闪蒸、缺数据失败；tier-2（46）：二元加载/NRTL/γ-φ/独立验证/SolverSelector |
| `core.stream`（P3，4 类） | 19 | 流股/持留非负、T/P 校验、clear、稀疏增长 |
| `core.flowsheet`（P3，5 类） | 32 | 拓扑校验、顺序求解、Wegstein 单环、多环 Newton、设备失败报告、参数变化 |
| `core.unitop`（P3+P3.5，22 类） | 229 | P3.4：混合/分流守恒、Tank 容量、泵空转、加热器/换热器能量、CSTR 解析对比、闪蒸物料衡算；P3.5：PFR 45、精馏 36、分离 92 |
| `core.sandbox`（P3.6，6 类） | 67 | 图/公式/规范键/氢归一/价态/守恒、JSON/代码模式、缓存、模板 builder、跨底物变换、目录映射、未登记分支；真实 25 结构模板落地（`ReactionTemplateDataTest` 5） |
| `ReactionChannelTest` + `P36MultiChannelDataTest`（P3.6） | 21 | 通道解析/校验/条件筛选/多通道 ODE 分布/可逆/守恒/确定性；13 反应/28 通道真实数据、逐通道守恒、provenance、路线可达性、4 个引擎条件用例、负向拒绝 |
| `route`（P3.6，4 类） | 30 | 10 个目标各 ≥2 条真实路线、合成网络算法、真实 Brigadier 控制台源、无上限条件格式化 |
| `VesselChannelsCommandTest`（P3.6） | 6 | `/chemical vessel channels` 玩家/控制台/坐标/空状态与格式化 |

## 7.4 性能预算与实测

| 场景 | 预算 | 实测 |
| --- | --- | --- |
| RK4 单步 | <5 µs | **0.58 µs**（0.01 B/step，P2） |
| 单网络 tick | <2 ms | avg **1.32 µs** / worst 19 µs（P2） |
| 20 网络 / 100 节点 | <2 ms | avg **230.07 µs** / worst 1883 µs（P3.5 自测；P2 为 60.68 µs） |
| 20 反应器 × 100 tick | <2 ms/tick/reactor | **20.91 µs**/tick/reactor（P3.5 自测） |
| 空闲容器 tick | — | 3.5 µs/tick（P2） |
| **10 级精馏固定步** | **≤2 ms** | **P95 0.448 ms**（avg 0.3036 ms，P99 0.878 ms，服务器 120 s 窗口） |
| 6 网络固定步 | — | n=720，avg 1.0356 ms，P95 5.945 ms |
| 精馏核心求解（微基准） | — | 热固定步 avg 0.170–0.188 ms、P95 0.219–0.253 ms、~27.7–28.4 KiB/solve |

保持性能的机制：网络脏重建/重叠合并/休眠、节点存在性 20 tick 巡检、20 tick 签名同步（容器 revision 比较，不序列化 NBT）、反应物质候选索引（不再扫描全部 123 条）、ODE 内核按内容集合缓存、按 tick 缓存邻接方块/机器/夹套查询、流量 pass 复用 id 列表、容器方块渲染按 revision 缓存填充/颜色/状态与搅拌转速快照。P2 新增的催化剂浓度/失活与气相活度都是预分配数组上的乘加，没有热路径分配；无气相物种的网络跳过压力 pass。P3.5 精馏用带区间保护的 Newton 泡点 + 确定性热启动 + 收敛后抛光，把服务器固定步 P95 从 15.324 ms 降到 0.448 ms（约 34×），精度/残差不变；详细 profiling 见 [performance-baseline](p3/performance-baseline.md)。

## 7.5 进游戏验收清单

1. 启动无崩溃，主菜单/世界加载正常。
2. 配置手杖直接右键加热套 → 功率滑块改变后反应速率/温度变化；控制模式按钮可切 MANUAL/ANALOG/SWITCH。
3. 反应釜面板：反应名（本地化）、进度条、mol、dT/dt、主/副反应速率实时变化；漏斗滑块可调。
4. 乌洛托品切片：冷却水在 60–65°C 得高收率；断水超温出低聚物；<50°C 慢。
5. 夹套/泵状态屏显示冷却液/储罐/流量/RPM；泵面板能把水桶放进水桶槽，可切红石模式。
6. 温度计附件红石随温度变化（比较器可读）；SWITCH 模式下改设定值/回差后输出随之锁存。
7. 蒸馏：烧瓶→蒸馏头→冷凝管→接收瓶可见产物收集；空气冷凝管比蛇形冷凝管收率低。
8. `/chemical give substance ethanol 100 0.95` 得到 95 % 乙醇；倒进烧杯后纯度仍显示 95 %，存档重进不变。
9. 破坏已放置的烧杯/管道/泵/夹套会掉回物品；烧杯保留内容物。
10. 旧存档加载不崩；删除内容后面板提示 missing，可 export/clear。
11. 潜行 + 右键已装液容器 → 倒入量界面；滑杆与 1 mL/10 mL/一半/全部按钮可用，确认后只倒出设定体积且混合物比例/纯度不变。
12. 空手右键研钵把固体磨成粉；粉末在 20 °C 水即可溶解，未研磨固体仍需 60 °C 以上。
13. 手持任意容器右键天平读出总质量/体积/种类；贴 `valve` 后反应面板按钮切换开/关，关闭时端口按 SEALED 隔离。
14. 示例台（[§6.12](06-gameplay-and-instruments.md#612-示例实验台ch-test-存档内)）走一遍：C 沉淀站几秒内变白、G 中和站 pH→7、A 蒸馏站接收瓶液面逐渐上升、F 冷却站烧杯温度下降。
15. 乌洛托品控温（[§10.1](10-thermal-demo.md#101-剧本-a乌洛托品冰火两重天)）：多颈烧瓶 3000 g 水 + 180.2 g 多聚甲醛 + 140.2 g 氨水，600 W 加热且无冷却时 T 峰值 >70 °C、面板出现「乌洛托品低聚」、产物含 `hexamine_oligomer`；开泵 300 RPM 冷却后 T 回落、低聚速率下降、乌洛托品收率明显提高。
16. 酯化移走产物（[§10.2](10-thermal-demo.md#102-剧本-b乙酸乙酯动态平衡)）：乙醇 46 + 乙酸 60 + 硫酸 5 @80 °C，平衡时乙酸乙酯 45–75 g、正/逆速率收敛；蒸馏移出酯后正速率回升、逆速率下降，转化率比不蒸馏对照组高 ≥3 %（自测实测 +13.2 %）。
17. **红石闭环**：5 L 烧瓶 + 3 L 水 + 400 W 加热套（REDSTONE_SWITCH）+ SWITCH 温度计（65 °C/0.5 °C）+ 比较器/红石粉；稳定后温度带应落在 **65 ± 0.5 °C** 断言内、实测约 **±0.25 °C**（64.96–65.25 °C，最差偏差 0.252 °C），加热功率在 0/400 W 间切换，比较器等级跟随温度。
18. **红石调速**：泵设 300 RPM、ANALOG 信号 8 → 泵面板显示 160 RPM、夹套流量 ≈1.067 L/s；信号 15 → 300 RPM、2.0 L/s 上限。
19. **红石滴加**：漏斗切 REDSTONE，信号 15 → 最大滴加速率；信号 0 → 完全停止；面板显示模式与最大值。
20. **催化剂寿命**：高温反应（如 SO₂ 氧化/硝基苯还原）跑久后速率下降；补加催化剂试剂速率恢复。
21. **控压平衡**：密封气相可逆反应在常压 vs 压缩机 +200 kPa 下平衡转化率不同（Le Chatelier）；超压仍有排气/暴鸣反馈。
22. **实验手册**：右键 `chemical:lab_manual` 打开两章 7 页界面，翻页/关闭/“预览”（5 s 粒子全息）都可用。
23. **连续设备面板**：放 5 个连续设备，右键打开 `ProcessScreen`；参数行显示当前值（温度/压力/热负荷/冷却/UA），
    右栏 metrics 非空；改参数后数值即时刷新，保存重进后面板仍能恢复（P3.4-E 已 GUI 实测）。
24. **flowsheet 拓扑**：把原料罐→泵→加热器→CSTR→闪蒸→HX→产品罐连成产线，`/chemical flowsheet`
    应报 8 设备/8 边、`CONVERGED`；`flowsheet report` 的 iterations/residual 可见。
25. **产线输运**：`/chemical flowsheet commit true` 后产品罐逐次增重，`/chemical stream` 各边流量可读；
    改 CSTR 温度/泵 RPM/闪蒸压力/UA 后重解结果变化；保存重进后 Holdup/参数/产品恢复。
26. **保护涂层（剩余人工项）**：铁锭 + 容器中 10 g 乙酸乙酯合成 2 个 `protective_coating`，
    再用它合成闪蒸罐/换热器；P3.4 发布只做了数据/自检校验，**GUI 手工合成未验证**。
27. **P3.5 设备放置/面板**：放 `pfr_reactor`/`extractor`/`crystallizer`/`dryer`/`distillation_column`，
    空手右键打开 `ProcessScreen`；基础区参数按钮显示当前值，高级区 metrics/诊断非空；精馏塔显示逐级 x/y/T。
28. **PFR**：预充持留后设段数 5/20/100，commit 后停留时间/出口温度/目标产物流量可读，段数增加转化率逼近极限；
    空 PFR 报 `PFR_NO_HOLDUP`，预充后恢复。
29. **精馏塔**：feed/distillate/bottoms 接罐，commit 后 status=`separating`、xD/xB 与 Qc/Qr 可读；
    改 R（1.5/2/3）后 xD 单调变化；改 `cmo=false`/部分冷凝报 `DIST_UNSUPPORTED_MODE`，恢复后重新 CONVERGED；
    保存重进后塔持留/参数/视镜液位恢复。
30. **萃取/结晶/干燥**：extractor 缺溶剂报 `SEP_EXTRACTOR_NO_SOLVENT`、补溶剂恢复；crystallizer 缺溶解度数据报
    `SEP_CRYSTALLIZER_NOT_AVAILABLE`；dryer 改热负荷后蒸发量/含水率变化；三者物料/能量账在面板可见。
31. **P3.5 专用服务器**：`tools/gui_test/run-p35-server-test.ps1` 在无客户端服务器上应报
    **44 项检查 / 0 FAIL**，6 网络/33 设备/28 边全部 `CONVERGED`，保存重启恢复、SLP 2/2；
    精馏 10 级固定步 P95 ≤2 ms（实测 0.448 ms）。证据与限制见 [gui-test-plan §17](p3/gui-test-plan.md)。
32. **P3.6 通道表**：用甲苯 + 硝酸 + 硫酸在 85 °C 跑多通道硝化；`ReactorScreen` 基础层出现两行通道
    （名称/净速率/累计），点 `高级` 显示条件窗口与催化剂活性；22 °C 只剩邻位、96 °C 只剩对位（窗口边界）；
    无通道的旧容器仍显示原反应速率列表。
33. **`/chemical vessel channels`**：玩家看向容器（或 16 格内最近容器）执行，应输出通道名称/速率/
    累计/活性/条件；控制台 `... <x> <y> <z>` 按坐标读取；空容器/无通道返回明确提示；
    100 vessel tick 内 GUI 更新标签不超过 6 次。
34. **P3.6 路线**：手册标题栏 `Routes` 打开 `RouteScreen`，目标切换/基础高级切换正常；
    `/chemical routes ethyl_acetate 4` 返回多步路线（专用服务器实测 12 条），无路线/未知目标有提示；
    条件无上限显示 `—`，不出现 `Double.MAX_VALUE`；可选 JEI 有 “Reaction Routes” 类别且 JEI 缺失不崩。
35. **P3.6 数据/结构**：`python tools/audit_data.py` 报 208/137/13/28、0/0；物质结构-分子式一致、
    葡萄糖/果糖规范键不同；未登记模板产物无物性；`P36ChannelSelfTest` 70 项覆盖选择性/中毒/中间体/
    持久化（专用服务器 leg 用 `/chemical vessel channels` 读通道）。

## 7.6 回归策略

- 每次改动跑完整 `verify.ps1`；旧检查不得删除，只能新增或按实测校准阈值并记录理由。
- 数据/内核变更要同时跑：JUnit（895/119 套件）、`audit_data.py`、2091 项自测；曾依赖 legacy 行为的测试已在
  P2 迁移，改动数据 schema 时同步 [05](05-content-schema.md)。`migrate_legacy_ode.py --check` 是 P2 历史门禁，
  尚未跟进通道数据（见 §7.18 注），不要把它的 FAIL 当成 1.37.0 数据错误。
- 性能回退 >20% 需要定位：网络重建、ODE 网络规模（催化剂/气相物种数）、同步包量、渲染、flowsheet 求解/固定步。
  1.34.0 的 20 反应器数字比 1.33.0 高（21.79 vs 10.89 µs/tick/reactor，含催化剂/压力路径），仍在 2 ms 预算内；
  P3.4 未重跑基准，新增 flowsheet 自检记录步数/耗时但不作为预算门槛。

## 7.7 可观察诊断

- 面板：`phase`（ode/operating/idle）、dT/dt、主/副速率、mol、漏斗/冷却、温度计开关状态、控温配置。
- 命令：`/chemical debug reactor|network|panel|pour`（`/chemistry` 等价），`dump`；服务端日志中 `[PASS]/[FAIL]/[PERF]`。
- 内核统计：`rejectedSteps/minStepHits/nanGuards/lastH`（调试/异常时）。
- 压力：`Derivatives.pressureTotalKpa()` 可在调试中读出当前总压（含 boost）。

## 7.8 1.35.0 自动化验证（历史记录）

> 1.37.0 的当前验证见 §7.18；§7.15 保留 P3.5 发布跑的数字，以下保留 1.35.0 发布跑的数字供对照。

`tools/verify.ps1 -SkipClient`（本次发布跑）：

- `AUDIT: OK`（182 substances / 123 reactions / 0 problems / 0 warnings）
- `JAR: OK`（1132 entries，99 apparatus，60 placeable，0 problems）
- `BUILD: OK` → `build/libs/chemical-1.35.0.jar` 同时复制到 `release/`
- `SELFTEST: OK (822 checks + 29 walkthroughs)`，0 FAIL
- `./gradlew test`：**241/241**（P3 新增 203 项：core 195 + `SubstanceIngredientTest` 6 + `ContinuousRatesApiTest` 2；原有 38 项）
- 客户端完整跑（`-ClientSeconds 85`，历史运行）：`CLIENT: OK (main menu, 19 render checks)`；P3.4 新增的 ProcessScreen/设备注册未纳入 ClientRenderSelfTest，
  本次发布未重跑客户端
- 性能：沿用 §7.4 的 P2 实测；P3.4 未重跑 20 反应器/管道基准

P2/P3.4 新增与替换覆盖：legacy 删除守卫（§7.13）、红石控制（§7.13）、催化剂寿命与压力平衡（§7.13）、
热工况/可逆平衡场景（§7.11）、有机反应类型（§7.12）、P3.3 flowsheet 与 P3.4 连续设备/产线（§7.14）、
迁移报告与催化剂校准、GUI 产线验收（[P3 GUI 测试计划 §13/§14](p3/gui-test-plan.md)）。

## 7.9 1.32.2 实机验证（历史记录）

2026-11-28 用 HMCL 的 ch-test 实例直接进入存档验证（当时版本，数字保留为历史）：

- 世界加载无 `chemical:formula_block` 的 missing registry mapping（1.32.1 的 MissingMappings 重映射生效）。
- `Chemical ready: 182 substances, 99 apparatus pieces, 122 reactions`。
- `/give @p chemical:formula_block` 返回“未知的物品”，确认生成器已移除。
- 在水边放置 `chemical:pump` 后等待约 5 秒，`/data get block` 读出 `tank.contents` 为 `water, mass: 500.0`，确认仅水自动吸水机制生效。
- 同一会话中未复现启动/进世界崩溃。

## 7.10 客户端自动化实测的环境坑（2026-11-29）

用合成输入直接驱动客户端时，以下环境问题会被误判成模组 bug；实测前先排除：

| 现象 | 实际原因 | 处理 |
| --- | --- | --- |
| `/tp`、`/setblock`、`/chemical …` 输入后毫无反应 | 游戏窗口的键盘布局是中文（`GetKeyboardLayout = 0x0804`），字母键被 IME 吞掉，Minecraft 收不到聊天键/字符；F3、Esc 有效 | 把窗口切到 en-US（`WM_INPUTLANGCHANGEREQUEST` + `LoadKeyboardLayout("00000409")`），或直接用数据包/服务端逻辑搭场景 |
| 右键/左键点不到方块、视角乱转 | HMCL、崩溃弹窗、任务管理器抢焦点；`GetWindowRect` 返回 DPI 虚拟化坐标（如 584×357 @ 561,343），与截图物理像素不一致 | 先 `SetWindowPos(TOPMOST)` + `SetForegroundWindow` 并最小化其它窗口；坐标以截图为准；点击前确认前台窗口 |
| `minecraft-exported-crash-info-*.zip` 像崩溃 | 强制结束 `javaw` 时 HMCL 也会导出该 zip，里面的 `latest.log` 没有任何异常堆栈 | 先看 zip 内 `latest.log` 是否出现 `Exception`；没有就是人为终止 |
| 玩家在平台上自己滑动、瞄准偏移 | 测试平台上有流水推动实体 | 先 `/fill … air replace minecraft:water` 排水并补齐地板 |
| 容器内容比预期多一截 | 在已有内容的容器上重复装试剂（`insert` 会叠加） | 重建场景前先 `container.clear()` 或 `/data merge` 覆盖 |

脚本化搭场景推荐顺序：优先用**数据包 `minecraft:load` 函数**（一次性，执行后删除）或服务端自测代码；只有在必须验证 UI 输入时才用合成键鼠。

## 7.11 热工况与可逆平衡场景自测

`tools/verify.ps1 -SkipClient` 在无头服务端的既有检查之后运行场景自测，专门覆盖
**温度-副反应耦合**与**可逆平衡 + 移走产物**这两类不能只靠单步断言验证的行为。
它们的数值与 [10 实验剧本](10-thermal-demo.md) 一一对应，属于 `SELFTEST: OK (1348 checks + 29 walkthroughs)`
中的场景检查（14 项）。下面的实测数字来自 1.34.0 的最终全绿跑，断言已按实测校准。

### `ThermalScenarioSelfTest`（`com.chemical.debug`）

用 `SimpleChemicalContainer` + `StubHost` 直接驱动反应引擎（不走方块/客户端）：

| 场景 | 设置 | 断言 | 实测（1.34.0） |
| --- | --- | --- | --- |
| 1 无冷却强放热 | 5000 mL，水 3000 g + 多聚甲醛 180.2 + 氨水 140.2，20 °C，REACTOR，600 W，2400 tick | 温度全程有限且在 0–1500；峰值 >70 °C；生成 `hexamine_oligomer`；结束乌洛托品 <1.0 g | 峰值 **107.0 °C**；终态 `hexamine_oligomer` **140.20 g**、`urotropine` **0.00 g** |
| 2 同条件冷却 | 冷却液 293.15 K、流量 2.0 L/s | 峰值比场景 1 低 ≥15 °C；结束乌洛托品 ≥5 倍场景 1 | 峰值 **64.7 °C**（比场景 1 低 42.3 °C）；`urotropine` **139.11 g** |
| 3 滴加 | 滴加源装 100 g 同配比混合物，0.5 mL/tick，200 tick | 容器总质量增加；温度有限 | 质量 3016.0 → 3017.2 g，漏斗余量 100.0 → 98.9 g；T=20.7 °C |
| 4 酯化平衡 + 移走产物 | 400 mL，乙醇 46 + 乙酸 60 + 硫酸 5，80 °C，700 tick；此后每 20 tick 抽出生成酯再跑 700 tick | 平衡时乙酸乙酯 45–75 g，正/逆速率可读；移走产物组转化率比对照组高 ≥3 %（按实测校准） | 700 tick 乙酸乙酯 **55.4 g**；对照组 1400 tick 转化率 **63.1 %**，移走组 **71.4 %**（+13.2 % 相对），逆速率 4.366e-4 → 4.333e-4 mol/tick，接收瓶收 **35.0 g** |

日志按 `ChemistrySelfTest` 风格输出 `[PASS]/[FAIL] <name>`，返回失败数；由 `ContainerSelfTest`
的 `finally` 段在 `WorldIntegrationSelfTest` 之后调用。

同段还有**泵+夹套自动循环**：300 RPM、EXTRACT 模式下 2.00 L/s，600 tick 后烧杯 25.7 °C
（不放泵/不转泵的对照 52.4 °C）。

### `urotropineWindowSlice`（`NetworkSelfTest`）

`NetworkSelfTest` 里原有的乌洛托品切片用例（私有的 `urotropineWindowSlice()`）现已接入
`run()`，在真实 `VesselBlockEntity`/网络路径上做同一温度窗口的对照：

- 60–65 °C 冷却窗口：主反应占优、乌洛托品收率高；
- 断冷却超温：峰值更高，低聚物增加、乌洛托品被压制；
- 冷却组结束乌洛托品 >5 g，无冷却组低聚物 >1 g 且乌洛托品 <1 g。

若某次实测与该区间冲突，以实测校准断言并在提交说明里记录数值，不删检查。

## 7.12 有机反应类型实战自测（OrganicReactionSelfTest）

`com.chemical.debug.OrganicReactionSelfTest` 按**反应类型**覆盖数据里的有机反应，共
**14 个用例 / 13 个反应 id / 112 项检查**（酸水解没有独立数据条目，由可逆 `esterification`
的逆反应表达，所以酯化跑正向、反向各一个用例）。与 §7.11 的场景自测不同，它用真实
`ReactionEngine` + `StubHost` 直接跑反应 id，断言四件事：

- `reaction.id()` 命中预期反应（不是被同窗口的其它反应抢走）；
- 产物质量落在预期区间（克数）；
- 整个积分过程温度 `double` 始终有限；
- 全流程质量漂移 **≤5 %**。

容器按**密封**处理（`setSealed(true)`），避免气态产物在断言前逸出；气态批料按体积扩容，
容器容量从 5000 mL 起、按批料增大到**最大 196000 mL**，密闭容器不会因体积不足截断反应。

| # | 类型 | 数据反应（id） | 断言要点 |
| --- | --- | --- | --- |
| 1 | 酯化 | `esterification` | 产物 `ethyl_acetate` **55.6 g**（阈值 45）、可逆正速率、T 有限 |
| 2 | 酯的酸水解（酯化逆反应） | `esterification`（只允许该 id） | 乙酸乙酯 88.1 + 水 180 + 硫酸 5、90 °C，终态 `ethanol` **37.0 g**（阈值 30）；`K(353.15 K)=2.92` |
| 3 | 皂化 | `saponification` | 产物 `sodium_acetate` **82.0 g**、T 有限 |
| 4 | 苯硝化 | `benzene_nitration` | 产物 `nitrobenzene` **122.9 g**、T 有限 |
| 5 | 苯磺化 | `benzene_sulfonation` | 产物 `benzenesulfonic_acid` **158.0 g**、T 有限 |
| 6 | 傅克酰化 | `friedel_crafts_acylation` | 产物 `acetophenone` **14.4 g**、催化剂批料、T 有限 |
| 7 | 苯卤代 | `benzene_chlorination` | 产物 `chlorobenzene` **1.1 g**、气体批料扩容、T 有限 |
| 8 | 甲烷自由基氯代 | `methane_chlorination` | 产物 `chloromethane` **50.5 g**、密封气体批料、T 有限 |
| 9 | 乙醇氧化 | `ethanol_oxidation_to_aldehyde` | 产物 `acetaldehyde` **16.0 g**、T 有限 |
| 10 | 硝基苯还原 | `nitrobenzene_reduction` | 产物 `aniline` **93.1 g**、T 有限 |
| 11 | 乙醇脱水 | `ethanol_dehydration` | 产物 `ethene` **21.0 g**、气态批料扩容、T 有限 |
| 12 | Claisen 缩合 | `claisen_condensation` | 产物 `ethyl_acetoacetate` **130.1 g**、碱催化批料、T 有限 |
| 13 | 乙烯聚合 | `polyethylene` | 产物 `polyethylene` **28.1 g**、高温 `requires_heat`、T 有限 |
| 14 | 肽键缩合 | `peptide_bond` | 产物 `glycylglycine` **132.1 g**、缩合水、T 有限 |

当前实测：**14/14 通过**（112 项检查，全绿；属于 `SELFTEST: OK (1348 checks + 29 walkthroughs)`）。
酯化反向用例在**过量水 180 g、90 °C**下终态 `ethanol` **37.0 g**（阈值 30）PASS；
`K(353.15 K)=2.92`，与数据里的 `keq` 一致（修复前的逆反应前因子没有 298.15 K 锚定，
`K(353.15)` 曾偏到 21.96）。数据里已没有独立的酸水解条目：P2 把它删除，酸水解就是
可逆 `esterification` 的逆反应；`ReactionRegistry` 把可逆反应的 `outputs` 也作为候选键，
所以只倒乙酸乙酯 + 水 + 酸也能启动。

## 7.13 P2 新增测试与数据校准

### `LegacyRemovalTest`（legacy 删除守卫）

- 数据集中 **136 条反应 = 129 条 ODE 化学 + 7 条单元操作**（P3.6 后；P2 时为 123/116）；单通道 129/129 条
  `solver=ODE`，13 条多通道反应按 28 个通道逐通道校验 `solver=ODE`；
- 129 条单通道反应逐条装进容器跑 100 tick、28 个通道逐通道冒烟：有限、非负、质量漂移 ≤5 %；
- 单元操作在自己的 `duration_ticks` 节拍前不触发、到点触发一次（接收瓶 0 → 20.00 g）；
- 注册表拒绝缺少 `solver=ode` 或显式 `solver=legacy` 的化学条目（日志 `Rejecting reaction …`）；
- 旧存档的 legacy 引擎 NBT 被忽略并重置（`active=null, phase=''`），新存档不再写 legacy 状态机。

### `RedstoneControlTest`（真实 `ServerLevel`）

- 机器/泵/温度计/滴加的 C2S/S2C 报文往返、越界 clamp、NaN 忽略、无漏斗时拒绝；
- 泵 ANALOG 信号 8 → 640 RPM；夹套流量按**有效 RPM**：160 RPM → 1.067 L/s、300/640 RPM → 2.0 L/s 饱和；
- LINEAR 温度计 210 °C → 8、400 °C → 15、20 °C → 0；SWITCH 锁存 `64.0→0, 65.1→0, 65.3→15, 64.9→15, 64.7→0`；
- 滴加 REDSTONE 信号 15 = 最大 12.50 mL/tick、0 = 停止，MANUAL 忽略信号；
- 5 L 烧瓶 + 3 L 水 + 400 W 加热套（SWITCH）+ 65 °C/0.5 °C 温度计 + 比较器/红石粉闭环跑 3600 tick：
  加热功率 0↔400 W 切换、温度计锁存来回 3 次，最后 60 s 每 tick **64.959–65.252 °C**
  （最差偏差 **0.252 °C**，区间跨度 0.293 K 非死值），从 64.9 °C 起可拉到 65.0 °C。

### 内核物理 JUnit（`KernelPhysicsTest` / `ImplicitSolverTest`）

- 催化剂：一阶失活半衰期 0.5±1e-3、速率随活性线性（1/2、1/4）、298.15 K 锚定
  （k0=1e-6、Ea=80 → 353.15 K 时 1.523e-4 /s、半衰期 75.84 min；k0=1e-5 → 7.58 min）；
- 压力：Δν=-2 转化率 0.50/0.70/0.83、Δν=+1 0.30/0.22/0.16（0/100/300 kPa）；气相活度
  `P=495.79 kPa` 时速率与手算一致；`K_a = K_c(24.47)^{Δν}` 换算后平衡转化率 0.5；
- 刚性：极端放热 + 1e5/s 的候选步质量守恒 1e-9、非负、T ≤1500 K；
- 可逆产物侧：只给酯 + 水 + 酸能生成乙醇（16.96 g，K_c(353 K)=2.93）；pseudo 空产物反应能推进；
- 隐式：BDF1 刚性衰变一步收敛、解析解 1 % 内、强放热有限、RK4 需子步而隐式可整步、50 s 大步可接受。

### 数据迁移与校准报告

- [P2 数据迁移报告](p2/migration-report.md)：123/116/7 统计、17 类关键词表（Ea/ΔH）、
  105 条 `--recompute`、逐条旧 duration → 新 k0、34 个催化剂显式参数、47 条人工复核、单元操作清单；
- [P2 催化剂校准](p2/catalyst-tuning.md)：34 个催化剂条目中 14 条按温度分档（高温 8 + 中温 6），
  723 K 参考 kd≈1.146e-4 /s、半衰期≈100.8 min，最坏点（乙苯脱氢 700 °C）半衰期 42.89 min > 30 min。

## 7.14 P3.3/P3.4 流程与产线测试

P3 的纯 Java 部分已计入 §7.3 的 600 项 JUnit（P3.4 为 241：core 195：species 29、thermo 56、stream 19、flowsheet 32、
unitop 56、Units 3；再加 `SubstanceIngredientTest` 6 与 `ContinuousRatesApiTest` 2；P3.5 新增 229）。
游戏内适配由无头自测覆盖，P3.4 三套合计 **48 + 45 + 74 = 167 项检查**（P3.5 后分别是 61/45/86），
P3.5 新增 **P35DevicesSelfTest 141 + DistillationDeviceSelfTest 128 = 269 项**；
它们都是 1348 项 SELFTEST 的一部分；完整产线读数与限制见 [11](11-p3-flowsheet.md)。

### `FlowsheetSelfTest`（P3.3-MC，61 项；1.35 为 48）

> 1.36 的检查计数随 flowsheet/设备覆盖扩展为 61，下面的场景与断言不变。

- 世界图（2 容器 + 1 泵 + 1 管道）编译成 4 设备/3 边，`CONVERGED`；
- commit 模式接管输运：容器 A→B 质量守恒，泵/管道 Holdup 排空，旧网络 `flow` pass 暂停；
- 60 RPM 设计流量 200 mL/s、300 RPM 1000 mL/s（head 覆盖 200899 Pa 设计压降），
  10 RPM 扬程不足时**降流量**而不是静默停流；
- 固定步：10 tick 前步数不变，到点恰好 1 步、模拟时间 +0.5 s；
- 参数变化立即重解、空闲休眠、拓扑错误返回 `INVALID_TOPOLOGY` 诊断；
- 保存重进后 Holdup/拓扑恢复；forceload 模拟区块卸载 → `PAUSED_UNLOADED` 保留 Holdup、
  不强制加载，恢复后 `topologyRestored` 并继续求解。

### `ContinuousUnitSelfTest`（P3.4-B，45 项）

- CSTR：X=0.3368（手算 CSTR 设计式 0.3440，差 0.0072），低于批次平衡 0.6312，80.00 °C，
  持留 250.7 g 乙酸乙酯，质量平衡 6572.49 → 6572.24 g；
- 闪蒸：50/50 乙醇-水，z=0.500，β=0.832，y=0.534 vs x=0.332，物料平衡差 0.002 g，
  单相时 `FLASH_SINGLE_PHASE` 且可恢复；
- 换热器：热出 75.68 °C、冷出 25.73 °C，热侧 Q=11975 W vs UA/LMTD 11974 W，无诊断；
- 加热器：温升 5.98 K vs 预期 5.98 K，出口 25.98 °C；
- 设备破坏/重放/保存重进、固定步确定性（delta=0）、ProcessScreen update tag 往返后
  metrics/diagnostics/参数标签仍非空，瞬时面板不写磁盘。

### `ProductionLineSelfTest`（P3.4-C/C2，86 项；1.35 为 74）

> 1.36 的检查计数随通用指标/泵流源回归扩展为 86，主回收线读数不变。

- 6 条线并行（主回收、回收关闭、重复、等摩尔、72 °C、短停留），8 设备 + 两级闪蒸 + 回流/废液对照；
- 主回收线：Xsp=0.7069、Xov=0.4076、Y=8.03 mol%（246.8 g）、S=1.0003、P=**92.76 wt%**，
  产品 266.02 g；闪蒸 1 气相 89.08 wt%、闪蒸 2 气相 93.08 wt%、回流液 84.22 wt%；
- 回收对照：ON 线内可回收酯 2289.8 g；OFF 废液 5853.6 g（含酯 1547.6 g、乙醇 203.2 g），
  线内可回收酯 1214.4 g；
- 非催化剂 C/H/O/S 元素守恒、质量平衡、催化剂失活有界汇（H₂SO₄ 497.35→493.30 g）；
- 固定步确定性（delta=0）、保存重进（CSTR 持留/温度、产品罐）、单相闪蒸诊断可恢复；
- 参数响应：72 °C/短停留/等摩尔进料的 Xsp 与纯度单调下降（方向与物理一致）。

### GUI 产线验收（P3.4-C/C3/E）

真实客户端证据在 `tools/gui_test/evidence/line/`（主运行 79 张截图）与
`tools/gui_test/evidence/line/reverify/`（27 张截图）；操作/读数/未验证项见
[P3 GUI 测试计划 §13/§14](p3/gui-test-plan.md)。要点：8 设备/8 边 `CONVERGED`、CSTR 温度/泵 RPM/
闪蒸压力/HX UA 经 GUI 修改并 `/data get` 确认、commit 后产品罐增重、保存重进后 Holdup/参数恢复；
P3.4-E 复测 ProcessScreen metrics/diagnostics、参数当前值与泵 20 RPM 显示三项修复。
GUI 世界是单级闪蒸（86.19 wt%），**不是** 92.76 wt% 的两级自动化口径。

## 7.15 P3.5 热力学 / PFR / 精馏 / 分离测试

### 纯 Java JUnit（P3.5 新增 229）

| 套件 | 项数 | 覆盖要点 |
| --- | ---: | --- |
| `core.thermo` tier-2 | 46 | 二元数据加载/双向/能量形式换算/拒绝坏数据；NRTL 二元 vs 多元、方向、γ、温度、缺 pair/越界；γ-φ 泡/露/闪蒸/共沸/物料衡算/缺参失败/ideal fallback；独立验证误差；SolverSelector 选择/override/BDF2 拒绝/刚性 RK4 vs BDF1 |
| `pfr` | 45 | 一阶解析 PFR 对比、5/10/20/50/100 段收敛（1/N 首阶）、串联 CSTR 极限、参数化速率、等温/绝热/定热负荷、质量/能量守恒、确定性、PT/段数诊断 |
| `distillation` | 36 | 合成 α=2.5 复现规格附录 B（x_D=0.810119、x_B=0.025320）、标准案例、D 扫描确定性、R 单变量、CMO 恒等式、能量闭合、失败诊断、性能微基准 |
| `separation` | 92 | 萃取守恒/萃取率随溶剂比与温度/缺溶剂；结晶产率随冷却/母液/能量/dt 归一化/不可行；干燥水分、能量、缺数据；溶解度/LLE 数据加载 |
| `apparatus.flowsheet.MetricSpecTest` | 10 | 四指标由任意 reaction/产物通用推导，不依赖乙酸乙酯 |

`core.thermo` 合计 **102**；`core.unitop` 合计 **229**（P3.4 56 + P3.5 173）。

### `P35DevicesSelfTest`（PFR/萃取/结晶/干燥，141 项）

- PFR（4 节点/4 设备）：compile `CONVERGED`，停留 **3.998289 s**、段数 20、80.00 °C，持留相酯 **140.9 g**、
  产品罐酯 **486.5 g**，进/出质量流 187.87/187.86 g/s，整线 3567.92→3567.83 g；保存重进持留 751.13 g/80.00 °C；
  段数参数 20→25 生效；空设备报 `PFR_NO_HOLDUP`，面板显示 error，预充后恢复。
- 萃取（7 节点/7 设备）：萃取率 **X=0.6417**，extract 676.5 g / raffinate 658.2 g，物料闭合 0.000000 g/s，
  5000→5000 g；240 步等速/差速泵长跑 drift **0.00 g**（差速：feed 569.0、solvent 2639.8、extract 1400.3、
  raffinate 390.9 g）；缺溶剂 `SEP_EXTRACTOR_NO_SOLVENT`，补溶剂恢复。
- 结晶（5 节点/5 设备）：KNO₃/水路线，固体 **96.9 g/s**、生成 290.7 g，物料闭合 0，
  能量账 **−73175.66 W**、残差 0.0000 W，1900→1900 g；缺溶解度 `SEP_CRYSTALLIZER_NOT_AVAILABLE`。
- 干燥（4 节点/4 设备）：蒸发 **148.2 g**、产品 **65.6 g NaCl**，含水率 **0.88328→0.19429**，
  湿 218.71 = 干 70.49 + 汽 148.22 g，能量 360000/360000 J；世界恰好失去排空蒸汽 148.2 g；
  非法压力 `INVALID_PARAMETER`。
- 四台设备都验证：OBSERVE 不写世界、commit 输运、保存重进、面板 update tag（15–24 行 metrics）、
  `PAUSED_UNLOADED`、诊断显示与恢复。

### `DistillationDeviceSelfTest`（精馏塔设备，128 项）

- 标准案例（5 节点/5 设备，feed/distillate/bottoms + 内部 reflux 端口）：现场进料泡点 **81.722 °C**；
  F=1.418725、D=0.218484、B=1.200241 mol/s（D/F **0.15400**），xD **0.75935**、xB **0.21638**，
  Qc **−25.7533 kW**、Qr **26.2250 kW**，物料残差 0、能量残差 **1.64 %**；馏出液罐 17.18 g、釜液罐 57.83 g；
  整线 4057.40→4057.40 g；world 与 core 的 xD/xB/D/B/Qc/Qr/stage-1 逐项一致。
- R 灵敏度：R=1.5/2.0/3.0 → xD 0.74659/0.75935/0.77429、xB 0.21871/0.21638/0.21366（单调），
  迭代 39/49/65 均 ≤300；热启动允许 world 迭代数更少，检查改为收敛状态+残差+结果一致（不再要求迭代次数相等）。
- 诊断/恢复：`DIST_UNSUPPORTED_MODE`（cmo=false、部分冷凝、非平衡再沸器）、`DIST_INVALID_INPUT`
  （全凝器温度高于露点、D≥F）、`DIST_VLE_UNAVAILABLE`（缺 water/NRTL pair）；停泵 idle、恢复后重新分离。
- 保存/卸载：塔持留 3000.00 g、温度 82.87 °C、settings/掉落实体/视镜液位（2）恢复；`PAUSED_UNLOADED` 后恢复。
- 面板标签：Stages/Feed stage/Reflux ratio/Distillate D/Condenser 当前值，标题本地化，active/facing blockstate。

### GUI / 专用服务器（§17）

- 真实客户端 `tools/gui_test/evidence/p35/`：5 设备、**51 张有效截图** + `run.json` + `latest.log`；
  PFR 产品 2816.63 g、extractor extract 9086.79 g、crystallizer 固体 729.04 g、dryer 300 g NaCl+21.95 g 水、
  distillation 馏出液 171.51 g（88.9 wt%），保存重进恢复。
- 专用服务器 `run-p35-server-test.ps1`：6 网络/33 设备/28 边全 `CONVERGED`，120 s commit，
  **44 项检查 / 0 FAIL**；extractor drift 0.0000 g、PFR +0.0122 g、distillation 0；保存重启恢复、SLP 2/2；
  10 级精馏固定步 P95 **0.448 ms**。

## 7.16 1.36.0 自动化验证

`tools/verify.ps1 -SkipClient`（本次发布跑）：

- `AUDIT: OK`（182 substances / 123 reactions / 0 problems / 0 warnings）
- `JAR: OK`（1286 entries，99 apparatus，60 placeable，0 problems）
- `BUILD: OK` → `build/libs/chemical-1.36.0.jar` 同时复制到 `release/`
- `SELFTEST: OK (1116 checks + 29 walkthroughs)`，0 FAIL
- 套件分布：chemistry 207、container 133、network 101、redstone 54、organic 112、thermal 14、
  integration 20、flowsheet 61、continuous 45、P3.5 devices 141、distillation device 128、
  production line 86、legacy 13、perf 1
- `./gradlew test`：**470/470，59 个套件**（1.35 的 241 + P3.5 229：thermo 46、PFR 45、精馏 36、
  分离 92、`MetricSpecTest` 10）
- 客户端完整跑（`-ClientSeconds 85`，历史运行）：`CLIENT: OK (main menu, 19 render checks)`；
  P3.5 新增设备/面板未纳入 `ClientRenderSelfTest`，本次发布未重跑客户端
- 性能：10 级精馏固定步 P95 **0.448 ms**（目标 ≤2 ms）、20 反应器 **20.91 µs/tick/reactor**、
  6 网络固定步 P95 5.945 ms；详细数据见 [performance-baseline](p3/performance-baseline.md)

P3.5 新增与替换覆盖：tier-2 热力学（§7.15）、PFR/精馏/分离（§7.15）、五设备 ServerLevel/GUI（§7.15 + §17）、
提取器质量守恒与结晶 dt 回归；P2/P3.4 的 legacy/红石/热工况/有机反应/flowsheet/产线覆盖保持。

## 7.17 P3.6 结构沙盒 / 通道 / 路线测试

### 纯 Java JUnit（P3.6 新增 130 项，合计 600/73 套件）

- `core.sandbox` **67**：`MolecularGraphTest` 18（公式/质量/Hill、显式-隐式氢等价、规范键换序/共振等价、
  同分异构区分、同位素/电荷、价态接受/拒绝、守恒）、`FunctionalGroupMatcherTest` 11（JSON/代码模式、
  苯/甲苯/苯酚匹配、确定性、缓存/LRU、错误 JSON）、`ReactionTemplateTest` 9（模板字段/builder 拒绝路径）、
  `MolecularGraphTransformationTest` 20（跨底物 1/3/3、对称去重、未登记无物性、加氢/脱水、价态/守恒拒绝、
  原始下标、`applyAt` 条件）、`SpeciesStructureIndexTest` 4；`ReactionTemplateDataTest` 5（真实 25 结构，
  芳香氯代/硝化/醇脱水/烯烃加氢与登记映射）。
- `OrganicStructureDataTest` **6**：25 结构-分子式一致、规范键稳定、同分异构不同键、官能团标签。
- `ReactionChannelTest` **12** + `P36MultiChannelDataTest` **9**：通道解析/校验、条件筛选、多通道 ODE 分布、
  可逆通道、逐通道守恒、13 反应/28 通道真实数据、provenance、路线可达性、4 个引擎条件用例与负向拒绝。
- `RouteBrowserTest` 10 + `RouteBrowserAlgorithmTest` 8 + `RouteCommandTest` 5 + `RouteConditionFormatTest` 7
  = **30**：10 个真实目标各 ≥2 条路线、共享步骤/环/上限/条件/可逆/依赖排序确定性、真实 Brigadier 控制台源
  （无玩家/无 ServerLevel）、无上限条件格式化。
- `VesselChannelsCommandTest` **6**：`/chemical vessel channels` 玩家/控制台/坐标/空状态格式化。

### ServerLevel 自测

- `P36ChannelSelfTest` **70**（接入 `ContainerSelfTest`，真实 `ServerLevel`）：多通道选择性（乙炔 60/150 °C
  产物翻转、甲苯邻/对 1.52、乙醇醛/酸、葡萄糖 pH）、温度窗口边界、乙醛中间体链、银催化剂硫中毒 +
  氢再生、通道表 update tag（≤6/100 tick）、保存重进指标重建、旧单通道回退。读数见
  [P3.6 报告 §6](p3/p3.6-report.md)。
- `WorldgenResourceSelfTest` **160**（P3.7-1，随 1.37.0 交付）：资源方块/掉落/世界生成/预处理配方
  与采集链元素守恒；见 [p3.7-worldgen](p3/p3.7-worldgen.md)。

### GUI / 专用服务器

- 真实客户端 `tools/gui_test/evidence/p36/`：**18 张有效截图** + `run.json` + `latest.log`；
  ReactorScreen 基础/高级/重进、GuideScreen→RouteScreen、`/chemical routes` 聊天输出、保存重进。
- 专用服务器 `run-p36-server-test.ps1`：**10 项检查 / 0 FAIL**，`/chemical routes ethyl_acetate 4` 返回
  12 条路线、nitrotoluene 无路线提示、容器产物 2.8527 g、SLP 2/2；通道表是 GUI update tag，
  RCON 侧以 `/chemical vessel channels` 与容器 NBT 为准。记录见 [gui-test-plan §18](p3/gui-test-plan.md)。

## 7.18 1.37.0 自动化验证

`tools/verify.ps1 -SkipClient`（1.37.0 发布跑）：

- `AUDIT: OK`（182 substances / 136 reactions / 13 channel reactions / 28 channels / 0 problems / 0 warnings）
- `JAR: OK`（1472 entries，99 apparatus，60 placeable，0 problems）
- `BUILD: OK` → `build/libs/chemical-1.37.0.jar` 同时复制到 `release/`
- `SELFTEST: OK (1348 checks + 29 walkthroughs)`，0 FAIL
- 套件分布：chemistry 207、container 133、network 101、redstone 54、organic 112、thermal 14、
  integration 20、flowsheet 61、continuous 45、P3.5 devices 141、distillation device 128、
  **P3.6 channel 70**、production line 86、legacy 14、**P3.7 worldgen 160**、perf 1（合计 1348）
- `./gradlew test`：**600/600，73 个套件**（P3.6 新增 130：sandbox 67、结构 6、通道/多通道 21、路线 30、
  vessel channels 6；1.36 基线 470 不回归）
- 客户端完整跑：`CLIENT: OK (main menu, 21 render checks)`，含 RouteScreen 构建与无上限条件格式化
- 性能：沿用 P2/P3.5 实测（10 级精馏 P95 0.448 ms、20 反应器 20.91 µs/tick/reactor）；P3.6 未新增热路径
  基准，通道编译只增加网络列，不改变 RK4/自适应路径

> 注意：`python tools/migrate_legacy_ode.py --check` 是 P2 迁移守卫，仍期待 123 反应/116 顶层 ODE；
> P3.6 的 13 条通道反应把 kinetics 放在通道内，因此该命令现在报 15 个问题（计数 + 缺顶层 kinetics）。
> 这不是 1.37.0 的数据错误：`audit_data.py` 与 `P36MultiChannelDataTest`/`ReactionChannelTest` 覆盖通道
> schema；脚本改为通道感知前它不是当前发布门禁。

P3.6 新增与替换覆盖：结构沙盒（§7.17）、通道/多通道数据（§7.17）、路线/命令/JEI/UI（§7.17 + §18）、
`vessel channels` 与无上限格式化；P2/P3.4/P3.5 的 legacy/红石/热工况/有机反应/flowsheet/产线/tier-2/
PFR/精馏/分离覆盖保持。

## 7.19 1.40.0 自动化验证（P3.7–P3.9）

### 7.19.1 早期 worktree 基线（1979）

在独立 worktree（`F:\mod\Chemical\.agents\worktrees\p39-docs-verify`，HEAD `852fc29`，只把
`mod_version` 改为 1.40.0，并补齐主树 HEAD 未跟踪的 3 个资源文件：`data/minecraft/tags/blocks/
mineable/{pickaxe,shovel}.json` 与 `data/chemical/loot_tables/blocks/polymer_insulation_block.json`；
无 GUI 进程竞争）上跑：

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools\verify.ps1 -SkipClient
```

结果：

| 项 | 结果 |
| --- | --- |
| `AUDIT` | OK：182 substances / 136 reactions / 13 channel reactions / 28 channels / polymers=2 / 0 problems / 0 warnings |
| `JAR` | OK：1647 entries / 99 apparatus / 60 placeable / 0 problems / 0 warnings |
| `BUILD` | OK → `build/libs/chemical-1.40.0.jar`，复制到 `release/chemical-1.40.0.jar` |
| `SELFTEST` | **PASS=1979 FAIL=0 walkthroughs=29/0 suites_completed=1** |
| JUnit | **89 suites / 747 tests / 0 failed**（`build/test-results/test/TEST-*.xml`） |
| 客户端 | **22 render checks**（P3.9 GUI 跑；P3.8 新增 stream table/overlay 一项） |

该 1979 是 **P3.9-9 capacity-full 修复之前**的基线；随后 P3.5 use case 增加 33 项（2012），
p35 收尾再增加 19 项，主树最终为 **2031**（§7.19.2）。

### 7.19.2 主树最终 verify（2031 / 779 / 22）

在 soak 结束、GUI/soak 进程清理后，于主树跑 `tools\verify.ps1 -ClientSeconds 85`：

| 项 | 结果 |
| --- | --- |
| `AUDIT` | OK：182/136/13/28/polymers=2，0 problems / 0 warnings |
| `JAR` | OK：**1649 entries** / 99 apparatus / 60 placeable，0 problems / 0 warnings |
| `BUILD` | OK → `build/libs/chemical-1.40.0.jar`，刷新 `release/chemical-1.40.0.jar`（**2,414,074 B / `EE2FA3FB...`**） |
| `SELFTEST` | **PASS=2031 FAIL=0 walkthroughs=29/0** |
| JUnit | **94 suites / 779 tests / 0 failed** |
| 客户端 | **CLIENT: OK（主菜单 + 22 render checks）** |

数字演进：worktree 1979 → 中间 2012（+33 P3.5 capacity-full）→ 2031（p35 +19）→ 最终仍 **2031**；
JUnit 748（89 套件）→ **779（94 套件）**，新增 content reload（`ContentReloadTest`/
`ContentReloadCommandTest`）、`TrendPacketBoundsTest`、`ReactorChannelLineTest` 与 blockentity
回归共 5 套件/31 用例。**2031/779/22 是最终发布口径**。

新增检查（相对 1.37.0 的 1348，2031 = 1348 + 626 + 33 + 19 + 5）：

| 套件 | 检查数 |
| --- | --- |
| `PolymerProductSelfTest`（P3.7-2） | **221** |
| `SurvivalEconomySelfTest`（P3.7-3，三链） | **303**（chain A/B/C = true） |
| `ControllerSelfTest`（P3.8-1） | **61**（闭环 40.193 °C / 末 60 s ±0.193 °C；趋势 201 样本/回放 208） |
| `SaveMigrationSelfTest`（P3.9-1，合成旧 tag + 真实磁盘） | **41 `[PASS]`**（save/load/卸载/重进/幂等） |
| `P35DevicesSelfTest` 新增 capacity-full 等 | **33** |
| p35 收尾新增检查 | **19** |
| 其它（P3.8-2 balance snapshot 等） | 5 |

新增 JUnit（相对 660 基线 **+119**）：既有 save 29/content 47/API 11/p35 1，加 task-96 的
content reload 与回归 31（5 套件）。

### 7.19.3 10 min heap/GC/NIC 与内容包热注入（task-96 补测）

2 h soak 未采集堆/GC/包量，用独立 10 min 6/33 committed side run（world `p39_soak10`，
605.5 s watch / 20 samples）补齐：

| 项 | 结果 |
| --- | --- |
| CONVERGED | **6/6 每个样本**（20/20），solute=acetic_acid |
| TPS / tick | TPS **20.000**；MSPT mean **0.849 ms**，max **1.568 ms** |
| heap used（steady） | avg **927.57 MB**，min **427.97 MB**，max **1472.02 MB**，last 759.97 MB |
| young GC | **52→59（+7）**，YGCT +0.020 s；**FGC 0**；GCT +0.030 s |
| NIC | 累计 17,767,144 rx / 10,335,962 tx；样本增量 **+24,172 rx / +16,928 tx**（622 s 窗口） |
| CPU | avg **3.37 %**，max **9.68 %** |
| 质量 | extract 19.0→2091.8 g（10 min 未达 4000 g 门槛，2 h 为 25,312 g）；extractor rig drift 0；旧 line 非催化 **-0.153 g**、催化剂 -25.394 g |

10 min 的 `extract tank crosses 4000 g` 是 **10 min 时长导致的预期 FAIL**，不是 2 h 通过项；
其余检查全 PASS。内容包游戏内热注入用 `/chemical content reload` 在同一专用服务器进程完成：
1 pack/4 substances/2 reactions/2 groups/1 template/1 route、无重启；坏包被拒绝且旧内容保留，
**10 checks / 0 failed**。证据 `tools/gui_test/evidence/p76/p39-10min-6net/`
（`jvm-gc-nic-summary.json`、`content-reload-results.json` 等）。

性能：2 h soak 实测 TPS 20.000 / MSPT 0.652 ms；10 min 提供 heap/GC/NIC；
10 级精馏 P95 **0.448 ms**、20 反应器 **20.91 µs/tick/reactor**、20 网络/100 节点 **230.07 µs**
仍是 P3.5/task-47 基线；趋势同步耗时/逐消息包归因未测。

未验证（如实）：P3.7 GUI 回收 fuel（盐链已 PASS；`/give` 可给出 fuel，但普通结果槽点击仍未取入，
见 recipe-diagnosis/task-99）、双在线区块卸载/恢复（方块级同步 task-98 已 PASS）、2 h 本身的
GC 窗口、趋势同步耗时、1.38/1.39 独立发行。双客户端已做真实窗口 2/8→1/8→2/8
（`p39/dual/02`–`04`）与 block-sync `01`–`06`；2 h/10 min 细节见
[p3.9-final §3](p3/p3.9-final.md)。

## 7.20 1.46.0 验证数字（P4.0–P4.4，发布候选）

- 数据审计：**208 substances / 137 reactions / 13 channel reactions / 28 channels / polymers=2 /
  0 problems / 0 warnings**；离子审计 **24 substances / 24 descriptors / 0 problems**。
- `SELFTEST`：**2091 checks + 29 walkthroughs, 0 FAIL**。
- `./gradlew test`：**895/895，119 个套件，0 failed**（相对 1.40.0 的 779/94 套件新增 116 项/25 套件）。
- 真实客户端：P4.2 五个流程设备逐台打开并调整参数（压缩机/吸收塔/气体分离/焙烧炉/电解槽）。
- 专用服务器：P4.3 记录 H⁺+OH⁻、皂化、盐水电解、B2b 石灰碳化、B3b SO₂ 氧化的单步证据
  （不是完整 10 步链）。

P4 新增覆盖：

- **P4.0** `chemistry.ionic` + `core.electrolyte`：离子描述符、Davies 活度、电解质溶液、酸碱 pH、
  `IonicRegistry`、ionic JSON schema 与 ionic audit。
- **P4.1** `core.reaction.sandbox`：12 类无机模型、20 条沙盒模板、模板匹配与部分投料、
  `SandboxReactionNetwork`/`MassActionKinetics`/`SandboxRuntime`，以及 `ReactionEngine` 内 per-vessel
  opt-in 与无模板回退。
- **P4.2** 五设备：压缩机/吸收塔/气体分离/焙烧炉/电解槽的 core 模型、`ProcessUnits` 适配、方块、
  `ProcessScreen` 与 ServerLevel 自测。
- **P4.3** 数据链：皂化、氯碱、石灰、硫酸沙盒数据与专用服务器单步读数。
- **P4.4** ContentPack v3：`ContentPackV3Test` 22 项、`ContentPackRuntimeTest` 7 项、
  `IonicRegistryPublishTest` 5 项，覆盖 v1/v2/v3 兼容、五类新 kind 校验、原子拒绝与 overlay 发布。

**验收状态（如实）**：JUnit、SELFTEST、数据/离子审计、五设备真实 GUI 与双真实
客户端均通过（2/8 → 1/8 → 2/8，双端 `flowsheet report` 逐字一致）；P4 的 2 h soak
仍是 ABORTED / INCOMPLETE，**未标 `RELEASE_VERIFIED`**；B2/B3 服务器证据是单步
`sandboxat`，不是完整产线；ContentPack v3 的 `ionic_reactions`/`equilibria` 只校验、
未被运行时消费。详见 [release-1.46.0](p4/release-1.46.0.md)。
