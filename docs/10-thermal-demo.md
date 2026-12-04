# 10 实验剧本：热工况与可逆平衡

[文档库首页](README.md) · 上一章：[09 版本与路线](09-changelog-and-roadmap.md) · 下一章：[11 P3 流程仿真](11-p3-flowsheet.md)

> 适用版本：`chemical-1.35.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-05

本章是两个可从头复现的示例剧本，分别演示 1.33.0（历史版本）新增的**热工况副反应**与**可逆平衡 + 移走产物**，
用来在游戏里直接观察 ODE 面板上的主/副速率、温度曲线与产物分布。两段剧本的数值与
[07 测试与性能](07-testing-and-performance.md) §7.11 的自动自测一致（`ThermalScenarioSelfTest`），
可以先跑自测再进游戏对照。

- 命令统一用 `/chemical …`（`/chemistry …` 是同一命令树的别名），需要 OP 权限（level ≥ 2）。
- 面板用**空手右键**容器打开；也可以用新增的 `/chemical debug panel` 在看向容器时打开。
- 场景在 **y=199 地下层**的实测平台上；玩家观察点 (1440.5,201,1296.5)，朝 +z 俯视 10°。
- 游戏内实测/复现用的就是 **5000 mL 容量**：物品形态只能给 500/1000 mL，场景靠
  `/data merge block … {container:{capacity:5000}}` 直接覆盖方块实体 NBT（只改容量、不会重置内容）。
  如果手动搭台只用 500 mL 物品，请按 1/10 配比，并把冷却/加热功率一起按比例减小——
  曲线形状一致，但绝对温度窗口不同。

## 10.1 剧本 A：乌洛托品「冰火两重天」

多聚甲醛 + 氨水先合成乌洛托品；温度一旦越过 **65 °C**，数据里的
`urotropine_oligomerization`（乌洛托品低聚，priority 5，Ea 300 kJ/mol）开始与主反应竞争；
越过 **75 °C** 还会叠加 `urotropine_tarring`（乌洛托品焦化）。冷却水一开，温度回落，
低聚/焦化速率随之掉下去，收率回到主反应。

### 装置与坐标（实测布局，y=199 地下层）

| 部件 | 物品 / 方块 | 坐标 | 说明 |
| --- | --- | --- | --- |
| 反应容器 | 多颈烧瓶 `multi_neck_flask` | (1440,201,1302) | 容量用 data merge 覆盖成 5000 mL；三颈挂温度计/滴加漏斗/冷凝管 |
| 热源 | 电热套 `heating_mantle` | (1440,200,1302) | 600 W，直接托住烧瓶 |
| 冷却 | 冷却夹套 | (1441,201,1302) | 贴容器，泵 300 RPM 供 20 °C 冷却水 |
| 冷源 | 泵 + 封闭水池 | 泵 (1442,201,1302)、水池 (1442,201,1303) | 水池封闭循环，只做冷却 |
| 加料 | 滴加漏斗 `drop_funnel` | 挂在烧瓶上 | 储液器装同配比混合物，0.5 mL/tick |
| 测温 | 温度计 `thermometer` | 挂在烧瓶上 | 面板读 T 与红石输出 |
| 回流 | 冷凝管 + 接收瓶 | 冷凝管挂烧瓶；接收瓶按需放在烧瓶旁 | 可选；沸腾时减少损失 |
| 观察点 | 玩家 | (1440.5,201,1296.5)，朝 +z 俯视 10° | 正对装置，面板/读数可见 |

### 材料（实测/复现配比 = 5000 mL）

| 物质 | 用量 | 备注 |
| --- | --- | --- |
| `water` | 3000 g | 反应介质/水浴 |
| `paraformaldehyde` | 180.2 g | 6 mol 甲醛当量 |
| `ammonium_hydroxide` | 140.2 g | 25 % 氨水 |

主反应 `urotropine_synthesis`（20–200 °C，−745 kJ/mol）在 5000 mL 配比下理论产量 140.2 g 乌洛托品。
容器容量必须先 data merge 到 5000 mL 再倒料；用 500 mL 物品时按 1/10 配比
（水 300 g + 多聚甲醛 18.0 g + 氨水 14.0 g），并把 600 W 加热与冷却流量同步缩小。

### 步骤

1. 在电热套上放多颈烧瓶，挂温度计、滴加漏斗；冷凝管接接收瓶（三颈正好三件）。
2. **先改容量**：`/data merge block 1440 201 1302 {container:{capacity:5000}}`（只覆盖容量，
   已有内容不重置），再倒入 3000 g 水。
3. 取试剂：`/chemical give substance paraformaldehyde 180.2 1.0`、
   `/chemical give substance ammonium_hydroxide 140.2 1.0`，倒入烧瓶；或把同配比混合物
   装进滴加漏斗，用漏斗分担加料放热。
4. 电热套设 600 W，开始加热并盯着面板的 `T`、`dT/dt`、主/副速率。
5. **观察放热峰**：主反应放热把 T 推过 65 °C，面板出现第二条速率行「乌洛托品低聚」，
   产物里开始出现 `hexamine_oligomer`（乌洛托品低聚物）。继续加热，T 会冲上 75 °C 以上并叠加「乌洛托品焦化」。
6. **开冷却**：泵设 300 RPM（夹套进液流量随 RPM 预算），夹套灌入 20 °C 冷却水；
   温度回落，低聚/焦化速率下降，主反应速率随温度略降但产物重新以乌洛托品为主。
7. 用 `/chemical debug reactor` 记录 mol、温度、速率；用 `/chemical vessel export` 存档对照。

### 预期现象

- 无冷却时温度峰值 **> 70 °C**（5000 mL 配比的实测参考值见 §7.11），低聚物持续生成。
- 开冷却后 T 回落，峰值比无冷却组低 ≥15 °C；结束时乌洛托品质量约为无冷却组的 5 倍以上。
- 若用滴加漏斗 0.5 mL/tick 加料，放热更平缓：T 曲线抬升慢、峰更矮，低聚物明显减少。
- 面板 `phase` 会在 cold → warm → optimal 之间移动；越过 65 °C 后出现 `side`/`over` 提示。

## 10.2 剧本 B：乙酸乙酯动态平衡

乙醇 + 乙酸在硫酸催化下酯化，数据里 `esterification` 是**可逆 ODE**（K = 4）：
正/逆速率随产物积累收敛到平衡。把生成的酯蒸走，逆速率下降、正速率回升，
平衡被推动，转化率提高。

### 装置与坐标（实测布局）

| 部件 | 物品 / 方块 | 坐标 | 说明 |
| --- | --- | --- | --- |
| 反应容器 | 烧瓶 | (1452,201,1302) | 带冷凝管 + 温度计；111 g 物料约 120 mL |
| 热源 | 电热套 | (1452,200,1302) | 80 °C 目标温度 |
| 蒸馏 | 冷凝管 + 接收瓶 | 冷凝管挂烧瓶、接收瓶 (1453,201,1302) | 移走乙酸乙酯 |

### 材料

| 物质 | 用量 | 说明 |
| --- | --- | --- |
| `ethanol` | 46 g | 1 mol（≥95 %，数据门槛 0.9） |
| `acetic_acid` | 60 g | 1 mol（≥95 %，门槛 0.95） |
| `sulfuric_acid` | 5 g | 催化剂，不消耗 |

### 步骤

1. 把乙醇、乙酸、硫酸先后倒进烧瓶（先加乙醇再加酸并摇匀，避免局部过热）。
2. 电热套加热到 **80 °C**；挂冷凝管回流。
3. 打开面板记录：正速率行「酯化反应」与逆速率行同时存在，随产物积累两条速率靠近。
4. 平衡后接蒸馏头：把生成的乙酸乙酯蒸出到接收瓶（约 700 tick 后开始），
   观察面板正速率重新抬升、逆速率下降。
5. 对照实验：不蒸馏继续跑同样时长，比较终态酯量。

### 预期现象

- 平衡时乙酸乙酯约 **45–75 g**（K≈4 时理论 58.7 g，转化率约 2/3）。
- 蒸馏移走产物后，正速率回升、逆速率下降，终态转化率比不蒸馏的对照组高 ≥3 %（相对；1.34 自测实测 +13.2 %）。
- 反应只在电热套工作时进行（`requires_heat`），T 掉到 70 °C 以下主反应停止。

## 10.3 复现命令与数据包

```powershell
# 场景 A：先把多颈烧瓶容量覆盖到 5000 mL（只改容量，不重置内容）
/data merge block 1440 201 1302 {container:{capacity:5000}}

