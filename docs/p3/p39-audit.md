# P3.5–P3.9 独立需求审计（task-81 / P3.9-12）

> **历史审计快照（2026-12-05 21:13–21:24，基线 HEAD `00ba32c`）**。其中的
> 2012/1979、soak FAIL、双客户端未验证等状态**已被后续收口取代**：最终为
> **2031/748/22**、true-2h 通过（催化剂 sink 口径）、双客户端真实窗口 `02`–`04`。
> 当前状态以 [p3.9-report](p3.9-report.md) 与 [p3.9-final](p3.9-final.md) 为准，
> 本文只保留审计当时的证据与建议，不作为发布结论。

> 只读独立审查。审查时间：2026-12-05 21:13–21:24 +08:00。
> 基线：`F:\mod\Chemical` HEAD `00ba32c`，工作区另有 `docs/p3/p3.9-final.md`、
> `tools/gui_test/monitor-p76-takeover.ps1` 两个未提交改动。未运行 `verify.ps1`、
> 未启动客户端或服务器，未修改任何代码/数据/测试/工具。
> 证据来源：`src/**`、`src/main/resources/data/**`、`build/test-results/test/*.xml`、
> `tools/logs/*.log`、`tools/gui_test/evidence/**`、`docs/p3/**`、`changelog.txt`。
>
> 注意：审查期间另一代理正在写
> `tools/gui_test/evidence/p76/clean-soak/takeover2/samples.jsonl`（post-fix soak 仍在跑），
> 涉及它的数字标注了采样时刻；P3.9 证据属“会继续变化”的实时状态。

## 0. 结论摘要

**P0 = 1，P1 = 7，P2 = 6。** 未发现数据丢失、可利用漏洞或必然崩溃的用户可见代码缺陷；
唯一的 P0 是 P3.9 的 2 小时全绿 soak 验收门在审查时刻仍未取得（只有 5/6 的 2 h 运行，
修复后的 6/6 运行尚未跑满 2 h）。P1 集中在三类：证据与文档口径（双客户端、2012/1979、
jar 哈希、725 s）、GUI 验收（P3.7 盐/回收、P3.8 controller/reactor 截图）、以及“真实旧档”
与可读性等交付完整性。

| 范围 | 总评 | 摘要 |
| --- | --- | --- |
| P3.5 热力学/精馏/PFR/分离/设备 | **PASS** | 数据、模型、失败路径与数字均有 JUnit + 日志支撑；GUI/服务器证据 44 检查 0 FAIL |
| P3.6 结构沙盒/通道/路线/JEI | **PASS（JEI 运行态 PARTIAL）** | 67 sandbox JUnit、13 反应/28 通道、路线 30 上限；JEI 未安装，未做运行态验证 |
| P3.7 生存经济 | **服务端 PASS；GUI 盐/回收 FAIL（未通过）** | 303 链检查、221 产品检查、worldgen 160；GUI 盐链与回收仍未确认，根因证据不足以定位代码/夹具 |
| P3.8 趋势/PID/可视化 | **核心 PASS；UI 证据 PARTIAL/FAIL** | 600 样本环形缓冲、PID 61 检查、22 render checks；controller 旧截图重叠、reactor 截断，修正后无有效截图 |
| P3.9 存档/内容包/API/多人/soak | **部分 PASS，验收未闭合** | save 29/content 47/API 11 JUnit 全绿；2 h 全绿与双客户端仍未验证；“真实旧档”为合成旧 tag |
| 通用性/可读性/文档 | **PARTIAL** | 17 个文件 >800 行；存在硬编码 ID、静默 clamp、包解码无界；发布文档多处数字/状态互相矛盾 |

## 1. 审查基线（只读复核）

| 项 | 当前实测 | 证据 |
| --- | --- | --- |
| JUnit | 89 suites / **747 tests / 0 failures / 0 errors** | `build/test-results/test/TEST-*.xml`（聚合脚本，21:05 运行） |
| JUnit 新增 | save 29 + content 47 + API 11 = 87 | 同上，按包聚合 |
| 主树 headless selftest | **2012 [PASS] / 0 [FAIL]**，walkthroughs 0 failure | `tools/logs/selftest.log`（19:50 运行） |
| worktree verify | `PASS=1979 FAIL=0` | `.agents/worktrees/p39-docs-verify/tools/logs/p40-verify-worktree2.log` |
| 客户端 render smoke | **22 [CLIENT-PASS] / 0 [CLIENT-FAIL]** | `tools/logs/client.log:575-597` |
| 数据审计 | 182 substances / 136 reactions / 13 channel reactions / 28 channels / 2 polymers，0 problems | `tools/logs/audit.log` |
| 当前 release jar | `release/chemical-1.40.0.jar` **2,398,754 B**，SHA-256 `66873791B44A502BD37B8A87DD2AB8E454BB9727B16460DA51351035892CEA44`（19:49 重建） | `Get-FileHash`，jar 内 `META-INF/mods.toml` version=1.40.0 |

