# 整合包作者指南（Content packs / Server config / API）

> 面向整合包作者与服务器管理员，基于 **1.50.0** 代码与数据实测。
> 所有路径相对游戏目录；`config/` 与 `data/` 的语义见 [05 数据格式](05-content-schema.md)、
> [08 扩展指南](08-extending.md)。

## 适配前提

| 项 | 值 |
| --- | --- |
| Minecraft | 1.20.1 |
| Forge | 47.4.28（版本范围 `[47,)`） |
| Java | 17 |
| 客户端/服务端 | **必须同版本**（默认 `displayTest=MATCH_VERSION`；mods.toml 未声明 `clientSideOnly`） |
| 硬依赖 | 只有 Forge + Minecraft；JEI/Create 均**可选**、条件加载 |
| 可选 JEI | `jei-1.20.1-forge-15.20.0.129`（仅编译期依赖；整合包不装 JEI 也能玩） |
| 可选 Create | 仅映射层（`config/chemical/compat/create.json`），**未接入真实转速/流量**（[09 §9.2](09-changelog-and-roadmap.md)） |

## 内容包（Content pack）

### 加载位置

| 位置 | 说明 |
| --- | --- |
| `config/chemical/**` | 用户覆盖：`substances/`、`reactions/`、`apparatus/`、`rules/`、`acidity/`、`azeotropes/`、`solubility/`、`passivation/`、`indicators/`、`thermo/`、`safety.json`、`glossary/` 等（按目录/文件名合并） |
| `config/chemical/content_pack.json` | 单文件清单（v1/v2/v3/v4） |
| `config/chemical/contentpacks/<name>/content_pack.json` | 一个目录一个内容包（推荐；v2/v3/v4 的 `content` 路径相对清单目录） |
| 其他模组 jar 的 `data/chemical/content_pack.json` + 同级文件 | 整合包模组可把自己的数据打进 jar |
| **世界存档 `datapacks/`** | **不会被扫描**（[05 §5.1](05-content-schema.md)、[09 §9.2](09-changelog-and-roadmap.md)）；不要用原版数据包机制分发内容 |

### schema 版本

| 版本 | 能力 | 备注 |
| --- | --- | --- |
| v1 | `disabled` / `removed` 名单 | 删除/禁用内置内容；旧语义不变 |
| v2 | `content` 段：substances / functional_groups / reaction_templates / reactions / routes | P3.9 起 |
| v3 | v2 + ionic_reactions / electrolytes / equilibria / sandbox_templates / chains | 1.46 起；`ionic_reactions`/`equilibria` 目前只校验，无运行时消费者 |
| v4 | v3 + guides（只读玩家指南，文本为翻译键） | 1.46 起；内置实验手册 `chemical_lab_manual`；guides 只读 |

- 校验是**先全量、后原子注册**：任一引用/数值/步骤错误 → 整包拒绝，旧内容保留；报告最多 64 条。
- 当前上限为 schema 4；schema 5+ 清单被加载器拒绝并记录（不按旧格式误读）。`guides` 只读数据，不带进度/触发/网络同步字段。
- 限额：每包 ≤256 个文件、单文件 ≤1 MiB、内容条目 ≤2000。
- 删除内容后旧存档安全：容器里缺物质会标 missing，可 `/chemical vessel export|clear`。

### 热重载与诊断

| 命令 | 作用 |
| --- | --- |
| `/chemical content reload [dir]` | 从 `config/chemical/content` 或指定目录热注入；先校验再重载，失败保留现状（P3.9 已验证同进程热注入） |
| `/chemical audit content` | 报告引用缺失 |
| `/chemical content routes` | 查看内容包声明的路线 |
| 当时的本地数据审计工具 | 离线数据审计；必须 `problems=0 warnings=0` |
| `/chemical reload` | 重载数据（管理器级） |

**推荐做法**：把内容包做成一个整合包模组，jar 内放 `data/chemical/content_pack.json` + 声明的 JSON；
或放 `config/chemical/contentpacks/<name>/` 随整合包分发。不要改 `data/chemical/` 里的内置文件（会被覆盖）。

## 搜索默认关

