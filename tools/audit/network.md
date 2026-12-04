# Audit — apparatus network / pipes / fluid transport

Scope (read in full): `apparatus/network/*.java`, `apparatus/network/behavior/*.java`,
`apparatus/network/nodes/*.java`, `blockentity/PipeBlockEntity.java`,
`blockentity/PipeNetwork.java`, `block/PipeBlock.java`, `chemistry/FluidTransport.java`,
`network/ChemicalNetwork.java`. Other files were read only as call sites and are marked
`[cross-scope]`.

Docs read first: `README.md`, `docs/02-architecture.md`, `docs/04-apparatus-network.md`,
`docs/07-testing-and-performance.md`.

No files were modified except this report.

---

## Flow algorithm and conservation proof (method)

`NetworkScheduler.tick` (`NetworkScheduler.java:62-95`) runs `rebuild()` on the dirty set, then
for every network: `stillValid()` → `recomputeActive()` → `tick()`. `ApparatusNetwork.tick`
(`ApparatusNetwork.java:89-106`) calls `flow()` once and then `node.onNetworkTick` per node
(each node wrapped in try/catch). `flow()` (`ApparatusNetwork.java:124-159`) walks every edge once:

| edge | liquid | gas | conserving? |
|---|---|---|---|
| pipe↔pipe | `equalizeLiquid(ca,cb,50)` (`:142`) | `equalizeGas` (`:155`) | yes |
| pipe↔pump | `pumpEdge` → `transferLiquid` (`:143-146`, `:162-170`) | `equalizeGas` | yes (pump tank rejects non-water: `WaterTank.insert:17`) |
| pipe↔vessel | `transferLiquid` only if `lessLiquid(vessel,pipe)` (`:151-154`) | `equalizeGas` | yes |
| pump↔vessel | `pumpEdge` (`:147-150`) | `equalizeGas` | yes |
| pump↔pump | **no liquid branch at all** | `equalizeGas` | n/a (feature gap, see P2-9) |
| vessel↔vessel | none | `equalizeGas` | yes |
| jacket↔pipe/pump | `flowJackets()` only (`:209-267`), water only | skipped (`:136-137`) | yes for mass (see P2-6 for energy) |

`FluidTransport.move` (`FluidTransport.java:22-32`), `transferLiquid` (`:66-79`),
`equalizeLiquid` (`:38-60`, budget `|ΔV|/2` → no overshoot) and `equalizeGas` (`:85-106`) all use
`extract → insert → re-insert leftover into source`, so nothing is created. `SimpleChemicalContainer.insert`
(`:108-125`) returns `grams - added` and never over-fills (`fits = freeVolume/perGram`, `max(0,fits)`),
`extract` (`:128-144`) never returns more than it holds. `ApparatusNetwork.transferWater`
(`:188-201`) is the same pattern.

Where mass **can** leave the system (all found by this audit):

1. `DistillationNode.java:135-151` — receiver/pipe overflow destroys the distillate instead of
   returning it (P1-7).
2. `PipeBlock.java:157-162` — the 250 mL pipe buffer is deleted with the block (P2-3).
3. `ApparatusNetwork.java:199` / `FluidTransport.java:30` — the return value of the
   re-insert-into-source call is ignored (defensive hole, not reachable with the current
   `insert` contract) (P2-5).
4. `SimpleChemicalContainer.extract:134-138` drops ≤1e-9 g when a key is removed (negligible).
5. `PumpBlock.java:102-105` fills 1000 mL into a tank with ≥999 mL free, discarding up to 1 mL
   (negligible).

No mass creation was found. No `insert` leftover is applied twice anywhere.

Termination: `TopologyScanner` BFS visits each node once (`nodes.containsKey` guard `:55`) and is
capped at 4096 iterations (`:40`) — terminates, but silently truncates (folded into P0-1).
`PipeNetwork.computeScan` and `computeOpenEnds` are bounded by `MAX_PRESSURE_DISTANCE` and
visited sets. No CME, rebuild storm or tick-loop exception was found; see "verified OK".

---

# Findings (ranked)

## P0-1 — Overlapping networks are never merged away: one node can be in two live networks (double flow, double node ticks)

`src/main/java/com/chemical/apparatus/network/NetworkScheduler.java:108` and `:113-115`

```java
            state.networks.removeIf(network -> network.contains(seed));   // :108
...
            boolean duplicate = false;
            for (ApparatusNetwork existing : state.networks)
                if (existing.sameNodes(network)) duplicate = true;         // :113-115
```

with

```java
    public boolean sameNodes(ApparatusNetwork other)
    {
        return nodes.keySet().equals(other.nodes.keySet());               // ApparatusNetwork.java:283-286
    }
```

