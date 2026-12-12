# 平台质量契约落地记录（可读性 / 预算 / 压测 / 文档门禁）

> 对应 [design-platform-quality.md](../design-docs/design-platform-quality.md) §4–§6。
> 本文只写**可观测的事实与当前状态**；没做到的明确标“未做/未执行/未验证”，不写成已完成。

---

## 1. 可读性的唯一度量

**可读性 = 新人在文档指导下半天内独立完成一个扩展**（新物质 / 新危害 / 新行为三选一）。其余五类都是手段，按下表审计。

### 1.1 五类审计

| # | 类别 | 检查项 | 本轮证据 | 状态 |
| --- | --- | --- | --- | --- |
| 1 | 包边界与依赖方向 | core/sim/api 不得 import Minecraft；只许向下依赖 | 源码 grep（2026-12-13）：`sim` 0 个文件、`api` 0 个文件、`core` **1 个文件**引用 MC——`core/polymer/PolymerCatalog.java`，是 `CoreNoMinecraftTest` 里写死的唯一例外；它同时反向 import `chemistry.FormulaParser`/`chemistry.SubstanceManager` | ⚠️ 部分：1 条文档化例外未清 |
| 2 | 无魔法数字（命名常量 + 单位注释） | 公共面不得裸数字 | 未做全量复核。抽查 `MaterialRegistry`（`AMBIENT_PRESSURE_KPA`、四个 `*_HEAT_LOSS_FACTOR`）、`EffectRegistry`（`DOSE_PRECISION_G`、`MIN/MAX_LEVEL`）、`SearchConfig`（`MIN/MAX_TIMEOUT_MS`）均有命名常量；`tools/audit/perf_readability.md` §P2-8 在 1.30.0 记录过成批魔法数字，**此后未复查** | ⚠️ 无 CI 门禁 |
| 3 | 公共类注释写“解决什么问题 + 不变量 + 调用方” | 抽查公共类，三件事齐全 | 本轮抽查并补齐 5 个：`core.effect.EffectRegistry`、`core.search.SearchProvider`、`chemistry.hazard.HazardClassifier`、`chemistry.hazard.ToxicityEffects`、`chemistry.MaterialRegistry`（只改注释，逻辑零改动）；新增 5 个 `package-info.java`：`core/effect`、`core/search`、`chemistry/hazard`、`chemistry/template`、`reaction/generator`。全仓 `package-info.java` 共 8 个 | ✅ 抽查 5/5；❌ 无覆盖率自动检查 |
| 4 | 状态可变性显式 | record 不可变；可变字段在注释里声明 | 抽查的 5 个类均补了 `Mutable state` 说明（如 `EffectRegistry` 的 static 快照、`HazardClassifier` 的规则快照）；`HazardAssessment`/`ReactionFamilyTemplate`/`SearchConfig` 为不可变契约 | ⚠️ 抽查通过，未全量 |
| 5 | 自测与产品代码分离 | `com.chemical.debug` 移出主产物 | **未做**：`src/main/java/com/chemical/debug` 仍有 **29 个 .java** 与产品代码同源集（全仓 479 个 .java） | ❌ 未达标 |

### 1.2 本轮补的可读性缺口（只注释/文档，无逻辑改动）

- 5 个 `package-info.java` 统一四段式：**Problem it solves / Invariants / Dependency direction / Callers**，并显式声明 core 包“不 import MC、只向下依赖”。
- 5 个公共类注释补 `Problem:` / `Invariants:` / `Callers:` 三段，保留原说明不删。
- 验证方式：`./gradlew compileJava` — **BUILD SUCCESSFUL in 7s**（2026-12-13，`--offline`；编译告警为既有的 7 条 deprecation，不是本轮引入）。

---

## 2. 依赖方向（四层目标 vs 实测）

目标（design-platform-quality §5.3）：`sim`（纯内核）→ `core`（纯 Java 契约）→ `apparatus/chemistry`（MC 适配）→ `blockentity/client`（世界层），依赖只许向下。

实测（2026-12-13，源码 grep；箭头含义为“被上层依赖”）：