工作区状态：`git status --short` 仅 `docs/p3/p3.9-final.md`、`tools/gui_test/monitor-p76-takeover.ps1`
为已跟踪改动，另有 6 个未跟踪的 `release/*.jar`；`git log --oneline -3` 显示
`00ba32c / 83b760a / 278c777`（P3.9 相关提交已存在）。

## 2. 逐条结论

### 2.1 P3.5 热力学、精馏、PFR、分离设备

| 编号 | 验收点 | 结论 | 证据 |
| --- | --- | --- | --- |
| 5.1 | NRTL 参数/方向、γ-φ、苯-甲苯 ideal、乙醇-水独立验证 | **PASS** | 4 个二元对数据文件；`NrtlActivityModel.java:147` 缺对/超温抛 `MissingThermoDataException`；`GammaPhiVleModel.java:37` 显式 `phi = 1`；`ThermoValidationTest.java:26-63` 逐条断言独立验证点（共 3 点，含 1 atm 共沸）；JUnit thermo 11 suites/102 tests 全绿 |
| 5.2 | 精馏 CMO/标准案例/诊断/能量 | **PASS（设计受限已声明）** | `DistillationSolver.java` 输入/干级/负流量/VLE/能量残差均显式失败；`DistillationColumnDevice.java:158-168` `cmo=0`/部分冷凝/非平衡再沸器 → `DIST_UNSUPPORTED_MODE`；`StandardCaseTest.java:75-76` 断言 x_D≈0.759、x_B≈0.216；报告已写明 x_D≥0.80 未达、能量残差 1.64%（`p3.5-report.md:97-119`） |
| 5.3 | PFR 串联 CSTR 近似与收敛 | **PASS** | `PfrDeviceTest.java:96-149` 对 1/2/5/10/20/50/100 段断言串联 CSTR 公式与 100 段 <0.5%；`PfrDevice.java:715-751` 温度越界/不收敛显式诊断；JUnit 45 项（25+20） |
| 5.4 | 萃取/结晶/干燥范围与失败状态 | **PASS** | 三个 `*Diagnostics` 共 16 个 `SEP_*` 失败码；`CrystallizerDevice.java:28-40` 明确“不是固定比例、由溶解度与衡算驱动”；JUnit 92 项（24+10+18+15+9+16） |
| 5.5 | 设备模型/纹理/动画/状态反馈非空壳 | **PASS** | 5 个方块均有原创模型、`facing/active` blockstate（如 `blockstates/pfr_reactor.json` 指向 `pfr_reactor_active.json`）、`.mcmeta` 发光/回流动画纹理（`assets/chemical/textures/block/{pfr,extractor,crystallizer,dryer,distillation}_*`）；运行态靠 blockstate 发光 + `ProcessScreen` metrics/诊断反馈，**没有**为这 5 个设备单独注册 BER（`ChemicalMod.java:230-235` 的 BER 只注册 vessel/pump，不能当作 5.5 的证据） |
| 5.6 | 真实 GUI/专用服务器证据 | **PASS（jar 版本见 P2-6）** | `evidence/p35/` 52 张 PNG；`evidence/p35/server/results.json` 44 检查，36 PASS + 8 INFO、0 FAIL；6 网络/33 设备 CONVERGED（`p3.5-report.md:181-214`） |

补充：P3.5 的“>120 s 长期浸泡、双客户端、分配率插桩、概览相机朝向”在
`p3.5-report.md:229-246` 明确列为未验证，未发现把未验证写成通过。

### 2.2 P3.6 结构沙盒、通道、多路线、JEI/GUI

| 编号 | 验收点 | 结论 | 证据 |
| --- | --- | --- | --- |
| 6.1 | 模板真跨底物 | **PASS** | `core/sandbox` 67 JUnit；`ReactionTemplateDataTest` 用同一模板跑苯→氯苯、甲苯/苯酚→邻/间/对位、乙醇→乙烯、乙烯+H2、苯乙烯加氢；`SandboxTemplates.java:3-11` 明确模板是作者声明的局部子图、不是在线反应引擎 |
| 6.2 | 结构变换/价态/守恒 | **PASS** | `MolecularGraphTransformationTest`、`ConservationChecker`、`ValenceChecker`；父反应无顶层计量（`p3.6-report.md:66-76`） |
| 6.3 | 通道条件（温度/pH/溶剂/相/催化剂/poison） | **PASS** | 数据审计 `channel_reactions=13 channels=28 problems=0`；`P36ChannelSelfTest` 在真实 `ServerLevel` 70 项（`tools/logs/selftest.log:2151` 起）；父反应 `priority=-1`、旧单通道兼容（`p3.6-report.md:79-93`） |
| 6.4 | 多路线发现/RouteScreen | **PASS** | `RouteBrowser` 30 路线/目标、节点预算 200000、`truncated` 标记；客户端 `route screen built - 6 control(s), 30 target(s)`（`tools/logs/client.log:594`）；专用服务器 12 条 ethyl_acetate 路线（`p3.6-report.md:95-109`） |
| 6.5 | JEI 运行态 | **PARTIAL** | 只有 `ChemicalJeiPlugin` 代码与数据源断言；GUI 证据明确“客户端未安装 JEI”（`gui-test-plan.md:1163`），P3.6 §7 未把 JEI 列入未验证项 |
| 6.6 | 硬编码物质/固定比例 | **PARTIAL** | 引擎本身无固定比例；但 `SandboxTemplates.java:111/134` 硬编码 `hydrogen`/`water`，`StandardDistillationCase.java:76-77` 硬编码 `ethanol`/`water`（详见 P2-3） |

