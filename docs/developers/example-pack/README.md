# 示例内容包（V17 / V17.1 只读示例 + V21 可安装包）

这是 V17/V17.1 的公开机制示例，复制到自己的模组后把 `examplepack` 换成自己的 mod id 即可；
本体不需要修改。V21 起本目录还提供可直接安装的内容包（见下文“可安装内容包（V21）”）；
`line/` 与 `research/` 仍是文档示例。它演示五件事：

| 内容 | 文件 | 公开机制 |
| --- | --- | --- |
| 新物质 + 反应 + 路线 | `substances.json`、`reactions.json`、`routes.json`、`content_pack.json` | 现有内容包（schema 3），由游戏内 `ContentPackLoader` 读取 |
| 设备类型（端口/能力） | `devices.json`、`ExampleDevice.java` | 新增 `DeviceSpi`；`devices.json` 由 `ExamplePack.load` 解析成 `DeviceSpi.Descriptor` |
| 归属与版本 | `pack.json` | `SubstanceOwnership` 的 `namespace:path` 所有权、`ApiVersion`、`SchemaVersion` |
| 跨模组产线（headless） | `line/`（`README.md` + 3 个 Java 文件） | 公开 `FlowsheetBuilder` / `SimpleMaterialStream` / `SimpleInventory` / `DeviceModelProvider` / `SolverSpi` + 内置 `chemical.mixer`/`chemical.pump`；不涉及方块或世界内管网 |
| 独立研究记录 | `research/`（`README.md` + `records.json`） | addon 自建 JSON；Chemical V17/V17.1 不提供研究扩展 API |

> `line/` 与 `research/` 是文档示例，不是 `ExamplePack.load` 的输入，也不参与 Gradle 构建。
> `ExampleDevice.java` 同理（见 L3 §8）。
>
> V21 起新增可安装内容包：安装源 `pack/`，发布包 `release/chemical-example-pack-0.1.0.zip`
> （解压后顶层目录 `chemical_examplepack/`）。它复制本目录的 `content_pack.json` /
> `substances.json` / `reactions.json` / `devices.json` / `pack.json`，并新增 `routes.json`、
> `pack.mcmeta` 与 `pack/README.md`；本目录根仍是 `ExamplePackTest` / `ExamplePackContentTest`
> 的测试输入。

## 内容

- 物质：`examplepack:demo_coolant`（液体，C3H8O2）与 `examplepack:demo_coolant_vapor`（气体，C3H8O2），
  均为示例用的低危害标签（仅 `solvent`），不含毒性/易燃/爆炸标志。
- 配方/反应：`examplepack:demo_coolant_vaporization`，同一化学式的液相→气相，质量守恒；**不是危险合成指南**。
- 路线：`examplepack:demo_coolant_route`（raw `examplepack:demo_coolant` → step
  `examplepack:demo_coolant_vaporization` → target `examplepack:demo_coolant_vapor`）；
  `ContentPack.load` 会校验步骤反应存在、原料可得、末步产出目标。
- 设备：`examplepack:demo_heater`，一进一出两个 `LIQUID` 端口，能力 `tick`/`heater`/`examplepack:controlled`。
  `devices.json` 是纯数据描述（默认 `tick` 空实现）；`ExampleDevice.java` 是带 tick 回调的代码示例
  （累计电能）。同一个 id 只能注册一次，二者选其一。V17.1 起 `devices.json` 可选声明 `model_id`
  （解析成 5 参 `DeviceSpi.Descriptor`）；若声明，对应 `DeviceModelProvider` 必须先注册。当前
  示例没有声明 `model_id`。
- 求解器：`pack.json` 选用内置默认 `chemical:sequential`（`SolverSpi.BuiltinSequential`）。

## 可安装内容包（V21）

- 安装源：`docs/developers/example-pack/pack/`（`content_pack.json` 在目录根）；发布包
  `release/chemical-example-pack-0.1.0.zip`（解压后顶层目录 `chemical_examplepack/`）。
- 安装：把 `chemical_examplepack/` 放到 `<gameDir>/config/chemical/contentpacks/`，使
  `config/chemical/contentpacks/chemical_examplepack/content_pack.json` 存在；单人
  `.minecraft/config/...`、专用服务端 `<server>/config/...`、开发 run `run/config/...`。
  重启，或有权限（等级 2）时执行 `/chemical reload`。
- 热重载（可选、不持久）：放到 `config/chemical/content/chemical_examplepack/` 后执行
  `/chemical content reload`；重启或 `/chemical reload` 后会消失，需要持久安装请用
  `contentpacks/`。不要把同一 id 同时放进两个目录。
- **不要放 `world/datapacks/`**：Chemical 不扫描世界数据包（`docs/05-content-schema.md`；
  V17-L3 §9.4）。V21 实测放入后 Vanilla 会自动识别，但 Chemical 仍记录
  `0 content pack(s)`、`no content-pack routes loaded`。
  **不要放 `mods/`**：本包不是 Forge 模组（无 `META-INF/mods.toml` 与 `@Mod` 主类）；
  addon jar 的结构见 L3 §9.4。