Why: the only stale-network removal is "this network **contains the seed position**", and the only
duplicate rejection is "the node sets are **identical**". A network that is a *different, overlapping*
subset therefore survives next to the new, larger network. Both pass `stillValid` (`:289-295`), both are
ticked, so every shared edge is flowed twice per tick and every shared node gets `onNetworkTick`
twice: `pumpEdge` moves 2× budget, `DistillationNode.step` runs twice per 10 ticks (2× distillate),
`FilterNode`/`SeparatorNode` move twice.

Reproduction (permanent): build a pipe line that crosses a chunk border. Let the far chunk unload.
Modify a pipe/vessel at the near end → `TopologyScanner` sees AIR for unloaded chunks
(`Level.getBlockState` returns air, `NetworkScheduler.nodeAt` returns null → `:49`) and creates a
*truncated* network `N_trunc`. Walk back towards the far end; the far `PipeBlockEntity.onLoad`
(`PipeBlockEntity.java:106-111`) invalidates only its own position → `N_trunc` does not contain it →
`scan` now returns the *full* component `N_full`; node sets differ → both are added. From then on
`N_trunc` and `N_full` tick in parallel until something invalidates a position inside `N_trunc`.
Same effect from the 4096-node truncation (`TopologyScanner.java:40`) and transiently when more than
64 dirty seeds are queued (`MAX_REBUILDS_PER_TICK`).

Fix: in `rebuild()` (and `networkAt()`), drop every existing network whose node set *intersects* the
new one (`!Collections.disjoint(existing.nodes(), network.nodes())`), not only `contains(seed)`.

Confidence: high on the invariant violation; the chunk-unload sequence is the cheapest reproducible path.

## P0-2 — `Level` retention: the per-level cache is a `WeakHashMap` whose values strongly reference the key

`src/main/java/com/chemical/apparatus/network/NetworkScheduler.java:28`

```java
    private static final Map<Level, LevelState> STATES = Collections.synchronizedMap(new WeakHashMap<>());
```

Why: `LevelState.networks → ApparatusNetwork.nodes → NetworkNode` (a `BlockEntity`) and `NetworkNode`
exposes `Level getNodeLevel()` (`NetworkNode.java:18`) — every block entity holds its `Level`. A value
that strongly references its own weak key keeps the entry alive forever, so a world unload/reload
(a new `ServerLevel` object) leaks the whole previous level plus all its block entities and networks.
`resetForTests` is the only remover. The stale level is never ticked (tick uses the new key), so this is
retention only, not a crash.

Reproduction: enter a world with at least one tracked network, quit to the title screen, load again,
repeat; heap keeps one `ServerLevel` per load (`/chemistry debug network` state included).

Fix: key by `ResourceKey<Level>` (`level.dimension()`) instead of the `Level` object, or subscribe to
`LevelEvent.Unload` and remove the state.

Confidence: high (standard `WeakHashMap` value→key retention).

## P1-3 — The cooling jacket can never hold coolant in normal play, so it never cools

`src/main/java/com/chemical/apparatus/network/ApparatusNetwork.java:256-262`

```java
            double moved = transferWater(inletContainer, jacketContainer, FLOW_LIQUID_ML);
            if (moved <= 1e-9) continue;
...
            double out = transferWater(jacketContainer, outletContainer, moved);
```

Why: the through-flow moves `moved` **in** and at most `moved` **out**, so the jacket's coolant mass is
a constant of the initial value. An empty jacket stays empty forever, and
`CoolingJacketBlockEntity.exchangeHeat` (`:87-88`) returns immediately on `water <= 1e-6` → no heat is
ever removed. There is also **no way to put coolant in**: `CoolingJacketBlock` has no `use()` and
`CoolingJacketBlockEntity` exposes no `IChemicalContainer` capability (only `IApparatusConfigurable`,
which opens the read-only `StatusScreen`), and nothing calls `getCoolant().insert(...)` outside
`NetworkSelfTest` (which fills it by direct code access, `:233`). `noteInflow` still sets
`coolantFlowLPerS = millilitres * 0.02` (`CoolingJacketBlockEntity.java:69`) while the jacket is empty,
so `VesselReactionHost.coolantFlowLPerS()` reports real circulation and the ODE path cools against a
20 °C "coolant" that does not exist.

Reproduction: place a jacket next to a flask, connect pipes on two faces, circulate water from a pump
for 100 ticks, open `/chemistry debug network`: the jacket node reads `0 mL`. The vessel's temperature
is unaffected by the jacket.

