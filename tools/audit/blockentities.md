# Block-entity & instrument audit — chemical 1.32.3

Baseline: **commit `b6a97a0` ("1.32.3 rebuild after final headless verification")**.
All `path:line` references below are HEAD line numbers and were verified with `git show HEAD:<file>`.

> **Live-tree note (read this first).** While this audit ran (22:45–22:55 local) an uncommitted
> fix pass was editing many of these very files (`git status`: PumpBlock, PumpBlockEntity,
> SimpleChemicalContainer, ContainerTransfer, CoolingJacketBlock, CompressorBlock,
> HeatingMantleBlock, MagneticStirrerBlock, PipeBlock, VesselBlock, VesselBlockEntity,
> VesselInteractions, lang, self-tests; new `BlockDrops`/`DecorativeApparatusBlock`).
> Findings are therefore stated against HEAD so they stay reproducible. §F lists the ones I
> could see being addressed in that working tree, so nothing is fixed twice or lost.

Scope (read in full): `blockentity/PumpBlockEntity`, `block/PumpBlock`,
`container/{WaterTank,SimpleChemicalContainer,IChemicalContainer,ContainerTransfer}`,
`menu/StatusMenu`, `client/StatusScreen`, `blockentity/CoolingJacketBlockEntity`,
`block/CoolingJacketBlock`, `blockentity/CompressorBlockEntity`, `block/CompressorBlock`,
`blockentity/MachineSettingsBlockEntity`, `block/{HeatingMantleBlock,MagneticStirrerBlock}`,
`menu/MachineSettingsMenu`, `client/MachineSettingsScreen`, `item/ConfigWandItem`,
`client/PumpBlockEntityRenderer`.
Docs used as the intended-behaviour reference: `README.md`, `docs/01`, `docs/04`, `docs/06`.
Method: every public method/override traced to its call sites (grep), plus NBT round-trip and
empty/full/removed/wrong-item cases. No `src/` file was modified.

---

## P0 — crash / dupe / deletion / NBT loss

### P0-1 `SimpleChemicalContainer.deserializeNBT` silently discards purity, dissolved state and pressure boost

`src/main/java/com/chemical/container/SimpleChemicalContainer.java:78-87`

```java
public void deserializeNBT(CompoundTag nbt)
{
    SimpleChemicalContainer other = fromNbt(nbt, capacity);
    this.capacity = other.capacity;
    this.temperature = other.temperature;
    this.sealed = other.sealed;
    this.contents.clear();
    this.contents.putAll(other.contents);          // <-- purities / dissolved / pressureBoostKpa dropped
}
```

- `serializeNBT` (`:57-76`) writes per-entry `purity`, per-entry `dissolved` and the top-level
  `pressureBoostKpa`; `fromNbt` (`:38-54`) reads all three. `deserializeNBT` copies only
  capacity/temperature/sealed/contents, and it also never *clears* `purities`/`dissolved`, so a
  stale purity entry from a previous state can be attached to different content.
- Every real load path goes through `deserializeNBT`, not `fromNbt`:
  `VesselBlockEntity.load:700` (chunk save/load, i.e. every world save and every chunk reload),
  `VesselBlockEntity.loadFromItem:664` (every vessel placement), `PipeBlockEntity.load:117`,
  `CoolingJacketBlockEntity.load:208`, `PumpBlockEntity.load:257`. Client update tags carry
  `container.serializeNBT()` (`VesselBlockEntity.getUpdateTag:768`) and are applied through the
  same `load`, so the *client* also shows purity 1.0 / no dissolved solids.
- Consequence: a 36 % or 68 % reagent becomes 100 % after a world restart or a block re-place.
  Assay gates (`Reaction.min_purity`, `PassivationRegistry`, recrystallisation `< 0.98`) and
  dissolution/crystallisation all silently change behaviour; the reactor panel's purity column is
  wrong; `/chemistry vessel export` exports 1.0.
- Note the project's own self-test does **not** hit this: `ChemistrySelfTest:1105` and
  `ContainerSelfTest:86` round-trip through `SimpleChemicalContainer.fromNbt`, which restores the
  fields, so "pressure boost / purity survives NBT" is green while the in-game path loses them.

