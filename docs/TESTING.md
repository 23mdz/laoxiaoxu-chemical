# 验收与测试清单（Chemistry）

## 1. 验收标准 → 证据映射

| 验收标准 | 如何验证 | 当前证据（1.13.0） |
| --- | --- | --- |
| 完成完整实验流程 | `WorkflowSelfTest` 27 条流程（配液/加热/搅拌/反应/收集/蒸馏/电解/阿斯匹林链…） | 27/27 通过 |
| 质量守恒与化学计量 | `tools/audit_data.py` 原子守恒硬校验（含副反应通道） | 0 问题 |
| 能量变化可解释 | `EnergyBalance`：焓 × 比热容 → 温度；回归测试 | 中和≈+13.7°C 等 7 项 |
| 存档后不丢失 | BE NBT 往返 + 世界集成测试 | `[PASS]` 存档/读档 |
| 多人客户端一致 | 服务端权威 + `getUpdateTag` 周期同步 + ReactorScreen 只读 | 世界集成测试 sync 标签 |
| 20 反应器无卡顿 | `PerfSelfTest` 20 反应器 × 100 tick | **20.30 µs/tick/反应器**（预算 2000 µs） |
| 数据包可扩展 | 全 JSON + `/chemistry reload` + audit | 178 物质 / 125 反应，0 问题 |
| 清晰日志与提示 | `[FAIL]`/`[PASS]` + 游戏内 `chemical.msg.*` | 见下 |

## 2. 一键验证

```powershell
# 完整：数据审计 → jar 审计 → 构建 → 无头自测 → 客户端看门狗
powershell -NoProfile -ExecutionPolicy Bypass -File tools\verify.ps1
# 仅服务端（跳过客户端启动）
powershell -NoProfile -ExecutionPolicy Bypass -File tools\verify.ps1 -SkipClient
```

输出以 `[PASS]` / `[FAIL]` 计数，`[PERF]` 给出性能，`[CLIENT-PASS]` 给出渲染检查。

## 3. 单元 / 场景 / 世界 / 渲染测试覆盖

- `ContainerSelfTest` — 容器质量/体积/纯度/NBT 往返
- `ChemistrySelfTest` — 231 项：pH、能量、动力学、可逆、副反应、pH/压力门控、滴定、压力、安全、重载
- `WorkflowSelfTest` — 27 条完整实验流程
- `WorldIntegrationSelfTest` — 真实服务器世界：加热套/搅拌、管道每面连接/拆除、超压泄气、sync 标签
- `ClientRenderSelfTest` — 12 模型族 + 5 外观变体（17 项）
- `PerfSelfTest` — 20 反应器性能预算

## 4. 游戏内手动验证清单（创造模式）

1. **配液→加热→搅拌→反应→收集**：烧杯装 1 L 水 → 投 3.65 g 盐酸 + 4 g 氢氧化钠 → 观察温度升至 ~33°C、产物 NaCl+水（空手右键开状态面板看温度/pH/进度）。
2. **滴定**：酸式滴定管装 NaOH，对酸液逐滴，观察提示 pH 数值与"已达终点"。
3. **气体收集**：排水集气——密封集气瓶捕获气体，压力升高；密封容器过热超 300 kPa 会泄气（云粒子）。
4. **蒸馏**：圆底烧瓶 + 蒸馏头 + 冷凝管（`distilling_head` 有温度计口），加热到沸点，观察分段收集（共沸物按表分离）。
5. **副反应/选择性**：用数据包给反应加 `selectivity` + `side_products`，`/chemistry reload` 后观察副产物。
6. **诊断**：`/chemistry debug reactor`（看进度/附件/pH/压力）、`/chemistry dump substance water`、`/chemistry dump reaction neutralization_hcl_naoh`。

## 5. 性能测试方法与结果