Fix: let the inflow be bounded by the jacket's free volume *and* let the outflow be exactly the inflow
(skip the transfer when the jacket has no water), or give the jacket a bucket/pipe fill interaction;
additionally gate `noteInflow` on `coolant.getMass("water") > 0`.

Confidence: high.

## P1-4 — Condenser efficiency can never change the distillation rate (all values < 1.0 are clamped to 1.0)

`src/main/java/com/chemical/apparatus/network/nodes/DistillationNode.java:175-190`

```java
        double best = 1.0;
        boolean found = false;
...
                best = Math.max(best, type.get().condensingEfficiency());   // :186
...
        return found ? best : 1.0;
```

Why: `best` already starts at 1.0, so `Math.max` discards every efficiency in the data. Every built-in
condenser is below 1.0 (`builtin.json`: air 0.5, condenser 0.9, Liebig/Allihn 0.95, coil 0.98,
fractionating tube 0.7, columns 0.85), therefore `rate = MAX_GRAMS_PER_STEP * condenserEfficiency(vessel)`
(`:115`) is always 2.0 g/step and `README.md:29` ("Condenser efficiency: air < Liebig/Allihn < coil
condenser scales distillate recovery") and `docs/04 §4.5` ("冷凝效率来自附件") cannot happen. The
standalone path computes this correctly (`VesselReactionHost.condenserEfficiency()` starts at 0.0), so
network and one-shot distillation disagree.

Reproduction: distill ethanol with an air condenser and with a coil condenser in a plumbed receiver;
both deliver 2.0 g per 10 ticks.

Fix: `double best = 0.0; ... return found ? best : 1.0;` (and fall back to 1.0 only when no
condenser/column piece is mounted).

Confidence: high.

## P1-5 — The `PipeNetwork` pressure model (16-block limit, booster pumps, dead-end leak) is dead code; pipes equalise fluid with no distance limit

`src/main/java/com/chemical/blockentity/PipeNetwork.java:31`, `:61-73`, `:110-113`, `:119-131`

```java
    public static final int MAX_PRESSURE_DISTANCE = 16;                      // :31
...
    public static boolean reachable(Level level, BlockPos from, BlockPos to)
    {
        return scan(level, from).containsKey(to);                            // :110-113
...
    public static List<BlockPos> openEnds(Level level, BlockPos source)      // :119-131
```

Why: `scan`, `reachable` and `openEnds` have **no callers** in the mod (grep over `src/main/java`:
only their own definitions and `PipeNetwork.reachable` calling `scan`). Nothing in `ApparatusNetwork.flow`
consults pressure, distance or open ends. Consequently `README.md:52` ("pipes carry **pressure**, not
fluid — one pump pushes up to 16 blocks, longer lines need booster pumps, dead ends leak") cannot
happen: a pump's 50 mL/tick is equalised across an arbitrarily long pipe line (and `docs/04 §4.4`
describes the actual fluid-levelling behaviour, so the README is stale *and* the implementation of its
claim is unreachable). The dead-end leak never leaks: a full 250 mL pipe facing air keeps its contents
forever.

Reproduction: a single pump + 40 pipes + a vessel: fluid reaches the vessel (no booster needed); break
the last pipe so the line ends in air: `openEnds` is never asked, no leak effect, the buffer stays full.

Fix: either delete `PipeNetwork` and the README claim, or call `reachable` in `pumpEdge` and
`openEnds` in the pipe tick to vent/leak buffer contents.

Confidence: high (dead code proven by grep).

## P1-6 — A network that `stillValid` drops is never re-scanned, and `PumpBlock` never invalidates

`src/main/java/com/chemical/apparatus/network/NetworkScheduler.java:77-81`

```java
            if (!network.stillValid(level))
            {
                state.networks.remove(network);
                continue;
            }
```

Why: removal happens without marking anything dirty, so recovery depends entirely on a surviving node's
own `onLoad`/`onRemove` calling `invalidate`. `PumpBlock` overrides neither `onPlace`, `onRemove` nor
`neighborChanged` (verified: only `getTicker`), so breaking a pump adjacent **only** to a vessel (no pipe,
the usual extract setup) leaves the vessel with no network at all: its `onNetworkTick` (and therefore
`DistillationNode`/`FilterNode`/`SeparatorNode`) never runs again until some unrelated block next to it
changes. Pipe neighbours happen to rescue the piped case through `PipeBlock.neighborChanged`
(`PipeBlock.java:141-146`).

Reproduction: flask + condenser + receiver, an extract pump on the flask's other face, no pipes. Break
the pump; the flask's continuous distillation stops permanently (`/chemistry debug network` reports
no network for the flask).

