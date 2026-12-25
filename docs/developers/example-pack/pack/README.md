# Chemical 示例内容包 0.1.0（chemical_examplepack）

适用于 Minecraft 1.20.1 / Forge 47.4.28+ / Chemical 0.0.1-alpha，内容包 schema 3
（当前 `content_pack.json` 上限为 4；schema 4 只新增只读 `guides`，本示例保持 schema 3）。
只演示示例冷却液 `C3H8O2` 的液相→气相汽化，不是危险物质合成指南。

本目录（`docs/developers/example-pack/pack/`）是安装源；示例包源文件保留在此，发布 zip 由本地打包、
不随仓库发布（解压后顶层目录为 `chemical_examplepack/`）。

## 文件

| 文件 | 内容 | 谁读取 |
| --- | --- | --- |
| `content_pack.json` | schema 3 清单；`content` 声明 `substances.json`、`reactions.json`、`routes.json` | 游戏内 `ContentPackLoader` |
| `substances.json` | `examplepack:demo_coolant`（液体）、`examplepack:demo_coolant_vapor`（气体），均 `C3H8O2` | `ContentPackLoader` / `ExamplePack.load` |
| `reactions.json` | `examplepack:demo_coolant_vaporization`：76.09 g 液相 → 76.09 g 气相，REACTOR，80..200 °C，200 ticks，ODE 动力学 | `ContentPackLoader` / `ExamplePack.load` |
| `routes.json` | `examplepack:demo_coolant_route`：raw `examplepack:demo_coolant`，step `examplepack:demo_coolant_vaporization`，target `examplepack:demo_coolant_vapor` | `ContentPackLoader` |
| `devices.json` | 设备描述 `examplepack:demo_heater`（两个 LIQUID 端口） | **仅** `ExamplePack.load`（Java API/headless） |
| `pack.json` | `ExamplePack.load` 清单：`pack_id=chemical_examplepack`、`owner=examplepack`、`api_version=1.0.0`、schema 3 | **仅** `ExamplePack.load` |
| `pack.mcmeta` | 1.20.1 数据包元数据（`pack_format` 15）；供数据包形态与工具识别，内容包加载不校验它 | 数据包工具 / Vanilla |
| `README.md` | 本文件 | 人 |

## 安装（推荐：启动时加载）

把本目录（或本地打包后的 zip 解压结果）放到游戏或服务端的 `config/chemical/contentpacks/` 下，使文件位于：

- 单人：`.minecraft/config/chemical/contentpacks/chemical_examplepack/content_pack.json`
- 专用服务端：`<server>/config/chemical/contentpacks/chemical_examplepack/content_pack.json`
- 开发 `gradlew runServer`/`runClient`：`run/config/chemical/contentpacks/chemical_examplepack/content_pack.json`

`content_pack.json` 必须直接在 `chemical_examplepack/` 目录下，不要多套一层
（`chemical_examplepack/chemical_examplepack/...` 不会被识别）。目录名就是日志里的
pack id；使用 `chemical_examplepack` 可与 `pack.json` 的 `pack_id` 保持一致。

重启游戏/服务端，或在有权限（等级 2）时执行 `/chemical reload` 重新扫描 `contentpacks`。
模组加载阶段以及服务端启动、重载时，日志应出现：

```text
Content pack applied: applied pack 'chemical_examplepack' (schema 3): 2 substance(s), 0 pattern(s), 0 template(s), 1 reaction(s), 1 route(s)
Content pack: 0 ids disabled/removed (schema 3, 1 content pack(s))
```

## 安装（可选：热重载，不持久）

把本目录复制到 `<gameDir>/config/chemical/content/chemical_examplepack/`（同样要求
`content_pack.json` 在目录根），然后执行：

```text
/chemical content reload
```

期望输出（V21 实测）：

```text
content reload: 1 pack(s), 2 substance(s), 1 reaction(s), 0 group(s), 0 template(s), 1 route(s), removed=0 from <绝对路径>
```

说明：

- `config/chemical/content/` 不在启动扫描范围。热注入的内容在重启或 `/chemical reload`
  后会消失，需要重新执行 `content reload`；需要持久安装请用上面的 `contentpacks`。
- 不要把同一个包同时放进 `contentpacks/` 和 `content/`：重复 id 会在应用时报
  `already registered`。
- 该目录不存在时会得到
  `content reload failed: <dir>` / `content directory not found: <dir>`，先创建目录。

## 不要放的位置

- **`world/datapacks/`（存档或服务端世界的 `datapacks/`）： Chemical 不扫描。**
  Vanilla 会识别数据包（V21 实测服务端日志有
  `Found new data pack file/chemical_examplepack, loading it automatically`），但 Chemical
  的 `ContentPackLoader` 只扫描 mod jar 的 `data/chemical/` 与 `config/chemical/`，日志仍是
  `Content pack: 0 ids disabled/removed (schema 3, 0 content pack(s))`，
  `/chemical content routes` 返回 `no content-pack routes loaded`，物质不在运行时表中。
  依据：`docs/05-content-schema.md`（“世界存档的 datapacks/ 不会被扫描”）与
