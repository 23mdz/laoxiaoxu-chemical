# Perf & readability audit — chemical 1.30.0 (Forge 1.20.1, Java 17)

Scope: entire `src/main/java/com/chemical` tree (122 files). Read-only review: no source was modified.
Budget reference: `docs/07-testing-and-performance.md` §7.4 — 20 networks / 100 nodes < 2 ms/tick,
20 reactors ≈ 20 µs/tick/reactor; tick model per `docs/02-architecture.md` §2.3 and `03-simulation-kernel.md`.

Method: static evidence (grep counts, call-site frequency from the tick registration in `ChemicalMod.onLevelTick`
and the `BlockEntityTicker` loops), plus quoting of the smallest relevant snippet. Nothing here is a speculative
rewrite: every item names the call chain that makes it hot and the smallest fix that keeps behaviour.

Frequencies used below: *per tick* = every server level tick, *per 10 ticks* = the reaction/network node throttle
(`VesselBlockEntity.tick:342`), *per 20 ticks* = the sync throttle (`:346`), *per frame* = client render.

Positive findings worth recording:

- No `TODO` / `FIXME` / `XXX` / `HACK` anywhere in `src/main` (the only regex hit is `Double::doubleValue` in
  `util/ContainerItemBehavior.java:310`). The codebase is clean of parked work.
- The pure kernel (`com.chemical.sim`) is genuinely allocation-free per step (as documented); the cost is in the
  *adapters around it* (P0-2), not in RK4.
- `client/GlassGeometry` is allocation-free (verified: no `new` in any draw primitive).

Line counts measured with an all-lines count (`Get-Content | Measure-Object`): `ChemistrySelfTest` **2063**,
`ReactionEngine` **1344**, `NetworkSelfTest` **1141**, `VesselBlockEntity` **949**, `VesselInteractions` **446**.
(The numbers in the task brief — 1892/1245/858 — are non-blank-line counts; the ranking is unchanged.)

---

## P0 perf risks (measured/reasoned)

### P0-1 `findMatching()` scans all 122 reactions, and no candidate index exists

- `reaction/ReactionEngine.java:903-1043` — `for (Reaction r : ReactionRegistry.all())` at `:908`.
- `reaction/ReactionRegistry.java:111-114` — `all()` returns `List.copyOf(PRIORITY)`: a fresh 122-element array
  copy **per call**. `rebuildPriority()` (`:50-60`) sorts by priority but builds **no substance index**; the only
  indexes that exist (`reactionsProducing/Consuming`, `:63-104`) are linear scans used by JEI/the audit, never by
  the engine.
- Evidence of scale: 122 reaction objects, 178 `vessel_flags` entries across them, 9 of them `solver:"ode"`.
- Per scan, inside the loop:
  - `:912-913` `r.vesselFlags().stream().allMatch(host::supports)` — a `Stream` + lambda **for every one of the
    122 reactions** (178 total flag checks), and every `supports()` allocates `BlockPos` + does a
    `getBlockState` (see P1-5).
  - `:915-916` reads `container.getTemperature()` twice per reaction.
  - 7 further `.stream()` sites fire for reactions with special `op` (`:944, 947, 957, 970, 979, 992, 1001, 1014`).
- Frequency: `refreshMatch()` (`:338-355`) re-matches when the container dirty flag is set; a running reaction
  mutates contents on every execution, so **an actively reacting vessel re-scans all 122 reactions every 10 game
  ticks** (fallback 60 ticks when idle). `eligibleOdeReactions()` (`:1167-1209`) then does the *same* scan again
  every 10 ticks for ODE reactors.
- Cost per scan ≈ 122 Streams + 122 `BlockPos` + 122 `BlockState` reads + 2×122-element array copies + Optional
  garbage from the registry lookups — roughly 1.5–2.5 k short-lived objects per scan per reactor.