| 层 | 代表包 | MC 引用文件数 | 实测说明 |
| --- | --- | --- | --- |
| 纯内核 | `com.chemical.sim` | 0 | 只有 `reaction/OdeReactionAdapter` import `sim`（9 处），说明内核边界基本干净 |
| 纯 Java 契约 | `com.chemical.api` | 0 | 稳定 API 面 |
| 纯 Java 契约 | `com.chemical.core` | 1 | 仅 `core/polymer/PolymerCatalog.java`（`CoreNoMinecraftTest` 唯一豁免；它还 import 了 chemistry 的 2 个类 = 分层债） |
| MC 适配 | `com.chemical.chemistry`、`com.chemical.apparatus`、`com.chemical.reaction` | 允许（本层职责） | 反向 import 世界层：chemistry **13** 文件、apparatus **15** 文件、reaction **4** 文件（均按“引用 blockentity/client/command/item/menu/container/entity/block”统计）；**未逐条判定**是合法回调还是待收口债务 |
| 世界层 | `com.chemical.blockentity`、`client`、`command`、`item`、`menu`… | 允许 | 依赖向下属正常 |

**结论**：纯层（sim/core/api）没有 import 世界层；唯一 MC 例外与唯一 core→chemistry 反向引用都是同一个 `PolymerCatalog`，已被 `CoreNoMinecraftTest` 文档化豁免。适配层内部的 32 个反向引用文件**尚未裁决**，不能宣称“依赖方向已 100% 收口”。

门禁测试：`src/test/java/com/chemical/api/CoreNoMinecraftTest.java`（文本级扫描，连全限定名用法一起查）。

---

## 3. 预算表

### 3.1 统一每 tick 预算（data/chemical/quality/budgets.json）

数据文件已落地：`src/main/resources/data/chemical/quality/budgets.json`，由 `chemistry.quality.BudgetRegistry` 读取、`BudgetGovernor` 执行。

| 字段 | 值 | 含义 |
| --- | --- | --- |
| `total_max_ms_per_tick` | 2.0 | 全服共享的每 tick 预算（毫秒） |
| `systems.puddle.max_ms_per_tick` | 0.20 | 水坑系统 |
| `systems.explosion.max_ms_per_tick` | 0.15 | 爆炸系统 |
| `systems.reaction.max_ms_per_tick` | 0.50 | 反应系统 |
| `systems.hazard.max_ms_per_tick` | 0.20 | 危害系统 |
| `systems.generator.max_ms_per_tick` | 0.30 | 生成/提案系统 |
| `systems.network.max_ms_per_tick` | 0.40 | 管网调度系统 |
| `degrade_after_ticks` | 20 | 连续超预算多少次后降级 |
| `degrade_factor` | 0.5 | 配置项，`BudgetGovernor` 暴露并在 `/chemical budgets` 显示；**当前没有系统按此比例缩放工作**（见下） |

降级规则：连续 `degrade_after_ticks` 次超预算 → 该系统被标记为 degraded；恢复窗口同样按样本数。`degrade_factor` 目前只是配置/展示值——**puddle 的降级是硬跳过额外效果**（不伤害/不腐蚀/不点燃/不中毒，只保留无害的寿命记账），不是“乘 0.5”。缺文件/缺字段/坏 JSON 回落内置默认，不抛异常；`max_ms_per_tick=0` 表示只测量不降级；未知系统忽略并告警；`reload` 失败保留上一份良好表。

**接入状态（截至本文写作）**：

| 系统 | 测量/降级已接入 | 证据 |
| --- | --- | --- |
| network | ✅ `recordNanos` | `apparatus/network/NetworkScheduler.java` |
| puddle | ✅ `recordNanos` + `isDegraded` 跳过额外效果 | `block/PuddleBlock.java` |
| explosion | ✅ `recordNanos`；降级时**不延迟一 tick**：`scheduleTick` 只调 `Block#tick`，没有方块会从 tick 钩子重入 `detonate`，会静默丢失爆炸；代码注释说明这是设计允许的回退（只测量/报告） | `chemistry/ExplosionSafety.java` |
| reaction / hazard / generator | ❌ 只有预算行，尚无 `recordNanos` 调用 | 全仓 grep 仅 network/puddle/explosion 三处 |

命令：`/chemical budgets` 打印每系统预算与当前降级状态。**验证状态（已复跑）**：预算代码在 `df18ec2`；JUnit **1396/0**、SELFTEST **2357+29/0**；`reaction`/`hazard`/`generator` 仍只有预算行与 Governor API，无 `recordNanos` 调用点；`explosion` 只测量、不做延迟降级（`scheduleTick` 无法安全重入 detonate）。

### 3.2 场景预算与历史实测（引用，不重跑）

来自 `tools/benchmark/stress-128.md` §“现有预算”与 [07 测试与性能](07-testing-and-performance.md) §7.4：

