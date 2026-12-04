# 07 测试与性能

[文档库首页](README.md) · 上一章：[06 玩法与仪器](06-gameplay-and-instruments.md) · 下一章：[08 扩展指南](08-extending.md)

> 适用版本：`chemical-1.34.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-04

## 7.1 测试分层

| 层 | 命令 | 覆盖 | 当前 |
| --- | --- | --- | --- |
| JUnit（纯 Java） | `./gradlew test` | 内核数学、自适应、注入、守恒、性能/分配、催化剂/压力/可逆、隐式刚性 | **38/38** |
| 数据审计 | `python tools/audit_data.py` | JSON、引用、原子守恒、op、ODE 必填字段 | 182 substances / 123 reactions / 0 problems / 0 warnings |
| 构建 + JAR 审计 | `./gradlew build` + `python tools/jar_audit.py` | 编译、jar 条目、资源/注册 | 通过（1.34.0：934 entries / 99 apparatus / 60 placeable） |
| 无头服务端自测 | `tools/verify.ps1 -SkipClient` | **SELFTEST: OK (655 checks + 29 walkthroughs)** | 全过 |
| 客户端冒烟 | `tools/verify.ps1 -ClientSeconds 85` | 主菜单 + 19 项渲染 | 全过 |
| 游戏内验收 | [§7.5](#75-进游戏验收清单) | 仪器/面板/反应曲线/红石闭环 | 人工 + 脚本辅助 |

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

## 7.3 内核 JUnit 明细（38 项）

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

## 7.4 性能预算与实测

| 场景 | 预算 | 实测（1.34.0） |
| --- | --- | --- |
| RK4 单步 | <5 µs | **0.58 µs**（0.01 B/step） |
| 单网络 tick | <2 ms | avg **1.32 µs** / worst 19 µs |
| 20 网络 / 100 节点 | <2 ms | avg **60.68 µs** / worst 992 µs |
| 20 反应器 × 100 tick | <2 ms/tick/reactor | **21.79 µs**/tick/reactor |
| 空闲容器 tick | — | 3.5 µs/tick（20,000 tick 70.2 ms） |

保持性能的机制：网络脏重建/重叠合并/休眠、节点存在性 20 tick 巡检、20 tick 签名同步（容器 revision 比较，不序列化 NBT）、反应物质候选索引（不再扫描全部 123 条）、ODE 内核按内容集合缓存、按 tick 缓存邻接方块/机器/夹套查询、流量 pass 复用 id 列表、容器方块渲染按 revision 缓存填充/颜色/状态与搅拌转速快照。P2 新增的催化剂浓度/失活与气相活度都是预分配数组上的乘加，没有热路径分配；无气相物种的网络跳过压力 pass。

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

## 7.6 回归策略

- 每次改动跑完整 `verify.ps1`；旧检查不得删除，只能新增或按实测校准阈值并记录理由。
- 数据/内核变更要同时跑：JUnit（38）、`audit_data.py`、`migrate_legacy_ode.py --check`、655 项自测；
  曾依赖 legacy 行为的测试已在 P2 迁移，改动数据 schema 时同步 [05](05-content-schema.md)。
- 性能回退 >20% 需要定位：网络重建、ODE 网络规模（催化剂/气相物种数）、同步包量、渲染。
  1.34.0 的 20 反应器数字比 1.33.0 高（21.79 vs 10.89 µs/tick/reactor，含催化剂/压力路径），仍在 2 ms 预算内。

## 7.7 可观察诊断

- 面板：`phase`（ode/operating/idle）、dT/dt、主/副速率、mol、漏斗/冷却、温度计开关状态、控温配置。
- 命令：`/chemical debug reactor|network|panel|pour`（`/chemistry` 等价），`dump`；服务端日志中 `[PASS]/[FAIL]/[PERF]`。
- 内核统计：`rejectedSteps/minStepHits/nanGuards/lastH`（调试/异常时）。
- 压力：`Derivatives.pressureTotalKpa()` 可在调试中读出当前总压（含 boost）。

## 7.8 1.34.0 自动化验证

`tools/verify.ps1 -SkipClient`（本次发布跑）：

- `AUDIT: OK`（182 substances / 123 reactions / 0 problems / 0 warnings）
- `JAR: OK`（`chemical-1.34.0.jar` 934 entries，99 apparatus，60 placeable，0 problems）
- `BUILD: OK` → `chemical-1.34.0.jar` 同时复制到 `release/`
- `SELFTEST: OK (655 checks + 29 walkthroughs)`，0 FAIL
- 客户端完整跑（`-ClientSeconds 85`）：`CLIENT: OK (main menu, 19 render checks)`（含新增机器/泵/反应釜控件与手册界面）
- 性能实测见 §7.4

P2 新增/替换覆盖：legacy 删除守卫（§7.13）、红石控制（§7.13）、催化剂寿命与压力平衡（§7.13）、
热工况/可逆平衡场景（§7.11）、有机反应类型（§7.12）、迁移报告与催化剂校准。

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
它们的数值与 [10 实验剧本](10-thermal-demo.md) 一一对应，属于 `SELFTEST: OK (655 checks + 29 walkthroughs)`
中的场景检查。下面的实测数字来自 1.34.0 的最终全绿跑，断言已按实测校准。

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

当前实测：**14/14 通过**（112 项检查，全绿 `SELFTEST: OK (655 checks + 29 walkthroughs)`）。
酯化反向用例在**过量水 180 g、90 °C**下终态 `ethanol` **37.0 g**（阈值 30）PASS；
`K(353.15 K)=2.92`，与数据里的 `keq` 一致（修复前的逆反应前因子没有 298.15 K 锚定，
`K(353.15)` 曾偏到 21.96）。数据里已没有独立的酸水解条目：P2 把它删除，酸水解就是
可逆 `esterification` 的逆反应；`ReactionRegistry` 把可逆反应的 `outputs` 也作为候选键，
所以只倒乙酸乙酯 + 水 + 酸也能启动。

## 7.13 P2 新增测试与数据校准

### `LegacyRemovalTest`（legacy 删除守卫）

- 数据集中 **123 条反应 = 116 条 ODE 化学 + 7 条单元操作**，116/116 条 `solver=ODE`；
- 116 条逐条装进容器跑 100 tick：有限、非负、质量漂移 ≤5 %；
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