### 2.3 P3.7 生存经济

| 编号 | 验收点 | 结论 | 证据 |
| --- | --- | --- | --- |
| 7.1 | worldgen 资源（盐/石灰石/硫/泥炭） | **PASS** | 4 组 configured/placed feature + 4 个 biome modifier；`WorldgenResourceSelfTest` 160 checks 0 failure（`selftest.log:2563`）；真实世界坐标挖掘证据（`gui-test-plan.md:1134-1146`） |
| 7.2 | 三链（生物质/盐硫/塑料） | **PASS** | `SurvivalEconomySelfTest` 303 checks 0 failure，A/B/C=true（`selftest.log:3105`）；真实 loot table/RecipeManager/Vessel/ODE，无 mock（`selftest.log:2809-3035`） |
| 7.3 | PolymerDescriptor（PE/PS） | **PASS** | `core/polymer` 测试 + `PolymerProductSelfTest` 221 checks（`selftest.log:2788`）；`PolymerDataTest` 校验 2 个数据文件与物质注册一致 |
| 7.4 | ≥5 类产品用途 | **PASS** | 6 类（PIPE/PLASTIC/FILTER/INSULATION/COATING/GREASE）+ fuel；9 条设备/建筑替代配方，自测扫描“产品必须被配方消耗”（`p3.7-economy.md:97-111`） |
| 7.5 | 三条回收闭环 | **PASS（服务端）** | 机械/热解/溶剂闭环，16 条配平配方、三闭环断言（`p3.7-polymer.md:130-164`）；GUI 见 7.7 |
| 7.6 | 电解质边界 | **PASS（有语义限制）** | 电解按“每 100 tick 连续放气”建模，避免产气撑满容器抑制反应；`p3.7-economy.md:174`、`docs/13:136` 明确该边界 |
| 7.7 | P3.7 GUI 盐链/回收 | **FAIL（未通过）** | `gui-test-plan.md:1148-1153/1191-1200` 明确未通过；`evidence/p37/retry2/14-salt-shift.png` 显示输出槽仍有 2×salt、`15-salt-inventory.png` 无 salt；`71-recycle-recipe.png` 网格 2 waste 但输出槽空。根因不能仅凭证据判定（见 P1-5） |

补充：`p3.7-economy.md:161-176` 如实列出等温钳制、乙酸平台试剂、芳烃支线、连续放气等限制。

### 2.4 P3.8 趋势、PID、可视化

| 编号 | 验收点 | 结论 | 证据 |
| --- | --- | --- | --- |
| 8.1 | 趋势环形缓冲/订阅/包预算 | **PASS** | `TrendRecorder.java:30-37` 600×1 Hz、最大 16 通道/86400；`readSince` 用调用方缓冲、每请求一次快照分配；`TrendService.java:43-52` 1 Hz、≤200 样本/包、>400 落后重同步、仅订阅设备采样 |
| 8.2 | PID 仿真时间/抗饱和/故障 | **PASS** | `PidController` 条件积分、测量微分、无扰切换、锁存故障/安全输出（`PidController.java:10-22/303-344`）；`ControllerBlockEntity` 用 0.05 s/tick 仿真时钟（`:34-36`）；`selftest.log:3109-3113` 闭环 40.193 °C/带宽 0.193 °C、61 checks |
| 8.3 | StreamTable/Overlay/Ponder | **PARTIAL** | 22 render checks 覆盖 stream table/overlay（`client.log:596-597`）；`31/32/33` 三页 guide 存在；但 `33-guide-ch3-p3.png` 把 page 3.3 正文三行又画进图内 callout（`GuideScreen.java:792-797` 复用同一 lang key），视觉上重复；`20-topology-overlay.png` 的流股行被 `plainSubstrByWidth` 截成 `1.0818 m`（`TopologyOverlay.java:162-163`） |
| 8.4 | 美术统一 | **PASS** | `[CLIENT-RENDER] 30 attachable apparatus, 12 model families, 3784 vertices, 0 failure(s)`（`client.log:597`）；30 个附件模型/12 家族均通过渲染冒烟 |
| 8.5 | UI 截图重叠/截断 | **FAIL（未验证为 PASS）** | `40-controller.png` 确认故障/来源按钮压住 PID 状态行；`evidence/p36/10-reactor-basic.png` 确认通道名截断（“甲苯…”）与内容行被“高级”按钮裁切；代码已在 `ControllerScreen.java:48`（imageHeight=240、状态移到 y+188）与 `ReactorScreen.java:365/413/527` 修复，但修正后的 controller/reactor 截图未取得；新出现的 `controller-fixed.png` 实际是管道加热器 GUI，不是 controller，不能作为证据 |