- Fix (smallest useful): build `Map<String, List<Reaction>> byInput` + `byCatalyst` in
  `ReactionRegistry.rebuildPriority()` (covers `inputs`, `catalysts`, and step inputs, because `consumes()` already
  enumerates exactly those). In `findMatching()`, iterate the union of the lists for the container's current ids
  (≤8 species → ~5–12 candidates) and keep a `ALL` fallback only for the ODE path. Replace the flag stream with a
  loop over a resolved `boolean[]`/`Set<String>` of vessel flags computed once per scan. `/chemistry reload`
  already rebuilds the priority list, so the index rebuilds with it.
- Risk: **medium**. Matching order must stay identical (priority list order is the tie-break), passivation/pH/op
  branches must be kept, and reactions that legitimately match "empty-handed" (the `filter/extract/distill`
  branches test container shape rather than a specific input) must be added to a small always-candidate list.

### P0-2 The ODE adapter rebuilds the entire kernel every 10 ticks

- `reaction/OdeReactionAdapter.java:81-127` and `:194-201`; called once per ODE step from
  `ReactionEngine.java:173`.
- Per call it allocates: `LinkedHashSet<String> ids` (`:81`), `List<Species>` (`:90`), `LinkedHashMap index`
  (`:91`), `Map<String,Double> reactants` + `products` per reaction (`:231-232`), `List<ReactionSpec>` (`:101`),
  `List<String> specIds` (`:102`), a `ReactionNetwork` (`:123` — compiles `double[][] stoich`/`order` and 6 arrays),
  a `ChemSolver` + a fresh `Rk4Solver` (`:124-125` — preallocates `n/trial/delta/k1..k4`), a `SimState`
  (`double[]`, `:127`), a `SimulationInput` (`:137`), and a `LinkedHashMap rates` (`:194`, `Map.merge` on boxed
  `Double`).
- Frequency: once per ODE reactor per 10 ticks (the adapter integrates 0.5 s per call, `:38`). For the documented
  20.87 µs/tick/reactor that means **≈200 µs per step**; RK4 itself is 0.58 µs/step — essentially all of the
  measured reactor cost is this rebuild, not the integrator.
- Fix: cache `{sorted species ids, sorted reaction ids, volumeL} → {network, solver, SimState, SimulationInput,
  index}` on the host (per `ReactionEngine` instance) and reuse. Rebuild only when the key changes (normally once
  per reaction episode). Keep a single reusable `LinkedHashMap<String,Double>` for `rates`, or return the
  `double[]`/`specIds` pair so the panel can format lazily (`ReactionEngine.getLastOdeRatesMolPerTick` is only read
  by `getUpdateTag`, once per 20 ticks).
- Risk: **medium-low**. `SimState` must still be re-seeded from the container each step (it is), and stale solvers
  must be dropped when species/reactions change; a wrong cache key silently drops species.

### P0-3 `setChanged()` every 2 ticks from the cooling jacket keeps the chunk permanently dirty

- `blockentity/CoolingJacketBlockEntity.java:81` — `if (jacket.tickCounter % 2 == 0) jacket.exchangeHeat(level);`
- `:104-105` — inside the per-neighbour loop: `vessel.setChanged(); setChanged();`
- This runs whenever `UA*(T_vessel - T_coolant) > 0`, i.e. for essentially the whole lifetime of a running reaction.
- Consequence: `BlockEntity.setChanged()` marks the chunk unsaved, so the chunk is **always** dirty; every autosave
  serializes the whole chunk (and `VesselBlockEntity.saveAdditional` → `container.serializeNBT()`). The same pattern
  appears at `blockentity/PumpBlockEntity.java:107` (self-priming, every 10 ticks) and `:124-125` (every transfer).
- Fix: latch it — remember the last persisted temperature per container and only `setChanged()` when it moved by
  ≥0.5 K, and never from the jacket to the vessel (the vessel's own tick already pushes its state out via the
  update tag). A `setChanged()` on remove/unload is enough for the on-disk copy.
