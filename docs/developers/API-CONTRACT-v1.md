# API 契约 v1（V17 / V17.1）

日期：2026-12-18（V17.1 增补）
基线：`a9a8829`（V16: target route search, equipment advice and JEI links）
API 版本：`1.1.0`（`com.chemical.api.ApiVersion`；`1.0.0` 的 additive MINOR 升级，
`requireCompatible("1.0.0")` 仍通过）
对应任务：17-01 B 型所有权契约、17-02 设备/求解器 SPI、17-04 示例包公开机制、17-05 Schema/API 版本与迁移；
V17.1 增补（内部验收记录 R-I1～R-I5 与 1.0.0→1.1.0 的范围定调，见 §9）。17-03 独立测试模组、
17-06 第三方开发者体验验收与 V17.1 内部验收记录属于内部开发文档，不随公开仓库发布。
实现状态同步：2026-12-26（P3b/P4b 全部分片见 §5.4；当前仓库 JUnit 基线 346 套件/2710 测试；未做真实客户端/专用服务器/双端验证）。

## 0. 公开表面与入口

| 类型 | 作用 |
| --- | --- |
| `com.chemical.api.ChemicalApi` | 入口：`substances()` / `devices()` / `solvers()` / `extensions()` / `requireVersion(String)` / `reset()`；V17.1 增加 `BUILTIN_SUBSTANCE_COUNT = 208` |
| `com.chemical.api.ApiVersion` | 语义版本 `1.1.0`、`SemVer` 解析/比较/兼容规则、`requireCompatible(String)`、弃用策略常量 |
| `com.chemical.api.ApiContractException` | 所有契约错误的统一异常：`code`/`identifier`/`field`/`reason`/`remedy` |
| `com.chemical.api.NamespacedId` | `namespace:path` 对象身份、语法校验、`ownedBy` 与 `isValidNamespace` |
| `com.chemical.api.SubstanceOwnership` | B 型所有权：`Definition`、`Extension`、`Registry`（注册/更新/删除/显式扩展）；V17.1 增加 `extend(String id, ...)` 便捷重载 |
| `com.chemical.api.DeviceSpi` | 设备类型 SPI：端口/能力/tick 回调、默认方法、`Descriptor`、`Registry`；V17.1 增加可选 `modelId()` 与 5 参 `Descriptor` |
| `com.chemical.api.SolverSpi` | 求解器 SPI：继承 `FlowsheetApi.FlowSolver`、能力/版本/默认标记、`BuiltinSequential`、`Registry` |
| `com.chemical.api.SchemaVersion` | 内容包旧整数 schema → V17 schema 线（`1.x`）映射、迁移步骤、未知版本拒绝 |
| `com.chemical.api.FlowsheetBuilder` | V17.1：公开 headless 产线组装器（`addDevice`/`connect`/`validate`/`build`/`solve`） |
| `com.chemical.api.SimpleMaterialStream` / `SimpleInventory` | V17.1：公开流股/库存实现；`StreamApi.newMaterialStream()`/`newInventory()`/copy 工厂等价 |
| `com.chemical.core.unitop.UnitOpApi` | V17.1：公开的内置设备模型 id 与工厂（`builtinModelIds()` / `createDevice(...)` / `isBuiltinModelId(...)`） |
| `com.chemical.api.ApiExtensions` | 设备模型与属性 provider 注册/查询；V17.1 增加内置 `chemical.*` 层、`builtinDeviceModel*`、`deviceModelFor`/`requireDeviceModel` |
| `com.chemical.content.ExamplePack` | 内容层的只读示例包加载器（用公开 API 注册所有权与设备，返回配方 id）；V17.1 设备可写可选 `model_id` |

稳定面与既有 V16 声明一致：`com.chemical.api` 的全部 public 类型，以及 `com.chemical.core` 中名字以
`Api` 结尾的纯 Java 契约类型（V17.1 的 `UnitOpApi` 属于后者；`BuiltinSubstances`/`BuiltinDeviceModels`
是包私有适配器，不是公开 API）。`com.chemical.content.ExamplePack` 是内容层示例加载器，不放公开
API 包，原因是既有架构测试 `CoreNoMinecraftTest` 要求 `com.chemical.api` 只 import JDK、自身和
core 的 `*Api` 类型。

`ApiVersion` 的约束：V17.1 的 `MAJOR`/`MINOR`/`PATCH`/`VERSION` 为 `1`/`1`/`0`/`1.1.0`；
`1.0.0` 调用方仍可在 `1.1.0` 上运行，使用 V17.1 新 API 的 addon 应要求 `1.1.0`。`chemical`
命名空间保留给本体内置内容与默认求解器。

## 1. 对象身份：`namespace:path`