`docs/developers/V17-L3-开发者指南.md` §9.4。
- **`mods/`：本示例包（目录或本地打包的 zip）不是 Forge 模组。** 它没有 `META-INF/mods.toml` 和 `@Mod` 主类，放进
  `mods/` 不会被加载。addon 需要的结构是：jar 根有 `META-INF/mods.toml`（依赖 `chemical`，
  `ordering="AFTER"`）、一个 `@Mod` 类，以及 `data/chemical/content_pack.json` 和它声明的相对
  文件；见 V17-L3 §9.1–§9.5。
- **设备不在运行时内容包里。** `ContentPackLoader` 的 `content` 段没有 `devices` 类型；
  `devices.json` 只被 `ExamplePack.load` 解析为 `DeviceSpi.Descriptor`。因此
  `examplepack:demo_heater` 只在 Java/headless 路径可见，游戏内命令不会显示它。

## 验证命令与期望输出

命令需要权限等级 2（RCON 控制台为 4）。V21 在 `gradlew runServer` + RCON 上实测：

| 命令 | 期望输出（节选） |
| --- | --- |
| `/chemical content routes` | `content routes: 1` 和 `route examplepack:demo_coolant_route target=examplepack:demo_coolant_vapor raw=[examplepack:demo_coolant] steps=[examplepack:demo_coolant_vaporization]` |
| `/chemical audit content` | `content audit: ok` |
| `/chemical reload` | `reloaded data tables: 273 substances, 148 reactions, 8 drug dimensions, 6 tick budgets`（同一构建、未装本包时基线为 `271 substances, 147 reactions`，差值即本包的 2 个物质、1 条反应） |

已知命令限制：`/chemical dump substance <id>` 与 `/chemical dump reaction <id>` 的 id 参数是
`StringArgumentType.word()`，不接受命名空间里的冒号。对 `examplepack:demo_coolant` 会得到
`Expected whitespace to end one argument`——这是参数解析限制，不是包加载失败。当前版本请用
`/chemical content routes`、`/chemical audit content`、`/chemical reload` 计数，或 headless
探针确认运行时表（见下）。

## Headless / Java API

```java
ContentPack pack = ContentPack.load(Path.of("docs/developers/example-pack/pack"));
ContentPackLoadReport report = pack.apply(); // 2 substances / 1 reaction / 1 route
ExamplePack.LoadedPack loaded = ExamplePack.load(Path.of("docs/developers/example-pack/pack"));
// loaded.deviceIds() == [examplepack:demo_heater]
```

V21 的 headless 探针与服务端证据保存在本地（未随仓库发布）。

## 失败诊断

| 现象 | 原因 / 处理 |
| --- | --- |
| 日志 `Content pack: 0 ids disabled/removed (schema 3, 0 content pack(s))` | 清单不在扫描位置：确认在 `config/chemical/contentpacks/<目录>/content_pack.json`（直接子目录，不能多套一层）；mods/ 或 world/datapacks/ 不会生效 |
| 日志 `Rejected content pack <dir>: missing content_pack.json in <dir>` | 该目录根没有 `content_pack.json`，或 zip 解压出了多余的顶层目录 |
| 日志 `Rejected content pack ...` 带 schema/路径/引用错误 | 内容校验失败；按问题行修正 JSON。schema 5+ 会被拒绝（schema 4 只新增只读 `guides`）；清单路径不得是绝对路径或含 `..` |
| `/chemical content routes` 返回 `no content-pack routes loaded` | 包未应用；先确认上面的启动日志。若只装了本包且检查命令时机早于加载，重试或重启 |
| `/chemical content reload` 返回 `content directory not found` | 先创建 `config/chemical/content/` 并放入 `chemical_examplepack/` |
| 应用时报 `substance '...' is already registered` / `reaction '...' is already registered` | 同一 id 被重复安装（例如 `contentpacks` 与 `content` 各放一份，或与其他包冲突）；只保留一份 |
| `/chemical dump substance examplepack:demo_coolant` 报 `Expected whitespace to end one argument` | 命令参数不接受冒号（本构建已知限制），不代表包失败；改用 `content routes` / `reload` 计数 |
| 放进 `mods/` 无任何反应或加载错误 | 本示例包不是 Forge 模组；按上文用 `config/chemical/contentpacks/`，或另做真正的 addon jar |

## 安全与版本

- 示例仅使用 `solvent` 标签且不含毒性/易燃/爆炸标志的虚构冷却液，不做危险合成指南。
- `pack.json` 的 `api_version` 保持 `1.0.0`（兼容性示例）；当前 API 为 `1.1.0`，仍可通过
  `requireCompatible(1.0.0)`。本示例内容包 schema 为 3。
- 当前清单上限为 schema 4；`ExamplePack.load` 按版本接受 schema 4，但仍只解析
  substances/reactions（guides 支持后续）。schema 5+ 才会被拒绝。