Fix: `PumpBlock.onRemove`/`onPlace` → `NetworkScheduler.invalidate(level, pos)`; and in
`NetworkScheduler.tick`, when a network is dropped, re-invalidate every surviving node position
(`invalidate(level, node.getNodePos())`) instead of just discarding it.

Confidence: high for the pump case; the general "dropped and never rebuilt" behaviour is by construction.

## P1-7 — Network distillation destroys the distillate on overflow (unlike Filter/Separator, which return it)

`src/main/java/com/chemical/apparatus/network/nodes/DistillationNode.java:135-151`

```java
        double got = source.extract(candidate, take);
        double leftover = target.insert(candidate, got);
        if (waterTake > 0)
            leftover += target.insert("water", source.extract("water", waterTake));
        if (leftover > 1e-6)
        {
            overflowEvents++;
```

Why: `got` has already been extracted from the source; whatever the target does not accept is dropped
(only a particle plus a **once per JVM** log line, `overflowLogged`). `FilterNode.java:50` and
`SeparatorNode.java:50` instead do `if (leftover > 1e-6) source.insert(id, leftover);`. So a nearly full
receiver silently loses chemistry — contradicting `README.md:28` ("a full collection flask spills with
a warning instead of silently losing material"). `overflowEvents`/`overflowLogged` are static and not
keyed by level, so after the first warning every other overflow in the process is silent.

Reproduction: fill the receiver to `freeVolume - 0.5` (exactly what `NetworkSelfTest:963` does), then
`step()` — the extracted grams are gone from both containers; the second occurrence logs nothing.

Fix: put the leftover back into `source` (like FilterNode/SeparatorNode) and drop a real item/particle
effect if a spill is wanted; make the warn counter per-level.

Confidence: high.

## P1-8 — Assay is corrupted by every network transfer: `insert` can only *lower* purity

`src/main/java/com/chemical/container/SimpleChemicalContainer.java:117-120` `[cross-scope: the insert primitive used by all network flow]`

```java
            double existing = contents.getOrDefault(substanceId, 0.0);
            double existingPurity = purities.getOrDefault(substanceId, 1.0);
            if (existing > 0)
                purities.put(substanceId, (existingPurity * existing) / (existing + added));
```

Why: the formula is a mass-weighted average of `existingPurity` and **0**, not of the arriving material
(which `insert` treats as pure, 1.0). Adding 100 g of pure ethanol to 100 g of 95 % ethanol yields
47.5 % instead of 97.5 %; every subsequent transfer halves it again. `ContainerTransfer.move:45-62`
works around this explicitly ("insert() only knows about pure material"), but the network paths do not:
`FluidTransport.move:29`, `PumpBlockEntity.moveLimited:140`, `DistillationNode:136-138`,
`FilterNode:49`, `SeparatorNode:49`. A pipe network therefore bleeds purity towards 0, and reactions
gated by assay (`ReactionEngine` purity gates) stop matching after a few transfers.

Reproduction: pour 95 % ethanol through a pipe into an empty beaker (half the mass each side), check
`getPurity("ethanol")` on both sides.

Fix: `(existingPurity * existing + added) / (existing + added)` (pure arrival), or move the purity
bookkeeping into a transfer helper used by the network.

Confidence: high on the arithmetic; "pure arrival" is what `insert`'s contract says.

## P1-9 — Idle networks are not free: every network pays `stillValid` + `recomputeActive` per node per tick

`src/main/java/com/chemical/apparatus/network/NetworkScheduler.java:75-88`

```java
        for (ApparatusNetwork network : new ArrayList<>(state.networks))
        {
            if (!network.stillValid(level)) ...
            network.recomputeActive();
```

Why: `docs/02 §2.3` ("休眠中的网络跳过") and `docs/04 §4.4` ("空网络休眠") claim hopping a sleeping network
costs nothing. In practice each tick allocates a copy of the network list and performs one
`level.getBlockEntity(pos)` per node in `stillValid` (`ApparatusNetwork.java:291-292`) plus one
`isNetworkActive()` per node in `recomputeActive` (`:77`, and for pumps that reads the block state,
`PumpBlockEntity.java:238-243`). Only `network.tick()` is skipped. With 512 networks × N nodes this is
O(total nodes) work every tick even when everything is empty, so the `docs/07 §4.4` "20 networks /
100 nodes = 82 µs" figure includes that constant cost.

Reproduction: fill a server with empty networks and profile `NetworkScheduler.tick`; the cost scales
with node count while `lastTickNetworks == 0`.

Fix: cache the active flag and only revalidate a network when a dirty seed touches it (e.g. keep a
`Set<BlockPos>` reverse index, or revalidate one node per tick round-robin); at minimum avoid the
per-tick list copy and the stream/lambda in `recomputeActive`.

Confidence: high on the code path; the severity is "documented perf claim not met".

## P1-10 — Hard cap: exceeding 512 networks wipes every network and never rebuilds the untouched ones

`src/main/java/com/chemical/apparatus/network/NetworkScheduler.java:121`

```java
        if (state.networks.size() > MAX_NETWORKS_PER_LEVEL) state.networks.clear();
```

Why: `clear()` throws away all networks, and the only way back is a later dirty seed inside each
component. Every network not touched by a block change stays un-ticked forever: fluid stops moving,
distillation stops, pumps stop. Since each vessel cluster is a network, a large base can reach 512.

Reproduction: spawn 513 independent vessel+pipe networks (or 512 + one more), then tick: every
existing network stops being ticked and `/chemistry debug network` reports "no networks tracked".

Fix: evict the least-recently-used networks (or the ones failing `stillValid`) instead of clearing, and
log a warning.

Confidence: high.

## P2-1 — A vessel holding more than one pipe buffer (250 mL) can never be filled from the network

`src/main/java/com/chemical/apparatus/network/ApparatusNetwork.java:151-154`

```java
                else if (pipeA && lessLiquid(cb, ca))
                    com.chemical.chemistry.FluidTransport.transferLiquid(ca, cb, FLOW_LIQUID_ML);
```

Why: `lessLiquid(vessel, pipe)` is `liquidVolume(vessel) < liquidVolume(pipe)` and a pipe holds at most
250 mL (`PipeBlockEntity.java:33`). Once the vessel holds ≥250 mL, no pipe can ever push into it (and a
full pipe stuck next to a fuller vessel keeps its content forever). Only a pump placed directly against
the vessel can fill it further. The rule is in `docs/04 §4.4` but the consequence (a hard fill ceiling of
~250 mL through pipes) is not documented and traps fluid in pipe buffers.

Reproduction: 1 L beaker with 300 mL water, a pipe line with 50 mL; wait 100 ticks — nothing moves.

Fix: compare the *free volume* of the vessel instead of the liquid levels (backflow protection can use a
hysteresis margin, e.g. only if the pipe is at least `x` mL above the vessel), or add a pump-like push
flag to the edge.

Confidence: high.

## P2-2 — `behaviors` declared in apparatus JSON are inert for the built-in nodes; vessel-type flags are never mapped to behaviors

`src/main/java/com/chemical/apparatus/network/nodes/DistillationNode.java:95-96` (same pattern in Filter/Separator)

```java
        Set<NodeRole> roles = NodeRole.rolesOf(vessel.getAttachments());
        if (!roles.contains(NodeRole.CONDENSER) && !roles.contains(NodeRole.COLUMN)) return 0;
```

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:872-882`

```java
        List<String> ids = new ArrayList<>(getTypeOrPlaceholder().behaviors());
        for (String attachment : attachments)
```

Why: `NetworkNodeBehaviorRegistry.idsFromFlags` (`:79-87`) is applied only to *attachments*, never to the
vessel type's own flags, and a behavior id declared in a datapack's `"behaviors": ["distillation"]` is
dispatched (`BuiltinBehaviors:31-35`) but the wrapper re-checks `NodeRole` (i.e. the CONDENSES flag on a
mounted piece) and returns 0. `docs/04 §4.2`/`docs/08` present `behaviors` as the data-driven way to
enable a node, so a datapack vessel declaring `distillation` never distils, and a vessel type with the
`FILTERS` flag never filters. No built-in JSON uses `behaviors` at all (`grep '"behaviors"' src/main/resources` → 0),
so this route is untested.

Reproduction: register an `ApparatusType(..., List.of("distillation"), ...)` with no CONDENSES attachment,
place it next to a receiver with boiling liquid: no distillation.

Fix: let the node wrappers trust the declared behavior id (drop the `NodeRole` re-check in `step`);
map the vessel type's own flags through `idsFromFlags` in `behaviorIds()`.

Confidence: high on mechanics, medium on intent.

## P2-3 — Pipe buffer contents are deleted when the pipe is broken

`src/main/java/com/chemical/block/PipeBlock.java:157-162`

```java
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving)
    {
        if (!level.isClientSide && !state.is(newState.getBlock()))
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
        super.onRemove(state, level, pos, newState, moving);
    }