- `namespace` 是注册模组的 Forge mod id，语法 `[a-z][a-z0-9_]{1,63}`；`path` 语法 `[a-z0-9][a-z0-9_./-]{0,127}`。
- 必须恰好一个冒号，禁止首尾空白、大写、空格、空段和第二个冒号；`NamespacedId.parse("examplepack:demo_coolant")` 是规范形式。非法输入抛 `ApiContractException`，`code=INVALID_ID`，异常带 `field`（`id`/`namespace`/`path`）和 `fix:` 建议。
- `ownedBy(owner)` 只比较 `owner == namespace`。`isValidNamespace` 用于在还没有完整 id 时先校验声明的 owner。
- 内置运行时物质仍是历史的不带命名空间 id（`water`）；V17.1 在**所有权层**预注册 208 个
  `chemical:<id>` 基础定义（`ChemicalApi.BUILTIN_SUBSTANCE_COUNT`），因此所有权层可用
  `chemical:water` 查询/扩展；运行时表仍按旧 id 工作。`chemical` 命名空间由本体保留：
  公开的 `register` 拒绝 `owner="chemical"`（`NOT_OWNED`），内部 `registerBuiltin` 为包私有。
  已有数据文件不被改写，旧内容包继续按原 id 工作。
- 所有权登记和运行时物质表是两层：`SubstanceOwnership.Registry` 记录“谁拥有哪个基础定义、谁显式扩展了什么”，现有 `com.chemical.content` / `SubstanceManager` 仍负责游戏内物质加载。V17/V17.1 没有把所有权注册表接入 `SubstanceManager.register`；测试模组在真实运行时同时走两层（内容包 + 代码所有权）。既有的内容包加载器已经拒绝对全局同 id 物质的重复注册（`ContentPack` 第 540 行附近的检查），但直接调用 `SubstanceManager.register` 的旧路径仍会覆盖并只打警告——这是本阶段明确保留的遗留边界，不是新 API 的行为。208 条所有权预注册与 `SubstanceManager`/内容包删除也不自动联动（V17.1 未改内容加载器）。

## 2. B 型所有权契约（17-01）

### 2.1 规则

| 操作 | 允许者 | 结果 |
| --- | --- | --- |
| `register(Definition)` | 任意 mod，但 `owner` 必须等于 id 的 namespace；`owner="chemical"` 被保留 | 成功写入；同 id 已存在则 `DUPLICATE_ID`，**不覆盖**，旧定义保持原样；`chemical:*` 基础注册抛 `NOT_OWNED` |
| `update(id, requester, attributes)` | 只能是基础定义的 owner | 替换基础属性；非 owner 得到 `NOT_OWNED`；未知 id 得到 `UNKNOWN_ID`；新属性不能占用任何已存在扩展的键（`EXTENSION_CONFLICT`） |
| `remove(id, requester)` | 只能是基础定义的 owner | 删除基础定义及其全部扩展；非 owner 得到 `NOT_OWNED`；未知 id 得到 `UNKNOWN_ID` |
| `extend(id, extender, attributes)` | 任意合法 mod id（含 owner） | 显式声明扩展；只能添加基础定义没有、其他扩展也没有的新键；空扩展 `INVALID_DEFINITION`；未知基础 `UNKNOWN_ID`；V17.1 支持 `extend(String id, ...)` 重载 |
| `effectiveAttributes(id)` | 任意调用方 | 不可变视图：基础属性在前，随后各扩展属性；键冲突在写入时已被拒绝 |
| `find` / `require` / `extension(s)` / `definitions` / `size` | 任意调用方 | 只读快照；`require`/`extension(s)` 对未知 id 抛 `UNKNOWN_ID` |

“静默篡改被拒”覆盖三种情况：

1. 另一个 mod 想注册同一个 id：`DUPLICATE_ID`，不覆盖。
2. 另一个 mod 想改/删别人的基础定义：`NOT_OWNED`，定义不变。
3. 另一个 mod 在 `extend` 里写基础定义已有的键：`IMMUTABLE_BASE`，不产生扩展。
   两个扩展（或同一扩展重复）争用一个键：`EXTENSION_CONFLICT`，也不会静默覆盖。

`Definition` 在构造时就校验 `owner == id.namespace`，所以连“用别人的 namespace 造一个基础定义”的非法对象都进不了注册表（`INVALID_OWNER`）；`Definition.of(id, owner, attributes)` 是同一校验的字符串入口。扩展对象是“显式声明”：它必须点名已存在的基础 id、给出自己的合法 owner，并只提供未占用的键。

V17.1：`ChemicalApi` 初始化/`reset()` 预注册 208 个 `chemical:*` 基础（含 `chemical:water`，
`formula=H2O`、`state=liquid`、`name_en=Water`），因此 `extend("chemical:water", ...)` 成功；
覆盖基础键仍 `IMMUTABLE_BASE`。保留命名空间的**残余限制**：纯 Java API 不能认证调用者身份；
`update`/`remove`/`extend` 的 requester/extender 仍是调用者自报字符串（自报 `chemical` 仍可
操作已注册基定义），不能当作安全边界。

### 2.2 错误定位

所有拒绝都是 `ApiContractException`，包含：