### 2.5 P3.9 存档、内容包、API、多人、soak

| 编号 | 验收点 | 结论 | 证据 |
| --- | --- | --- | --- |
| 9.1 | SaveSchema v2/迁移/真实旧档 | **PARTIAL** | 五类 schema + 迁移链 + defaults（`SaveSchema.java:110-115`）；JUnit save 29 全绿；`SaveMigrationSelfTest` 41 PASS、真实 `ServerLevel` 保存→region NBT→卸载→重载（`selftest.log:3169-3223`）。但旧 tag 是代码合成（`SaveMigrationSelfTest.java:99-104`），不是 1.35/1.36 实际存档（P1-6） |
| 9.2 | ContentPack schema v2 | **PASS** | `ContentPackManifest.CURRENT_SCHEMA=2`；路径逃逸/绝对路径/symlink/超大文件/超量条目/非有限数/未来 schema 均有测试（`ContentPackValidationTest` 21 个测试方法 + 1 个 `@AfterEach`）；测试包 4 物质/2 pattern/1 模板/2 反应/1 路线（content 47 tests 全绿） |
| 9.3 | API ServiceLoader | **PASS** | `com.chemical.api` 稳定面 + `DeviceModelProvider`/`PropertyProvider`；坏 provider 隔离、报告有界（`ApiExtensions.java:146-232`）；11 API JUnit 全绿 |
| 9.4 | core 不依赖 MC | **PASS（有豁免）** | `CoreNoMinecraftTest` 扫描 `core/**` 与 `api/**`；唯一豁免 `PolymerCatalog.java:11-12` 的 Forge import（P2-4） |
| 9.5 | guards | **PARTIAL** | `SaveGuards` 有界字符串/列表、NaN→有限 fallback（`SaveGuards.java:33-78`）；但 `TrendDataS2C.decode` 对 count/channelCount 无上限（`ChemicalNetwork.java:460-476`），BE 读取 NBT 有静默 clamp/NaN 通道（P2-1/2） |
| 9.6 | 双客户端 | **FAIL（证据不足）** | 见 P1-1 |
| 9.7 | 2 h soak | **FAIL（验收未闭合）** | 见 P0-1 |
| 9.8 | 性能 | **PARTIAL** | `p3.9-final.md:95-103` 明确 P3.9 未重测，沿用 P3.5/task-47（10 级精馏 P95 0.448 ms、20 反应器 20.91 µs/tick/reactor）；未把未测写成通过 |
| 9.9 | 安全 | **PASS** | 内容包路径/symlink/尺寸/条目限额；快照请求 64 格范围 + 10 tick 冷却（`ChemicalNetwork.java:514-517`）；API provider 隔离 |
| 9.10 | 文档/版本/发布证据 | **FAIL** | 见 P1-2/P1-3 |

### 2.6 通用性/性能/可读性

| 编号 | 验收点 | 结论 | 证据 |
| --- | --- | --- | --- |
| G1 | 物质/反应/设备 ID 硬编码 | **PARTIAL** | 设备/反应 ID 基本数据驱动；物质 ID 硬编码见 `PolymerProducts.java:114-155`、`DilutionSafety.java:24/34`、`VesselInteractions.java:252-254`、`StandardDistillationCase.java:76-77`、`SandboxTemplates.java:111/134`（P2-3） |
| G2 | 固定比例 | **PASS** | 结晶器明确非固定比例（`CrystallizerDevice.java:28-40`）；分离模型失败显式；未发现按常数比例分流的核心逻辑 |
| G3 | >800 行文件 | **FAIL（17 个）** | 见 P1-7 |
| G4 | 静默 clamp/NaN | **PARTIAL** | 核心设备多为“校验不 clamp”；但 BE 参数 getter/加载存在静默 clamp，`simDTdt` 等 NBT 读取无有限性检查（P2-1） |
| G5 | 包长/NaN 守卫 | **PARTIAL** | BalanceSnapshot 行数/文本有上限（`BalanceSnapshot.java:44-62`）；趋势包解码无上限（P2-2） |

## 3. P0/P1 关键项详述

### P0-1 P3.9 2 小时全绿 soak 未取得

**事实**
- 唯一跑满 2 h 的 clean 运行：`tools/gui_test/evidence/p39/soak2/results.json`，120 个样本、
  7,204.3 s，**每个样本 `converged=5`**；`summary.md` 记录 `network@28,200,4`（extractor）
  `DEVICE_FAILED`、steps=49/sim=24.5 s。这不是“2 h 6/6”。