`/chemical search` / `/chemical knowledge` 是**服务器管理员工具**（`/chemical` 根命令要求 permission 2），
默认完全离线：

配置文件 `config/chemical/search.json`：

```json
{
  "enabled": false,
  "provider": "ddg_ia",
  "endpoint": "https://api.duckduckgo.com/",
  "max_results": 5,
  "timeout_ms": 10000,
  "allow_network": false
}
```

| 字段 | 默认 | 范围/说明 |
| --- | --- | --- |
| `enabled` | `false` | 关闭时 `/chemical search <query>` 直接拒绝 |
| `allow_network` | `false` | **必须同时** `enabled=true` 且 `allow_network=true` 才会发 HTTP |
| `provider` | `ddg_ia` | 目前内置 DuckDuckGo Instant Answer 提供者 |
| `endpoint` | DuckDuckGo IA | 自建/镜像端点可改 |
| `max_results` | 5 | 1–20 |
| `timeout_ms` | 10000 | 1000–30000 |

- 请求在守护线程执行，不占服务器 tick；结果只在内存，需管理员 `/chemical knowledge adopt <index>` 才写入
  `config/chemical/knowledge.json`。
- 文件缺失/损坏会回退到上述离线默认值，不会因为坏配置自动联网。
- **整合包不要默认打开**；确需联网时在服务器侧显式开两个开关，并在包里注明。

## 服务器配置

### `config/chemical-common.toml`（COMMON，世界生成资源）

```toml
[worldgen_resources]
enabled = true
density_multiplier = 1.0
salt_ore_veins_per_chunk = 8
limestone_veins_per_chunk = 5
sulfur_ore_veins_per_chunk = 4
peat_veins_per_chunk = 4
```

| 键 | 默认 | 范围 | 说明 |
| --- | --- | --- | --- |
| `enabled` | true | 布尔 | 总开关；false 不生成任何化学资源 |
| `density_multiplier` | 1.0 | 0–8 | 乘到每个区块的矿脉数 |
| `salt_ore_veins_per_chunk` | 8 | 0–64 | 盐矿，y −16..72 |
| `limestone_veins_per_chunk` | 5 | 0–64 | 石灰岩，y −48..48 |
| `sulfur_ore_veins_per_chunk` | 4 | 0–64 | 硫矿，y −56..24 |
| `peat_veins_per_chunk` | 4 | 0–64 | 泥炭，森林/针叶林/沼泽 |

这是 COMMON 配置，改完重启；数据生成/早期 reload 阶段会回退到内置默认值。

### `config/chemical/safety.json`（安全开关与上限）

默认值来自 `data/chemical/safety/builtin.json`，可在 `config/chemical/safety.json` 整体覆盖：

| 键 | 默认 | 说明 |
| --- | --- | --- |
| `pressure_limit_kpa` | 300.0 | 超过后走超压/排气/暴鸣 |
| `enable_overpressure` | true | 超压事件总开关 |
| `enable_bumping` | true | 暴沸 |
| `enable_toxic_gas` | true | 毒性气体 |
| `enable_corrosion` | true | 腐蚀 |
| `explosion_enabled` | true | 爆炸 |
| `explosion_radius_cap` | 3.0 | **1–8**，事故不会铲平基地 |
| `preserve_explosion_drops` | true | 爆炸保留掉落物 |
| `hazards.corrosive/flammable/toxic/reactive` | enabled=true, max_level=5 | 四维危险等级上限 **0–5** |
| `toxic_classes.*` | enabled=true, max_level=5 | 7 类（corrosive_gas/asphyxiant/nerve_agent/fluoride/pulmonary_irritant/systemic_poison/unknown） |
| `infection.enabled` | true | 感染 |
| `infection.max_level` | 3 | **0–3** |
| `infection.pvp` | true | PvP 是否传播感染 |

整合包建议：需要“温和化工”的包可关 `enable_overpressure`/`explosion_enabled` 或把
`explosion_radius_cap` 调到 1；需要原样的包保持默认。

### 其他服务器侧文件

