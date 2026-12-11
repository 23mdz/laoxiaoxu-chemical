# P3.3 GUI 与专用服务器测试计划及记录

> **P3.4-C 补充（2026-12-05）**：第一条乙酸乙酯产线（8 个方块、6 种连续设备）的真实 GUI 验收记录见 **§13**；
> **P3.4-E 补充（2026-12-05）**：ProcessScreen metrics/diagnostics 同步、参数值标签与泵 1 RPM 滑条的修复复测见 **§14**；
> **P3.4-H 补充（2026-12-05）**：无客户端的专用服务器产线端到端验收（含未验证项）见 **§15**；
> **P3.4-J 补充（2026-12-05）**：task-35 让 flowsheet/stream/commit 支持控制台/RCON 后的 dedicated-server
> 产线 commit 复测（8 设备/8 边/CONVERGED、150 s 输运、守恒、重启恢复）见 **§16**。
> **P3.5-6a 补充（2026-12-05）**：PFR/extractor/crystallizer/dryer/distillation 五台新设备的真实 GUI、
> dedicated-server、全量冒烟与性能，见 **§17**（首轮两个阻塞项经 task-46/47 修复后复测 **44/0**：
> 精馏 P95 0.448 ms、extractor drift 0.0 g；首轮证据保留在 `evidence/p35/task45-baseline-server/`）。
> **P3.6-6 补充（2026-12-05）**：多通道反应 ReactorScreen、GuideScreen/RouteScreen 与
> `/chemical routes` 的真实 GUI + dedicated-server 验收见 **§18**（通道表 GUI-only、无上限条件
> 显示 `Double.MAX_VALUE` 的 UI 缺陷已列为未验证）。
> **P3.7-4 补充（2026-12-05）**：自然资源挖掘/产品链真实 GUI 验收见 **§19**；retry 已取得四种资源
> （playerdata 有 rock_salt/limestone/sulfur/peat），但盐输出未进背包、回收链未产出、服务器
> forceload 后重连/compileJava 失败；**仍未通过，不标 complete**。
> **P3.9-2 补充（2026-12-05）**：P3.8 StreamTable/TopologyOverlay/Guide 第3章/Controller GUI 通过，
> 双客户端/2h soak/P3.9 性能未完成，详见 **§20** 与 `p3.9-final.md`。
> §1–§12 仍是 P3.3 "容器→泵→容器" 网络的历史记录，其场景脚本已由产线布景取代（`scenario/datapack`
> 现在搭建产线，旧的 `build_rig` 函数保留但不再由世界加载函数调用）。
>
> **版本号说明（1.35.0）**：本页的 GUI/专用服务器运行使用当时构建的 `chemical-1.34.0.jar`（代码已含 P3.4-C/D/E）；
> 1.35.0 是同一代码的发布版本号（仅版本号/文档变更），因此下文 `1.34.0.jar` 记录保留为历史证据，数值不变。
> P3.4 交付/限制汇总见 [p3.4-report.md](p3.4-report.md)。

- 仓库：`F:\mod\Chemical`，基线提交 `6c8e9e3`（P3.3-MC：世界图→flowsheet 编译、固定步长调度、Holdup 同步、`/chemical flowsheet|stream`）
- 版本/环境：1.34.0，Forge 1.20.1-47.4.28（Gradle dev server）、1.20.1-47.4.29（HMCL `ch-test` 客户端实例），Java 17
- 测试日期：2026-12-05
- 测试执行：`p3-gui-server` 子智能体；工具全部在 `tools/gui_test/`，本文档与 `tools/gui_test/**` 是本次唯一改动的仓库范围
- 结论速览：

| 类别 | 内容 | 状态 |
| --- | --- | --- |
| GUI 实机 | 真实客户端启动 → 进入测试世界 → 鼠标/键盘操作 → `/chemical flowsheet`/`stream`/`commit` 输出 → 泵面板 → 保存重进 | **通过**（截图与日志齐全，见 §5/§6） |
| 专用服务器 | 无客户端启动 dedicated server，RCON 验证服务端权威状态、物料输运、保存重启持久化、模拟客户端握手 | **通过**（自动化，见 §4） |
| 未验证 | 生产客户端连接 ForgeGradle dev 专用服务器（FML 握手超时） | **未验证**，原因与证据见 §8.1 |
| 未验证 | 两个真实客户端同时在线 + 客户端间同步 | **未自动化**，协议级模拟 + 手动清单见 §7 |
| 未验证 | 不切换输入法的中文键盘直接输入 | 已知环境限制，本次用 en-US 布局解决（§8.3） |

## 1 测试目标

1. 用真实客户端验证 P3.3-MC 的玩家可见行为：`/chemical flowsheet`（拓扑/设备/边/SolveReport/诊断）、`/chemical stream`、`flowsheet commit <true|false>` 在真实世界装置上可用，且“容器→泵→容器”流程在 GUI 观察下成立。
2. 用 dedicated server（无客户端）验证服务端权威状态：装置在无人连接时仍输运物料、世界保存/重启后 Holdup 持久、`/chemical flowsheet` 的玩家命令源限制。
3. 记录可重复的测试准备、操作清单、证据路径与环境限制，不伪造任何未观测到的结果。

## 2 测试工具（`tools/gui_test/`）

| 文件 | 作用 |
| --- | --- |
| `prepare-server.ps1` | 备份并生成测试用 `run/server.properties`（独立世界 `p3_gui_server`、RCON 25575、offline、creative），把场景数据包装进测试世界 |
| `start-server.ps1` | `gradlew runServer` 启动，等待 `Done (` 与 RCON 可用；`-KeepAlive` 常驻 |
| `rcon.ps1` | 最小 RCON 客户端（Source RCON），可 dot-source 或 `-Command` 调用 |
| `run-server-test.ps1` | 自动化专用服务器验收（17 项硬检查 + SLP best-effort），输出 `evidence/server/` |
| `prepare-client-world.ps1` | 把测试世界复制到 HMCL `ch-test` 的 `saves/p3-gui-test`，并打开 cheats（`patch-world-cheats.py`） |
| `launch-client.ps1` | 复制当前 `build/libs/chemical-1.34.0.jar` 到实例、固定 options、预写 `servers.dat`、生成启动 bat（`make-client-launch.py`）并启动客户端 |
| `run-gui-test.ps1` | 脚本化 GUI 序列（与本次交互式实测同一坐标/同一 driver 函数），输出 `evidence/client/scripted/` |
| `gui-driver.ps1` | 窗口发现/置顶/DPI 感知截图/绝对坐标点击/键盘文本/聊天命令 |
| `stop-client.ps1` | `WM_CLOSE` 优雅退出，超时强杀 |
| `ping-server.ps1` | 协议级模拟客户端（Server List Ping，协议 763） |
| `manual-two-clients.md` | 双真实客户端手动验收清单 |
| `scenario/datapack/` | 场景数据包：P3.4-C 产线（原料罐→泵→加热器→CSTR→闪蒸→HX→产品罐＋回收泵，8 方块）与 `data merge` 装料；`/function p3_gui_test:reset_line` 一条命令复位内容/参数（不重建方块）；P3.3 旧装置 `build_rig` 函数保留 |
| `run-line-gui-test.ps1` | P3.4-C 产线真实 GUI 验收主脚本（§13）：进入世界→逐设备 GUI 改参数→flowsheet/commit→观察输运→改参数观察→保存退出重进；输出 `evidence/line/` |
| `run-line-conversion-check.ps1` | 补充测量脚本（§13.5）：同一产线复位后 10/25/40 s 成对采样进料罐与 CSTR 组成，算单程转化率 |
| `run-line-panel-reverify.ps1` | P3.4-E 复测脚本（§14）：用 ch-test 已部署的修复 jar 进入 `p3-gui-line`，截图 CSTR/闪蒸/HX 面板与泵 20 RPM 仪表盘，触发并恢复闪蒸 `FLASH_SINGLE_PHASE` 诊断，保存重进后再截面板；输出 `evidence/line/reverify/` |
| `run-server-line-test.ps1` | P3.4-H 专用服务器验收（§15）：独立世界 `p3_gui_line_server` 启动 dedicated server，RCON 读取 8 设备装料/参数、无客户端 120 s、保存重启恢复、2 次 SLP；另跑 `CHEMICAL_SELFTEST=1` 自动化自检线；输出 `evidence/server/line/` |
| `run-server-line-test-console.ps1` | P3.4-J 控制台 commit 复测（§16）：独立世界 `p3_gui_line2_server`，RCON 执行 flowsheet/stream/commit true，150 s 采样 8 容器、非催化守恒、重启恢复、SLP 2 次；输出 `evidence/server/line2/` |
| `run-p35-gui-test.ps1` | P3.5-6a 五台新设备真实 GUI 验收（§17）：`p3-gui-line` 世界，逐台开 GUI/改参数/commit、读运行指标与容器、保存重进；输出 `evidence/p35/` |
| `run-p35-server-test.ps1` | P3.5-6a 专用服务器+性能（§17）：6 网络、commit、120 s、各装置守恒、精馏 P95/P99、JVM/GC/CPU、保存重启、SLP 2 次；可选 `CHEMICAL_SELFTEST` 冒烟/20 反应器；输出 `evidence/p35/server/` |
| `run-p36-gui-test.ps1` | P3.6-6 真实 GUI（§18）：甲苯硝化多通道 ReactorScreen 基础/高级、GuideScreen→RouteScreen 基础/高级、`/chemical routes`、保存重进；输出 `evidence/p36/` |
| `run-p36-server-test.ps1` | P3.6-6 专用服务器（§18）：RCON 放置/装料 vessel、`/chemical routes`、容器产物、SLP 2 次；输出 `evidence/p36/server/` |
| `scenario/read_line_save.py` | 直接读 Anvil region 文件，把产线 8 个 block entity 的容器/参数/泵速存成 `world-state.json`（不经截图） |
| `scenario/measure.py` | 由 `world-state.json` + `data get`/`chemical stream` 截图转录值生成 `measurements.json`（单程转化率、闪蒸 β、纯度） |
| `scenario/line_charge.py` | 产线装料计算（与 `ProductionLineSelfTest` 同基准：8000 mL 新鲜液 + 3000 mL 80 ℃ 平衡液） |

场景坐标（世界坐标）：地板顶面 y=200，机器行 y=201，玩家站位 `(-0.5, 200, 1.5)` 面朝北（yaw 180）看向泵：

```
烧杯A (-2 201 -2) -> 泵 (-1 201 -2, facing=west=进料侧) -> 连接管 (0 201 -2) -> 烧杯B (1 201 -2)
```

泵使用 **60 RPM** 而非 300 RPM，原因见 §9.1（不是测试妥协，而是 flowsheet 水力学模型的真实行为）。

## 3 测试准备

1. `prepare-server.ps1 -Fresh` 建立独立测试世界；首次 `start-server.ps1` 启动 dedicated server 生成世界，数据包 `load` 函数自动搭建装置（`file/p3_gui_test` 数据包已启用，日志可见 `[file/p3_gui_test (world)]`）。
2. `run-server-test.ps1` 完成服务端验收（§4）。
3. `prepare-client-world.ps1 -Force` 把 `run/p3_gui_server` 复制为客户端 `saves/p3-gui-test`，删除 `session.lock`/`playerdata`，并把 `level.dat` 的 `allowCommands` 置 1（世界列表显示 `Creative Mode, Cheats`），从而允许 GUI 内输入 `/function` 与 `/chemical`。
4. `launch-client.ps1` 使用 `ch-test` 实例的真实生产 jar（`build/libs/chemical-1.34.0.jar`，1 220 658 字节）；客户端实例的 `saves/新的世界`（用户生存存档）**从未打开或修改**；`options.txt`/`servers.dat` 首次修改前备份为 `*.p3-gui-backup`。
5. 客户端窗口固定为 1280×720（客户区 1258×664），`guiScale=2`，保证坐标可复现。

## 4 专用服务器（无客户端）自动化验收