- `code()`：稳定机器码（见 §6）；
- `identifier()`：出错的 id/版本；
- `field()`：输入位置，例如 `substance.id`、`substance.owner`、`substance.extension.attributes.formula`；加载器会加文件名和数组下标（`devices.json:devices[0].ports[0].type`）；
- `message()`：固定形状 `[CODE] field 'identifier': reason | fix: remedy`。

### 2.3 测试证据

`SubstanceOwnershipTest`（10 个测试）覆盖：成功注册、重复 id 不覆盖、owner==namespace、仅 owner 可改/删、显式扩展进入生效视图、扩展不可覆盖基础键/他人键、未知 id 的每种操作、owner 更新与扩展键冲突、非法属性；V17.1 的 `BuiltinOwnershipTest` 覆盖 208 条预注册、`chemical:water` 扩展、`chemical:*` 注册拒绝与 `reset()` 恢复。`ApiContractExceptionTest` 不单独存在，断言直接写在相应测试内。

## 3. 设备 SPI（17-02）

`DeviceSpi` 描述“设备类型是什么”：

```java
String id();                         // namespace:path
String owner();                      // 必须等于 id 的 namespace
default String modelId();            // V17.1：可选模型 id；默认 null（不绑定）
default List<PortSpec> ports();      // 默认空列表，PortSpec 来自 FlowsheetApi
default Set<String> capabilities();  // 默认空集合；小写标签，可带 mod 前缀
default void tick(TickContext);      // 默认空实现；失败用 FlowsheetApi.DeviceException
```

- `TickContext(deviceId, dtSeconds, gameTime, parameters)` 校验：`deviceId` 非空、`dtSeconds` 有限且 >0、`gameTime >= 0`、参数键非空、参数值有限；不可变。
- `DeviceSpi.Descriptor(id, owner, ports, capabilities)` 是默认数据实现，`tick` 继承空实现；端口名重复、空列表、非法 owner、非法能力标签都会在构造或注册时被拒。V17.1 增加 5 参
  `Descriptor(id, owner, ports, capabilities, modelId)`（可空）并保留旧 4 参/2 参构造器。
- `DeviceSpi.Registry`：`register` 校验 id/owner/端口/能力，重复 id 抛 `DUPLICATE_ID` 且不覆盖；`unregister` 只允许 owner（否则 `NOT_OWNED`）；`find`/`require`/`all`/`ids`/`size`/`clear`。
- 与既有 `DeviceModelProvider` 的关系：`DeviceSpi` 是设备类型的身份/端口/能力/tick 契约；`DeviceModelProvider` 仍是流程求解时 `FlowDevice` 的工厂（`create(deviceId, parameters)`）。**注册 `DeviceSpi` 不会自动注册模型**，完整的第三方设备通常两者都注册；本阶段不改变 `ApiExtensions` 的模型/属性 SPI 发现机制。
- V17.1 设备-模型绑定：`modelId()` 使用 `[a-z][a-z0-9_.-]{0,63}`，必须在设备 owner 的
  `<owner>.<model>` 或保留的 `chemical.*` 命名空间。5 参 `Descriptor` 构造只校验 `modelId` 的
  格式与命名空间（越界/非法分别 `INVALID_OWNER`/`INVALID_DEFINITION`），**不检查 provider 是否
  已存在**；`ChemicalApi.devices().register(...)`（`DeviceSpi.Registry.register`）才要求模型已经
  注册，否则 `UNKNOWN_ID`（`field=device.modelId`）。`ApiExtensions.deviceModelFor(DeviceSpi)` /
  `requireDeviceModel(DeviceSpi)` 在查询时解析并重新校验；内置模型 id 由本体保留，第三方
  `registerDeviceModel` 不能占用。残余：
  `DeviceModelProvider` 没有 `owner()`，归属靠 `modelId` 前缀与设备绑定校验，无法证明
  ServiceLoader 提供者身份。
- 数据示例：`docs/developers/example-pack/devices.json` 的 `examplepack:demo_heater`（两个 `LIQUID` 端口，能力 `tick`/`heater`/`examplepack:controlled`）被 `ExamplePack.load` 解析为 `DeviceSpi.Descriptor`；V17.1 起 `devices.json` 可写可选 `model_id`（当前示例未声明）。

## 4. 求解器 SPI（17-02）

`SolverSpi extends FlowsheetApi.FlowSolver`，因此求解入口仍是 `SolveReport solve(Flowsheet, double dtSeconds)`；新增：

- `id()`/`owner()`：与设备相同的所有权校验；
- `version()`：求解器实现自身的语义版本，默认 `1.0.0`，必须能通过 `ApiVersion.SemVer.parse`；
- `capabilities()`：能力标签集合（例如 `sequential`/`modular`/`stiff`），默认空；只是能力声明，不保证任意 flowsheet 收敛；
- `isDefault()`：默认实现标记，默认 `false`。

