# 发布页文案（Modrinth / CurseForge）

> 本文件是 **1.50.0** 的发布页底稿，可直接粘贴到 Modrinth/CurseForge。
> 截图/GIF 目前只有**占位路径**：仓库不收录大图（`tools/gui_test/evidence/` 被 `.gitignore` 忽略），
> 发布前需要按「截图与 GIF」一节补 12 张截图 + 3 条 GIF，页面才算“无占位”。

## 页面元信息

| 字段 | 值 |
| --- | --- |
| 名称 | **Chemical（化学）** |
| 模组 id | `chemical` |
| 版本 | `1.50.0`（`gradle.properties` 的 `mod_version`） |
| Minecraft | 1.20.1（`[1.20.1,1.21)`） |
| 加载器 | Forge 47.4.28（`[47,)`） |
| Java | 17 |
| 作者 | laoxiaoxu |
| 许可证 | MIT（代码/数据/文档；素材见 `ASSET_NOTICE.txt`） |
| 源码/主页 | <https://github.com/laoxiaoxu/chemical> |
| 问题追踪 | <https://github.com/laoxiaoxu/chemical/issues> |
| 图标 | `art/logo_128.png`（已入库）/ jar 内 `logo.png` |
| 建议分类 | Technology、Utility、Automation（以平台可选项为准） |

## 短描述（≤150 字符，直接粘贴）

> 在 Minecraft 里做拟真化学实验：208 种物质、玻璃仪器、加热/蒸馏/结晶、危险与药物效果，还能搭连续产线。Forge 1.20.1。

## 长描述（直接粘贴）

**Chemical** 把一套化学实验台搬进 Minecraft：烧杯、烧瓶、冷凝管、分液漏斗、滴定管、研钵、天平，
加上加热套、冷却夹套、温度计与泵。你把真实物质倒进玻璃仪器，控制温度、压力与搅拌，
它们会按化学规律反应、蒸馏、结晶、萃取——不是“合成台配方”，而是**会算的仿真器**。

它不要求你懂化学。第一个实验只需要烧杯、水、盐和加热套：倒进去，升温，观察溶解与温度变化。
再往后，你可以用泵和管道把设备连成装置网络，用 CSTR、闪蒸、换热器、精馏塔、萃取器、结晶器、
干燥器、压缩机、吸收塔、气体分离、焙烧炉、电解槽搭出**连续产线**，用 PID 控制器保温，
用流股表和拓扑叠加看整条线在做什么。

它也是一个**有后果**的化学模组：超压会排气/暴鸣，强酸会腐蚀，毒性气体会扩散，可燃气体可能爆炸——
事故规模有上限、可以关。物质有危险分级与暴露途径，也有游戏内药物效果维度（仅游戏语义，
不是现实医疗/毒品指导）。

模组用数据驱动：208 种物质、138 条反应（13 条多通道 / 28 通道）、99 件器材（60 件可放置）、
15 个连续流程设备，全部是可被内容包替换/删除的 JSON。整合包作者可以用内容包加物质/反应，
用服务器配置调安全与资源密度；附属模组可以走稳定 API 与 ServiceLoader 扩展。

**这个模组不提供合成指南**：它告诉你“这是什么、有什么性质、会发生什么”，
不告诉你在现实里“怎么做”。见下方“无合成指南”。

## 功能列表（1.50.0）

