# ADR-001：Core / Official 解耦与兼容契约

- **状态**：Accepted（设计基线；**实现已落地至 P4b-2b，状态见 §1.8 / §11.5**：P0、P1a/P1b、P2a/P2b、P3a、P3b-0..5b、P4a、P4b-1、P4b-2a/2b 已实现并有 JUnit/数据审计/本地 dev-server smoke 证据；P5 的真实客户端、专用服务器、双端、无 addon 客户端、reobf 服务器与在线重载验收未验证）
- **日期**：2026-12-25
- **基线**：`01ccb43`（`main`；写文档前工作树干净）
- **范围**：core（平台）与 official（官方内容）的逻辑边界、pack identity/装载事务、Guide 状态与服务器进度、water 核心契约、World Device SPI、兼容矩阵、P0–P5 分阶段计划。
- **非范围**：不拆独立 JAR；不改运行时 ID、存档键或化学行为；不改 Forge/API 版本；不改 Java 代码、数据、模型路由、Forge 配置、promo、`design-docs`；不 commit/push。
- **决策来源**：本任务已批准的 7 项决定；本 ADR 把决定落成可验收的契约，并对已发现的实现缺口做最小必要设计。
- **实现状态同步**：2026-12-26（见 §1.8 与 §11.5；当前仓库 JUnit 基线 **346 套件 / 2710 测试 / 0 失败**，SELFTEST **2571 checks + 29 walkthroughs / 0 失败**；真实客户端/专用服务器/双端仍未验证）

## 0. 决策摘要

| # | 已批准决定 | 本 ADR 的落地契约 | 阶段 |
| --- | --- | --- | --- |
| D1 | 发布先逻辑解耦：同一 mod 默认随附官方内容，可禁用/替换；不拆独立 JAR | 官方内容是一个逻辑 pack（`chemical_official`）；默认启用、同 JAR 随附；通过显式控制面禁用/替换；P3 前不移动代码/资源 | P1/P3 |
| D2 | `water` 为稳定平台原语/契约；其他具体物质、反应、教程/示例尽量官方包化 | `water` 运行时 ID 永久保留并由 core 拥有；官方 pack 拥有 207 种其他物质、反应、器材内容、指南/教程/示例；元素表仍属内核校验契约 | P3 |
| D3 | Guide 显式禁用 = 清晰空态；仅旧环境从未声明 guide 系统才走旧 `GuideScreen` fallback | 四态 `AVAILABLE / EMPTY / DISABLED / LEGACY_FALLBACK`；新环境不使用旧 fallback；能力缺失才 fallback | P2 |
| D4 | Guide 校验/装载单独隔离，同包 gameplay 仍加载；分区事务明确、不能半应用 | 每个 pack 拆成 `gameplay` 与 `guides` 两个事务分区；guide 失败只拒绝 guide 分区；gameplay 失败整包不落地；分区内全有或全无 | P1/P2 |
| D5 | 新增显式 `pack_id`/`version`（schema 当前 4）；旧包推导、重复 ID/优先级/版本策略；兼容 schema 3/4 与旧存档 | schema 4 加性可选字段；旧包按来源推导；同 `pack_id` 按来源优先级/版本选一个；内容 ID 冲突不隐式覆盖；旧包不重写 | P1 |
| D6 | Guide 进度服务器权威同步：协议、授权、断线/重连/冲突、存档迁移；教程仍可跳过/禁用/不阻止核心玩法 | 独立可选通道 + 能力协商；按玩家存储、revision 冲突、幂等 opId、旧本地进度导入、旧存档空起步 | P2 |
| D7 | 完整世界设备 SPI：第三方注册方块/菜单/运行时生命周期/网络/存档/注册 ID 所有权；纯 Java API 仍可用；不抢占第三方命名空间；最小示例与跨 mod 生命周期测试 | 新 `com.chemical.world.api`（Minecraft-facing，独立于纯 Java `com.chemical.api`）；第三方用自己的 Forge 注册名；平台提供 base BE、生命周期、NBT 信封、动作网络与菜单校验 | P4 |

## 1. 现状证据摘要（审计基线）

**证据口径**：以下是 2026-12-25 对基线 `01ccb43` 的**静态代码/仓库文档审计**；未运行 Gradle、未启动客户端/服务端、未做多人或存档实测。仓库中已有的测试断言只作为“测试存在”的证据，本轮没有重跑，**不得当作本轮验证结果**。标为 `[E]` 的是审计证据，标为 `[未来]` 的是本 ADR 的目标设计。

### 1.1 发布单元与官方内容捆绑