注册表约束：一个 registry 最多一个默认求解器，第二个默认抛 `DUPLICATE_DEFAULT`；重复 id 不覆盖；只有 owner 可以 `unregister`；`withCapabilities(Set<String>)` 返回声明包含所有请求能力的求解器（空请求匹配全部）。`ChemicalApi` 初始化时（`reset()` 后）预注册内置默认 `chemical:sequential`：`SolverSpi.BuiltinSequential`，owner `chemical`，能力 `sequential`/`modular`/`default`，它调用既有 `com.chemical.core.flowsheet.impl.SequentialSolver` 并返回真实的 `SolveReport`。内置实现通过类名在运行时查找，以保持 API 包不 import 实现包；实现类缺失时构造该对象即抛 `IllegalStateException`，不会伪造报告。

第三方求解器在 v1 中可以按 id 手动选择或按能力筛选；替换内置默认求解器不在 v1 目标内（内置默认的 owner 是 `chemical`，第三方不能 `unregister` 它）。

## 5. Schema 与 API 版本 / 迁移（17-05）

### 5.1 API 语义版本

- V17.1 的 `ApiVersion.VERSION = "1.1.0"`（`MAJOR=1`、`MINOR=1`、`PATCH=0`）；`ApiVersion.SemVer.parse` 只接受严格的 `MAJOR.MINOR.PATCH`（无 `v` 前缀、无前导零、无 pre-release 后缀），否则 `INVALID_VERSION`。
- 兼容规则：运行版本与要求版本必须同 `MAJOR`，且运行版本 `>=` 要求版本。`ApiVersion.requireCompatible("1.0.0")`（旧调用方）与 `requireCompatible("1.1.0")` 都通过；要求 `1.2.0` 或 `2.0.0`、或当前为旧 1.0.0 时要求 1.1.0，会抛 `UNSUPPORTED_API_VERSION`，并写明当前提供版本和修复建议。V17.1 的 `1.0.0 → 1.1.0` 是 additive：只新增公开类型/方法，没有删除/改签名；使用 V17.1 新 API 的 addon 应要求 `1.1.0`。
- 弃用策略：公开成员弃用时标注 `@Deprecated(since = "1.x", forRemoval = true)` + Javadoc `@deprecated` 指明替代品；至少保留 `ApiVersion.DEPRECATION_GRACE_MINOR_RELEASES = 1` 个 MINOR 版本，只能在下一个 MAJOR 删除；仅警告的弃用（`forRemoval = false`）不构成删除承诺；弃用不改变既有行为。V17 第一阶段及 V17.1 没有删除任何既有公开成员，也没有新增 `@Deprecated` 成员，策略已写入 `ApiVersion` Javadoc 与本节。

### 5.2 内容包 schema 与 V17 schema 线

现有内容包整数 `schema_version` 是独立轨道。`SchemaVersion` 把它映射为 `SchemaVersion.Kind.CONTENT_PACK` 的 `1.x.y`：

| 旧 `content_pack.json` 整数 | `SchemaVersion` | 说明 |
| --- | --- | --- |
| `1` | `content_pack 1.0.0` | 只有 `disabled`/`removed`，无 `content` 段 |
| `2` | `content_pack 1.1.0` | 增加 `content`：substances / functional_groups / reaction_templates / reactions / routes |
| `3` | `content_pack 1.2.0` | 增加 schema 3 种类：ionic_reactions / electrolytes / equilibria / sandbox_templates / chains |
| `4` | `content_pack 1.3.0` | 增加 schema 4 只读种类：guides（只读玩家指南，文本为翻译键） |

- `SchemaVersion.CONTENT_PACK_MAX = 4` 与 `ContentPackManifest.CURRENT_SCHEMA` 是镜像关系；因为公开 API 包的 import 规则，常量在 `SchemaVersion` 中单独声明，`SchemaVersionTest` 断言两者相等（若内容层改版本常量而不同步，测试失败）。
- `SchemaVersion.contentPack(n)` 对 `0`、负数和 `5` 及以上抛 `UNSUPPORTED_SCHEMA`，`field="schema_version"`，消息给出支持范围与修复建议；`ContentPackManifest` 对未来 schema（5+）仍保持 `isSupported()==false`，加载器拒绝而不是按旧格式误读。
- `SchemaVersion.migrationPlan(n)` 返回 `from`/`to`/有序语义步骤；`n=1` 四步、`n=2` 三步、`n=3` 两步、`n=4` 空步骤；未知版本同样拒绝。迁移在加载时透明：既有 `ContentPackManifest` 继续按 1/2/3/4 的原始语义解析，不需要改写文件；`migrationPlan` 只描述升级语义，不修改文件。
- schema 4 只新增只读 `guides`；schema 1–3 语义不变，schema 2/3 清单不得声明 `guides`。guide 文件字段、结构限额与内置内容见 [05 §5.7.4](../05-content-schema.md)。
- `SchemaVersion.Kind.API` 的 `api()` = `api 1.1.0`（V17.1）；不同轨道之间不兼容（kind 不同）。
- 存档 schema 不在本类重定义：既有 `com.chemical.core.save.SaveSchema`（`LEGACY_VERSION=1`、每类 `currentVersion`、`data_version`）与 `MigrationRegistry` 继续负责逐版本迁移和拒绝未来版本（`FUTURE_VERSION`）；V17 不改存档键/版本号。