- **208 种物质**：密度、摩尔质量、沸点/熔点、颜色、危险分级；固/液/气三态。
- **138 条反应**：131 条 ODE 化学（含 13 条多通道反应 / 28 通道）+ 7 条单元操作；动力学、催化剂与失活、可逆平衡、压力耦合。
- **99 件器材 / 60 件可放置**：烧杯/烧瓶/试管/冷凝管/分液漏斗/滴定管/研钵/天平、加热套、冷却夹套、温度计、阀门等。
- **15 个连续设备**：CSTR、闪蒸罐、换热器、储罐、加热器、PFR、萃取器、结晶器、干燥器、精馏塔、压缩机、吸收塔、气体分离、焙烧炉、电解槽。
- **装置网络与自动控制**：泵/管道/红石、PID 控制器、温度计开关、比较器读数；流股表与拓扑叠加。
- **安全机制**：超压、暴鸣、毒性气体（7 类）、腐蚀、爆炸（半径上限可配）、感染；全部可按服务器配置关闭/限幅。
- **危险与药物维度**：C/F/T/R 四级 + 暴露途径；药物效果摘要（游戏语义，仅 8 维摘要，不写剂量/用法）。
- **生存内容**：盐/石灰/硫、生物质、塑料三条链；10 个聚合物产品 + 1 个建筑方块；资源 worldgen 可调节密度。
- **教学**：Ponder 式实验手册（4 章 15 页；前 3 章 10 页为核心教学）、粒子全息预览、反应路线浏览器、JEI 只读信息页。
- **数据驱动**：内置内容也是内容包；`content_pack.json` v1/v2/v3；内容包可加/删内容，校验原子化。
- **稳定 API**：`com.chemical.api` 1.0.0 + `DeviceModelProvider`/`PropertyProvider` SPI；无硬依赖。
- **质量基线（1.50.0 本地实测）**：JUnit 1366 项 / 176 套件 0 失败；无头服务器 2322 项检查 + 29 条流程 0 失败；数据审计 208 物质 / 138 反应 / 0 problems。

## 截图与 GIF（占位路径，发布前补齐）

目录建议 `docs/images/store/`（本轮未创建）。每条给“拍摄内容 + 粘贴用标题”，文件名即占位路径。

### 截图（12 张）

| # | 占位路径 | 拍摄内容 | 建议标题 | 现有本地证据（gitignored，需重拍/裁切） |
| --- | --- | --- | --- | --- |
| 1 | `docs/images/store/01-first-experiment.png` | 烧杯 + 盐 + 加热套，第一个实验 | 5 分钟第一个实验 | `tools/gui_test/evidence/p39/ui-fix/reactor-basic-real2.png` |
| 2 | `docs/images/store/02-reactor-panel.png` | 反应釜面板：T/dT/dt、主副速率、进度 | 实时反应读数 | `tools/gui_test/evidence/p36/10-reactor-basic.png` |
| 3 | `docs/images/store/03-control.png` | 加热套 + 冷却夹套 + 温度计 + 红石 | 控温闭环 | `tools/gui_test/evidence/p39/ui-fix/reactor-advanced-real.png` |
| 4 | `docs/images/store/04-distillation.png` | 精馏柱 + 接收瓶液位 | 精馏分离 | `tools/gui_test/evidence/p35/30-distillation-running.png` |
| 5 | `docs/images/store/05-hazard-leak.png` | 酸坑/毒性气体/腐蚀现场 | 事故有后果 | 无（V5 需拍） |
| 6 | `docs/images/store/06-titration.png` | 滴定管 + 指示剂变色 | 滴定与指示剂 | 无（V5 需拍） |
| 7 | `docs/images/store/07-flowsheet.png` | `/chemical flowsheet` 拓扑与设备表 | 整条产线可见 | `tools/gui_test/evidence/line/27-flowsheet.png` |
| 8 | `docs/images/store/08-pid-trend.png` | PID 控制器 + 趋势 | PID 自动保温 | `tools/gui_test/evidence/p39/controller-fixed.png` |
| 9 | `docs/images/store/09-polymer.png` | 聚合物产品/建材 | 塑料与聚合物 | 无（V5 需拍） |
| 10 | `docs/images/store/10-apparatus.png` | 99 件器材总览 | 器材图鉴 | `art/previews/apparatus_sheet.png` |
| 11 | `docs/images/store/11-multiplayer.png` | 双客户端同屏/同步 | 联机可用 | `tools/gui_test/evidence/p39/dual/01-two-clients.png` |
| 12 | `docs/images/store/12-content-pack.png` | 内容包/数据驱动面板或路线浏览器 | 数据驱动 | `tools/gui_test/evidence/p36/21-routescreen-basic.png` |

### GIF（3 条，V5 5.1 要求：爆炸 / 滴定 / 危害）

| # | 占位路径 | 内容 | 建议长度 |
| --- | --- | --- | --- |
| 1 | `docs/images/store/gif-01-explosion.gif` | 可燃气体爆炸（半径上限内） | 3–5 s |
| 2 | `docs/images/store/gif-02-titration.gif` | 滴定 + 指示剂变色 | 5–8 s |
| 3 | `docs/images/store/gif-03-leak.gif` | 酸泄漏/毒性气体扩散 | 5–8 s |

