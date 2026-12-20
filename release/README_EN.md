# Chemical

English | [简体中文](README.md)

### !Currently in ALPHA: gameplay and bugs are not yet complete

> Do chemistry experiments in Minecraft: beakers, flasks, heating, cooling, distillation, crystallization — and finally build production lines that run continuously.

**Current version: `chemical-0.0.1-alpha`** · Minecraft 1.20.1 · Forge 47.3.19+ (tested 47.3.19 and 47.4.29) · Java 17 / 18 (both tested; 17 recommended)

> Note: `0.0.1-alpha` is the public release version; V1–V7/V9 in the docs are internal milestone numbers, and **internal milestone numbers ≠ public version numbers**.

## What Is This

Chemical is a **chemistry experiment mod for Forge 1.20.1**.

You pour real substances into glassware and control temperature and pressure. They react, distill, and crystallize according to chemistry.
Later you can build **continuous production lines** from pumps, pipes, CSTRs, and distillation columns, and hold temperature automatically with a PID controller.

It does not require chemistry knowledge. The first experiment needs only: a beaker, water, salt, and a heating mantle.

> Screenshots are local in `tools/gui_test/evidence/` (the directory is ignored by `.gitignore` and not shipped with the repository);
> acceptance summaries are in [07 Testing and Performance](../docs/07-testing-and-performance.md).

## What Can It Do

- **Glassware**: 99 apparatus items — beakers, flasks, test tubes, condensers, separatory funnels, burettes, mortars, balances — 60 of them placeable.
- **Real substances**: 208 substances with density, molar mass, melting/boiling points, color, and hazards.
- **Chemical reactions**: 137 reactions/operations, including esterification, saponification, nitration, oxidation, fermentation, polymerization, precipitation, electrolysis, and combustion.
- **Continuous equipment**: 15 process blocks: CSTR, flash tank, heat exchanger, storage tank, heater, PFR, extractor, crystallizer, dryer, distillation column, plus P4's compressor, absorber, gas separation, roaster, and electrolyzer.
- **Automatic control**: pumps, pipes, redstone, thermometer switches, and a PID process controller.
- **Survival content**: three chains — salt/lime/sulfur, biomass, and plastics; polymer products can be made into equipment and building materials, or recycled.
- **Multiblocks**: a `chemical:multiblock_controller` controller plus data-driven patterns (`data/<namespace>/multiblocks/*.json`): a large reactor (5×5×6, 17,500 mL) and a multi-stage distillation tower (3×7×3, 8,500 mL / 22 trays); the menu can assemble/disassemble/switch patterns/run a read-only check, and shows maturity, ports, and diagnostics; breaking blocks preserves contents, replacing them recovers automatically; a JEI pattern page and manual pages 5.4/5.5 provide guidance.
- **Tutorials**: a lab manual (Guide: 5 chapters, 20 pages + Ponder: 3 chapters, 17-step animations), a reaction route browser, a stream table, and a topology overlay.

## Installation

1. Prepare **Minecraft 1.20.1 Java Edition** and **Forge 47.3.19+** (tested on 47.3.19 and 47.4.29; Forge below 47.3.19 is rejected by the mod).
2. Using HMCL/PCL: install 1.20.1 → install Forge 47.3.19 or newer (tested 47.4.29) → open the game directory.
3. Put **`chemical-0.0.1-alpha.jar`** into `.minecraft/mods`.
4. Select **Forge 1.20.1** in the launcher and start.
5. Main menu → Mods shows `Chemical 0.0.1-alpha` and it is installed.

**Java**: Forge 47.3.19 is tested on Java 17 and Java 18; Forge 47.4.29 is tested on Java 17. Java 17 is recommended, Java 18 also works, and Java 19+ is untested. In PCL and similar launchers, select Java 17 or 18. The client and server must install the **same version**.

> With PCLFE, a Forge profile missing its top-level `jar` field can load the vanilla and Forge modules twice and prevent any mod from loading. This is a launcher profile issue, not a mod bug; see [PCLFE notes (Chinese)](../docs/PCLFE-说明.md) and run [tools/fix_pclfe_profile.ps1](../tools/fix_pclfe_profile.ps1) to repair it.

## 5-Minute Quick Start

> Requires Creative mode + cheats enabled (tick "Allow Cheats" when creating a singleplayer world).

1. Enter a world, open the Creative inventory → **"Chemical"** tab.
2. Take: a beaker, a reagent bottle, a thermometer, and an electric heating mantle.
3. Hold an empty beaker, enter `/chemical give substance water 200`, right-click the ground to place it.
4. Hold an empty reagent bottle, enter `/chemical give substance sodium_chloride 20`.
5. Hold the salt bottle and right-click the beaker to pour the salt in.
6. Place the heating mantle directly below the beaker; right-click the mantle and set `60 °C`, `600 W`.
7. Right-click the beaker with an empty hand and watch the temperature rise as water and sodium chloride appear.