### 5.3 P3a 控制面、官方 identity 与 water 保护（加性）

- 内容包清单 schema 4 的可选 `pack_id`/`version` 与 `ContentControlPlane` 不改变 `SchemaVersion` 映射、`CURRENT_SCHEMA=4`、
  既有内容 id 或 API 表面；它们是加性元数据/管理输入。语义与字段见 [05 §5.7.5–§5.7.6](../05-content-schema.md)。
- 内置 `data/chemical/content_pack.json` 显式声明 `pack_id=chemical_official`、`version=1.0.0`；旧无字段清单仍按 P1a
  确定性推导（base 官方 → `chemical_official`，mod jar → `mod_<modid>`，config 目录 → `dir_<name>`，config 根 → `config_root`），
  不重写文件。`chemical_official`/`config_root` 保留值规则不变：第三方显式声明被拒绝，不能冒用。
- 控制面 `config/chemical/content_packs.json`（schema 1）支持 `disabled_packs`、`disabled_guides`、`guide.enabled`。
  文件缺失/损坏/未知字段/未知 schema 安全降级为默认值并有界诊断，不阻止启动；坏文件不会意外禁用内容。
  `disabled_packs` 自 P3b-5a 起同时驱动官方内容的活动视图与 guide，自 P3b-5b 起还门禁官方配方/掉落表/worldgen；
  **不删除** Forge 注册、运行时 ID、旧 NBT 或存档（详见 §5.4）。
- `disabled_guides` 与 P2a 的 manifest `disabled`/`removed` 命中 guide id 走同一显式禁用路径；服务器侧
  `guide.enabled=false` 使客户端进入 `DISABLED` 空态（不读/写/发送进度）、服务端 catalog 为空并拒绝写入/旧进度导入。
  单人＝集成服务器；专用服务器状态权威，客户端本地 guide 开关不覆盖服务器 `AVAILABLE`（服务器关闭时通过 hello
  的 `DISABLED` 状态生效）。未新增协议消息或字段，复用既有
  `GuideState.EMPTY/DISABLED` 与 `GuideAckStatus.GUIDE_DISABLED`。
- **water 保护**：P3a 时 core 集为 `{water}`；P3b-1 扩展到 `water` + 60 个元素 + 62 条元素派生物质（§5.4）。
  manifest `disabled`/`removed` 或控制面 `disabled_guides` 中的 core id 只产生有界诊断且无效，water 仍可用，运行时 id/化学/所有权 208 均不变。P3a **不**增加“当前是否由启用内容提供”的
  只读可用性查询 API；`ChemicalApi.substances()` 仍是 208 条所有权目录。P3b-0 已在 `com.chemical.content` 增加
  `ContentAvailability` 只读查询，但不属于 `com.chemical.api` 1.1.0 稳定表面（§5.4）。
- **P3a/P3b 边界**：P3b-2..5b 已按活动视图与入口门禁落地（§5.4）；一般内容包/资源网络同步、真实专用服务器双端网络验证仍未做。
  本文档不把 JUnit/数据审计当作真实双端验证，也不宣称“已全解耦”。

### 5.4 P3b/P4 实现状态（2026-12-26 同步）

- **P3b-0（已落地，`b2711a4`）**：只读 provider ownership/availability 查询 `com.chemical.content.ContentOwnership`、
  `ContentAvailability`（`status`/`present`/`enabled`/`available`）。provider 按来源分为 core / official / external。
  **这些类型不在 `com.chemical.api` 1.1.0 稳定表面内**；公开化属于后续加性变更。`ChemicalApi.substances()` 仍是 208 条所有权目录。
- **P3b-1（已落地，`2166d44`）**：core 保护集扩展为 `water` + 60 个元素 + 62 条元素派生物质（60 个元素记录 +
  2 个额外同素异形体），并硬化官方注册壳、缺失定义的旧 NBT 与物品 tooltip fallback。
- **P3b-2/P3b-3/P3b-4（已落地，`e81c86f`/`70aba77`/`f585898`）**：官方 apparatus、reaction/sandbox/route/template、
  substance 及伴随化学注册表的活动视图过滤；实现位于 `com.chemical.content` 与对应注册表，不公开为新 API。
- **P3b-5a（已落地，`b190694`）**：控制面 `config/chemical/content_packs.json` 的 `disabled_packs: ["chemical_official"]`
  驱动上述三个过滤器与 guide，切换为 all-or-nothing，安装失败会恢复原状态并保留旧控制面。禁用时活动视图从默认的
  270 物质记录/147 反应/107 器材类型变为 63 物质记录（`water` + 62 条元素派生）、9 反应（7 条单元操作 + 2 条平台伪反应）、
  0 器材/family；guide 为 `EMPTY`。所有权与 API 目录不变（208/147/107）；107 个注册壳、71 个 legacy 变体与旧 NBT fallback 保留。
  `*ActiveFilter.setOfficialFilterEnabledForTests` 只是内部测试缝，不是玩家命令、网络消息或 API 入口。