Repro: `/chemistry give` a 36 % nitric-acid bottle (or any reaction output with purity < 1), pour
it into a beaker, verify 0.36 in the reactor panel; save & quit / re-enter (or break the beaker and
re-place it from the item). The purity reads 100 %. For dissolved solids: dissolve potassium
nitrate hot (`Recrystallisation` path), reload the chunk; `isDissolved` is false and cooling no
longer crystallises.

Fix: in `deserializeNBT` copy `pressureBoostKpa`, `purities` and `dissolved` (clear first) —
i.e. use `fromNbt` as the single deserialisation path. CONFIDENCE: high.

### P0-2 Breaking a pump / jacket / compressor / mantle / stirrer deletes the block

`src/main/java/com/chemical/block/PumpBlock.java` (whole class), `CoolingJacketBlock.java`,
`CompressorBlock.java`, `HeatingMantleBlock.java`, `MagneticStirrerBlock.java`

The repo ships **no loot tables at all** (`glob src/main/resources/**/loot_tables/**` → 0 files),
and none of these five `BaseEntityBlock`s overrides `getDrops`. `BlockBehaviour.getDrops` resolves
the block's loot table, and a missing table is `LootTable.EMPTY` → empty drops.

Repro: place a cooling jacket, a pump, a compressor, a heating mantle, a magnetic stirrer; break
each one with a pickaxe (or any tool: `Block.getDrops` is used for all). Nothing drops — the item
is destroyed with the block. (Vessels are safe: `VesselBlock.getDrops:141-152` overrides it.)

Fix: override `getDrops` to return the block's own item (a shared helper is enough; the
`BlockDrops.self` helper the working tree adds does exactly this). CONFIDENCE: high — verified by
the absence of any loot table and the absence of overrides; the in-flight fix adds the same
override for all five blocks plus pipes.

---

## P1 — features that cannot be triggered or are broken as documented

### P1-1 A pump standing next to water self-primes to 100 % and then permanently rejects every water bucket

`src/main/java/com/chemical/blockentity/PumpBlockEntity.java:99-111` and `:58-64`,
`src/main/java/com/chemical/block/PumpBlock.java:102-104`

```java
// PumpBlockEntity.tick (every 10 ticks)
if (pump.tank.getFreeVolume() > 1e-6)
{
    ...
    pump.tank.insert("water", Math.min(20.0, pump.tank.getFreeVolume()));
```
```java
// PumpBlockEntity.fillFromWaterBucket
if (tank.getFreeVolume() < 999.0) return false;
```
```java
// PumpBlock.use, water bucket
if (pump.getTank().getFreeVolume() >= 999.0) { pump.getTank().insert("water", 1000.0); ... }
```

The 1 L tank is topped up to capacity by the adjacent-water priming (≈25 s), after which
`freeVolume` is 0 < 999. From then on the bucket branch always answers `chemical.msg.pump_full`
and the dashboard slot (which calls `fillFromWaterBucket`) refuses as well. The only remaining way
to put a bucket in is to first drain ≥999 mL with an empty bucket or an empty vessel, i.e. the
documented "手持水桶右键泵（+1000 mL）" (`docs/06 §6.6.2`) only works while the tank is (nearly)
empty. This is the user-reported "pump tank cannot be filled with water" symptom.

Repro: place a pump in any body of water, wait ~30 s, right-click it with a water bucket → "Pump
is full", no water added, bucket kept. Repeat with the config-wand dashboard slot → bucket stays.

Fix: keep a bucket's worth of head-room during priming and require `freeVolume >= BUCKET_ML`
before inserting exactly `BUCKET_ML` (the working tree does this with a 2 L tank +
`PRIME_RESERVE_ML = 1000`). CONFIDENCE: high.

### P1-2 The pump status screen cannot be opened with the config wand (plain right-click toggles the mode instead)

`src/main/java/com/chemical/block/PumpBlock.java:177-186`, `src/main/java/com/chemical/item/ConfigWandItem.java:23-33`,
`src/main/java/com/chemical/blockentity/PumpBlockEntity.java:147-162`

