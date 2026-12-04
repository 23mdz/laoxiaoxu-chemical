# P3.3 GUI 与专用服务器测试计划及记录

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
| `scenario/datapack/` | 场景数据包：400 g 水进料烧杯 → 泵（60 RPM，EXTRACT）→ 连接管 → 接收烧杯；`/function p3_gui_test:reset` 一条命令复位 |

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