# 场景 A 物料（实测/复现配比 = 5000 mL）
/chemical give substance water 3000 1.0
/chemical give substance paraformaldehyde 180.2 1.0
/chemical give substance ammonium_hydroxide 140.2 1.0
# 场景 B 物料
/chemical give substance ethanol 46 0.95
/chemical give substance acetic_acid 60 0.95
/chemical give substance sulfuric_acid 5 0.98

# 看向容器后打开反应面板
/chemical debug panel
# 面板/容器快照
/chemical debug reactor
/chemical vessel export
# 热源/泵用配置手杖右键打开设置屏（功率、温度、RPM）
```

- 数据包 `scenario:*` 是搭台/演练函数，**一次性测试用，测完删除**（避免继续留在世界里执行）：
  `build`（搭台+装料）、`open1`（打开场景 A 面板）、`snap1`（快照 A）、`cool`（开冷却）、
  `phase2`（切到场景 B）、`snap2`（快照 B）、`distill`（开始蒸馏）、`end`（清理）。
  用法：`/function scenario:build` … `/function scenario:end`。
- `/chemical debug panel`：8 格内看向的容器若命中，服务端按与空手右键相同的
  `ReactorMenu` 打开面板（多余缓冲区只写一个 `BlockPos`，与 `ReactorMenu.fromBuffer` 一致）。
- 速率/温度数值与 `ThermalScenarioSelfTest` 的断言一致，差异以 §7.11 实测为准。
- 冷却不足时的典型症状：`T` 不回落、面板持续 `over`、产物里 `hexamine_oligomer` 增加。

## 10.4 与自动自测的对应关系

| 剧本 | 自测 | 覆盖点 |
| --- | --- | --- |
| A 无冷却 | `ThermalScenarioSelfTest` 场景 1 | 温度有限、峰值 >70 °C、低聚物生成、乌洛托品 <1 g |
| A 冷却 | 场景 2 | 峰值低 ≥15 °C、乌洛托品 ≥5 倍 |
| A 滴加 | 场景 3 | 0.5 mL/tick 注入、总质量增加、温度有限 |
| B 平衡 + 蒸馏 | 场景 4 | 酯 45–75 g、正/逆速率、移产物后转化率 ≥3 %（1.34 实测 +13.2 %） |
| A/B 面板 | `/chemical debug panel`（人工） | 面板打开、反应名/速率/进度可见 |

自动自测的实现与运行方式见 [07 §7.11](07-testing-and-performance.md#711-热工况与可逆平衡场景自测)。

## 10.5 2026-11-29 实测记录（ch-test）

### 乌洛托品：无冷却失控（5 L NBT 容量）

- 装置：5 L NBT 容量的多颈烧瓶、水 3000 g + 多聚甲醛 180.2 g + 氨水 140.2 g、600 W 电热套。
- 游戏内仪表盘截图证据：`tools/logs/scenario1_runaway.png`、`tools/logs/scenario1_big.png`。
- 温度 20 → 约 80 °C，`dT/dt` 为正（+0.003 ~ +0.010 K/tick）；日志温度序列
  61.4 → 67.6 → 74.7 → 77.9 → 82.0 → 85.0 °C。
- `hexamine_oligomer` 从 0 涨到 140.2 g；`urotropine` 从 78 → 129 g 后被 `urotropine_tarring`
  吃回 ~0 g。
- 面板同时列出「乌洛托品合成 / 乌洛托品低聚 / 乌洛托品焦化」三条速率行，证实并行 ODE
  副反应与 Arrhenius 共存（不是瞬间清零）。
- 日志关键词：`SCENARIO_BUILT`、`PANEL1_OPEN`、`COOL_ON_300RPM`。

### 冷却分支（headless 已验证）

`ThermalScenarioSelfTest`：冷却峰值 **64.7 °C**（比无冷却低 42.3 °C）、`urotropine` **139.1 g**、
`hexamine_oligomer` **0 g**。

### 泵/夹套自动循环（P2 前已修复）

- 早先“泵 EXTRACT 模式会把冷却水抽走、脚本第 3 步需先切 INSERT”的问题已修复：
  泵 EXTRACT 模式 + 300 RPM + 储罐有水/相邻水源即可自动驱动夹套循环，不再需要手动切模式。
- 无头实测：`flow = 2.00 L/s`；600 tick 后 80 °C 水从对照组 52.4 °C 降到 25.7 °C（差 26.7 °C）。
- P2 后夹套循环改读泵的 `effectiveSpeedRpm()`：红石 ANALOG/SWITCH 信号会直接改变循环流量；
  红石闭环控温 64.96–65.25 °C 已在 [07 §7.13](07-testing-and-performance.md#713-p2-新增测试与数据校准) 验证。

### 可逆酯化：本次客户端未跑完整

输入注入/焦点限制导致客户端没有跑完整流程（环境问题见 [07 §7.10](07-testing-and-performance.md#710-客户端自动化实测的环境坑2026-11-29)）。
1.33.0 历史 headless 实测：700 tick 后乙酸乙酯 **72.4 g**，`esterification` 与 `esterification_reverse`
同时出现在速率表；移走产物组转化率 **+4.7 %**。1.34.0 修正 k0 时间基准后为乙酸乙酯 **55.4 g**、
移走产物组转化率 **+13.2 %**（对照 63.1 % → 71.4 %，逆速率 4.366e-4 → 4.333e-4 mol/tick），
以 [07 §7.11](07-testing-and-performance.md#711-热工况与可逆平衡场景自测) 的实测为准。

---

[文档库首页](README.md) · 上一章：[09 版本与路线](09-changelog-and-roadmap.md) · 下一章：[11 P3 流程仿真](11-p3-flowsheet.md)