- Risk: **low**. A crash loses ≤1 s of temperature; contents are unaffected.

### P0-4 Each vessel sync builds the container NBT twice (signature + update tag)

- `blockentity/VesselBlockEntity.java:346-351` (the 20-tick gate), `:433-440` (`sendIncrementalSync` →
  `sendBlockUpdated`), `:443-452` (`syncSignature()` → `container.serializeNBT().hashCode()`), `:765-824`
  (`getUpdateTag()` serializes the container *again*).
- Frequency: a heating/reacting vessel sets `needsSync` almost every tick (`:486`, `:493` via `updateTemperature`,
  `:425` via `conductHeat`, `:141` `doseTick`, `:640` `runReactionTick`), so the pair runs **every 20 ticks per
  active vessel** — `syncSignature()` builds a throwaway `CompoundTag`/`ListTag`/`StringTag` tree with
  `purity`+`dissolved` per entry just to compute an `int`, then `getUpdateTag()` builds the real one.
- Extra cost in the same packet: `:814` `adjacentJacket()` → 6× `getBlockEntity` + one `Direction.values()` copy.
- Fix: add a monotonic `contentsVersion` (increment in `insert/extract/setPurity/setDissolved/clear` in
  `container/SimpleChemicalContainer.java`) plus cheap fields the container already has; signature =
  `(version, round(T*2), sealed, reactionId.hashCode(), progress)`. Then NBT is built only when a packet is really
  sent. Hoist the jacket lookup into the tick body.
- Risk: **low**.

### P0-5 Topology rebuild calls `getPorts()` up to 7× per node (port lists rebuilt per edge)

- `apparatus/network/TopologyScanner.java:45` — `for (NetworkPort port : node.getPorts())` (one full list per node).
- `:51` → `:65-72` `portConnects(other, …)` calls `other.getPorts()` **again**, once for every connecting face that
  was already discovered in the previous node's list.
- Each `getPorts()` allocates `new ArrayList<>(6)` + 6 `NetworkPort` records + 6 `BlockPos` (`worldPosition.relative`)
  + 6 `getBlockState` reads. Implementations are four copies of the same scan:
  `blockentity/VesselBlockEntity.java:847-863`, `PumpBlockEntity.java:200-214`,
  `CoolingJacketBlockEntity.java:130-144`, `PipeBlockEntity.java:72-83`.
- Net: up to ~7 × (6 records + 6 `BlockPos` + 6 block reads) ≈ 42 records / 42 `BlockPos` / 42 block reads per
  node per scan. `NetworkScheduler` rebuilds up to 64 seeds per tick (`NetworkScheduler.java:25`), which is the most
  plausible source of the documented **worst-case 906 µs** for 20 networks/100 nodes.
- Fix: compute the port table once per scan (`Map<BlockPos, NetworkPort[]>`, or an `EnumMap<Direction, NetworkPort>`)
  and pass it into `portConnects`. A pipe's ports depend only on its `BlockState`, so they can be cached on the BE
  and invalidated in `onBlockStateChange`/`onLoad`.
- Risk: **medium** — port type/seal semantics must stay byte-identical (they decide `NetworkEdge` creation).

### P0-6 `stillValid()` re-reads every node's block entity every tick

- `apparatus/network/NetworkScheduler.java:75-81` — for every network, every tick: `network.stillValid(level)`.
- `apparatus/network/ApparatusNetwork.java:289-295` — `level.getBlockEntity(pos)` + `node.getNodePos().equals(pos)`
  **per node**, every tick. Also `:75` `new ArrayList<>(state.networks)` and `:77` `recomputeActive()`'s
  `nodes.values().stream().anyMatch(...)` allocate per tick.
