# Vessel audit — `VesselBlockEntity` + placeable apparatus (read-only)

Scope: `blockentity/VesselBlockEntity.java`, `block/VesselBlock.java`, `interaction/VesselInteractions.java`,
`item/GlasswareItem|VesselItem|GenericApparatusItem`, `menu/ReactorMenu`, `client/ReactorScreen`,
`apparatus/ApparatusType|ApparatusRegistry|ApparatusBehaviors|SealState|PortType`.
Supporting files read only to prove call paths: `SimpleChemicalContainer`, `ContainerTransfer`, `FluidTransport`,
`ContainerItemBehavior`, `VesselReactionHost`, `ReactionEngine`, `PortRegistry`, `NetworkScheduler`,
`ApparatusNetwork`, `MachineSettingsBlockEntity`, `CompressorBlockEntity`, `ChemicalNetwork`, `ChemicalRegistries`,
self-tests, `tools/logs/selftest.log`, `assets/chemical/apparatus/builtin.json`.

> **The working tree is being edited while this audit ran.** `git status` at 22:52 shows `VesselBlockEntity`,
> `VesselBlock`, `VesselInteractions`, `SimpleChemicalContainer`, `ContainerTransfer`, `ChemicalRegistries` and
> others modified, plus new `block/BlockDrops.java`. Line numbers below are for the tree as read at
> **2026-11-28 22:52 (+08:00)**. Findings 5/6/13 were re-verified against that state; break-drops, purity
> round-trip, dose units and burette overflow were fixed during the audit and are listed under "verified OK"
> instead of as findings.

Method: read every method, every `saveAdditional`/`load` pair, every side guard; cross-checked Forge 1.20.1
behaviour with `javap` on the mapped Forge jar (`Level.addParticle` = empty, `BlockBehaviour.hasAnalogOutputSignal`
= `false`, `ChunkMap.save` skips `!isUnsaved()`, `ChunkHolder.broadcastBlockEntity` sends `getUpdatePacket`,
`CompoundTag.hashCode` = `tags.hashCode`).

---

## P0

### 1. P0 — Reaction name / progress / phase never reach the client (panel always says "no reaction")

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:808-810` (write side) vs `:728-781` (read side)

```java
// getUpdateTag()
tag.putFloat("reactionProgress", engine.getProgress());
tag.putString("activeReaction", engine.getActiveReaction() == null ? "" : engine.getActiveReaction());
tag.putString("reactionPhase", engine.getPhase());
```

```java
// load(): no branch reads "reactionProgress", "activeReaction" or "reactionPhase"
if (tag.contains("simDTdt")) simDTdt = tag.getDouble("simDTdt");   // line 738
...
```

`ReactorScreen` renders the reaction from the block entity's *engine*, not from the synced fields:

```java
// client/ReactorScreen.java:131-133
String reactionId = vessel.getActiveReaction();
float progress = vessel.getReactionProgress();
```

On the client the engine was never fed (the update tag has no `engine` compound and these three tags are never
applied), so `getActiveReaction()` returns `""` and `getReactionProgress()` returns `0`. The three tags are dead
payload; `simMain`/`simPhase` are loaded into fields (`:205`, `:210`) but the screen never reads them.
`WorldIntegrationSelfTest:301-302` only asserts `tag.contains(...)`, so the self-test passes while the GUI never
shows a reaction.

Repro: run any reaction (e.g. ethanol + acetic acid + H2SO4 at 70 °C), open the panel with an empty hand.
Temperature, contents, moles and rates update; the panel keeps printing `chemical.reactor.no_reaction` and never
draws the progress bar.

Fix: add `if (tag.contains("reactionProgress")) ...` / `activeReaction` / `reactionPhase` branches in `load()` and
store them in client-visible fields used by `ReactorScreen` (or make the screen read `getSimMain()`/`getSimPhase()`
plus a new synced progress field). CONFIDENCE: high (write/read/use all quoted).

---

## P1

### 2. P1 — Thermometer redstone output is never sampled (comparators read 0 forever)

`src/main/java/com/chemical/block/VesselBlock.java:45-53`

```java
@Override
public int getAnalogOutputSignal(BlockState state, net.minecraft.world.level.Level level, BlockPos pos)
{
    if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel)) return 0;
    return VesselBlockEntity.analogOutputFor(vessel.getAttachments(), vessel.getContainer().getTemperature());
}
```

`VesselBlock` overrides `getAnalogOutputSignal` but **not `hasAnalogOutputSignal`** (the file has no
`hasAnalogOutputSignal` / `isSignalSource` override, verified by grep). `BlockBehaviour.hasAnalogOutputSignal`
returns `false` (verified in the mapped Forge jar), and `ComparatorBlock#getInputSignal` only calls
`state.getAnalogOutputSignal(...)` when `state.hasAnalogOutputSignal()` is true. The newly added
`VesselBlockEntity.updateAnalogOutput()` (`:582-601`, pings `updateNeighbourForOutputSignal`) therefore pings a
block that answers "I have no analog output".