- 修复后（P3.9-9 容量满受控暂停）的已归档短跑：`evidence/p76/clean-soak/results.json`
  watch 305.1 s / 5 samples，5 个样本均 6/6，但脚本 `:148` 要求 `samples>=9`，故唯一的
  FAIL 是“样本数不足”，不是网络不收敛；`failure.json` 另有 RCON transport aborted。
- 审查时刻正在跑的 `evidence/p76/clean-soak/takeover2/samples.jsonl`：到 21:23:45 共
  1,807.5 s / 30 samples，30 个样本全 6/6、`solute=acetic_acid`、extract 193.45–195.06 g
  循环、无 NaN；**尚未到 7,200 s，也没有 results/summary**。
- 监控脚本只能数 `status=CONVERGED` 的个数（`monitor-p39-soak2.ps1:24-31/56/66-67`），
  无法区分“运行中”与“容量满受控暂停”；`FlowsheetRun.java:353-373` 会把
  `CAPACITY_EXCEEDED` 改写为 `status=CONVERGED` + `OUTLET_CAPACITY_FULL`。因此现有
  soak 监控即使全绿，也不能证明六条网络在 2 h 内都在推进。
- P3.9-9 的单测覆盖：`P35DevicesSelfTest.java:698-746`（full tank → `OUTLET_CAPACITY_FULL`，
  不丢料、排液后恢复），但没有 2 h 尺度验证。

**判定**：2 h 全绿是 P3.9 的最低验收门，当前不成立；P3.9 报告自己也写了“不得把 7204 s 的
5/6 当作全绿 2 h soak”（`p3.9-report.md:119`）。这是 P0（release gate），不是“已知限制”。

**建议**：把 takeover2 跑满 ≥7,200 s；监控加“每网络身份/暂停码/产物推进/守恒”字段；
归档 results/summary；若不能跑满，P3.9 只能以 partial 交付且不得进入“完成”状态。

### P1-1 双客户端证据不足且文档自相矛盾

**事实**
- `p3.9-final.md:50-59` 称“Partially verified with two real clients”，`list` 2/8、
  6 网络/33 设备 CONVERGED；证据指向 `evidence/p39/dual/`。
- 同文件 `:115-119` 与 `:136` 却写 “Two-client multiplayer is still **not verified**
  (authentication/Realms blocked the second client)”“Two-client remains unverified”；
  `p3.9-report.md:113-115` 把它列在“已知未验证”标题下，`:194-197` 又说“双客户端…仍未验证”；
  `gui-test-plan.md:1228-1229` 明确写“双客户端未验证：本环境只有 1 个离线账号/1 个 HMCL 实例”；
  `docs/14-p3.8-visualization.md:156` 同。
- 图片证据：`01-two-clients.png` 与 `02-two-clients-after-reconnect.png` 实际是 HMCL
  账户列表 + “游戏意外退出/游戏非正常退出”崩溃对话框，不是两个游戏窗口；没有一张图能
  证明两个客户端同时在游戏内。
- 服务端日志 `dual/server-console.log` 确实有两个账号登录：`p3client2` 20:08:46
  （行 985-987）、`laoxiaoxu` 20:10:05（行 1088-1090）；重叠 71 s 后 `p3client2`
  20:11:16 断开（行 1095-1096）、20:11:38 重连（行 1196-1198）。这只能证明“两个账号
  先后/短暂同时连入”，不能证明 `list=2/8`（日志中没有该输出）、双端同步、
  方块变更可见或区块卸载恢复。
- 结论：功能可能部分可用，但**证据不足以支撑“已用两个真实客户端验证”**，且多处文档状态
  互相冲突。

**建议**：用两个真正可见的游戏窗口重跑：截图包含两个游戏画面；在游戏内执行 `list` 并截图；
做一次 A 放方块/B 看到、B 改参数/A 看到的交互；随后统一所有文档状态为“部分验证/未验证”之一，
`p3.9-final` §2 与 §6 二选一。

### P1-2 2012/1979 与 “未 commit” 口径错误

- `p3.9-report.md:49` 写 `PASS=2012`，`:55-56` 指定证据为 worktree 的
  `p40-verify-worktree2.log` 与 worktree `selftest.log`；但 worktree verify 实际是
  **`PASS=1979`**（`p40-verify-worktree2.log`），worktree `selftest.log` 也只有
  **1979** 个 `[PASS]`（`Select-String` 计数）。2012 来自主树 `tools/logs/selftest.log`
  19:50 的运行（2012 [PASS]/0 [FAIL]）——不是报告引用的那一份。
- `docs/09-changelog-and-roadmap.md:42`、`docs/p3/p3.9-save-api.md:229` 用 **1979**；
  `changelog.txt:113/122` 用 **2012**；`release/CHANGELOG.txt:113/122` 用 **1979**。
  发布报告 `p3.9-report.md:143` 声称两份 changelog“保持一致”，实际不一致。
- `p3.9-save-api.md:240` 写“未 commit（按任务要求）”，但 `git log` 已有
  `278c777/83b760a/00ba32c` 三个 P3.9 提交。