- Magnitude: 100 nodes → 100 chunk/BE lookups + 100 `BlockPos.equals` per tick, all redundant with the dirty-set
  that already receives every placement/removal (`NetworkScheduler.invalidate`, called from each BE's `onLoad`
  — and the neighbour positions are added too, `:57-58`).
- Fix: drop the per-tick sweep; validate on `invalidate` and keep a `every 20 ticks` safety sweep. In the sweep use
  an index loop over `state.networks` instead of the defensive copy, and replace the stream with a plain `for`.
- Risk: **low-medium** — verify every block class calls `invalidate` from `onRemove`/`onLoad` (`PipeBlock`,
  `PumpBlock`, `VesselBlock`, `CoolingJacketBlock`); a missed one would leave a stale network for ≤1 s.

---

## P1 perf wins

### P1-1 `flow()` allocates two lists per edge per tick (gas equalisation always runs)

- `apparatus/network/ApparatusNetwork.java:124-159`; `:155` `equalizeGas(ca, cb, FLOW_GAS_GRAMS)` runs for
  **every** non-jacket edge.
- `chemistry/FluidTransport.java:88-89` — `List<String> gases = gases(a); gases.addAll(gases(b));` → two `ArrayList`s
  per call plus a duplicated id scan. `:51`/`:70` `liquids()` another `ArrayList`; `:108-118` `liquidVolume()` is a
  full content pass and `lessLiquid()` (`ApparatusNetwork.java:116-121`) calls it **twice** per non-pipe edge; `:144-155`
  `getOrFallback` per substance per pass.
- Frequency: per tick, per edge, per active network (≈100 edges in the documented budget → 200–400 lists/tick).
- Fix: allocation-free iteration — pass a reusable scratch `ArrayList<String>` field (cleared per call) or loop each
  container's keySet twice; compute `liquidVolume(a)`/`liquidVolume(b)` in one method with a shared `double[2]`
  out-param.
- Risk: **low** (mass conservation is in `move()`; these are read-only prep passes).

### P1-2 `flowJackets()` builds a set + a list per jacket per tick and rescans all edges twice

- `ApparatusNetwork.java:209-230`: `new java.util.LinkedHashSet<>()` `:211`, then for each jacket
  `new java.util.ArrayList<>()` `:223` and a **full** `edges` scan `:224-230` that does
  `edge.a().equals(jacket.getNodePos())` / `edge.b().equals(...)` (`:227-228`).
- Frequency: per tick while any jacket is in an active network.
- Fix: build `Map<NetworkNode, List<NetworkNode>> adjacency` once in the constructor / `notifyTopologyChanged()`
  and store `List<NetworkNode> jackets` as a field; the per-tick pass becomes one loop with no allocation.
- Risk: **low**.

### P1-3 `behaviorIds()` + `behaviorsFor()` allocate 5+ collections per node per tick

- `apparatus/network/behavior/NetworkNodeBehaviorRegistry.java:50-59` (`new ArrayList<>` per node per tick) and
  `:62-76` (called from every `onNetworkTick`).
- `blockentity/VesselBlockEntity.java:872-882` — `new ArrayList<>(getTypeOrPlaceholder().behaviors())` (Optional +
  registry lookup), `idsFromFlags()` which allocates a `LinkedHashSet` per attachment (`:81`), then
  `new ArrayList<>(new LinkedHashSet<>(ids))` — i.e. 3 lists + 1–2 sets + 1 Optional per attachment, **every tick,
  per vessel in an active network**.
- Fix: cache the resolved `List<NetworkNodeBehavior>` on the vessel, invalidated in
  `addAttachment`/`detachLast`/`load`/`onLoad` (attachments change on interaction only). `idsFromFlags` can return a
  shared immutable constant list.
- Risk: **low** — the only invalidation paths are the attachment mutators, both already call `setChanged`.

### P1-4 The vessel re-resolves "machine below" ~6–10× per tick

