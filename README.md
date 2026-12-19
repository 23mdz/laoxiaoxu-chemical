# Chemical

### !目前处于ALPHA阶段，玩法和bug尚未完善

> 在 Minecraft 里做化学实验：烧杯、烧瓶、加热、冷却、蒸馏、结晶，最后搭出能连续运行的产线。

**当前版本：`chemical-0.0.1-alpha`** · Minecraft 1.20.1 · Forge 47.4.28 · Java 17

> 说明：`0.0.1-alpha` 是对外发布版本号；文档中的 V1–V7/V9 是内部里程碑编号，**内部里程碑编号 ≠ 对外版本号**。

## 这是什么

Chemical 是一个 **Forge 1.20.1 的化学实验模组**。

你把真实物质倒进玻璃仪器，控制温度和压力。它们会按化学规律反应、蒸馏、结晶。
后面还能用泵、管道、CSTR、精馏塔搭**连续产线**，用 PID 控制器自动保温。

它不要求你懂化学。第一个实验只需要：烧杯、水、盐、加热套。

![反应釜界面](tools/gui_test/evidence/p39/ui-fix/reactor-basic-real2.png)

> 截图在本地 `tools/gui_test/evidence/`（该目录被 `.gitignore` 忽略，不随仓库发布）；
> 截图说明见 [P3.9 报告](docs/p3/p3.9-report.md)。

## 能做什么

- **玻璃仪器**：99 件器材，烧杯/烧瓶/试管/冷凝管/分液漏斗/滴定管/研钵/天平，60 件可放置。
- **真实物质**：208 种物质，有密度、摩尔质量、熔沸点、颜色、危险性。
- **化学反应**：137 条反应/操作，包括酯化、皂化、硝化、氧化、发酵、聚合、沉淀、电解、燃烧。
- **连续设备**：15 个流程方块：CSTR、闪蒸罐、换热器、储罐、加热器、PFR、萃取器、结晶器、干燥器、精馏塔，以及 P4 的压缩机、吸收塔、气体分离、焙烧炉、电解槽。
- **自动控制**：泵、管道、红石、温度计开关、PID 过程控制器。
- **生存内容**：盐/石灰/硫、生物质、塑料三条链；聚合物产品可做设备、建材、回收。
- **多方块**：`chemical:multiblock_controller` 控制器 + 数据驱动图案（`data/<namespace>/multiblocks/*.json`）：大型反应器（5×5×6，17,500 mL）与多级精馏塔（3×7×3，8,500 mL / 22 板）；菜单可组装/拆解/切换图案/只读检查，并显示成熟度、端口与诊断；拆块保留内容物、补块自动恢复；JEI 图案页与手册 5.4/5.5 页提供引导。
- **教学**：实验手册（Guide 5 章 20 页 + Ponder 3 章 17 步动画）、反应路线浏览器、流股表、拓扑叠加。

## 安装

1. 准备 **Minecraft 1.20.1 Java 版** 和 **Forge 47.4.28**。
2. 用 HMCL：安装 1.20.1 → 安装 Forge 47.4.28 → 打开游戏目录。
3. 把 **`chemical-0.0.1-alpha.jar`** 放进 `.minecraft/mods`。
4. 启动器选择 **Forge 1.20.1** 启动。
5. 主菜单 → Mods 里看到 `Chemical 0.0.1-alpha` 就装好了。

Java 17 是 Forge 1.20.1 的要求。客户端和服务端要装**同一版本**。

## 5 分钟体验

> 需要创造模式 + 开启作弊（单人创建世界时勾选“允许作弊”）。

1. 进入世界，打开创造物品栏 → **“化学”** 标签。
2. 拿：烧杯、试剂瓶、温度计、电加热套。
3. 手持空烧杯，输入 `/chemical give substance water 200`，右击地面放下。
4. 手持空试剂瓶，输入 `/chemical give substance sodium_chloride 20`。
5. 手持盐瓶右击烧杯，把盐倒进去。
6. 加热套放烧杯正下方；右击加热套，设 `60 °C`、`600 W`。
7. 空手右击烧杯，看温度上升、内容物出现水和氯化钠。

更完整的图文步骤（含失败排查）见 **[00 新手入门](docs/00-新手入门.md)**。

## 常用操作

| 你想做什么 | 怎么做 |
| --- | --- |
| 放置/打开 | 手持物品右击地面；空手右击容器打开界面 |
| 倒一部分 | **Shift + 右击** 目标容器，拖动滑杆 |
| 安装附件 | 手持温度计/冷凝管/漏斗右击容器 |
| 密封/拆附件 | **Shift + 空手** 右击容器 |
| 机器设置 | 空手或配置手杖右击加热套/搅拌器 |
| 多方块控制器 | 空手右击未成型控制器打开组装菜单；成型后空手右击打开过程菜单；潜行右击或配置手杖打开多方块菜单 |
| 流程拓扑叠加 | 按 **B** |
| 流股表 | 反应器 **S** 按钮 / 连续设备 **Streams** 按钮 / `/chemical balance ui` |
| 查配方 | 装 JEI 后按 `R` / `U`；不装也能玩 |

**按键说明**：本模组没有 F/G 默认绑定。唯一全局键是 `B`（流程拓扑叠加）。
界面内：流股表 `R` 刷新、`A` 基础/高级、`B` 叠加、`Esc` 关闭。

## 界面速览