- `p3.9-report.md:32-35` 称 worktree 从 HEAD `852fc29` 创建并补 3 个未跟踪资源；
  当前树这三个文件已被跟踪（committed），描述已过时。

**建议**：按“哪一次运行、哪个日志”重写 §3 表格；统一 1979/2012 的唯一口径
（建议主树 2012 + 单独注明 worktree 1979 的差异原因）；撤掉“未 commit”；
更新 HEAD/未跟踪文件的描述。

### P1-3 发布 jar 哈希/大小与文档不符

- 报告 `p3.9-report.md:28-29`：**2,392,172 B**，SHA-256
  `1DB30C2B950778DCAE6CAC50504C7DC07BE5161390D845E86A78A049D598EA87`。
- 当前 `release/chemical-1.40.0.jar` 与 `build/libs/chemical-1.40.0.jar`：
  **2,398,754 B**，SHA-256
  `66873791B44A502BD37B8A87DD2AB8E454BB9727B16460DA51351035892CEA44`
  （19:49:43 构建）。该构建**早于** `83b760a`（20:12:52，双客户端提交）与
  `00ba32c`（21:08:31，controller 状态/Reactor 短通道名修复），因此发布目录里的 jar
  不含 HEAD 最新的 controller/reactor 修复；报告的哈希则来自更早的 worktree 构建
  （15:41 verify 之后的大小仍写成 2,392,172 B）。
- jar 内 `mods.toml` version=1.40.0、entries=1647、`jar-audit.log` 0 problems；
  代码本体不是坏包，但“发布 jar = 报告哈希”不成立，用户按报告校验会失败。

**建议**：二选一——用当前源码重新冻结并更新大小/哈希；或明确“报告哈希是 worktree
验证构建，发布目录已有后续重建”，附 `git describe --dirty` 与构建命令。

### P1-4 P3.8 UI 截图重叠/截断与无效替代证据

| 证据 | 现象 | 代码状态 |
| --- | --- | --- |
| `evidence/p39/40-controller.png` | “确认故障”“来源：容器温度”按钮压住 `测量值/设定值/输出/积分项` 状态行（可见重叠） | `ControllerScreen.java:48` 已把 imageHeight 改 240，状态移到 `topPos+188`（`:217`），按钮行在 18–180 |
| `evidence/p36/10-reactor-basic.png` | 通道名显示“甲苯…”（截断且重复），第 4 行“内容物”被“高级”按钮裁切 | `ReactorScreen.java:365`（基础层最多 4 行）、`:370`（基础层用 short name）、`:413`（有通道时内容 3 行）、`:527`（# 后短名） |
| `evidence/p39/controller-fixed.png` | 实际画面是“管道加热器”（换热器）GUI，**不是 controller**，不能证明 controller 修复 | — |
| `evidence/p39/20-topology-overlay.png` | 流股行被截成 `… 1.0818 m`（mol/s 的 m 之后被裁）；最后一行紧贴“诊断 (2)” | `TopologyOverlay.java:162-163` 固定 `plainSubstrByWidth(text, PANEL_WIDTH-10)` |
| `evidence/p39/33-guide-ch3-p3.png` | page 3.3 正文 3 行又被画进图内 callout，像重复文本 | `GuideScreen.java:792-797` 的图内 mockRow 复用 `page.3.3.line.1-3` |

`p3.9-final.md:32-42` 已如实写“code verified, screenshot pending”，但同文件
`:19-30` 的验收表仍把 ControllerScreen 标 PASS（基于有重叠的旧图），
且“修正后”的唯一新图是错的。因此 P3.8 UI 不能按“已通过”收口。

**建议**：重截 controller/reactor 两个面板（真实 1.40.0 release jar），替换
`controller-fixed.png`（当前文件名有误导）；GuideScreen 3.3 的图内 callout 改用
不同的说明文案；Overlay 改为截断后补省略号或缩短数值格式，避免 `1.0818 m` 这类半截单位。

### P1-5 P3.7 GUI 盐/回收：证据无法定位代码/夹具

**事实链（全部来自 `evidence/p37/retry2/`，脚本 `run-p37-fix-gui.ps1:8/49/66`）**
- 脚本 `ShiftClick` = 按住 Shift → 点击 → 松开；盐链在放置盐水瓶后 `Start-Sleep 1`，
  先 `Snap 13-salt-recipe.png`，随后 `ShiftClick 716,252` 并 `Snap 14-salt-shift.png`。
  14 里输出槽仍有 **2×salt**，说明这一击没有取走产物（或截图早于客户端结果槽刷新），
  紧接着关闭工作台、打开背包的 `15-salt-inventory.png` 被 `gui-test-plan §19.3` 判读为无 salt；
  该截图分辨率不足以独立复核“无 salt”，且没有 playerdata 可交叉验证。