```

Why: `PipeBlockEntity` keeps up to 250 mL/250 g in a non-item buffer (`PipeBlockEntity.java:33-35`).
`onRemove` drops nothing and no item carries the buffer, so every pipe broken mid-flow deletes its
contents. Vessels do the same for a full vessel, but vessels can at least be picked up with `getCloneItemStack`
carrying `container` NBT; pipes cannot.

Reproduction: fill a pipe (100 mL water), break it: mass is gone (`/data get block` shows nothing).

Fix: drop a `SimpleChemicalContainer`-carrying item or spill the buffer as an effect before removal.

Confidence: high.

## P2-4 — `isNetworkDistilling` ignores whether anything can accept the distillate, so it can disable the one-shot path for nothing

`src/main/java/com/chemical/apparatus/network/nodes/DistillationNode.java:47-52` and `:99-107`

```java
        if (!roles.contains(NodeRole.CONDENSER) && !roles.contains(NodeRole.COLUMN)) return false;
        return receiver(vessel) != null || adjacentPipe(vessel) != null;
...
        if (receiver != null && receiver.getContainer().getFreeVolume() > 1e-6)
            target = receiver.getContainer();
        else { ... if (pipe != null && pipe.getBuffer().getFreeVolume() > 1e-6) target = pipe.getBuffer(); }
        if (target == null) return 0;