| 场景 | 预算 | 历史实测 |
| --- | --- | --- |
| RK4 单步 | < 5 µs | 0.58 µs |
| 单网络 tick | < 2 ms | avg 1.32 µs / worst 19 µs |
| 20 网络 / 100 节点 | < 2 ms | avg 230.07 µs / worst 1883 µs |
| 20 反应器 × 100 tick | < 2 ms/tick/reactor | 20.91 µs/tick/reactor |
| 10 级精馏固定步 | ≤ 2 ms（P95） | P95 0.448 ms（avg 0.3036 ms） |
| 6 网络固定步 | —（无门禁） | n=720，avg 1.0356 ms，P95 5.945 ms |
| 全服 2 h soak MSPT | —（观测） | 0.652 ms（1.40.0 P3.9 2 h） |

这些预算是**特定场景**，不是“更多设备一定通过”的充分条件。

---

## 4. 1000 设备压测：方法（当前未执行）

### 4.1 为什么有这条线

design-platform-quality §4 的弹性验收 + V5 5.5 的“1000+ 设备 / 20 人”目标。当前最大在库规模实测是 **20 网络 / 100 节点**（`NetworkSelfTest.scaleBudget`），128 设备的方案 `tools/benchmark/stress-128.md` 也**未执行**；1000 设备没有任何实测数据。

### 4.2 方法（供后续执行）

1. **规模定义**：20 条独立产线 × 50 设备 = 1000 设备（每线含原料罐、泵、换热器、反应器/单元操作、产品罐）；8–20 条线互不连通，避免单网络节点上限与重叠合并干扰。每线单独 `flowsheet commit true`。
2. **环境**：专用服务器（无客户端），Forge 47.4.28 + Java 17，堆 6–8 GB，固定种子，独立世界；先 `jcmd` 记录基线 GC/堆。
3. **预热**：全部产线 commit 后跑 5 分钟（JIT/缓存/稳态），期间不采样。
4. **采样**：稳态后连续 10 分钟，记录：TPS/MSPT 的 P50/P95/P99/max；每线 `flowsheet report` 的 iterations/residual；`jcmd <pid> GC.heap_info` + GC 日志；`[PERF]` 行；每系统预算消耗（`/chemical budgets`）。若加 20 个模拟玩家，同时记录网络包量与区块加载。
5. **通过条件**：TPS 20 不掉（无 tick 超时）；MSPT P95 在场景预算内且全服预算 2 ms 不被单个系统长期吃满；无崩溃/无 NaN/Inf/无持续 GC 停顿；保存→重启→重进后 20 条线全部恢复且 `CONVERGED`。
6. **证据**：日志放 `tools/logs/stress-1000/`（`tools/logs/` 已被 `.gitignore` 忽略）；结果回填本文与 `tools/benchmark/` 的方案文件；没有实测就保持“未执行”。

### 4.3 当前状态

| 剧本 | 状态 |
| --- | --- |
| 1000 设备 / 20 线 | **未执行**，无数据 |
| 128 设备 / 64 组件（stress-128.md） | **未执行**，方案已有 |
| design §4 弹性剧本（100 酸坑 + 50 网络 + 连续爆炸） | **未执行** |
| 20 网络 / 100 节点 | 已测（见 §3.2） |

不把 128/1000 写成架构上限：它们只是压力探针，失败先查场景构造与实现，不直接下“模组最多支持多少”的结论。

---

## 5. 文档门禁

### 5.1 合并前清单（每功能）

1. **L1 玩家层**：`docs/player-guide-v1-v6.md` 有“是什么 + 怎么用”，无开发术语、无制作步骤与产出比例内容；
2. **L2 数据层**：`docs/data-pack-v1-v6.md` 有新字段一行说明 + 可运行 JSON 示例；
3. **L3 开发层**：`docs/dev-extend-v1-v6.md` 有 API/SPI 示例，且与真实类名/签名一致；
4. `docs/README.md` 索引已更新（四份新文档各一行）；
5. 阶段报告末尾有可读性自查、性能数字（未重跑要标注）、文档清单；
6. 示例 JSON 可解析、相对链接可解析、无受限物品/制作步骤内容。

### 5.2 当前执行方式与工具现实