- 回收链同一次运行：`20-fuel-recipe.png` 的 tooltip 正好盖住输出槽（无法从图判断），
  `21-fuel-shift.png` 里网格已清空（20 中的 2 个 waste 不在网格）、出现
  **“新配方已解锁！请检查你的配方书”**；但“解锁”也可能由获得原料触发，不能单独证明合成，
  `22-fuel-inventory.png` 又无法唯一辨认 fuel。报告 `gui-test-plan.md:1160-1161`
  仍判“2 waste→2 fuel 未确认”，而 `13-P3.7-economy` 也说 playerdata 的 fuel 来自 give，
  这个结论至少需要重跑/读 NBT 才能确认。
- 证据目录没有任何 playerdata/NBT（`tools/gui_test/evidence` 下无 `playerdata` 文件），
  文档多次引用的“playerdata 无 salt / 无 fuel”无法复核。
- 代码侧：`salt_brine.json`/`salt_from_brine.json`/`salt_powder.json` 数据正常，
  `ChemicalRegistries.java:310` 注册 `chemical:salt`，`PolymerProductSelfTest`/数据审计
  均通过；GUI 走的是原版工作台 Menu，没有 mod 侧取走路径。

**判定**：现有证据**不能证明是代码缺陷**；更像 GUI 自动化时序/点击夹具问题
（shift-click 在结果槽尚未刷新的窗口内点击）。但证据同样不足以证明“盐/回收确实失败”，
作为验收项只能维持 **FAIL/未通过**，不能标通过，也不能把原因写成代码 bug。

**建议**：写一个服务端 Menu 级确定性测试（构造玩家 + `CraftingMenu`，simulate take，
断言背包 NBT）或重跑 GUI 时在 `ShiftClick` 前等待结果槽非空（例如 2–3 s 并轮询截图），
同时把 playerdata 复制到 evidence；更新 `gui-test-plan §19` 的“回收未确认”结论。

### P1-6 “真实旧档”是合成 tag，不是真实旧存档

- `p3.9-report.md:19/66` 标“真实旧档 `SaveMigrationSelfTest` 41 PASS”。
- `SaveMigrationSelfTest.java:29-30` 自述：在 live `ServerLevel` 里喂
  “pre-P3.9 tag（the format written by 1.35-1.38）”，`:99-104` 的五段
  `legacyVesselTag()/legacyPumpTag()/…` 都是代码构造；没有加载任何 1.35/1.36 的真实
  `level.dat/region`。
- 真实部分：`saveEverything` 写 `region/r.0.0.mca`、磁盘压缩 NBT round-trip、卸载/重放
  BE、幂等（`selftest.log:3169-3223`）——这些确实有价值。
- `p3.9-save-api.md:244-245` 也承认“未做停服→重启→再进整进程重启测试”；因此
  “真实旧档 load/save/卸载/重进”中的“旧档”应改为“合成旧 tag”。

**建议**：用 1.35/1.36 生成的存档（至少一个 region + level.dat）做一次真实加载，或把
验收项改名为“合成旧 tag + 真实 ServerLevel 磁盘 round-trip”，避免用户误读。

### P1-7 17 个文件 >800 行

| 行数 | 文件 |
| ---: | --- |
| 1946 | `src/main/java/com/chemical/apparatus/flowsheet/ProcessUnits.java` |
| 1848 | `src/main/java/com/chemical/debug/ChemistrySelfTest.java` |
| 1610 | `src/main/java/com/chemical/blockentity/VesselBlockEntity.java` |
| 1539 | `src/main/java/com/chemical/debug/P35DevicesSelfTest.java` |
| 1491 | `src/main/java/com/chemical/debug/SurvivalEconomySelfTest.java` |
| 1368 | `src/main/java/com/chemical/debug/ProductionLineSelfTest.java` |
| 1304 | `src/main/java/com/chemical/core/unitop/distillation/DistillationSolver.java` |
| 1245 | `src/main/java/com/chemical/reaction/ReactionEngine.java` |
| 1130 | `src/main/java/com/chemical/debug/NetworkSelfTest.java` |
| 1119 | `src/main/java/com/chemical/command/ChemicalCommands.java` |
| 1061 | `src/main/java/com/chemical/debug/ContainerSelfTest.java` |
| 1049 | `src/main/java/com/chemical/core/unitop/pfr/PfrDevice.java` |
| 999 | `src/main/java/com/chemical/debug/DistillationDeviceSelfTest.java` |
| 988 | `src/main/java/com/chemical/client/GuideScreen.java` |
| 974 | `src/main/java/com/chemical/content/ContentPack.java` |
| 937 | `tools/audit_data.py` |
| 812 | `src/main/java/com/chemical/debug/FlowsheetSelfTest.java` |

其中 `ProcessUnits`、`VesselBlockEntity`、`DistillationSolver`、`ReactionEngine`、
`ContentPack` 是产品代码；其余多为自测/调试代码。>800 行本身不致错，但已明显超过
项目自己给出的可读性红线，且 `PfrDevice`/`DistillationSolver` 都是关键数值路径，
改一处需要全文件重读，回归风险高。