```java
// PumpBlock.use: runs before ItemStack.useOn
if (!shouldToggle(held))          // true for anything that is not a BlockItem — incl. the wand
    return InteractionResult.PASS;
if (!level.isClientSide)
{
    boolean nowExtract = !state.getValue(EXTRACT);
    level.setBlock(pos, state.setValue(EXTRACT, nowExtract), 3);
```
```java
// ConfigWandItem.useOn — the only caller of PumpBlockEntity.configure
if (!(level.getBlockEntity(pos) instanceof IApparatusConfigurable configurable)) return InteractionResult.PASS;
```

In 1.20.1 `ServerPlayerGameMode.useItemOn` calls `blockState.use(...)` first and only falls back to
`stack.useOn(...)` when the block use returns `PASS`. A pump right-clicked with the wand therefore
toggles EXTRACT/INSERT and consumes the interaction, so `ConfigWandItem.useOn` → `configure()` →
`StatusMenu` never runs. Only **sneak** + right-click with the wand reaches `configure` (sneak skips
the block use). Docs `04 §4.7` / `06 §6.6.3` say a plain wand right-click opens the pump dashboard.

Repro: give yourself `chemical:config_wand`, right-click a pump: you get "Mode: extract" and no
GUI. Sneak+right-click: the dashboard opens.

Fix: have `ConfigWandItem` override `IForgeItem#onItemUseFirst` (runs before the block use), or let
`PumpBlock.use` delegate to `configure` when `held.getItem()` is the wand. CONFIDENCE: high for the
behaviour; the sneak path proves `configure` itself works.

### P1-3 The pump dashboard's bucket slot can never receive an item from a player

`src/main/java/com/chemical/menu/StatusMenu.java:41-96`, `:143-149`

```java
addSlot(new Slot(bucketSlot, 0, BUCKET_SLOT_X, BUCKET_SLOT_Y) { ... mayPlace(stack) { return stack.is(Items.WATER_BUCKET); } ... });
```
```java
public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }
```

The menu adds *no* player-inventory slots and `quickMoveStack` always returns empty. With no
inventory slots on screen there is no way to put an item on the cursor, so the only functional
control of the dashboard can never be used; the water bucket cannot be moved into the slot. The
javadoc claim ("dropping a water bucket in it fills the 1 L tank") is unreachable, and
`NetworkSelfTest:406` passes only because it calls `slot.set(...)` directly.

Repro: open the pump dashboard (see P1-2 for the sneak workaround): the 240×160 window shows an
empty bucket slot on the right and no inventory grid; click/drag does nothing.

Fix: add the standard player inventory + hotbar slots and a `quickMoveStack` (or delete the slot
and rely on the block interaction). CONFIDENCE: high.

### P1-4 Config wand cannot configure a vessel: the interaction falls through to a `null` InteractionResult

`src/main/java/com/chemical/item/ConfigWandItem.java:23-33`

```java
if (!(level.getBlockEntity(pos) instanceof IApparatusConfigurable configurable))
    return InteractionResult.PASS;
```
For a vessel the wand never gets this far either: `VesselBlock.use:156` → `VesselInteractions.handle`
claims the click first; the wand is neither a container, an indicator nor glassware, so on the
server `VesselInteractions.transfer:201` returns `null` and `openStatus:365` returns `null`
(hand not empty) → `handle:75` returns `null` → `VesselBlock.use` returns `null` →
`interactionresult.consumesAction()` in `ServerPlayerGameMode.useItemOn` dereferences null.
Docs `04 §4.7`: "容器 → ReactorScreen（配置手杖右键）".

Repro: right-click a placed beaker while holding `chemical:config_wand` (or a water bucket / stick
— anything that is not a chemical container/BlockItem). Expect: no reactor screen; check the server
log for an exception on the use packet. The vessel screen does open with an empty hand.

Fix (wand side, in scope): move the wand to `onItemUseFirst`. The null return and the missing
`InteractionResult.PASS` fallback belong to `interaction/VesselInteractions.java:47-76` — outside
this audit's scope, so this should also be routed to whoever owns `VesselBlock`. CONFIDENCE:
medium on the NPE (depends on the Forge 1.20.1 caller, which does not null-check), high that the
wand cannot open the reactor screen.

### P1-5 `ContainerTransfer.move` does not carry assay: pouring resets purity to 100 %