- `VesselBlockEntity.java` chain in one tick: `:331` `hasHeatSource()` → `:598` `isHeatedByMachine()` →
  `:545` `getBlockState(worldPosition.below())` + `:550` `MachineSettingsBlockEntity.below(...)`;
  `:480` `useThermalModel()` → `:500` `machinePowerWatts()` → `:512` `below(...)`; `:483` `heatTarget()` →
  `isHeatedByMachine()` again; `:484` `machinePowerWatts()` again; `:466` `updatePressureBoost()` →
  `worldPosition.below()`; `:599` `getBlockEntity(below())`.
- `MachineSettingsBlockEntity.below()` (`:145-150`) allocates a `BlockPos` (`vesselPos.below()`) **plus** an
  `Optional` on every call. Net ~10–12 `BlockPos` + 3–4 `Optional` + 2–3 `Direction.values()` clones
  (each `values()` clones the 6-element enum array — 21 call sites repo-wide) per vessel per tick.
- `reaction/VesselReactionHost.java:59` reads `level.getBlockState(getBlockPos().below())` *unconditionally* at the
  top of `supports()`, before the `HEATER`/`STIRRER` branches that need it — so every flag query (178 per match
  scan, see P0-1) pays a `BlockPos` + `BlockState` even for `"MIXES"`.
- Fix: resolve `machineBelow`, `jacket`, `heatSource`, `stirRpm`, `powerWatts` once at the top of `tick()` into
  locals (or a small per-tick record) and pass them down; move the `below` read in `supports()` behind the
  `HEATER`/`STIRRER` tests. Add `private static final Direction[] FACES = Direction.values()` to the BE classes
  and use it in the loops.
- Risk: **low**.

### P1-5 `findMatching()` re-reads temperature and re-resolves every flag per reaction

- `ReactionEngine.java:915-916` — `container.getTemperature()` twice for each of 122 reactions;
  `:912-913` — full flag resolution per reaction (see P0-1); `:926` — `PhCalculator.estimate(container)` per
  ph-gated reaction (latent: 0 reactions currently declare `ph_range`, so this is a trap for content authors, not
  a current cost — fix it while touching the loop).
- Fix: hoist `temp` (already known in `refreshMatch`), compute the vessel's supported-flag set once per scan
  (type + attachments + machine below), compare with `r.vesselFlags()`; compute pH at most once per scan.
- Risk: **low**.

### P1-6 `eligibleOdeReactions()` duplicates the 122-scan every ODE tick

- `ReactionEngine.java:1167-1209` — `new ArrayList<>` per call, `r.vesselFlags().stream()` at `:1175`, and the same
  temperature/flag/condition gates that `findMatching` just evaluated. Called from `:166` on every ODE tick.
- Fix: fold both passes into one: one indexed candidate walk that returns the best legacy match *and* fills a
  reusable ODE `ArrayList<Reaction>` (cleared, not reallocated). With P0-1 this is nearly free.
- Risk: **low** (`findMatching` already returns the primary reaction; the ODE list is a superset filter).

### P1-7 Client screens rebuild every line every frame

- `client/ReactorScreen.java:85-232`, per frame: ~14 `String.format` (`:103,106,112,116,121,162,178,193,207,208,215,216`),
  ~15 `Component.translatable(...)` allocations, and up to 8× `Component.literal(..).copy().append(String.format(..))`
  (`:177-179`, `:192-196`).
- Same method: `:115-116` calls `PhCalculator.estimate(container)` **twice**; `:110` `PressureModel.pressureKpa`
  (two full content passes); `:226` `getPortSeal()`; `:230` `hasMissingContent()` →
  `VesselBlockEntity.missingContentIds()` (`:168-174`) allocates an `ArrayList` + one `Optional` per content id —
  **per frame**; `:245` `getBlockEntity` per frame.
- `client/StatusScreen.java:88-149` has the same shape (5 `String.format` + 5 `translatable` + 2 `getBlockEntity`
  per frame).