| 界面 | 怎么打开 | 看什么 |
| --- | --- | --- |
| 反应器 `ReactorScreen` | 空手/配置手杖右击容器 | 温度、压力、pH、内容物、反应速率、通道、滴加、冷却、温度计 |
| 连续设备 `ProcessScreen` | 空手/配置手杖右击连续设备 | 温度/压力/热负荷/UA/段数/回流比；metrics；diagnostics；Streams |
| 流股表 `StreamTableScreen` | 反应器 **S** / 设备 **Streams** / `/chemical balance ui` | Streams/Devices/Balance 三页；`R/A/B/Esc` |
| 拓扑叠加 `TopologyOverlay` | 按 **B** | 设备状态、关键流股、诊断数；上限 12 设备/6 流股 |
| 过程控制器 `ControllerScreen` | 右击 `chemical:controller` | PV/SP/OUT、Kp/Ki/Kd、AUTO/MANUAL、趋势、故障确认 |
| 多方块 `MultiblockScreen` | 空手右击未成型控制器 / 成型后潜行右击或配置手杖 | 状态、成熟度、尺寸、端口、容量/板数、诊断（最多 32 条，带世界坐标）；组装/拆解/下一个图案/只读检查；滚轮翻诊断 |
| 实验手册 `GuideScreen` | 右击 `chemical:lab_manual` | 5 章 20 页；方向键翻页；粒子预览；Routes |

截图：[PID 控制器](tools/gui_test/evidence/p39/ui-fix/controller-fixed-real.png)、
[拓扑叠加](tools/gui_test/evidence/p39/ui-fix/overlay-fixed-real.png)、
[流股表](tools/gui_test/evidence/p39/11-stream-streams-basic.png)。

## 10 个小实验

由易到难，每个都有“点哪里、看到什么、失败怎么办”，完整版在 [00 新手入门](docs/00-新手入门.md)。

| # | 实验 | 你练什么 |
| --- | --- | --- |
| 1 | 水 + 盐，加热到 60 °C | 装液、测温、加热套 |
| 2 | 研钵研磨后再溶解 | 研磨、固体处理 |
| 3 | 天平称量 | 质量/体积/种类读数 |
| 4 | 酸碱中和 + 酚酞 | pH、放热、指示剂 |
| 5 | 氯化银白色沉淀 | 沉淀反应、产物 |
| 6 | 碳酸钙 + 盐酸制 CO₂ | 气泡、气体泄漏 |
| 7 | 加热 80 °C 后夹套冷却 | 温度曲线、冷却夹套 |
| 8 | 蒸馏乙醇 | 蒸馏头、冷凝管、接收瓶 |
| 9 | 酯化制乙酸乙酯 | 可逆反应、回流 |
| 10 | PID 自动恒温 40 °C | 控制器、红石、趋势 |

## 截图与文档

- 新手入口：[docs/00-新手入门.md](docs/00-新手入门.md)
- 全部文档索引：[docs/README.md](docs/README.md)
- 玩法与仪器：[docs/06-gameplay-and-instruments.md](docs/06-gameplay-and-instruments.md)
- 示例剧本：[docs/10-thermal-demo.md](docs/10-thermal-demo.md)
- 连续产线：[docs/11-p3-flowsheet.md](docs/11-p3-flowsheet.md)
- 趋势/PID/流股表：[docs/14-p3.8-visualization.md](docs/14-p3.8-visualization.md)
- 生存经济：[docs/13-p3.7-economy.md](docs/13-p3.7-economy.md)
- P3.9 最终报告：[docs/p3/p3.9-report.md](docs/p3/p3.9-report.md)

> 截图都在本地 `tools/gui_test/evidence/**`（`.gitignore`，不随仓库发布）；
> 对应的操作记录与验收结论见 `docs/p3/`。

## 技术细节（开发者 / 数据包作者）