```

Why: `VesselReactionHost.supports("NETWORK_DISTILL")` (`:52-53`) uses this predicate to make
`ReactionEngine` skip `op:distill` (`ReactionEngine.java:967`). A condenser flask with an adjacent pipe
whose buffer is full (or a full receiver and no pipe) therefore gets **no** distillation at all: the
continuous node returns 0 and the engine reaction is suppressed.

Reproduction: flask with a condenser, adjacent receiver filled to capacity, no pipe: nothing distils
(previously the one-shot reaction would have filled the receiver until full).

Fix: make the predicate check free volume (the same condition as `step`) or let `step` fall back to the
engine reaction when it cannot proceed.

Confidence: medium-high (needs a full receiver/pipe).

## P2-5 — `transferWater`/`move` ignore the result of re-inserting the remainder into the source

`src/main/java/com/chemical/apparatus/network/ApparatusNetwork.java:199`

```java
        double leftover = to.insert(WATER, taken);
        if (leftover > 1e-9) from.insert(WATER, leftover);
```

and `src/main/java/com/chemical/chemistry/FluidTransport.java:30` (`if (leftover > 1e-9) from.insert(substanceId, leftover);`).

Why: today `insert` cannot refuse a remainder that was just freed, so no loss occurs — but the contract
is not enforced anywhere, and `insert`'s `fits = freeVolume / perGram` can round to 0 if a substance has
`perGram == 0` or the free volume is negative after a capacity shrink (`setCapacity` is public,
`IChemicalContainer.java:15`). Any such change silently destroys fluid instead of surfacing the bug.
Also `VesselBlockEntity.doseTick` and `PumpBlockEntity.moveLimited` repeat the same pattern.

Reproduction (constructive): `container.setCapacity(0)` on the source between `extract` and `insert`
(e.g. a content reload resizing a vessel, `docs/02 §2.4`) — the remainder is dropped.

Fix: `double back = from.insert(id, leftover); if (back > 1e-9) LOGGER.error(...)`, or assert
invariants in `insert`.

Confidence: high on the code, low on the trigger today (defensive).

## P2-6 — Jacket heat exchange destroys energy: two different temperature blends per tick

`src/main/java/com/chemical/apparatus/network/ApparatusNetwork.java:258-265`

```java
            jacketContainer.setTemperature((jacketContainer.getTemperature() * 0.7
                    + inletContainer.getTemperature() * 0.3));
...
            if (out > 1e-9)
                outletContainer.setTemperature((outletContainer.getTemperature() * 0.7
                        + jacketContainer.getTemperature() * 0.3));
