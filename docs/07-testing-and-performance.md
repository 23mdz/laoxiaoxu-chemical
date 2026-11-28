# 07 测试与性能

[文档库首页](README.md) · 上一章：[06 玩法与仪器](06-gameplay-and-instruments.md) · 下一章：[08 扩展指南](08-extending.md)

> 适用版本：`chemical-1.30.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-11-28

## 7.1 测试分层

| 层 | 命令 | 覆盖 | 当前 |
| --- | --- | --- | --- |
| JUnit（纯 Java） | `./gradlew test` | 内核数学、自适应、注入、守恒、性能/分配 | **18/18** |
| 数据审计 | `python tools/audit_data.py` | JSON、引用、原子守恒、op | 182 substances / 122 reactions / 0 problems |
| 构建 + JAR 审计 | `./gradlew build` + `python tools/jar_audit.py` | 编译、jar 条目、资源/注册 | 通过 |
| 无头服务端自测 | `tools/verify.ps1 -SkipClient` | 354 项检查 + 27 流程 | 全过 |
| 客户端冒烟 | `tools/verify.ps1 -ClientSeconds 85` | 主菜单 + 17 项渲染 | 全过 |
| 游戏内验收 | [§7.5](#75-进游戏验收清单) | 仪器/面板/反应曲线 | 人工 |

## 7.2 关键命令

```powershell
./gradlew test
./gradlew build
powershell -ExecutionPolicy Bypass -File tools/verify.ps1 -SkipClient
powershell -ExecutionPolicy Bypass -File tools/verify.ps1 -ClientSeconds 85
python tools/audit_data.py
python tools/jar_audit.py
```

## 7.3 内核 JUnit 明细

| 测试 | 断言 |
| --- | --- |
| `Rk4AccuracyTest` | 衰减对解析解 <1e-5；子步精度；负摩尔数截断 |
| `MassActionTest` | 质量守恒；1e-9 mol 连续反应 |
| `EnergyBalanceTest` | ΔT=−ΔH·extent/C；功率；冷却 |
| `BoundaryConditionsTest` | 注入；流量 0/大流量 |
| `InjectionSourceTest` | 注入质量；热/冷注入改变 T |
| `AdaptiveStabilityTest` | 剧烈放热/大注入有限；重试 **0 B** 分配 |
| `KernelPerformanceTest` | 10,000 步性能与分配 |

## 7.4 性能预算与实测

| 场景 | 预算 | 实测（1.30.0） |
| --- | --- | --- |
| RK4 单步 | <5 µs | **0.58 µs**（0.01 B/step） |
| 单网络 tick | <2 ms | avg **4.33 µs** / worst 52 µs |
| 20 网络 / 100 节点 | <2 ms | avg **82.21 µs** / worst 906 µs |
| 20 反应器 × 100 tick | <2 ms/tick/reactor | **20.87 µs**/tick/reactor |

保持性能的机制：网络脏重建/休眠、20 tick 签名同步、ODE 只对 `solver:"ode"` 反应运行、内核零分配 RK4。

## 7.5 进游戏验收清单

1. 启动无崩溃，主菜单/世界加载正常。
2. 配置手杖右键加热套 → 功率滑块改变后反应速率/温度变化。
3. 反应釜面板：mol、dT/dt、主/副反应速率实时变化；漏斗滑块可调。
4. 乌洛托品切片：冷却水在 60–65°C 得高收率；断水超温出低聚物；<50°C 慢。
5. 夹套/泵状态屏显示冷却液/储罐/流量。
6. 温度计附件红石随温度变化。
7. 蒸馏：烧瓶→蒸馏头→冷凝管→接收瓶可见产物收集。
8. 旧存档加载不崩；删除内容后面板提示 missing，可 export/clear。

## 7.6 回归策略

- 每次改动跑完整 `verify.ps1`；旧检查不得删除，只能新增。
- 数据迁移（如 `solver:"ode"`）要同时跑：JUnit、审计、354 项自测；若旧测试依赖 legacy 行为，调整测试或数据并说明。
- 性能回退 >20% 需要定位：网络重建、ODE 网络规模、同步包量、渲染。

## 7.7 可观察诊断

- 面板：`phase`（cold/warm/optimal/hot/over/side/ode）、dT/dt、主/副速率、mol、漏斗/冷却。
- 命令：`/chemistry debug reactor|network`，`dump`；服务端日志中 `[PASS]/[FAIL]/[PERF]`。
- 内核统计：`rejectedSteps/minStepHits/nanGuards/lastH`（调试/异常时）。

## 7.8 1.32.2 实机验证（ch-test）

2026-11-28 用 HMCL 的 ch-test 实例直接进入存档验证：

- 世界加载无 `chemical:formula_block` 的 missing registry mapping（1.32.1 的 MissingMappings 重映射生效）。
- `Chemical ready: 182 substances, 99 apparatus pieces, 122 reactions`。
- `/give @p chemical:formula_block` 返回“未知的物品”，确认生成器已移除。
- 在水边放置 `chemical:pump` 后等待约 5 秒，`/data get block` 读出 `tank.contents` 为 `water, mass: 500.0`，确认仅水自动吸水机制生效。
- 同一会话中未复现启动/进世界崩溃。