For fuller step-by-step instructions with screenshots (including troubleshooting), see **[00 Beginner's Guide](../docs/00-新手入门.md)**.

## Common Actions

| What you want to do | How to do it |
| --- | --- |
| Place / open | Right-click the ground holding an item; right-click a container with an empty hand to open its interface |
| Pour a portion | **Shift + right-click** the target container and drag the slider |
| Attach an accessory | Right-click a container holding a thermometer/condenser/funnel |
| Seal / detach an accessory | **Shift + empty hand** right-click a container |
| Machine settings | Right-click a heating mantle/stirrer with an empty hand or a config wand |
| Multiblock controller | Right-click an unformed controller with an empty hand to open the assembly menu; once formed, right-click with an empty hand to open the process menu; sneak-right-click or use the config wand to open the multiblock menu |
| Process topology overlay | Press **B** |
| Stream table | Reactor **S** button / continuous equipment **Streams** button / `/chemical balance ui` |
| Look up recipes | With JEI installed, press `R` / `U`; the mod is playable without it |

**Key bindings**: this mod has no default F/G bindings. The only global key is `B` (process topology overlay).
In interfaces: stream table `R` refresh, `A` basic/advanced, `B` overlay, `Esc` close.

## Interface Overview

| Interface | How to open | What it shows |
| --- | --- | --- |
| Reactor `ReactorScreen` | Right-click a container with an empty hand / config wand | Temperature, pressure, pH, contents, reaction rate, channels, dripping, cooling, thermometer |
| Continuous equipment `ProcessScreen` | Right-click continuous equipment with an empty hand / config wand | Temperature/pressure/heat load/UA/stages/reflux ratio; metrics; diagnostics; Streams |
| Stream table `StreamTableScreen` | Reactor **S** / equipment **Streams** / `/chemical balance ui` | Three pages: Streams/Devices/Balance; `R/A/B/Esc` |
| Topology overlay `TopologyOverlay` | Press **B** | Device status, key streams, diagnostic count; capped at 12 devices/6 streams |
| Process controller `ControllerScreen` | Right-click `chemical:controller` | PV/SP/OUT, Kp/Ki/Kd, AUTO/MANUAL, trend, fault acknowledgment |
| Multiblock `MultiblockScreen` | Right-click an unformed controller with an empty hand / once formed, sneak-right-click or use the config wand | Status, maturity, size, ports, capacity/trays, diagnostics (up to 32, with world coordinates); assemble/disassemble/next pattern/read-only check; scroll to page through diagnostics |
| Lab manual `GuideScreen` | Right-click `chemical:lab_manual` | 5 chapters, 20 pages; arrow keys to turn pages; particle preview; Routes |

Screenshots are local in `tools/gui_test/evidence/p39/` (not shipped with the repository).

## 10 Mini Experiments

From easy to hard, each covers "where to click, what you see, and what to do if it fails"; the full version is in the [00 Beginner's Guide](../docs/00-新手入门.md).

| # | Experiment | What you practice |
| --- | --- | --- |
| 1 | Water + salt, heated to 60 °C | Filling, temperature reading, heating mantle |
| 2 | Grind in a mortar, then dissolve | Grinding, solid handling |
| 3 | Weighing on a balance | Mass/volume/type readouts |
| 4 | Acid-base neutralization + phenolphthalein | pH, heat release, indicators |
| 5 | White silver chloride precipitate | Precipitation, products |
| 6 | Calcium carbonate + hydrochloric acid to make CO₂ | Bubbles, gas leaks |
| 7 | Heat to 80 °C, then cool with a jacket | Temperature curve, cooling jacket |
| 8 | Distill ethanol | Distillation head, condenser, receiving flask |
| 9 | Esterification to ethyl acetate | Reversible reactions, reflux |
| 10 | PID automatic temperature control at 40 °C | Controller, redstone, trend |

## Screenshots and Documentation

- Beginner entry: [docs/00-新手入门.md](../docs/00-新手入门.md)
- Full documentation index: [docs/README.md](../docs/README.md); flowsheets/production lines in [11](../docs/11-p3-flowsheet.md); structure sandbox/reaction channels/routes in [12](../docs/12-p3.6-sandbox.md); polymers/survival economy in [13](../docs/13-p3.7-economy.md); trends/PID/visualization in [14](../docs/14-p3.8-visualization.md); saves/content packs/API in [05 content schema](../docs/05-content-schema.md) and [08 extending](../docs/08-extending.md); developer docs in [docs/developers/](../docs/developers/V17-L3-开发者指南.md); historical milestones/report summaries in [09 changelog and roadmap](../docs/09-changelog-and-roadmap.md)
- Gameplay and instruments: [docs/06-gameplay-and-instruments.md](../docs/06-gameplay-and-instruments.md)
- Example scenario: [docs/10-thermal-demo.md](../docs/10-thermal-demo.md)
- Continuous production lines: [docs/11-p3-flowsheet.md](../docs/11-p3-flowsheet.md)
- Trends/PID/stream table: [docs/14-p3.8-visualization.md](../docs/14-p3.8-visualization.md)
- Survival economy: [docs/13-p3.7-economy.md](../docs/13-p3.7-economy.md)
- Historical milestones and acceptance summary: [docs/09-changelog-and-roadmap.md](../docs/09-changelog-and-roadmap.md)

> Screenshots are all local in `tools/gui_test/evidence/**` (`.gitignore`d, not shipped with the repository);
> the corresponding acceptance summary is in [docs/09-changelog-and-roadmap.md](../docs/09-changelog-and-roadmap.md).

## Technical Details (Developers / Data Pack Authors)

- 99 data-driven laboratory apparatus items (test tubes, flasks, burettes, condensers, funnels, balances, electrolyzers, etc.); every container is placeable, plus 10 continuous process blocks (P3.4: CSTR, vacuum flash tank, heat exchanger, process storage tank, pipe heater; P3.5: PFR, extractor, crystallizer, dryer, equilibrium distillation column) with custom models/textures and live ProcessScreen metrics; P4.2 adds process_compressor, process_absorber, process_gas_separation, process_roaster, and process_electrolyzer, with ProcessScreen controls
- 208 substances with chemical properties (solid / liquid / gas, density, molar mass, melting/boiling points, hazards)
- 137 real reactions/operations (130 continuous ODE reactions + 7 unit operations, including **13 multi-channel reaction systems with 28 channels in total**), constrained by purity (assay), temperature, pressure, and container tags: esterification (reversible, acid hydrolysis is its reverse step), transesterification, Claisen condensation, peptide bonds, saponification, oxidation, fermentation, halogenation, elimination/hydrolysis, nitration, sulfonation, Friedel-Crafts alkylation/acylation, reduction, Kolbe-Schmitt, iodometry, polymerization, precipitation (solubility rules), metal displacement, electrolysis and refining, thermal decomposition, gas preparation, combustion, precipitation, aqua regia, contact-process sulfuric acid, lime chemistry, distillation, fractional distillation, reflux, fractionation, filtration, extraction, dissolution and cooling crystallization
- **Chemical reactions are now all continuous ODE** (P2): the old one-shot settlement engine has been removed; every stoichiometric reaction must declare `kinetics.solver = "ode"` and integrates together with the other reactions in the container. Unit operations keep a separate duration tick
- **Catalyst deactivation**: catalysts participate as concentrations in rate laws and decay by first-order kinetics (anchored at 298.15 K; `deactivation_rate_per_s` / `deactivation_energy_kj_per_mol` / `rate_order`), so high-temperature operation slowly loses activity until more catalyst is added
- **Pressure coupling**: gas-phase species use dimensionless activity `a_i = x_i P / P0`; gas pressure is always counted, and the compressor adds a further +200 kPa on top of it. Pressurization shifts gas-phase equilibria per Le Chatelier's principle (3A->B conversion is 0.50/0.70/0.83 at 0/100/300 kPa; A->2B is 0.30/0.22/0.16)
- **Process flowsheets (P3.4)**: `com.chemical.core` provides pure-Java contracts for species/thermo/stream/flowsheet/unitop; a PortGraph compiler, sequential solver (Wegstein loop, damped Newton multi-loop), and fixed 0.5 s scheduler drive five continuous blocks (CSTR, vacuum flash tank, shell-and-tube heat exchanger, process storage tank, pipe heater). The first complete production line (ethanol + acetic acid -> ethyl acetate) reached **92.76 wt%** product purity in a two-stage automated acceptance run (an 8-block GUI line: 86.19 wt%), including recycle on/off comparison, element conservation, determinism, and save/load. `/chemical flowsheet` and `/chemical stream` expose topology/streams; `chemical:protective_coating` (iron + 10 g ethyl acetate) is the unlock condition for the flash tank and heat exchanger recipes
- **P3.5 thermodynamics layer two**: NRTL activity coefficients (`tau_ij = a_ij + b_ij/T`, asymmetric), gamma-phi bubble/dew/flash/azeotrope, **explicitly declaring phi = 1**; four binary pairs (water-ethanol fitted with 3 independent validation points + the azeotrope, benzene-toluene as the ideal baseline, water-acetic acid as a tentative estimate, ethanol-ethyl acetate anchored at the azeotrope) plus solubility datasets (NaCl, KNO3, sucrose). Missing binary pairs/ranges fail explicitly; the ideal fallback is a separately named API and returns a warning
- **P3.5 unit operations**: tubular PFR (tanks-in-series model, 1-100 stages; at 100 stages the deviation from the analytical PFR is within 0.183 %), CMO equilibrium-stage distillation (total condenser + independent equilibrium reboiler, Wang-Henke; standard case **xD = 0.759347, xB = 0.216384**, D\* = 0.154 mol/s, Qc/Qr = -18.152/+18.485 kW, energy residual 1.64 %), cross-flow extraction, cooling/evaporative crystallization, and convective drying. The frozen distillation design is **design-limited** (target xD < 0.80; D\* is a provisional value), recorded as-is rather than tuned to look good
- **P3.5 performance**: 10-stage distillation with fixed step on a dedicated server **P95 0.448 ms** (was 15.324 ms), 20 reactors **20.91 us/tick/reactor**; the pump-throughflow mass bug (extractor 120 s drift -989.5 g -> 0 g) and the crystallizer dt unit bug are fixed
- **P3.6 molecular graph sandbox**: 25 registered structures, 28 substances with functional-group tags; deterministic canonical graph keys (Kekule aromatic normalization), valence/element/mass/charge validation, JSON/builder-extensible functional-group subgraph matching, reusable `ReactionTemplate`s (aromatic ring chlorination, alkene hydrogenation, alcohol dehydration), and `MolecularGraphTransformation` mapping products to registered substances (unregistered products never expose fabricated properties)
- **P3.6 reaction channels**: the same substrate can take multiple channels, each with independent stoichiometry, kinetics, enthalpy, catalyst, and conditions (solvent, pH, functional groups, temperature, catalyst activity, poisons/regeneration, phase). All available channels integrate together in the same ODE network, so the product distribution varies with rates — there is no fixed selectivity. Channel-level rates/cumulative products/activity are shown in the reactor interface (basic/advanced) and in `/chemical vessel channels`
- **P3.6 route discovery**: `RouteBrowser` computes multi-step routes from the live reaction network (including channels and reverse steps) rather than from a fixed list; `/chemical routes <target> [maxSteps]`, an optional JEI "Reaction Routes" category, and a client route interface reached from the lab manual. Each step lists conditions/catalysts/intermediates; the number of routes is capped, and hitting the cap marks them `truncated`
- **P3.7-1 resource world generation (also released in 1.37.0)**: salt ore/halite, limestone, sulfur ore, and peat blocks generate in the Overworld; raw-material and preprocessing chains (salt -> brine/salt, limestone -> CaO/CO2, sulfur -> SO2/H2SO4 feedstock, biomass -> sugar/ethanol feedstock) close the survival entry loop
- **P3.7 polymers and survival economy**: a pure-Java polymer descriptor model (PE/PS: DP/PDI, model Mn/Mw, Tg, density, mechanics, processing, recycling) plus ten product items and one placeable insulation block; nine alternative machine/building-material recipes consume these products, and three closed recycling routes (mechanical regrinding, pyrolysis fuel, PS solvent recovery) are strictly mass/element conserving. `SurvivalEconomySelfTest` closed three complete chains on a real server: biomass -> ethanol -> ethyl acetate -> coating, salt/limestone/sulfur -> brine/salt/CaO/SO2/H2SO4/HCl, and ethanol -> ethylene -> polyethylene (800.0 g) -> product/recycling (**303 checks, chains A/B/C all true**)
- **P3.8 trend recording and PID controller**: fixed-capacity, zero-allocation `TrendRecorder`, subscription-only `TrendService` (bounded initial/incremental batches, 200 samples per packet, lossy resync after 400), and a `controller` block with discrete PID (anti-windup, derivative on measurement, bumpless auto/manual switching, sensor fault latch) outputting an analog 0-15 redstone signal. A real block loop through a heating mantle stabilized at **40.193 C** (setpoint 40 C, recent 60 s band **0.193 C**, 61 checks)
- **P3.8 process visualization**: an immutable `BalanceSnapshot` feeds `StreamTableScreen` (Streams / Devices / Balance pages, basic/advanced), the `TopologyOverlay` HUD (`B` key, 12 devices / 6 streams / expires after 5 s), and `/chemical balance [pos]|ui`; the lab manual gained chapter 3 (distillation / PID / diagnostics, 3 chapters / 10 pages / 9 widgets in total). Real GUI evidence: 17 screenshots in `tools/gui_test/evidence/p39/`
- **P3.9 versioned saves, content pack schema 3, and public API 1.1.0**: every persistent block entity writes `data_version` and migrates along the pure-Java chain from v1 -> v2 (on failure the original tag stays byte-for-byte unchanged; newer tags are not migrated); content pack manifests can declare substances, functional groups, templates, reactions (with channels), and routes, using validate-then-register atomically; `com.chemical.api` 1.1.0, plus `DeviceModelProvider` / `PropertyProvider` extensions discovered via `ServiceLoader`. An old-save round trip on a real server passed **41 checks**
- **Redstone automation**: heating mantles/stirrers and pumps support MANUAL, ANALOG (scaled by signal/15), or SWITCH (apply the full setting value when powered) modes; dropping funnels have a REDSTONE dosing mode; thermometers can output a 20-400 C LINEAR level or a latched SWITCH with setpoint + hysteresis. A comparator/redstone-dust loop holds a 3 L reactor at 65 +/- 0.25 C (+/-0.5 C assertion band)
- Energy balance: reaction enthalpy × heat capacity drives temperature (combustion/neutralization use real enthalpies) instead of a fixed step; the RK4 fallback does not create mass out of thin air even at the minimum step size
- Pure-ODE simulation kernel (`com.chemical.sim`): dense stoichiometric matrix, RK4 with substeps, zero-allocation hot path, JUnit kinetics tests (**197 suites, 1544 tests** in 0.0.1-alpha); includes an experimental BDF1 implicit solver (`ImplicitEulerSolver`) but it is not the default, and `SolverSelector` (RK4/BDF1, BDF2 not implemented) is usable as a strategy object
- Ponder-style lab manual item (`chemical:lab_manual`): right-click to open a five-chapter guide (5 chapters / 20 pages, 12 widgets), with a 5 s particle hologram preview; 0.0.1-alpha adds a Ponder animation player (3 chapters / 17 steps, 1220 ticks, pure Java scripts + 2D interface); runs entirely client-side
- The self-test suite is a separate `selftest` source set in 0.0.1-alpha: 31 `com.chemical.debug` files moved to `src/selftest/java` and build only with `-Pselftest`; the production jar carries only the `com.chemical.selftest.SelfTestHooks` gate (0 `com/chemical/debug` entries)
- **V9-a.1 multiblocks**: `chemical:multiblock_controller` plus `data/<namespace>/multiblocks/*.json` (schema 1; `chemical:large_reactor` is a 5×5×6 CSTR, scaled by `per_interior` to 17,500 mL; `chemical:distillation_tower` is 3×7×3, 8,500 mL / 22 stages). The controller syncs a transient view through its update tag (status, maturity, ports, up to 32 diagnostics, load report); `MultiblockMenu`/`MultiblockScreen` use the vanilla menu button channel with a 64-block server-side gate; JEI shows a `chemical:multiblock` page for each built-in pattern (controller and material blocks as catalysts/inputs); manual pages 5.4/5.5 were added; `/reload` with a world data pack atomically overrides patterns (keeping the last working version if parsing fails). Author guide: [docs/multiblock-datapacks.md](../docs/multiblock-datapacks.md)
- Configurable benchtop machines: heating mantle temperature (20-400 C) and magnetic hot plate temperature + stir speed (0-1200 RPM), adjusted in a settings screen
- Reaction kinetics: rate constants / activation energy / order-based rate laws / catalyst rate order; reversible reactions reach their Keq equilibrium (Van't Hoff anchored at 298.15 K) and can also proceed from the product side
- Pump flow driven by (effective) RPM, cooling jacket throughflow, bounded snapshot sync; optional JEI information categories and Create-compatible scaffolding
- Solvent systems: numeric pH in water, acidity scale in organic solvents
- Concentration-dependent kinetics (`orders`), catalyst deactivation, and heat conduction between adjacent containers
- Content packs: `content_pack.json` schema version, data pack + config manifest merge, startup reference checks, `/chemical vessel export|clear` for removed content
- Pluggable node behaviors and reaction operations: data packs reference registered behaviors, and third-party mods can add operations without engine changes
- Pipe block entities with fluid buffers: liquids/gases actually flow along the player's pipe layout
- Distillation can deposit into pipes and be delivered to receivers through the network
- Fluid transport primitives: mass-conserving liquid/gas level equalization in apparatus networks
- Runtime apparatus: JSON-defined placeable apparatus at runtime share one generic block/item (id stored in NBT), `/chemical reload` refreshes definitions, and removed definitions degrade to placeholders
- Apparatus networks: containers/pipes/pumps form discoverable networks (`/chemical debug network`), idle networks sleep
- Port standard (ground joint/flange/pipe/thermometer), with leak diagnostics
- Continuous network-based distillation/filtration/separation feeding receivers
- Removable content: `content_pack.json` disable/remove + `/chemical audit content`
- Gas compressor: pressurizes sealed containers above +200 kPa, persists and vents correctly, and now also shifts gas-phase equilibria; comparator reads 15 at runtime
- Receiver overflow: when a receiving flask is full, material stays in the still (or is returned) instead of being silently lost
- Condenser efficiency: air < Liebig/Allihn < coil condenser, scaling distillate recovery accordingly
- Visible reaction states: bubbles / reflux dripping / precipitate crystals shown as particles (broadcast by the server, so visible on dedicated servers too)
- Reaction conditions: pH and pressure windows decide whether a reaction can proceed; multi-channel reactions additionally gate by channel on solvent, functional groups, catalyst activity, poisons/regeneration, and phase
- Differentiated glassware: cylindrical/pear-shaped/pressure-equalizing funnels and a distillation head with a thermometer port
- Performance budget self-test: 20 active reactors **20.91 us/tick/reactor** (budget 2 ms); 20 networks / 100 nodes about 230 us/tick; 10-stage distillation column fixed step **P95 0.448 ms**
- `/chemical` debug commands (also usable as `/chemistry`): dump substances/reactions, debug reactor/network/panel/pour, reload data tables, and give reagents with `give substance`; `/chemical routes <target> [maxSteps]` and `/chemical vessel channels [pos]` expose route discovery and channel metrics from the server console/RCON
- Reactor status GUI (right-click with an empty hand): substances, temperature, pressure, pH, progress, warnings
- Burette titration with a numeric pH endpoint
- Sealed-container pressure (ideal gas), configurable overpressure relief and overheating "bumping"
- Every stoichiometric reaction conserves elements — enforced by the data audit
- Thermal decomposition table: substances decompose above their stability temperature (nitric acid, urea, oxalic acid, ...)
- Purity travels with the material: pour out 68 % acid and 68 % actually enters the beaker, across save/load and funnels
- Passivation: aluminum/iron do not react with cold concentrated nitric or sulfuric acid
- Minimum-boiling azeotropes limit distillation (95.6 % ethanol, 68 % nitric acid, 20.2 % hydrochloric acid)
- Dilution safety: exotherm, plus the "never pour water into concentrated acid" splatter
- Placed containers scale with capacity (100 mL - 10 L), and contents render as a colored liquid surface / gas haze
- Contents are stored in item/block NBT and can transfer between any containers (pour / scoop); breaking a container drops it with its contents, and breaking other blocks returns their items
- Reactions run only in suitable containers (organic chemistry first, all data-driven)
- Gases must be sealed — otherwise they **leak, with particle effects and hazards**
- Create-style modular apparatus: attached devices are 3D models that depend on their container and drop when the container is disassembled
- Create-style piping: pipes are buffers (250 mL each), pumps circulate fluid along the player's pipe layout; a pump's tank holds 2 L of water and can self-prime up to 1 L from adjacent water blocks
- Full documentation index: [docs/README.md](../docs/README.md); flowsheets/production lines in [11](../docs/11-p3-flowsheet.md); structure sandbox/reaction channels/routes in [12](../docs/12-p3.6-sandbox.md); polymers/survival economy in [13](../docs/13-p3.7-economy.md); trends/PID/visualization in [14](../docs/14-p3.8-visualization.md); saves/content packs/API in [05 content schema](../docs/05-content-schema.md) and [08 extending](../docs/08-extending.md); developer docs in [docs/developers/](../docs/developers/V17-L3-开发者指南.md); historical milestones/report summaries in [09 changelog and roadmap](../docs/09-changelog-and-roadmap.md)
- Everything is data-driven and replaceable — see [docs/08-extending.md](../docs/08-extending.md); JSON field reference in [docs/05-content-schema.md](../docs/05-content-schema.md); test checklist in [docs/07-testing-and-performance.md](../docs/07-testing-and-performance.md)

### Addon Development

Public extension surface for third-party mods (API `1.1.0`, content pack schema 3):

- [V17-L3-开发者指南.md](../docs/developers/V17-L3-开发者指南.md): register substances/devices/solvers from scratch, `DeviceSpi` ports and `modelId` binding, block/BE/GUI/NBT, addon research records, headless production lines, schema migration.
- [API-CONTRACT-v1.md](../docs/developers/API-CONTRACT-v1.md): public API contract, error codes, scope, and non-goals (V17.1 update).
- [docs/developers/example-pack/](../docs/developers/example-pack/): read-only example pack; `line/` is the V17.1 production-line example, `research/` is an addon's custom research JSON.

## Gameplay Loop (Creative Mode)

1. Use `/chemical give substance <id> [grams] [purity]` to fill the held container with a reagent (or directly receive a filled reagent bottle); common ids can be listed with `python tools/audit_data.py` or `/chemical dump substance <id>`.
2. Place a beaker, right-click with a reagent bottle to pour in, right-click with an empty hand to measure, sneak-right-click to seal/unseal.
3. Place a heating mantle underneath and combine substances to react, e.g. ethanol + acetic acid + a little sulfuric acid at 70 C produces ethyl acetate (the reversible reaction stops at equilibrium; the reverse step is acid hydrolysis).
4. While gas is produced (e.g. fermentation), keep it unsealed and watch the leak effect; collect it into a gas jar by water displacement. After sealing, add a compressor to shift the gas-phase equilibrium.
5. Automation: pump (extract) -> connect the pipe network -> pump (inject) into another container. Pumps circulate based on effective RPM through pipe buffers; a SWITCH thermometer + comparator/redstone-dust loop on the heating mantle holds temperature automatically.
6. Right-click the lab manual to see Ponder-style setup/reading tutorials (including a reactor particle preview); the manual's "Routes" button opens the route browser for multi-step synthesis planning.

## Experiment Index

Ready-to-follow recipes are in [docs/06-gameplay-and-instruments.md](../docs/06-gameplay-and-instruments.md). Selected ones:

| Experiment | Chain |
| --- | --- |
| 95 % ethanol | glucose -> fermentation -> distillation (limited by the azeotrope) |
| Ethyl acetate | ethanol + acetic acid + concentrated sulfuric acid -> esterification (Keq ~ 4) |
| Soap | tristearin + lye + heating/stirring -> soap + glycerol |
| Nitrobenzene | benzene + 68 % nitric acid + concentrated sulfuric acid |
| Fuming nitric acid | potassium nitrate + concentrated sulfuric acid -> 98 % acid |
| Aqua regia | gold + nitric acid + hydrochloric acid -> chloroauric acid |
| Salicylic acid / aspirin | phenol -> phenoxide -> Kolbe-Schmitt -> acidification -> acetylation |
| Sulfuric acid | S -> SO2 -> SO3 (contact process) -> H2SO4 |
| Electrolysis | water, copper sulfate, molten salt, brine (electrolyzer) |
| Purification | filtration, extraction, evaporation, recrystallization, cooling crystallization |
| Multi-channel nitration | toluene + nitric acid at 85 C: ortho/para channels compete (ortho about 1.5×); cooling to 22 C leaves only the ortho channel, heating to 96 C leaves only the para channel |
| Channel switching | ethanol + oxygen at 60 C -> acetaldehyde (Ag); at 130 C -> acetic acid (MnO2); glucose fermentation switches between ethanol (pH 4-5.5) and lactic acid (pH 5.5-7.5) |
| Catalyst poisoning | silver catalyst + sulfur blocks the aldehyde channel; adding hydrogen regenerates it |
| Route planning | `/chemical routes ethyl_acetate 4` or lab manual -> Routes interface lists feeds, intermediates, conditions, and catalysts for multi-step routes |
| Salt / sulfur / lime | mine salt_ore/limestone/sulfur_ore -> grind -> brine/electrolysis, calcination, contact process (SO2 -> SO3 -> H2SO4), HCl |
| Biomass -> coating | peat/straw -> biomass -> glucose -> ethanol -> ethyl acetate -> `protective_coating` (survival chain A) |
| Polymers / recycling | ethylene -> polyethylene -> sheet/pipe/fiber/filter layer/insulation layer; scrap -> regrind, pyrolysis fuel, or PS solvent recovery |
| PID temperature loop | controller next to the heating mantle, container as sensor, set to 40 C -> 0-15 redstone holds 40.19 C / +/-0.19 C |

## Build

```bat
gradlew.bat build        :: jar is in build\libs
gradlew.bat runClient    :: development client
```

## Verification (Self-Managed)

```powershell
powershell -NoProfile -File tools\verify.ps1            :: audit + build + headless self-test + client watchdog
powershell -NoProfile -File tools\verify.ps1 -SkipClient :: do not launch the client
python tools\audit_data.py                              :: data audit only
python tools\jar_audit.py                               :: check models / textures / lang files / recipes inside the jar
python tools\check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn
                                                        :: language key completeness + Java placeholder consistency
python tools\migrate_legacy_ode.py --check              :: P2-era ODE migration check (see note below)
python tools\tune_catalyst_deactivation.py --check      :: catalyst deactivation grades
```

The scripts terminate leftover game server processes, run the headless chemistry self-test (the server stops itself), and replay every documented experiment through the reaction engine; the client smoke test waits for the main menu and then ends the game — no manual supervision needed. Logs are in `tools\logs\`.
A current passing run reports `SELFTEST: OK (2571 checks + 29 walkthroughs)`; `./gradlew test` runs 2296 JUnit tests across 290 suites, and the client smoke test reports 22 render checks.
V9-a.1 evidence (`verify.ps1 -SkipClient`): `MULTIBLOCK: OK` + `MULTIBLOCK-TESTS: OK` (36 Python audit tests), 5 new JUnit suites, and the in-world `MultiblockSelfTest` (place -> form -> break -> BROKEN -> replace -> recover -> save/unload/reload -> drop/place -> `/reload` data pack override). This round's headless run did not execute client smoke, JEI rendering, or menu click tests.
Verified with stated caveats: block-level sync PASS with two real game clients (2/8 -> 1/8 -> 2/8, server-authoritative stream table) (placed objects were visible in both windows within 1.06-1.43 s), and a genuine 2-hour clean 6/33 soak test (7326.7 s, every sample 6/6 CONVERGED, TPS 20.000, MSPT 0.652 ms, no NaN). In that test the original P3.4 line's drift of -239.685 g came entirely from the sulfuric acid catalyst sink (-239.850 g); non-catalytic drift was +0.165 g (PASS). A 10-minute 6/33 bypass run added heap/GC/NIC data (mean heap 927.57 MB, YGC +7 / FGC 0, TPS 20, +24,172 rx / +16,928 tx); in-game content pack hot-injection now passes without a restart (bad packs are rejected and old content is kept).
Still unverified: taking synthesized plastic fuel out in the P3.7 GUI (after the task-94 recipe diagnosis the salt chain itself passed: playerdata salt x2; `/give` proves the item exists, but normal result-slot clicking still fails; product uses/JEI are not fully verified), chunk unload/reload with both clients online, a dedicated 2-hour GC window, and trend sync timing. Fixed UI screenshots are in `evidence/p39/ui-fix/`: controller/overlay PASS, and the reactor condition text now displays fully as `T15-95C · c25%` / `T25-110C · c25%` (advanced content is 2 lines by design; acceptance summary in [09 changelog and roadmap](../docs/09-changelog-and-roadmap.md)).

P4.5 status in 1.46.0: the five new process devices have been opened and adjusted in a real client; P4.4 ContentPack v3 and P4.3 B2/B3 data have automated and dedicated-server evidence. The P4 2-hour soak test and the P4 dual-client run are still in progress and are not yet claimed to pass; 1.46.0 is a release candidate, not `RELEASE_VERIFIED`. See [09 changelog and roadmap](../docs/09-changelog-and-roadmap.md).

> `tools/migrate_legacy_ode.py --check` is a P2-era migration guard: its fixed baseline is the pre-P3.6 123 reactions / 116 top-level ODE entries, while 1.46.0 ships 137 reactions / 130 top-level ODE entries, so it reports a count drift and flags the 13 multi-channel reactions (whose `kinetics` live inside each channel) as missing. It is not a release gate; the data audit and JUnit `P36MultiChannelDataTest`/`ReactionChannelTest` cover the channel schema. See [docs/05 §5.8](../docs/05-content-schema.md).

## Data Files

| Content | Location |
| --- | --- |
| Apparatus | `assets/chemical/apparatus/builtin.json` (generated by `art/data_gen.py`) |
| Substances | `data/chemical/substances/builtin.json` |
| Reactions | `data/chemical/reactions/organic.json` + `p36_multichannel.json` (13 multi-channel reactions / 28 channels) |
| Polymers | `data/chemical/polymer/polyethylene.json` + `polystyrene.json` (descriptors) |
| Worldgen resources | `data/chemical/worldgen/{configured_feature,placed_feature}/*.json` + `data/chemical/forge/biome_modifier/*.json` + loot tables/tags; density in `config/chemical-common.toml` |
| Thermodynamics | `data/chemical/properties/*.json` (layer-one Cp / Antoine / vaporization / enthalpy of formation), `properties/binary/*.json` (P3.5 NRTL/ideal pairs), `properties/solubility/*.json` (P3.5 solubility tables) |
| Textures / models | Generated by `art/mcgen.py apparatus` + `art/gen_block_models.py` |
| Multiblock patterns | `data/<namespace>/multiblocks/*.json` (schema `schema/multiblock_pattern.schema.json`; author guide: [docs/multiblock-datapacks.md](../docs/multiblock-datapacks.md)) |

## Project Structure

```
com.chemical
  ChemConstants shared physical/protocol constants
  core          P3 pure-Java contracts: Units, species, thermo (layer one + P3.5 NRTL/gamma-phi), stream, flowsheet, unitop (P3.4 + P3.5 PFR/distillation/separation); P3.6 sandbox (molecular graph canonicalization, functional-group matcher, reaction templates, graph transformation); P3.7 polymer descriptors; P3.8 telemetry (TrendRecorder/PidController); P3.9 save schema/migration
  api           stable 1.1.0: Substance, SubstanceState, DeviceModelProvider/PropertyProvider SPI, ApiVersion, DeviceSpi, FlowsheetBuilder, SimpleMaterialStream/SimpleInventory
  content       content pack manifest/loader schema 3 (substances, patterns, templates, reactions, routes; schema 3 categories)
  chemistry     SubstanceManager, FormulaParser, FluidTransport, PressureModel, rules, DataSpeciesCatalog
  apparatus     ApparatusType, ApparatusRegistry (data-driven), NodeKind
  apparatus/flowsheet  FlowsheetCompiler, FlowsheetScheduler, WorldFlowDevice, ProcessUnits, WorldCstrReactionModel
  container     IChemicalContainer, SimpleChemicalContainer, capability
  reaction      Reaction(.Kinetics/.Catalyst/.Channel), ReactionRegistry, ReactionEngine, OdeReactionAdapter; route discovery (RouteBrowser/RouteQuery/RouteReport)
  sim           OdeSolver, Rk4Solver, ImplicitEulerSolver (experimental), ChemSolver, Derivatives, ReactionNetwork
  telemetry     TrendService, TrendSources, TrendClientCache, S2C trend packets
  block         VesselBlock, PipeBlock, PumpBlock, HeatingMantleBlock, ContinuousProcessBlock, ControllerBlock, resource blocks, polymer products
  blockentity   VesselBlockEntity, PumpBlockEntity, CoolingJacketBlockEntity, MachineSettingsBlockEntity, ContinuousProcessBlockEntity, ControllerBlockEntity
  apparatus/network  NetworkScheduler, TopologyScanner, NetworkPorts, BalanceSnapshot, nodes
  item          GlasswareItem, VesselItem, ConfigWandItem, LabManualItem, protective coating, raw materials, polymer products
  menu/client   ReactorMenu / MachineSettingsMenu / StatusMenu / ProcessMenu / ControllerMenu / MultiblockMenu, GuideScreen, ProcessScreen, MultiblockScreen, StreamTableScreen, TopologyOverlay, PourScreen
  command       /chemical (alias /chemistry) diagnostics + /chemical flowsheet|stream|balance|routes|vessel channels
  network       ChemicalNetwork (C2S settings/redstone/stream snapshots + S2C trend/stream snapshot packets)
  selftest      separate self-test source set (31 files, moved out of production code in 0.0.1-alpha; only SelfTestHooks gate remains in main)
```

## Translations Welcome

`en_us` is the base language and runtime fallback: **missing keys fall back to `en_us`**, so incomplete translations will not crash the game — but untranslated entries will keep showing the English UI until filled in.

`en_us` and `zh_cn` are kept 100% complete. Other languages welcome (`ja_jp`, `ko_kr`, `ru_ru`, `de_de`, `fr_fr`, `es_es`, `pt_br`, `zh_tw`; check the lang directory for which are currently shipped).
Copy `src/main/resources/assets/chemical/lang/en_us.json` to `<locale>.json` (lowercase `language_region`, e.g. `ja_jp.json`), translate values only, and keep every key and every placeholder (`%s`, `%1$s`, `%d`, `%.1f`, `%%`).
A new language needs at least 95% key coverage and zero placeholder errors.

```powershell
python tools\check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn
pwsh -File tools\check_lang.ps1   # same check via the PowerShell wrapper
```

Terminology follows [LANG-GLOSSARY.md](../docs/developers/LANG-GLOSSARY.md) (**community proofreading in progress**).
No machine translation, placeholder text, or empty values; state the translator and reviewer in your PR.
Full guide in [CONTRIBUTING.md](../CONTRIBUTING.md) (section "翻译指南（Translations）").

## License

Chemical is released under the MIT License.

Copyright (c) 2026 laoxiaoxu

See [LICENSE.txt](../LICENSE.txt) for the full text. The MIT License covers source code, data files, and documentation written in this repository. Visual, audio, and model assets are original to the project as described in [ASSET_NOTICE.txt](../ASSET_NOTICE.txt); Minecraft, Minecraft Forge, and their assets remain the property of their respective owners and are not covered by this license.

## Project Links

- GitHub: <https://github.com/23mdz/laoxiaoxu-chemical>
- Issue tracker: <https://github.com/23mdz/laoxiaoxu-chemical/issues>
- Changelog: [changelog.txt](../changelog.txt)

## Author and Credits

- Author / maintainer: laoxiaoxu (`mod_authors`, shown in the Forge mod list)
- Third-party attributions, Forge / FML / MCP notices, and acknowledgments: [CREDITS.txt](../CREDITS.txt)

## Asset Notice

- [ASSET_NOTICE.txt](../ASSET_NOTICE.txt): sources and licensing scope for this project's textures, models,
  UI art, and sound effects; the repository contains no third-party assets.
- If any third-party assets are introduced later, their source and license must first be recorded in `ASSET_NOTICE.txt`.

## V20/V21 Status (2026-12-19)

- **V20 base version (NeoForge 21.1.268 / MC 1.21.1 / Java 21)**: standalone `neoforge/` project,
  P0–P3 complete (208 substances/147 reactions/60 elements/8 ore types migrated; reactor/tank/pump/mantle;
  `esterification` real ODE; `/chemical uses`, `/chemical route`; live Screen screenshots).
  Only 1 reaction is wired to the real engine; the other 146 are query-only, not yet matching V19 in full.
- **V21 wrap-up**: the installable example content pack `release/chemical-example-pack-0.1.0.zip` is complete and verified
  to load; the client visual checklist is complete. At V21, the
  V17 testmod addon not being reobf'd caused an in-world loading FAIL, and the JEI substance page `routes:` line was not seen in-game;
  both were fixed in V21.1/V21.2.
- **0.0.1-alpha not yet released**: V19-03 human 30 minutes is `PENDING_REAL_HUMAN`; The current 1.20.1 release candidate jar is the file under `release/`.
- **V21.1 technical wrap-up**: testmod reobf jar loads on a real server PASS; GuideScreen English text truncation fixed;
  ALARM 0.5s blinking; the JEI substance page `Chemical Substances` category is still unreachable (recorded as a known limitation).
  Integrated JUnit 290 suites/2284 tests, SELFTEST 2571+29.
- **V21.2 technical wrap-up**: 9 container catalysts registered (`visible=8 all=9`), U page reaches
  `Chemical Substances`; RetortScreen in-game PASS; ALARM two frames PASS; JUnit 290/2287.
- **V21.3 final wrap-up**: JEI routes line page width 176→212, `score=37.50, evidence=DATA_SUPPORTED`
  on the same line, removed `ROUTE_MAX_LINES=4`, very long chains explicitly use `...` keeping chain head/tail/step count (no silent truncation,
  no out-of-bounds); flask/test_tube U pages in-game (4/9 catalysts in-game in total, 5 startup-diagnostic only);
  `process_heater` continuous device ALARM both phases in-game; Chinese GuideScreen in-game. Integrated JUnit
  290 suites/**2296** tests, SELFTEST 2571+29.
  technical residual cleared to zero; only the V19-03 human 30 minutes (`PENDING_REAL_HUMAN`) and the 0.0.1-alpha release remain;
  in-category JEI paging, in-game checks for the remaining integration points, etc. are long-term optional enhancements after V21.