- `[E]` 发布单元只有一个 mod：`META-INF/mods.toml` 的 `modId="${mod_id}"`、`version="${mod_version}"`（见 [mods.toml](../../src/main/resources/META-INF/mods.toml#L21)）；`build.gradle` 只有单一 `main` 源集产出本体。平台代码与官方玩法代码同处 `src/main/java/com/chemical`，官方数据同处 `src/main/resources/data/chemical`。没有第二个 JAR、没有独立官方包构建产物。
- `[E]` 本体自带 `data/chemical/content_pack.json`，schema 4、只声明了 `guides`（见 [content_pack.json](../../src/main/resources/data/chemical/content_pack.json#L2)）。其余官方物质/反应/器材等仍由本体自己的加载器从固定 `data/chemical` 目录读取，不是内容包载荷。也就是说：**现在只有“指南”拥有内容包清单身份，其他官方内容没有 pack 身份**。
- `[E]` 内容规模（仓库实际数据；2026-12-25 审计时仓库文档误记 137，基线 `01ccb43` 实际即 147）：208 种物质、147 条反应（140 条 ODE 化学 + 7 条单元操作；13 条多通道 / 28 通道；20 个根反应文件、40 个反应模板）、99 个器材变体（60 件可放置）、15 台连续设备等，见 [docs/README.md](../README.md) 与 §1.8。其中 `208` 的所有权常量在 [BuiltinSubstances.java](../../src/main/java/com/chemical/api/BuiltinSubstances.java#L23)，`ChemicalApi.BUILTIN_SUBSTANCE_COUNT` 引用它（[ChemicalApi.java](../../src/main/java/com/chemical/api/ChemicalApi.java#L85)）。
- `[E]` `API` 的 208 条只是在**所有权层**预注册为 `chemical:<id>`；运行时表仍按历史不带命名空间的 id（如 `water`）工作；公开 `register` 拒绝 `owner="chemical"`。见 [API-CONTRACT-v1.md](API-CONTRACT-v1.md)。内容包删除/替换内置物质不会同步删除所有权定义（同文件 §8.3）。
- `[E]` 60 个元素、62 条元素派生物质（60 个元素记录 + 2 个额外同素异形体）、99 个器材变体（36 个器材族、71 个 legacy 变体类型、107 个 apparatus 类型）是当前本体数据：`ElementRegistryTest` 断言 60（[ElementRegistryTest.java](../../src/test/java/com/chemical/chemistry/ElementRegistryTest.java#L40)）；`ContentBaselineCountsTest` 断言 62 条元素派生物质与 99/36/71/107 器材基线（[ContentBaselineCountsTest.java](../../src/test/java/com/chemical/content/ContentBaselineCountsTest.java#L47-L99)）；`LegacyApparatusNbtMigrationTest` 断言 99 个 legacy id 与 99 个变体（[LegacyApparatusNbtMigrationTest.java](../../src/test/java/com/chemical/apparatus/LegacyApparatusNbtMigrationTest.java#L264)）。

### 1.2 Guide 与旧 GuideScreen

- `[E]` 官方 guide 内容在 base JAR：`data/chemical/content_pack.json` 声明 `guides/lab_manual.json`，内置 guide id `chemical_lab_manual`、version 1。仓库测试断言它是 **5 章 20 页、70 个行键**（[ContentPackGuideTest.java](../../src/test/java/com/chemical/content/ContentPackGuideTest.java#L528-L546)）；数据文件见 [lab_manual.json](../../src/main/resources/data/chemical/guides/lab_manual.json#L1)。
- `[E]` 旧 `GuideScreen` 仍是内置硬编码屏幕：类注释写明 5 章 18 文本页 + 第 6 个 Ponder 入口（[GuideScreen.java](../../src/main/java/com/chemical/client/GuideScreen.java#L20-L33)）；章节按钮硬编码为 1–5（同文件 L443-L469）。它不是数据驱动，也不依赖内容包。
- `[E]` 当前 `GuideLauncher` 的选择规则是：有可用 guide（优先内置 `chemical_lab_manual`，否则首个可用）就开 `ContentGuideScreen`；**缺失、空、损坏、不可读都回退旧 `GuideScreen`**（[GuideLauncher.java](../../src/main/java/com/chemical/client/GuideLauncher.java#L29-L45)）。这里没有“显式禁用”这一状态，也没有区分“新环境但无 guide”和“旧环境没有 guide 系统”。
- `[E]` 当前进度只在客户端本地：`GuideProgressStore` 写 `config/chemical/guide-progress.json`，schema 1，按 guide id + guide version 记录 `lastPage/completed/skipped`（[GuideProgressStore.java](../../src/main/java/com/chemical/client/GuideProgressStore.java#L19-L58)）；`ContentGuideScreen` 明确声明不向服务端发包（[ContentGuideScreen.java](../../src/main/java/com/chemical/client/ContentGuideScreen.java#L21-L29)）。Guide 数据本身也没有进度/网络字段（[ContentPackGuide.java](../../src/main/java/com/chemical/content/ContentPackGuide.java#L34-L37)）。
- `[E]` 损坏 guide 的当前语义是**整包拒绝**：`ContentPack.load` 在所有 gameplay 校验之后仍以 guide 的同一异常路径拒绝；现有测试 `malformedGuideJsonIsRejectedAtomically` 等断言 guide 错误时整包失败（[ContentPackGuideTest.java](../../src/test/java/com/chemical/content/ContentPackGuideTest.java#L245-L258)）。没有“同包 gameplay 仍加载”的隔离。

### 1.3 内容包身份与装载事务

- `[E]` `ContentPackManifest` 当前 schema 常量是 **4**（[ContentPackManifest.java](../../src/main/java/com/chemical/content/ContentPackManifest.java#L92)）；清单字段只有 `schema_version/disabled/removed/content`，**没有 `pack_id`、没有 `version`**（同文件 L86-L89 的记录组件）。schema 4 仅加性增加只读 `guides`（L71-L79）。
- `[E]` 当前 `ContentPack.load` 的 pack 标识来自目录 basename：`String packId = base.getFileName() == null ? base.toString() : base.getFileName().toString()`（[ContentPack.java](../../src/main/java/com/chemical/content/ContentPack.java#L209)）。同一 `loadAndApply()` 会把所有 mod 的 `data/chemical/content_pack.json` 与 config 清单的 `disabled/removed/content` 合并成一个 `ContentPackManifest`（[ContentPackLoader.java](../../src/main/java/com/chemical/content/ContentPackLoader.java#L71-L116)）；合并只保留较低 schema 的语义，不保留每个来源的 pack 身份/版本。
- `[E]` `ExamplePack` 有独立的 `pack.json`，其中已有 `pack_id=chemical_examplepack`（[pack.json](example-pack/pack.json#L2)），但该 `pack_id` 不进入游戏的内容包清单加载路径，也没有 `version`。因此不能把它当作本 ADR 所需的通用 pack identity。
- `[E]` 当前 `apply()` 的“原子”范围有限：先检查并注册物质/反应，再 `ContentPackRuntime.install`、`ContentPackRegistry.install`；异常时只移除本次已注册的物质/反应（[ContentPack.java](../../src/main/java/com/chemical/content/ContentPack.java#L263-L320)）。`ContentPackRuntime.install` 内部宣称按 pack 原子安装（[ContentPackRuntime.java](../../src/main/java/com/chemical/content/ContentPackRuntime.java#L188-L257)），但：
  - `ContentPackLoader.loadDirectory` 在 `pack.apply()` **之前**执行清单的禁用/删除列表（[ContentPackLoader.java](../../src/main/java/com/chemical/content/ContentPackLoader.java#L138-L183)），apply 失败不会恢复被删除的旧条目。
  - 热重载 `ContentReload` 先校验全部 pack，再逐包删除清单 id、逐包 apply；失败的包只记错误，已经执行的删除/已应用的包不会回滚（[ContentReload.java](../../src/main/java/com/chemical/content/ContentReload.java#L161-L191)）。
  - 同一目录重放/热更新会因旧物质/反应仍在全局表而被重复检查拒绝；没有“上一版本快照→失败还原”的契约。
  - `ContentPackRuntime.install` 与 `ContentPackRegistry.install` 之间没有跨 registry 的补偿事务；guide 若在 `ContentPackRuntime` 安装后才失败，旧状态是否保留取决于调用顺序，而不是显式快照。
  - 以上是**已确认的 loader 回滚缺口**，不是“完全无原子性”；当前测试覆盖的只是“校验失败时没有新内容”和“guide 失败时整包失败”的路径，未覆盖删除回滚和热重载半应用。

### 1.4 water 与运行时硬编码

- `[E]` `WaterTank` 只接受 `"water"`，其他物质整量退回（[WaterTank.java](../../src/main/java/com/chemical/container/WaterTank.java#L7-L18)）；`PumpBlockEntity` 直接持有 `WaterTank`，装入、计量、自吸都写死 `"water"`（[PumpBlockEntity.java](../../src/main/java/com/chemical/blockentity/PumpBlockEntity.java#L44-L55)）。
- `[E]` `CoolingJacketBlockEntity`、`ReactionEngine`（水冷凝/蒸发/稀释/排液）、`WorldFlowDevice`（水相 Holdup 同步）、管网节点（分离/精馏）等也直接按 `"water"` 读取或写入（例如 [WorldFlowDevice.java](../../src/main/java/com/chemical/apparatus/flowsheet/WorldFlowDevice.java#L468-L484)）。水深嵌在冷却、泵、反应器与流程边界中，而不只是一个数据条目。
- `[E]` 因此“禁用官方包后 water 仍在”不能靠删数据实现；它必须先成为显式 core 契约。当前文档仍把 `water` 作为可写进 `disabled` 的普通物质示例（[05-content-schema.md](../05-content-schema.md)），本 ADR 会收紧这一点（见 D2）。

### 1.5 DeviceSpi 不进世界

- `[E]` `DeviceSpi` 的 Javadoc 明确写着：API v1 中 device **不是** block/block entity/menu/screen/NBT/world tick 框架；本体不会为 addon 创建或注册这些；本体运行时不调用 `DeviceSpi.tick`，由 addon 自己的 Forge BE ticker 调用（[DeviceSpi.java](../../src/main/java/com/chemical/api/DeviceSpi.java#L71-L79)）；`ChemicalApi` 的 scope 也重复了同一决定（[ChemicalApi.java](../../src/main/java/com/chemical/api/ChemicalApi.java#L31-L38)）。仓库中 `ChemicalApi.devices()` 的 main 调用点只有 API/示例包，没有世界运行时。
- `[E]` 独立测试模组 `chemical_test_industry/` 是实际参考实现：它用**自己的** `DeferredRegister` 注册 `testindustry:retort` 的 block/item/block entity/menu（[TestIndustryRegistries.java](../../chemical_test_industry/src/main/java/com/chemical/testindustry/TestIndustryRegistries.java#L25-L49)），BE 自己实现 NBT 与 `DeviceSpi.tick` 适配（[RetortBlockEntity.java](../../chemical_test_industry/src/main/java/com/chemical/testindustry/block/RetortBlockEntity.java#L31-L40)）。这证明“已有纯 Java API + 第三方自写世界适配”目前可用，也证明平台没有世界设备 SPI。

### 1.6 网络、存档与 API 门禁

- `[E]` 现有一个 `SimpleChannel`，通道 `chemical:main`、协议字符串 `"1"`，消息号 1–12，全部为本体已有消息（[ChemicalNetwork.java](../../src/main/java/com/chemical/network/ChemicalNetwork.java#L26-L64)）。没有 guide 进度消息、没有世界设备通用动作消息。既有 C2S 处理会做服务端位置/交互权限校验（同文件 L326-L336），可作为 D6 授权的模式参考。
- `[E]` 存档契约在 `com.chemical.core.save`：`SaveSchema.VERSION_KEY = "data_version"`，缺 key 视为 legacy v1，未来版本不降级（[SaveSchema.java](../../src/main/java/com/chemical/core/save/SaveSchema.java#L30-L35)）；`SaveCategory` 明确是开放集合（[SaveCategory.java](../../src/main/java/com/chemical/core/save/SaveCategory.java#L7-L13)）。世界级 `SavedData` 已有先例（[FlowsheetWorldData.java](../../src/main/java/com/chemical/apparatus/flowsheet/FlowsheetWorldData.java#L19-L60)）。当前没有 guide 服务器进度存储。
- `[E]` 架构门禁：`com.chemical.api` 与 `com.chemical.core` 不得引用 Minecraft/Forge/Mojang；`com.chemical.api` 只能依赖 JDK、自身和 core 的 `*Api`（[CoreNoMinecraftTest.java](../../src/test/java/com/chemical/api/CoreNoMinecraftTest.java#L39-L114)）。这直接约束 D7：新的 Minecraft-facing 世界设备契约**不能**放进 `com.chemical.api`。
- `[E]` V17 的 API 版本是 1.1.0；`SchemaVersion.CONTENT_PACK_MAX = 4` 与 `ContentPackManifest.CURRENT_SCHEMA` 镜像；schema 5+ 被拒绝（[API-CONTRACT-v1.md](API-CONTRACT-v1.md)）。本 ADR 的 D5 **不升 schema**，以保持旧包和旧消费者可读。

### 1.7 证据边界（明确未验证）

- 未验证：真实客户端/专用服务器上的 guide 网络同步、断线重连、多人同账号并发、旧本地进度导入。
- 未验证：真实世界中的第三方方块/BE/菜单/网络/存档生命周期与客户端 GUI；P4b-2b 的 JUnit 与本地 dev-server smoke 只覆盖服务端注册/放置/生命周期/action，不等于客户端/双端验收。
- 未验证：Forge 1.20.1 下“缺少可选通道”的握手行为与客户端/服务端混合基础版本；当前 `mods.toml` 未设置 `displayTest`，默认 `MATCH_VERSION` 会拒绝不同本体版本连接（见 §11.3）。
- 未验证：真实专用服务器上的配方/掉落表/worldgen 禁用与恢复、旧存档实机读取与在线热重载回滚；JUnit 已覆盖官方计数与入口决策，但不等于真实双端。

### 1.8 实现状态（2026-12-26 终态同步）

> 本节记录**截至 2026-12-26** 的落地范围；§10 保留原始阶段计划与验收停止线。当前仓库 JUnit 基线 **346 套件 / 2710 测试 / 0 失败**，SELFTEST **2571 checks + 29 walkthroughs / 0 失败**；真实客户端、专用服务器、双端、无 addon 客户端、reobf 服务器与在线热重载仍未验证（P5）。

**锁定基线**（仓库实际数据与 `ContentBaselineCountsTest`）：208 种物质所有权（官方 207 种非水物质 + `water`）；60 个元素、62 条元素派生物质（60 个元素记录 + 2 个额外同素异形体）；**147 条反应**（140 条 ODE 化学 + 7 条单元操作；其中 13 条多通道 / 28 通道；20 个根反应文件、40 个反应模板）；99 个器材变体、36 个器材族、71 个 legacy 变体类型、107 个 apparatus 类型；内置 guide 1 本 / 5 章 20 页。`python tools/audit_data.py` 当前输出 `substances=208 reactions=147 channel_reactions=13 channels=28 polymers=2 problems=0 warnings=0`。旧文档的 137 条反应是少计 10 条 legacy 反应的错误口径（基线 `01ccb43` 实际也为 147 条）；本次按事实校正，未删除任何反应。

**已落地**（按阶段与提交）：

- P0：本 ADR（`8a1e0dc`）。
- P1a：pack identity、显式 `pack_id`/`version` 与确定性加载计划（`5ac5263`）；P1b：应用与热重载事务/回滚（`9701177`）。
- P2a：guide 分区失败隔离、`EMPTY/DISABLED` 显式状态与旧 `GuideScreen` fallback 收窄（`f0795e5`）；P2b：服务器权威 guide 进度同步（`9f841f6`）。
- P3a：`ContentControlPlane`、官方清单 identity 与 `water` 核心保护（`0c12c93`）。
- P3b-0：只读 provider ownership/availability 查询 `ContentOwnership`/`ContentAvailability`（`b2711a4`）。查询目前在 `com.chemical.content`，**不是** `com.chemical.api` 1.1.0 稳定表面；P3b-0 自身不改变加载/禁用行为（禁用由 P3b-5a 接通）。
- P3b-1：`CoreContent` 的 core 保护扩展到 60 个元素与 62 条元素派生物质，官方注册壳与物品/NBT fallback 硬化（`2166d44`）。
- P3b-2：官方 apparatus 活动视图过滤（`e81c86f`）；P3b-3：官方 reaction/sandbox/route/template 门禁（`70aba77`）；P3b-4：官方 substance 及伴随注册表门禁（`f585898`）。
- P3b-5a：`content_packs.json` 的 `disabled_packs: ["chemical_official"]` 驱动三个活动视图过滤器与 guide（`b190694`）；P3b-5b：官方 recipe/loot/worldgen 入口门禁（`417fe06`）。
- P4a：`com.chemical.world.api` 契约层（`968e83e`）：`WorldDeviceSpi`、两阶段 `WorldDeviceRegistry`、版本化 NBT 信封、action codec/envelope 与 Forge 绑定探针。**不**注册 Forge 对象、不 tick、不发包。
- P4b-1：世界设备运行时基底（`df4501c`）：`WorldDeviceBlock`/`WorldDeviceBlockEntity`、`WorldDeviceRuntime` 生命周期回调、服务端 tick、故障隔离与 P4a NBT 信封接入；`ChemicalMod` 在 common setup 绑定期调用 `WorldDevices.bind`。
- P4b-2a：菜单授权与动作通道（`324cc34`）：`WorldDeviceMenus`/`WorldDeviceMenuRules` 的服务端校验、可选的 `chemical:world_devices` 通道与最小 S2C ack（见下）。
- P4b-2b：`testindustry` 自有命名空间的世界设备示例与本地 dev-server smoke（`-Ptestindustry` + `CHEMICAL_TEST_INDUSTRY_SMOKE`）（`9550540`）。

**用户可见语义与限制（当前实现）**：

- 唯一管理员入口是 `config/chemical/content_packs.json`（schema 1）。`disabled_packs: ["chemical_official"]` 时：
  - 活动视图隐藏 207 种官方非水物质；保留 `water`、60 元素表与 62 条元素派生物质（活动物质记录 63 条）。
  - 隐藏 107 个 apparatus 类型及其 family/variant 活动视图；注册壳仍保留 107 个 Forge id、71 个 legacy 变体与旧 NBT fallback。
  - 147 条官方反应中隐藏 138 条；7 条单元操作 + 2 条平台伪反应（`dry_contents`/`evaporate_water`）保留，所有权仍为 147 条。
  - guide 解析为 `EMPTY`（有 guide 能力但无可用正文），不是 `DISABLED`，也不回退旧 `GuideScreen`。
  - 所有权与 API 目录不变（208 物质 / 147 反应 / 107 器材类型）；Forge 注册、运行时 ID、旧存档 NBT、数据文件不删除、不改写；重新启用即恢复活动视图。
  - 内部 `*ActiveFilter.setOfficialFilterEnabledForTests` 等只是测试缝，不是玩家命令、网络消息或 `com.chemical.api` 入口。
- **入口门禁（P3b-5b）**：禁用官方包时阻挡 `chemical:*` 的 171 个配方、5 张方块掉落表与 8 个 worldgen JSON（4 configured + 4 placed）。worldgen 只拦截官方 placed feature（使用 `chemical:resource_density` 的官方 feature）；外部 namespace 的配方/掉落/placed feature 不受影响。配方门禁是服务器资源 reload 监听器，**需要服务器 reload** 才生效/恢复；已进入物品栏或存档的物品不删除；不改变方块注册。
- **查询与 API 边界**：`ContentOwnership`/`ContentAvailability` 与入口门禁位于 `com.chemical.content`，**不是** `com.chemical.api` 1.1.0 稳定表面；API 版本仍为 1.1.0，内容包 schema 仍为 4。
- 控制面切换是 all-or-nothing：过滤器安装失败会恢复原状态并保留旧控制面；坏控制面文件按默认值安全降级（见 `05` §5.7.6）。

**世界设备与 P5 缺口**：

- P4a 契约层、P4b-1 运行时基底、P4b-2a 菜单/动作通道、P4b-2b `testindustry` 示例均已落地；JUnit 与本地 dev-server smoke 覆盖注册、放置、生命周期与 action。
- 动作通道只返回**逐请求的最小 S2C ack**；没有完整状态广播、update tags 或快照同步（小整数状态走原版 `ContainerData` 或 addon 自建包）。主通道与 guide 通道协议不变。
- **未验证（P5）**：真实客户端 GUI/菜单交互、专用服务器、双客户端、无 addon 客户端、reobf 服务器、在线（不重启）reload/热重载、混合基础版本与旧存档实机读取；dev-server smoke 不等同客户端 GUI，JUnit 不等同真实双端。
- 仍未做：一般内容包/资源的跨端网络同步、通过控制面直接删除任意内容 id、运行时卸载 Forge 注册/资源；不拆 JAR（逻辑边界不等于物理拆分）。**不宣称“已全解耦”或“真实游戏已验证”**。

## 2. 边界、owner 与依赖图

### 2.1 术语

| 术语 | 定义 |
| --- | --- |
| **core / platform** | 与具体官方玩法内容无关的平台能力：API/契约、化学内核、单位/端口/求解器、内容装载/事务、Guide 引擎与 UI、世界设备基底、事件/网络/存档框架。 |
| **official content** | 随 base JAR 默认分发的官方内容集合：官方物质/反应/器材定义、官方指南/教程/示例、官方路线/模板、配方/资源表现等。逻辑 owner 是一个 pack，不是独立 JAR。 |
| **official pack** | 官方内容的逻辑 pack，`pack_id = chemical_official`，默认启用；本 ADR 不要求把其 Java 类/资源物理移出 base JAR。 |
| **content pack** | 由 `content_pack.json` 声明的内容包（schema 1–4，本 ADR 继续支持）；可以为 mod 内、config 目录或热重载目录来源。 |
| **pack identity** | `(pack_id, version)` 加上来源 owner/priority 的稳定身份；用于去重、冲突、guide 进度键和迁移，不代替运行时内容 ID。 |
| **gameplay 分区** | 一个 pack 中会影响化学/游戏的载荷与清单删除：物质、反应、官能团、模板、路线、schema 3 运行时种类等。 |
| **guides 分区** | 一个 pack 的只读指南载荷；不参与物质/反应/游戏规则注册。 |
| **legacy 环境** | 对端或当前构建从未声明 guide 系统的环境（没有 guide 能力/协议）；不是“新构建里恰好没有 guide 内容”。 |
| **world device** | 具备真实方块/BlockEntity/菜单/世界 tick 的第三方设备；与纯 Java 的“设备类型”`DeviceSpi` 是两层，不互相替代。 |
| **显式禁用** | 服务端/客户端配置或 pack 控制面明确关闭 guide 系统、某 pack 或某 guide；会得到清晰空态，不触发旧 fallback。 |

### 2.2 Owner 矩阵

| 内容/能力 | Owner | 说明 |
| --- | --- | --- |
| API、核心化学内核、求解器/单位/端口契约、Guide 引擎/状态机/协议、内容装载与事务 | core（`chemical` 命名空间） | `com.chemical.api` 保持 Minecraft-free；运行时 ID/存档键不改 |
| `water` 运行时 ID、其最小定义、泵/冷却/流程中的水契约 | core | 保留历史 ID `water`；所有权别名 `chemical:water`；不可被 pack 删除/重定义 |
| 60 个元素表 | core | 本 ADR 的边界解释：元素表是公式/守恒的内核校验契约，不是“具体物质”；是否包化需另立 ADR（见 §4） |
| 207 种非水物质、147 条反应、99 件器材内容/定义、路线/模板、官方指南/教程/示例、官方配方/表现/资源 | official pack（`chemical_official`） | P3 前仍由本体既有加载器读取；P3 起必须能按官方 pack 统一启用/禁用/替换 |
| 官方方块/物品/BE 的 Java 注册类 | base JAR 的平台/官方实现代码（P3 不拆 JAR） | 逻辑解耦不等于热卸载 Forge 注册；禁用官方 pack 时不得破坏旧存档的方块存在性 |
| 第三方物质/反应/内容/设备/方块/菜单/网络动作/存档 | 第三方 mod 自己的命名空间与 `pack_id` | 不得占用 `chemical` 或 `chemical_official`；不得注册到其他 mod 的命名空间 |
| 服务器管理员配置（禁用 pack/guide、旧进度导入） | 部署方（config） | 通过显式控制面生效；guide 状态由服务器对客户端广播 |
| 仅用于旧环境的 `GuideScreen` | core 的 legacy 分支 | 只在对端没有 guide 能力时可达；不再作为官方内容的主要来源 |

### 2.3 依赖图

```text
                      ┌──────────────────────────────┐
                      │ 第三方 addon (自己的 modid)  │
                      └──────────────┬───────────────┘
                                     │ 只依赖公开契约
             ┌───────────────────────┼────────────────────────┐
             ▼                       ▼                        ▼
  com.chemical.api          com.chemical.world.api       Forge 注册/事件
  (JDK + core *Api,         (Minecraft-facing, 新)        (方块/BE/菜单)
   Minecraft-free)                │
             │                    │
             ▼                    ▼
  com.chemical.core ─────► core 契约/内核 (Minecraft-free)
             ▲
             │
  com.chemical.content / 内容装载与事务
             ▲
             ├── 官方数据 (P3: official pack 逻辑 owner)
             └── content_pack.json 载荷 (官方/第三方/管理员)

  com.chemical.client / network / command
             │
             ├── Guide 状态机/服务器进度协议
             └── 旧 GuideScreen (仅 legacy 分支)
```

允许的方向：

- `com.chemical.core` 与 `com.chemical.api` 保持 Minecraft-free（现有 `CoreNoMinecraftTest` 不放宽）。
- 新增 Minecraft-facing 世界设备契约放在**独立包** `com.chemical.world.api`（P4 的暂定名），只允许依赖公开纯 Java 契约与 Minecraft/Forge；不得被 `com.chemical.core` 或 `com.chemical.api` 依赖，不得放进 `com.chemical.api` 子包（否则触发现有门禁）。
- 内容装载器可以依赖 core 与公开 API；不应依赖 world device 实现。官方/第三方内容数据只通过 loader 与公开 API 接入。
- addon 可以依赖两个 API 面（纯 Java 与世界设备）；不得依赖 `com.chemical.*` 的实现类。测试模组是参考实现，不是公开 API 的一部分。

### 2.4 不可突破的不变量

1. **默认化学不变**：官方 pack 默认启用时，物质/反应/器材/guide 的默认行为与 `01ccb43` 相同；计数与 ID 保持。
2. **旧 ID 不变**：`water` 及所有官方/第三方既有运行时 ID 不改名、不迁移到 `chemical:*`；`chemical:water` 只是所有权别名。
3. **旧存档可读**：现有 BlockEntity NBT、`data_version` 类别、旧本地 guide 进度文件都能被识别或安全忽略；迁移失败保留原文。
4. **旧 API 可用**：`com.chemical.api` 1.1.0 的公开类型/方法/错误码不删除、不改语义；新增能力走加性 API 或新包。
5. **不抢占命名空间**：平台不自动在第三方命名空间注册；第三方不得占用 `chemical`/`chemical_official` 或别的 mod 的命名空间。
6. **guide 不阻断玩法**：进度、完成、跳过、显式禁用都不作为配方/成就/交互/命令的前置条件。
7. **文档不冒充实现**：本 ADR 中标 `[未来]`/“未实现”的能力，在 P1–P5 落地前不得写进“已验证”文案。

## 3. D1：发布先逻辑解耦

### 3.1 契约

- **同一个发布 JAR** 同时包含平台与官方内容；官方内容默认启用。P0–P5 不拆分独立 JAR，不要求把官方 Java 类/资产/语言文件物理移出 base jar。
- 官方内容的**逻辑身份**是 `chemical_official`（`pack_id`）；`version` 为独立 SemVer（见 D5）。官方 pack 可以有多种内容提供者：内容包清单、本体内置数据加载器、官方 guide；它们都必须能被同一个控制面识别为“官方 owner”。
- 禁用/替换是**显式**的，不做隐式覆盖：
  - `config/chemical/content_packs.json`（新控制面，schema 1）支持 `disabled_packs`（如 `["chemical_official"]`）和 `disabled_guides`；默认空。
  - 禁用官方 pack 必须由管理员显式配置/选择；不能因为某个第三方 pack 恰好提供了同名内容就自动替换。
  - 替换路径：先禁用原 provider（官方或另一个 pack），再启用替代 pack。替代 pack 可以使用自己的命名空间 ID；也可以按现有“legacy unnamespaced ID lane”提供相同的旧 ID（见 §7.4），但不得占用 `chemical` 命名空间或 `chemical_official` ID。替换是否成功以“内容 ID 冲突/删除规则”显式判定，不做猜测。
  - 核心 `water` 永远不能被替换/禁用（见 D2）。
- 禁用/替换的**权威面**：
  - 单人游戏：集成服务器 = 客户端，控制面与内容一致。
  - 专用服务器：游戏模拟、官方 pack/guide 的可用性以服务器为准；guide 状态和进度由服务器广播（D6）。
  - 现有内容包加载在客户端/服务端各自发生；**一般内容包的完整网络同步不在本 ADR 范围**。因此专用服务器要替换官方内容时，客户端也必须安装匹配的替代内容包（或至少安装其资源/定义），否则会出现服务端有、客户端没有的渲染/界面差异；这是既有限制，P3 不得把它伪装成“服务器自动同步了客户端内容”。官方 guide 由于有 D6 的服务器状态与内容匹配检查，能明确降级为空态而不是崩溃。
- 本 ADR **不**把 `mods.toml.displayTest` 改成忽略版本；混合本体版本的支持见 §11.3 与 §12 的 NV 项。

### 3.2 非目标

- 不实现“官方内容独立 JAR/独立下载/独立版本”；不实现 Forge 注册的运行时卸载。
- 不实现一般内容包/资源的自动网络同步。
- 不在 P3 之前把官方数据文件搬家；P3 只建立官方 owner/控制面与数据加载边界，再按阶段迁移。

### 3.3 验收线索

- 默认配置：官方 pack 启用；计数、ID、guide 与基线一致。
- `disabled_packs=["chemical_official"]`：core 仍载入；`water` 仍可用；官方非水 substance/反应/器材内容不可用；guide 为 `EMPTY`（不是旧 `GuideScreen`）；旧存档不崩溃。
- 重新启用：官方内容恢复，既有存档内容可重新使用；不要求重新导入存档。
- 旧 pack 不重写；旧 `config/chemical/content_pack.json` 仍可读取。

## 4. D2：`water` 核心契约与官方内容边界

### 4.1 `water` 契约

- **运行时 ID**：`water`（历史 ID，保持不变）。它永远存在，即使官方 pack 被禁用或其他 pack 失败。
- **所有权别名**：`chemical:water`（V17.1 已预注册的所有权层别名）；所有权层与运行时层仍分开，运行时仍用 `water`。
- **定义拥有者**：core。核心定义至少保持当前必需的物理/化学事实（H₂O、摩尔质量、液态/密度/相变等核心机器当前依赖的字段）；任何改动都必须保持现有化学行为与存档中的质量/温度语义。
- **不可被 pack 操作**：manifest 的 `disabled`/`removed` 若包含 `water` 或其他 core 保留 ID，只产生有界诊断并使该删除项无效；**不删除**。`ContentPackRuntime`/`SubstanceManager` 不得出现删除 core ID 后 core 仍假设其存在的半状态。旧清单仍能解析，但“禁用水”不再生效；这会在兼容矩阵中明示为有意的保护性例外（旧文档示例需在 P3 更新）。
- **core 依赖**：`WaterTank`、泵/夹套/反应器/流程边界的水分支改为引用 core 契约（ID 常量与存在性检查），不改变行为。是否把内部类名/字段改为通用能力不在本 ADR 范围。
- **所有权 208 的兼容**：`ChemicalApi.substances()` 的 208 条预注册继续保留，作为兼容的所有权目录，不能因官方 pack 禁用而减少（否则破坏 V17.1 公开计数/API 行为）。P3 增加**加性**的“该定义当前是否由启用内容提供”的只读可用性查询；运行时 `SubstanceManager` 才是实际可用性来源。旧调用方若直接假设“所有权存在 = 运行时可注册”，仍按旧行为/旧文档处理；新调用方必须检查可用性。

### 4.2 官方内容边界

- **官方 pack 拥有**：除 `water` 外的 207 种官方的具体物质、全部 147 条官方反应、99 件器材的官方定义/内容（36 族/99 变体的数据、可放置表现与配方）、官方路线/模板、官方指南/教程/示例、官方配方/战利品/世界生成/资源表现等。
- **core 保留**：`water`、60 元素表、内核/端口/求解器/单位/API、Guide 引擎、世界设备基底、内容装载/事务。
  - 元素表留在 core 是**边界解释**：元素符号/原子量/守恒校验是平台化学契约，不是“具体物质”；如果把 60 元素也包化，必须先另立 ADR 处理 water 的公式/守恒自包含与元素注册表为空时的 API 语义，不能在本 ADR 中顺手改。
- **官方方块/物品的 Java 注册**：P3 只做逻辑 owner 化/控制面与数据绑定；Forge 注册本身仍在 base JAR。禁用官方 pack 时官方方块/物品/BE 仍能加载旧存档，但不提供官方配方/内容入口；官方机器在缺少定义时走 `getOrFallback`/空态/占位，不得崩溃。重新启用恢复。
- **API/存档 ID**：物质/反应/器材/方块/物品/BlockEntity 的既有 ID 不因 P3 改变；存档里保存的物质 ID（如 `water`）不改写。`API-CONTRACT-v1` 的 208 ownership 与 `water` 运行时不改名条款继续有效。

### 4.3 未来实现要求

- P3 必须把官方内容加载统一到一个“official provider”边界：Loader 能判断每一项官方内容属于 `chemical_official`，并在禁用时跳过；不能再出现“官方内容绕过内容包控制面直接进全局表”的路径。
- P3 不移动 60 元素表；若产品决定连元素表也包化，先更新本 ADR/另立 ADR，再改实现。
- P3 不对既有运行时 ID 做 namespaced 迁移；第三方新内容建议使用 `namespace:path`，历史 unnamespaced 内容继续按兼容 lane 加载（见 §7.4）。

## 5. D3：Guide 状态与旧 GuideScreen fallback

### 5.1 状态机

| 状态 | 触发（由服务器/客户端能力与显式配置决定） | 行为 |
| --- | --- | --- |
| `AVAILABLE` | guide 系统启用，至少一个启用 guide，且与客户端本地内容匹配 | 打开数据驱动 `ContentGuideScreen`；允许进度同步 |
| `EMPTY` | guide 系统启用，但没有启用 guide（没有 pack 声明、官方 pack 禁用导致 guide 消失、`disabled_guides` 过滤全部等） | **清晰空态**（说明“当前没有可用指南”/可继续游戏）；不使用旧 `GuideScreen`；不阻止玩法 |
| `DISABLED` | 管理员显式关闭 guide 系统（`content_packs.json` 的 `guide.enabled=false`），或客户端玩家显式隐藏指南 | **清晰空态**（说明已禁用）；不使用旧 `GuideScreen`；不阻止玩法；不发送/不接受进度写入 |
| `LEGACY_FALLBACK` | 对端或当前构建**从未声明 guide 能力/协议**（旧环境） | 使用旧 `GuideScreen`；旧本地进度文件可用；这是唯一的旧 fallback 入口 |
| `MISMATCH/ERROR` | 新环境，但服务器 guide 与客户端安装的内容不匹配、协议暂时不可用或传输错误 | 空态/只读/重试提示；不自动切到旧 `GuideScreen`；不静默覆盖本地状态 |

补充规则：

- **显式禁用优先于 fallback**：如果任何显式禁用生效（服务器关闭/玩家隐藏），即使对端是 legacy，也显示空态而不是旧手册。
- **空内容不是旧环境**：新构建/新服务器即使没有任何 guide，也只是 `EMPTY`；只有“没有 guide 能力”才是 `LEGACY_FALLBACK`。
- **旧 `GuideScreen` 的内容冻结**：不再往硬编码 5 章 18 页里加新官方教程；官方教程正文只在 guide 数据里维护（当前数据 5 章 20 页）。旧屏幕保留为兼容 fallback，直到未来另立移除 ADR。
- **跳过不是失败**：关闭/跳过只写 `skipped` 标志；不阻止再次打开，不要求完成，不锁定内容，不改变服务器对玩家的任何权限。指南的打开/关闭/翻页失败都不得阻止核心玩法（移动、合成、实验、命令、网络交互）。
- **服务器状态优先**：一旦服务器声明 guide 系统状态，客户端不得用本地“没有 guide”推断旧环境；状态来自 D6 的 hello/state 同步。客户端本地隐藏是显示偏好，不等同于服务器 `DISABLED`，但同样产生清晰空态。
- **混合版本**：当前 base mod 的 Forge 默认版本检查可能直接阻止不同本体版本连接；因此 `LEGACY_FALLBACK` 在“旧服务器/旧客户端”的完整可达性取决于 §11.3 的 Forge 门禁决定。本 ADR 仅定义“能连上时”的判定；不擅自修改 `displayTest`。

### 5.2 与当前实现的差异

- 当前 `GuideLauncher` 对“空/缺失/损坏/不可读”一律 fallback；`[未来]` P2 必须改为只对 `LEGACY_FALLBACK` 调用旧 screen。
- 当前错误 guide 让整包失败；`[未来]` 按 D4 隔离。
- 当前没有服务器状态/能力协商；`[未来]` 由 D6 提供状态来源。

## 6. D4：分区事务与 Guide 隔离

### 6.1 pack 分区

一个 pack 的装载被拆为：

1. **identity/manifest 校验**：schema、清单结构、`pack_id`/`version` 语法、路径/限额元数据。失败 → 整个 pack 拒绝（gameplay 与 guide 都不应用），因为身份/清单不可信。
2. **gameplay 分区**：manifest 的 `disabled`/`removed` 选择、物质、官能团、反应模板、反应、路线、schema 3 运行时种类（electrolytes/equilibria/ionic_reactions/sandbox_templates/chains）及其对应的全局表/runtime/registry。
3. **guides 分区**：guide 文件解析、限额、id 唯一性、guide 内容提交（`ContentPackRuntime`）。

### 6.2 事务语义（明确、不能半应用）

- **gameplay 分区是主事务**：任一 gameplay 条目校验/提交失败 → 该 pack 的 gameplay 分区**全部不应用**，该 pack 的 guides 也不应用（不产生“guide 已加载但包无主内容”的半包）。清单删除项也必须随该事务回滚，不能先删后失败。
- **guides 分区是独立从事务**：仅当 gameplay 分区已经校验且提交成功后执行。guide 任一错误 → guides 分区**全部不应用**，gameplay 分区**保留**；同一包的 guide 不能出现“前半部分加载、后半部分失败”。
- **失败不影响已应用的其他 pack**：跨 pack 不做全局回滚；每个 pack 的提交边界独立。热重载时若某 pack 的新版本失败，目标是**保留该 pack 的上一已应用版本**（若存在）或完全不应用；不能留下新/旧混合状态。
- **不半应用的报告**：`ContentPackLoadReport` 不得只用 `success=false` 掩盖“gameplay 已应用”。P1/P2 增加两个状态字段/查询：`gameplayStatus ∈ {REJECTED, APPLIED}`、`guideStatus ∈ {NONE, APPLIED, REJECTED}`；`success` 仍是“声明的分区全部成功且无错误”。命令/日志/诊断必须显示 `APPLIED_GAMEPLAY_ONLY` 这类状态。
- **清单删除**：现有 `disabled`/`removed` 语义继续，但成为 pack 事务的一部分：
  - 在验证阶段只做投影，不修改全局表；
  - 提交阶段记录被删条目的原值/原注册快照，再执行删除与新增；
  - 事务失败时恢复原值；core 保留 ID 的删除请求直接无效并记录。
  - 删除列表不能针对 guide（guide 禁用走控制面/D3）；不得把 guide id 误当内容 ID。
- **热重载/重放**：
  - 同一 pack 目录重载时，先用上一已应用快照参与投影/冲突检查，成功后再替换；失败保留旧快照。
  - 读取/解析/apply 失败都不得留下已删未恢复、已注册未登记、runtime 已发布但 registry 未安装的状态。
- **线程/可见性**：事务在服务端主线程或显式同步屏障内提交；不得把半构建的全局表暴露给 tick 线程（P1 需结合现有加载调用点验证）。

### 6.3 与当前缺口的关系

当前 `ContentPack.apply` 只回滚本次注册的物质/反应；清单删除在 apply 前执行且不回滚；`ContentPackRuntime.install`/`ContentPackRegistry.install` 的顺序也没有跨 registry 补偿。**P1** 先修 gameplay 事务与删除回滚，**P2** 再把 guide 从 `ContentPack.load` 的整体校验中拆出并加 guide 子事务。P2 的测试必须显式替换“guide 错误→整包拒绝”的旧断言，而不是删除测试；新断言为“同包 gameplay 已应用、guide 分区为空、报告 gameplay-only”。

### 6.4 兼容与边界

- **schema 1–4 清单结构不变**；本 ADR 不改变 `CURRENT_SCHEMA=4`，不改变 `guides` 只能出现在 schema 4 的规则。旧 schema 4 清单没有 `pack_id/version` 继续有效。
- **路径/限额/JSON 严格校验**保持；只是把 guide 校验从主校验路径移到 guide 子事务。安全上，guide 路径逃逸仍只影响 guide 分区；它不能借此读取/改写其他文件，也不能让未校验的 gameplay 内容生效。
- **核心 guide 与 gameplay 无引用依赖**：当前 guide 只含翻译键，不引用物质/反应 id，因此独立事务不需要跨分区依赖解析；未来若 guide 要引用内容，应另立版本化引用契约，不破坏本规则。
- **全局事务不是本 ADR 承诺**：跨 pack 的一致快照/全量回滚需要另立 ADR；本 ADR 只要求单 pack 分区事务、上一版本保留与跨 pack 不干扰。

## 7. D5：Pack identity、版本、优先级与旧包迁移

### 7.1 清单新增字段（schema 4 加性、可选）

```json
{
  "schema_version": 4,
  "pack_id": "chemical_official",
  "version": "1.0.0",
  "disabled": [],
  "removed": [],
  "content": { "guides": ["guides/lab_manual.json"] }
}
```

- `schema_version` 保持 **4**；本 ADR 不升 5。`pack_id`/`version` 是 schema 4 的可选加性元数据；旧清单不提供时走推导。未来若强制必填，必须先升 schema 并在 ADR 中更新兼容矩阵。
- `pack_id`：稳定的小写标识，建议 `[a-z][a-z0-9_.-]{1,64}`；**不是** `NamespacedId`，不授予物质/方块命名空间所有权，不含冒号。保留值：`chemical_official`（只允许 base 官方声明）、`config_root`（config 根清单）、`mod_*`/`dir_*`（推导命名空间前缀）。具体正则/长度在 P1 的 manifest 校验中固化并加测试。
- `version`：严格 SemVer `MAJOR.MINOR.PATCH`（与 `ApiVersion.SemVer` 同语法）；与 mod 版本、API 版本、guide 的整数 `version` 相互独立。旧包缺失时按 `0.0.0` 处理并标记 `legacy_identity=true`。
- **两个字段只能同时出现或同时不出现**；只出现一个 → 该 pack identity 非法，整包拒绝并给出 `field` 诊断。这样旧包（两者都无）可继续加载，新作者不会得到含糊身份。
- 与 `ExamplePack` 的 `pack.json` 对齐：`pack.json.pack_id` 保持旧值可用；如果内容清单也声明 `pack_id`，两者必须一致，否则 `ExamplePack.load` 报 `INVALID_PACK`。`pack.json` 暂不强制新增 `version`；P1 可为其增加可选 `version`，但不得破坏只含旧字段的示例。

### 7.2 旧包身份推导（确定性、不重写文件）

| 来源 | 推导 `pack_id` | 版本 |
| --- | --- | --- |
| base JAR 的官方清单/官方数据 | `chemical_official`（保留） | 缺失=`0.0.0` |
| 其他 mod JAR 的 `data/chemical/content_pack.json` / 其内容目录 | `mod_<sanitized modid>` | 缺失=`0.0.0` |
| `config/chemical/contentpacks/<name>/content_pack.json` | `dir_<sanitized name>` | 缺失=`0.0.0` |
| 热重载 `config/chemical/content/<name>/content_pack.json` | `dir_<sanitized name>`（与上一行同规则，便于搬家保持不变） | 缺失=`0.0.0` |
| `config/chemical/content_pack.json`（根清单） | `config_root`（保留） | 缺失=`0.0.0` |

- `sanitized` 只含合法 pack_id 字符；若清洗后出现重复/非法/过长，追加 `_<sha256-prefix>`（来源路径规范化后的短哈希）保证确定性。没有显式身份的旧包不因加载而被重写。
- 官方现有清单当前没有 `pack_id`；P2 前先按此表推导为 `chemical_official`，P2 的 guide 进度键在 P3 显式写入同一值后可无缝延续。
- **别名迁移**：旧包后来新增显式 `pack_id` 时，加载器记录 `derived_identity → explicit_identity` 的别名（同一版本内容）。guide 进度/服务器数据按别名迁移（见 D6）；若同一推导 id 对应多个不同内容，则不迁移、保留旧键并报告。
- **修改显式 `pack_id` 是破坏性身份变更**：不做自动猜测迁移；需要管理员迁移表/未来显式别名功能。版本变化不会自动迁移身份。

### 7.3 重复、优先级与版本策略

**同一 `pack_id` 的多份候选**（例如 mod jar 内与 config 中安装了同一包）：

1. 按来源优先级：`config/chemical/content_pack.json` > `config/chemical/contentpacks/*` > mod JAR > base 官方。
2. 同优先级按 `version` 的 SemVer 高者优先；同版本且内容摘要（清单+载荷的确定性哈希）相同 → 去重为一个；同版本但摘要不同 → **冲突，不激活任何候选**，全部记录诊断。
3. 被遮蔽候选不加载，保留诊断；不合并两个版本。
4. `chemical_official`、`config_root` 等保留 id 不允许被冒名；冒名候选拒绝。

**不同 `pack_id` 的内容 ID 冲突**：

- 应用顺序（内容 ID 先到先得）：core 保留项 → 官方 pack（若启用）→ mod JAR pack（ModList 顺序）→ config contentpacks（字典序）→ config 根。后到者若 gameplay 分区冲突，**该 pack 的 gameplay 分区被拒绝**，先到者保留；不做隐式覆盖。
- 要替换先到内容，必须显式禁用原 provider 或由后到 pack 的 `disabled`/`removed` 删除原 ID（受事务保护；`water` 永远不可删）。这保留了“官方默认在场、替换需显式动作”的语义。
- 同一 pack 内重复 ID：整 pack 的 gameplay 分区校验失败（同现有行为）；guide ID 重复：仅 guides 分区失败（见 D4）。
- guide ID 仍按全局唯一处理：不同 pack 的同名 guide，后到者的 guides 分区被拒绝，先到者与后到者 gameplay 保留。这样不需要改变旧 `findGuide(id)`/命令/UI 的查找语义。
- 版本**不**用于内容 ID 的“新版本覆盖旧版本”；版本只参与同一 `pack_id` 的候选选择。两条已激活不同 `pack_id` 的同 id 内容不允许共存。

### 7.4 删除/禁用列表的兼容

- `disabled`/`removed` 的现有语义（在内容注册前移除物质/反应/器材）保留；P1 把它们纳入 pack 事务，失败回滚。旧包不因新增字段而改变解析。
- 允许 pack 删除非 core 的既有官方 ID 以完成替换；这延续现有能力。`water` 例外（保护性无效化）。
- 删除不影响所有权 208 目录；API 兼容性由 D2 的“所有权 vs 运行时可用性”处理。
- 未来若产品要求“只能删除自己 owner 的内容”，属于新策略，需另立 ADR；本 ADR 不静默收紧旧 pack 行为。

### 7.5 旧存档/旧 API 兼容

- 旧存档不保存 pack identity；D5 不新增/修改 BlockEntity NBT 键。若未来要在存档记录 pack 来源，必须走独立 `data_version` 迁移，不覆盖现有键。
- 旧 API 的 `SchemaVersion` 仍只认 1–4；`pack_id/version` 是内容包字段，不改变 `SchemaVersion` 映射表（`content_pack 1.0.0..1.3.0`）。
- 旧 `ContentPack.load` 的未来 schema 拒绝逻辑保持：schema 5+ 继续拒绝；本 ADR 不把 schema 4 变成 5。

## 8. D6：Guide 进度服务器权威同步

### 8.1 目标与边界

- **权威**：服务端（集成/专用）是 guide 进度、启用状态、可用 guide 列表的唯一权威；客户端只显示并按交互发送意图。
- **范围**：该玩家的 guide 进度（按 pack/guide/guide version）。Guide 正文仍由各端安装的内容提供，不随进度协议同步。
- **不阻断**：跳过、未完成、过期、禁用、同步失败都不阻止世界/交互/配方/成就/命令；服务器永远不把 guide 进度作为玩法许可。
- **不做**：跨玩家读取/写入、离线写入、管理员改他人进度、成就/解锁系统、guide 内容下载。

### 8.2 服务器存储

- 存到**玩家持久数据**（Forge `player.getPersistentData()` 的 `chemical` → `guide_progress` 复合标签），随玩家数据保存；不写世界 `SavedData`。
- 复合标签带 `data_version=1`，并按 D5 的 `pack_id` 标识；新玩家/旧存档没有该复合标签 → 视为空，不报错。
- 使用既有 `SaveSchema`/`MigrationRegistry` 约定，在 core 注册 `SaveCategory("guide_progress")`（P2 新增；开放集合允许）：
  - 缺 `data_version` → legacy v1；
  - 迁移用 scratch copy，成功才提交；失败/未来版本保留原标签，进度按只读/空处理，不覆盖玩家数据。
- 条目模型（NBT/内存字段名在 P2 固化）：

```text
guide_progress (data_version=1)
  entries: [
    { pack_id, guide_id, guide_version, revision, last_page,
      completed, skipped, last_op_id }
  ]
  legacy_import_done: byte
```

- 键：`(player UUID, pack_id, guide_id, guide_version)`。`revision` 单调递增，仅服务器写；`last_op_id` 用于幂等重试；条目按 guide 版本分别保留（升级 guide version 不覆盖旧版本，见 §8.6）。
- 上限：每玩家条目数、单条整数范围、字符串长度/包名长度均有界（建议 ≤256 guides/player；page 由 guide 页数校验）。超限拒绝/截断有界诊断，不崩溃。

### 8.3 通道与消息（P2 设计）

- 新开**可选通道** `chemical:guide`，协议版本 `1`；现有 `chemical:main` 协议 `"1"` 与其消息号 1–12 不改。这样不需要在旧通道塞入旧端不认识的新消息号。
- **能力协商**：只有对端声明支持该通道时才发送 guide 消息；无法确认时不发送。客户端据此区分 `LEGACY_FALLBACK`（无能力）与 `MISMATCH/ERROR`（有能力但协议/内容不匹配）。Forge 1.20.1 的可选通道握手/查询方式列为 P2 的 NV（§12），实现前必须验证。
- 消息（字段名/编码在 P2 固化；本表是语义契约）：

| 消息 | 方向 | 语义/校验 |
| --- | --- | --- |
| `GuideHelloS2C` | S→C | 通道协议、`state ∈ {AVAILABLE, EMPTY, DISABLED}`、状态 revision、启用 guide 列表：`pack_id, guide_id, guide_version, page_count, content_digest`；登录、重载、状态变更时发送 |
| `GuideProgressSnapshotS2C` | S→C | 当前玩家可见/启用的进度快照（可用全量或按需）；登录、重连、请求时发送 |
| `GuideProgressUpdateC2S` | C→S | `pack_id, guide_id, guide_version, base_revision, op_id, last_page, completed, skipped` |
| `GuideProgressAckS2C` | S→C | 针对一次 update 的结果：`OK / CONFLICT / GUIDE_DISABLED / UNKNOWN_GUIDE / INVALID` + 当前条目/revision（或冲突时当前快照） |
| `GuideLegacyImportC2S/Ack` | C→S/S→C | 旧本地 progress 条目导入；仅在服务器允许且玩家没有既有条目时导入 |

### 8.4 授权与输入校验

- 服务器**只**使用当前连接对应的 `ServerPlayer` 的 UUID；消息里不允许/不接受可写他玩家 UUID 的字段。
- 服务器校验：
  - 当前玩家在线、处于有效世界/维度；
  - `pack_id/guide_id/guide_version` 存在于**服务器当前启用** guide 集合（D3/D5）；
  - `guide_version` 与服务器 guide 版本一致；`last_page` 为 `[0, page_count)` 的有限整数（越界 clamp 或拒绝，P2 统一为拒绝 + 返回 INVALID，客户端不得发送越界）；
  - `completed/skipped` 为布尔；`op_id` 长度/格式有界；包总大小有界（建议 ≤8 KiB/包，≤32 条/批）；
  - 玩家级速率限制（建议 token bucket 20 updates/sec，超限丢弃/返回错误）；同一 op_id 重复视为幂等；
  - 不支持/未知的字段拒绝或忽略并诊断，不崩溃。
- 授权边界：没有“管理员可改他人进度”的消息；没有跨玩家查询；没有玩家权限要求（读/写自己的非玩法进度不需要 op）。未来如需管理员命令，另立权限模型。
- 进度是**非玩法数据**：即使客户端伪造 `completed/skipped`，也不授予物品/配方/权限，因此不构成越权；但服务器仍拒绝不合法的 guide/page，防止异常状态扩散。

### 8.5 冲突、断线与重连

- 写入算法：
  1. `op_id == entry.last_op_id` → 幂等返回当前 ack（不重复应用）；
  2. 若 `base_revision == entry.revision`：接受 `last_page`，`completed`/`skipped` 合并，revision+1（状态真正变化时），记录 `last_op_id`；
  3. 若 `base_revision != entry.revision`：`completed`/`skipped` 采用**单调 OR**（已完成为 true 不回到 false；已跳过的 true 可保留），`last_page` **不应用**，返回 `CONFLICT` + 服务器当前条目；revision 在状态实际变化时 +1；
  4. guide 被禁用/版本变化/不存在：返回对应错误，不写。
- 客户端把 `base_revision` 取自最后一次服务器 ack/snapshot；不在本地自增。冲突后以服务器条目刷新 UI；玩家如需改页，下一次交互用新的 base revision 再发送。
- 断线/重连：
  - 登录时服务器先发 `GuideHello` + `GuideProgressSnapshot`；客户端丢弃旧会话的服务端镜像，按新快照重建。
  - 未 ack 的更新仅保留在**当前连接的内存 pending**；不写本地当权威。重连后可对仍启用、版本仍一致的 pending 操作以同一 `op_id` 重发一次；服务器以 `last_op_id` 去重；base 过期则按冲突处理。重连不得自动回放旧会话的过期操作。
  - 不提供离线写入；旧环境（无 guide 通道）才使用旧本地存储（§8.6）。
  - 超时/丢包保持指南可打开；不把失败状态当作“未完成/禁止玩法”。
- 多客户端同账号/多会话：revision 机制使 last_page 只接受最新 base；`completed/skipped` 单调合并，避免较旧会话把已完成清掉。服务器主线程串行处理；不依赖客户端时钟。

### 8.6 存档/内容迁移

1. **旧本地进度 → 服务器（一次性导入）**
   - 输入：既有 `config/chemical/guide-progress.json` schema 1（`guide id -> version -> lastPage/completed/skipped`）；不是世界存档。
   - 客户端在首次收到新服务器 hello 后，可按服务器允许把本地条目发送给 `GuideLegacyImportC2S`；服务器只接受当前玩家、当前启用且内容匹配的 guide；**若服务器该键已有条目则不覆盖**（服务器较新者胜）。成功导入后服务器写 `legacy_import_done`（或等价标记）；客户端本地文件保留为备份，不自动删除。
   - 损坏/未知 schema 的本地文件被忽略、保持只读；不上传。导入可被服务器配置关闭。
   - 只有 legacy 环境（无新协议）才继续用本地文件作为活动存储；新环境不使用本地文件作为权威。
2. **旧存档（世界/玩家）**
   - 旧世界/玩家没有 `guide_progress` → 空进度，不修改 BlockEntity/其他 NBT；后续正常写入。
   - 旧 `data_version` 由 `SaveSchema` 迁移；失败保留原标签、不半写。
   - 旧 archive 中不存在的 guide id 不进新数据；旧本地文件名/schema 1 保持可读。
3. **pack identity 别名**
   - 旧包推导 id → 显式 id 的别名迁移（D5）；在玩家数据加载/登录时按别名把旧键搬到 canonical 键。冲突/不唯一时保留旧键并报告，不删除。
   - 修改显式 `pack_id` 不自动迁移（破坏性），除非将来提供显式别名控制面。
4. **guide version 变化**
   - 进度键含 `guide_version`；新版本不继承旧版本的 completed/last_page（旧版本条目保留）。作者不升 guide version 而改页数时，`last_page` 由服务器/客户端 page_count 钳制；P2 要求内容 digest 不匹配时显示空态/不启用该 guide，避免把旧页号映射到新内容。
5. **旧 GuideScreen 环境**
   - 无 guide 能力时继续使用旧本地 store；新环境显式禁用/空内容不得读取旧 store 来伪装 official guide。

### 8.7 验收与停止线

- 验收：离线逻辑单测（revision/冲突/幂等/迁移/页面校验/权限拒绝）；真实客户端/服务器（P5）覆盖：登录快照、断线重连、双客户端同账号抢占、旧本地导入、服务器重启、禁用/重载、内容不匹配、旧协议对端 fallback。
- 停止线：任何客户端可写他玩家数据；旧存档/旧本地文件被覆盖或损坏；guide 失败使世界无法进入/玩法被锁；服务器进度与客户端显示无权威来源；移除旧本地 fallback 路径导致旧环境无手册。

## 9. D7：World Device SPI

### 9.1 分层与包

- 纯 Java `com.chemical.api.DeviceSpi` **保持不变**：仍描述设备类型的 id/owner/ports/capabilities/modelId/tick；已有 addon 不被迫改动。
- 新 world device 契约放在**独立 Minecraft-facing 公开包** `com.chemical.world.api`（P4 暂定；不放进 `com.chemical.api`，以保持现有 `CoreNoMinecraftTest` 门禁）。P4 新增一个架构测试，禁止 core/api 依赖 world 包，禁止 world 包依赖官方/客户端实现。
- 该包只提供契约/基底/注册表/网络 envelope/基础 BlockEntity 与菜单帮助；具体方块/物品/BE 类型/菜单/客户端屏幕仍由第三方注册。

### 9.2 ID 所有权与注册

- **第三方用自己的 Forge `DeferredRegister` 和 modid 注册** `block`、`item`、`BlockEntityType`、`MenuType`（如需要）；平台不代替第三方注册，也不使用第三方的命名空间。
- `WorldDeviceSpi.id()` 是 `namespace:path`；所有关联 Forge registry key（block/item/BE/menu）的 namespace **必须等于设备 owner 命名空间**（owner 即 mod id）。`chemical:*` 只允许本体官方；`config`/`minecraft`/`forge` 不是第三方可用 owner。P4 的绑定阶段验证 Forge registry key 的 namespace 与设备 id namespace 一致，并验证 owner mod 已加载（同 JVM 信任边界，不宣称防恶意代码）。
- 重复 world device id / 同一 block/BE/menu 被多个 world device 声明 → 拒绝后到者；绝不覆盖。纯 `DeviceSpi` 的重复规则与其注册表不变。
- `WorldDeviceSpi` 可选绑定一个纯 `DeviceSpi`（`deviceTypeId`）；若声明，pipeline 验证它已注册、owner 一致、`modelId`（若有）已按现有 API 注册。未绑定也可存在 world-only 设备；这保证已有纯 Java headless addon 仍可独立使用。
- 注册分两阶段：
  1. **声明期**（mod 构造/注册事件前）：第三方把 `WorldDeviceSpi` 描述符交给平台注册表；校验词法、owner、重复、`protocolVersion`。
  2. **绑定期**（Forge 注册表冻结后、世界 tick 前）：解析 block/item/BE/menu 的 RegistryObject/RegistryKey，校验存在性、命名空间、BlockEntity 类型与平台 base 类关系、菜单类型、纯 DeviceSpi 绑定、动作 codec 所有权；失败仅把**该设备**标记为 unavailable（不崩游戏）。失败信息有界、可在诊断命令/日志中看到。
- 绑定成功后设备进入生命周期状态机：

```text
DECLARED → BOUND → (block placed / BE loaded) READY → ACTIVE (server tick)
                    ↘ FAILED (绑定/回调失败，保留 NBT，不崩)
READY/ACTIVE → UNLOADED (chunk unload) → READY (reload)
READY/ACTIVE/UNLOADED → REMOVED (block removed)
```

### 9.3 运行时生命周期与 NBT

- 第三方 BlockEntity 继承平台 base（如 `WorldDeviceBlockEntity`，P4 定名），提供 `WorldDeviceRuntime`（或等价的抽象方法）。base 负责：
  - 服务端 tick（每游戏 tick 一次；不跨线程；客户端动画/渲染由 addon 自己处理）；
  - 放置/移除/存档加载/区块卸载/重载的回调转发；
  - `markDirty`、受节流的 update tag/客户端同步、`MenuProvider` 交互校验（距离 + `mayInteract`）；
  - NBT 信封、版本检查、异常隔离。
- 回调语义：`onPlaced`、`onLoad`、`onUnload`、`onRemoved`、`tick`、`save`、`load`、`onMenuOpened` 等由平台按状态调用；addon 不得保留短暂上下文（context）到调用之外。平台捕获回调的 `RuntimeException`，记录有界故障，保留 NBT，必要时停用该设备的 tick；不能因一个第三方设备崩服/崩客户端。
- **NBT 信封**（平台拥有外层键，addon 只写内层 `data`）：

```text
chemical_world_device: {
  data_version: 1,
  device_id: "testindustry:retort",
  owner: "testindustry",
  protocol: 1,
  runtime_data_version: <addon 自己的版本>,
  data: { ... addon payload ... }
}
```

- 载入规则：
  - `device_id`/`owner` 与当前方块绑定的设备不符 → 不调用 runtime、不丢原数据结构，标记 unavailable/保留原文；
  - 信封或 addon payload 的未来版本 → 保留原标签、不覆盖、不误读；
  - 没有信封的旧 BlockEntity NBT（第三方自写 BE 的历史存档）→ 不被平台改写；adopt SPI 的 addon 必须提供自己的 legacy adapter/migration；平台不猜测旧 NBT；
  - 已有官方 BlockEntity 的 NBT 不在 P4 迁移范围内。
- 旧 NBT 兼容原则与现有 `SaveSchema` 一致：版本化、scratch 迁移、失败保留原文，不用“清空重来”。

### 9.4 网络与菜单

- **网络动作**：平台提供统一的 C2S 动作 envelope（建议挂在新的可选 world 通道/协议下，或与 guide 类似的能力协商通道；P4 验证 Forge 行为）：

```text
device_id, pos, action_id(namespace:path), payload_codec_version, payload_bytes
```

  - `action_id` 的 namespace 必须是设备 owner 命名空间；addon 注册 codec/处理器，平台校验所有权、重复、payload 上限（建议 ≤8 KiB）与协议。
  - 服务端校验：玩家在交互距离内、`mayInteract`、pos 上实际是已绑定且可用的该设备、action 属于该设备 owner、玩家速率/批量限制；不满足直接拒绝，不调用 runtime。客户端只发送意图，服务端计算并广播结果。
  - 同步：base 提供受节流的 S2C 状态快照（如 update tag / 动作响应）；菜单内的小整数状态优先用 vanilla `ContainerData`，复杂动作走 action envelope。禁止客户端直接改服务端字段。
- **菜单**：addon 注册自己的 `MenuType`（owner 命名空间）和客户端 `Screen`；BlockEntity 作为 `MenuProvider` 打开 addon 菜单。平台 base 只做打开前的距离/交互验证与 `stillValid` 基础，不注册/不拥有 addon 的 MenuType/Screen。服务端仍须在自己的菜单逻辑中做完整校验（客户端可伪造菜单数据）。
- **客户端缺失**：客户端无对应 addon 时，Forge/vanilla 的缺失方块/物品/菜单行为由标准机制处理；平台不得把第三方设备伪装成自己的方块。跨端要求：同一世界设备需要客户端/服务端都有对应 addon 与兼容 API；P4 不承诺无 addon 客户端可交互。

### 9.5 最小示例（设计示意，非可编译代码）

现有测试模组 `testindustry:retort` 是最小参考：它已有自己的 block/item/BE/menu 和 `DeviceSpi`。P4 把它迁移为：

```java
// 1) 第三方仍用自己的 DeferredRegister（modid = testindustry）
BLOCKS.register("retort", () -> new RetortBlock(...));
ITEMS.register("retort", () -> new BlockItem(...));
BLOCK_ENTITIES.register("retort", () -> BlockEntityType.Builder
        .of(RetortBlockEntity::new, ...).build(null));
MENUS.register("retort", () -> IForgeMenuType.create(RetortMenu::fromNetwork));

// 2) 声明 world device（id/owner/forge 资源都在 testindustry 命名空间）
WorldDevices.register(new WorldDeviceSpi.Descriptor(
        NamespacedId.parse("testindustry:retort"),
        NamespacedId.parse("testindustry:retort"), // 可选绑定纯 DeviceSpi
        new ResourceLocation("testindustry", "retort"), // block
        new ResourceLocation("testindustry", "retort"), // item
        new ResourceLocation("testindustry", "retort"), // BE type
        new ResourceLocation("testindustry", "retort"), // menu
        1)); // protocol

// 3) BE 继承平台 base，runtime 只实现业务；旧 NBT 由 addon legacy adapter 读入
// 4) 既有 testindustry:retort 的纯 DeviceSpi 注册保留，headless 用户不受影响
```

- 该示例只展示所有者/生命周期关系；最终类名/签名以 P4 实现为准。**P4 不得**把 `testindustry` 的 block/BE/menu 注册权搬进本体。
- 最小示例必须覆盖：注册、绑定失败隔离、放置/tick/菜单/动作、保存重载、区块卸载再载入、旧 NBT（adapter）、纯 DeviceSpi 仍可用。

### 9.6 跨 mod 生命周期测试

- **JUnit/无世界**：注册表所有权、重复/越界拒绝、绑定校验（缺 block/BE/menu、错误 namespace、错误 BE 类）、NBT 信封/未来版本保留、action codec 所有权/大小、纯 DeviceSpi 不变。
- **开发专用服务器**：用 `-Ptestindustry` 加载 base + testindustry，真实放置/卸载/重载/保存重启；验证 server tick、菜单打开、动作授权、failure isolation；用第二个测试命名空间 fixture 验证不占用/不冲突。
- **真实客户端**（P5）：真实打开第三方菜单/屏幕、动作往返、双客户端、旧存档加载、无 addon 客户端行为；截图/日志作为证据。
- 测试必须证明“跨 mod”：base 与至少一个第三方 mod 同时存在，双方注册都正常，平台未自动抢占第三方命名空间。

### 9.7 非目标与停止线

- 非目标：不提供完整渲染/动画/模型框架；不替第三方注册方块/物品；不把 world device 变成 `DeviceSpi` 的替代；不迁移所有官方设备；不支持运行时卸载 Forge 注册/热插拔世界设备类型。
- 停止线：平台在第三方命名空间注册任何 registry 对象；任一纯 `DeviceSpi`/API 1.1.0 行为回退；旧 NBT 因绑定失败/未来版本被覆盖；第三方设备异常导致游戏崩溃；客户端无 addon 时服务器崩溃；平台动作通道可被其他 owner 冒用。

## 10. 分阶段计划（P0–P5）

> 阶段依赖：P0 → P1 → P2 → P3 → P4 → P5。P2 的进度键依赖 P1 的 pack identity；P3 依赖 P2 的 guide 状态/事务；P4/P5 依赖 P1 的 loader 事务。每阶段独立提交测试与文档，未过停止线不进入下一阶段。

> **实现状态**：本节保留 2026-12-25 的原始阶段计划与验收停止线；P0–P4b-2b 已落地，实现状态、兼容矩阵与剩余缺口见 §1.8 与 §11.5。P5 的真实客户端/专用服务器验收仍未通过，不得标 `RELEASE_VERIFIED`。

### P0：ADR 与文档索引（本轮）

- **工作**：新增本 ADR；更新 `docs/README.md` 索引；在根 README 的 Addon 开发列表加链接（如需要）。
- **验收**：7 项决定、`[E]`/`[D]` 区分、状态机、契约、兼容矩阵、P0–P5、迁移/回滚/停止线、NV/风险齐备；链接可解析；不修改代码/数据/IDs/存档/版本/Forge/路由/promo/`design-docs`。
- **回滚**：仅文档改动；回退文件即可。
- **停止线**：任何未批准的方向性改变或与已批准决定冲突；若与现有 `API-CONTRACT`/`05` 的已发布承诺冲突，先停下更新 ADR，不在实现中暗改。

### P1：pack identity 与 loader 事务

- **范围**：schema 4 可选 `pack_id/version`；旧包推导/别名；重复、优先级、版本策略；内容 ID 冲突与删除语义；gameplay 分区的快照式回滚与上一版本保留；修复清单删除先于 apply 的回滚缺口；loader 报告可在失败时区分已应用状态；guide 仍按旧整包路径（P2 再隔离），但 identity/清单解析统一。
- **测试/验收**：旧 schema 1–4 包全部可加载；无字段旧包推导稳定；同 `pack_id` 优先级/版本/相同摘要/冲突；内容 ID 冲突与删除回滚；模拟中途失败后全局表/注册表/运行时无新残留且旧快照恢复；热重载失败保留旧 pack；默认 208/60/99/guide 计数不变；旧存档不涉及新字段。增加 `PackIdentity*Test`、`ContentPackRollback*Test`、`ContentPackReload*Test`，并保留旧测试。
- **迁移/回滚**：不重写旧包；官方 pack 显式 `chemical_official` 可作为兼容基线；实现回滚到旧加载器时，旧包仍能按旧推导工作。保留一键 feature flag 仅用于过渡验证（不长期双轨）。
- **停止线**：任何旧 ID/默认内容变化；旧包被重写；冲突时出现半应用；核心容器/物质 API 测试回退；`CURRENT_SCHEMA` 被莫名升级。
- **NV**：Forge ModList/jar 资源来源识别与身份推导的稳定性；同 `pack_id` 内容摘要算法；删除/注册在真实 `SubstanceManager`/`ReactionRegistry`/`ApparatusRegistry` 上的恢复完整性；热重载调用链（`ContentReload`/`ChemicalMod.reloadData`）线程/时序。

### P2：Guide 隔离/状态 + 服务器进度

- **范围**：D4 的 guide 子事务；D3 状态机/显式禁用/旧 fallback 限定；D6 通道、快照、写入、授权、冲突、断线重连、`guide_progress` 玩家数据迁移、旧本地文件导入；Guide UI 状态展示与空态文案；旧 guide 测试按新契约替换。
- **测试/验收**：
  - guide 坏 JSON/缺文件/重复 id/坏 schema 时，同包 gameplay 仍加载；guide 分区为空且报告 gameplay-only；
  - gameplay 坏时无 guide 落地；跨 pack guide 冲突保留先到者；guide 禁用/官方禁用/无 guide = 空态，不读旧 store；
  - 旧环境无能力 = 旧 fallback；显式禁用优先；
  - 协议：未知/越界/他玩家/未启用/版本不符/超速被拒；revision 冲突；幂等 opId；断线重连快照；服务器重启；旧本地导入不覆盖服务器；旧 `data_version` 未来版本保留；
  - 所有指南跳过/禁用/失败不阻断核心玩法；旧存档可控。
- **迁移/回滚**：本地旧文件保留只读备份；服务器 player data 新键可空起步；失败迁移不覆盖；回滚开关可把 guide 系统置于 `DISABLED`（空态，不回到旧硬编码官方内容），并保留数据。
- **停止线**：guide 错误导致 gameplay 不加载；客户端可改他玩家/越权；旧本地文件被删/被覆盖；旧存档/玩家数据损坏；无停止线测试的协议上线。
- **NV**：Forge 可选通道握手与混合版本；`ServerPlayer` 登录/重载事件时序；player persistent data 的保存时机（是否在退出/崩溃前落盘）；客户端 UI 线程/GUI 打开状态；速率限制与包大小。

### P3：官方内容包拆分（water core / 其余官方包化）

- **范围**：官方 pack 逻辑 owner 化：207 种其他物质、147 条反应、99 件器材内容/定义、官方指南/教程/示例、官方路线/模板、配方/资源/worldgen 的官方归属与禁用开关；`water`+60 元素表仍 core；所有官方内容默认行为/ID 不变；旧存档中的官方方块/物品仍能加载；官方 pack 禁用/重新启用的加载与 UI 空态；P1/P2 的控制面、事务、guide 状态与进度键贯通。
- **测试/验收**：
  - 默认：208 物质/60 元素/62 元素派生物质/147 反应/99 器材变体（107 个 apparatus 类型）/内置 guide 的计数、ID、行为与基线一致；
  - 禁官方 pack：无官方非水物质/反应/器材入口；`water` 与 pump/冷却/水流程正常；旧存档可进入；guide=EMPTY；无崩溃；
  - 重新启用恢复；替换包按 D1/D5 生效且旧 ID 兼容；
  - ownership 208 查询仍为 208，运行时可用性符合官方启用状态；
  - 旧 schema/旧包/旧存档/旧 API 测试全过；真实 dedicated server 至少验证一次。
- **迁移/回滚**：不改文件路径/IDs；官方数据加载器逐步切到 official provider；过渡期保留“直接加载官方数据”的回滚开关；禁用状态不删存档。回滚开关仅保留一个发布周期并记录。
- **停止线**：默认计数/ID/行为变化；water 在禁用时消失；旧存档里的官方方块/容器崩溃/丢失；官方内容绕过控制面；ownership/运行时可用性语义没有可验证 API。
- **NV**：官方方块/物品注册仍在 base 时的“禁用内容”边界；配方/战利品/worldgen 的官方 owner 接入；客户端/服务端官方 pack 配置不一致的表现；语言/资源在禁用后的空态；60 元素表保留 core 是否得到最终确认。

### P4：World Device SPI

- **范围**：D7 的包/契约/base BE/注册表/绑定/生命周期/NBT 信封/动作网络/菜单校验；`CoreNoMinecraft` 仍通过；新架构测试；testindustry 迁移为最小示例；跨 mod 生命周期测试。
- **测试/验收**：§9.6 全部；纯 `DeviceSpi`/API 1.1.0 回归；旧 NBT 保留；第三方命名空间未被占用；绑定失败隔离；专用服务器真实生命周期；JUnit 与真实服务端证据齐备。
- **迁移/回滚**：world device 是加性 API；旧的第三方自写 BE 可继续，不强迫 adopt；adopt 的 addon 自己负责旧 NBT adapter。回滚是不使用新 API，不卸载 Forge 注册。
- **停止线**：抢占第三方命名空间；旧纯 API 行为变化；NBT 丢失/覆盖；第三方异常崩服；客户端无 addon 崩服；无法证明跨 mod 生命周期。
- **NV**：Forge 注册/绑定时点；`BlockEntityType` 与 base 类的关系；chunk load/unload 事件；菜单网络；动作通道协议/能力；多 addon 命名空间冲突；server tick 顺序与线程安全。

### P5：真实客户端验收

- **范围**：真实客户端 + 专用服务器（必要时双客户端）验证 P2/P4 的所有“只在单元测试”结论；guide 状态矩阵、进度同步/断线/冲突/旧导入；World Device 的放置/菜单/动作/保存重载；兼容矩阵中的客户端/服务器组合与旧存档；记录日志/截图/退出码；不通过不宣称 `RELEASE_VERIFIED`。
- **测试/验收**：
  - 自动/手工矩阵按 §11：默认、官方禁用、无 guide、坏 guide、显式禁用、旧本地进度、旧 GuideScreen、双客户端同账号、服务器重启、内容不匹配；
  - 第三方 retort 全生命周期；base 官方设备回归；无 addon 客户端；可能时旧本体版本（先解决 displayTest/NV）；
  - 至少一次 2 客户端联机与一次专用服务器重启/存档 round-trip；无崩溃、无数据丢失、无进度不落盘；记录证据。
- **迁移/回滚**：真实世界备份→升级→验证→回退旧版本（在 Forge 允许的范围内）；不覆盖玩家数据；发布回滚以禁用新功能/回退版本，不删除进度文件。
- **停止线**：任一红项/崩溃/存档损坏/旧功能回归；未经真实客户端验证不得把 guide 进度或世界设备标为“已验证/RELEASE_VERIFIED”；混合本体版本未经 Forge 策略决定不得声称支持。

## 11. 兼容矩阵

> 表中“现状”列保留 `01ccb43` 审计基线的口径，作为历史对照；“目标行为”是 P1–P5 的设计契约；**当前已落地实现、用户可见语义与缺口见 §11.5**。真实客户端/专用服务器相关行为在 P5 之前仍未验证。

### 11.1 内容包与身份

| 输入 | 现状 | 目标行为 | 阶段/备注 |
| --- | --- | --- | --- |
| schema 1（只有 disabled/removed） | 可加载；无 content | 保持；推导 `pack_id`/`0.0.0`；删除纳入事务 | P1；schema 1 不声明 content |
| schema 2（content 五类） | 可加载 | 保持；推导/显式身份；guide 分区为空 | P1 |
| schema 3（+ 电解液/平衡/离子反应等） | 可加载；部分只校验无消费者 | 保持；guides 不存在；运行时 overlay 行为不变 | P1；旧 runtime 限制如实保留 |
| schema 4（只读 guides） | 可加载；坏 guide 整包拒绝 | 默认行为不变；P2 起 guide 分区隔离；schema 保持 4 | P2 |
| 旧包无 `pack_id/version` | 用目录 basename 作为 `packId` | 推导身份（§7.2）；不重写文件；不改变运行时 ID | P1 |
| 新包显式 `pack_id/version` | 不支持（旧解析忽略未知字段） | 接受并校验；旧构建忽略字段时仍按旧行为；不得因此改运行时 ID | P1 |
| 旧 `config/chemical/content_pack.json` | 合并进全局清单 | 保持；根来源身份 `config_root`；删除事务 | P1 |
| 未来 schema 5+ | 拒绝 | 继续拒绝，不按旧格式误读；将来强制身份时必须另升 schema/更新矩阵 | P1/P3 |
| `ExamplePack` `pack.json.pack_id` | 已存在（`chemical_examplepack`），无 version | 与内容清单显式 pack_id（若有）一致；旧示例保持可加载 | P1 |
| 旧 API 208 所有权 | 预注册，不随内容包删除同步 | 保持 208；新增可用性查询区分运行时；不破坏 `BUILTIN_SUBSTANCE_COUNT` | P3 |

### 11.2 Guide 与进度

| 输入/状态 | 现状 | 目标行为 | 阶段/备注 |
| --- | --- | --- | --- |
| 官方 guide 数据（base JAR，5 章 20 页） | 可用；内置优先 | 默认继续可用；官方 owner 化后同 ID/version；不再是旧 18 页硬编码的替代品 | P2/P3 |
| 新环境，零 guide | 回退旧 `GuideScreen` | `EMPTY` 清晰空态；不 fallback | P2 |
| 新环境，显式 `guide.enabled=false` | 无此状态 | `DISABLED` 空态；不 fallback；不读写进度 | P2 |
| 新环境，坏 guide（同包 gameplay 正常） | 整包拒绝 | gameplay 加载；guide 空；报告 gameplay-only | P2 |
| 新环境，内容不匹配/协议错误 | 无此状态 | 空态/只读/重试；不 fallback；不覆盖进度 | P2 |
| 旧环境，从未声明 guide 能力 | 旧 `GuideScreen` | `LEGACY_FALLBACK` 旧屏幕 + 旧本地 store | P2；受 Forge 混合版本门禁影响 |
| 旧 `config/chemical/guide-progress.json` schema 1 | 客户端本地权威 | 新服务器：一次性导入，不覆盖服务器已有；保留备份；不删 | P2 |
| 本地进度损坏/未知 schema | 只读、不覆盖 | 保持只读；不上传；不崩 | P2 |
| 旧存档/旧玩家无进度 | 无 | 空起步，不修改其他 NBT | P2 |
| 显式 `pack_id` 别名变化 | 无 | 按别名迁移；歧义保留旧键；显式改名不自动迁移 | P2 |
| guide version 升高 | 本地按 id/version 存 | 新版本不继承；旧版本保留；digest/page 不匹配不启用 | P2 |
| guide 跳过/关闭 | 仅本地标志 | 上传 `skipped`；不锁定、不阻止玩法；服务器不据此授权 | P2 |
| 旧 GuideScreen | 默认 fallback | 仅 legacy 分支；不再加内容 | P2 |
| 玩家本地隐藏指南 | 无 | 显示空态；不触发旧 fallback；服务器状态仍在 | P2 |

### 11.3 存档、API 与客户端/服务器混合版本

| 输入/组合 | 现状 | 目标行为 | 阶段/备注 |
| --- | --- | --- | --- |
| 旧 BlockEntity NBT（现有 `data_version` 1..N） | 各自迁移/读取 | 不改键、不改类别；旧存档可读；失败保留原文；不得因官方拆分丢方块 | P1–P3 |
| 旧存档里的 water/官方物质 ID | 运行时直接读 | 默认同 ID；`water` 永远可用；官方禁用时其他内容不可用但存档数据不删 | P2/P3 |
| 旧存档里的官方方块/物品 | base 注册 | P3 仍在 base 注册，旧存档可加载；内容入口按官方开关；重新启用恢复 | P3 |
| 旧 API `com.chemical.api` 1.1.0 调用方 | 可用 | 不移除/不改方法；新能力加性；旧的 208 ownership 统计保持 | P1–P4 |
| 现有 `DeviceSpi` 纯 Java addon | 可用 | P4 不动；world SPI 可选叠加 | P4 |
| 新客户端 + 新服务器（同本体版本） | 无 guide 协议 | guide 通道能力协商后同步；不支持则按 D3/D6 降级 | P2 |
| 新客户端 + 旧服务器（无 guide 能力） | 无 | `LEGACY_FALLBACK`；旧本地进度；能否连接取决于 Forge 版本门禁 | P2/P5 NV |
| 旧客户端 + 新服务器 | 无 | 旧客户端保持旧 UI/本地进度，不接收新消息；不崩溃；服务器不得要求客户端新能力 | P2/P5 NV |
| 基础 mod 版本不同（client/server） | `mods.toml` 默认 `MATCH_VERSION` 会阻止连接 | **本 ADR 不改变该门禁**；混合本体版本不承诺可用。若要支持，需单独决定 `displayTest`/协议并验证，不能由 P2 暗改 | 未决（NV-1） |
| 同基础版本但 guide 协议版本不同 | 无 | 不发送/不接收；显示 MISMATCH；不 fallback 旧硬编码 | P2 |
| 服务端/客户端内容包不同 | 各自加载 | 服务器状态/进度权威；客户端只打开匹配 guide；一般内容包差异仍是既有部署要求 | P2/P3 |
| 旧本地进度 + 新服务器 | 仅本地 | 导入或空态；不覆盖服务器；不删旧文件 | P2 |
| 旧 GuideScreen + 新服务器 | 旧屏幕 | 旧客户端不参与新协议；服务器不强制；新服务器不因旧客户端崩溃 | P2/P5 |
| World Device：两端都有 addon + 匹配基础版本 | 不支持 | 方块/菜单/动作/NBT 正常；跨 mod 生命周期证据 | P4/P5 |
| World Device：一端缺 addon/基础版本不匹配 | 无契约 | 不支持跨端；标准 Forge 缺失方块/菜单行为；平台不得假装官方方块 | P4 |

### 11.4 第三方包/世界设备

| 输入 | 目标行为 |
| --- | --- |
| 第三方 pack 旧 schema 3/4，无身份字段 | 推导 `mod_<modid>`/`dir_<name>`；内容加载；guide 进度键按推导；不重写 |
| 第三方 pack 显式身份 | 接受；pack_id 唯一/优先级规则；不得声明 `chemical_official`/`config_root` |
| 第三方 guide-only 包 | gameplay 分区为空且成功；guide 分区独立；坏 guide 只影响 guide |
| 第三方与官方 guide 重名 | 后到者 guide 分区拒绝；先到者保留；gameplay 仍加载 |
| 第三方与官方内容 ID 重名 | 后到者 gameplay 拒绝（或显式删除/禁用后替换）；不得隐式覆盖 |
| 第三方使用 `chemical:*` | 所有权/命名空间拒绝；不得注册或声明官方 ID |
| 第三方 registration namespace | 只能自己的 modid；平台不替它注册；动作/菜单/设备 id 同 owner |
| 第三方旧 BlockEntity（未 adopt world SPI） | 完全不动其 NBT/生命周期；继续自写 adapter |
| 第三方 adopt world SPI | 使用自己的 DeferredRegister + base BE/runtime；平台保留其 NBT 信封；旧数据适配由 addon 负责 |

### 11.5 当前实现兼容矩阵（2026-12-26 终态同步，P5 未验证）

> 本表是 §11.1–§11.4 的“当前实现”对照；“已落地”只指仓库 JUnit、数据审计与本地 dev-server smoke 证据，不等于真实客户端/专用服务器验收。

| 场景 | 当前实现 | 验证状态与缺口 |
| --- | --- | --- |
| 默认（未禁用官方包） | 208 所有权、270 活动物质记录（208 + 62 条元素派生）、60 元素、147 反应、107 器材类型、1 本 guide；配方/掉落/worldgen 默认不删改 | JUnit（`ContentBaselineCountsTest` 等）与 `tools/audit_data.py`；真实客户端未在本次验证 |
| `disabled_packs: ["chemical_official"]` | 活动视图：63 物质（`water` + 62 条元素派生）、9 反应（7 单元操作 + 2 伪反应）、0 器材/family、guide=`EMPTY`；所有权与目录不变（208/147/107），注册壳保留 107 id 与 71 legacy 变体 | JUnit（`OfficialContentControlSwitchTest`、`OfficialContentGateTest`、`ContentAvailabilityTest`）；真实专用服务器/双端未验证 |
| 重新启用官方包 | 活动视图随控制面恢复；配方/掉落需服务器 reload 重新载入；worldgen 对新区块读取实时控制面，已生成区块的方块保留 | JUnit；真实在线 reload/热重载未验证 |
| 坏控制面/切换失败 | 坏 JSON/未知字段按默认值 + 有界诊断；过滤器安装失败回滚全部过滤器并保留旧控制面 | JUnit（`ContentControlPlaneTest`、`OfficialContentGateTest`）；真实服务器启动未验证 |
| 官方入口门禁 | 171 配方、5 掉落表、8 worldgen 条目（仅 `chemical` 命名空间）被门禁；外部 namespace 不受影响；已获得物品不删除；配方需服务器 reload | JUnit（`OfficialEntryGateTest`）；真实专用服务器 reload 未验证 |
| Guide（P2a/P2b） | 新环境四态；官方包禁用→`EMPTY`；显式 guide 禁用→`DISABLED`；服务器权威进度、旧本地导入与冲突规则 | JUnit；真实客户端/专用服务器/断线重连/双客户端未验证 |
| 旧存档/旧 NBT | 官方方块/物品/注册壳保留；缺失定义 NBT 与物品 tooltip 走 fallback；不删存档、不改 ID | JUnit（`LegacyNbtMissingDefinitionTest`、`RawMaterialTooltipFallbackTest` 等）；真实旧存档读取未验证 |
| World Device：两端都有 addon + 匹配基础版本 | P4a 契约 + P4b-1 运行时 + P4b-2a 菜单/动作通道 + P4b-2b 示例；注册/放置/生命周期/action 由本地 dev-server smoke 覆盖 | JUnit + 本地 dev-server smoke；**客户端 GUI、双客户端、专用服务器、reobf、无 addon 客户端、在线 reload 未验证** |
| World Device：一端缺 addon/基础版本不匹配 | 无跨端契约；按 Forge 默认缺失方块/菜单行为处理；`mods.toml` 未放宽 `displayTest` | 未验证（NV-1）；不得宣称支持 |
| 动作通道协议不同/通道缺失 | 独立可选通道 `chemical:world_devices`，仅 exact protocol 对端收发；不占用既有主/guide 通道 id；仅最小 S2C ack | JUnit（`WorldDeviceActionNetworkTest` 等）；真实握手/混合版本未验证 |
| API/内容包 schema | API 1.1.0；内容包 schema 4；P3b 查询与门禁均在 `com.chemical.content` 内部，不新增公开 API | JUnit/契约测试；公开 API 兼容性不由真实客户端验证 |

**仍未验证的总清单（P5）**：真实客户端、专用服务器、双端、无 addon 客户端、reobf 服务器、在线 reload/热重载、混合基础版本与旧存档实机；任何“真实游戏已验证/完整解耦”的表述都不成立。dev-server smoke 仅验证服务端注册/放置/生命周期/action，不等同客户端 GUI；P4 动作通道仅最小 S2C ack，无完整状态广播。

## 12. 需技术验证项与风险

### 12.1 需技术验证（NV）

| ID | 验证项 | 影响阶段 | 不通过时的处理 |
| --- | --- | --- | --- |
| NV-1 | Forge 1.20.1 默认 `displayTest=MATCH_VERSION` 下混合基础版本的连接行为；是否/如何在未来决定放宽 | P2/P5 | 保持“混合基础版本不支持”；`LEGACY_FALLBACK` 仅在设计层定义，不能假称已支持 |
| NV-2 | Forge 可选通道（guide/world）在缺失/不同协议时的握手可观测性；能否安全做到“无能力就不发” | P2/P4 | 不得把新消息塞进旧端会收到的主通道；必要时改协议/版本门禁方案并更新 ADR |
| NV-3 | 玩家持久数据在退出/崩溃/迁移中的落盘与并发；`SaveSchema` 新类别的接入点 | P2 | 采用世界 `SavedData` 或加显式同步；失败保留原文，不覆盖 |
| NV-4 | pack 来源推导（mod jar/config/热重载）在真实 Forge `ModList`/路径下的确定性；哈希冲突 | P1 | 保守地显式声明身份，不自动重写；记录诊断 |
| NV-5 | 全局表（SubstanceManager/ReactionRegistry/ApparatusRegistry/runtime overlay）的快照/恢复可行性及线程时序 | P1 | 先实现更窄的 per-pack 回滚；不接受“删了再说” |
| NV-6 | Content pack 的 guide 内容 digest/页数与服务器/客户端匹配；UI 打开前校验时序 | P2 | 采用 page_count + digest；不匹配显示空态；不 fallback |
| NV-7 | 官方内容 provider 接入后，方块/物品/配方/worldgen 的禁用行为与旧存档兼容 | P3 | 回退到直接加载的过渡开关；不得改 ID/删存档 |
| NV-8 | `ChemicalApi` 208 ownership 与运行时 208 可用性的 API 呈现；旧调用方兼容 | P3 | 新增加性查询；不删 208；旧测试保活 |
| NV-9 | Forge 注册冻结/绑定事件、BlockEntityType/base 类关系、客户端菜单 Screen 注册时序 | P4 | 失败隔离为 unavailable；不改变纯 DeviceSpi |
| NV-10 | world device 动作通道的 owner 隔离、payload 上限、速率限制、客户端伪造 | P4 | 拒绝未绑定/跨 owner/超限动作；无服务端信任客户端字段 |
| NV-11 | 旧本地 guide 进度导入的玩家/账号归属（同一客户端多账号）与一次性标记 | P2 | 只按当前连接玩家；服务器已有不覆盖；允许管理员关闭 |
| NV-12 | 跨 mod 生命周期测试基础设施（testindustry + 第二测试命名空间、专用服务器/真实客户端证据） | P4/P5 | 不把“单测/仅服务端”写成“真实客户端验收” |

### 12.2 风险

| 风险 | 后果 | 缓解/停止线 |
| --- | --- | --- |
| 把“逻辑解耦”误做成“物理拆 JAR/删代码”，破坏旧存档和 Forge 注册 | 存档/方块丢失、构建复杂化 | P0–P5 不拆 JAR；官方 Java 注册保留；停止线检查 ID/计数 |
| 为 guide 隔离改动 loader 时破坏 gameplay 事务 | 旧内容半应用/丢失 | P1 先做事务/回滚；P2 才拆 guide；新增失败注入测试 |
| pack identity 推导/优先级不确定或冲突 | 同 pack 重复加载/进度错配 | 显式字段优先；推导规则表；内容摘要；诊断；不重写旧文件 |
| 把旧环境 fallback 扩大成“空内容就回旧手册” | 官方内容禁用后仍展示旧官方教程，违背 D1/D3 | 状态来源必须是服务器能力/显式配置；新环境永不 fallback |
| guide 进度越权/覆盖他人/破坏旧存档 | 玩家数据损坏、服务器信任问题 | 只用连接玩家 UUID；服务器校验；不覆盖他人；迁移 scratch copy；停止线测试 |
| 60 元素表边界/208 ownership 处理不当 | 破坏化学内核或旧 API | 元素表留 core 的边界解释；208 所有权保留 + 加性可用性；需产品确认则另立 ADR |
| 官方内容禁用导致旧存档崩溃/半内容 | 老玩家无法进入世界 | 方块仍注册、内容入口禁用；旧存档回归；水保护；停止线 |
| World Device SPI 与 Forge 生命周期/菜单/网络细节错配 | 第三方设备崩服、数据丢失、生命周期错乱 | 两阶段绑定、平台 base、失败隔离、NBT 信封保留原文、跨 mod 实测；停止线 |
| 把可选通道/混合版本假设当事实 | 上线后连接失败或静默丢消息 | NV-1/NV-2 先验证；不通过就明确“不支持混合基础版本” |
| 文档先行造成“实现已完成”的误读 | 用户/开发者预期落空 | 本 ADR 明确 `[未来]`/未实现；P0 只文档；P5 前不写已验证；索引中标注“设计基线” |
| 范围蔓延到 60 元素/物理拆分/成就系统/一般内容同步 | 无法按阶段验收 | 列非目标；需求变更另立 ADR；每阶段停止线 |

## 13. 本轮交付与后续文档同步

- 本轮只新增本 ADR 并更新 `docs/README.md`（及根 README 的开发者链接，如已加）；不修改代码/数据/IDs/存档/模型路由/版本/Forge/promo/`design-docs`，不 commit/push。
- 2026-12-26 终态同步：P0–P4b-2b 的实现状态、用户可见语义、兼容矩阵与 P5 缺口已同步到 §1.8、§11.5、`API-CONTRACT-v1.md` §5.4、`05-content-schema.md` 与文档索引；P5 真实客户端验收仍未完成。
- 实现阶段必须同步的文档：
  - P1：`05-content-schema.md` §5.7（新增 `pack_id/version`、优先级、旧包推导、事务语义）；`08-extending.md`（pack 作者）；`07-testing-and-performance.md`（新测试）。
  - P2：`05-content-schema.md` §5.7.4（guide 分区/状态/旧本地进度导入/服务器存储）；`06-gameplay-and-instruments.md`（空态/禁用行为）；`07`（协议/授权/重连测试）；`09`（已知限制/行为变化）。
  - P3：`05`/`06`/`07` 的官方 pack 边界、默认/禁用说明与验证；`09` 已知限制；`README` 与开发者文档的 scope。
  - P4/P5：`API-CONTRACT-v1.md`（新增 world API/兼容说明）、`V17-L3-开发者指南.md`（或新开发者指南章节）、`07`（真实客户端证据）、`09`（限制/路线）。
- 本 ADR 的“停止线”是实施审批门槛：P1–P5 任一项不通过，不得对外宣称该阶段能力已验证。