`src/main/java/com/chemical/container/ContainerTransfer.java:22-43`

```java
double got = source.extract(e.getKey(), take);
double leftover = target.insert(e.getKey(), got);
if (leftover > 0) source.insert(e.getKey(), leftover);
moved += got - leftover;                       // mass only: purity / dissolved never copied
```

`insert` (see P2-1) has no purity parameter, so the target keeps its default 1.0. The one pour path
in the game is `VesselInteractions:273` / `:333` (and the dosing funnel `:262`), which reads
`heldContainer.getPurity(incoming)` only for the dilution-safety maths (`:254-258`) and then loses
it. Same for scooping out: the item's container NBT gets mass but purity defaults to 1.0.

Repro: produce a distillate with assay < 1 (e.g. the 95.6 % ethanol azeotrope), scoop it into a
beaker item, pour it into another vessel: the reactor panel shows 100 %. Distillation's
"purity 0.956" is not preserved across a single pour.

Fix: after `target.insert`, set the target purity to the mass-weighted mean of the existing target
purity and `source.getPurity(id)` (the uncommitted working tree implements exactly this).
CONFIDENCE: high (the code has no other purity-carrying path; `VesselInteractions` proves the
intent by reading the source purity for the hazard check).

---

## P2 — design / usability / inconsistency

### P2-1 `insert()`'s purity mix is arithmetically wrong and drives assay down on every refill

`src/main/java/com/chemical/container/SimpleChemicalContainer.java:116-124`

```java
double existing = contents.getOrDefault(substanceId, 0.0);
double existingPurity = purities.getOrDefault(substanceId, 1.0);
if (existing > 0)
    purities.put(substanceId, (existingPurity * existing) / (existing + added));   // incoming purity term missing
```

Adding pure material (purity 1.0) to 100 g of a 50 % liquid gives 25 %, not 75 %; every additional
pour of the same substance halves the assay. `ReactionEngine` gets the same calculation right at
`:820-825` (`(existingPurity*existing + output.purity()*grams)/(...)*`), which shows the intended
formula. Repro: vessel with 50 g water at purity 0.5 (set by a reaction), pour 50 g more water →
`getPurity("water")` = 0.25. Fix: add the incoming-purity term (assume 1.0 for plain `insert`), or
add an `insert(id, grams, purity)` overload. CONFIDENCE: high; already fixed in the working tree.

### P2-2 Bucket fill/drain is off by up to 1 mL in both directions

`src/main/java/com/chemical/block/PumpBlock.java:102-104`, `:123-125`;
`src/main/java/com/chemical/blockentity/PumpBlockEntity.java:58-64`

```java
if (pump.getTank().getFreeVolume() >= 999.0) { pump.getTank().insert("water", 1000.0); ... }  // leftover discarded
if (held.is(Items.BUCKET) && pump.getTank().getMass("water") >= 999.0) { pump.getTank().extract("water", 1000.0); ... }
```

With 999.0–999.99 mL free the bucket is consumed and up to 1 mL of water is deleted; with
999.0–999.99 mL in the tank the player receives a full water bucket for less than 1000 mL (1 mL
created). Violates the project's stated mass-conservation rule ("数值截断除外，需 clamp 并记录").
Repro: fill a pump to 1999.5 mL of a 2000 mL tank (only reachable through the tank NBT or the
priming on a 1 L tank), right-click with a bucket. Fix: accept the bucket only when the whole
`BUCKET_ML` fits and insert/extract exactly the accepted amount. CONFIDENCE: high; the working
tree keeps the same ±1 mL guard.

### P2-3 Pump throughput disagrees with the documented rates and with the pipe network

`src/main/java/com/chemical/blockentity/PumpBlockEntity.java:91-111`

```java
if (++pump.tickCounter % 10 != 0) return;            // body runs 1 tick in 10
double budget = pump.transferBudgetMl() * 2.0;       // 100 g at 300 RPM, per 10 ticks
... pump.tank.insert("water", Math.min(20.0, ...));  // 20 mL per 10 ticks
```