- **P3b-5b（已落地，`417fe06`）**：官方 `chemical:*` 入口门禁——171 个配方、5 张方块掉落表与 8 个 worldgen JSON
  （4 configured + 4 placed）；worldgen 只拦截使用 `chemical:resource_density` 的官方 placed feature，外部 namespace 不受影响；
  配方门禁是服务器资源 reload 监听器，**需要服务器 reload** 才生效/恢复；已获得物品不删除，不重写数据/ID/存档。
- **P4a（已落地，`968e83e`）**：`com.chemical.world.api` 契约层——`WorldDeviceSpi`、两阶段 `WorldDeviceRegistry`、
  版本化 `WorldDeviceNbt` 信封、`WorldDeviceActionCodec`/`WorldDeviceActionEnvelope` 与 Forge 绑定探针。
  该包**不**注册 Forge 对象、不 tick、不发送网络包；`com.chemical.api` 的 `DeviceSpi` 与 API 版本 `1.1.0` 未变。
- **P4b-1（已落地，`df4501c`）**：世界设备运行时基底——`WorldDeviceBlock`/`WorldDeviceBlockEntity`、
  `WorldDeviceRuntime` 回调、服务端 tick、故障隔离、P4a NBT 信封保存/加载；common setup 绑定设备。
- **P4b-2a（已落地，`324cc34`）**：addon 仍拥有自己的 `MenuType`/`Screen`；平台 `WorldDeviceMenus` 在服务端校验
  在线/8 格距离/`mayInteract`/设备可用后调用 addon 菜单工厂。独立可选通道 `chemical:world_devices`（protocol 1）
  接收有界 C2S action 批（每包最多 8 条、单 action 负载 8 KiB、整包 16 KiB），服务端重新校验 owner/距离/权限/设备状态/
  codec 版本/负载/速率限制。服务端只回**逐请求的最小 S2C ack**；不广播完整状态、update tags 或快照。
- **P4b-2b（已落地，`9550540`）**：`testindustry` 自有命名空间的世界设备示例（block/item/BE/menu/screen/runtime/action，
  `example_device`）与 JUnit；真实 Forge 注册/放置/绑定/生命周期/action 由本地 dev-server smoke 覆盖
  （`-Ptestindustry` + `CHEMICAL_TEST_INDUSTRY_SMOKE`），不是客户端 GUI 或专用服务器/双端证据。
- **仍未验证（P5）**：真实客户端、专用服务器、双端、无 addon 客户端、reobf 服务器、在线 reload/热重载、混合基础版本与
  旧存档实机读取。dev-server smoke 不等同客户端 GUI；JUnit 与 `tools/audit_data.py` 不等于真实双端。
  一般内容包/资源的跨端网络同步、通过控制面直接删除任意内容 id、运行时卸载 Forge 注册/资源仍未做。
- **锁定基线**：见 ADR-001 §1.8；`ContentBaselineCountsTest` 锁定 208 ownership、60 elements、62 element
  substances、99 variants、36 families、71 legacy variants、107 apparatus types、147 reactions（20 个根文件、
  40 个模板）、guide 5 章 20 页。

## 6. 错误码表

| `ApiContractException.Code` | 触发示例 |
| --- | --- |
| `INVALID_ID` | `NamespacedId.parse("water")`、`a:b:c`、大写/空格 |
| `INVALID_OWNER` | `Definition`/`Descriptor` 的 owner 不是 id 的 namespace；pack 内容用了别家 namespace；`DeviceSpi.modelId()` 不在设备 owner / `chemical` 命名空间 |
| `INVALID_VERSION` | `ApiVersion.parse("1.2")`、求解器 `version="v1"` |
| `UNSUPPORTED_API_VERSION` | `requireCompatible("2.0.0")` 或要求比当前更高的 MINOR |
| `UNSUPPORTED_SCHEMA` | `SchemaVersion.contentPack(5)` / `migrationPlan(0)` |
| `DUPLICATE_ID` | 重复注册物质/设备/求解器，或示例包内重复 id |
| `NOT_OWNED` | 非 owner 更新/删除物质、删除设备/求解器；公开 `register` 注册 `owner="chemical"` 基础（V17.1 保留命名空间） |
| `UNKNOWN_ID` | 扩展/更新/删除未知物质、未知设备/求解器、示例包声明了未注册求解器；设备声明的 `modelId` 未注册（`field=device.modelId`） |
| `IMMUTABLE_BASE` | `extend` 写基础定义已有的属性键 |
| `EXTENSION_CONFLICT` | 扩展抢已有扩展的键；基础更新占用扩展键 |
| `DUPLICATE_DEFAULT` | 第二个 `isDefault()` 求解器 |
| `INVALID_DEFINITION` | 重复端口名、空端口列表、非法能力标签、空扩展、非法 tick 上下文、非法 `modelId` 格式（`field=device.modelId`） |
| `INVALID_PACK` | 示例/manifest 缺字段、JSON 结构错、pack 与 content_pack 的 schema 不一致、未知端口类型 |
| `IO_FAILURE` | 示例包文件不可读 |