- Fix: build the panel lines into a cached `List<Component>`/`String[]` and rebuild on a 5–10 tick timer or when
  `vessel.syncCount()` changes; compute pH/pressure once into locals from the already-synced snapshot.
- Risk: **low** (display-only; the fields are already server-authoritative snapshots).

### P1-8 Renderer does registry + block-state work per frame

- `client/VesselBlockEntityRenderer.java:71` `container.getTotalVolume()` (full pass, `getOrFallback` per entry) and
  `:80-88` a second pass calling `container.getVolume(id)` per entry — both per frame.
- `:125` `be.getStirRpm()` → 2 `getBlockState(below)` + `Optional` (`VesselBlockEntity.java:577-586`) per frame.
- `:129` `AttachmentModels.kindOf()` → `ApparatusRegistry.getOrFallback` + shape lookup per attachment per frame
  (`AttachmentModels.java:258-262`).
- `AttachmentModels.java:75` and `:115` allocate `new float[]{…}` per attachment per frame.
- Fix: cache dominant-substance colour + fill fraction on the BE (invalidate on contents change / update tag);
  push `stirRpm` into the synced snapshot; resolve `Kind` per attachment id once (static `HashMap<String,Kind>`);
  make the two `float[]` literals `static final float[]`.
- Risk: **low**.

---

## P2 readability

### P2-1 `VesselBlockEntity` is a god class — 949 lines, six responsibilities

`blockentity/VesselBlockEntity.java`: container+dosing (`:48-142`), attachments/seal (`:284-321`), thermal
(`:477-613`), NBT/sync (`:694-824`), network node (`:826-932`), particles (`:354-377`). Split into
`VesselThermal` (~140 lines incl. `machinePowerWatts`/`heatTarget`/`coolingRate`/`updateTemperature`),
`VesselSnapshot` (signature + `getUpdateTag`, ~110), `VesselAttachments` (~60). Benefit: the per-tick path becomes
one readable screen and thermal logic gets unit-testable without MC. **Risk: medium** — NBT keys and
`getUpdateTag` payload must not change (`docs/02-architecture.md` §2.5 is a compatibility contract).

### P2-2 `ReactionEngine` is a god class — 1344 lines, one 175-line `tick()`

`reaction/ReactionEngine.java:133-308` mixes ODE dispatch, the legacy state machine, side/over reactions and serial
steps. Split: `ReactionMatcher` (`:338-355`, `:903-1043`, `:1167-1210`), `ReactionOperations` (`:504-755`:
dissolution / crystallisation / refining / distillation / filtration / extraction), `ReactionGasEffects`
(`:1301-1343`). Benefit: the hot matcher becomes independently testable and optimisable (P0-1 lands cleanly).
**Risk: medium-low** — pure code moves, but `StubHost`-based tests in `ChemistrySelfTest` reach several package
methods.

### P2-3 `ChemistrySelfTest` — 2063 lines, 50+ static `void` test methods in one class

`debug/ChemistrySelfTest.java:24` is the only shared helper (`check`); `:34-94` `run()` calls ~50 methods
(`:94-2050`). Split by domain — `KernelSelfTest` (energy/kinetics/ODE), `OpsSelfTest` (dissolution / distillation /
crystallisation), `ContentSelfTest` (reload/compat/passivation) — with `SelfTestSupport.check`. Benefit: navigable,
parallel-editable, reviewable in slices. **Risk: low**, but `tools/verify.ps1` asserts check names and counts: keep
names/order and the `FAILURES` counter semantics.

### P2-4 Four copies of the 6-face port scan; three empty `onNetworkTick` bodies