Repro: place a vessel, attach a thermometer, heat it to 200 °C, put a comparator against the block: output 0 at
every temperature. The mod's own test (`debug/NetworkSelfTest.java:335-342`) calls
`level.getBlockState(pos).getAnalogOutputSignal(...)` directly, bypassing the `hasAnalogOutputSignal` gate, so it
reports success.

Fix: `@Override public boolean hasAnalogOutputSignal(BlockState s) { return true; }` (and `isSignalSource` returning
true if redstone dust should also light up).

### 3. P1 — The alcohol lamp can never be lit (whole lamp path is dead code)

`src/main/java/com/chemical/interaction/VesselInteractions.java:108-119`

```java
private static InteractionResult toggleAlcoholLamp(...)
{
    if (!(held.getItem() instanceof GlasswareItem glass) || !glass.getApparatusId().equals("alcohol_lamp"))
        return null;
    boolean now = !vessel.isLampHeated();
    vessel.setLampHeated(now);
```

Built-in `alcohol_lamp` has flags `CAN_HEAT, PLACEABLE` and `capacity: 100` (`assets/chemical/apparatus/builtin.json`),
so `ChemicalRegistries.registerApparatus` takes the `PLACEABLE && defaultCapacity() > 0` branch and registers it as
`VesselBlock` + **`VesselItem` (a `BlockItem`, not a `GlasswareItem`)** — `ChemicalRegistries.java:108-117`,
`item/VesselItem.java:22`. `held.getItem() instanceof GlasswareItem` is therefore always false for the lamp item and
`toggleAlcoholLamp` can never run.