**建议**：按职责拆分（PFR 能量/组成/诊断；精馏输入/结果/迭代；ProcessUnits 按设备类型
拆为多个 package-private 类；Vessel 的 NBT/侧面板/模拟拆出；debug 套件按链拆文件）。
至少先把 4 个产品级 >1,200 行文件拆开。

## 4. P2 清单

### P2-1 BE 静默 clamp / NaN 通道
- `ContinuousProcessBlockEntity.java:316`（PFR 段数 1..100）、`:348`（feedStage
  1..columnStageCount）、`:354`（回流比 0..100）：getter 直接静默 clamp，没有诊断；
  GUI/网络输入的非法值不会反馈给玩家。
- `VesselBlockEntity.java:1365-1374`：load 时对 `dose/maxDose/thermoSetpoint/
  thermoHysteresis` 静默 clamp；`:1376` 的 `simDTdt` 直接 `getDouble`，NaN 会原样进入。
- 对照：`SaveGuards.java:33-56` 有 `finite/clamp`，但只在迁移路径使用；
  `ContinuousProcessBlockEntity` 的 getter 未走该保护。
**建议**：在命令/网络入口校验并回显错误，在 `load()` 使用 `SaveGuards.finite`；
对 clamp 加一条一次性诊断/日志。

### P2-2 趋势包解码无界
`ChemicalNetwork.java:460-476` 的 `TrendDataS2C.decode` 直接 `readVarInt` 后
`new float[count]` / `new float[count * channelCount]`，没有上限、没有负数校验、
没有 NaN 过滤；`encode` 也不校验数组长度与 `count/channelCount` 一致。
当前服务端 `TrendService` 自身限 200/16，所以正常路径安全；但损坏/恶意 S2C 包会造成
客户端 OOM/负数组。`BalanceSnapshot` 的行数/文本有上限（`BalanceSnapshot.java:44-62`），
可对照加 caps。

### P2-3 物质 ID 硬编码（可扩展性）
- `item/PolymerProducts.java:114-155`：PE/PS 物质 ID 与 100/200/50 g 含量写死在 Java；
  新增聚合物/产品需要改代码+重编译，不能只加数据。
- `chemistry/DilutionSafety.java:24/34`：`"sulfuric_acid"`；`interaction/VesselInteractions.java:252-254`：
  `"sucrose"`；`core/unitop/distillation/StandardDistillationCase.java:76-77`：
  `ethanol`/`water`；`core/sandbox/SandboxTemplates.java:111/134`：`hydrogen`/`water`。
  其中标准案例/模板是测试/文档用途，可接受；前两处属于真实玩法规则，建议至少
  抽成数据或集中常量。

### P2-4 core 仍依赖 Forge
`core/polymer/PolymerCatalog.java:11-12` `import net.minecraftforge.fml...`，
`CoreNoMinecraftTest.java:33-37/53-56` 显式豁免。文档已如实写明，但“core 纯 Java”
在严格意义上不成立；建议把 catalog 的 Forge 发现逻辑移到 `content/` 适配层。

### P2-5 JEI 只验证数据源，未验证运行态
`gui-test-plan.md:1163` 明确客户端未安装 JEI；`p3.6-report.md:170` 的未验证列表没有
JEI 这一项；`p3.7-economy.md:158-159` 也只说“JEI 数据源”。P3.6 报告的 JEI 类别
（最多 80 目标、每目标 3 路线）没有运行态截图/日志。建议在 GUI 计划中单列“未验证”，
或在带 JEI 的客户端跑一次。

### P2-6 证据版本/playerdata 缺口
- P3.5 GUI `evidence/p35/run.json` 的 jar 是 `chemical-1.35.0.jar`（1,731,789 B），
  但 P3.5 里程碑是 1.36.0；P3.9 GUI `p3.9-final.md:14-17` 用
  `chemical-1.37.0.jar`（2,292,086 B），不是 1.40.0 release jar（2,398,754 B）。
  两轮 GUI 都是在版本号尚未 bump 的开发构建上跑的，报告未说明。
- `gui-test-plan.md:1138-1141` 引用 playerdata NBT 作为盐/石灰石/硫/泥炭证据，但
  `tools/gui_test/evidence` 下没有任何 `playerdata` 文件；`p37` 的“playerdata 有/无”
  结论都不可复核。
建议：GUI 验收统一使用待发布 jar，并把 playerdata/存档 NBT 复制进 evidence。

## 5. 未覆盖 / 限制

- 未运行 `tools/verify.ps1`、`gradlew test`、客户端或服务器；JUnit 数字来自 21:05 的
  `build/test-results/test`，selftest 数字来自 19:50 的 `tools/logs/selftest.log`，
  不代表审查时刻重新构建的结果。
- 没有独立执行长时 soak 或双客户端；相关判断基于已有证据文件与实时写入的 takeover2。
- 未逐张复核 `evidence/p35/` 的 52 张图与 `evidence/p36/` 的全部截图，只抽查了
  controller/reactor/stream/overlay/guide 的关键图。
- 未审计纹理版权/美术质量，只核对“模型/纹理/动画/状态反馈存在且非 cube_all 占位”。