命令：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-server-test.ps1`

证据：`tools/gui_test/evidence/server/`（`results.json`、`rcon-transcript.txt`、`run-server-test.out`、`slp-pings.json`、`server.properties.used` 等）

> 本节数字以脚本最后一次运行为准；未跑完/失败会在 `results.json` 的 `failed` 字段体现，不手填。
> 最后一次运行（确认当时无任何客户端进程）：**17 项硬检查 PASS / 0 FAIL，退出码 0**；同一轮里的 SLP best-effort 探测在本机后台作业宿主中 3 次都是 `WSAECONNABORTED`（记为 INFO，不算失败）；随后从控制台运行 `ping-server.ps1 -Count 2` 两次握手均成功，写入 `slp-pings.json`。

| # | 检查 | 实测/证据 |
| --- | --- | --- |
| 1 | dedicated server 到达 `Done (` | `console.full-run.log` |
| 2 | Chemical 模组在专用服务器加载 | `console.full-run.log` |
| 3 | 本测试期间没有任何 Minecraft 客户端进程 | 启动前窗口扫描 |
| 4 | `/chemical reload` 输出内容表 | 183 substances / 123 reactions |
| 5 | 场景数据包 `file/p3_gui_test` 已启用 | `datapack list` |
| 6 | `/function p3_gui_test:reset` 可执行 | “Executed N command(s)” |
| 7 | 进料烧杯 400 g 水、接收烧杯为空、泵 60 RPM | `data get block` |
| 8–11 | **无任何客户端连接**时泵仍把水从进料烧杯输运到接收烧杯，质量守恒 400 g | 采样表 `timeline`：t=0 s 390/10/0 → t=2 s 0/390/10（进料/泵罐/接收，g） |
| 12 | 控制台执行 `/chemical flowsheet` 被拒绝 | `A player is required to run this command here`（玩家命令源的固有限制） |
| 13 | 模拟客户端 SLP 握手（best-effort，不计入通过/失败门槛） | 独立控制台运行 `ping-server.ps1 -Count 2` 两次均成功：1.20.1、0/8 online、MOTD（`slp-pings.json`）；在后台作业宿主里偶发本机 `WSAECONNABORTED`，故只记录为 INFO |
| 14 | RCON `stop` 干净退出 | 进程退出 |
| 15 | 保存 + 完全重启后 Holdup 不变 | 前/后质量对比 390.00→390.00、10.00→10.00 |
| 16 | 重启后装置仍存在、可继续 | pump BE 查询 |

说明：脚本把上表除第 13 项（SLP 备注）外的检查作为硬性 PASS/FAIL；若需要 SLP 也作为硬门槛，从控制台（而非后台作业）运行 `run-server-test.ps1` 可稳定通过。

关键含义：**物料输运发生在服务端**（无客户端在线），客户端只是观察者；`/chemical flowsheet` 必须由玩家执行，控制台无法替代。

## 5 真实 GUI 操作记录（交互式实测）

客户端：`ch-test` 实例（Forge 47.4.29 + `chemical-1.34.0.jar`），窗口 1280×720，键盘布局切换到 en-US 后执行聊天命令。截图目录：`tools/gui_test/evidence/client/`。

| 步骤 | 操作（真实鼠标/键盘） | 预期 | 实测结果 | 证据 |
| --- | --- | --- | --- | --- |
| 1 | 启动客户端（java 进程 + 窗口） | 主菜单出现 | 主菜单/上手页出现，Forge 47.4.29、3 mods loaded | `01-main-menu.png`、`02-main-menu-clean.png` |
| 2 | 点击 Singleplayer | 世界列表 | 列表含 `p3-gui-test`，显示 `Creative Mode, Cheats` | `13b-world-list-cheats.png` |
| 3 | 选择世界 + Play Selected World | 进入世界，玩家在装置前 | 进入世界；数据包把玩家放到泵前（yaw 180），快捷栏有配置手杖/烧杯/水桶 | `14-world-loading.png` |
| 4 | 聊天输入 `/function p3_gui_test:reset` | 重置装置内容 | `Executed 12 command(s)`；进料 400 g、接收 0 g | `15-reset-command.png` |
| 5 | `/chemical flowsheet` | 拓扑/设备/边/SolveReport | `status=CONVERGED mode=OBSERVE`，`devices=4 (2 vessel,1 pump,1 pipe) edges=3`，`last solve: CONVERGED iterations=1 residual=0.00 time=~0.04 ms` | `16-flowsheet-overview.png`、`17-flowsheet-devices.png`、`18-flowsheet-edges.png`、`19-flowsheet-report.png` |
| 6 | `/chemical stream` | 流股表 | 3 条边、每条 T/P/组分/设计流量可读 | `21-stream-commit.png`、`24-stream-after-recompile.png` |
| 7 | `/chemical flowsheet commit true` | 设备输运接管 | 聊天返回 `commit mode ON: device models move material, legacy flow pass suspended` | `20-commit-on.png` |
| 8 | 60 RPM 下 reset 后等待 2 s，`/chemical stream` 再 `data get` | flowsheet 自己把 400 g 从 A 送到 B | 设计流量 **200.0 mL/s**、1 component；终态 进料 **0 g**、泵罐 **0 g**、接收 **400.0 g**（质量守恒） | `39-commit-stream.png`、`40-commit-result.png`、`41-feed-after-commit.png` |
| 9 | 右键泵（手持配置手杖） | 泵面板显示服务端状态 | `Tank 0 / 2000 mL`、`Speed 60 RPM`、`Flow budget 10.0 mL/tick`、`Mode: EXTRACT (pull)`、`Signal 0/15` | `42-pump-dashboard.png` |
| 10 | Esc → Save and Quit to Title | 回到标题并保存 | 主菜单 | `43-pause-before-quit.png`、`44-titled-again.png` |
| 11 | 重新进入同一世界 | 保存的状态恢复 | 接收烧杯仍有 400 g 水；`/chemical flowsheet` 重新编译为 `CONVERGED`；`data get` 显示 400.0 g | `45-reentered-persisted.png`、`46-persistence-check.png` |

补充说明：

- 步骤 8 之前曾出现一次错误操作序列（先 commit、再 `flowsheet compile`，而 reset 当时会重建方块导致 block entity 更换），使该会话内 flowsheet 设备引用过期、流股为 0；已在 §9.2 记录并把 `reset` 改为只合并容器内容（`reset_contents`），随后得到上表结果。
- `/chemical stream` 在输运完成后回到 0 mol/s 属正常（网络空闲）；设计流量 200 mL/s 可在 `39-commit-stream.png` 的边行中读到。
- 本交互式会话的每一步都通过 `gui-driver.ps1` 的同一组函数（Focus/SetRect/Click/TypeText/Send-GameCommand/Screenshot）执行。
- **脚本化复跑**：`run-gui-test.ps1` 以同一坐标、同一命令序列完整重跑并通过（15 步、176.5 s、退出码 0），证据在 `tools/gui_test/evidence/client/scripted/`：
  - `11-mass-balance.png`：进料 `contents: []`、接收烧杯 `water mass 400.0`、泵罐空；
  - `12-pump-dashboard.png`：泵面板 `Tank 0 / 2000 mL`、`Speed 60 RPM`、`EXTRACT`；
  - `14-reentered.png` / `15-persistence.png`：保存重进后接收烧杯仍 400.0 g、`/chemical flowsheet` 仍 `CONVERGED`、泵设计流量 `200.0 mL/s`；`latest.log`、`run.json` 同步保存。

## 6 保存重进状态

- 世界（单机集成服务器）执行 `Save and Quit to Title` 后重新进入：
  - 玩家位置/朝向、快捷栏物品保持（`45-reentered-persisted.png`）；
  - 接收烧杯 `water mass 400.0`、进料烧杯空（`46-persistence-check.png`）；
  - `/chemical flowsheet` 重新编译并 `CONVERGED`（调度器状态随会话重建，Holdup 来自世界，符合设计）。
- dedicated server 侧同样验证了“保存 + 进程重启”持久化（§4 第 15 项）。

## 7 双客户端（未自动化，模拟 + 手动清单）

- 本机只有 1 个离线账号（`laoxiaoxu`）与 1 个客户端实例，无法同时开两个真实客户端；且生产客户端连接 dev 专用服务器受 §8.1 阻塞。
- 已做的模拟：`tools/gui_test/ping-server.ps1` 对运行中的 dedicated server 连续做 2 次协议级 SLP 握手（protocol 763，1.20.1），服务器均返回权威状态（版本、0/8 online、MOTD），证明服务端会接受额外连接；成功运行的结果在 `evidence/server/slp-pings.json`（由控制台运行产生；脚本内的 best-effort 探测偶尔受本机 socket 环境干扰，见 §4 第 13 项）。
- 真实双客户端验收按 `tools/gui_test/manual-two-clients.md` 的 10 条清单人工执行；预期核心是同一装置状态被两个客户端看到、`/chemical flowsheet` 对两者报告同一网络。

## 8 未验证项与原因（不伪造）

### 8.1 生产客户端连接 ForgeGradle dev 专用服务器

- 现象：`ch-test` 客户端（Forge **47.4.29**）连 `gradlew runServer`（Forge **47.4.28**）时，服务器日志显示 `Starting new modded impl connection. Found 22 messages to dispatch.` 并发出 22 条注册表同步包；客户端未回 ACK，约 30 s 后 `Failed to connect ... Timed out`，服务器记录 `lost connection: Disconnected`。
- 证据：`evidence/client/06-joining.png`、`10-joined-world.png`、`11b-now.png`（客户端超时界面）、`evidence/client/latest.log`（`Connecting to 127.0.0.1` 后无后续登录日志）、`client-stdout.log`。服务端那 22 条 FML 同步包与 `lost connection: Disconnected` 是运行当时在控制台观察到的；该会话的 `console.log` 随后被后续证据运行覆盖，因此未归档，此处不冒充有存档。
- 原因判断：FML 登录握手阶段版本/通道不匹配（dev server 与生产客户端 Forge 补丁版本不同）。修改 `build.gradle`/`gradle.properties` 以统一 Forge 版本超出本任务范围（只允许改 `tools/gui_test/**` 与本文档），因此**未验证**，改为：专用服务器用 RCON + SLP 自动化验证（§4），GUI 用同一生产客户端 + 复制出来的测试世界验证（§5）。未把该连接失败当作模组 bug。
- 如需补齐：安装与客户端同版本的专用服务器（Forge 47.4.29）或把客户端实例升级到 47.4.28，再执行服务器 + 客户端联机步骤。

### 8.2 两个真实客户端同时在线与客户端间同步

- 未自动化，原因见 §7；用 SLP 模拟 + 手动清单替代，状态标为“未验证”。

### 8.3 其他

- 中文输入法/焦点问题：不切换到 en-US 时，合成按键会被 IME 吞掉（历史记录 `docs/07` §7.10 相同）。本次已用 `WM_INPUTLANGCHANGEREQUEST` + `LoadKeyboardLayout("00000409")` 修复并用 `09-direct-connect-typed.png`（成功键入 `127.0.0.1`）与聊天命令截图证明。**不切换布局的纯中文输入场景未验证**。
- 客户端窗口被抢焦点：Windows 安全中心防火墙提示（`PickerHost`，窗口类 `Shell_SystemDialog`）会置顶并拦截点击，`SetForegroundWindow` 失效；本次通过结束 `PickerHost` 进程关闭提示（或允许防火墙）后恢复。该提示不是游戏窗口（证据 `04-multiplayer-servers.png`）。

## 9 实测发现

### 9.1 flowsheet 泵设计流量受水头门控（300 RPM 不可用）

- 在装置上把泵设为 300 RPM 后，`/chemical flowsheet diagnostics` 报告：
  `INSUFFICIENT_HEAD: pump 'pump@-1,201,-2' head 75000 Pa cannot cover the 200899 Pa discharge drop at 1000.0 mL/s`，设计流量被门控为 0，`/chemical stream` 全为 0。
- 60 RPM 时设计流量 200 mL/s，泵头 15 kPa 覆盖短管压降，输运正常（§5 步骤 8）。与 `FlowsheetSelfTest` 使用 60 RPM 的既有选择一致。
- 建议：`docs/04`/`docs/07` 记录该水力学窗口（300 RPM 泵 + 短管会触发门控），场景/示例默认 60 RPM。

### 9.2 重建方块会让 flowsheet 设备引用过期

- `reset` 若用 `setblock` 重建装置，FlowsheetRun 的设备引用仍指向旧 block entity，`commit` 模式下旧引用与新 BE 脱钩（表现为 flowsheet 不再输运、`data get` 数值异常）。
- 规避：数据包的 `reset` 只 `data merge` 容器内容（`reset_contents`），不重建方块；只有在装置损坏时才用 `build_rig`。GUI 测试先 commit 再 reset 内容，顺序正确后才观测到干净的 400 g 转移。
- 这一点属于 P3.3-MC 的测试前置条件，建议在 `docs/07` 的 GUI/实机测试说明中注明。

### 9.3 其他环境细节

- `options.txt` 必须以无 BOM UTF-8 写入且保留 `onboardAccessibility:false`，否则首次启动会出现辅助功能上手页（`01-main-menu.png`），脚本化点击会落空；`launch-client.ps1`/`run-gui-test.ps1` 已处理（保留键 + 无条件点一次 Continue）。
- `servers.dat` 由 `make-servers-dat.py` 预写 `P3 GUI Server -> 127.0.0.1:25565`；实测该列表项未在 GUI 出现（客户端打开列表时报 `Couldn't load server list: EOFException` 并重写了文件），因此 GUI 实测改用 Direct Connect 输入 `127.0.0.1`（也顺带验证了键盘输入）。预写 `servers.dat` 仅作为便利，不作为验收依据。

## 10 证据索引

```
tools/gui_test/evidence/
  client/                     交互式 GUI 实测（§5、§6）
    01..02 主菜单         03..04 多人界面/防火墙提示     05..11 连接专用服务器失败（§8.1）
    09      Direct Connect 成功键入地址（IME 修复）
    12..14 返回主菜单/世界列表/进入世界
    15..19  reset 命令、flowsheet 概览/设备/边/报告
    20..24  commit 开关、stream/report、compile
    25..31  data get、复位、commit 输运、空闲流股表
    32..34  300 RPM 的 INSUFFICIENT_HEAD 诊断证据
    35..46  暂停/保存退出/重进/持久化、泵面板（42）
    latest.log                 客户端日志（本次）
    latest-scripted.log        脚本化复跑的客户端日志
    client-launch.generated.bat, client-stdout.log, client-window.json, launch-client.out
    scripted/                  run-gui-test.ps1 脚本化复跑（15 步，run.json 记录时序）
  server/                     dedicated server（§4）
    results.json, rcon-transcript.txt, run-server-test.out   最后一次 17/17 硬检查
    slp-pings.json                                          两次模拟客户端握手（控制台运行）
    console.slp-evidence.log                                产生 slp-pings.json 的那次服务器启动
    console.full-run.log                                    早期一次完整服务器运行的详细控制台
    server.properties.used                                  测试用 server.properties
```

说明：`start-server.ps1` 每次启动会重建 `console.log`，最后一次证据运行是 SLP 探测那次，故完整服务器运行控制台保留为 `console.full-run.log`；每次运行的硬检查结果在 `results.json`（失败计数只看该文件）。

## 11 复现命令

```powershell
# 1. 专用服务器 + 场景世界（首次）
powershell -File tools/gui_test/prepare-server.ps1 -Fresh
powershell -File tools/gui_test/start-server.ps1      # 另一个终端；就绪后：
powershell -File tools/gui_test/rcon.ps1 -Command "stop"

# 2. 专用服务器自动化验收（自带启动/停止，17 项硬检查 + SLP best-effort）
powershell -File tools/gui_test/run-server-test.ps1

# 3. GUI 客户端（需要已构建 jar）
.\gradlew.bat jar
powershell -File tools/gui_test/prepare-client-world.ps1 -Force
powershell -File tools/gui_test/run-gui-test.ps1

# 4. 双客户端：先启动服务器，再按 manual-two-clients.md 操作；
#    协议级模拟：powershell -File tools/gui_test/ping-server.ps1 -Count 2
```

## 12 结论

- **GUI 实机通过**：真实客户端窗口内完成启动、进入世界、鼠标右键泵面板、键盘聊天命令、flowsheet 三种视图、commit 模式输运 400 g 物料、保存重进持久化；截图与客户端日志齐全；脚本化复跑同样通过。
- **专用服务器自动化通过**：无客户端时服务端独立输运物料、保存/重启持久化、`/chemical flowsheet` 玩家源限制被如实记录；两次模拟客户端握手成功。
- **未验证项已明确列出原因**（§8），未将失败伪装为通过；其中生产客户端 ↔ dev 专用服务器的 FML 握手超时是唯一阻塞真实“服务器+客户端”组合的环境问题，需要在本任务范围外的 Forge 版本统一后补测。

## 13 P3.4-C 第一条产线真实 GUI 验收（2026-12-05）

本节是 P3.4-C（task-27 完成的 8 设备乙酸乙酯产线）的**真实客户端 GUI 实测**记录；§1–§12 仍为 P3.3 历史记录。
结论：**GUI 实测通过**（产线编译/求解、逐设备 GUI 改参数、commit 输运、参数变化响应、保存重进持久化）；另有
**仅自动化**的对照读数（`ProductionLineSelfTest`）和 **未验证项**（§13.7），失败/限制如实列出。

### 13.1 环境与产物

| 项 | 值 |
| --- | --- |
| 仓库/版本 | `F:\mod\Chemical`，`chemical-1.34.0.jar`（1 379 660 B，含 P3.4-C 产线代码） |
| 客户端 | HMCL `ch-test` 实例，Forge 47.4.29，真实窗口 1280×720（客户区 1258×664，`guiScale=2`） |
| 测试世界 | 独立单机世界 `p3-gui-line`（由 `run/p3_gui_server` 复制；`prepare-server.ps1` + `prepare-client-world.ps1 -Force -SaveName p3-gui-line`） |
| 主脚本 | `run-line-gui-test.ps1`：25 步，630.5 s，退出码 0，`error = null` |
| 主证据 | `tools/gui_test/evidence/line/`：**79 张截图**、`latest.log`、`client-stdout.log`、`run.json`、`world-state.json`、`measurements.json` |
| 补充测量 | `run-line-conversion-check.ps1`：同一产线复位后成对采样单程转化率；`evidence/line/conversion/` 16 张截图 + `run.json` + `world-state-at-quit.json` |
| 清理 | 脚本 `finally` 中关闭客户端并还原 `ch-test/options.txt`、`servers.dat`；实测无残留 java/javaw 进程（§13.9） |

> 读数来源分三类：**GUI 面板本身**（标题/status，参数按钮）、**服务端权威命令**（`/chemical flowsheet|stream`、`/data get`），
> **保存的世界 NBT**（`read_line_save.py` 直接读 region 文件得到 `world-state.json`）。截图是 GUI 操作证据；
> 数值以命令输出和存档提取为准，避免从截图臆读。
> 说明：主运行的 `world-state.json` 是在主运行客户端退出后立即提取的；随后同一个世界被补充测量复用，所以
> 再次对现存 `saves/p3-gui-line` 运行 `read_line_save.py` 会得到补充运行的末期状态（`conversion/world-state-at-quit.json`），
> 两份 JSON 分别对应各自的运行，不会互相覆盖。

### 13.2 产线布景（8 方块 / 8 条边）

场景由 `tools/gui_test/scenario/datapack/` 的 `build_line.mcfunction` 搭建（在世界加载时一次性调用），
装料/参数由 `reset_line.mcfunction` 用 **`data merge block`** 写入——**不重建方块**，因此已编译 flowsheet
的设备引用不会失效（P3.3 §9.2 的教训）。

| 位置（x y z） | 方块 | 作用 | 关键设置 |
| --- | --- | --- | --- |
| 8 201 -2 | `chemical:process_tank` | 原料罐（10000 mL） | 8000 mL 新鲜液，20 ℃ |
| 8 201 -3 | `chemical:pump[facing=south,extract=true]` | 进料泵 | 20 RPM（GUI 后改 50） |
| 9 201 -3 | `chemical:process_heater` | 进料加热器 | 5000 W |
| 9 202 -3 | `chemical:cstr_reactor` | CSTR（4000 mL） | 目标 80 ℃、控制器 50 kW |
| 9 202 -2 | `chemical:flash_drum` | 真空闪蒸（2000 mL） | 20 ℃、5.7 kPa（GUI 后 5.0 kPa） |
| 8 202 -2 | `chemical:pump[facing=east,extract=true]` | 回收泵（闪蒸液→原料罐） | 60 RPM |
| 9 203 -2 | `chemical:heat_exchanger` | 部分冷凝器（HX） | 冷却剂 5 ℃、1.0 L/s、UA 150→200 W/K |
| 10 203 -2 | `chemical:process_tank` | 产品罐（10000 mL） | 空 |

边（编译器实际报告，`28-flowsheet-devices.png`、`30-flowsheet-report.png`）：
原料罐→进料泵→加热器→CSTR→闪蒸；闪蒸 up（气相）→HX→产品罐；闪蒸 west（液相）→回收泵→原料罐。
`/chemical flowsheet report`：`devices=8 (6 vessel, 2 pump, 0 pipe, 0 jacket) edges=8`、`status=CONVERGED`。

装料基准与 `ProductionLineSelfTest` 相同（`line_charge.py`）：原料罐 8000 mL、乙醇:乙酸摩尔比 1:3、
H₂SO₄ 5 g/46 g 乙醇；CSTR 3000 mL **80 ℃ 平衡液**（x_ethanol=0.92475，产线可从平衡态直接启动，闪蒸不会单相）。
合计乙醇 34.8905 mol、酯 11.7619 mol（含催化剂 11051.17 g；不含催化剂 10553.8 g，与自检日志一致）。

### 13.3 GUI 操作与实测结果

所有“打开设备界面”都是真实鼠标右键（手持配置手杖/空手），参数修改是真实左键点击界面上的 `-`/`+`/滑条；
聊天仅用于 `/tp`、`/data get`、`/chemical`、`/function` 这些模组/原版命令。设备视点/按钮坐标见
`run-line-gui-test.ps1` 顶部常量（1280×720、guiScale=2 下实测）。

| 步骤 | 证据 | 实测 |
| --- | --- | --- |
| 启动客户端→主菜单→世界列表→进入 `p3-gui-line` | `01`–`03` | 正常进入，世界加载后数据包搭出产线并置玩家于观察位 `05-line-vantage.png` |
| 打开原料罐/产品罐（`Process Tank`，只读） | `06`、`23` 系 | 界面打开，`Status: idle`（罐无参数） |
| 打开进料泵/回收泵仪表盘 | `08`、`10` | 真实仪表盘：`Tank 0/2000 mL`、`Speed 20 RPM`（进料）/`60 RPM`（回收）、`Flow budget 3.3 / 10.0 mL/tick`、`EXTRACT` |
| CSTR `Temperature` `+` 一次 | `12`→`13`→`15` | `/data get` 确认 `target_temperature_c: 85.0d`（80→85 ℃） |
| CSTR `-` 一次 | `16`→`17`→`18` | `/data get` 确认 `target_temperature_c: 80.0d` |
| 闪蒸 `Pressure` `-` 一次 | `19`→`20`→`21` | `/data get` 确认 `pressure_pa: 5000.0d`（5.7→5.0 kPa） |
| HX `UA` `+` 一次 | `22`→`23`→`24` | `/data get` 确认 `ua_w_per_k: 200.0d` |
| 打开加热器界面 | `25` | `Process Heater`、`Heat duty` 行、`Status: heating` |
| `/chemical flowsheet` 四种视图 + `/chemical stream` | `27`–`32` | 8 设备/8 边、`CONVERGED iterations=1 residual=0.00`；observe 模式设计流量可见 |
| `/chemical flowsheet commit true` | `33` | 聊天返回 `commit mode ON: device models move material, legacy flow pass suspended` |
| 输运观察（commit 后 ~10/55/100 s） | `34`–`45` | 进料设计 61.2 mL/s；闪蒸气相/液相边分别为 30.6/30.6 mL/s 设计；产品罐逐次增重（§13.4） |
| 改参数观察：CSTR 80→85 ℃（GUI） | `46`–`49` | 8 s 后 `/data get` 实测 `84.9999 ℃`，`chemical stream` 重新求解；先改回 80 ℃ |
| 改参数观察：进料泵 20→50 RPM（GUI 滑条） | `52`–`56` | 界面显示并 `/data get` 确认 `speed_rpm: 50`；设计流量 61.2→**166.7 mL/s**，闪蒸设计 30.6→83.3 mL/s |
| Esc→Save and Quit to Title→重进 | `68`–`71` | 正常保存并重新进入 |
| 重进后持久化 | `72`–`78` | `/chemical flowsheet` 重新编译 `CONVERGED`；产品/CSTR/原料罐内容与保存前一致；泵 50 RPM、闪蒸 5000 Pa、HX 200 W/K 均在 |
| 退出 | `79` | 回到标题画面，随后关闭客户端；无残留 java 进程 |

### 13.4 关键读数（GUI 运行）

“GUI 实测”= 上述真实客户端运行 + `/data get`/`/chemical` 输出 + 存档提取；“仅自动化”= 自检日志，未在 GUI 上观测。

| 指标 | 数值 | 来源/证据 |
| --- | --- | --- |
| 设备/边/求解 | **8 设备（6 vessel、2 pump）、8 边、CONVERGED，iterations=1，residual=0.00** | GUI：`30-flowsheet-report.png` |
| CSTR 温度（运行中） | **79.9999 ℃**（目标 80；`38/42/45` 均为 79.9999） | `/data get block 9 202 -3 container(.temperature)`，证据 `38/42/45/64` |
| CSTR 温度（GUI 改 85 ℃ 后） | **84.9999 ℃**（8 s 内到位）；改回 80 ℃ 后保存为 80.0 | `47`→`48`，`50`→`51`；`world-state.json` |
| 单程转化率 Xsp（GUI 成对采样，全混近似） | **0.803（t+10 s）/ 0.779（t+25 s）/ 0.752（t+40 s）** | 补充运行 `conversion/c05,c06 / c08,c09 / c11,c12`；`measurements.json` |
| 单程转化率（仅自动化对照） | 0.7329 | `ProductionLineSelfTest`，`tools/logs/selftest.log` |
| 补充运行退出存档（GUI 运行，存档提取） | **Xsp=0.7321、Xov=0.4255、产品 488.8 g、纯度 88.58 wt%** | `conversion/world-state-at-quit.json` |
| 全流程总转化率 Xov（GUI 期终库存法） | **0.8412**（酯生成 29.349 mol / 初始乙醇 34.891 mol，选择性 0.9993） | `world-state.json`（region NBT） |
| 闪蒸分流 β（气相摩尔分率） | **0.203（commit 后）/ 0.191（约 15 s）/ 0.130（约 96 s）**，5.0 kPa、20 RPM；改泵速 50 RPM 后 **0.047** | `/chemical stream` 边流量：`34/36/43/55`；`measurements.json` |
| 闪蒸 β（补充运行） | 0.047（约 40 s，5.7 kPa、20 RPM） | `conversion/c14-stream-40s.png` |
| 产品罐质量（累计） | **2530.18 g**（酯 2180.76 g，水 199.20 g，乙醇 150.22 g） | 存档提取 `world-state.json`；进度截图 `35/37/44/57` 依次 139.6→557.0→1445.5→2347.0 g |
| 产品纯度（质量） | **86.19 wt%**（酯/总质量）；截图 `57` 当时 86.0 wt% | `world-state.json` / `measurements.json` |
| 参数持久化 | 进料泵 50 RPM、闪蒸 5000 Pa、HX UA 200 W/K、加热器 5000 W、CSTR 目标 80 ℃ | 重进后 `76/77/78` + `world-state.json` |

说明：β 随时间/压力/组成变化，不是常数；上表把每个观测点及条件分开列，便于复核。

### 13.5 单程转化率的成对采样（补充运行）

主运行末期的 `feed x_ethanol=1.61 mol%`、`CSTR x_ethanol=1.24 mol%` 按 `1-x_out/x_in` 只给出 0.226——那时刻
批式原料罐已被回流液稀释（进料泵又改到 50 RPM），**不代表产线设计点**，因此另跑了一次 40 s 的补充测量
（`run-line-conversion-check.ps1`，同样真实客户端 + 复位 + commit）：

```
Xsp ≈ 1 - x_ethanol(CSTR holdup) / x_ethanol(feed tank)     （CSTR 全混，出口=持留组成）
t+10 s: 0.22099 / 0.04351 -> 0.803
t+25 s: 0.18037 / 0.03990 -> 0.779
t+40 s: 0.14724 / 0.03657 -> 0.752
```

三次成对采样都是 GUI 运行中的 `/data get` 截图（见 13.8），趋势（随原料罐稀释而下降）与自检的 0.733 同量级。
补充运行退出时再从存档提取（`conversion/world-state-at-quit.json`，比 40 s 采样稍晚）：**Xsp=0.7321、
Xov=0.4255、产品 488.8 g/纯度 88.58 wt%**，与自检的 0.7329/0.4143/88.74 wt% 基本一致——这同时交叉验证了
“截图转录 + 全混近似”和自检两条独立路径。
（主运行 0.226 的数值也保留在 `world-state.json` 的 `single_pass_conversion_estimate`，仅作末期记录，不作验收读数。）

### 13.6 与自动化自检的对照（仅自动化，不是 GUI）

`tools/logs/selftest.log`（`ProductionLineSelfTest.run`，6 条线并行自检）的主线读数：
`Xsp=0.7329、Xov=0.4143、S=1.0002、P=88.74 wt%、product=435.5 g、flashP=5.67 kPa、β=0.058、T=80.00 ℃`
（100 s 窗口、20 RPM、自检装料）。本次 GUI 运行窗口更长且中途改过参数（5.0 kPa、UA 200、末段 50 RPM），
因此不要求数值相等，只作同量级对照：Xsp 0.75–0.80 vs 0.733、纯度 86.2 vs 88.7 wt%、总转化 84.1%（更长时间）。

### 13.7 未验证项、限制与观察到的缺陷（不伪造）

> **P3.4-D 修复与 §14 复测**：下列第 1–3 项（客户端 metrics/diagnostics 为空、参数行无当前值、泵滑条 50 RPM 量化）
> 已由 task-30（commit `e66a583`）修复，并在 §14 用真实客户端复测通过；本节保留 §13 当时的观测记录，
> 供对照“修复前 → 修复后”。第 4–8 项仍然有效。

1. **`ProcessScreen` 的实时 metrics/diagnostics 面板在客户端为空**（真实 GUI 缺陷）：
   截图 `12-cstr-gui.png`、`19-flash-gui.png`、`22-hx-gui.png` 只有标题和 `Status: running/flashed/cooling`，
   没有温度/压力/转化等 metrics。代码依据：`ContinuousProcessBlockEntity.getUpdateTag()` 把 `metrics`/
   `diagnostics` 放进同步 tag，但 `load()` 只恢复 `container`/`settings`/`status`，不恢复这两个字段，所以
   `ProcessScreen.render()` 的 metrics 循环在客户端总是空。**本任务范围不允许改 Java**，因此没有修复；
   所有数值改用 `/data get`、`/chemical stream` 与存档提取，GUI 只证明真实操作路径。
2. **参数按钮不显示当前值**：ProcessScreen 的参数行只有参数名与 `-`/`+`，数值只能通过点击后的
   `/data get block ... settings` 确认（本节所有改动均如此验证）。
3. **泵仪表盘滑条显示量化**：进料泵实际 20 RPM 时，滑条自身标签显示 `Speed 0 RPM`（滑条按 50 RPM 步进量化），
   同屏状态行为 `Speed 20 RPM`；用滑条改到 50 RPM 后两者一致。见 `52-feed-pump-dashboard-20rpm.png`。
   这是 GUI 显示 quirk，不影响实际生效值（`/data get speed_rpm` 验证）。
4. **主运行末期单程转化率 0.226 不代表设计点**（见 §13.5）；验收用的是补充运行的 0.752–0.803。
5. **专用服务器未在本次重跑 P3.4-C 产线**：本次是 GUI 单机验收，世界虽然来自 `run/p3_gui_server` 的复制，
   但没有重新启动 dedicated server 验证产线在无客户端下的行为。P3.3 的专用服务器结论（§4）不能直接外推到产线，
   标记为**未验证**。
6. **两个真实客户端同时在线**仍受 `ch-test` 单实例限制（§7 同结论），未验证。
7. zh-CN 键盘输入法问题不变：仍通过 `WM_INPUTLANGCHANGEREQUEST` 切 en-US 后输入命令（§8.3）。
8. 产线的 `protective_coating` 内容注册由 task-27/P3.4-C 完成；本次 GUI 验收只到产品罐里的乙酸乙酯，
   **没有**在 GUI 里制作 protective_coating 或验证其配方（未验证）。

### 13.8 证据索引

```
tools/gui_test/evidence/line/
  01..03          启动/世界列表/进入世界
  04..05          reset_line 后、产线观察位
  06..11          原料罐、进料泵(20 RPM)、回收泵(60 RPM) 界面；关闭后回到世界
  12..18          CSTR 界面 → +5 ℃ (15 显示 target 85.0) → -5 ℃ (18 显示 80.0)
  19..21          闪蒸界面 → 压力 - (21 显示 5000 Pa)
  22..24          HX 界面 → UA + (24 显示 200 W/K)
  25..26          加热器界面
  27..32          flowsheet 概览/设备/边/report/diagnostics、stream（observe）
  33..35          commit ON、commit 后 stream、产品罐 t0（已 139.6 g）
  36..45          commit 后 ~15/55/100 s 的 stream、产品罐、原料罐、CSTR 温度/持液
  46..51          CSTR GUI 改 85 ℃ → 实测 84.9999 ℃ → 改回 80 ℃
  52..56          进料泵 GUI 20→50 RPM、stream/report（设计 166.7 mL/s）
  57..67          末期产品/ CSTR / 原料罐 / 闪蒸 / HX / 泵罐 / 温度 / 参数（/data get）
  68..79          暂停、保存退出、重进、重进后 flowsheet 与持久化、最终退出
  latest.log / client-stdout.log / run.json / world-state.json / measurements.json
  conversion/
    c01..c04        启动、进入、reset、commit
    c05..c07        t+10 s 原料罐/CSTR 组成 + 温度
    c08..c10        t+25 s 同上
    c11..c14        t+40 s 同上 + stream
    c15..c16        暂停/保存退出
    latest.log / run.json / world-state-at-quit.json
```

`run.json` 记录 25 步时间轴（630.5 s，`error=null`）；`world-state.json` 是主运行**最终保存**的 8 个 block entity
（容器/温度/settings/speed_rpm，来自 region 文件而不是截图）；`measurements.json` 汇总 §13.4/§13.5 的派生数值与来源截图。

### 13.9 复现与清理

```powershell
# 1. 用当前场景数据包刷新测试世界（复用已生成的 p3_gui_server 世界，不启动服务器）
powershell -File tools/gui_test/prepare-server.ps1
powershell -File tools/gui_test/prepare-client-world.ps1 -Force -SaveName p3-gui-line

# 2. 真实 GUI 验收主运行（约 10.5 min，结束时自动关闭客户端并写 run.json）
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-line-gui-test.ps1

# 3. 单程转化率补充测量（可选，约 3.5 min）
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-line-conversion-check.ps1

# 4. 从存档提取世界状态 / 汇总读数（客户端必须已退出）
python tools/gui_test/scenario/read_line_save.py --save "D:\hmcl\.minecraft\versions\ch-test\saves\p3-gui-line" --out tools/gui_test/evidence/line/world-state.json
python tools/gui_test/scenario/measure.py --evidence tools/gui_test/evidence/line
```

清理：主运行/补充运行结束均由脚本 `stop-client.ps1` 关闭客户端，并在 `finally` 中把 `ch-test/options.txt`
与 `servers.dat` 从各自的 `*.p3-gui-backup`（`launch-client.ps1` 首次修改前的原始文件）还原；本次验收结束后
另行确认两个文件哈希与备份一致、无残留 `java` 进程，备份文件保留在原处。`launch-client.ps1` 每次启动会重新
固定测试用 options（guiScale=2 等），下一次运行不受还原影响。

### 13.10 结论

- **GUI 实测通过**：真实客户端内完成 8 设备产线的 flowsheet 编译/求解、逐设备 GUI 参数修改（CSTR 温度、泵 RPM、
  闪蒸压力、HX UA、加热器界面）、commit 输运、产品罐增重、参数变化响应（CSTR 85 ℃、泵 50 RPM）以及保存退出重进
  的持久化；截图/日志/run.json/存档提取齐全。
- **仅自动化**：`ProductionLineSelfTest` 的 Xsp=0.7329、纯度 88.74 wt% 等作为同量级对照，不声称在 GUI 中逐位复现。
- **未验证/缺陷**：ProcessScreen 客户端 metrics 面板为空（代码缺陷，超出改动范围）、参数按钮无读数、泵滑条显示量化、
  专用服务器未重跑产线、双客户端/涂层配方未验证——均在上文列明原因，未把未观测到的结果写成通过。

## 14 P3.4-E ProcessScreen / 泵滑条 GUI 复测（2026-12-05）

本节复测 task-30（P3.4-D，commit `e66a583`）修复的三项客户端 GUI 缺陷：§13.7 第 1–3 项
（metrics/diagnostics 不同步、参数行不显示当前值、泵 RPM 滑条 50 RPM 量化）。结论：**三项均 GUI 实测通过**。

### 14.1 复测环境与修复内容

| 项 | 值 |
| --- | --- |
| 修复提交 | `e66a583` P3.4-D: client panel sync, parameter value labels, 1-RPM pump slider quantization |
| 修复 1 | `ContinuousProcessBlockEntity.load()` 从同步 tag 恢复 `metrics`/`diagnostics`，客户端 `ProcessScreen` 右栏不再空白 |
| 修复 2 | `ProcessScreen` 参数行按钮文本带当前值（`ProcessMenu.parameterLabel`），面板改为 300×176 GUI、每 `containerTick` 刷新 |
| 修复 3 | 泵 RPM 滑条改为 1 RPM 量化（`round(value * 1200)`），20 RPM 时图标与标签都显示 20（原按 50 RPM 量化、20 显示 0） |
| 部署 jar | `ch-test/mods/chemical-1.34.0.jar`，**1 387 068 B**，SHA-256 `F07E524525FD052D0019A542939B8EF7ED39698121D253E50A1AA03B47EC61A7`（与 `build/libs` 同一文件；脚本 `-SkipJarUpdate`，不再替换部署 jar） |
| 测试客户端 | HMCL `ch-test`，Forge 47.4.29，窗口 1280×720（客户区 1258×664，`guiScale=2`） |
| 测试世界 | `p3-gui-line`（§13 的产线世界）。任务描述中的“p3-gui-test 产线”指 ch-test 实例里的产线测试世界；现存 `p3-gui-test` 存档仍是 P3.3 的容器→泵→容器旧装置，没有 ProcessScreen 设备，因此实际进入 `p3-gui-line`（世界列表见 `r02-world-list.png`） |
| 复测脚本 | `tools/gui_test/run-line-panel-reverify.ps1`：11 步、218.1 s、退出码 0、`error=null` |
| 证据 | `tools/gui_test/evidence/line/reverify/`：**27 张截图** + `latest.log` + `run.json` |

说明：客户端语言为中文（还原后的 `options.txt` 为 `lang:zh_cn`；`launch-client.ps1` 里写的 `language:en_us`
并不是 Minecraft 实际使用的 `lang` 键，所以本次标签显示为中文）。数值与单位不受影响，下文同时给出面板原文与数值。

### 14.2 复测操作与截图

所有操作均为真实客户端窗口的鼠标/键盘：右键设备打开面板、左键点面板上的 `-`/`+`；聊天仅用于 `/tp`。
新面板（300×176 GUI）在 1258×664 物理客户区下的按钮坐标为：行中心 y=226/270/314，`-` 中心 x=570，
`+` 中心 x=614（脚本内已注明）。

| 步骤 | 证据 | 实测 |
| --- | --- | --- |
| 启动、世界列表、进入产线世界 | `r01`–`r04` | 世界列表第一项为 `p3-gui-line`；进入后置于产线观察位 |
| CSTR 面板 | `r05-cstr-panel.png` | 标题“连续搅拌反应釜”；参数行 **`温度: 80 C`**；右栏 `状态: running` + **11 行 metrics**（`outlet_mol_s 1.0814`、`temperature_k 353.15`、`feed_mol_s 1.0818`、`target_k 353.15`、`catalyst_g 137.10`、`heat_capacity_j_k 8775.2`、`duty_w 5708.8`、`feed_k 324.84`、`reactions 1`、`holdup_mol 52.2583`、`pressure_kpa 101.3`）；诊断区“无诊断信息”（健康设备按设计为空） |
| CSTR 参数 `+` 一次 | `r06-cstr-label-85.png` | 参数行实时变为 **`温度: 85 C`**；`target_k` 变 358.15、`temperature_k` 从 353.15 向 354.40 上升、`duty_w` 变 3891.3 —— 标签与 metrics 同时刷新 |
| CSTR 参数 `-` 一次 | `r07-cstr-label-80.png` | 恢复 `温度: 80 C`，metrics 回到 353.15 |
| 闪蒸面板 | `r09-flash-panel.png` | 标题“闪蒸罐”；两行参数 **`温度: 20 C`**、**`压力: 5.7 kPa`**；`状态: flashed`；**11 行 metrics**（`vapour_fraction 0.0492`、`feed_mol_s 1.08136`、`liquid_mol_s 1.02820`、`vapour_mol_s 0.05317`、`pressure_kpa 5.7`、`z_ethanol 0.1466`、`y_ethanol 0.2863`、`x_ethanol 0.1378`、`x_ester 0.1666`、`nonvolatile_mol_s 0.61061`、`temperature_k 293.15`）；诊断区“无诊断信息” |
| 闪蒸压力 `+` 一次（10.7 kPa 超压） | `r10-flash-diagnostic.png` | 参数行变 **`压力: 10.7 kPa`**；`状态: error`；诊断区出现 **2 行非空诊断**：`FLASH_SINGLE_PHASE: isothermal flash at T = 293.1500 K, P = 10700.0 Pa is subcooled liquid` 与 `feed: T=353.15 K, z(ethanol)=0.1466, flow=1.0814 mol/s, non-volatile=0.6106 mol/s` |
| 闪蒸压力 `-` 一次 | `r11-flash-recovered.png` | 恢复 `压力: 5.7 kPa`、`状态: flashed`、11 行 metrics、诊断区回到“无诊断信息”（可恢复，不是永久错误态） |
| HX 面板 | `r13-hx-panel.png` | 标题“管壳式换热器”；三行参数 **`冷却水温度: 5.0 C`**、**`冷却水流量: 1.00 L/s`**、**`传热系数 UA: 150 W/K`**；`状态: cooling`；7 行 metrics（`duty_w 15.4`、`hot_in_k 293.15`、`hot_out_k 289.83`、`cold_in_k 278.15`、`cold_out_k 278.15`、`ua_w_per_k 1.2`、`coolant_l_s 1.00` 等） |
| 进料泵仪表盘（20 RPM） | `r15-pump-20rpm.png` | 状态行 **`转速: 20 RPM`**（`/ 3.3 mL/tick`、`有效 20 RPM`）与滑条标签 **`转速: 20 RPM`** 一致（修复前滑条标签会显示 0 RPM） |
| Esc→Save and Quit to Title→重进 | `r17`–`r20` | 正常保存并重新进入同一世界 |
| 重进后 CSTR 面板 | `r21-cstr-panel-after-reentry.png` | 立即打开：`温度: 80 C`、`状态: running`、**metrics 仍为 11 行**（与保存前一致）、诊断区“无诊断信息”——保存重进后面板同步仍有效 |
| 重进后 CSTR `+`/`-` | `r22`、`r23` | 温度标签 80→85→80 C、metrics 刷新；截图与保存前 r06/r07 逐字节一致（固定步长 + 相同 2 s 采样时刻的确定性结果） |
| 重进后泵仪表盘 | `r25-pump-20rpm-after-reentry.png` | 状态行与滑条标签仍均为 **20 RPM**（泵速持久化） |
| 退出 | `r27` | 回到标题画面，客户端由脚本关闭 |

### 14.3 三项修复的实测结论

| 修复项 | 修复前（§13.7） | 本次实测 | 证据 | 结论 |
| --- | --- | --- | --- | --- |
| metrics/diagnostics 客户端同步 | 面板右栏只有 `Status`，无任何指标/诊断 | CSTR 11 行、闪蒸 11 行、HX 7 行 metrics 全部非空；闪蒸超压时诊断区 2 行 `FLASH_SINGLE_PHASE…`；恢复后回到“无诊断信息”；保存重进后 CSTR 仍有 11 行 | `r05`、`r09`、`r10`、`r13`、`r21` | **通过** |
| 参数行显示当前值 | 只有参数名（Temperature/Pressure/…），数值要看 `/data get` | `温度: 80 C`→`85 C`→`80 C`；`压力: 5.7 kPa`→`10.7 kPa`→`5.7 kPa`；HX `5.0 C / 1.00 L/s / 150 W/K`；点击后即时刷新 | `r05`–`r07`、`r09`–`r11`、`r13` | **通过** |
| 泵滑条 20 RPM 显示 | 实际 20 RPM 时滑条标签 `Speed 0 RPM` | 状态行 `转速: 20 RPM` 与滑条标签 `转速: 20 RPM` 一致；重进后仍一致 | `r15`、`r25` | **通过** |

补充验证（保存重进）：CSTR 面板在重进后仍有完整 metrics/参数值（`r21`），泵 20 RPM 两处显示仍一致（`r25`），
且重进后的 CSTR `+`/`-` 面板与保存前同一时刻逐字节一致（`r22/r23` vs `r06/r07`）——固定步长模拟的确定性副作用，
不是截图复用。

### 14.4 限制与未验证项（不伪造）

1. **健康设备的诊断区按设计为空**：显示“无诊断信息”；本次用真实错误路径（闪蒸压力 +5 kPa→10.7 kPa，高于泡点）
   触发非空诊断，随后 `-` 恢复 5.7 kPa 并确认设备恢复。未把健康状态伪装成错误。
2. **泵 20 RPM 是场景复位值**，本次没有用滑条改速再改回：合成鼠标在 `guiScale=2` 下每个物理像素约 3.49 RPM
   （滑条 172 GUI px 对应 1200 RPM），无法精确点在 20 RPM（只会落到 17 或 21），因此“设为 20”以产线泵的实际
   设置值 20 RPM 与状态行/滑条标签一致为准；没有做 20→x→20 的像素级 GUI 往返。
3. **面板高度上限**：`ProcessScreen` 最多绘制 `imageHeight-38` 以上的 metrics 行（本次 CSTR/闪蒸各 11 行、HX 7 行，
   都完整显示）；未来 metrics 条目更多时会被截断，这是当前布局限制。
4. **客户端语言为 zh_cn**：还原后的 `options.txt` 是 `lang:zh_cn`，而 `launch-client.ps1` 固定的是 `language:en_us`
   （不是 MC 的 `lang` 键），所以本次截图是中文标签。数值/单位/功能不受影响；若需要英文截图需先修正该键。
5. **旧脚本坐标**：`run-line-gui-test.ps1` 的 ProcessScreen 点击坐标是按 P3.4-D 前的 220×166 面板录制的；用修复后的
   jar 复跑完整 §13 流程前需要更新面板坐标（新面板为 300×176，`-`/`+` 中心 x=570/614，行中心 y=226/270/314）和
   泵的目标值（1 RPM 量化后合成点击无法精确给 50 RPM）。本次新增的 `run-line-panel-reverify.ps1` 已使用新坐标。
6. 专用服务器、双客户端、`protective_coating` 配方仍未验证（同 §13.7 第 5–8 项），本任务只做 GUI 复测。

### 14.5 证据索引

```
tools/gui_test/evidence/line/reverify/
  r01-main-menu.png                     r02-world-list.png（p3-gui-line 第一项）
  r03-world-loaded.png                  r04-line-vantage.png
  r05-cstr-panel.png                    r06-cstr-label-85.png       r07-cstr-label-80.png
  r08-cstr-closed.png
  r09-flash-panel.png                   r10-flash-diagnostic.png    r11-flash-recovered.png
  r12-flash-closed.png
  r13-hx-panel.png                      r14-hx-closed.png
  r15-pump-20rpm.png                    r16-pump-closed.png
  r17-pause-menu.png                    r18-title-screen.png
  r19-world-list-reentry.png            r20-reentered.png
  r21-cstr-panel-after-reentry.png      r22-cstr-panel-85-after-reentry.png
  r23-cstr-panel-80-after-reentry.png   r24-cstr-closed-after-reentry.png
  r25-pump-20rpm-after-reentry.png      r26-pump-closed-after-reentry.png
  r27-title-screen-final.png
  latest.log / run.json（11 步、218.1 s、error=null、jar SHA-256）
```

复现：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-line-panel-reverify.ps1`
（脚本使用已部署的 jar，不覆盖 `mods/`；结束时关闭客户端并还原 `options.txt`/`servers.dat`）。

### 14.6 结论

- **三项修复均 GUI 实测通过**：面板 metrics/diagnostics 非空且可触发/恢复真实诊断；参数行显示并实时刷新当前值；
  泵 20 RPM 时状态行与滑条标签都显示 20。
- **保存重进通过**：重进后 CSTR 面板仍有完整 metrics/标签，泵 20 RPM 两处显示一致。
- **证据**：`evidence/line/reverify/` 27 张截图 + 日志 + `run.json`（jar B=1 387 068、SHA-256 `F07E…61A7`）；
  无残留 java；`options.txt`/`servers.dat` 已还原；未改 Java/数据/资源。

## 15 P3.4-H 专用服务器产线端到端验收（无客户端，2026-12-05）

> **P3.4-J 更新（task-35）**：`/chemical flowsheet`、`/chemical stream`、`/chemical flowsheet commit <bool>`
> 现已支持控制台/RCON（无玩家命令源）；**§16** 已用同一 dedicated-server 产线复测并实测通过
> 8 设备/8 边/CONVERGED、commit true 与 150 s 输运/产品增重。本节 §15.4/§15.8 的“控制台无法执行”与
> “commit 输运未验证”是 task-35 之前的历史限制，保留供对照，以 §16 为准。

本节是 P3.4 产线的**专用服务器（gradlew runServer）端到端验收**，全程没有图形客户端。
结论：**已实测通过的部分**为产线在 dedicated server 世界中的加载/装料/参数、120 s 无客户端运行、保存 + 重启恢复、
两次 SLP 模拟客户端；**未验证**的是 `/chemical flowsheet`（CONVERGED/8 边）与 commit 输运/产品罐增重——这两项是
**玩家命令源 + 准星**依赖的，专用服务器控制台没有玩家（本次实测到“A player is required to run this command here”），
而任务要求不使用客户端，因此不能伪造。为覆盖产线物理/守恒，另跑了同一 dedicated server 上的**自动化自检线**
（`ProductionLineSelfTest`，仅自动化，非 datapack 世界），其结果单独列出。

### 15.1 结果速览

| 项目 | 结果 | 证据 |
| --- | --- | --- |
| dedicated server 启动 + Chemical 加载 | **PASS** | `console.leg-a.log` |
| 场景数据包 `file/p3_gui_test` | **PASS**（4 个 datapack，含本场景） | `rcon-transcript.txt` |
| P3.4 产线 8 个 block entity 加载 | **PASS（8/8）** | `results.json` / `transcript` |
| 原料罐装料（8000 mL 新鲜液） | **PASS**：8038.18 g（乙醇 1563.313 g、乙酸 6113.107 g、硫酸 361.760 g） | `data get` |
| CSTR 装料 / 温度 | **PASS**：3012.993 g，80.00 ℃，酯 1036.338 g，水 211.949 g | `data get` |
| 闪蒸/HX/加热器/泵参数 | **PASS**：闪蒸 20 ℃ / 5.7 kPa；HX UA 150 W/K、5 ℃ / 1.0 L/s；加热器 5000 W；泵 20/60 RPM | `data get settings` |
| 产品罐初始 | **PASS**：0.000 g | `data get` |
| 无客户端运行 120 s（固定步长） | **INFO**：游戏时间前进 ~2422 tick，线世界内容漂移 **0.000000 g**（observe 模式，commit 未开启；见 §15.4） | `results.json` timeline |
| 保存 + 完整重启恢复 | **PASS**：原料 8038.180→8038.180 g、CSTR 3012.993→3012.993 g、产品 0→0 g、T 80.00→80.00 ℃、闪蒸压力/泵速恢复 | `console.restart.log` |
| 2 次 SLP 模拟客户端（1.20.1） | **PASS**：2/2 握手，0/8 online，MOTD 正确 | `slp-pings.json` |
| 控制台 `/chemical flowsheet`（8 设备/CONVERGED） | **未验证**：控制台被拒绝（`A player is required ...`），无客户端无法读取 flowsheet 状态 | `rcon-transcript.txt` |
| 控制台 `/chemical flowsheet commit true` + 输运/产品增重 | **未验证**：同样需要玩家准星；120 s 内 product=0 g（observe 不写世界） | `rcon-transcript.txt` |
| 自动化自检线（dedicated server，仅自动化） | **PASS（产线段 0 失败）**：Xsp=0.7069、Xov=0.4076、product=266.0 g、P=92.76 wt%、非催化 C/H/O/S + 质量守恒 12 条 PASS、save/reload 3 条 PASS | `selftest-console.log` |

运行参数：level `p3_gui_line_server`，游戏端口 25566、RCON 25576，脚本
`tools/gui_test/run-server-line-test.ps1`（37 项检查：34 PASS / 2 INFO / 1 UNVERIFIED / **0 FAIL**，退出码 0）。
服务端是当前 checkout 的 Forge dev 构建（`gradle.properties` `mod_version=1.35.0`，Forge 47.4.28）；客户端证据
§13/§14 用的是部署到 `ch-test` 的 `chemical-1.34.0.jar`，两者是不同构建产物，这一点在比较读数时需注意。

### 15.2 方法：Leg A（datapack 产线，RCON）

`prepare-server.ps1 -Fresh -LevelName p3_gui_line_server -Port 25566 -RconPort 25576` 生成隔离世界并安装
`scenario/datapack`；`start-server.ps1` 启动 `gradlew runServer` 并等待 `Done (` + RCON。世界加载函数
`p3_gui_test:load` 在数据包中调用 `build_line`，八个方块由场景函数放置、`reset_line` 用 `data merge` 写入装料/参数
（不重建 BE）。随后 RCON 依次读取：

- 8 个 block entity 的完整 NBT/`container`/`settings`/`speed_rpm`；
- `time query gametime`（证明 120 s 窗口内服务器在推进）；
- `/chemical flowsheet`、`/chemical flowsheet commit true`、`/chemical stream`（预期玩家源拒绝，原样记录）；
- `save-all flush` → `stop` → 重启 → 再读一遍 8 个 BE；
- `ping-server.ps1 -Count 2`（协议 763，1.20.1，两次 SLP）。

脚本用 `Wait-GradleQuiet` 在其它代理的 `gradlew compileJava/test` 结束后才开始 `runServer`，**不 kill 其它 java**；
结束时通过 RCON `stop` 关闭自己启动的服务器，若仍有端口监听只停止本测试端口（25566）的属主进程。

### 15.3 产线设备与装料读数（Leg A）

| 设备 | 位置 | block entity | 读数 |
| --- | --- | --- | --- |
| 原料罐 | 8 201 -2 | `chemical:continuous_process` | 8038.18 g：乙醇 1563.313 g、乙酸 6113.107 g、硫酸 361.760 g，20 ℃ |
| 进料泵 | 8 201 -3 | `chemical:pump` | `speed_rpm=20`，EXTRACT |
| 加热器 | 9 201 -3 | `chemical:continuous_process` | `heat_duty_w=5000` |
| CSTR | 9 202 -3 | `chemical:continuous_process` | 3012.993 g，80.00 ℃：乙醇 44.093、乙酸 1585.018、乙酸乙酯 1036.338、水 211.949、硫酸 135.595 g |
| 闪蒸 | 9 202 -2 | `chemical:continuous_process` | target 20 ℃、`pressure_pa=5700`、容器空 |
| 回收泵 | 8 202 -2 | `chemical:pump` | `speed_rpm=60`，EXTRACT |
| HX | 9 203 -2 | `chemical:continuous_process` | UA 150 W/K、coolant 5 ℃、1.0 L/s、容器空 |
| 产品罐 | 10 203 -2 | `chemical:continuous_process` | 空（0.000 g） |

八项与 `scenario/datapack` 的 `reset_line.mcfunction` 一致；同一装料基准也用于客户端 §13。

### 15.4 120 s 无客户端运行（observe 模式）

| t (s) | 原料罐 g | CSTR g | CSTR ℃ | 闪蒸 g | HX g | 产品罐 g |
| --- | --- | --- | --- | --- | --- | --- |
| 0 | 8038.18 | 3012.99 | 80.00 | 0.00 | 0.00 | 0.00 |
| 30 | 8038.18 | 3012.99 | 80.00 | 0.00 | 0.00 | 0.00 |
| 60 | 8038.18 | 3012.99 | 80.00 | 0.00 | 0.00 | 0.00 |
| 90 | 8038.18 | 3012.99 | 80.00 | 0.00 | 0.00 | 0.00 |
| 120 | 8038.18 | 3012.99 | 80.00 | 0.00 | 0.00 | 0.00 |

`time query gametime` 从 28 → 2429（约 120 s 的服务器 tick），说明服务器确实在运行；但**世界内容没有变化**，
因为 `FlowsheetScheduler` 默认 OBSERVE 模式只求解不写回，而 commit 模式只能通过 `/chemical flowsheet commit true`
（玩家命令源）开启。控制台执行该命令的原文响应为：

```
A player is required to run this command here
```

因此：**datapack 产线的 CONVERGED/8 边/commit 输运/产品罐增重在本次无客户端专用服务器验收中未验证**；
网络拓扑的编译/求解在客户端 §13 已验证（同一 datapack、同一装料），不能把客户端结果直接当作本节的
dedicated-server 结果。120 s 内非催化质量守恒 = 0 drift 只说明“未发生输运”，不是产线物理的通过。

### 15.5 保存 + 重启恢复（Leg A）

`save-all flush` 后 RCON `stop`，等待进程退出；再次 `start-server.ps1`，重新读取同一批 8 个 BE：

- 原料罐 8038.180 → 8038.180 g；
- CSTR 3012.993 → 3012.993 g，80.00 → 80.00 ℃；
- 产品罐 0.000 → 0.000 g（未开启 commit，符合预期）；
- 闪蒸 `pressure_pa=5700`、进料泵 `speed_rpm=20` 均恢复；
- 重启后的服务器再次被清理关闭（RCON stop，port free）。

这与 §13 客户端“保存重进后持留/产品恢复”是两条独立证据：本节的强项是**无客户端、进程级重启**。

### 15.6 两次 SLP 模拟客户端

`ping-server.ps1 -Port 25566 -Count 2 -IntervalSeconds 2` 连续两次 Server List Ping（protocol 763 = 1.20.1）：

- 2/2 返回 `version=1.20.1`、`players 0/8`、MOTD `Chemical P3 GUI/server test rig`；
- 说明 dedicated server 在无真实客户端时仍接受协议级连接并返回权威状态；
- 这不是“两个真实玩家在线”的验收（§7 的双客户端限制仍有效），也没有玩家实体进入世界。

### 15.7 Leg B：dedicated server 上的自动化自检线（仅自动化）

为了在无客户端的情况下仍对 P3.4 线的物理/守恒做服务器侧验证，脚本第三次启动 dedicated server，带
`CHEMICAL_SELFTEST=1`（`gradlew runServer`），mod 的 `ProductionLineSelfTest` 在 `ServerStartedEvent` 中构建并
驱动产线 200 个固定步长（100 s）后 `server.halt`。这是**自动化自检线**，不是 datapack 世界，也不是 RCON：

| 自检项 | 结果 |
| --- | --- |
| 自检服务器进程正常结束、无 class-loading 错误 | PASS |
| `=== production line tests done, 0 failure(s) ===` | PASS |
| 主线指标 | `Xsp=0.7069 Xov=0.4076 Y=8.03 mol% S=1.0003 P=92.76 wt% product=266.0 g flash1P=5.75 kPa beta1=0.060 flash2P=7.18 kPa beta2=0.495 T=80.00 C` |
| 非催化 C/H/O/S 守恒 | **PASS**（main/control/duplicate/equimolar 等，12 条 PASS 行） |
| 非催化质量守恒 | **PASS**：主线 `10553.8 g → 10553.8 g, delta -0.012 g`；control delta +0.031 g；duplicate -0.012 g |
| 保存/重载 | **PASS**：CSTR holdup 469.46/469.46 g、3005.13/3005.13 g；产品 246.77/246.77 g |
| 产线段 `[FAIL]` | **0** |
| 全日志其它 `[FAIL]` | 4 条，均为 `FlowsheetSelfTest` 的“卸载区块暂停网络”用例（`unloaded chunk pauses…` 等）；原因是场景数据包 `forceload -32..32` 强制加载了测试区块，测试无法卸载。与产线段无关，作为 INFO 记录，不掩盖 |

注意：当前代码的 `ProductionLineSelfTest` 是**两段闪蒸**（`flash1P/beta1`、`flash2P/beta2`，纯度 92.76 wt%），
比 datapack 的“一塔闪蒸 + HX”场景多一个平衡级；因此 product=266.0 g、P=92.76 wt% 只作为“服务器侧自动化产线”
读数，不与 §13 的一塔产品罐读数逐位对比。

### 15.8 未验证项与限制（不伪造）

1. **datapack 产线的 `/chemical flowsheet`（8 设备/8 边/CONVERGED）无法在无客户端专用服务器上读取**：
   `flowsheet`/`stream`/`commit` 全部要求玩家命令源（实测原文 `A player is required to run this command here`）。
   客户端 §13 已在同一 datapack 上验证 `devices=8 (6 vessel, 2 pump) edges=8 CONVERGED`，但那是客户端运行，
   **不能替代**本节的 dedicated-server 结论。若必须让服务器验收 flowsheet/commit，需要接入一个真实/协议级
   玩家会话（本任务明确“无客户端”，故未做）。
2. **commit 输运与产品罐增重在 datapack 世界未观测**：120 s 内 world drift 0.000000 g、product 0.000 g；
   原因是 commit 未开启（玩家依赖），不是产线物理失败。§13 客户端已观测 commit 输运/产品 2530 g，但属于客户端会话。
3. **自动化自检线是两段闪蒸、程序化构建、非 RCON/非 datapack 世界**；它证明服务器侧质量/元素守恒与反应/闪蒸/
   产品罐流程能跑通，但不等于 datapack 产线本身的服务器端到端通过。
4. 服务端构建为当前 checkout 的 `1.35.0` dev 类（含其它代理未提交改动），客户端 §13/§14 是 `1.34.0` jar；
   版本不同的读数不直接对比。
5. 本机其它代理的 `gradlew compileJava/test` 与本次 `runServer` 共用 build 目录：脚本用 `Wait-GradleQuiet`
   等 30 s 空窗才开始，仍发生过一次 `clean` 导致的 class-loading 失败（已重跑并保留最终成功证据）；本次未 kill
   其它 java，结束时自己的服务器端口已释放、无 java 窗口残留。
6. 双真实客户端、`protective_coating` 配方、TP 跨维度等未验证（同 §7/§13.7）。

### 15.9 证据索引

```
tools/gui_test/evidence/server/line/
  results.json                 37 项检查（34 PASS / 2 INFO / 1 UNVERIFIED / 0 FAIL）、设备表、
                               timeline、before/after restart、selftest 摘要、unverified 列表
  rcon-transcript.txt          全部 RCON 命令/响应（含三次 player-source 拒绝原文、data get、gametime、save/stop）
  console.leg-a.log            第一次服务器启动（datapack 世界加载、Done、RCON）
  console.restart.log          保存后重启启动日志
  selftest-console.log         CHEMICAL_SELFTEST=1 自动化自检线完整控制台（[LINE]/[PASS]/[FAIL]）
  slp-pings.json               两次 1.20.1 SLP 模拟客户端
  server.properties.used       测试用 server.properties（level p3_gui_line_server、端口 25566/25576）
  console.err.log              stderr（空）
```

复现：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-server-line-test.ps1`
（可加 `-SkipSelfTest` 只跑 RCON 段；脚本只停止自己启动的服务器进程/测试端口，结束时恢复
`run/server.properties`、`ops.json`、`whitelist.json` 的 `*.p3-gui-test.bak` 备份）。

### 15.10 结论

- **dedicated server 产线加载/装料/参数/120 s 运行/进程级重启恢复/2 次 SLP：实测通过**（8/8 BE，装料与
  datapack 逐位一致，重启读数不变）。
- **datapack 产线的 flowsheet（CONVERGED/8 边）与 commit 输运/产品增重：未验证**——控制台无玩家，命令被
  `A player is required ...` 拒绝；任务禁止客户端，因此没有把这些项写成通过。
- **服务器侧自动化产线**（两段闪蒸自检线，仅自动化）：产线段 0 失败；非催化 C/H/O/S 与质量守恒 12 条 PASS，
  产品 266.0 g、纯度 92.76 wt%、Xsp 0.7069/Xov 0.4076，保存/重载 PASS。
- **清理**：本次测试启动的服务器均通过 RCON stop 退出，测试端口 25566 已释放，无 Minecraft 客户端/java 窗口；
  未 kill 其它 java；`run/server.properties` 等已从备份还原。

## 16 P3.4-J 专用服务器产线 commit 复测（控制台/RCON，无客户端，2026-12-05）

task-35 已让 `/chemical flowsheet`、`/chemical stream`、`/chemical flowsheet commit <bool>` 支持无玩家命令源
（控制台/RCON；level-wide）。本节重跑 §15 的 dedicated-server 产线验收，验证**控制台 commit 真正驱动输运**。
结论：**控制台 flowsheet + commit + 150 s 输运 + 非催化质量守恒 + 重启恢复 + 2 次 SLP 全部实测通过**
（32 项检查：28 PASS / 4 INFO / 0 FAIL，退出码 0）。

### 16.1 环境与脚本

| 项 | 值 |
| --- | --- |
| 脚本 | `tools/gui_test/run-server-line-test-console.ps1`（新；可复跑） |
| 世界 | 独立 level `p3_gui_line2_server`（datapack `file/p3_gui_test`，首次启动由 `build_line` 搭建） |
| 端口 | 游戏 25567、RCON 25577 |
| 服务器 | `gradlew runServer`（当前 checkout dev build，Forge 47.4.28）；**无图形客户端** |
| 运行窗口 | commit 后 **150 s**（固定步长调度器） |
| 证据 | `tools/gui_test/evidence/server/line2/`：`results.json`、`rcon-transcript.txt`、`console.leg-a.log`、`console.restart.log`、`slp-pings.json`、`server.properties.used` |

### 16.2 控制台/RCON 命令输出（原文摘录）

```text
> chemical flowsheet
flowsheet networks: 1 (console/RCON: all loaded networks on minecraft:overworld)
network network@9,202,-2:
  flowsheet network@9,202,-2 status=CONVERGED mode=OBSERVE steps=4 sim=2.0s
    devices=8 (6 vessel, 2 pump, 0 pipe, 0 jacket) edges=8 pump budget=266.7 mL/s
    vessel@9,202,-2 ... [flash target=ethyl_acetate feed=1.065 mol/s vented=11.4 g]
    vessel@9,202,-3 ... [cstr target=ethyl_acetate limiting=ethanol reactions=1 rates=5]
    pump@8,201,-3 ... rpm=20 mode=EXTRACT   (……8 个设备、8 条边全部列出)
    last solve: CONVERGED iterations=1 residual=0.00 time=1.210 ms

> chemical stream
streams of network@9,202,-2: 8 edge(s), status=CONVERGED, step 2.0 s
  （8 条边逐条给出 mol/s、g/s、T、P、组分数与设计流量）

> chemical flowsheet commit true
flowsheet commit mode ON for 1 network(s) on minecraft:overworld (level-wide switch)

> chemical flowsheet        （commit 后）
  flowsheet network@9,202,-2 status=CONVERGED mode=COMMIT steps=4 sim=2.0s
    devices=8 (6 vessel, 2 pump, 0 pipe, 0 jacket) edges=8 ...
```

**8 设备/8 边/CONVERGED 在 dedicated server 控制台成立**（设备类型与 §15 相同：2 罐、2 泵、加热器、CSTR、
闪蒸、HX；8 条边）。启动时的 NONCAT 装料为 **10553.818 g**（催化剂 497.355 g），与 datapack `reset_line`
逐位一致。

### 16.3 150 s commit 运行（无客户端）

commit 前先读取原始装料（avoid 首个 model→world 写回瞬态的干扰；`commit_sync` 也单独记录），
随后每 30 s 用 `data get` 读取全部 8 个容器/泵罐：

| t (s) | 原料罐 g | CSTR g | CSTR ℃ | 闪蒸 g | HX g | 产品罐 g | 非催化总量 g |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 0（commit 前） | 8038.18 | 3012.99 | 80.00 | 0.00 | 0.00 | 0.00 | 10553.818 |
| 30 | 7876.45 | 3009.92 | 80.00 | 0.00 | 0.00 | **163.53** | 10553.81 |
| 60 | 7733.33 | 3004.27 | 80.00 | 0.00 | 0.00 | **311.05** | 10553.80 |
| 90 | 7609.03 | 2997.82 | 80.00 | 0.00 | 0.00 | **440.55** | 10553.78 |
| 120 | 7503.88 | 2991.46 | 80.00 | 0.00 | 0.00 | **550.78** | 10553.76 |
| 150 | 7416.49 | 2985.63 | 80.00 | 0.00 | 0.00 | **642.72** | 10553.74 |

- **产品罐增重 0 → 642.72 g**（单调增加）；原料罐 8038.18 → 7416.49 g；CSTR 3012.99 → 2985.63 g；
  CSTR 温度全程 **80.00 ℃**（等温控制器保持目标）。
- **非催化质量守恒**：10553.818 → 10553.740 g，**drift −0.0778 g**（−0.0007%，< 1 g 门槛）；
  排除的 `sulfuric_acid` 497.36 → 491.11 g 是数据反应的**催化剂失活故意 sink**（与 §13/§15 一致）。
- 产品罐组成：乙酸乙酯 **570.5908 g / 642.7197 g = 88.78 wt%**。
- CSTR/进料可读转化指标（全混稳态近似，末期）：进料罐 `x(ethanol)=0.10092`、CSTR `x(ethanol)=0.031964` →
  **单程转化率 Xsp≈0.6833**；以初始装料 34.8905 mol 乙醇、11.7619 mol 酯和全容器终态库存计，
  **总转化率 Xov=0.5522**、**选择性 1.0001**。
- 闪蒸/HX 的 world 容器保持 0 g：这两个 unit 在本配置下是流过式（holdup 0），物料由边流股经过；
  产品罐增重 + 总守恒已证明路径成立，不需要给它们制造虚假 holdup。

### 16.4 保存 + 重启恢复 / SLP

- `save-all flush` → RCON `stop` → 完整重启 → 重新 `data get`：
  **原料 7411.25→7411.25 g、CSTR 2985.27→2985.27 g、产品 648.24→648.24 g、CSTR 80.00→80.00 ℃**；
  8 个容器逐个比较误差 0（< 0.5 g 门槛）。
- 重启后 `/chemical flowsheet` 仍为 **CONVERGED、devices=8、edges=8**；commit 模式是内存开关，重启后回到
  `mode=OBSERVE`（预期行为，已在结果中记为 INFO，不算失败）。
- 重启后 `ping-server.ps1 -Count 2`：**2/2 SLP 握手成功**，1.20.1、0/8 online。
- 服务器再次 RCON stop 退出，测试端口 25567 释放，无残留 java/Minecraft 窗口。

### 16.5 与 §13/§15 的关系

- §15 时控制台执行 flowsheet/commit 会被 `A player is required` 拒绝；**task-35 后该限制解除**，本节的控制台
  commit 已真实驱动输运，取代 §15 的“未验证”项。
- 本节的 150 s 产品 642.72 g / 纯度 88.78 wt% 与 §13 客户端 200 s 左右的产品 2530.18 g / 86.19 wt% 不完全可比：
  运行时间、批次进料罐剩余组成和采样时刻不同；两者都通过（服务端无客户端 vs 客户端 GUI）。
- 与 §15 的自动化自检线（两段闪蒸、P=92.76 wt%）也不同：本节严格使用 datapack 的一塔闪蒸 + HX 布景。

### 16.6 未验证项与限制（不伪造）

1. **两个真实图形客户端/跨客户端同步**仍未验证（只有 2 次 SLP 协议握手与 `manual-two-clients.md` 手动清单）。
2. **`protective_coating` 配方**未在本 server 验收中制作/验证（产线只产出乙酸乙酯）。
3. 服务端为当前 checkout 的 dev 构建（`gradle.properties` `mod_version=1.35.0`，含其它代理未提交改动）；
   客户端 §13/§14 是部署的 `chemical-1.34.0.jar`，两者版本不同，读数不直接对比。
4. 本测试覆盖 **150 s 窗口**，未验证长时间（>200 s）批次耗尽/稳态或停泵后的行为；§13 客户端 200 s 窗口可作参考。
5. 控制台 flowsheet 报告的是该 level 的**所有** flowsheet 网络；本世界只有 1 个网络（输出 `flowsheet networks: 1`），
   多网络世界的输出会逐网络列出，本测试未覆盖多网络。
6. 首个 commit 写回瞬态（若在 commit 后立刻 `data get`）可能短暂偏离预装料；本次以 commit 前装料为守恒基线，
   `commit_sync` 单独记录，不把瞬态混入守恒读数。

### 16.7 证据索引

```
tools/gui_test/evidence/server/line2/
  results.json                 32 项检查（28 PASS / 4 INFO / 0 FAIL）、设备表、装料、
                               timeline、commit_sync、before/after restart、conversion、unverified
  rcon-transcript.txt          控制台全部命令/响应：flowsheet（8 设备/8 边/CONVERGED）、stream、
                               commit true、data get 采样、save-all、stop、重启后 flowsheet
  console.leg-a.log            第一次启动（datapack 世界、Done、RCON）
  console.restart.log          保存后重启启动日志
  slp-pings.json               两次 1.20.1 SLP 模拟客户端
  server.properties.used       level p3_gui_line2_server、端口 25567/25577
  console.err.log              stderr（空）
```

复现：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-server-line-test-console.ps1`
（只启动/停止自己的服务器进程与测试端口，结束后恢复 `run/server.properties` 等备份；不 kill 其它 java）。

### 16.8 结论

- **控制台/RCON flowsheet 实测通过**：8 设备、8 边、`status=CONVERGED`、`last solve: CONVERGED`；
  `chemical stream` 8 条边；`chemical flowsheet commit true` 返回 level-wide ON，随后 `mode=COMMIT`。
- **控制台 commit 输运实测通过**：150 s 内产品罐 0 → **642.72 g**（酯 570.59 g，纯度 88.78 wt%），原料罐
  8038.18 → 7416.49 g，CSTR 80.00 ℃；非催化质量 **10553.818 → 10553.740 g**（drift −0.0778 g）。
- **重启恢复实测通过**：产品 648.24→648.24 g、CSTR/原料不变、flowsheet 仍 CONVERGED；**2/2 SLP**。
- **未验证**：双真实客户端、涂层配方、>150 s 长期行为、多网络世界（见 §16.6）；未伪造。
- **清理**：服务器 RCON stop，端口释放，无残留 java；未改 Java/数据/资源；未 commit。

## 17 P3.5-6a 五台新设备 GUI / 专用服务器 / 性能验收（2026-12-05）

> 本节记录的运行使用 P3.5 代码线（当时 `gradle.properties` 仍是 1.35.0、部署 jar 为
> `chemical-1.35.0.jar`）；该代码线随后以 **1.36.0** 发布，最终 SELFTEST/JUnit 数字见
> [P3.5 里程碑报告](p3.5-report.md) §2。

代码基线 **dfbee9e**（P3.5-5b：PFR / extractor / crystallizer / dryer / distillation column 的 block、
GUI、模型与 ServerLevel 测试）。本节用真实客户端（ch-test）与 dedicated server（RCON，无客户端）
验收五台设备，并记录性能。

首轮（task-45）发现两个阻塞项：10 级精馏塔 P95 **15.324 ms**（目标 ≤2 ms）和 extractor 120 s
质量漂移 **−989.51 g**。随后 **task-46** 优化精馏塔求解、**task-47** 修复 `FlowPlanner`
（泵吸/排设计流量传播，泵边缘固定流源）并在本 rig 上复测：**44 项检查 / 0 FAIL**，精馏塔 P95
**0.448 ms**、extractor drift **0.0000 g**。首轮证据保留在
`evidence/p35/task45-baseline-server/`，当前结果在 `evidence/p35/server/`；两个阻塞项均已关闭。

### 17.1 测试世界与设备布景

`tools/gui_test/scenario/datapack` 新增 `build_p35` / `reset_p35`（生成器
`scenario/gen_p35_datapack.py`）：在旧产线旁（x=26..29，z=0/4/8/12/16，y=200..202）搭 5 条独立的
**直接相邻、无管道** 小型装置网络，布局/装料/参数镜像 `P35DevicesSelfTest` 与
`DistillationDeviceSelfTest`；`load.mcfunction` 仅当 PFR 块缺失时才搭建，重启不会重置装料。

| 网络 | 设备（world 坐标） | 初始装料 / 参数 |
| --- | --- | --- |
| PFR | 罐 26/201/0 → 泵 27/201/0 → PFR 28/201/0 → 罐 29/201/0 | 3000 mL + PFR 800 mL 乙醇/乙酸/硫酸（118.35 mL/mol），80 ℃，segments 20，pump 60 rpm |
| extractor | 罐 26/201/4 → 泵 27/201/4 → 萃取器 28/201/4 → extract 29/201/4 / raffinate 28/200/4；溶剂罐 28/202/3 → 泵 28/202/4 | 水 900 g + 乙酸 100 g；乙酸乙酯 4000 g；25 ℃，3 级，K=6，两个泵 60 rpm（服务端重启段降为 2/5 rpm） |
| crystallizer | 罐 26/201/8 → 泵 27/201/8 → 结晶器 28/201/8 → mother 29/201/8 / solid 28/200/8 | 水 1000 g + KNO3 900 g，80 ℃；目标 10 ℃，蒸发 0 |
| dryer | 罐 26/201/12 → 泵 27/201/12 → 干燥器 28/201/12 → 产品 29/201/12 | 水 700 g + NaCl 300 g，30 ℃；120 kW，101.325 kPa，pump 20 rpm（蒸汽向上排空） |
| distillation | 罐 26/201/16 → 泵 27/201/16 → 塔 28/201/16 → distillate 28/202/16 / bottoms 28/200/16 | 乙醇 12 mol + 水 28 mol，81.722 ℃（1 atm 泡点）；N=10，f=5，R=2，D=0.154 mol/s，全凝器 25 ℃；塔持留水 3000 g |

### 17.2 真实客户端验收（ch-test，独立世界 `p3-gui-line`）

用真实鼠标/键盘（1280×720，guiScale=2）逐台右键打开 GUI、点高级指标/参数按钮、`/chemical flowsheet
commit true`，运行 25 s 后用 `/data get block ... container` 读取容器；保存退出重进。证据：
`tools/gui_test/evidence/p35/`（51 张截图 + `run.json` + `latest.log`；jar 1,731,789 B）。

| 设备 | GUI 参数操作 | 运行观测（GUI + data get） |
| --- | --- | --- |
| PFR | segments **20 → 25**（`11-pfr-param.png`） | 状态 running，T=353.15 K，停留 3.998 s，target=乙酸乙酯；产品罐 **2816.63 g**（乙酸乙酯 860.97、乙醇 717.75、乙酸 935.15、水 176.11、硫酸 126.64），原料罐耗尽 |
| extractor | K **6.0 → 6.5** | extract 罐 **9086.79 g**（乙酸乙酯 9020 + 乙酸 66.79 g）；raffinate 罐 933.21 g（水 900 + 乙酸 33.21 g）→ 萃取相酸富集 |
| crystallizer | 目标温度 **10 → 5 ℃** | mother liquor 1170.96 g（水 1000 + KNO3 170.96）；solid 罐 **729.04 g KNO3** |
| dryer | 热负荷 **120000 → 125000 W** | 产品罐 **300.00 g NaCl + 21.95 g 水**，85.6 ℃；原料罐耗尽；水蒸气经顶部排空 |
| distillation | 回流比 **2.00 → 2.25** | GUI 显示 10 级、f=5、D=0.154、全凝 25 ℃ 与逐级 x/y/T；distillate **171.51 g**（乙醇 152.93 + 水 18.58，乙醇 88.9 wt%），bottoms **886.45 g**（乙醇 400.83 + 水 485.62，乙醇 45.2 wt%）；Qc≈−18.15 kW、Qr≈18.46 kW |

- 保存退出重进后：PFR 产品（`52-pfr-product-after-reentry.png`）与蒸馏馏出液
  （`54-distillate-after-reentry.png`）质量不变；蒸馏塔 GUI 回到 `idle`（commit 重新进入 OBSERVE），
  但 **回流比 2.25 持久化**（`53-distillation-after-reentry.png`）。
- `03-p35-rig-overview.png` 的相机朝向偏了（只拍到天空），不作为设备布景证据；设备布景与 GUI 由
  `10-<device>-panel.png` / `30-<device>-running.png` 及 data get 截图证明。

### 17.3 专用服务器（无客户端，RCON）

`tools/gui_test/run-p35-server-test.ps1`：level `p3_gui_p35_server`，端口 25568/25578，
`gradlew runServer`（Forge 47.4.28，无客户端）。世界含 §17.1 的 5 条 P3.5 网络 + 旧 P3.4 产线，
共 **6 网络 / 33 设备 / 28 边**（8/8、7/6、5/4、5/4、4/3、4/3），全部 `CONVERGED`。

- `chemical flowsheet devices` 显示 PFR `segments=20 tau=3.998 T=80`、extractor `stages=3 K=6.000
  solute=acetic_acid`、crystallizer `solute=potassium_nitrate T=10`、dryer `duty=120000 moisture=water`、
  column `N=10 f=5 R=2.00 D=0.1540 P=101.3 kPa`；`chemical stream` 6 段全部 CONVERGED、28 边。
- `chemical flowsheet commit true` 返回 **`commit mode ON for 6 network(s)`**；运行 120 s 后
  （先 `commit false` 再保存，避免 extractor 进料在保存窗口耗尽）：

| 装置 | 进料罐变化 | 产品罐总量 | 非催化质量平衡 |
| --- | --- | --- | --- |
| PFR | −2816.78 g | 2816.63 g | 3407.317 → 3407.329 g，drift **+0.0122 g** PASS |
| extractor | −434.58 g | 1806.09 g | 5000.000 → 5000.000 g，drift **0.0000 g** PASS（task-47 修复后） |
| crystallizer | −1900.00 g | 1900.00 g | 1900.000 → 1900.000 g，drift 0 PASS |
| dryer | −1000.00 g | 321.95 g | 开放边界：排空 678.05 g 水蒸气（INFO；产品 NaCl 300 g，水 21.95 g） |
| distillation | −1057.40 g | 1057.40 g | 4057.400 → 4057.400 g，drift 0 PASS；馏出液乙醇 152.01/170.95 g=88.9%，釜液 400.83/886.45 g=45.2% |

- extractor 容器逐项：feed 1000→565.424 g、solvent 4000→2628.4812 g、extract 0→1411.964 g、
  raffinate 0→394.1308 g、unit/两个泵罐均 0；总量 5000→5000 g。task-47 根因是 `FlowPlanner`
  让下游需求只降低泵的排出边而吸入边仍保留泵预算，水-only 泵罐在 commit 时丢弃非水余量；修复后
  泵边缘作为固定流源，rig 的 2/5 rpm 差速保留为回归条件，**不是 rig 脚本问题**。
- 保存 + 完整重启：全部 rig 的 holdup/产品逐个容器恢复（PFR 3567.76→3567.76 g、column distillate
  170.95→170.95 g），重启后 **6 网络全部 CONVERGED**；commit 是内存开关，重启回 OBSERVE（预期）。
- 重启后 SLP **2/2** 握手成功（1.20.1，0/8 online）。服务器/端口清理干净。
- RCON 单包上限约 4 KB：`chemical flowsheet` 的完整 6 网络拓扑会截断，脚本改用较短的
  `chemical flowsheet devices` / `report` 做拓扑、状态与性能采样（见 §17.5）。

**服务端结果：44 项检查，0 FAIL**（task-47 复测，exit 0）。首轮 2 FAIL 的 baseline 见
`evidence/p35/task45-baseline-server/results.json`。

### 17.4 性能基准（同一台机器，P3.5 构建）

JVM **OpenJDK 17.0.21.1**、G1、最大堆 8,510,242,816 B；服务端无客户端，120 s committed 窗口内采样。
证据 `results.json` 的 `performance`、`gc_before/gc_after`、`get-JvmSnapshot` 快照。

| 指标 | 实测 | 目标/说明 |
| --- | --- | --- |
| **10 级精馏塔固定步** | n=120，**avg 0.3036 ms，P95 0.448 ms，P99 0.878 ms，max 0.878 ms** | **≤2 ms → PASS**（task-46 优化后） |
| 全网络固定步（6 网络） | n=720，avg 1.0356 ms，P95 5.945 ms，P99 6.322 ms | — |
| 20 反应器 ×100 tick | **20.91 µs/tick/reactor** | <2 ms PASS（首轮 SELFTEST PerfSelfTest；task-47 复测未重跑该 leg） |
| 20 网络 / 100 节点 | avg **230.07 µs/tick**，worst 1883 µs | <2000 µs PASS（首轮 SELFTEST） |
| 单网络 tick | avg 5.11 µs，worst 23 µs | <2 ms PASS（首轮 SELFTEST） |
| 空闲容器 tick | 3.3 µs/tick（20000 tick 66.0 ms） | —（首轮 SELFTEST） |
| 125 反应容器 | 144.0 ms / 20000 tick = **7.2 µs/tick** | —（首轮 SELFTEST） |
| CPU | 4953.1 ms CPU / 19428 ms wall = **25.5% of one core** | task-47 复测，jstat/jcmd + Get-Process |
| 服务器 TPS | gametime 131→512 =381 ticks /19.43 s ≈ **19.6 TPS** | 采样窗口含 RCON 轮询；无 full GC |
| GC | YGC 49→50（+1，+0.008 s），FGC 0，并发 GC 10（0.019 s），GCT 0.313→0.321 s | task-47 复测，G1 |
| 堆 | used 899 MB → 1084.8 MB；Metaspace 103.8→104.1 MB | task-47 复测快照 |
| 分配 | **未插桩**：无 Java agent/TLAB 计数，无法给出 B/step；仅报告 GC/堆 | 列为未验证 |

**性能结论**：task-46 的精馏塔求解优化后，10 级塔 **P95 0.448 ms**（较首轮 15.324 ms 降低约 34 倍），
20 反应器、20 网络规模与 TPS 都在预算内；首轮精馏 P95 阻塞项已关闭。

### 17.5 既有功能全量冒烟

`CHEMICAL_SELFTEST=1` dedicated server（task-45 基线 boot，`evidence/p35/server/selftest-console.log`；
task-47 复测使用 `-SkipSelfTest`，未重复跑完整 SELFTEST）：

- **1073 `[PASS]` / 4 `[FAIL]`**；4 个 FAIL 全部是已知的 `FlowsheetSelfTest` **unload-chunk** 4 项
  （场景 datapack 对测试区 forceload，chunk 不会 unload；与 §15/§16 同因），无其它 FAIL。
  `production line tests done, 0 failure(s)`；P3.5 devices 0；distillation 0。
- 20 反应器性能行 **20.91 µs/tick/reactor**；网络规模 230.07 µs avg/worst1883 µs（首轮基线）。
- JUnit **465** 是 task-45 时的代码交付门槛，本任务未重跑（最终 1.36.0 发布为 **470/470**，见
  [P3.5 里程碑报告](p3.5-report.md) §2）。
- 既有批次/器材/红石/手册/flowsheet 测试均包含在 SELFTEST 中且通过（除上述 4 个已知 unload 项）。
- task-46/47 的 Java 修复之后未再跑完整 SELFTEST；task-47 的 44/0 是设备/性能 rig 的复测。
  最终 1.36.0 发布跑为 **1116 checks + 29 walkthroughs / 0 FAIL**。

### 17.6 未验证项 / 阻塞项

- **首轮阻塞已关闭**：
  * 精馏塔固定步 P95：15.324 ms → **0.448 ms**（task-46 求解优化，§17.4 PASS）；
  * extractor 120 s 质量漂移：−989.51 g → **0.0000 g**（task-47 `FlowPlanner` 泵吸/排流源修复，
    §17.3 PASS）。两处都不是通过修改 rig 脚本/放宽门槛得到的。
- 未验证：两个真实图形客户端/跨客户端同步（仅 SLP 2/2）、分配率（无 agent）、>120 s 更长时间、
  GUI 概览截图相机朝向（03），以及 task-46/47 后的完整 SELFTEST/JUnit（最终 1.36.0 发布补齐：
  1116/29 与 470/470，见 [P3.5 里程碑报告](p3.5-report.md)）。
- **清理**：服务器均 RCON stop，端口 25568/25578 释放，无残留 java/Minecraft 客户端；未跑
  verify.ps1、未 kill 其它 java；`run/server.properties` 等已从备份还原。本任务未改 Java/数据；
  task-46（精馏优化）与 task-47（FlowPlanner）的 Java 修复是另外两个任务，未 commit。
- **验收状态**：GUI、五台设备、专用服务器、重启/SLP、性能均通过（task-47 复测 **44/0**）；
  首轮失败证据保留在 `evidence/p35/task45-baseline-server/`。

## 18 P3.6-6 通道 / 路线真实 GUI + 服务器验收（2026-12-05）

代码基线 **5775d6b**（P3.6-5：ReactorScreen 通道表；P3.6-4：RouteScreen 与 `/chemical routes`）。
真实 ch-test 客户端 + 无客户端 dedicated server；证据 `tools/gui_test/evidence/p36/`。

### 18.1 测试装置与客户端

- 客户端世界 `p3-gui-line`，jar `chemical-1.36.0.jar`（1,971,791 B，SHA256
  `A6C71F34BF5DB7F2345CE71316D5499A5FB5F6CA71D505F55105127482095565`），1280×720、guiScale=2。
- 在 (40,201,0) 放 `chemical:beaker`（容量 5000 mL，密封）+ 下方 `heating_mantle`；装入
  **甲苯 9.214 g + 硝酸 6.301 g + 硫酸 50 g + 水 1000 g**，装料目标 85 ℃；加热套先设 22 ℃/0 W，
  避免默认 250 ℃ 在装料期间把硝酸分解；装料后再设 85 ℃/0 W。`02c-charge.png` 的 data get 显示
  此时 48.2 ℃（低温装料态），运行 35 s 后容器 **nitrotoluene 12.76 g**、toluene 0.64 g、
  硝酸 0.44 g，active=`toluene_nitration`，pH 0.30；GUI 打开时温度 63.1 ℃。

### 18.2 ReactorScreen

| 截图 | 内容 |
| --- | --- |
| `10-reactor-basic.png` | 基础层：温度 63.1 ℃、压力 --、pH 0.30、体积 1039/5000 mL、密封；反应名“甲苯的硝化”；**反应通道**两行：`甲苯...` 2.68e-07 mol/tick、`甲苯...` 1.68e-07 mol/tick，累计 0.00 g；下方内容物（硝酸/硝基甲苯/硫酸/甲苯/水） |
| `11-reactor-advanced.png` | 点“高级”后：两通道显示 **催化剂活性 100%**、条件窗口 **T 15-95 ℃** / **T 25-110 ℃**（176 px 面板宽度导致通道名/条件尾部被截断），累计仍 0.00 g |
| `41-reactor-after-reentry.png` | 保存重进后通道表恢复：温度 78.4 ℃，两通道 5.74e-07 / 3.71e-07 mol/tick，**累计 0.01 g**（累计按会话/引擎快照重置后重新累积，不是持久历史值） |

- 基础表确认“名称（截断显示）/净速率/累计”三列语义；高级表确认条件与催化剂活性。通道名在
  176 px 面板中被 `...` 截断，完整名称只能从 lang/数据包读取，这是 UI 布局限制（不伪造）。
- 无通道的旧 vessel 界面仍使用原有单反应速率显示；本节未构造旧式单通道 vessel 的对照截图，
  该点列为未验证（见 §18.6）。

### 18.3 GuideScreen → RouteScreen

| 截图 | 内容 |
| --- | --- |
| `20-guide.png` | 手持 `chemical:lab_manual` 右键打开化学实验手册；标题栏右侧“反应路线”入口 |
| `21-routescreen-basic.png` | 点击“反应路线”打开 RouteScreen：目标 **乙酸（1/30）**、路线 **1/4 · 4 步**、原料/中间体/催化剂、四步反应树 |
| `22-routescreen-advanced.png` | 点“高级”：每步显示条件窗口、催化剂与焓变；按钮变“基础” |
| `23-routescreen-next-target.png` | “目标 >”切换到下一目标（同一 RouteScreen） |
| `24-routes-command.png` | 关闭界面后 `/chemical routes ethyl_acetate 4` 的聊天输出尾部（conditions/intermediates，12 条路线中 9 条未显示） |

- `/chemical routes ethyl_acetate 4` 服务端/客户端命令返回 **12 条路线**；route 1 为 4 步
  （硝酸铵分解 → 蔗糖水解 → 发酵 → 乙酐乙酰化），原始原料 acetic_anhydride/ammonium_nitrate/sucrose。
- **发现 UI/数据缺陷（已在后续提交修复，未重跑 GUI）**：无上限温度条件的 RouteScreen/命令输出显示为
  `200-17976931348623157...000 C`（约 `Double.MAX_VALUE`），条件窗口没有做“无上限”格式化；
  P3.6-7（`ffb07c6`）已把无上限侧格式化为 `—`（客户端本地化“无上限”），并新增 `/chemical vessel channels`
  作为服务端读取通道表的入口。本节截图早于该修复，因此仍显示原始数值；§18.6 将该项标注为“已修复、
  未重跑 GUI”。
- 默认 RouteScreen 的目标是乙酸（1/30），不是 ethyl_acetate；命令截图 24 因聊天滚动只显示尾部，
  完整命令输出在 `evidence/p36/server/rcon-transcript.txt`。

### 18.4 保存重进

保存停止→回到标题→重进 `p3-gui-line`：
- 容器/反应继续（41：78.4 ℃，nitrotoluene 0.093 mol；42 data get 可见）；
- ReactorScreen 通道表恢复；**累计从 0.00 g 变 0.01 g**，说明累计是会话内/引擎快照值，重进后
  从当前会话重新累计，不是跨存档历史；
- GuideScreen/RouteScreen 重进后仍可打开并显示同一路线（`44-routes-after-reentry.png`）。

### 18.5 专用服务器（无客户端）

`tools/gui_test/run-p36-server-test.ps1`：level `p3_gui_p36_server`，端口 25570/25580，
`gradlew runServer`，无客户端。RCON 放置同一 beaker/加热套并装料，35 s 后：

- 容器 NBT 可读：toluene 9.214、nitric_acid 6.301、sulfuric_acid 50、water 1000 → 反应后
  **nitrotoluene 2.8527 g**（`data get block`）；`engine` 路径只返回 `data_version:2`（ODE 状态
  不在 `data get` 的保存标签中）。
- `/chemical routes ethyl_acetate 4`：**12 条路线**，route 1 的 4 条边均打印 conditions/catalyst；
  `/chemical routes nitrotoluene 3`：当前原料在 3 步内无路线（预期，因为服务器只做了容器装料，
  未把原料加入全局“可用原料”集合）。
- **通道表本身是 client update tag（GUI-only）**，`data get`/RCON 读不到名称/净速率/累计/活性；
  服务器侧只能验证容器产物、active reaction 与 routes 命令输出。这是当前实现边界，不写成
  “RCON 读取通道指标已通过”。
- SLP **2/2** 握手成功（1.20.1，0/8 online）；服务器 RCON stop，端口释放。
- 服务端结果：**10 项检查 / 0 FAIL**。

### 18.6 未验证项

1. 通道表（名称/速率/累计/活性/条件）只有 GUI，RCON/data get 不可见；服务端验收只覆盖 routes
   命令与容器产物。
2. 未测试旧式单通道 vessel 的 ReactorScreen 回退界面（无通道）对照截图。
3. 未验证两个真实客户端/跨客户端同步；SLP 2/2 只是协议握手。
4. RouteScreen 无上限条件曾显示 `Double.MAX_VALUE` 数值（约 1.797e308 C），是观察到的 UI/数据
   格式化缺陷；**P3.6-7（`ffb07c6`）已修复为 `—`/本地化“无上限”**，并有 `RouteConditionFormatTest`
   与客户端渲染冒烟覆盖；本节未重跑该修复后的 GUI 截图。
5. 未做专用服务器的通道累计 save/restart（GUI 侧做了保存重进；服务器侧只验证 routes/SLP）。
6. 命令截图 24 仅显示聊天尾部；完整 12 条路线输出在 RCON transcript，未逐条渲染到 GUI。

### 18.7 证据索引

```
tools/gui_test/evidence/p36/
  run.json, latest.log                 客户端运行（408 s，jar 哈希）
  02b-mantle.png / 02c-charge.png      加热套/装料（85 ℃ 附近）
  03-vessel-debug.png                  容器/active=toluene_nitration
  10/11/41-reactor-*.png               基础/高级/重进通道表
  20-guide.png, 21/22/23-routescreen-* 手册/路线基础/高级/下一目标
  24-routes-command.png                /chemical routes ethyl_acetate 4 聊天尾部
  40/42/43/44-*.png                    重进后的世界/容器/路线
tools/gui_test/evidence/p36/server/
  results.json, rcon-transcript.txt, console.log, slp-pings.json
```

复现：`powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-p36-gui-test.ps1`
（需要 1.36.0 jar + ch-test 世界）；服务端：
`powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-p36-server-test.ps1`。

## 19 P3.7-4 自然资源→产品 GUI/服务器验收（2026-12-05）

代码基线 **b106fa7**（worldgen 资源块/掉落/原料）与 **450116a**（聚合物产品/用途/回收）。
本节只记录**实际发生并有截图/NBT 证据**的部分；未完成的链路和服务器检查明确列为未验证。

### 19.1 世界与资源

- 使用 p37-worldgen 提供的自然世界快照 `tools/logs/p37-worldgen-world`（DataVersion 3465，
  seed 2277460091755406748），复制为 ch-test 存档 `p37-worldgen` 并 patch cheats；
  资源坐标为 region 文件反解的自然方块，不是 `/setblock`。
- 实际挖掘坐标（本轮使用）：salt_ore `(16609,29,16351)`、limestone `(16616,-2,16350)`、
  sulfur_ore `(16607,-30,16351)`、peat_block `(16608,59,16366)`。
- 客户端 jar `chemical-1.37.0.jar` 2,114,245 B（含 `ResourceMaterialItem`/`RawMaterials`/
  `WorldgenResourceConfig` 类）；证据 `tools/gui_test/evidence/p37/`。

### 19.2 真实鼠标挖掘（部分通过）

| 资源 | 结果 | 证据 |
| --- | --- | --- |
| salt_ore | **成功**：自然方块处真实左键挖掘；读档 playerdata Inventory 为 `chemical:rock_salt` ×2 | `10-salt-before.png`、`11-salt-mined.png`、`50-resource-drops.png` |
| limestone | **成功**：Inventory 有 `chemical:limestone` ×1 | `30/31-limestone-*.png`、playerdata |
| sulfur_ore | **成功**：Inventory 有 `chemical:sulfur` ×4 | `40/41-sulfur-*.png`、playerdata |
| peat_block | **成功（retry）**：站 (16608.5,64,16366.5) 向下挖 3 格；playerdata 有 `chemical:peat` ×2 | `20/21-peat-*.png`、`22-peat-inventory.png`、playerdata |

- 四种资源 **全部取得**（salt/limestone/sulfur/peat），且有 playerdata NBT 实证；peat 首次失败是
  挖错层（deepslate），retry 已修正。
- `51-advancements.png` 只拍到进度树的根视图，未显示 raw_salt/limestone/sulfur/biomass 图标；
  四个 raw 进度未逐项截图。

### 19.3 盐→盐水→精制盐（未通过）

- 工作台 `61-brine-recipe.png`（2 rock_salt + 480 g 水试剂瓶）；`64-salt-cursor.png` 显示
  **2×salt 输出**；`65-salt-stored.png` 输出槽已空，但 `66-salt-inventory.png`/playerdata **仍无
  `chemical:salt`**（只有 rock_salt×2 + 水试剂瓶）。输出未成功拖入背包，
  **实际消耗与获得精制盐未确认**，本链按未通过上报。

### 19.4 产品用途 / 回收 / JEI / 进度

- `70-products.png` 为有效背包截图（playerdata 有 sheet/pipe/adhesive/coating/filter/insulation/
  waste/fuel 共 8 类）；`74`–`78` 的 tooltip 截图覆盖胶黏剂、涂料、燃料等类别与回收提示。
  这只能证明**产品存在/类别/提示可见**，不能证明配方消耗。
- 回收链 `71-recycle-recipe.png` 网格中 2 waste，但 `72-fuel-stored.png` 输出槽为空；
  playerdata 的 fuel 是 `give` 的 2 个，不是本回收合成产物 → **回收消耗未确认**。
- 产品用途/回收配方还有 task-57 `PolymerProductSelfTest` **221/0** 数据/自测覆盖，但不是本轮 GUI。
- 客户端 **未安装 JEI**；只尝试原版进度界面（`51-advancements.png`），未做 JEI 截图。

### 19.5 专用服务器

- 本轮重写 `run-p37-server-test.ps1`：forceload 成功（“Marked [1037,1021]…to be force loaded”），
  但随后 RCON 重连代码把已 dispose 的 NetworkStream 当活连接，报
  “Cannot access a disposed object”；修正为脚本作用域重连后，下一次启动在 `compileJava` 阶段失败
  （工作树有其它代理未提交 Java 改动，非本任务代码），0 checks。
- 因此本轮**没有**独立验证服务器 worldgen 方块/掉落/SLP 2/2；`results.json` 只有 2 项 forceload
  前检查（0 FAIL），不能作为通过。task-57 的 `WorldgenResourceSelfTest 160/0`、
  `PolymerProductSelfTest 221/0` 仍是上游证据，不能替代本轮失败。
- SLP 解析已改为 BOM 清理 + 数组计数，但依赖服务器真正启动；本轮未取得有效 SLP 结果。

### 19.6 未验证 / 阻塞项

1. **盐链**：2×salt 输出未进背包（playerdata 无 salt），未通过。
2. **回收**：2 waste→2 fuel 输出槽为空，未确认消耗；产品 5 类用途只证明物品/提示，不是配方消耗。
3. **专用服务器**：forceload 后 RCON 重连/compileJava 失败，worldgen/掉落/SLP 未独立验证。
4. JEI 未安装；进度只拍到根视图；四个 raw 进度未逐项截图。
- 结论：本轮仍**未完全通过**，不标 complete；四种资源挖掘 + playerdata 是新增的可靠证据。

### 19.7 证据

`tools/gui_test/evidence/p37/`：`10/11-salt-*`、`20/21-peat-*`、`30/31-limestone-*`、
`40/41-sulfur-*`、`50-resource-drops`、`51-advancements`、`60-65-*craft*`、`70-72-*`（无效）、
`latest.log`、`run.json`；`server/results.json`（7/6 FAIL）、`server/rcon-transcript.txt`、
`server/slp-pings.json`。

### 19.8 task-73 retry2（1.40.0 jar，仍未通过）

证据 `tools/gui_test/evidence/p37/retry2/`（当时 1.40.0 构建 2,392,172 B；最终发布
`release/chemical-1.40.0.jar` 2,414,074 B / `EE2FA3FB...`，见 §20）。

- 盐链：`10-brine-recipe` 网格 2 rock_salt+水瓶 → `14-salt-shift` 结果槽显示 **2×salt**；
  但 `15-salt-inventory` 与 playerdata 仍无 `chemical:salt`，输出未取入背包 → **仍未通过**。
- 回收：`20-fuel-recipe` 网格两个 waste 分栈，`21-fuel-shift` 输出槽为空；
  playerdata 的 fuel 仍只有原有 2 个 → **仍未通过**。
- 产品用途：`30-pipe-recipe`/`40-filter-recipe` 尝试 pipe/filter，playerdata 无新增 pipe/filter
  消耗产物；只有原有物品 → **用途消耗未通过**。
- JEI 不可用；这些截图只证明界面/配方可见，不证明消耗与取物。
- 结论：task-73 的技能修复未成功；§19 仍为未通过。未改 Java/数据；Soak（task-72）正在运行，
  本任务未 kill 其 java。

### 19.9 task-90 retry3（1.40.0，真实置前 + 干净工作台，仍未通过）

证据 `tools/gui_test/evidence/p37/retry3/`（含 `summary.md`；当时 2,402,014 B / SHA-256
`E3747693...`；最终构建 2,414,074 B / `EE2FA3FB...`）。干净平台 (20,101,20)，每次点击前 `ShowWindow+BringWindowToTop+
SetForegroundWindow`，真实鼠标 `mouse_event`。

- 盐链：`50-brine-grid3`/`31` 网格可见 rock_salt+水瓶，结果槽截图；但 playerdata 仍是
  `reagent_bottle`×1 + `rock_salt`×2 + `polymer_sheet`×2，**无 `chemical:salt`** → 未通过。
- 回收：`60-fuel-recipe3`/`41` 可见 2 waste 输出 fuel 2，但点击结果槽后 playerdata **无新增
  `chemical:plastic_fuel`** → 未通过。
- 第三个脚本 `error3.png` 在 PowerShell 调用处失败；未把“输出槽截图”当作取物成功。
- **双端方块同步当时未验证**（后由 task-98 §21 验证 PASS）：
  `tools/gui_test/evidence/p39/dual/block-sync/summary.md`；已有
  2/8→1/8→2/8 连接/断线/重连证据，但无 A 放/破、B 2s 内看到的截图。
- 结论：盐/回收/方块同步仍未通过；未改 Java/数据、未跑 verify。

### 19.10 task-94 工作台取物根因对照（2026-12-06）

证据 `tools/gui_test/evidence/p37/recipe-diagnosis/`（`summary.md`、`playerdata-*.dat`、截图）。
客户端/release jar 均 **2,402,014 B**（当时构建；最终 2,414,074 B / `EE2FA3FB...`），SHA-256
`FFD012C3F0ABEA8D96E0A76D32976FDC19E8F3ABB711001D6DDFD66E4EC1FE05`；mods 下只有一个 `.jar`
（备份文件名不是 `.jar`，不会被加载）；`latest.log` 无 recipe/network/serializer 错误（只有无关的
Realms auth 和 FOV option 警告）。

- **原版对照先失败是测试前提错误**：2×oak_log 在网格里结果槽为空（原版木板是 1-log shapeless，
  2 个不匹配）；改成 **1×oak_log** 后结果 4 planks，点击结果槽并入背包，
  playerdata 有 `minecraft:oak_planks`×4 → **原版 GUI 取物通过**。
- **自定义盐链通过**：两个独立 rock_salt 栈 + 水瓶放入网格，`salt_from_brine` 结果取入背包；
  playerdata 有 **`chemical:salt`×2**。此前 `retry2/retry3` 失败是网格只放入 1 个盐/取物序列问题，
  不是自定义配方或 sync 错误。
- **fuel 仍未取入**：`plastic_fuel` 结果槽显示 2 个 fuel，但点击结果/光标后未进背包；playerdata
  无 `chemical:plastic_fuel`。这是本轮 GUI 鼠标点击/光标仍不稳定的残余问题（不是 serializer）。
- `/give @s chemical:salt 2`、`/give @s chemical:plastic_fuel 2` 的尝试未让 playerdata 新增对应物品
  （`playerdata-give.dat` 仍只有 salt×2+sheet×2）；**/give 未验证**，不作为物品可获得性的证据。
- 根因判断：原版和自定义 salt 都能取物 → **不是自定义 recipe/sync 的系统性错误**；retry3 的失败
  主要是 GUI 自动化（网格放置/结果槽取物）与测试配方前提。fuel 的残余点击问题仍需人工/另一路径
  复测。双端方块同步仍未验证（§21）。

### 19.11 task-99 fuel GUI + Reactor advanced（2026-12-06）

证据 `tools/gui_test/evidence/p37/fuel-retry/`（`summary.md`），jar 2,414,074 B / SHA-256
`EE2FA3FB...`。

- **fuel**：干净工作台两个独立 waste 栈 → 结果槽显示 **plastic fuel×2**；普通左键点击结果槽
  （716,252，不是 shift）后 `02-fuel-result-cursor` 仍是结果槽，光标**没有拿到 fuel**；再点空背包
  也未存入，`playerdata-fuel.dat` 无 fuel。
- **`/give` 验证成功**：`/give @s chemical:plastic_fuel 2` 的聊天回显“已将2个[塑料裂解燃料]给予
  laoxiaoxu”，`04-fuel-give-inventory` 显示 fuel2；最终 playerdata 有 `plastic_fuel`×2。
  刚执行后的 `playerdata-give.dat` 因保存竞态是旧的；以截图+最终 playerdata 为准。物品/配方存在，
  fuel 的失败是结果槽取物点击问题，不是 serializer/物品注册；salt_from_brine 在 task-94 已成功取物。
- **Reactor Advanced**：`p39/ui-fix/reactor-advanced-real3.png` 显示
  `催化剂 100% · T15-95C · cat>=2...` / `T25-110C · cat>=...`；`grou...` 已消失，但
  **`cat>=25%` 仍被截断**，未达到要求的完整条件文本。两条内容行显示；第 2 行不被按钮覆盖，
  第 3 行按设计不存在。状态：condition 文本仍 **FAIL/partial**，布局 PASS。

### 19.12 task-101 fuel cursor-clear retry + Reactor c25%（2026-12-06）

证据 `tools/gui_test/evidence/p37/fuel-retry2/`（`summary.md`），新 jar 2,414,074 B /
SHA-256 `853BB6EF...`（task-100 的 cat-short 构建）。

- **fuel 仍失败**：先点空背包槽清空 cursor，再点结果槽（716,252，普通左键）；结果槽仍显示
  fuel×2、cursor 未拿到，点空背包也未存入；`playerdata-fuel.dat` 只有 sheet×2，无
  `chemical:plastic_fuel`。与 salt_from_brine（task-94 可正常取物）的差异仍是结果槽点击/光标。
- **Reactor Advanced 通过**：`p39/ui-fix/reactor-advanced-real4.png` 两通道完整显示
  `催化剂 100% · T15-95C · c25%` / `T25-110C · c25%`，无 `grou...`/`cat>=...` 截断；
  `ort...`/`para` 可区分，2 行内容未被“基础”按钮覆盖。条件文本 **PASS**。

### 19.13 task-103 物理坐标 fuel 尝试（不重启客户端，未通过）

- 客户端原本已运行且工作台 GUI 已开（未重启）。实际窗口与 task 给的矩形不一致：
  `GetWindowRect` logical `(419,263)-(1287,780)`、client `853x480`；2560x1600 全屏截图
  中游戏内容约 physical `x647-1927,y385-1110`。task 的热栏 (1597,1477)/网格 (1650,897)/
  结果槽 (2077,960) 坐标不落在当前窗口内容上。
- 用 `SetForegroundWindow` + 全屏截图定位；`01-fullscreen`/`02-grid-physical` 可见工作台
  打开，但物理点击未把 waste 放进网格，随后物理点击截图脚本挂起并被取消。未重启/未 kill 游戏。
- playerdata 当前为 dirt×1 + sheet×2，**无 `chemical:plastic_fuel`**；waste 仍在热栏。
- 结论：**物理坐标测试未通过**（窗口位置与 lead 坐标假设不同），fuel GUI 取物仍需人工或按
  当前窗口实测坐标重测；不得写成通过。

### 19.14 task-104 修正物理坐标复测（未通过）

- 未重启客户端；GUI 仍打开。lead 坐标 hotbar `(1337,1338)`、grid `(1391,738)/(1455,738)`、
  result `(1833,804)`、backpack `(1337,1150)`。当前窗口 logical `(419,263)-(1287,780)`，
  client `853x480`；全屏 2560x1600 中游戏内容约 physical `x647-1927,y385-1110`，hotbar/backpack
  的 y 坐标低于可见内容，result 屏幕位置也不在 GUI 结果槽。
- 已 `SetForegroundWindow` + 全屏截图；物理 `mouse_event` 点击后 `01-after-click` 网格仍空、
  waste 仍在热栏；物理点击脚本两次挂起后被取消。未重启/kill 游戏。
- playerdata 无 `chemical:plastic_fuel`；fuel 未合成/未取物 → **未通过**。
- 证据 `tools/gui_test/evidence/p37/fuel-retry4/`（`00-current.png`、`01-after-click.png`、
  `summary.md`）。

## 20 P3.9 最终 GUI / 多人 / soak / 性能验收（2026-12-05）

P3.8 UI 提交 **22bf005**，后续 **00ba32c** 修复 controller 状态行/Reactor 短通道名；详细记录见
**[p3.9-final.md](p3.9-final.md)**，证据 `tools/gui_test/evidence/p39/`（17 张 P3.8 截图 +
`latest.log` + `run.json`）。最终主树 verify：**SELFTEST 2031/0、779 JUnit（94 套件）、CLIENT 22 render checks**；
发布 jar `release/chemical-1.40.0.jar` **2,414,074 B**（verify 重建 2026-12-06 09:48），SHA-256
`EE2FA3FB49B5AF944317A025DF73924070257320150BA48E99163F6574D1F991`。
Post-fix 真实客户端截图（2026-12-06，jar 1.40.0）已补：controller/overlay 通过，reactor
基础/高级布局与条件 `c25%` 通过（内容有意 2 行）；详见 §1.1/p3.9-final 与
`evidence/p39/ui-fix/`。

### 20.1 真实 GUI（通过；reactor 条件文本 `c25%` PASS）

客户端 jar `chemical-1.37.0.jar` 2,292,086 B（SHA-256
`9FED59A5D4523A8D9E92D86C641C1E49E5A56B2F83B8921BEDD31533FC44B296`），世界
`p3-gui-line`，1280x720/guiScale=2。（这是 15:18 的 P3.8 GUI 采集 jar；最终 ch-test 已部署
1.40.0 `2,414,074 B`。）

- StreamTableScreen：`11-stream-streams-basic`（8 设备/8 边、6 流股、mol/s+g/s）、
  `12-stream-devices-basic`、`13-stream-balance-basic`（持液 191.6368 mol/11046.855 g、
  循环 6.4895 mol/s、加热 10724.20 W）、`14-stream-balance-advanced`、`15-stream-streams-advanced`；
  3 个 Tab + 普通/高级均可见。高级层的逐设备 Δ质量/Δ能量在该观测时刻显示 `-`（未生成趋势值）。
- TopologyOverlay：按 **B**，`20-topology-overlay`（CONVERGED/8 设备/8 边/8 设备状态/6 流股）。
- GuideScreen 第 3 章三页：`31`/`32`/`33`（精馏塔/PID/诊断）。
- ControllerScreen：`40-controller`（SP 50.0、Kp 8.00、Ki 0.250、Kd 0.00、PV/SP/OUT 趋势；
  独立控制器显示“2 格内没有传感器”故障，属预期）。未验证改 PID 参数后的闭环。
- **post-fix 真实截图**：`ui-fix/controller-fixed-real.png` PASS（状态行在按钮下方、无重叠，
  测量/SP/OUT/信号/故障可读）；`ui-fix/overlay-fixed-real.png` PASS（280 px 面板，`1.0818 mol/s`
  完整、无 `… m` 截断）；`ui-fix/reactor-basic-real2.png` PASS（`ort...`/`para` 短名可区分，
  3 行内容未被压）；`ui-fix/reactor-advanced-real2.png` **PASS（布局）**：高级也用 `ort...`/`para`，
  内容仅 2 行（硝酸/硝基甲苯），第 3 行不存在、不再被“基础”按钮覆盖。最新
  `reactor-advanced-real4.png`（task-100 cat-short jar）完整显示
  `T15-95C · c25%` / `T25-110C · c25%`，无 `grou...`/`cat>=...` 截断；条件文本 PASS。
  高级内容列表有意只显示 2 行，不是完整 5 项。
- 保存重进：`50`/`51`/`52`，StreamTableScreen 重新打开且同一 8 设备网络/6 流股恢复；
  ui-fix 的 `40-title`/`41-reentered` 再次保存重进验证世界加载。

### 20.2 多人 / soak / 性能（双客户端部分、true-2h 通过；10 min 补 heap/GC/包量）

- **双客户端部分验证**：两个真实离线客户端 `laoxiaoxu`/`p3client2`，RCON `list` 2/8 → 断线 1/8 →
  重连 2/8；真实桌面截图 `evidence/p39/dual/02`/`03`/`04`。**方块级同步 task-98 PASS**（双向
  1.06–1.43 s，`p39/dual/block-sync/01`–`06`）；双在线区块卸载/重载、客户端鼠标破坏未验证。
- **true-2h clean soak 完成（7326.7 s watch / 122 samples）**：world `p76_clean_2h`，fresh 6 网络/33 设备，
  heater BE 存在，commit ON；**122/122 样本 6/6 CONVERGED**，extractor solute=acetic_acid 全程，
  extract 罐 19.0→**25 312.0 g**，最终 steps **14 472**（外部样本 14 560）。TPS **20.000**，
  MSPT mean **0.652 ms**（0.602–0.719），NaN/Flash 单相/OUTLET_CAPACITY_FULL 均 0。
  extractor rig mass **53 256.00→53 256.00 g（drift 0.000）**；旧线 raw drift **-239.685 g**
  = 硫酸催化剂 sink **-239.850 g**，非催化 drift **+0.165 g**（通过），不是引擎丢料。
  **未采集**（2 h 本身）：堆/GC；由 10 min 6/33 side run 补齐：heap avg 927.57 MB、
  YGC +7/FGC 0、TPS 20、MSPT 0.849/1.568 ms、NIC +24 172 rx/+16 928 tx。内容包热注入同进程
  PASS（1 pack/4 substances/2 reactions/2 groups/1 template/1 route，坏包拒绝）。性能沿用
  §17/task-47（P95 0.448 ms、20 反应器 20.91 µs、网络 230.07 µs）。
- 结论：GUI 通过（controller/overlay/reactor `c25%`；高级内容 2 行）；true-2h 6/6 与质量对账
  通过（催化剂 sink 已解释）；双客户端方块级同步 PASS（区块卸载/背包未测）；内容包热注入通过；
  heap/GC/包量由 10 min 补齐（2 h 本身 GC 窗口未采）。最终 verify **SELFTEST 2031/0、779 JUnit、
  CLIENT 22**；P3.9 整体仍为 partial（fuel 取物/2h GC/双在线区块卸载/P3.7 GUI）。

## 21 P3.9 双端方块同步（task-98，通过）

2026-12-06 09:40，专用服务器 `127.0.0.1:25581`（RCON 25591，world `p39_blocksync`）+ 两个真实
Forge 客户端 `laoxiaoxu`/`p3client2`，RCON `list` **2/8**。测试区：y=99 石平台、x=10 石墙；
观察位 A `(2.5,100,11.5)`/B `(2.5,100,12.5)`（yaw -90, pitch -25），放置位 A
`(7.5,100,10.5)`/B `(7.5,100,14.5)`（yaw -90, pitch 0）。

- **服务端→双端**：RCON `setblock 9 101 12 gold_block`，两窗口均出现金块，首次截到变化
  **+1058 ms**（<2 s）；`setblock ... air` 后两窗口均消失（+1058 ms）。
- **A→B**：A 用真实鼠标滚轮选 hotbar 槽 0（服务端 `SelectedItemSlot`=0 校验）并右键放置
  `(9,101,10)`，服务端 `execute if block` → Test passed；B 窗口 **+1434 ms** 内看到。
- **B→A（反向）**：B 同样真实鼠标右键放置 `(9,101,14)`，服务端确认；A 窗口 **+1406 ms** 内看到。
- **RCON 破坏**：两个方块被 air 移除，两窗口同时消失（+1075 ms）。
- 证据 `evidence/p39/dual/block-sync/`：`01`/`02`/`03`/`04`/`05`/`06` PNG + `summary.md` +
  `server-console.log`（时间戳/RCON/服务端校验）；驱动 `tools/gui_test/p39-block-sync-test.ps1`
  + `block-sync-helper.ps1`。未聚焦客户端显示 ESC 菜单但世界仍渲染，方块在菜单下方可见；放置后
  将放置者 tp 开 1 格避免遮挡。
- 未验证：双在线时区块卸载/重载、客户端鼠标破坏方块（仅 RCON 破坏）、双端 GUI 内容对比。