- 99 pieces of data-driven laboratory apparatus (test tubes, flasks, burettes, condensers, funnels, balances, electrolysis cell, ...); every container is placeable, plus 10 continuous process blocks (P3.4: CSTR, vacuum flash drum, heat exchanger, process tank, inline heater; P3.5: PFR, extractor, crystalliser, dryer, equilibrium distillation column) with original models/textures and live ProcessScreen metrics; P4.2 adds process_compressor, process_absorber, process_gas_separation, process_roaster and process_electrolyzer with ProcessScreen controls
- 208 chemistry-aware substances (solid / liquid / gas, density, molar mass, melting/boiling points, hazards)
- 137 realistic reactions/operations (130 continuous ODE reactions + 7 unit operations, including **13 multi-channel reaction systems with 28 channels**) gated by assay (purity), temperature, pressure and vessel flags: esterification (reversible, acid hydrolysis is its reverse step), transesterification, Claisen condensation, peptide bonds, soap making, oxidation, fermentation, halogenation, elimination/hydrolysis, nitration, sulfonation, Friedel-Crafts alkylation/acylation, reductions, Kolbe-Schmitt, iodometry, polymerisation, precipitation (solubility rules), metal displacement, electrolysis and refining, thermal decomposition, gas generation, combustion, precipitations, aqua regia, contact-process sulfuric acid, lime chemistry, distillation, staged distillation, reflux, fractional distillation, filtration, extraction, dissolution and cooling crystallisation
- **Chemistry is always continuous ODE now** (P2): the legacy one-shot settlement engine is gone; every stoichiometric reaction must declare `kinetics.solver = "ode"` and is integrated together with the others in the vessel. Unit operations keep a separate duration beat
- **Catalyst deactivation**: catalysts act as a rate-law concentration and decay first-order (298.15 K anchored; `deactivation_rate_per_s` / `deactivation_energy_kj_per_mol` / `rate_order`), so high-temperature runs slowly lose activity until more catalyst is added
- **Pressure coupling**: gas species use the dimensionless activity `a_i = x_i P / P0`; the gas pressure is always included and the compressor adds +200 kPa on top. Pressurising shifts gas equilibria the Le Chatelier way (3A->B conversion 0.50/0.70/0.83 at 0/100/300 kPa; A->2B 0.30/0.22/0.16)
- **Flowsheet production line (P3.4)**: `com.chemical.core` gives species/thermo/stream/flowsheet/unitop as pure-Java contracts; a PortGraph compiler, sequential solver (Wegstein recycle, damped Newton multi-loop) and a fixed 0.5 s scheduler drive five continuous blocks (CSTR, vacuum flash drum, shell-and-tube heat exchanger, process tank, inline heater). The first complete line (ethanol + acetic acid -> ethyl acetate) reaches **92.76 wt%** product purity in the two-stage automated acceptance run (8-block GUI line: 86.19 wt%), with recycle on/off comparison, element conservation, determinism and save/reload. `/chemical flowsheet` and `/chemical stream` expose topology/streams; `chemical:protective_coating` (iron + 10 g ethyl acetate) gates the flash drum and heat exchanger recipes
- **P3.5 thermodynamics tier 2**: NRTL activity coefficients (`tau_ij = a_ij + b_ij/T`, asymmetric), gamma-phi bubble/dew/flash/azeotrope with **phi = 1 stated explicitly**, four binary pairs (water-ethanol fitted with 3 independent validation points + the azeotrope, benzene-toluene ideal baseline, water-acetic acid provisional estimate, ethanol-ethyl acetate azeotrope anchor) and a solubility data set (NaCl, KNO3, sucrose). Missing pairs/ranges fail explicitly; the ideal fallback is a separately named API that returns a warning
- **P3.5 unit operations**: tubular PFR (tanks-in-series, 1-100 segments; 100 segments within 0.183 % of the analytic PFR), CMO equilibrium-stage distillation (total condenser + independent equilibrium reboiler, Wang-Henke; standard case **xD = 0.759347, xB = 0.216384**, D\* = 0.154 mol/s, Qc/Qr = -18.152/+18.485 kW, energy residual 1.64 %), cross-current extraction, cooling/evaporative crystallisation and convective drying. The frozen distillation design is **design-limited** (xD < 0.80 target; interim D\*), documented honestly rather than tuned
- **P3.5 performance**: 10-stage distillation fixed step **P95 0.448 ms** (was 15.324 ms) on the dedicated server, 20 reactors **20.91 us/tick/reactor**; the pump through-flow mass bug (extractor 120 s drift -989.5 g -> 0 g) and the crystalliser dt unit bug are fixed
- **P3.6 molecular-graph sandbox**: 25 registered structures and 28 substances with functional-group tags; deterministic canonical graph keys (Kekule aromatic normalisation), valence/element/mass/charge checks, JSON/builder-extensible functional-group subgraph matching, reusable `ReactionTemplate`s (aromatic chlorination, alkene hydrogenation, alcohol dehydration) and `MolecularGraphTransformation` that maps products onto registered species (unregistered products expose no fabricated properties)
- **P3.6 reaction channels**: the same substrate can run several channels with independent stoichiometry, kinetics, enthalpy, catalysts and conditions (solvent, pH, functional groups, temperature, catalyst activity, poisons/regeneration, phase). All eligible channels are integrated in the same ODE network, so the product distribution follows the rates - there is no fixed selectivity. Channel-level rates/cumulative product/activity are shown in the reactor screen (basic/advanced tiers) and by `/chemical vessel channels`
- **P3.6 route discovery**: `RouteBrowser` computes multi-step routes from the live reaction network (including channels and reverse steps), never from a fixed list; `/chemical routes <target> [maxSteps]`, an optional JEI "Reaction Routes" category, and a client route screen reached from the lab manual. Conditions/catalysts/intermediates are listed per step; route counts are bounded and marked `truncated` when capped
- **P3.7-1 resource worldgen (also shipped in 1.37.0)**: salt ore/rock salt, limestone, sulfur ore and peat blocks generate in the overworld; raw materials and preprocessing chains (salt -> brine/salt, limestone -> CaO/CO2, sulfur -> SO2/H2SO4 feedstock, biomass -> sugar/ethanol feedstock) close the survival entry loop
- **P3.7 polymers and the survival economy**: a pure-Java polymer descriptor model (PE/PS: DP/PDI, model Mn/Mw, Tg, density, mechanics, processing, recycling) plus ten product items and a placeable insulation block; nine alternative machine/building recipes consume the products, and three closed recycling loops (mechanical regrind, pyrolysis fuel, PS solvent recovery) are mass/element exact. `SurvivalEconomySelfTest` closes three full chains on a real server: biomass -> ethanol -> ethyl acetate -> coating, salt/limestone/sulfur -> brine/salt/CaO/SO2/H2SO4/HCl, and ethanol -> ethene -> polyethylene (800.0 g) -> products/recycling (**303 checks, chains A/B/C true**)
- **P3.8 trend recording and the PID controller**: a fixed-capacity zero-allocation `TrendRecorder`, a subscription-only `TrendService` that streams bounded initial/incremental batches (200 samples/packet, lossy re-sync after 400), and a `controller` block with a discrete PID (anti-windup, derivative on measurement, bumpless auto/manual, latched sensor fault) driving a 0-15 analogue redstone signal. A real-block loop through a heating mantle settles at **40.193 C** (setpoint 40 C, last-60 s band **0.193 C**, 61 checks)
- **P3.8 flow visualisation**: one immutable `BalanceSnapshot` feeds the `StreamTableScreen` (Streams / Devices / Balance tabs, basic/advanced), the `TopologyOverlay` HUD (`B` key, 12 devices / 6 streams / stale after 5 s) and `/chemical balance [pos]|ui`; the lab manual gains chapter 3 (distillation / PID / diagnostics, 3 chapters / 10 pages / 9 controls). Real GUI evidence: 17 screenshots in `tools/gui_test/evidence/p39/`
- **P3.9 versioned saves, content pack schema 3 and public API 1.1.0**: every persistent block entity stamps `data_version` and migrates v1 -> v2 through a pure-Java chain (failure leaves the original tag byte-identical; update tags are not migrated); content pack manifests can declare substances, functional groups, templates, reactions (with channels) and routes with atomic validate-then-register; `com.chemical.api` 1.1.0 plus `ServiceLoader`-discovered `DeviceModelProvider` / `PropertyProvider` extensions. A real-server old-save round trip passes **41 checks**
- **Redstone automation**: heating mantle / stirrer and pump run in MANUAL, ANALOG (signal/15 scaling) or SWITCH (full setting while powered) mode; the dropping funnel has a REDSTONE dose mode; the thermometer outputs either a 20-400 C LINEAR level or a latched SWITCH with setpoint + hysteresis. A comparator/dust loop holds a 3 L reactor at 65 +/- 0.25 C (+/-0.5 C assertion band)
- Energy balance: reaction enthalpy x heat capacity drives temperature (real enthalpies for combustion/neutralisation), not a fixed step; the RK4 fallback never creates mass at its minimum step
- Pure ODE simulation kernel (`com.chemical.sim`): dense stoichiometric matrix, RK4 with sub-steps, zero-allocation hot path, JUnit dynamics tests (**1544 tests in 197 suites**, 0.0.1-alpha); an experimental BDF1 implicit solver (`ImplicitEulerSolver`) is included but not the default, and `SolverSelector` (RK4/BDF1, BDF2 not implemented) is available as a strategy object
- Ponder-style lab manual item (`chemical:lab_manual`): right-click opens a five-chapter guide (5 chapters / 20 pages, 12 controls) with 5 s particle hologram previews; 0.0.1-alpha adds a Ponder animation player (3 chapters / 17 steps, 1220 ticks, pure-Java script + 2D screen); fully client-side
- Self-test suites are a separate `selftest` source set in 0.0.1-alpha: the 31 `com.chemical.debug` files moved to `src/selftest/java` and build only with `-Pselftest`; the production jar carries just the `com.chemical.selftest.SelfTestHooks` gate (0 `com/chemical/debug` entries)
- **V9-a.1 multiblocks**: `chemical:multiblock_controller` plus `data/<namespace>/multiblocks/*.json` (schema 1; `chemical:large_reactor` 5×5×6 CSTR at 17,500 mL from `per_interior` scaling, `chemical:distillation_tower` 3×7×3 at 8,500 mL / 22 stages). The controller syncs a transient view (state, maturity, ports, up to 32 diagnostics, load report) through its update tag; `MultiblockMenu`/`MultiblockScreen` use the vanilla menu-button channel and a 64-block server gate; JEI shows one `chemical:multiblock` page per built-in pattern (the controller and material blocks are catalysts/inputs); the guide adds pages 5.4/5.5; `/reload` with a world data pack overrides patterns atomically (last-known-good on parse failure). Author guide: [docs/multiblock-datapacks.md](docs/multiblock-datapacks.md)
- Settable bench machines: heating mantle temperature (20-400 C) and magnetic hotplate temperature + stirring speed (0-1200 RPM) via a settings screen
- Reaction kinetics: rate constant / activation energy / ordered rate law / catalyst rate order; reversible reactions reach their Keq equilibrium (Van't Hoff anchored at 298.15 K) and also run from the product side
- Pump flow driven by (effective) RPM, cooling jacket through-flow, bounded snapshot sync; optional JEI information categories and a Create compat skeleton
- Solvent system: numeric pH in water, acidity levels in organic solvents
- Concentration-dependent kinetics (`orders`), catalyst deactivation and heat conduction between adjacent vessels
- Content packs: `content_pack.json` schema version, datapack+config manifest merge, startup reference check, `/chemical vessel export|clear` for deleted content
- Pluggable node behaviors and reaction operations: data packs reference registered behaviors, third-party mods add operations without touching the engine
- Pipe block entities with fluid buffers: liquid/gas really moves along the player's pipe layout
- Distillation can deposit into pipes and be delivered to a receiver through the network
- Fluid transport primitives: mass-conserving liquid/gas levelling for the apparatus network
- Runtime apparatus: placeable apparatus defined by JSON at runtime use one generic block/item (id in NBT), `/chemical reload` refreshes definitions, deleted ones degrade to a placeholder
- Apparatus networks: vessels/pipes/pumps form discoverable networks (`/chemical debug network`), idle networks sleep
- Port standards (ground joint/flange/tube/thermometer) with leak diagnostics
- Continuous network distillation/filtration/separation into a receiver
- Deletable content: `content_pack.json` disable/remove + `/chemical audit content`
- Gas compressor: pressurises the sealed vessel above (+200 kPa), persisted, vented correctly, and now also moves gas-phase equilibria; a comparator reads 15 while it runs
- Receiver overflow: a full collection flask keeps the material in the boiler (or returns it) instead of silently losing it
- Condenser efficiency: air < Liebig/Allihn < coil condenser scales distillate recovery
- Visible reaction state: bubbling / reflux drips / precipitate crystals as particles (server-broadcast, so they also show on dedicated servers)
- Reaction conditions: pH and pressure windows gate whether a reaction can run; multi-channel reactions add per-channel solvent, functional-group, catalyst-activity, poison/regeneration and phase gates
- Differentiated glassware: cylindrical/pear/pressure-equalising funnels and a thermometer-port distillation head
- Performance budget self-test: 20 active reactors at **20.91 us/tick/reactor** (budget 2 ms); 20 networks / 100 nodes at ~230 us/tick; the 10-stage distillation column's fixed step is **P95 0.448 ms**
- `/chemical` debug commands (also reachable as `/chemistry`): dump substance/reaction, debug reactor/network/panel/pour, reload data tables, `give substance` for reagents; `/chemical routes <target> [maxSteps]` and `/chemical vessel channels [pos]` expose route discovery and channel metrics from the server console/RCON
- Reactor status GUI (right-click empty hand): substances, temperature, pressure, pH, progress, warnings
- Burette titration with a numeric pH endpoint
- Sealed-vessel pressure (ideal gas) with configurable overpressure venting and superheating "bumping"
- Every stoichiometric reaction conserves its elements - enforced by the data audit
- Thermal decomposition table: substances held above their stability temperature break down (nitric acid, urea, oxalic acid, ...)
- Assay follows the material: pouring a 68 % acid really carries 68 % into the beaker, through save/reload and through the funnel
- Passivation: aluminium/iron do not react with cold concentrated nitric or sulfuric acid
- Minimum-boiling azeotropes cap distillation (95.6 % ethanol, 68 % nitric acid, 20.2 % hydrochloric acid)
- Dilution safety: heat release, and "never pour water into concentrated acid" splatter
- Placed vessels scale with capacity (100 mL - 10 L), contents render as tinted fill / gas fog
- Contents live in item/block NBT and transfer between any container (pour in / scoop out); breaking a vessel drops it with its contents, breaking any other block returns its item
- Reactions run only inside suitable vessels (organic chemistry first, all data-driven)
- Gases must be sealed in - otherwise they **leak with particle effects and hazards**
- Create-style modular equipment: mounted apparatus are 3D models that depend on their vessel and drop when it is dismantled
- Create-style plumbing: pipes are buffers (250 mL each), pumps circulate fluid through the player's pipe layout; a pump tank holds 2 L of water and self-primes from an adjacent water block up to 1 L
- Full documentation index: [docs/README.md](docs/README.md); P2 migration/catalyst reports in [docs/p2/](docs/p2/migration-report.md); P3 flowsheet/production line in [docs/11](docs/11-p3-flowsheet.md), [P3.4 report](docs/p3/p3.4-report.md) and [P3.5 report](docs/p3/p3.5-report.md); distillation spec in [docs/p3/distillation-spec.md](docs/p3/distillation-spec.md); P3.6 sandbox/channels/routes in [docs/12](docs/12-p3.6-sandbox.md), [P3.6 report](docs/p3/p3.6-report.md), [design](docs/p3/p3.6-design.md), [data](docs/p3/p3.6-data.md) and [route browser](docs/p3/route-browser.md); P3.7 polymer/economy in [docs/13](docs/13-p3.7-economy.md) and [p3.7-economy](docs/p3/p3.7-economy.md); P3.8 control/visualisation in [docs/14](docs/14-p3.8-visualization.md) and [p3.8-telemetry-pid](docs/p3/p3.8-telemetry-pid.md); P3.9 save/content-pack/API report in [p3.9-report](docs/p3/p3.9-report.md)
- Everything is data-driven and replaceable - see [docs/08-extending.md](docs/08-extending.md); JSON field reference in [docs/05-content-schema.md](docs/05-content-schema.md); testing checklist in [docs/07-testing-and-performance.md](docs/07-testing-and-performance.md)

### Addon 开发

面向第三方模组的公开扩展面（API `1.1.0`，内容包 schema 3）：

- [V17-L3-开发者指南.md](design-docs/系统设计/V17-L3-开发者指南.md)：从零注册物质/设备/求解器、`DeviceSpi` 端口与 `modelId` 绑定、方块/BE/GUI/NBT、addon 研究记录、headless 产线、schema 迁移。
- [API-CONTRACT-v1.md](design-docs/系统设计/API-CONTRACT-v1.md)：公开 API 契约、错误码、scope 与非目标（V17.1 更新）。
- [design-docs/example-pack/](design-docs/example-pack/)：只读示例包；`line/` 是 V17.1 产线示例，`research/` 是 addon 自建研究 JSON。
- [V17-06-最终独立验收报告.md](design-docs/系统设计/V17-06-最终独立验收报告.md)：v1 范围最终独立验收（含仍存的 NV/残余限制）。
- [V17.1-report.md](design-docs/归档/阶段报告/V17.1-report.md)：V17.1 API 增量、测试与范围决定。

## Play loop (creative)

1. Get reagents with `/chemical give substance <id> [grams] [purity]` into a held container (or it hands out a filled reagent bottle); common ids are listed by `python tools/audit_data.py` or `/chemical dump substance <id>`.
2. Place a beaker, right-click with the bottle to pour in, bare-hand right-click to measure, sneak-right-click to seal/unseal.
3. Put a heating mantle below and combine substances for reactions, e.g. ethanol + acetic acid + a bit of sulfuric acid at 70 C = ethyl acetate (a reversible reaction stops at its equilibrium; the reverse step is acid hydrolysis).
4. Leave it unsealed while it produces a gas (e.g. fermentation) and watch the leak effects; collect it by water displacement in a gas bottle. Seal it and add a compressor to shift the gas equilibrium.
5. Automate: pump (extract) -> connecting tube network -> pump (insert) into another vessel. A pump circulates through the pipe buffers at its effective RPM; put a SWITCH thermometer + comparator/dust loop on the mantle to hold a temperature automatically.
6. Right-click the lab manual for the Ponder-style setup/reading tutorial (with a particle preview of the reactor); the guide's "Routes" button opens the route browser for multi-step synthesis planning.

## Experiment index

Ready-to-follow recipes are in [docs/06-gameplay-and-instruments.md](docs/06-gameplay-and-instruments.md). Highlights:

| experiment | chain |
| --- | --- |
| 95 % ethanol | glucose -> fermentation -> distillation (azeotrope capped) |
| ethyl acetate | ethanol + acetic acid + conc. sulfuric acid -> esterification (Keq ~ 4) |
| soap | glyceryl tristearate + lye + heat/stir -> soap + glycerin |
| nitrobenzene | benzene + 68 % nitric acid + conc. sulfuric acid |
| fuming nitric acid | potassium nitrate + conc. sulfuric acid -> 98 % acid |
| aqua regia | gold + nitric acid + hydrochloric acid -> chloroauric acid |
| salicylic acid / aspirin | phenol -> phenoxide -> Kolbe-Schmitt -> acidify -> acetylate |
| sulfuric acid | S -> SO2 -> SO3 (contact process) -> H2SO4 |
| electrolysis | water, copper sulfate, molten salt, brine (electrolysis cell) |
| purifications | filtration, extraction, evaporation, recrystallisation, cooling crystallisation |
| multi-channel nitration | toluene + nitric acid at 85 C: ortho/para channels compete (ortho ~1.5x); cooling to 22 C leaves only the ortho channel, heating to 96 C only the para channel |
| channel switching | ethanol + oxygen at 60 C -> acetaldehyde (Ag); at 130 C -> acetic acid (MnO2); glucose fermentation flips between ethanol (pH 4-5.5) and lactic acid (pH 5.5-7.5) |
| catalyst poisoning | silver catalyst + sulfur blocks the aldehyde channel; adding hydrogen regenerates it |
| route planning | `/chemical routes ethyl_acetate 4` or the lab manual -> Routes screen lists multi-step routes with raw materials, intermediates, conditions and catalysts |
| salt / sulfur / lime | mine salt_ore/limestone/sulfur_ore -> grind -> brine/electrolysis, calcination, contact process (SO2 -> SO3 -> H2SO4), HCl |
| biomass -> coating | peat/straw -> biomass -> glucose -> ethanol -> ethyl acetate -> `protective_coating` (survival chain A) |
| polymers / recycling | ethene -> polyethylene -> sheets/pipes/fibre/filter/insulation; waste -> regrind, pyrolysis fuel or PS solvent recovery |
| PID temperature loop | controller beside a heating mantle, vessel as sensor, setpoint 40 C -> 0-15 redstone holds 40.19 C / +/-0.19 C |

## Building

```bat
gradlew.bat build        :: jar in build\libs
gradlew.bat runClient    :: dev client
```

## Verification (self-managed)

```powershell
powershell -NoProfile -File tools\verify.ps1            :: audit + build + headless self-test + client watchdog
powershell -NoProfile -File tools\verify.ps1 -SkipClient :: without launching the client
python tools\audit_data.py                              :: data audit only
python tools\jar_audit.py                               :: models / textures / lang / recipes inside the jar
python tools\check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn
                                                        :: lang key completeness + Java placeholder parity
python tools\migrate_legacy_ode.py --check              :: P2-era ODE migration check (see note below)
python tools\tune_catalyst_deactivation.py --check      :: catalyst deactivation tiers
```

The script kills stale game servers, runs the headless chemistry self-test
(the server halts itself), replays every documented experiment through the
reaction engine, and for the client smoke test it waits for the main menu and
then kills the game - no human supervision required. Logs land in `tools\logs\`.
A green run currently reports `SELFTEST: OK (2571 checks + 29 walkthroughs)`;
`./gradlew test` runs 2268 JUnit tests in 288 suites, and the client smoke test reports 22 render checks.
V9-a.1 evidence (`verify.ps1 -SkipClient`): `MULTIBLOCK: OK` + `MULTIBLOCK-TESTS: OK` (36 Python
audit tests), 5 new JUnit suites, and the in-world `MultiblockSelfTest` (place -> form -> break ->
BROKEN -> replace -> recover -> save/unload/reload -> drop/place -> `/reload` data-pack override);
the 4-minute 3-reactor dedicated-server MSPT/TPS run is recorded in
[design-docs/归档/阶段报告/V9-a1-report.md](design-docs/归档/阶段报告/V9-a1-report.md). Client
smoke, JEI rendering and menu click-through were not run in this headless round.
Verified with caveats: two real game clients (2/8 -> 1/8 -> 2/8, server-authoritative stream table)
with block-level sync PASS (placements visible on both windows within 1.06-1.43 s), and a true
2-hour clean 6/33 soak (7326.7 s, 6/6 CONVERGED every sample, TPS 20.000, MSPT 0.652 ms, no NaN).
Its raw P3.4 line drift -239.685 g is fully the sulfuric-acid catalyst sink (-239.850 g);
non-catalytic drift is +0.165 g (PASS). A 10 min 6/33 side run adds heap/GC/NIC (heap avg
927.57 MB, YGC +7 / FGC 0, TPS 20, +24,172 rx / +16,928 tx) and in-game content-pack hot
injection now passes without a restart (bad pack rejected, old content kept).
Still unverified: P3.7 GUI crafted plastic-fuel take (the salt chain itself passes after the
task-94 recipe diagnosis: playerdata salt x2; `/give` proves the item exists but ordinary
result-slot clicks still fail; product usage/JEI not fully verified), chunk unload/reload while
both clients are online, the 2 h-specific GC window, and trend-sync timing. Post-fix UI
screenshots are in `evidence/p39/ui-fix/`: controller/overlay PASS and the reactor condition
text is now the complete `T15-95C · c25%` / `T25-110C · c25%` (advanced content 2 rows by
design; see `docs/p3/p3.9-report.md` and `docs/p3/p3.9-final.md`).

P4.5 state in 1.46.0: five new process devices were opened and adjusted in a real
client; P4.4 ContentPack v3 and P4.3 B2/B3 data have automated and dedicated-server
evidence. The P4 2-hour soak and the P4 two-client run are in progress and are not
claimed as passed; 1.46.0 is a release candidate, not `RELEASE_VERIFIED`.
See [docs/p4/release-1.46.0.md](docs/p4/release-1.46.0.md).

> `tools/migrate_legacy_ode.py --check` is a P2-era migration guard: its fixed baseline is the
> pre-P3.6 123 reactions / 116 top-level ODE entries, while 1.46.0 ships 137 reactions / 130
> top-level ODE entries, so it reports the count drift and the 13 multi-channel reactions (which
> carry `kinetics` inside each channel) as missing. It is not part of the release gate; the
> data audit and the JUnit `P36MultiChannelDataTest`/`ReactionChannelTest` cover the channel schema.
> See [docs/05 §5.8](docs/05-content-schema.md).

## Data files

| what | where |
| --- | --- |
| apparatus | `assets/chemical/apparatus/builtin.json` (generated by `art/data_gen.py`) |
| substances | `data/chemical/substances/builtin.json` |
| reactions | `data/chemical/reactions/organic.json` + `p36_multichannel.json` (13 multi-channel reactions / 28 channels) |
| polymers | `data/chemical/polymer/polyethylene.json` + `polystyrene.json` (descriptors) |
| worldgen resources | `data/chemical/worldgen/{configured_feature,placed_feature}/*.json` + `data/chemical/forge/biome_modifier/*.json` + loot tables/tags; density in `config/chemical-common.toml` |
| thermodynamics | `data/chemical/properties/*.json` (tier-1 Cp / Antoine / vaporisation / formation enthalpy), `properties/binary/*.json` (P3.5 NRTL/ideal pairs), `properties/solubility/*.json` (P3.5 solubility tables) |
| textures / models | generated by `art/mcgen.py apparatus` + `art/gen_block_models.py` |
| multiblock patterns | `data/<namespace>/multiblocks/*.json` (schema `schema/multiblock_pattern.schema.json`; author guide: [docs/multiblock-datapacks.md](docs/multiblock-datapacks.md)) |

## Project layout

```
com.chemical
  ChemConstants shared physical/protocol constants
  core          P3 pure-Java contracts: Units, species, thermo (tier-1 + P3.5 NRTL/gamma-phi), stream, flowsheet, unitop (P3.4 + P3.5 PFR/distillation/separation); P3.6 sandbox (molecular graph canonicalisation, functional-group matcher, reaction templates, graph transformation); P3.7 polymer descriptors; P3.8 telemetry (TrendRecorder/PidController); P3.9 save schema/migration
  api           stable 1.1.0: Substance, SubstanceState, DeviceModelProvider/PropertyProvider SPI, ApiVersion, DeviceSpi, FlowsheetBuilder, SimpleMaterialStream/SimpleInventory
  content       content pack manifest/loader schema 3 (substances, patterns, templates, reactions, routes; schema 3 kinds)
  chemistry     SubstanceManager, FormulaParser, FluidTransport, PressureModel, rules, DataSpeciesCatalog
  apparatus     ApparatusType, ApparatusRegistry (data-driven), NodeKind
  apparatus/flowsheet  FlowsheetCompiler, FlowsheetScheduler, WorldFlowDevice, ProcessUnits, WorldCstrReactionModel
  container     IChemicalContainer, SimpleChemicalContainer, capability
  reaction      Reaction(.Kinetics/.Catalyst/.Channel), ReactionRegistry, ReactionEngine, OdeReactionAdapter; route discovery (RouteBrowser/RouteQuery/RouteReport)
  sim           OdeSolver, Rk4Solver, ImplicitEulerSolver (experimental), ChemSolver, Derivatives, ReactionNetwork
  telemetry     TrendService, TrendSources, TrendClientCache, S2C trend packet
  block         VesselBlock, PipeBlock, PumpBlock, HeatingMantleBlock, ContinuousProcessBlock, ControllerBlock, resource blocks, polymer products
  blockentity   VesselBlockEntity, PumpBlockEntity, CoolingJacketBlockEntity, MachineSettingsBlockEntity, ContinuousProcessBlockEntity, ControllerBlockEntity
  apparatus/network  NetworkScheduler, TopologyScanner, NetworkPorts, BalanceSnapshot, nodes
  item          GlasswareItem, VesselItem, ConfigWandItem, LabManualItem, protective coating, raw materials, polymer products
  menu/client   ReactorMenu / MachineSettingsMenu / StatusMenu / ProcessMenu / ControllerMenu / MultiblockMenu, GuideScreen, ProcessScreen, MultiblockScreen, StreamTableScreen, TopologyOverlay, PourScreen
  command       /chemical (alias /chemistry) diagnostics + /chemical flowsheet|stream|balance|routes|vessel channels
  network       ChemicalNetwork (C2S settings/redstone/stream snapshot + S2C trend/stream snapshot packets)
  selftest      separate self-test source set (31 files, moved out of production in 0.0.1-alpha; only the SelfTestHooks gate stays in main)
```

## Translations welcome / 欢迎翻译

`en_us` is the base language and the runtime fallback: **missing keys fall back to `en_us`（缺键回退 en_us）**, so a partial
translation never crashes the game - but untranslated entries will show English UI until they are filled in.

`en_us` and `zh_cn` are kept 100% complete. Other languages are welcome
(`ja_jp`, `ko_kr`, `ru_ru`, `de_de`, `fr_fr`, `es_es`, `pt_br`, `zh_tw`; check the lang directory for what is currently shipped).
Copy `src/main/resources/assets/chemical/lang/en_us.json` to `<locale>.json` (lowercase `language_region`, e.g. `ja_jp.json`),
translate values only, and keep every key and every placeholder (`%s`, `%1$s`, `%d`, `%.1f`, `%%`).
New languages need at least 95% key coverage and zero placeholder errors.

```powershell
python tools\check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn
pwsh -File tools\check_lang.ps1   # same check through the PowerShell wrapper
```

Terms follow [LANG-GLOSSARY.md](design-docs/归档/阶段报告/LANG-GLOSSARY.md) (**community review in progress / 社区校对中**).
No machine translation, placeholder text or empty values; name the translator and reviewer in the PR.
The full guide is in [CONTRIBUTING.md](CONTRIBUTING.md) (section “翻译指南（Translations）”).

## License

Chemical is released under the MIT License.

Copyright (c) 2026 laoxiaoxu

The full text is in [LICENSE.txt](LICENSE.txt). The MIT license covers the
source code, data files and documentation authored in this repository. Visual,
audio and model assets are project-original as described in
[ASSET_NOTICE.txt](ASSET_NOTICE.txt); Minecraft, Minecraft Forge and their
assets remain the property of their respective owners and are not covered by
this license.

## 项目链接

- GitHub: <https://github.com/23mdz/laoxiaoxu-chemical>
- Issue tracker: <https://github.com/23mdz/laoxiaoxu-chemical/issues>
- 更新记录：[changelog.txt](changelog.txt)

## 作者与致谢

- 作者 / 维护者：laoxiaoxu（`mod_authors`，显示于 Forge 模组列表）
- 第三方署名、Forge / FML / MCP 声明与致谢：[CREDITS.txt](CREDITS.txt)

## 素材声明

- [ASSET_NOTICE.txt](ASSET_NOTICE.txt)：本项目贴图、模型、界面美术与音效的
  来源和授权范围；仓库不包含第三方素材。
- 若后续引入任何第三方素材，必须先在 `ASSET_NOTICE.txt` 记录来源与许可证。

## V20/V21 状态（2026-12-19）

- **V20 基础版（NeoForge 21.1.268 / MC 1.21.1 / Java 21）**：独立 `neoforge/` 工程，
  P0–P3 完成（208 物质/147 反应/60 元素/8 矿种迁移；reactor/tank/pump/mantle；
  `esterification` 真实 ODE；`/chemical uses`、`/chemical route`；Screen 实机截图）。
  仅 1 条反应接入真实引擎，其余 146 条只做查询，未追平 V19 全量；见
  `design-docs/归档/阶段报告/V20-final-report.md`。
- **V21 收口**：可安装示例内容包 `release/chemical-example-pack-0.1.0.zip` 已完成并验证
  加载；客户端目视清单见 `design-docs/归档/阶段报告/V21-visual-report.md`。V21 时点的
  V17 testmod addon 未 reobf 导致世界内加载 FAIL、JEI 物质页 `routes:` 行未实机看到，
  均已在 V21.1/V21.2 修复。
- **0.0.1-alpha 尚未发布**：V19-03 真人 30 分钟为 `PENDING_REAL_HUMAN`，发布脚本/素材在
  `design-docs/发布/0.0.1-alpha/`。当前 1.20.1 发布候选 jar 以 `release/` 下文件为准。
- **V21.1 技术收尾**：testmod reobf jar 真实服务端加载 PASS；GuideScreen 英文裁字修复；
  ALARM 0.5s 闪烁；JEI 物质页 `Chemical Substances` 类别仍不可达（按已知限制记录）。
  集成 JUnit 290 套件/2284 测试、SELFTEST 2571+29。
- **V21.2 技术收尾**：9 个容器 catalyst 注册（`visible=8 all=9`），U 页可达
  `Chemical Substances`；RetortScreen 实机 PASS；ALARM 两帧 PASS；JUnit 290/2287。
- **V21.3 最后收尾**：JEI routes 行页宽 176→212，`score=37.50, evidence=DATA_SUPPORTED`
  同一行，删除 `ROUTE_MAX_LINES=4`、超长链显式 `...` 保留链头/链尾/步数（不静默截断、
  不越界）；flask/test_tube U 页实机（共 4/9 catalyst 实机、5 个仅启动诊断）；
  `process_heater` continuous 设备 ALARM 两相实机；中文 GuideScreen 实机。集成 JUnit
  290 套件/**2296** 测试、SELFTEST 2571+29。详见 `V21.3-jei-report.md`。
  技术残余清零；仅剩 V19-03 真人 30 分钟（`PENDING_REAL_HUMAN`）与 0.0.1-alpha 发布；
  JEI 类别内翻页、其余接入点实机等为 V21 之后长期可选增强。