`VesselBlockEntity.java:847-863`, `PumpBlockEntity.java:200-214`, `CoolingJacketBlockEntity.java:130-144` are
identical modulo the class name (same `new ArrayList<>(6)`, same `if (level == null) return ports;`, same 4-way
`instanceof` connect test); `PipeBlockEntity.java:72-83` is the same shape reading block state. Empty
`onNetworkTick`: `PipeBlockEntity.java:86-89`, `PumpBlockEntity.java:217-220`,
`CoolingJacketBlockEntity.java:147-150` (with "/* … */" comments explaining the emptiness).
Do: `NetworkPorts.tubeFaces(level, pos, sealed)` helper + make `NetworkNode.onNetworkTick` `default {}`.
Benefit: −70 lines, one place for port rules, removes 3 no-op overrides. **Risk: low**.

### P2-5 Three copies of the 6-neighbour vessel/jacket scan

`ReactionEngine.findNeighborVessel()` `:830-844`, `DistillationNode.receiver()` `:55-67`,
`VesselBlockEntity.adjacentJacket()` `:919-926`, and `VesselReactionHost.adjacentJacket()` `:128-136` (a literal
duplicate of the previous one). Do: one `Adjacent.vessel(level, pos, exclude)` /
`Adjacent.jacket(level, pos)` in `com.chemical.apparatus`. Benefit: −50 lines and one hot-loop shape to optimise
(P1-4). **Risk: low** (pure lookups; keep the "first match wins" iteration order).

### P2-6 611 inline `com.chemical.*` fully-qualified names instead of imports

Counted repo-wide: 611 sites. Worst files: `ChemistrySelfTest` 195, `NetworkSelfTest` 99, `ChemicalMod` 59,
`VesselBlockEntity` 48, `ReactionEngine` 37, `ApparatusNetwork` 18. Examples:
`VesselBlockEntity.java:154-159, 172, 253, 257-259, 410, 466-468, 512-513, 546-547, 918-926`;
`ReactionEngine.java:134, 166-167, 317-318, 437, 483, 510, 538, 570`.
Do: import + mechanical rewrite starting with the 3 non-debug files (103 sites, zero behaviour change), then debug
files. Benefit: readable signatures, dead-import detection, easier navigation. **Risk: very low**. No
`checkstyle`/`spotless` rule is in the build, so nothing enforces this today.

### P2-7 Dead / duplicated surface in the vessel BE

- `VesselBlockEntity.java:77-87` — **two stacked javadoc blocks** before `requestSync()`, which is a one-line alias
  of the private `markForSync()`; the real flag has three names (`requestSync`, `markForSync`, `needsSync`).
- `:210-228` — `getSimEntryIds/getSimEntryMoles/getSimRateIds/getSimRates` return the **live mutable** `ArrayList`s;
  any caller (menus, tests, commands) can corrupt the panel state. Return `List.copyOf(...)` or `Collections.unmodifiableList`.
- `ReactionEngine.java:1289-1292` `getConversion()` is exactly `getProgress()`; `ThermalModel.java:62-65`
  `heatCapacity()` only delegates to `EnergyBalance`; `FilterNode.java:65-68` `roles()` is documented as "kept for
  the debug command" — verify with `grep` before deleting.
  Benefit: −30 lines, removes a shared-state hazard. **Risk: very low**.

### P2-8 Magic numbers that duplicate constants that already exist

- `1500.0` (max temperature) — 6 sites: `ReactionEngine.java:244, 424, 1162`, `ThermalModel.java:55`,
  `OdeReactionAdapter.java:184`, `sim/Rk4Solver.java:138` (kernel clamp).
- `293.15` (K offset) — 8 sites; `ThermalModel.AMBIENT_C` exists but is Celsius-only, so every call site re-derives.
- `8.314` / `8.314462618` — 5 sites; `PressureModel.GAS_CONSTANT` (`:13`) exists and `OdeReactionAdapter.java:242`
  still hardcodes the long form.
- `0.05` (seconds per tick) — 9 sites; `CoolingJacketBlockEntity.DT` (`:43`) and `OdeReactionAdapter.DT_SECONDS`
  (`:38`) exist, yet `VesselBlockEntity.java:485` passes the literal.