| 文件 | 用途 |
| --- | --- |
| `config/chemical/search.json` | 见上；默认关 |
| `config/chemical/knowledge.json` | 管理员 adopt 的搜索结果（自动生成） |
| `config/chemical/content_pack.json` / `contentpacks/` | 内容包 |
| `config/chemical/compat/create.json` | 可选 Create 映射开关（无 Create 不读/不崩） |
| `config/chemical-units.properties` | **客户端**单位偏好（温度/压力显示），不是服务器配置 |

## 标准 tag（整合包用）

| Tag | 内容 | 用途 |
| --- | --- | --- |
| `forge:fertilizer` | `chemical:ammonium_nitrate_fertilizer` | 通用肥料 |
| `forge:explosives` | `chemical:dynamite` | 通用爆炸物 |
| `chemical:biomass_raw` | `chemical:peat`、`chemical:straw` | 生物质原料 |
| `chemical:chemical_products` | `#forge:fertilizer`、`#forge:explosives`、`chemical:polymer_sheet`、`chemical:plastic_fuel` | 化工产品汇总 |

- 没有 `forge:dyes` 等别的通用 tag（1.50.0 实测数据目录里不存在）；需要时由整合包自己加 tag 文件。
- Tag 变更属于数据包内容，注意世界 `datapacks/` 不会被模组扫描（用 `config/chemical` 或内容包）。

## 公共 API（给附属模组，不是整合包必需）

- 稳定面：`com.chemical.api`（`ApiVersion` 1.0.0，只增不改）+ `core.*.*Api`
  （`SpeciesApi` / `StreamApi` / `FlowsheetApi` / `ThermoApi`）。
- SPI：`DeviceModelProvider`、`SpeciesApi.PropertyProvider`，通过
  `META-INF/services/...` 注册；`ApiExtensions.deviceModel(id)` 查询；provider 异常被隔离到 `ExtensionReport`。
- 代码约束：`core/**`/`api/**` 禁止引用 Minecraft（`CoreNoMinecraftTest`）；`compat.jei.*`、
  `apparatus.flowsheet.*`、`core.unitop.impl.*` 仍是实验面。
- 版本策略与扩展点详见 [08 §8.8/§8.13](08-extending.md)。

## 性能预算

| 场景 | 预算 | 实测 |
| --- | --- | --- |
| 单网络 tick | <2 ms | avg 1.32 µs / worst 19 µs |
| 20 网络 / 100 节点 | <2 ms | avg 230.07 µs / worst 1883 µs |
| 20 反应器 × 100 tick | <2 ms/tick/reactor | 20.91 µs/tick/reactor |
| 10 级精馏固定步 | P95 ≤2 ms | P95 0.448 ms |
| 6 网络固定步 | — | avg 1.0356 ms，P95 5.945 ms |

- 完整表与条件见 [07 §7.4](07-testing-and-performance.md)。
- **128 设备 / 64 组件没有实测**，只是 V5 的压测方案（V5 历史压测方案）；
  不要把 128 当架构上限，V5 目标是 1000+ 设备/20 人，尚未验证。
- 整合包如果大幅增加反应/网络规模，应先用本地数据审计/验证工具（未随仓库发布）跑基线，
  再按 V5 压测方案的方法记录。

## 已知限制（整合包相关）

- 世界 `datapacks/` 不扫描；内容必须走 `config/chemical/**` 或内容包。
- 内容包只加数据（物质/反应/模板/路线/离子等），**不加方块/物品**；新增器材仍走通用方块机制。
- Create 只有映射层，未接转速/流量。
- JEI 只有只读信息页，无槽位联动（[jei-integration](jei-integration.md)）。
- 客户端/服务端必须同版本；跨版本没有兼容承诺。
- 没有发布到公共 Maven：`build.gradle` 的 `maven-publish` 只把 jar 发到本地 `mcmodsrepo/`（MDK 示例配置）；
  附属模组目前只能编译期依赖本仓库源码/jar，或自建本地/私有仓库。

## 参考

- [05 数据格式](05-content-schema.md) · [08 扩展指南](08-extending.md) · [07 测试与性能](07-testing-and-performance.md)
- [JEI 现状](jei-integration.md) · [Ponder 章节](ponder-chapters.md) · [多语言](localization.md)