```

plus `CoolingJacketBlockEntity.noteInflow:70-73` which mixes the coolant temperature a **second** time
(mass-weighted) inside the same tick. The fixed 0.7/0.3 weights ignore the actual masses (50 mL into
500 mL should be ≈0.91/0.09), so a 20 °C inflow can drop an 80 °C jacket by 18 K, and the same water then
notices a third blend at the outlet. `docs/04 §4.6` claims "热量随回水带走" (heat leaves with the return
water) — the outlet water is instead blended with the jacket, so the heat balance is not conserved.

Reproduction: measure jacket temperature before/after one network tick with 50 mL inflow: the drop is
much larger than `m_new/m_total`.

Fix: use a single mass-weighted mix (`T = (T_j*m_j + T_in*m_in)/(m_j+m_in)`) in one place, then let the
outflow carry the mixed temperature unchanged.

Confidence: high.

## P2-7 — Pump rate/unit inconsistencies: mL used as grams, self-priming 10× slower than documented, mode ignored by the flow pass

`src/main/java/com/chemical/blockentity/PumpBlockEntity.java:97` and `:99-110` `[cross-scope: the pump is the network's only liquid source]`

```java
        double budget = pump.transferBudgetMl() * 2.0;
...
        if (++pump.tickCounter % 10 != 0) return;      // :94, so the block below runs 2×/s
...
                    pump.tank.insert("water", Math.min(20.0, pump.tank.getFreeVolume()));
```

Why: (a) `budget` is a millilitre figure used as a gram budget in `moveLimited` (`:118-120`, `:137`), so
dense liquids transfer less volume than the documented rate; (b) the self-priming insert runs once per
10 ticks, i.e. 2 mL/tick, while `docs/04 §4.6` says 20 mL/tick; (c) `transferBudgetMl` caps at 200 mL/tick
because RPM is clamped to 1200 (`:79`), so the documented "上限 400" is unreachable; (d)
`ApparatusNetwork.pumpEdge` (`:162-170`) ignores the player's EXTRACT/INSERT mode entirely and only uses
the 40 % fill hysteresis, so an INSERT pump next to a vessel drains it whenever its tank is under 40 %.

Reproduction: `/chemistry debug` on a pump at 1200 RPM: `transferBudgetMl() == 200`; a water-only pump
next to a source water block gains 200 mL in 100 ticks, not 2000.

Fix: convert the budget with the substance's density (`gramsForMl`), run the self-priming every tick,
and clamp the budget at 400 by widening the RPM range (or state 200 in the docs).

Confidence: high.

## P2-8 — `/chemistry debug network` can throw `IllegalArgumentException` on a stale pump node

`src/main/java/com/chemical/blockentity/PumpBlockEntity.java:227-228` and `:242`

```java
        state.put("extract", Boolean.toString(level != null && level.getBlockState(worldPosition)
                .getValue(PumpBlock.EXTRACT)));
```

Why: `getValue` is called on whatever block currently occupies `worldPosition`. `NetworkVisualState.describe`
(`:28-38`) walks a cached network and calls `getNodeState()` on every node; a network that still holds a
pump whose block was replaced (the `stillValid` window, or the P0-1 duplicate that keeps stale nodes alive)
throws and aborts the command. `isNetworkActive()` uses the same read and is called on every network tick
(`NetworkScheduler.java:82`), so the same state can throw out of `recomputeActive` — the only guard is
around `node.onNetworkTick`, not around `stillValid`/`recomputeActive`.

Reproduction: force a stale network (P0-1 path), run `/chemistry debug network`.

Fix: read the state via `getBlockState()` on the BE and check `instanceof PumpBlock` before `getValue`;
wrap `stillValid`/`recomputeActive` in the same try/catch as the node tick.

Confidence: medium-high (needs a stale node, which P0-1 supplies).

## P2-9 — Two adjacent pumps never exchange liquid (edge exists, no flow branch)

`src/main/java/com/chemical/apparatus/network/ApparatusNetwork.java:139-155`

```java
                boolean pipeA = "pipe".equals(a.getNodeKind());
                boolean pipeB = "pipe".equals(b.getNodeKind());
                if (pipeA && pipeB) ...
                else if (pipeA && "pump".equals(b.getNodeKind())) ...
```

Why: pump↔pump is a legal edge (`PumpBlockEntity.getPorts:204-213` connects to pumps), but no branch
matches, so only `equalizeGas` runs. Two pumps stacked back-to-back (a natural booster arrangement,
`README.md:52`) never pass fluid to each other; the only pump-to-pump transfer is the 10-tick
`PumpBlockEntity.tick` to adjacent *vessels*. Also `vessel↔vessel` edges carry no liquid at all.

Reproduction: two pumps side by side, one with water; run 100 ticks: the empty one stays empty.

Fix: add a `pumpA/pumpB` branch (transfer from the fuller tank to the emptier) and a
`vessel↔vessel` liquid branch if adjacent vessels are meant to share a column.

Confidence: high.

## P2-10 — C2S handlers accept non-finite doubles; NaN survives the clamps and poisons vessels

`src/main/java/com/chemical/network/ChemicalNetwork.java:84-86`, `:119`; `MachineSettingsBlockEntity.java:54-58`; `VesselBlockEntity.java:118-121`

```java
                    machine.setTargetTemperature(msg.temperature);   // ChemicalNetwork.java:84
...
                    vessel.setDoseMlPerTick(msg.mlPerTick);          // :119
...
        double clamped = Math.max(MIN_TEMPERATURE, Math.min(MAX_TEMPERATURE, celsius)); // MachineSettingsBlockEntity:56
```

Why: `Math.min`/`Math.max` propagate NaN, so a crafted packet with `Double.NaN` passes every clamp. A NaN
target temperature flows through `heatTarget()` into `updateTemperature` (`VesselBlockEntity.java:492-494`)
and `setTemperature(NaN)`, which poisons moles/volumes on the next engine tick (NaN masses persist in NBT).
A NaN dose rate reaches `doseTick` (`:130-138`), where NaN passes every `<=` guard and
`SimpleChemicalContainer.extract` writes `contents.put(id, NaN)` — the funnel buffer is permanently NaN.
The only validation is the 8-block distance check (`:79`, `:114`, `:147`); there is no range/finite check
server side.

Reproduction: send a `FunnelDoseC2S`/`MachineSettingsC2S` with `NaN` from a modified client; the vessel's
temperature/dosing buffer becomes NaN and never recovers.

Fix: `if (!Double.isFinite(v)) return;` plus clamping inside the packet handler (and ignore non-finite in
`setTargetTemperature`/`setDoseMlPerTick`).

Confidence: high on mechanics, low practical probability (needs a modified client).

---

# Verified OK

- **Liquid/gas conservation on the happy path.** `FluidTransport.move/transferLiquid/equalizeLiquid/equalizeGas`
  and `ApparatusNetwork.transferWater` use extract → insert → return-leftover-to-source; every branch in
  `flow()` is visited once per edge (`LinkedHashSet`, no duplicate edges: `TopologyScanner.java:54` inserts
  normalised `NetworkEdge`s). `NetworkSelfTest:165` (pipe flow) and `:594` (jacket loop, 250 mL) pass.
- **No mass creation.** `insert` clamps by `freeVolume/perGram` and returns the remainder; `extract` is
  capped by the stored mass; no path inserts the same leftover twice.
- **BFS termination.** `TopologyScanner` visits each node once (`nodes.containsKey`), 4096-iteration cap.
  `PipeNetwork.computeScan`/`computeOpenEnds` are bounded by `MAX_PRESSURE_DISTANCE` and visited sets.
- **No `ConcurrentModificationException` found.** All iterating helpers copy the key set
  (`FluidTransport.liquids/gases`, `FilterNode:45`, `SeparatorNode:44`, `PumpBlockEntity:134`,
  `NetworkScheduler:75`). `ApparatusNetwork.tick` iterates `nodes.values()` and node ticks never mutate
  the node map; no `onNetworkTick` implementation calls `invalidate` (the only `notifyTopologyChanged`
  consumer is a no-op default, `NetworkNode.java:28`).
- **No network rebuild storm found.** `invalidate` is only called from block place/remove/change paths
  (`PipeBlock:145,153,160`, `VesselBlock:98`, `CoolingJacketBlock:59`, BE `onLoad`s) plus one packet
  handler; `PipeBlock.refreshConnections` only calls `setBlock` when the state actually changes, so the
  neighbour cascade converges. `MAX_REBUILDS_PER_TICK = 64` bounds the work per tick.
- **No chunk-unload NPE found.** `Level.getBlockEntity`/`getBlockState` return null/air for unloaded
  chunks, `NetworkScheduler.nodeAt` null-checks (`:45-49`), `TopologyScanner` skips null nodes (`:50`),
  and `ApparatusNetwork.flow` skips edges whose endpoints vanished (`:129-133`).
- **Empty networks really do skip `flow()` and node ticks** (`NetworkScheduler:83-87`,
  `NetworkSelfTest:1028`); the cost documented in P1-9 is the validation pass, not ticking.
- **Pipe/scheduler placement hook is present for pipes, vessels and jackets** (`PipeBlock.updateShape`
  keeps visuals and `getPorts` in sync, `VesselBlock.onRemove`, `CoolingJacketBlock.onRemove`,
  `PipeBlockEntity/PumpBlockEntity/CoolingJacketBlockEntity/VesselBlockEntity.onLoad`). Only the pump
  removal path is missing (P1-6).
- **Node exceptions cannot kill the tick** inside `ApparatusNetwork.tick` (`:95-103`) and
  `NetworkNodeBehaviorRegistry.tick` (`:64-75`); the unguarded remainder is `rebuild`/`flow`/`recomputeActive`
  (P2-8).
- **`PumpBlock.use` water-bucket path and `WaterTank` are water-only** (`WaterTank:17`), so a pump cannot
  become a solvent carrier by accident.
- **`ChemicalNetwork` channel/protocol setup and the three C2S records encode/decode symmetrically**;
  the handler runs on `enqueueWork` (server thread) and re-checks the block entity type.
- **`NetworkEdge.of` normalisation is consistent** (`compareTo` + `Direction.getOpposite`), so an undirected
  edge is only stored once; `touches`/`other` are used with normalised positions everywhere.