Docs `04 §4.4/§4.6`: "泵→管 50 mL/tick × RPM/300", "自动补水 20 mL/tick". Actual: direct
pump↔vessel transfer is 10 g/tick at 300 RPM (5× slower than the pipe pass, which uses the full
per-tick `transferBudgetMl()`, `ApparatusNetwork:112`), and self-priming is 2 mL/tick (10× slower
than documented). The unexplained `* 2.0` and the gram/mL mix (`budget` is mL, `moveLimited` treats
it as grams) are also inconsistent with `FluidTransport` which is volume-based. Repro: measure the
tank filling next to water (2 mL/tick, not 20) or the vessel transfer speed vs a pipe hop. Fix:
either run the pump body every tick with the per-tick budget or document/rename the units; drop the
`* 2.0` magic. CONFIDENCE: high on the numbers, medium on which rate is intended (the working tree
moves to `* 10.0`, i.e. it chose the per-tick rate).

### P2-4 A non-water pump reports nothing; it just does nothing forever

`src/main/java/com/chemical/container/WaterTank.java:14-19`, `PumpBlockEntity.java:112-127`

```java
public double insert(String substanceId, double grams) {
    if (!"water".equals(substanceId)) return grams;   // rejected, no signal
```
In EXTRACT mode the pump calls `moveLimited(vessel, tank, budget)`: the extraction succeeds, the
tank returns the whole amount, `moveLimited` puts it back — every 10 ticks, forever, with no
message, particle or GUI hint. The same happens for a pipe feeding a non-water liquid
(`ApparatusNetwork.pumpEdge` → `transferLiquid` → rejected). Docs `04 §4.6` promise
"其他液体会被拒绝并提示". Only the manual block/container interaction prints
`chemical.msg.pump_water_only` (`PumpBlock:147-157`). Repro: put a pump against a beaker of ethanol
(extract mode), watch: no motion, no chat, nothing. Fix: throttle a `chemical.msg.pump_water_only`
action-bar hint when the extract pass returns 0 because of a reject, or bubble particles.
CONFIDENCE: high.

### P2-5 Both status dashboards are frozen snapshots while the GUI is open

`src/main/java/com/chemical/blockentity/PumpBlockEntity.java:164-171`,
`src/main/java/com/chemical/blockentity/CoolingJacketBlockEntity.java:187-194`, `:173-185`

The client only ever sees `getUpdateTag` after a `sendBlockUpdated`, and the only such call is the
one issued by `configure()` just before the screen opens (`PumpBlockEntity:154`,
`CoolingJacketBlockEntity:177`). The pump never sends an update when its tank changes
(tick / bucket / container transfer only `setChanged`); the jacket only marks the chunk dirty in
`exchangeHeat:104-105`. So a dashboard opened once shows the tank level, coolant volume, coolant
temperature and flow of the instant it was opened, forever — while the coolant temperature changes
every 2 ticks. Docs `06 §6.2` present these as live instruments. Repro: open the pump dashboard and
watch it while water is pumped out/into the tank; the numbers do not move. Fix: throttled
`sendBlockUpdated` (e.g. every 20 ticks) for nodes whose block entity has an open viewer, or a
`ContainerData`-style sync. CONFIDENCE: high.

### P2-6 The dashboard's EXTRACT/INSERT button has no effect on pipe transport, and the pump's FACING is dead

`src/main/java/com/chemical/block/PumpBlock.java:33`, `PumpBlockEntity.java:96`, `:112-115`

`PumpBlock.EXTRACT` is only read by the pump's own block tick (adjacent *vessels*). The pipe/network
transport uses `ApparatusNetwork.pumpEdge`, which ignores the mode and switches direction on the
pump's fill ratio (<40 % suck, else push) — documented in `04 §4.4`, but the dashboard
(`StatusScreen:40-50`) and `06 §6.6.3` advertise the mode as the pump's operating mode. A pump can
therefore extract from a vessel via the block tick and be pushed back into the same vessel by the
network in the same tick. Related: `FACING` is set on placement and never read by the tick or by
`getPorts` (all six directions are used), contradicting the class javadoc "pulls … from the vessel
it faces" and `06 §6.1` "泵按朝向抽/送". Repro: set a pump to INSERT next to a pipe line; the pipe
flow behaves exactly the same as in EXTRACT. Fix: pass the mode into the network flow (a
`NetworkNode` accessor) or remove the mode from the dashboard/docs; use `FACING` for the vessel
transfer or delete the property. CONFIDENCE: high on the code, medium on the intended semantics
(docs contradict each other).