- Snapshot caps `12` / `6` in `VesselBlockEntity.getUpdateTag():786, :799` — documented as "前 12 种 / 前 6 条" in
  `docs/02-architecture.md` §2.5 but not named anywhere in code.
Do: one `com.chemical.ChemConstants` (`TICK_SECONDS`, `MAX_TEMPERATURE_C`, `KELVIN_OFFSET`, `GAS_CONSTANT`,
`SNAPSHOT_SPECIES`, `SNAPSHOT_RATES`) and use it in kernel + game side. Benefit: reactor/jacket/kernel physics can
no longer drift apart silently. **Risk: very low**.

### P2-9 Inconsistent naming around one flag, one field and one nullable type

`lampLit` field (`:73`) vs `isLampHeated()/setLampHeated()` (`:267-276`) vs `isAlcoholLamp()` (`:262`);
`requestSync`/`markForSync`/`needsSync` (P2-7); `getVesselType()` returns `@Nullable` (`:154`) while
`getTypeOrPlaceholder()` (`:257`) exists — and the nullable one is dereferenced 6× without a guard
(`:289-291, 680-683`); `doseMlPerTick` vs `dosingBuffer`; `hasHeatSource()` (private) vs `isHeatedByMachine()`
(public) vs `isLampHeated()`.
Do: rename to `lit`, `requestSync()`, `vesselTypeOrNull()`. Benefit: fewer nullable dereferences and a single name
per concept. **Risk: very low**.

### P2-10 Stringly-typed node kinds drive the hottest loop

`ApparatusNetwork.flow()` `:136-156` performs up to 8 `"pipe".equals(...)` / `"jacket".equals(...)` /
`pumpEdge` kind tests **per edge per tick**, and `isCoolantNeighbour()` (`:176-181`) adds 2 more; the kind itself
comes from `NetworkNode.getNodeKind()` returning a raw `String` (`VesselBlockEntity.java:841-844`,
`PumpBlockEntity.java:194-197`, `PipeBlockEntity.java:66-69`, `CoolingJacketBlockEntity.java:124-127`).
Do: `enum NodeKind { PIPE, PUMP, VESSEL, JACKET }` on the interface (keep `label()` for `/chemistry debug network`,
which prints `getNodeKind()` at `NetworkVisualState.java:36`), then `switch` in `flow()`. Benefit: readable dispatch,
compiler-checked exhaustiveness, and ~800 string comparisons removed per tick at the 100-node budget.
**Risk: low** (~14 call sites; the debug string and self-test assertions on kinds must keep their text).

---

## Ranked short list

| # | Item | Where | Why first |
|---|------|-------|-----------|
| 1 | P0-1 reaction scan / no index | `ReactionEngine.java:908` | repeats per 10 ticks per reactor; the budget's 20 µs/tick item |
| 2 | P0-2 ODE kernel rebuild | `OdeReactionAdapter.java:81-127` | ~200 µs per step vs 0.58 µs for the actual integration |
| 3 | P0-3 jacket `setChanged()` every 2 ticks | `CoolingJacketBlockEntity.java:104-105` | keeps chunks dirty forever; disk + serialization cost |
| 4 | P0-4 double NBT build per sync | `VesselBlockEntity.java:445` + `:765` | cheap fix, removes garbage and packet payload churn |
| 5 | P0-5 `getPorts()` amplification | `TopologyScanner.java:45,51,67` | explains rebuild spikes (worst case 906 µs) |
| 6 | P0-6 `stillValid()` per tick | `NetworkScheduler.java:77` | 100 redundant BE lookups/tick |

Do **not** start with the "god class" refactors (P2-1/2/3): they are large diffs, while P0-1…P0-6 + P1-1…P1-4 are
localised and independently testable via `tools/verify.ps1 -SkipClient` and `./gradlew test`.
