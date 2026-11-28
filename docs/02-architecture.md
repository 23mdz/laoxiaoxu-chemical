# 02 架构

[文档库首页](README.md) · 上一章：[01 概览](01-overview.md) · 下一章：[03 仿真内核](03-simulation-kernel.md)

> 适用版本：`chemical-1.30.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-11-28

## 2.1 分层

```
data/*.json  ──►  registries (Substance/Reaction/Apparatus/Rules/ContentPack)
                      │
                      ▼
              com.chemical.sim  (纯 Java ODE 内核, 无 MC)
                      ▲
                      │ 状态数组 + 边界条件
              reaction/OdeReactionAdapter (MC 适配器)
                      │
                      ▼
       blockentity/* (容器/泵/管道/夹套/机器) ──►  apparatus/network (节点/调度/流量)
                      │
                      ▼
          client/* (面板/状态屏)  ◄── getUpdateTag 快照（20 tick 节流）
```

## 2.2 包结构

| 包 | 职责 |
| --- | --- |
| `com.chemical.sim` | **纯 Java 仿真内核**：`ReactionNetwork`（`double[][]` 化学计量）、`SimState`（`double[]` 摩尔数）、`Derivatives`、`Rk4Solver`、`ChemSolver`、`SimulationInput`。禁止 MC 依赖 |
| `com.chemical.api` | 公开数据记录：`Substance`、`SubstanceState` 等 |
| `com.chemical.chemistry` | 规则与辅助：热力学、pH、能量平衡、安全、溶解度、分解、溶剂、热模型、`FluidTransport` |
| `com.chemical.reaction` | `Reaction`/`ReactionRegistry`、legacy `ReactionEngine`、`OdeReactionAdapter`、`VesselReactionHost`、操作注册表 |
| `com.chemical.container` | 容器接口与实现、Capability、`ContainerTransfer` |
| `com.chemical.apparatus` | 器材类型/注册表、端口/密封、`ApparatusBehaviors`、网络（`apparatus.network`）与节点（`...nodes`） |
| `com.chemical.block` / `blockentity` | 方块与方块实体：容器、管道、泵、夹套、机器、通用器材 |
| `com.chemical.item` | 器材物品、玻璃仪器、配置手杖 |
| `com.chemical.interaction` | 倒液/舀取/滴定/附件装配等交互 |
| `com.chemical.client` / `menu` / `network` | 界面、菜单、网络包（C2S 设置；S2C 走 BE update tag） |
| `com.chemical.content` | `content_pack.json`、引用校验、缺失引用 |
| `com.chemical.command` | `/chemistry ...` 诊断与运维命令 |
| `com.chemical.debug` | 自测/性能/集成测试（无头服务端运行） |
| `com.chemical.compat` | 可选 JEI / Create 兼容层 |
| `art/`、`tools/` | 数据生成、模型生成、审计与验证脚本 |

## 2.3 Tick 生命周期

1. **服务端 Level tick** → `NetworkScheduler.tick(level)`：只处理脏网络；重建 ≤64/网络 tick，休眠中的网络跳过。
2. 每个活跃网络：
   - `ApparatusNetwork.flow()`：先算边流量（管↔管均衡、泵→管、管→容器、管/泵↔夹套仅交换水并等量回水）。
   - 节点 tick：容器跑 `ReactionEngine`（legacy 或 ODE 适配器）；蒸馏/过滤/分离节点按 10 tick 节流。
3. `VesselBlockEntity.tick`（每 tick）：
   - `updateTemperature()`：legacy 收敛或 `ThermalModel`（有功率/夹套时）。
   - 反应：每 10 tick 调 `engine.tick()`；ODE 反应一次积分 0.5 s。
   - 漏斗：ODE 激活时 `doseTick` 休眠（由注入源项代替）。
   - 每 6 tick 粒子效果，每 5 tick 相邻容器热传导。
4. **同步**：每 20 tick 比较快照签名；变化时发 `getUpdateTag`（容器 + 面板字段）。客户端只更新渲染缓存。

## 2.4 数据加载与热重载

- 启动：`SubstanceManager` / `ReactionRegistry` / `ApparatusRegistry` / 规则注册表加载内置 + `config/chemical/**`；
  `ContentPackLoader` 合并各模组 `data/chemical/content_pack.json` 与配置清单后删除内容。
- `/chemistry reload`：重载物质/反应/规则/器材定义与内容包，并刷新端口表；方块/物品注册保持冻结。
- `/chemistry audit content`：手动跑 `ReferenceValidator`，启动时也会自动跑并写日志。
- 被删内容：容器保留 id+质量；`missingContentIds()`/`hasMissingContent()`；面板警告；`/chemistry vessel export|clear`。

## 2.5 同步与边界

- **服务端权威**：客户端永不推进反应；`getUpdateTag` 只发计算结果。
- `simMoles`（前 12 种 id/mol）、`simRates`（前 6 条 id/rate mol/tick）、`simDTdt`（K/tick）、`simFunnel`、`simCoolant`。
- 客户端 `VesselBlockEntity.load` 解析快照字段；`ReactorScreen` 只读这些字段，不做化学/网络计算。
- 管道/网络/端口**不写 NBT**（拓扑是瞬态的，靠脏标记重建）。

## 2.6 失败隔离

- `ReactionEngine` 抛异常时只记录一次 `engineFaultLogged`，容器内容保留，服务端 tick 不崩。
- 未知物质/器材 id：注册表 `getOrFallback`，绝不抛异常；占位显示。
- 数据包坏文件：加载时日志记录并跳过，不影响其他内容。

## 2.7 交叉阅读

- 内核数学与 API：[03-simulation-kernel.md](03-simulation-kernel.md)
- 管网/仪器细节：[04-apparatus-network.md](04-apparatus-network.md)
- JSON 字段：[05-content-schema.md](05-content-schema.md)