### P2-7 The compressor has no visible state and does not check what it is compressing

`src/main/java/com/chemical/block/CompressorBlock.java:55-68`,
`src/main/java/com/chemical/blockentity/CompressorBlockEntity.java:29-40`

Right-click toggles `active`, prints a message and syncs the BE — but the block has no blockstate
property, no model variant, no tooltip and no GUI, so after the message disappears (or after a
relog) the player cannot tell whether it is on. Toggling with no vessel above, or a vessel that is
not sealed, prints "compressor on" while `VesselBlockEntity.updatePressureBoost:460-475` applies
nothing (the boost is only read for sealed vessels). Docs advertise "pressurises the sealed vessel
above … persisted and vented correctly" (the persistence/venting part is implemented and OK).
Repro: toggle a compressor with nothing above; the message claims success. Fix: add an `active`
blockstate + model (like the pump's `extract`), and report "no sealed vessel above" when the target
is missing. CONFIDENCE: high for the missing feedback, medium on validation being required.

### P2-8 Cooling-jacket thermal model: energy is created at the 99 °C clamp, half-rate exchange, gram/mL mix

`src/main/java/com/chemical/blockentity/CoolingJacketBlockEntity.java:65-107`

```java
coolant.setTemperature(Math.min(99.0, coolantTemperature + heat * DT / coolantCapacity));
```
```java
private static final double DT = 0.05;          // one tick
...
if (jacket.tickCounter % 2 == 0) jacket.exchangeHeat(level);    // but runs every 2 ticks
```
```java
coolant.setTemperature((coolant.getTemperature() * mass + sourceTemperatureC * millilitres) / (mass + millilitres));
```

- When the coolant reaches 99 °C the vessel keeps transferring `UA*ΔT` joules "into" the coolant,
  which the clamp discards — the jacket cools forever with boiling coolant (energy not conserved,
  contradicts "热量随回水带走").
- `exchangeHeat` applies one tick worth of energy every two ticks, i.e. the documented 180 W/K
  coefficient behaves as 90 W/K.
- `noteInflow` mixes a *mass* (g) with a *volume* (mL); it is only coincidentally correct because
  water is 1 g/mL, and the function is called with the volume returned by `flowJackets`.

Repro: run a 400 °C vessel next to a jacket with no inflow; the coolant pins at 99 °C and the vessel
keeps cooling at full rate. Fix: stop the exchange once the coolant is at the clamp (or vent the
excess), call it every tick or use `DT = 0.1`, and convert with `SubstanceManager` density.
CONFIDENCE: high on the code facts, medium on severity (physics, not crash).

### P2-9 Machine contents are destroyed when the block is broken

`src/main/java/com/chemical/blockentity/PumpBlockEntity.java` (tank, 1–2 L water) and
`CoolingJacketBlockEntity.java` (coolant, 500 mL); neither block has a content-aware drop, and at
HEAD neither has any drop at all (see P0-2)

Vessels copy their contents into the dropped item (`VesselBlock.getDrops:141-152` +
`VesselBlockEntity.saveToItem:686-692`). Pumps/jackets do not, so up to 2 L of water and the
jacket's 500 mL coolant vanish. Repro: fill a pump/jacket, break it → no visual spill, no item.
Fix: spill the container as a particle/`ItemEntity` of the block item with a `container` tag, or
explicitly document the loss. CONFIDENCE: high; low payoff (water is cheap) — listed because the
P0-2 fix restores the block item but still destroys the fluid.

---

## P3 — hygiene / glaring cosmetic issues

### P3-1 Dashboard and settings-window polish

`src/main/java/com/chemical/client/StatusScreen.java:68-78`, `:53-56`, `:89-92`;
`src/main/java/com/chemical/menu/StatusMenu.java:172-179`

- The RPM slider's label shows the unrounded `value*1200` while `applyValue` stores
  `round(value*1200/50)*50` → the label can say 1234 RPM while 1200 is sent.
- `sendPump` only fires in `onRelease`; closing the screen mid-drag (Escape while holding the
  mouse) discards the change.
- `renderBackground` is called explicitly and again by `super.render`.
- `StatusMenu.stillValid` has no distance check (unlike `MachineSettingsMenu.stillValid:38-43`),
  so the dashboard stays "valid" at any range inside loaded chunks.

Fix: round in `updateMessage`, send on close/change, drop the extra `renderBackground`, add the
same 64-distance² check. CONFIDENCE: high (cosmetic).

### P3-2 Dead code, double work and unvalidated NBT loads

- `PumpBlockEntity.onNetworkTick:216-220` is an empty stage-1 stub; `PumpBlockEntity` links the
  unused `SimpleChemicalContainer` import (`:7`).
- `CompressorBlock.createBlockStateDefinition:31-34` and `HeatingMantleBlock/MagneticStirrerBlock:32-35`
  are empty overrides.
- `HeatingMantleBlock.use:61-74` and `MagneticStirrerBlock.use:61-74` call
  `MachineSettingsBlockEntity.ensure(level, pos)` twice per click (and ignore the result of the
  first call).
- `PumpBlockEntity.load:253-259` restores `speed_rpm` without clamping (negative NBT ⇒ negative
  budget ⇒ the pump never moves), `MachineSettingsBlockEntity.load:154-161` restores
  target/rpm/power unclamped (a corrupt tag can set 4000 °C / 20000 W).
- `PumpBlockEntity.getNodeState:222-230` / `isNetworkActive:238-243` call
  `getBlockState(...).getValue(PumpBlock.EXTRACT)` without `hasProperty`; if a cached network still
  reports the node while the state is not a pump, this throws (the debug command path is not
  guarded like `ApparatusNetwork.tick`'s try/catch).

Fix: delete the stubs, clamp on load, guard the property read. CONFIDENCE: high (cosmetic).

### P3-3 Client visuals: stretched machine GUI, always-spinning pump

- `MachineSettingsScreen.renderBg:96` blits `textures/gui/machine.png` as a 176×120 source into a
  176×150 area → the panel is stretched.
- `PumpBlockEntityRenderer.render:35-58` derives the gear angle from `getGameTime()` only: a pump
  at 0 RPM, with an empty tank and in INSERT mode still spins at full speed, so the renderer does
  not show "what the pump is doing" as its javadoc claims.

Fix: blit with the real texture size, and scale the angle by `getSpeedRpm()` and zero it when the
tank is empty. CONFIDENCE: high (cosmetic).

---

## Verified OK (checked, no defect found at HEAD)

- **BE persistence basics:** `PumpBlockEntity` (tank + `speed_rpm`), `CoolingJacketBlockEntity`
  (`coolant`), `MachineSettingsBlockEntity` (temperature/rpm/power), `CompressorBlockEntity`
  (`active`) all override `load`/`saveAdditional` symmetrically and call `setChanged()` in their
  mutation paths; every one also implements `getUpdateTag` + `getUpdatePacket`, and the compressor
  and machine settings call `sendBlockUpdated` on change (the pump/jacket only on GUI open, see
  P2-5). No field that drives rendering/GUI is missing from both save and update tag (the purity
  problem is inside the container serialiser, P0-1).
- **Pump/machine packet handlers:** `PumpSettingsC2S`/`MachineSettingsC2S` validate the sender
  (≤8 blocks) and the block-entity type, and the pump packet also flips the blockstate via
  `setBlockUpdate` + `NetworkScheduler.invalidate`; the machine settings written by the GUI are
  exactly the ones read by the vessel above (`VesselBlockEntity.heatTarget/machineTarget/getStirRpm/
  machinePowerWatts`, `VesselReactionHost`), so the sliders really drive heating/stirring/ODE power.
- **Compressor wiring:** `VesselBlockEntity.updatePressureBoost:460-475` reads the compressor below
  every tick and applies the boost only to sealed vessels, resets to 0 when broken, and
  `PressureModel`/`Safety.vent` consume it — the README claim holds.
- **Mass conservation of the transfer primitives:** `WaterTank.insert` refunds non-water 1:1;
  `PumpBlockEntity.moveLimited:131-145` returns the rejected remainder to the source;
  `ContainerTransfer.move` returns the leftover to the source; `FluidTransport.move/transferLiquid/
  equalizeLiquid/equalizeGas` all return leftovers (outside scope, checked as a call site).
  `SimpleChemicalContainer.insert` clamps `fits` at ≥0, `extract` clamps at the held mass, and the
  water density (1.0 g/mL) makes the pump's bucket arithmetic exact when it is not clipped by the
  ±1 mL guard (P2-2).
- **Jacket heat direction/units:** `heat = UA*(vessel−coolant)` is W, `heat*DT/heatCapacity` is K,
  and only positive heat is applied (a colder coolant cannot heat the vessel); the through-flow
  water exchange is mass-conserving through `transferWater` (ApparatusNetwork:188-201).
- **Menu/screen registration:** both menu types and screens are registered in `ChemicalMod`
  (`:90/:98/:175-183`), `StatusMenu`/`MachineSettingsMenu` re-create themselves from the buffer
  identically on both sides, and `StatusMenu.removed:152-170` hands a left-over bucket back to the
  player instead of deleting it (with the re-entrancy guard `handlingBucket`).
- **Block ticking:** all five blocks return `null` from `getTicker` on the client, so no chemistry
  or network work runs client-side; `PumpBlock.EXTRACT` is a real blockstate synced with flag 3 and
  read by the renderer/dashboard.
- **Cooling jacket node contract:** `flowContainer`/`getPorts`/`isNetworkActive` match the network's
  expectations (jacket edges are handled by `flowJackets`, not by the generic equaliser), and the
  jacket does not exchange coolant with adjacent vessels (only heat).

---

## F. Already changed in the uncommitted working tree (observed during this audit)

Not re-reported as open defects, but listed so the Lead can verify the fix and avoid double work:

1. `SimpleChemicalContainer.deserializeNBT` now copies `pressureBoostKpa`, `purities`, `dissolved`
   and clears the stale maps (fixes P0-1).
2. `SimpleChemicalContainer.insert` now uses `(existingPurity*existing + added)/(existing+added)`
   and removes the purity entry for a fresh substance (fixes P2-1).
3. `ContainerTransfer.move` now reads the source purity before extracting and sets the mixed target
   purity afterwards (fixes P1-5).
4. New `block/BlockDrops.self` + `getDrops` overrides on pump/jacket/compressor/mantle/stirrer/pipe
   and the new `DecorativeApparatusBlock` (fixes P0-2).
5. Pump redesign: 1 L → 2 L tank, `PRIME_RESERVE_ML = 1000`, self-priming moved to every tick at
   20 mL/tick, direct-transfer budget `* 10.0` => per-tick rate (fixes P1-1, P2-3), plus
   `lang` message keys.
6. Self-tests were edited in the same pass (`NetworkSelfTest`, `ContainerSelfTest`,
   `ChemicalCommands`) — worth confirming the new pump tests actually exercise the 2 L tank and that
   the old "a bucket needs 999 mL of free space" expectation was updated.

**Uncommitted-fix risk to verify:** the tank's capacity is persisted and restored
(`SimpleChemicalContainer.serializeNBT/fromNbt("capacity")`, `PumpBlockEntity.load:257`). Existing
saves therefore keep the old 1000 mL capacity while the new priming fills up to
`PRIME_RESERVE_ML = 1000`, i.e. an old pump still ends up completely full and rejects every bucket —
the P1-1 symptom survives for existing worlds. `PumpBlockEntity.load` should force
`tank.setCapacity(TANK_CAPACITY_ML)` (or ignore the saved capacity) for a safe migration.
CONFIDENCE: high on the NBT flow (verified in `fromNbt`/`serializeNBT`), medium on whether the
release target includes existing saves.

**Cross-scope note for the vessel auditor:** `interaction/VesselInteractions.handle:47-76` can return
`null` (non-container item: `transfer:201` → null, `openStatus:365` → null) and `VesselBlock.use:156`
returns it unguarded to `ServerPlayerGameMode.useItemOn`, which dereferences the result — a
right-click on any vessel with a non-container item (water bucket, stick, tool) is the trigger.
This is outside this audit's file scope, but it is a likely P0 and it is also why the config wand
cannot open the reactor screen (P1-4).