- 期望日志：
  `Content pack applied: applied pack 'chemical_examplepack' (schema 3): 2 substance(s), 0 pattern(s), 0 template(s), 1 reaction(s), 1 route(s)`
  与 `Content pack: 0 ids disabled/removed (schema 3, 1 content pack(s))`。
- 命令：`/chemical content routes` → `content routes: 1` 及 route 行；
  `/chemical audit content` → `content audit: ok`；`/chemical reload` 的计数包含本包的
  2 物质 / 1 反应（V21 实测同构建基线 `271 substances, 147 reactions` →
  带包 `273 substances, 148 reactions`）。`/chemical dump substance|reaction <id>` 当前的 id
  参数不接受命名空间冒号，不能查询 `examplepack:*`（参数解析限制，非加载失败）。
- 设备：`devices.json` 只由 `ExamplePack.load` 读取（`examplepack:demo_heater`），内容包加载器
  不注册设备；游戏内命令看不到它，验证见 `ExamplePackTest` 与
  `tools/logs/v21-example-headless.log`。
- 安装说明与失败诊断详见 [`pack/README.md`](pack/README.md)；V21 验证报告见
  [`../归档/阶段报告/V21-example-report.md`](../归档/阶段报告/V21-example-report.md)。

## 加载

```java
import com.chemical.content.ExamplePack;
import java.nio.file.Path;

ExamplePack.LoadedPack pack = ExamplePack.load(Path.of("docs/developers/example-pack"));
// pack.substanceIds() / deviceIds() / recipeIds() / solverId() / warnings()
```

或直接把 `content_pack.json`、`substances.json`、`reactions.json`、`routes.json` 交给游戏内
内容包加载器（根目录与 `pack/` 的 `content_pack.json` 都声明了这四类文件）；
`ExamplePackContentTest` 用真实 `ContentPack.load` 验证同一目录。单元测试见
`src/test/java/com/chemical/api/ExamplePackTest.java`。

- `ExamplePack.load` 只注册所有权与设备类型，并把配方 id 返回；反应的化学计量/动力学仍由现有
  `ContentPack` 校验。它**不会**把物质写进运行时 `SubstanceManager`，也只对 `pack.json` 声明的
  id 做本地校验；跨模组引用只记录 warning，不验证全局是否已存在。
- V17.1 起共享 `ChemicalApi.substances()` 预置 208 个内置 `chemical:*` 所有权定义（含
  `chemical:water`）；`ExamplePack.load` 再注册本包的 2 个示例物质。`devices.json` 的
  `model_id`（可选）要求模型已注册。
- 示例 `pack.json` 的 `api_version` 保持 `1.0.0`（测试断言该值；用于验证旧 API 要求仍可加载）；
  V17.1 当前 API 为 `1.1.0`，`requireCompatible(1.0.0)` 仍通过。
- 用了 `ExamplePack.load` 就不要再对同 id 调用 `SubstanceOwnership.Registry.register` 或
  `DeviceSpi.Registry.register`（同一 registry 会 `DUPLICATE_ID`）；生产模组通常不走
  `ExamplePack`，而是游戏内 `ContentPackLoader` + 自己的 common setup 注册所有权。
- **游戏内扫描范围**：mod jar 的 `data/chemical/content_pack.json`、
  `config/chemical/content_pack.json`、`config/chemical/contentpacks/<name>/content_pack.json`
  与热重载的 `config/chemical/content/`；`world/datapacks/` 不扫描。`pack.json` 是
  `ExamplePack.load` 的清单，运行时内容包加载器不会读它。可见路径、`mods.toml` 和打包方式见
  [`V17-L3-开发者指南.md`](../系统设计/V17-L3-开发者指南.md) §9。
- 跨内容包引用（例如本包的配方引用另一个模组的物质）在 `ContentPack.load` 时按
  “本包物质 + 当前全局 `SubstanceManager`”解析；被引用方必须已经 apply。游戏内加载顺序是
  模组列表顺序（`config/chemical/contentpacks/` 先于模组清单），所以请在 `mods.toml`
  用 `ordering="AFTER"` 声明对提供方模组的依赖；V17 没有公开的 preflight API（R-G6）。

## 产线与研究示例

- `line/`：完整可编译的跨模组产线示例（`FlowsheetBuilder` + `SimpleMaterialStream`/
  `SimpleInventory` + 内置 `chemical.mixer`/`chemical.pump` + addon 设备模型 + 求解器）。V17.1
  已预注册内置所有权，`extend(chemical:water)` 成功；文档同时说明 5 个内置模型的清单限制与
  所有权限制。步骤见 L3 §12，运行方式见 [`line/README.md`](line/README.md)。
- `research/`：addon 自建研究记录的最小 JSON 形状；Chemical 没有研究扩展点，加载/校验/持久化
  由 addon 自己负责。步骤与边界见 L3 §11，细节见 [`research/README.md`](research/README.md)。
- Schema 迁移与升级往返（`schema_version` 1/2/3、4+ 拒绝、`pack.json` 与 `content_pack.json`
  双文件一致）见 L3 §13。

完整契约见
[`API-CONTRACT-v1.md`](../系统设计/API-CONTRACT-v1.md)，L3 步骤见
[`V17-L3-开发者指南.md`](../系统设计/V17-L3-开发者指南.md)。