## 7. 示例包（17-04）

`docs/developers/example-pack/` 是只读示例，不随游戏自动加载，也不含危险合成指南：

- `pack.json`：`pack_id=chemical_examplepack`、`owner=examplepack`、`api_version=1.0.0`（保持旧兼容示例；V17.1 当前 API 为 1.1.0，`requireCompatible(1.0.0)` 仍通过）、`schema_version=3`、`content_pack=content_pack.json`、`devices=[devices.json]`、`solver=chemical:sequential`；
- `content_pack.json`：schema 3 的普通内容包，声明 `substances.json` 与 `reactions.json`，可由游戏内既有 `ContentPackLoader` 读取；
- `substances.json`：`examplepack:demo_coolant`（液体，C3H8O2）与 `examplepack:demo_coolant_vapor`（气体，C3H8O2），flags 只有 `solvent`，无 toxic/flammable/explosive；
- `reactions.json`：`examplepack:demo_coolant_vaporization`，同化学式液相→气相的守恒示例（不是危险合成指南）；
- `devices.json`：`examplepack:demo_heater` 的两个端口和能力；V17.1 可写可选 `model_id`（要求对应 `DeviceModelProvider` 已注册；当前示例未声明）；
- `ExampleDevice.java`：带 `tick` 回调的 Java 示例，仅文档用途（未编译进模组）。
- `line/` 与 `research/`：V17.1 的文档示例（`FlowsheetBuilder`/`Simple*`/内置模型产线；addon 自建研究 JSON），不被 `ExamplePack.load` 读取。

公开加载路径：`com.chemical.content.ExamplePack.load(Path)` 校验 API/版本/schema、所有权、设备与求解器后注册到 `ChemicalApi` 三个 registry，并返回 `LoadedPack(packId, owner, contentPackSchema, apiVersion, substanceIds, deviceIds, recipeIds, solverId, warnings)`；也支持传入独立的三个 registry。加载失败会回滚已注册的物质/设备（例如设备与既有 id 冲突时，先注册的物质被移除）。配方只返回 id，化学计量/动力学校验仍由 `ContentPack` 完成；`ExamplePackContentTest` 直接用真实 `ContentPack.load` 加载同一目录，确认它是真实内容包而非平行格式。

V17.1：`ChemicalApi.substances()` 初始已有 208 条内置 `chemical:*` 定义（`ExamplePackTest` 断言加载后为 210）；`ExamplePack.load` 不写 `SubstanceManager`、只对跨包引用记 warning；`devices.json` 声明 `model_id` 时模型必须先注册（否则 `UNKNOWN_ID`）。`ExamplePack` 仍是内容层示例/测试加载器，不在稳定公开表面声明中（R-I6）。

`ExamplePack.load` 当前按 `SchemaVersion` 接受 1..4 的 schema 版本号，但仍只读取 `content.substances` 与 `content.reactions`：schema 3 的五类与 schema 4 的 `guides` 不由它解析（`guides` 由游戏内 `ContentPack` 读取；`ExamplePack` 的 guides 支持留待后续）。

## 8. 非目标与边界（V17 / V17.1）

1. 公开 API 不创建或管理 addon、独立测试模组或方块/GUI/世界适配器；仓库内的
   `chemical_test_industry/` 是参考实现与测试夹具，不是公开 API 的一部分。17-03/17-06 与
V17.1 的验证记录属于内部开发文档，不随公开仓库发布。
2. 设备/求解器注册表不与方块、BlockEntity、GUI、菜单、Screen、NBT、
   `ContinuousProcessBlockEntity.Kind` 或世界 tick 自动绑定；`DeviceSpi.tick` 是契约回调，由
   addon 自己的 Forge BE ticker 调用。V17.1 的 `ChemicalApi`/`DeviceSpi` Javadoc 明确
   “devices are not blocks”；没有公开入口把 addon 端口/设备接入本体世界内端口/管网。
3. 不把所有权注册表接入 `SubstanceManager`；运行时物质仍由内容包加载，没有公开 API 从代码
   注册运行时物质。V17.1 的 208 条预注册只在所有权层；内容包对内置物质的删除/替换不会同步
   删除所有权定义。P3a 的 `water` 保护只作用于内容加载路径（禁用水请求无效），不改变这条所有权边界；
   禁用 `chemical_official` 不会减少 208 条所有权，也不会禁用尚未迁移的官方 gameplay 数据。
4. 不迁移内置**运行时**物质 id 到 `chemical:*`；V17.1 只在所有权层预注册
   `chemical:<id>`。历史 un-namespaced 运行时数据、旧内容包与新增 namespaced 示例同时成立。