> 拍摄建议：GUI 缩放 2、1920×1080、关闭 UI 动画干扰；GIF ≤8 s、1080p 宽、≤10 MB；
> 截图里不要出现调试命令/聊天刷屏。拍完把对应文件放进 `docs/images/store/` 再上传平台。
> **当前仓库没有任何 GIF（0 条）**，3 条都需要新录。

## 安装

1. 安装 **Minecraft 1.20.1 Java 版** 与 **Forge 47.4.28**（或 47.x）。
2. 确认启动器使用 **Java 17**。
3. 把 **`chemical-1.50.0.jar`** 放进 `.minecraft/mods`（客户端与服务端都要放，版本必须一致）。
4. 启动 Forge 1.20.1 配置；主菜单 → Mods 里应显示 **Chemical 1.50.0**。
5. 可选：需要物品/反应查询时加装 **JEI 15.20.0.129**（Forge 1.20.1 版）；无 JEI 也能正常玩。

注意：`release/*.jar` 不入库；发布 jar 由 `gradlew build` 生成后放入 `release/` 再上传。

## 兼容性

| 项 | 说明 |
| --- | --- |
| Minecraft | **仅 1.20.1**（版本范围 `[1.20.1,1.21)`） |
| Forge | 47.4.28 开发基线；要求 `[47,)` |
| Java | 17（Forge 1.20.1 要求） |
| 硬依赖 | 无（除 Forge/Minecraft） |
| JEI | 可选，15.20.0.129；只读信息页，无槽位联动 |
| Create | 可选，仅存在性/条件映射；**未接入真实转速/流量** |
| 客户端/服务端 | 必须同版本（默认 `MATCH_VERSION`） |
| 数据包 | 世界 `datapacks/` **不扫描**；内容走 `config/chemical/**` 或内容包 |
| 已知限制 | JEI 无槽位、Create 仅映射、内容包不加方块/物品、搜索默认关 |

## 许可证

- 代码、数据、文档：**MIT**，见 `LICENSE.txt`。
- 素材：仅覆盖本项目自产素材，见 `ASSET_NOTICE.txt`；Minecraft/Forge/Mojang 素材不随包分发。
- 第三方代码/贴图/音效：无（`CREDITS.txt` 记录；新增第三方素材必须先登记来源与许可）。
- 整合包：允许在 MIT 条款下收录；请保留 LICENSE/ASSET_NOTICE，并注明版本。

## 无合成指南（内容边界，请放在页面显眼处）

**Chemical 是化学仿真器，不是合成指南。**

- 它识别你做出的物质，报告**化学名称 + 俗称 + 类别 + 危险/效果**，但不提供“现实里怎么做”的操作指南：
  教程、界面、文档里不写试剂清单、配比、温度/压力条件、步骤与收率。
- 反应/物性数据是**仿真输入**（游戏内可玩、可被内容包替换），不是可执行的操作流程。
- 它不做“违禁品”封禁与现实法律提示：游戏机制不翻译现实法律；玩家如何获得/核实某物质是玩家自己的事。
- 它只做三件事：**识别 + 说明 + 效果**；事故效果是游戏机制，规模有上限且可关闭。
- 药物维度只表示游戏内效果摘要，不包含剂量、用法或真实生理/医疗指导。

> 请勿在评论区/issue 里发布真实危险化学品的制备、放大或投放步骤；这类内容会被删除。

## 发布前检查清单

- [ ] `gradlew build` 生成 `release/chemical-1.50.0.jar`，并用 `python tools/jar_audit.py` 审计（1.50.0 本地已生成，jar 不入库）
- [ ] `gradlew test` + `pwsh -File tools/verify.ps1 -SkipClient` 全绿（1.50.0 本地：JUnit 1366/0，SELFTEST 2322+29/0）
- [ ] 12 张截图 + 3 条 GIF 已放进 `docs/images/store/`（当前 0 条 GIF）
- [ ] 页面链接可访问（仓库公开后核对 GitHub/issue 链接）
- [ ] `update.json` 不存在：如需 Forge 更新检查，先补文件或从 mods.toml 移除 `updateJSONURL`
- [ ] 页面不含占位符 `TODO`/`XXX`；截图标题与实际内容一致
- [ ] 内容边界声明“无合成指南”保留在页面上
- [ ] 版本号、测试数字与本文一致（1.50.0 实际数字，不抄旧版本）