- **CI 现状**：`.github/workflows/ci.yml` 跑 build/test + `tools/audit_data.py` + `tools/jar_audit.py`；**没有**文档存在性/链接/敏感词检查。release.yml 同。
- **门禁状态**：清单目前靠人工执行（本文即记录）；**未自动化**。下一步可加一个 `tools/audit_docs.py`：解析 `docs/*.md` 相对链接、校验四份文档存在、扫描敏感词与 JSON 代码块；未做。
- 写作纪律（design §6.4）：每功能合入必须带对应层文档，术语首次出现给中英对照。“没有文档不合并”目前是评审约定，不是 CI 强制。

### 5.3 本轮（2026-12-13）实际检查结果

| 检查 | 结果 |
| --- | --- |
| 新文档 JSON 示例（8 个代码块） | 全部 `json.loads` 通过：**8/8** |
| 相对链接 | 四份新文档 + `docs/README.md` 共 **120** 个相对链接，缺失 **0** |
| 受限内容词表（危险品获取/制作步骤/产出比例等） | 四份新文档命中 **0**（`player-guide`/`data-pack`/`dev-extend`/`quality-platform`） |
| `compileJava` | BUILD SUCCESSFUL（7s，`--offline`；既有 7 条 deprecation 告警，非本轮引入） |
| JUnit / SELFTEST / soak | JUnit **1396 / 0**、SELFTEST **2357 + 29 walkthroughs / 0 FAIL**（2026-12-13 预算任务实跑；本作者复跑 3 个新增测试类 BUILD SUCCESSFUL 10s）；2 h soak **未重跑**（历史 0.652 ms，1.40.0） |

---

## 6. 新人半天演练（≤ 4 小时）

目标：不碰仿真内核，按文档从零加一个**新物质 + 一条反应 + 一条危害规则**，并看懂四层文档怎么分工。

| 时段 | 动作 | 验收 |
| --- | --- | --- |
| 0:00–0:20 | 读 [L1 玩家手册](player-guide-v1-v6.md) §1–§3；读 [02 架构](02-architecture.md) §2.1 分层 | 能说出“数据 → 注册表 → sim/core → 适配 → 世界层”的方向 |
| 0:20–1:00 | 按 [05 §5.2](05-content-schema.md#52-物质substance) 写一个新物质 JSON（id/formula/state/density/molar_mass/flags） | `python tools/audit_data.py` 的 substances 计数 +1、problems=0 |
| 1:00–1:40 | 按 [05 §5.3](05-content-schema.md#53-反应reaction) 加一条 ODE 反应（`kinetics.solver=ode`，inputs/outputs 克数 > 0） | 同上：reactions 计数 +1；`/chemical audit content` 无报错 |
| 1:40–2:20 | 按 [L2 §1](data-pack-v1-v6.md) 给新物质写一条 `rules.json` 规则（或手写 hazards.json 覆盖） | `/chemical dump substance <id>` 能看到四维等级不再是 UNKNOWN |
| 2:20–3:00 | 按 [L3 §2](dev-extend-v1-v6.md) 用 `HazardClassifier.applyRulesJson` 在测试里断言一次分类 | `./gradlew test --tests "com.chemical.chemistry.hazard.HazardClassifierTest"` 绿 |
| 3:00–3:30 | 把新文件挂到内容包：`config/chemical/contentpacks/demo/content_pack.json`（schema 2，见 [05 §5.7.2](05-content-schema.md#572-v2-清单p39)） | 重启服务器后物质/反应存在；删包重启后干净回退 |
| 3:30–4:00 | 自查：三份文档各补 1 行你踩到的坑；报告写“未验证项” | 第二个人按你补的文档能在 30 分钟内复现 |

**计时判定**：≤ 4 小时 = 可读性达标；> 4 小时先改文档（把坑写进 L1/L2/L3），不要先改代码。

---

## 7. 未做 / 未验证（汇总）

- 五类审计只做了抽查与源码 grep，**没有全量自动化**；魔法数字、状态可变性没有 CI 检查。
- `com.chemical.debug`（29 文件）仍在主源集，未分离。
- 适配层 32 个文件的反向引用未逐条裁决；`PolymerCatalog` 例外未清。
- 预算表：reaction/hazard/generator 三系统**未接入**；explosion 只测量、无延迟降级（puddle 为硬跳过额外效果）；预算 JUnit **1396/0**、SELFTEST **2357+29/0** 已实跑，soak 未跑。
- 1000/128/弹性剧本**均未执行**；性能数字全部引自历史基线。
- 文档门禁**未自动化**；javadoc 发布**未配置**；SPI 家族（约 8 个）只落地 2 个（`DeviceModelProvider`/`PropertyProvider`），其余是类 API 或不存在。