- 方法：`PerfSelfTest` 构造 20 个真实 `ReactionEngine`（酯化，70°C 加热+搅拌），跑 100 tick 计时。
- 结果：20.30 µs/tick/反应器；单反应器空转 8.4 µs/tick；125 反应匹配 ~6.3 µs/tick。
- 优化手段已内置：反应匹配缓存（脏标记 + 60 tick 重扫）、固定仿真步长（10 tick）、容器空且无热源时完全休眠。

## 6. 数据包示例与玩家操作

- 扩展物质/反应：把 JSON 放入 `config/chemical/<kind>/`（或数据包），`/chemistry reload` 生效（器材需重启）。
- 完整字段见 [docs/SCHEMA.md](SCHEMA.md)；实验手册见 [docs/EXPERIMENTS.md](EXPERIMENTS.md)。


## 增量同步 / 可选兼容（1.25.0）

- 容器签名每 20 tick 比对，只有变化才发包；自测覆盖“变化→发包、空闲→不发、再变化→发包”。
- JEI 插件用本地 `libs/jei-*.jar` 做 compileOnly；无 JEI 的实例（ch-test）启动不崩即为通过。
- Create 兼容是条件加载的映射层，配置见 `config/chemical/compat/create.json`。
- 泵流量随 RPM 线性缩放（1200→200 mL/tick、150→25 mL/tick）；冷凝附件让容器降温更快；
  8 个反应器 200 tick 的快照总量有界（每容器 ≤ 12 次）。


## P0 通用反应引擎（1.27.0）

- 新增自测：extent/极限试剂、priority、热窗口（62/80/40°C）、over/side、串联持久化、夹套吸热/耗水、乌洛托品数据解析与 62°C 收率。
- 回归：314 项旧检查全部通过（333 项总计）。
- 进游戏验证：
  1) 反应瓶（1000 mL 以上）下方放加热套，侧面贴冷却夹套；
  2) 夹套用泵/管道灌水 500 mL；
  3) `/chemistry machine power 600`；
  4) 投入多聚甲醛 180.2 g + 氨水 140.2 g + 水 3000 mL；
  5) 面板温度应稳定在 60–65°C，产物为乌洛托品；断开水/清空夹套后温度冲高、产物变乌洛托品低聚物。
- 已知限制：world 级“同装置只改冷却水”的自动化切片测试待 P1 热参数标定；夹套为一次通过式，冷却液温度不随补水复位。


## ODE 内核（1.28.0）

- `./gradlew test`：纯 Java JUnit 10 项（RK4 精度、负值截断、质量作用、能量平衡、边界条件、零分配/性能）。
- 实测：RK4 1.274 µs/step、0.04 bytes/step（10,000 步 448 B）；游戏内 338 项检查 + 27 流程全过。
- 边界条件：机器 `power_watts` → `P_heater`；夹套冷却水温度/流量；`thermometer` 附件输出 0–15 红石。
- 已接入：滴加漏斗储液器+速率（`/chemistry vessel dose`）、夹套 >60% 回水闭环、加热功率、温度计红石。
- 待办：旧反应动力学数据迁移到 `solver:"ode"`、隐式/自适应积分器、World 级切片自动化。


## P1 收尾（1.30.0）

- `./gradlew test`：**18 项 JUnit**（新增注入显热/质量、自适应拒绝重试、NaN/负数、重试零分配）。
- 实测：10,000 步 RK4 **0.58 µs/step、0.01 B/step**；游戏内 **348 项检查 + 27 流程**，客户端启动 OK。
- 进游戏验证：
  1) 配置手杖右键加热套 → 功率滑块 0–2000 W；
  2) 右键反应釜 → 面板显示 mol、dT/dt、主/副反应速率；带 `drop_funnel` 时出现 0–10 mL/tick 滑块；
  3) 右键冷却夹套/泵 → 只看状态屏（温度/流量、储罐/转速）；
  4) 8 条样板反应（中和、酯化、沉淀、燃烧、H2O2 分解等）跑 ODE 曲线无 NaN。