5. 不改存档 schema/键，不重写 `SaveSchema`/`MigrationRegistry`；V17 的 schema 映射只覆盖
   内容包轨道与 API 轨道。addon 自己的 BlockEntity/SavedData 用 `data_version` 自行迁移。
6. 没有研究/进度扩展 API（`ResearchSpi`/注册表/`ChemicalApi.research()` 均不存在）；研究由
   addon 自建 JSON/存储（见 L3 §11）。
7. 默认求解器 `chemical:sequential` 在 v1/V17.1 不可替换；第三方 `SolverSpi` 按 id 或能力
   显式选择。
8. 内置设备模型只有 5 个 service-free unitop（`chemical.mixer`/`splitter`/`pump`/`tank`/
   `compressor`）；heater、heat exchanger、flash、CSTR/PFR、distillation、separation 等仍需
   第三方 `DeviceModelProvider`（或后续阶段公开带热力学/反应服务的工厂）。
9. 不新增 `PortType`（仍是 LIQUID/GAS/SOLID/ENERGY/CONTROL 封闭枚举）；`FlowsheetBuilder`
   固定使用与内置求解器一致的 `ALLOW_MULTI_MANIFOLD` 策略，没有公开的 single-port 策略选项。
10. V17.1 残余限制：纯 Java API 不能认证调用者；`update`/`remove`/`extend` 的 requester/extender
    是自报字符串；`DeviceModelProvider` 没有 `owner()`，ServiceLoader 提供者身份不能证明。
    这些不是安全边界。
11. 没有公开的跨内容包 preflight API（R-G6）；`ExamplePack` 仍是内容层示例/测试加载器，不在
    稳定公开表面声明中（R-I6）。
12. 不启动客户端，不做真实 GUI/多人/RCON/存档回归或 soak；验证范围见阶段记录。

## 9. V17.1 增量与验收状态（1.0.0 → 1.1.0）

V17.1 以 additive MINOR 升级到 API `1.1.0`；`requireCompatible("1.0.0")` 仍通过。增量如下：

- **所有权**：`ChemicalApi` 初始化/`reset()` 预注册 208 个 `chemical:<id>` 基础
  （`ChemicalApi.BUILTIN_SUBSTANCE_COUNT`），含 `chemical:water`；`extend(chemical:water, ...)`
  成功；公开 `register` 拒绝 `owner="chemical"`（`NOT_OWNED`），`registerBuiltin` 包私有。
  `SubstanceOwnership.extend(String, ...)` / `Registry.extend(String, ...)` 提供字符串重载。
- **产线**：`com.chemical.api.FlowsheetBuilder`；`FlowsheetApi.validateTopology`/`compile`；
  `StreamApi.newMaterialStream`/`newInventory`/copy 工厂；`SimpleMaterialStream`/
  `SimpleInventory` 公开实现。
- **内置模型**：`com.chemical.core.unitop.UnitOpApi` 公开 5 个 id 与
  `builtinModelIds()`/`createDevice(...)`；`ApiExtensions.builtinDeviceModelIds()`、
  `builtinDeviceModelProviders()`、`builtinDeviceModel(String)`；`deviceModelIds()`/
  `deviceModelProviders()`/`report().loadedDeviceModels` 合并内置 + 第三方；`reset()`/`reload()`
  保留内置模型。第三方注册 `chemical.*` 模型 id 被拒并记入 `ExtensionReport`。
- **设备-模型绑定**：`DeviceSpi.modelId()` 默认 `null`；5 参 `Descriptor`。构造只校验格式/命名
  空间；`devices().register` 才校验 provider 是否存在（不存在 `UNKNOWN_ID`）；查询时
  `ApiExtensions.deviceModelFor`/`requireDeviceModel` 重新解析。`ExamplePack` 的 `devices.json`
  支持可选 `model_id`。
- **范围定调**：`ChemicalApi`/`DeviceSpi`/`SolverSpi`/`package-info` 的 Javadoc 记录 §8 的
  v1/V17.1 边界（设备不绑方块、不提供研究 API、默认求解器不可替换、`chemical` 命名空间保留）。

验收状态（相对 `内部验收记录` §5）：

- **已修复**：R-I1（内置所有权预注册 + `extend`）、R-I4（公开图/流股/库存构造）、R-I5 的设备-
  模型绑定（`DeviceSpi.modelId`）、R-I2 的 `chemical:*` 公共基础注册绕过。
- **部分修复**：R-I3（已有 5 个内置 service-free 模型，其余 apparatus 仍由 addon 提供）。
- **仍存在**：R-I2 残余（requester 字符串无法认证）、R-I5 残余（provider 无 `owner()`）、R-I6
  （`ExamplePack` 非稳定面）、R-I7（`PortType` 封闭）、R-I8（无世界 tick 绑定）；
  R-G4/R-G6/R-G7 的范围/文档项见两份内部验收记录第 9 节。完整 V17.1 测试与本地验证结果属于内部验证记录；内部验收记录的原始 FAIL 结论
  仍保留（完整阶段验收需按新 scope 复核与人计时）。