Consequences (all unreachable): `lampLit` stays false; `burnFuel()` (`VesselBlockEntity.java:637-645`) never runs;
`hasHeatSource()`'s "lit lamp below" branch (`:631-632`) and its self-lamp return (`:633`) never fire;
`VesselReactionHost:66-68` (`HEATER` from a lit lamp) never matches. The javadoc on `VesselBlockEntity` ("a lit
alcohol lamp below … burns ethanol as fuel while lit") and README step 2 are wrong in practice.

Repro: place an alcohol lamp, put ethanol in it, right-click the placed lamp while holding the lamp item — the
click is handled by `transfer()` (both item and block have a container capability) and pours/scoops ethanol; the
lamp never lights, and nothing heats.

Fix: accept the block-item form too, e.g. check `held.getItem() instanceof VesselItem vi &&
vi.getApparatusId().equals("alcohol_lamp")` (and `GenericApparatusItem.idOf(stack)`) instead of only
`GlasswareItem`.

### 4. P1 — All particle feedback is a server-side no-op (bubbling / reflux / crystals / flame / leak clouds invisible)

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:375-382`, `:641`, `:667`, `:676`;
`src/main/java/com/chemical/interaction/VesselInteractions.java:291`

```java
case BUBBLING -> level.addParticle(ParticleTypes.BUBBLE, ...);
case REFLUX   -> level.addParticle(ParticleTypes.DRIPPING_WATER, ...);
case PRECIPITATE -> level.addParticle(ParticleTypes.SNOWFLAKE, ...);
```

These are all called from server-only paths (`emitVisualEffects` starts with a `level.isClientSide` return,
`tick()` starts with `if (level.isClientSide) return;`, `VesselInteractions.handle` returns early on the client).
In 1.20.1 `Level.addParticle(...)` is an empty method and `ServerLevel` does not override it (verified with
`javap`: `public void addParticle(...) { Code: 0: return }`). Only `ClientLevel` implements it, and
`ServerLevel.sendParticles(...)` is the vanilla way to push particles to clients. Compounding it, the custom
update tag contains no particle data, so the client never synthesises the effects itself.

Repro: put a boiling liquid under a condenser (`REFLUX`), run any reaction (`BUBBLING`), cool a saturated solution
(`PRECIPITATE`), leak a toxic gas (`ReactionEngine.GasEffects.leak`, `ReactionEngine.java:1315/1336`), or light the
lamp (`:641`). Nothing is rendered on a real client. README promises "Visible reaction state: bubbling / reflux
drips / precipitate crystals as particles" and "gases … leak with particle effects".

Fix: `if (level instanceof ServerLevel sl) sl.sendParticles(type, x, y, z, 1, 0, 0, 0, 0);` (or send a dedicated
S2C packet). Same for `ReactionEngine.applySafety/GasEffects` and `VesselInteractions:291`.

### 5. P1 — Funnel dosing destroys the assay (68 % acid becomes 100 % acid in the vessel)

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:125-146` (`doseTick`, `:139`) →
`chemistry/FluidTransport.move` → `SimpleChemicalContainer.insert`

```java
double got = com.chemical.chemistry.FluidTransport.move(dosingBuffer, container, id, grams);
```

`SimpleChemicalContainer.insert` treats every incoming amount as **pure** and only keeps a weighted mean for the
purity already in the target (`SimpleChemicalContainer.java:124-138`; a brand-new substance gets purity 1.0).
`ContainerTransfer.move` was just changed to remember and restore the source assay, but `FluidTransport.move` was
not — and `doseTick` uses `FluidTransport`. So the funnel reservoir's assay is silently upgraded on every dosing
tick.

Repro: pour a 68 % nitric-acid bottle into a mounted dropping funnel, set dose 1.0 mL/tick, wait: the vessel's
nitric acid is 100 % pure (`/chemistry` panel / `getPurity`), and purity-gated reactions (`ReactionEngine`
`input.purity()`/`maxPurity`, `PassivationRegistry`) see the wrong reagent.

Fix: mirror the `ContainerTransfer` purity logic in `doseTick` (read `dosingBuffer.getPurity(id)` before the move,
restore the weighted mean on `container` afterwards) or move purity handling into `FluidTransport.move`.

### 6. P1 — Charged dosing funnel / pre-filled attachment item silently loses its contents

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:718-724` and `:791`;
`src/main/java/com/chemical/block/VesselBlock.java:80-101`;
`src/main/java/com/chemical/interaction/VesselInteractions.java:132-133`

```java
public void saveToItem(ItemStack stack)
{
    stack.getOrCreateTag().put("container", container.serializeNBT());
    stack.getOrCreateTag().putString("apparatus", apparatusId);
    // equipment is not stored in the item: it is dropped when the vessel is
    // dismantled (VesselBlock.onRemove), so attachments depend on the block
}
```

`saveAdditional` persists `dosingBuffer` (`:791`) but:
* `saveToItem` does not write it, and `VesselBlock.onRemove` only drops the attachment **items**
  (`getAttachments()`, `:86-96`), never the reservoir. Break a vessel with a charged dropping funnel → the
  reservoir's chemicals are gone, and the funnel item comes back empty (`dosingBuffer` is discarded with the BE).
* `attach()` accepts a **container item** (`drop_funnel`/`pressure_equalizing_funnel` have capacity 100, so a
  player can scoop reagents into the item), adds the attachment and calls `held.shrink(1)` (`:132-133`) without
  looking at the item's `container` tag → the contents of the held funnel item vanish, and the vessel's dosing
  buffer stays empty.

Repro A: mount a drop funnel, charge 400 mL of acid, break the vessel → the 400 mL are lost.
Repro B: right-click a beaker with an empty drop funnel item to scoop 100 mL, then right-click a vessel with that
funnel item to attach it → 100 mL lost.

Fix: in `attach`, move the item's container into `dosingBuffer` before shrinking; on break
(`onRemove`/`getDrops`) either pour the buffer into the vessel or write it into the dropped funnel item.

---

## P2

### 7. P2 — `setDoseMlPerTick` accepts NaN from the network packet and NaN-corrupts the container

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:118-122`, reached from
`network/ChemicalNetwork.java:107-122` (`FunnelDoseC2S.handle`)

```java
public void setDoseMlPerTick(double value)
{
    doseMlPerTick = Math.max(0.0, Math.min(50.0, value));   // NaN passes both
    setChanged();
}
```

`Math.max/min` propagate `NaN`; the packet value is client-controlled and only distance-checked.
`doseTick` then computes `grams = Math.min(budgetMl / perGram, dosingBuffer.getMass(id))` = `NaN`, and
`FluidTransport.move` → `SimpleChemicalContainer.insert(NaN)`: `added = Math.min(NaN, max(0,fits))` = NaN, then
`contents.merge(id, NaN, Double::sum)` and `purities.put(id, NaN)` — the NaN is persisted to NBT and poisons
`getTotalVolume`, `getFreeVolume`, `PhCalculator`, `PressureModel` and the whole reaction engine for that vessel.

Repro: a client (modified/buggy) sends `ChemicalNetwork.sendFunnelDose(pos, Double.NaN)`; the next tick writes NaN
into the vessel. Vanilla clients cannot produce NaN from `DoseSlider`, so this needs a non-standard client.
CONFIDENCE: medium (impact verified in code, trigger requires a modified client). Fix:
`if (!Double.isFinite(value)) return;` and the same check in every C2S handler (`MachineSettingsC2S` has the same
hole with `setTargetTemperature`, `MachineSettingsBlockEntity.java:54-60`).

### 8. P2 — Detaching one sealed piece unseals a vessel that still has another stopper mounted

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:316-326`

```java
String id = attachments.remove(attachments.size() - 1);
updatePortSeal();
if (com.chemical.apparatus.ApparatusRegistry.get(id)
        .map(t -> t.hasFlag("SEALED")).orElse(false))
    container.setSealed(false);
```

`ports()` returns 3 for `multi_flask` (`:292-299`), and several pieces carry `SEALED` (`stopper`,
`glass_stopper`, …). With a stopper **and** a sealed condenser mounted, sneak-detaching the condenser clears
`sealed` even though the stopper is still on a neck → the gases inside leak/vent although the vessel is still
stoppered. The reverse is also asymmetric: `addAttachment` (`:304-312`) sets sealed whenever the added piece is
SEALED, including the second one.

Repro: 3-neck flask + stopper + condenser, collect CO2, sneak-right-click to remove the condenser → `sealed=false`
(gas leaks out on the next reaction tick), one stopper still mounted.

Fix: after removal recompute `container.setSealed(attachments.stream().anyMatch(id -> hasFlag(id,"SEALED")))`.

### 9. P2 — Stale client snapshot: the panel keeps showing coolant/funnel data after the jacket/funnel is removed

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:763-774` vs `:840-847`, `:848-860`;
`src/main/java/com/chemical/client/ReactorScreen.java:204-218`

```java
if (tag.contains("simFunnel"))  { ... }   // applied only when present
if (tag.contains("simCoolant")) { ... }   // applied only when present
```

`getUpdateTag` omits `simFunnel` when no dosing funnel is mounted (`:840`) and omits `simCoolant` when no jacket is
adjacent (`:848`), but `load()` never clears the fields when the tag is absent. `ReactorScreen` gates the coolant
line on `getSimCoolantFlow() > 0 || getSimCoolantTempC() > 0` (`:212`) — not on "jacket present" — so a removed
cooling jacket keeps displaying its last temperature/flow indefinitely (until a chunk resend).

Repro: attach a cooling jacket with flow, open the panel, break the jacket, reopen the panel → the coolant line is
still there with the old numbers (the vessel's `simCoolant*` fields are never reset). Same for `simFunnelMl` after
detaching the funnel (hidden only because the screen also checks `hasDosingFunnel()`, but `getSimFunnelMl()` stays
stale for any other consumer).

Fix: `else { simFunnelMl = 0; simFunnelDose = doseMlPerTick; }` / `else { simCoolantTempC = 0; simCoolantFlow = 0; }`
and gate the coolant display on `adjacentJacket() != null`.

### 10. P2 — Built-in data makes `SealState.LEAK` unreachable (leak diagnostics are dead in default content)

`src/main/java/com/chemical/apparatus/PortRegistry.java:49-56`; `src/main/java/com/chemical/apparatus/PortType.java:24-37`

```java
public static SealState sealOf(String vesselApparatusId, List<String> attachments)
{
    if (attachments == null || attachments.isEmpty()) return SealState.OPEN;
    PortType neck = get(vesselApparatusId);
    for (String attachment : attachments)
        if (!PortType.canMate(neck, get(attachment))) return SealState.LEAK;
    return SealState.SEALED;
}
```

Every built-in apparatus JSON has **no `port_type` field** (checked `assets/chemical/apparatus/builtin.json`;
`ApparatusRegistry.parseApparatus` defaults it), so `PortType.defaultFor(shape)` returns `GROUND_JOINT` for
everything except the thermometer (`THERMOMETER`). `canMate(GROUND_JOINT, THERMOMETER)` is explicitly allowed
(`PortType.java:35-36`). Therefore `getPortSeal()` can only ever be `OPEN` or `SEALED` with shipped content:
`updatePortSeal()` (`:398-402`) never sets `sealLeaking`, the `chemical.reactor.warn_leak` warning
(`ReactorScreen.java:226-227`) never appears, and `getNodeState()["seal"]` never prints `LEAK`.

Repro: try any attachment combination from the creative tab — the panel never shows a leak. (A data pack that
declares `"port_type": "FLANGE"` on a piece makes it observable.) CONFIDENCE: high.

Fix: give at least the non-ground-joint shapes (`tube`/`connector` necks used with `FLANGE`/`TUBE` pieces) a
distinct `port_type` in the data, or derive the neck standard from the vessel instead of defaulting everything to
`GROUND_JOINT`.

### 11. P2 — Temperature / pressure-boost / dosing changes are not marked for save (lost if the chunk unloads inside the 20-tick window)

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:340-359`, `:415-434` (`conductHeat`), `:486-514`
(`updateTemperature`), `:125-146` (`doseTick`), `:637-645` (`burnFuel`)

```java
if (Math.abs(next - before) > 0.05) markForSync();   // updateTemperature
...
if (be.needsSync && be.tickCounter % 20 == 0) { be.needsSync = false; be.setChanged(); ... }
```

`markForSync()` only sets a network flag; `setChanged()` (which marks the chunk dirty) happens **only** in the
20-tick sync flush. `ChunkMap.save(ChunkAccess)` returns early when `!chunk.isUnsaved()` (verified with `javap` on
the mapped Forge jar), so a vessel that mutates its container in these paths and then becomes idle (early return at
`:335-337`, e.g. emptied while the flush is pending) or whose chunk unloads in that ≤19-tick window loses the new
temperature / `pressureBoostKpa` / funnel contents. `conductHeat` also writes
`other.getContainer().setTemperature(...)` without any `other.setChanged()`.

Repro (timing-dependent): heat a vessel to 150 °C, then empty it so it turns idle immediately and force a chunk
save/unload within the same second; the reloaded vessel is at the stored 20 °C. CONFIDENCE: medium (the save-skip
is proven; the window is small).

Fix: call `setChanged()` in `updateTemperature`, `doseTick`, `burnFuel`, `updatePressureBoost` and on the partner in
`conductHeat` (the network pack can stay on the throttled path).

### 12. P2 — Legacy vessels report "unknown apparatus" although the type resolves from the block

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:256-258`

```java
public boolean isTypeKnown()
{
    return com.chemical.apparatus.ApparatusRegistry.get(apparatusId).isPresent();
}
```

`getVesselType()` (`:159-165`) falls back to `getBlockState().getBlock().getDescriptionId()` when `apparatusId` is
empty (pre-`apparatus` saves / blocks placed by a datapack before the id was stored), but `isTypeKnown()` does not,
and `getTypeOrPlaceholder()` (`:262`) calls `getOrFallback("")` which logs "Unknown apparatus '' in item data" once.
The panel then shows `chemical.reactor.unknown_apparatus` (`ReactorScreen.java:228-229`) for a perfectly working
vessel.

Repro: edit an old save (or `/setblock` a `chemical:beaker` without BE NBT), open the panel → "unknown apparatus".

Fix: use `getVesselType() != null` (or derive the id the same way) in `isTypeKnown()`/`getTypeOrPlaceholder()`.

### 13. P2 — The new dosing rate is not pushed to clients (panel keeps showing the old rate)

`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:118-122` vs `:441-461` / `:840-847`;
`src/main/java/com/chemical/client/ReactorScreen.java:204-209`

```java
public void setDoseMlPerTick(double value)
{
    doseMlPerTick = Math.max(0.0, Math.min(50.0, value));
    setChanged();            // no markForSync()
}
```

The client only learns the rate from `simFunnel.dose` (`load`, `:766-768`), which is written by
`sendIncrementalSync`/`getUpdateTag`. `setDoseMlPerTick` does not set `needsSync`, and `syncSignature()` (`:451-461`)
does not include `doseMlPerTick`, so when the slider is released **and** nothing else changes the vessel (e.g. the
vessel is already full, so `doseTick` moves 0 g and never calls `markForSync`), no update packet is sent:
`ReactorScreen`'s "dose" text (`getSimFunnelDose()`) and a second player's slider keep showing the previous value
indefinitely.

Repro: fill the vessel completely, mount + charge a funnel, open two players' panels (or reopen after release),
drag the dose to 0 and release → the panel still prints the old rate (the server does use 0).

Fix: `markForSync()` in `setDoseMlPerTick` and add `doseMlPerTick` to `syncSignature()`.

### 14. P2 — Attachment items are dropped when a piston moves the vessel (`moving == true`)

`src/main/java/com/chemical/block/VesselBlock.java:80-101`

```java
if (!level.isClientSide && !state.is(newState.getBlock())
        && level.getBlockEntity(pos) instanceof VesselBlockEntity vessel)
{
    for (String attachment : vessel.getAttachments()) { ... addFreshEntity(drop); }
    vessel.getAttachments().clear();
```

`onRemove` is also called with `moving = true` for piston moves (and with a different block for
`/setblock`-style replacement). A pushed vessel spawns all its mounted glassware as item entities while the moved
block keeps no attachments; if the push is aborted/undone the pieces are duplicated as loose items. Attachments of
apparatus ids that no longer resolve are silently discarded (`item == null; continue;`).

Repro: push a vessel with a stopper using a piston → the stopper is ejected as an item. CONFIDENCE: medium
(depends on vanilla piston handling of block entities; the `moving` parameter is ignored by the method).

Fix: skip the drop when `moving` is true (or when the destination is a moving-piston placeholder) and log/drop an
"unknown attachment" placeholder instead of silently deleting ids.

---

## Verified OK (checked, no defect found)

- **BE sync mechanism works.** `getUpdatePacket()` is non-null (`VesselBlockEntity:969-973`), and
  `level.sendBlockUpdated(pos, state, state, 3)` used by `syncVessel`, `sendIncrementalSync`, `MachineSettings.commit`
  and `CompressorBlock.toggle` really does deliver `getUpdateTag`: `ServerLevel.sendBlockUpdated` →
  `ServerChunkCache.blockChanged` → `ChunkHolder.broadcastChanges` → `broadcastBlockEntity` broadcasts
  `BlockEntity.getUpdatePacket()` (verified in the mapped Forge jar). Chunk (re)send applies the tag through
  `LevelChunk.setBlockEntity` → `handleUpdateTag` (Forge patch verified).
- **`saveAdditional` ↔ `load` pairs** for `container`, `apparatus`, `lampLit`, `engine`, `dosing`, `dose`,
  `attachments` are symmetric. The `sim*` snapshot fields are intentionally tag-only (server draws from the engine)
  and are all applied in `load` — the only exception is the reaction trio in finding 1.
- **`syncSignature()` is a valid value-based comparison**: `CompoundTag.hashCode()` delegates to
  `this.tags.hashCode()` (verified with `javap`), so equal snapshots compare equal and the 20-tick "only on change"
  suppression works; it just omits `doseMlPerTick` (finding 13).
- **Side guards** are correct: `tick` is server-only (`VesselBlock.getTicker` returns null on the client and
  `tick` re-checks `isClientSide`), `VesselInteractions.handle` returns before any mutation on the client, and the
  client fall-through result (SUCCESS for container/indicator/glassware, PASS for empty hand/placeable) matches the
  server branches.
- **Break/dismantle drops (fixed during the audit):** `VesselBlock.getDrops` + new `BlockDrops` copy
  `saveToItem` (contents + apparatus id) into the dropped item and `onRemove` drops attachments separately; the
  `!state.is(newState.getBlock())` guard prevents attachment drops from `loadFromItem`'s own `setBlock` call.
  `tools/logs/selftest.log` (22:52) shows PASS for "breaking a vessel drops exactly one item" and "the dropped
  vessel keeps its contents (123.0 g)". No dupe path found in break/dismantle/sneak-place.
- **Container NBT round trip (fixed during the audit):** `SimpleChemicalContainer.deserializeNBT` now restores
  `purities`, `dissolved` and `pressureBoostKpa` (was dropping all three, which reset every reloaded assay to
  100 %); `ContainerTransfer.move` now carries the source assay. Selftest 22:52: PASS "assay survives container
  NBT (0.68)", PASS "compressor pressure survives container NBT"; the remaining FAIL "dissolved state survives
  container NBT" is a **test bug** — `ContainerSelfTest` sets `dissolved` on `potassium_nitrate` which is not in
  `contents`, and `serializeNBT` only writes per-content `dissolved` flags.
- **Dose units and burette overflow (fixed during the audit):** `doseTick` now converts mL→g via
  `volumeOf(1.0)`; the burette path returns overflow to the held container and reports the inserted amount.
- **Reaction engine fault isolation:** `runReactionTick` catches `RuntimeException`, logs once
  (`engineFaultLogged`) and keeps the contents; `ApparatusNetwork.tick` catches per-node exceptions.
- **No leaked block entities:** `NetworkScheduler.tick` re-resolves every node with `level.getBlockEntity(pos)`
  (`ApparatusNetwork.stillValid`, `:289-295`) before ticking and drops networks whose chunk is gone; chunks clear
  BEs through `onChunkUnloaded`/`setRemoved`. `VesselBlockEntity.onLoad` invalidates the network.
- **No tick-time crash path found:** every `container`/`level`/`BlockEntity` access in the audited methods is
  null/instance-checked; `emitVisualEffects`, `conductHeat`, `adjacentJacket`, `machinePowerWatts`, `getStirRpm`,
  `getPorts` all tolerate a null level. `clearMissingContent`/`missingContentIds` iterate snapshots.
- **Thread safety:** all audited mutation happens on the server thread; `NetworkScheduler.STATES` is a
  synchronized `WeakHashMap` and `ApparatusRegistry.WARNED_UNKNOWN` is a concurrent set.
- **Flags:** `REACTOR`, `MIXES`, `CAN_HEAT`, `GAS_CONTAINER`, `SEALED`, `CONDENSES`, `FRACTIONATES`, `FILTERS`,
  `SEPARATES`, `DISTILLS`, `ATTACH` are all consumed in code paths (`VesselReactionHost.supports`,
  `ApparatusBehaviors.of`, `NetworkNodeBehaviorRegistry.idsFromFlags`, `NodeRole`, leak capture,
  `VesselInteractions.attach`). `STORAGE` and `MEASURES` have no code consumer (cosmetic only) — cosmetic gap,
  not a defect.
- **`port_type`/`SealState` logic itself** is consistent (`canMate` matrix, `updatePortSeal` mirroring) — only the
  built-in data cannot produce `LEAK` (finding 10).
- **`ReactorMenu`**: read-only, no slots, `stillValid` distance/type check is correct; the panel is
  server-authoritative except for the missing reaction fields (finding 1) and the stale snapshot fields
  (finding 9).
- **`ApparatusRegistry` fallback** never returns null to the client through
  `GlasswareItem/VesselItem/GenericApparatusItem.getType()`; `ApparatusBehaviors.of` filters unknown ids without
  throwing.

### Residual risk not ranked (out of the vessel scope, noticed while tracing)

- `MachineSettingsC2S` also accepts `NaN` (`setTargetTemperature` clamps with `Math.max/min`), which would make a
  vessel's `heatTarget()` NaN — same fix as finding 7.
- `tools/logs/selftest.log` (22:52) still reports `[FAIL] pump -> pipe -> jacket -> pipe -> pump loop moves water`
  (cooling-jacket plumbing), unrelated to this scope but currently red.
