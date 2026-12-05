# Chemical

A Create-style chemistry and laboratory-glassware mod for Minecraft 1.20.1 (Forge 47.4.28).

Current release: **chemical-1.40.0** (P3.7-P3.9 milestone: survival economy, process control/visualisation and save/API stability; Forge 1.20.1-47.4.28, Java 17). 1.38.0/1.39.0 were not released separately - 1.40.0 is the single merged delivery.

- 99 pieces of data-driven laboratory apparatus (test tubes, flasks, burettes, condensers, funnels, balances, electrolysis cell, ...); every container is placeable, plus 10 continuous process blocks (P3.4: CSTR, vacuum flash drum, heat exchanger, process tank, inline heater; P3.5: PFR, extractor, crystalliser, dryer, equilibrium distillation column) with original models/textures and live ProcessScreen metrics
- 182 chemistry-aware substances (solid / liquid / gas, density, molar mass, melting/boiling points, hazards)
- 136 realistic reactions/operations (129 continuous ODE reactions + 7 unit operations, including **13 multi-channel reaction systems with 28 channels**) gated by assay (purity), temperature, pressure and vessel flags: esterification (reversible, acid hydrolysis is its reverse step), transesterification, Claisen condensation, peptide bonds, soap making, oxidation, fermentation, halogenation, elimination/hydrolysis, nitration, sulfonation, Friedel-Crafts alkylation/acylation, reductions, Kolbe-Schmitt, iodometry, polymerisation, precipitation (solubility rules), metal displacement, electrolysis and refining, thermal decomposition, gas generation, combustion, precipitations, aqua regia, contact-process sulfuric acid, lime chemistry, distillation, staged distillation, reflux, fractional distillation, filtration, extraction, dissolution and cooling crystallisation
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
- **P3.9 versioned saves, content pack v2 and public API 1.0.0**: every persistent block entity stamps `data_version` and migrates v1 -> v2 through a pure-Java chain (failure leaves the original tag byte-identical; update tags are not migrated); content pack manifests can declare substances, functional groups, templates, reactions (with channels) and routes with atomic validate-then-register; `com.chemical.api` 1.0.0 plus `ServiceLoader`-discovered `DeviceModelProvider` / `PropertyProvider` extensions. A real-server old-save round trip passes **41 checks**
- **Redstone automation**: heating mantle / stirrer and pump run in MANUAL, ANALOG (signal/15 scaling) or SWITCH (full setting while powered) mode; the dropping funnel has a REDSTONE dose mode; the thermometer outputs either a 20-400 C LINEAR level or a latched SWITCH with setpoint + hysteresis. A comparator/dust loop holds a 3 L reactor at 65 +/- 0.25 C (+/-0.5 C assertion band)
- Energy balance: reaction enthalpy x heat capacity drives temperature (real enthalpies for combustion/neutralisation), not a fixed step; the RK4 fallback never creates mass at its minimum step
- Pure ODE simulation kernel (`com.chemical.sim`): dense stoichiometric matrix, RK4 with sub-steps, zero-allocation hot path, JUnit dynamics tests (**748 tests in 89 suites**, 1.40.0); an experimental BDF1 implicit solver (`ImplicitEulerSolver`) is included but not the default, and `SolverSelector` (RK4/BDF1, BDF2 not implemented) is available as a strategy object
- Ponder-style lab manual item (`chemical:lab_manual`): right-click opens a three-chapter guide (3 chapters / 10 pages / 9 controls) with 5 s particle hologram previews; fully client-side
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
python tools\migrate_legacy_ode.py --check              :: P2-era ODE migration check (see note below)
python tools\tune_catalyst_deactivation.py --check      :: catalyst deactivation tiers
```

The script kills stale game servers, runs the headless chemistry self-test
(the server halts itself), replays every documented experiment through the
reaction engine, and for the client smoke test it waits for the main menu and
then kills the game - no human supervision required. Logs land in `tools\logs\`.
A green run currently reports `SELFTEST: OK (2031 checks + 29 walkthroughs)`;
`./gradlew test` runs 748 JUnit tests in 89 suites, and the client smoke test reports 22 render checks.
Verified with caveats: two real game clients (2/8 -> 1/8 -> 2/8, server-authoritative stream table;
block-level sync not tested) and a true 2-hour clean 6/33 soak (7326.7 s, 6/6 CONVERGED every sample,
TPS 20.000, MSPT 0.652 ms, no NaN). Its raw P3.4 line drift -239.685 g is fully the sulfuric-acid
catalyst sink (-239.850 g); non-catalytic drift is +0.165 g (PASS).
Still unverified: P3.7 GUI salt+recycling crafts, content-pack hot injection in a running client,
and heap/GC/packet metrics. Post-fix UI screenshots are in `evidence/p39/ui-fix/`: controller and
overlay PASS, reactor layout PASS with a residual advanced-condition text truncation
(see `docs/p3/p3.9-report.md` and `docs/p3/p3.9-final.md`).

> `tools/migrate_legacy_ode.py --check` is a P2-era migration guard: it still expects the pre-P3.6
> 123 reactions / 116 top-level ODE entries and therefore reports the 13 multi-channel reactions
> (which carry `kinetics` inside each channel) as missing. It is not part of the release gate; the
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

## Project layout

```
com.chemical
  ChemConstants shared physical/protocol constants
  core          P3 pure-Java contracts: Units, species, thermo (tier-1 + P3.5 NRTL/gamma-phi), stream, flowsheet, unitop (P3.4 + P3.5 PFR/distillation/separation); P3.6 sandbox (molecular graph canonicalisation, functional-group matcher, reaction templates, graph transformation); P3.7 polymer descriptors; P3.8 telemetry (TrendRecorder/PidController); P3.9 save schema/migration
  api           stable 1.0.0: Substance, SubstanceState, DeviceModelProvider/PropertyProvider SPI, ApiVersion
  content       content pack manifest/loader v2 (substances, patterns, templates, reactions, routes)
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
  menu/client   ReactorMenu / MachineSettingsMenu / StatusMenu / ProcessMenu / ControllerMenu, GuideScreen, ProcessScreen, StreamTableScreen, TopologyOverlay, PourScreen
  command       /chemical (alias /chemistry) diagnostics + /chemical flowsheet|stream|balance|routes|vessel channels
  network       ChemicalNetwork (C2S settings/redstone/stream snapshot + S2C trend/stream snapshot packets)
  debug         self-test suites (legacy removal, redstone control, thermal scenarios, organic types, flowsheet, continuous units, production line, P3.5 devices, distillation column, P3.6 channels, P3.7 worldgen/polymer/economy, P3.8 controller, P3.9 save migration)
```
