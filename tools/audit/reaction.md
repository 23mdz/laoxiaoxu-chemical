# Reaction / simulation / chemistry audit

Scope: `com.chemical.reaction.*` (ReactionEngine, ReactionRegistry, Reaction, KineticSolver,
OdeReactionAdapter, Stoichiometry, OperationRegistry, ReactionOperation, VesselReactionHost),
`com.chemical.sim.*`, `com.chemical.chemistry.*` (FluidTransport excluded), plus the reaction and
substance JSON in `src/main/resources/data/chemical/{reactions,substances}`.

Snapshot: git `b6a97a0` (1.32.3). The working tree also contains uncommitted edits made by other
agents **outside** this scope (`VesselBlockEntity`, `SimpleChemicalContainer`, `ContainerTransfer`,
`VesselInteractions`, ...). Line numbers in this file were taken from the files in this snapshot;
scope files (`reaction/`, `sim/`, `chemistry/`) were not modified during this audit. I did not edit
any code, only this report.

Method: full read of every scope file; field-by-field cross-check against `docs/03`, `docs/05`,
`docs/08`; grep for every documented JSON field; checked every `/` on container/density/molar-mass
values and every `pow`/`log`/`exp` argument; `python tools/audit_data.py` = `182 substances /
122 reactions / 0 problems / 0 warnings` (so the shipped data itself is element-balanced).

Legend: **P0** crash/corruption, **P1** documented mechanism silently wrong or dead, **P2** design /
math / perf. Confidence is given where the trigger is conditional.

---

## P0

### 1. RK4 min-step fallback accepts a non-finite candidate: Infinity amounts (mass creation) and NaN temperature reach NBT
`src/main/java/com/chemical/sim/Rk4Solver.java:127-138`

```java
else
{
    // minimum step: accept with clamping, never produce NaN or negatives
    minStepHits++;
    accepted = true;
}
...
for (int i = 0; i < n.length; i++)
{
    double next = n[i] + delta[i];
    n[i] = next > 0 ? next : 0.0;
}
temperature = Math.max(0.0, Math.min(1500.0, temperature + candidateTemperatureRate()));
```

`MIN_H` is reached **after** `finite(delta)` already failed (lines 93-99). The accepted `delta` is
therefore still `±Inf`/`NaN`:
* `n[i] + Inf = Inf` and `Inf > 0` is true, so `n[i]` becomes `+Inf` (reactants become `-Inf` ->
  clamped to `0`, i.e. the vessel loses mass while products gain it);
* `Math.max(0.0, Math.min(1500.0, T + NaN))` returns **NaN** (both `Math.min`/`Math.max` propagate
  NaN), so the "never NaN" guarantee in `docs/03 §3.4` is false.

`OdeReactionAdapter.step` then writes this back unguarded
(`OdeReactionAdapter.java:177-184`: `target = state.moles(...)*molarMass; container.insert(id, target)`)
and `SimpleChemicalContainer.serializeNBT` persists raw doubles, so `Inf`/`NaN` end up in block NBT
(and in the panel/model). `+Inf` moles are "saved" only by `insert()` clipping to capacity, which
silently turns one species into a capacity-sized mass — a large mass-creation event per engine tick.

Reachable from data: `Derivatives.evaluate` has no `temperatureK <= 0` guard
(`Derivatives.java:64` calls `Math.exp(-ea[j] / (R*temperatureK))` directly, while the unused
helpers `RateModel.rateConstant`/`ReactionSpec.rateConstant` do guard it). A data-pack kinetics entry
with `activation_energy_kj_per_mol` written in J instead of kJ (e.g. `50000`) makes
`OdeReactionAdapter.specOf` compute `pre = k0*exp(5e7/2477) = Infinity`, and a `rate_constant_per_s`
of `1e400` parses to `Infinity` as well. Infinite `pre` -> infinite rates -> infinite deltas at every
`h`, accepted at `MIN_H`.

Repro: put a data-pack reaction with `"solver":"ode"` and `"activation_energy_kj_per_mol": 50000`
plus its inputs in a beaker; after ~10 game ticks the vessel contents become `Inf`-derived masses and
the temperature is NaN (or jumps to 1500 K).

Fix: at the `MIN_H` acceptance, if `!finite(delta)` or `!Double.isFinite(dT)`, use a zero delta and
leave the state untouched (count it separately); additionally validate `k0/Ea/orders` bounds at load
and clamp `pre` to a finite maximum.

Confidence: high on the code path; the shipped data (max Ea = 80 kJ) does not trigger it, only
replaceable data does.

### 2. `FormulaParser` recursion: `StackOverflowError` escapes the loader's `catch (Exception)` and crashes content load
`src/main/java/com/chemical/chemistry/FormulaParser.java:111-140` (recursion at line 138
`parsePart(inner, sub);`) called from `SubstanceManager.java:274`
(`: FormulaParser.parse(formula).molarMass()`), inside `SubstanceManager.loadFile` whose only guard
is `catch (Exception e)` (`SubstanceManager.java:258-261`).

`parsePart` recurses once per parenthesis nesting level and there is no depth or length limit. A
balanced formula such as `Ca` + `(`*6000 + `OH` + `)`*6000 in a substance JSON (with `molar_mass`
omitted, which is the documented optional-fallback path) throws `StackOverflowError`, an `Error`
that `catch (Exception)` does not catch, so it propagates out of `loadFile` -> `loadBuiltin` ->
`ChemicalMod` init: the game crashes on startup/`/chemistry reload` instead of logging the bad file.

Repro: add `{"id":"x","formula":"<nested>","state":"solid"}` to a data pack (no `molar_mass`) and
start the server.

Fix: enforce a nesting-depth limit (e.g. 32) and a formula length limit in `parsePart`, or parse
iteratively with an explicit stack; also catch `Throwable` per file in the registries.

---

## P1

### 3. ODE reactions ignore the documented input purity gates (`min_purity`/`max_purity`)
`src/main/java/com/chemical/reaction/ReactionEngine.java:1025-1029`, `:167`, `:1197-1204`

`findMatching()` explicitly skips purity for ODE reactions:

```java
if (OdeReactionAdapter.supports(r))
{
    for (Reaction.Amount input : r.inputs())
        if (container.getMass(input.id()) <= 1e-12) inputsOk = false;
}
```

`eligibleOdeReactions()` then *does* check purity (`:1199-1203`), but
`tick()` throws that result away:

```java
java.util.List<Reaction> odeReactions = eligibleOdeReactions(container);
if (odeReactions.isEmpty()) odeReactions = java.util.List.of(reaction);   // :167
```

So once `findMatching` returns an ODE reaction, it is integrated even when every purity gate failed.
Every shipped ODE reaction that declares a purity gate is affected: `chemistry_extra.json`
`fuming_nitric_acid` declares `min_purity 0.95` (potassium_nitrate) and `0.92` (sulfuric_acid) but
runs with 50 %/10 % reagents; `organic.json` esterification declares ethanol 0.9 / acetic acid 0.95;
`inorganic.json` neutralization (NaOH 0.9) and silver_nitrate_chloride (0.9/0.9). Because
`normalizeConcentrations()` (`ReactionEngine.java:474-498`) continuously lowers every major liquid's
purity to its mass fraction once water is present, this also means "assay follows composition"
(README) has no effect on ODE reactions at all.

Repro: 46 g 50 %-ethanol (setPurity 0.5) + 60 g 95 % acetic acid + 5 g 95 % sulfuric acid in a
REACTOR at 80 °C: esterification runs. The legacy path would reject it.

Fix: apply the same `hasInput()` purity test in the ODE branch of `findMatching` (or derive the
primary from `eligibleOdeReactions` and return empty when the matched reaction is not eligible).

### 4. Reversible ODE reaction: the reverse rate law uses the *forward* `orders`, so the reaction never reaches equilibrium
`src/main/java/com/chemical/reaction/OdeReactionAdapter.java:244-259` + `ReactionNetwork.java:75-76`

```java
Map<String, Double> orders = new LinkedHashMap<>();
if (!kinetics.orders().isEmpty())
    for (var entry : kinetics.orders().entrySet()) orders.put(entry.getKey(), (double) entry.getValue());
else
    orders.putAll(reverse ? products : reactants);
if (reverse)
{
    ...
    Map<String, Double> swap = reactants;
    reactants = products;
    products = swap;
}
```

The `orders` map is built from the *unswapped* kinetics and is not swapped/remapped for the reverse
leftover step, so the reverse reaction rate becomes `k_r * [ethanol] * [acetic_acid]` instead of
`k_r * [ethyl_acetate] * [water]` (ReactionNetwork writes the exponents onto those species indexes;
products are not filtered out of `orders`). Net rate = `(k_f - k_r)*[EtOH][AcOH]`, which still
vanishes only when the reactants are gone: **the ODE reversible reaction runs to (numerically) full
conversion instead of stopping near Keq**. This contradicts README "reversible reactions reach a
partial equilibrium" and docs/05 §5.8 (esterification, Keq≈4), and disagrees with the legacy path
(`KineticSolver.conversionFraction` = 0.8 at Keq 4).

Repro: 46 g ethanol + 60 g acetic acid + 5 g conc. sulfuric at 80 °C (ODE esterification): all
ethanol/acetic acid are consumed; the self-test only asserts `ethyl_acetate > 70 g`
(`WorkflowSelfTest.java:95-98`), so it does not catch this.

Fix: when `reverse`, swap/remap `orders` the same way as `reactants`/`products` (or rebuild it from
the swapped reactant map when explicit orders are absent).

### 5. Documented `keq` is never read — the parser reads `equilibrium_constant`
`src/main/java/com/chemical/reaction/ReactionRegistry.java:216`

```java
k.has("equilibrium_constant") ? k.get("equilibrium_constant").getAsDouble() : 1.0,
```

`docs/05 §5.4` (line 74) documents the field as `reversible` / `keq`, and `docs/08 §8.2` (line 39)
explicitly instructs authors to write `"keq"`. There is no `keq` read anywhere in `src/main`; a pack
following the docs silently gets Keq = 1.0 (legacy conversion 0.5, ODE reverse = forward rate).
`grep '"keq"'` over the shipped reactions = 0 because the built-in data uses the undocumented name.

Repro: a data-pack reversible reaction with `"keq": 4` converts only 50 % (Keq default 1) instead of
80 %.

Fix: accept both keys (prefer `keq`, keep `equilibrium_constant` for compatibility) and update
docs/05/08 to the real name.

### 6. Legacy kinetics durations are 10x too long and disagree with the ODE path
`src/main/java/com/chemical/reaction/KineticSolver.java:15,49` vs
`src/main/java/com/chemical/blockentity/VesselBlockEntity.java:347`

```java
private static final int MAX_TICKS = 12000; // 10 minutes      // KineticSolver:15
int ticks = (int) Math.round(20.0 / rate);                    // KineticSolver:49
...
if (be.tickCounter % 10 == 0) be.runReactionTick(level);      // VesselBlockEntity:347
```

`20.0/rate` converts seconds to **game ticks** (the `// 10 minutes` comment only holds at
20 ticks/s; `MIN_TICKS = 10` is also 0.5 s at 20 tps), but `ReactionEngine` advances `progress` once
per `engine.tick()`, which the block entity only calls every **10** game ticks (0.5 s). A legacy
reaction therefore takes `10 × (20/rate)` game ticks: 10x the documented `k` implies, and 10x the
ODE path, which integrates real seconds (`OdeReactionAdapter.DT_SECONDS = 0.5` per 10 game ticks —
docs/02 §2.3 explicitly says "ODE 反应一次积分 0.5 s"). `docs/03 §3.6` says "1 tick = 0.05 s", which
is only true for game ticks.

Repro (in-game): a legacy kinetic reaction with `rate_constant_per_s: 1.0`, `Ea: 0` should complete
in 1 s but needs 20 engine ticks = 10 s. (The headless self-test calls `engine.tick()` in a loop, so
it measures engine ticks and cannot see this.)

Fix: use `2.0/rate` and `MAX_TICKS = 1200` for engine ticks (or tick the engine every game tick and
keep the constants). Then re-baseline `duration_ticks`-derived timings.

Confidence: medium-high (the two constants are provably inconsistent; whether the intended fix is in
the solver or in the tick cadence is a design decision).

### 7. ODE reactors double-count the block-tick thermal model (heater, ambient loss and cooling jacket)
`src/main/java/com/chemical/reaction/OdeReactionAdapter.java:137-143` vs
`VesselBlockEntity.java:486-499,517-521` and `CoolingJacketBlockEntity.java:85-107`

```java
input.setHeaterPowerW(Math.max(0, heaterPowerW));      // adapter:138, host = MachineSettings power
input.setHeatLossWPerK(HEAT_LOSS_W_PER_K);             // adapter:140  (1.5 W/K)
input.setCoolantFlowLPerS(coolantFlowLps);             // adapter:142
input.setHeatExchangerUAWPerK(EXCHANGER_UA_W_PER_K);   // adapter:143  (200 W/K)
```

During the same 10 game ticks the block entity already applies the same machine power and ambient
loss through `ThermalModel.step(container, target, machinePowerWatts(), 0.05)` every game tick
(= 0.5 s of heating/loss), and the adjacent cooling jacket block independently removes heat with
`UA_W_PER_K = 180` in `exchangeHeat()` every 2 ticks. The ODE step then adds another 0.5 s worth of
`P_heater` + 1.5 W/K loss + 200 W/K coolant on top. Net effect: ODE vessels with a powered mantle
receive ≈2x the heater energy, and jacket-cooled ODE vessels ≈(180+200) W/K instead of one of them.
Legacy reactions get exactly one of each, so the two solver paths do not share a thermal model.

Repro: same reactants/temperature with `solver:"ode"` vs legacy, with the mantle power slider > 0;
the ODE version heats about twice as fast as its own `dT/dt` panel value implies.

Fix: exclude ODE-active vessels from `updateTemperature()` (or pass 0 heater/UA to the kernel when the
block model already owns that term) so each energy path is applied exactly once.

### 8. `over_reaction_ticks` is parsed but never used — an over-reaction never ends
`src/main/java/com/chemical/reaction/ReactionRegistry.java:281` (parsed into
`TimeBehavior.overTicks`) and `Reaction.java:140-149` (documented "length of the over-reaction
window"); no read of `overTicks` exists. `ReactionEngine.isOverReaction`
(`ReactionEngine.java:1087-1093`) only tests `elapsed > optimalTicks` and stays true forever:

```java
return timing != null && timing.optimalTicks() > 0 && elapsed > timing.optimalTicks();
```

So after the optimal time every subsequent completion goes to `executeOver()` — the over window
length has no effect and the reaction can never "settle back" to normal. (No shipped reaction uses
`time_behavior`; only the synthetic self-test.)

Fix: use `elapsed > optimalTicks && elapsed <= optimalTicks + overTicks` (and define behaviour after
the window), or remove the field from docs/schema.

### 9. `over_reaction.selectivity_loss` is parsed but never applied
`ReactionRegistry.java:289` reads `selectivity_loss` into `OverReaction.selectivityLoss`; the only
consumer, `ReactionEngine.executeOver` (`ReactionEngine.java:1146-1163`), never reads it — it
applies `over.outputs()` and `over.sideProducts()` at scale 1.0 and extracts the inputs at
`conversion`. Consequences: (a) the documented selectivity loss does nothing; (b) outputs are
produced for a full batch while inputs are only consumed at `conversion` (for a reversible
over-reaction with `conversion < 1` this creates mass).

Fix: apply `-selectivityLoss` to the main product scale and scale the over outputs by `conversion`;
use the `Stoichiometry` extent for the input extraction.

### 10. The documented safety switches `enable_toxic_gas` / `enable_corrosion` are never read
`src/main/java/com/chemical/chemistry/SafetyRegistry.java:45-53` exposes
`enableToxicGas()`/`enableCorrosion()`; grep finds no caller. Gas leaks always damage players and
always roll poison regardless of the config:

```java
// ReactionEngine.GasEffects.leak, ReactionEngine.java:1319-1331
if (gas.hasFlag("toxic") || gas.hasFlag("corrosive"))
{
    ...
    player.hurt(level.damageSources().magic(), (float) Math.min(4.0, 1.0 + grams / 20));
    if (gas.hasFlag("toxic") && level.random.nextInt(3) == 0)
        player.addEffect(...POISON...);
}
```

`docs/05 §5.6` lists `safety/` as "压力上限、超压/暴沸/毒气/腐蚀开关" — two of the four switches are
dead. (There is no corrosion mechanic at all, so `enable_corrosion` can never have an effect.)

Repro: set `"enable_toxic_gas": false` in `config/chemical/safety.json`, leak chlorine next to a
player: still damaged/poisoned.

Fix: gate the damage/poison block on `SafetyRegistry.enableToxicGas()` (and decide what corrosion
means, or drop the switch from docs).

---

## P2

### 11. `requires_heat` is evaluated as "contents hotter than 60 °C", not "a heater is present"
`src/main/java/com/chemical/reaction/VesselReactionHost.java:81-85`

```java
@Override
public boolean isHeated()
{
    return vessel.getContainer().getTemperature() > 60;
}
```

Every shipped `requires_heat` reaction with `min_temperature == 50`
(`chemistry_extra: fuming_nitric_acid`, `organic: toluene_nitration`, `benzene_nitration`,
`round16: aspirin_synthesis`) can therefore **not start in its own documented 50-60 °C window** even
with a mantle set to 55 °C, while a vessel that merely got hot from a previous exotherm (or from
heat conduction) satisfies `requires_heat` with no heater attached.

Fix: return `hasHeatSource()`/machine `isHeating()` (plus lamp) instead of comparing temperature, and
keep the temperature gate to `min_temperature`.

### 12. Legacy energy balance uses "batches" where the field is kJ **per mol** — sodium/water releases half the documented heat
`src/main/java/com/chemical/chemistry/EnergyBalance.java:46-57`

```java
double molesOfReaction = Double.MAX_VALUE;
for (Reaction.Amount input : reaction.inputs())
{
    if (input.grams() <= 0) continue;
    molesOfReaction = Math.min(molesOfReaction, container.getMass(input.id()) / input.grams());
}
...
return -reaction.enthalpyKj() * 1000.0 * molesOfReaction / capacity;
```

`getMass()/input.grams()` is a **batch fraction**, not a mole extent (`Stoichiometry.batchExtentMol()`
is the correct extent and is used by the thermal-window branch at `ReactionEngine.java:238-243`; the
ODE path also uses J per mol). For the only shipped legacy reaction with enthalpy whose written batch
is not 1 mol, `round7.json:257-288` `sodium_water` (46 g Na + 36 g H2O = 2 mol extent,
`enthalpy_kj_per_mol = -368`), a full execution should release 736 kJ but the code applies 368 kJ
(half). The 8 ODE reactions all happen to be 1 mol batches, so they hide the bug.

Fix: `extent = Stoichiometry.of(reaction).batchExtentMol() * conversion` and multiply the enthalpy by
that (or rename the JSON field to `enthalpy_kj_per_batch` and make both paths agree).

### 13. Thermal-window reactions release enthalpy twice when an over-reaction fires
`ReactionEngine.java:236-247` (gradual per-engine-tick release:

```java
double perTick = -reaction.enthalpyKj() * 1000.0 * batch
        / reaction.durationTicks() / capacity;
container.setTemperature(next);
```

) plus `ReactionEngine.java:1154` in `executeOver`:

```java
double heatDelta = com.chemical.chemistry.EnergyBalance.temperatureDelta(container, reaction) * conversion;
```

`execute()` correctly suppresses the one-shot heat for thermal-window reactions (`heatDelta = 0` at
line 406), but `executeOver()` does not. Every elapsed tick already added `perTick`, then the over
execution adds the full batch enthalpy again (~`durationTicks/2` extra ticks worth of heat on top).
No shipped data combines `thermal_window` and `over_reaction`, so it is latent, but the combination
is exactly what the schema advertises.

Fix: use the same `thermalWindow != null ? 0 : ...` guard in `executeOver`.

### 14. Reaction products are silently deleted when the vessel/receiver is full, and the `Overflow` helper is production-dead
`ReactionEngine.java:777-827`, insertion at `:818`

```java
target.insert(output.id(), grams);   // return value (grams that did not fit) ignored
```

`insert()` returns the amount that did not fit; the engine drops it on the floor without a warning or
particle (the `reportOverflow` path is only used by `runDistillation`). For `route: "neighbor"` the
check at `:797` requires the *whole* `s.volumeOf(grams)` to be free before using the neighbour, so a
gas output (≈24.5 L/mol) never fits in any vessel (<10 L) and the product is re-inserted into the
source instead. `chemistry/Overflow.java` (`Overflow.amount`) implements exactly the missing
computation, and is only referenced from `ChemistrySelfTest` / `NetworkSelfTest`.

Repro: run any large-output reaction (e.g. `barium_sulfate_precipitation`, 350 g of product) in a
just-large-enough vessel: part of the product disappears silently.

Fix: capture the leftover, use `Overflow.amount`/`reportOverflow`, and for `neighbor` route check
`getFreeVolume() > 0` then let `insert()` clip (report the leftover).

### 15. Output purity is double-weighted (declared 0.90 product becomes 0.95)
`ReactionEngine.java:818-826`

```java
target.insert(output.id(), grams);
if (output.purity() < 0.999)
{
    double existing = target.getMass(output.id());          // read AFTER insert -> already includes grams
    double purity = (target.getPurity(output.id()) * existing + output.purity() * grams)
            / Math.max(1e-9, existing + grams);             // grams counted twice
    target.setPurity(output.id(), purity);
}
```

First insertion into an empty vessel: `insert` leaves purity at default 1.0, `existing == grams`, so
`purity = (1*grams + p*grams)/(2*grams) = (1+p)/2`. A `"purity": 0.9` output therefore enters at
0.95, and repeated insertions oscillate. Since `min_purity` gates downstream reactions, product
assays are systematically optimistic.

Fix: compute the weighted mean before inserting (`existing = getMass` first), and let the
container's own weighted `insert()` handle the mixing instead of doing it twice.

### 16. Water-displacement gas capture fails for a bottle that is genuinely full of water
`ReactionEngine.java:882-901`

```java
for (int guard = 0; guard < 64; guard++)
{
    if (remaining <= 1e-6 || container.getFreeVolume() <= 1e-6) break;   // <-- full water bottle
    double fits = Math.min(remaining, container.getFreeVolume() / gas.volumeOf(1.0));
    ...
    double water = container.getMass("water");
    if (!open || water <= 1e-6) break;
    double displaced = Math.min(water, (fits - leftover) * gas.volumeOf(1.0) / water.volumeOf(1.0));
    container.extract("water", displaced);
}
```

The head-space check runs *before* the water displacement, so a gas bottle filled to capacity with
water (the normal 排水法 setup, and what you get by pouring water into a 500 mL bottle) has
`freeVolume == 0` and captures nothing. The self-test only covers 300 mL of water in a 500 mL bottle
(`ChemistrySelfTest:1922-1929`), where 200 mL head-space exists.

Fix: when water is present and the vessel is open, allow the first insert as a virtual volume and
displace the equal water volume afterwards (or start with `available = freeVolume + waterVolume`).

### 17. Over-pressure venting removes the right number of moles but the wrong gas composition
`src/main/java/com/chemical/chemistry/Safety.java:49-58`

```java
double fraction = container.getMass(id) / totalGasGrams;
double grams = excessMoles * substance.get().molarMass() * fraction;
```

`grams = E * M_i * (m_i / Σm)` removes `E * m_i/Σm` **moles** of species i — i.e. the vent composition
follows mass fraction instead of mole fraction. Heavy gases are over-vented (a 44 g CO2 + 2 g H2 mix
loses ~96 % of the removed moles from CO2 instead of 50 %), which matters for gas collection and any
later separation. The total pressure target is still met, so this is a composition-only bug.

Fix: `moles_i = total_i / M_i`, `fraction = moles_i / Σmoles`, `grams = excessMoles * fraction * M_i`.

### 18. Distillation: unrecovered vapour is silently lost, and the azeotrope branch mislabels efficiency-scaled composition
`ReactionEngine.java:647-697`

```java
double got = container.extract(candidate, take);
double leftover = neighbor.insert(candidate, got * efficiency);   // got*(1-eff) vanishes
...
neighbor.setPurity(candidate, f);                                 // azeotrope fraction
double water = container.extract("water", waterTake);
if (water > 0) neighbor.insert("water", water);                   // not scaled by efficiency
```

With `condenser_efficiency < 1` (air/Liebig/Allihn/coil, README) the uncondensed fraction
`got*(1-eff)` is destroyed without a spill/loss report, while the co-distilled azeotrope water is
moved 1:1 — so the receiver composition deviates from the recorded `purity = f` (e.g. f=0.956,
eff=0.5 stores 91.6 % ethanol but reports 95.6 %). The same `setPurity` overwrite is non-weighted
when the receiver already contains the substance.

Fix: scale both components by efficiency and store the *actual* mass fraction; send the uncondensed
remainder back to the boiler or report it.

### 19. A pressure window that only has an upper bound is never evaluated
`ReactionEngine.java:930-935`

```java
if (cond.minPressureKpa() > 0)
{
    double pressure = ...PressureModel.pressureKpa(container);
    if (pressure < cond.minPressureKpa() || pressure > cond.maxPressureKpa()) continue;
}
```

For `"pressure_range_kpa": [0, 50]` the parser produces `min = 0`, so the whole check is skipped and
the reaction runs at any pressure (including 300 kPa); the documented max bound is dead. (pH uses
`minPh > 0 || maxPh < 14`, which does handle one-sided windows.) No shipped reaction sets
`pressure_range_kpa`, so this is latent for content authors.

Fix: only skip when the range is the full default (`min == 0 && max == MAX_VALUE`).

### 20. Passivation blocks every acid-consuming reaction while any passivated metal is in the vessel
`ReactionEngine.java:938-939`, `consumesAcid` at `:1045-1050`

```java
if (passivatingAcid != null && consumesAcid(r, passivatingAcid)) continue;
```

`passivatingAcid()` only knows "some rule's metal + acid + purity/temperature match"; the gate then
skips *any* reaction whose inputs contain that acid. Repro: at 20 °C, a beaker with an iron piece +
96 % sulfuric acid + sodium hydroxide — the iron/sulfuric passivation rule
(`passivation/metals.json:21-26`, `min_purity 0.92`, `max 25 °C`) is active, so
`neutralization_h2so4_naoh` is skipped even though the iron is not an input of that reaction and the
acid is still fully available. The rule should only block reactions that consume the *metal and* the
acid (e.g. `iron + sulfuric_acid`), not unrelated acid consumptions.

Fix: only skip reactions that consume that metal *and* the acid (`r.inputs()` contains both
`rule.metal()` and the acid), or expose the rule/metal pair from `PassivationRegistry`.

### 21. Loaded data is not numerically validated: negative/zero amounts create mass, extreme kinetics create Infinity
* `ReactionRegistry.parseAmounts` (`ReactionRegistry.java:333-355`) accepts any double for `grams`,
  `min_purity`, `max_purity`; `ReactionEngine.execute` extracts `grams*conversion` (a negative
  `input.grams` makes `extract` a no-op via `min(have, negative) <= 0`) and then inserts positive
  outputs -> mass creation. `DecompositionRegistry` (`:110-137`) defaults `amount` to 1.0 but accepts
  `"amount": 0`; `ReactionEngine.java:447-452` then computes `fraction = min(1, mass/0) = 1`,
  extracts 0 g and inserts `outputs` every engine tick -> unbounded matter creation.
* `SubstanceManager.parseSubstance` (`:264-281`) accepts `density: 0` / `molar_mass: 0` (no range
  check); `Substance.volumeOf` then returns ±Inf and `SimpleChemicalContainer.getTotalVolume()` /
  `insert()` / `PressureModel` degrade silently.
* `k0`, `Ea`, `orders` have no bounds check (see P0 #1).

`tools/audit_data.py` only checks parseability/ids/atom balance, not ranges.

Fix: validate at load (`grams > 0`, `amount > 0`, `0 <= purity <= 1`, `molar_mass > 0`,
`density > 0`, finite and sane `k0/Ea/orders`), log and drop bad entries.

### 22. Documented chemistry helpers are production-dead (precipitation rules, solvent acidity, formula resolver, overflow helper, extent API)
Grep over `src/main` (excluding `debug/` self-tests):

* `chemistry/SolubilityRules` is loaded (`ChemicalMod:48,75,159`) but `isInsoluble()`/`get()` are
  never called outside `ChemistrySelfTest:405,423` — "precipitation (solubility rules)" (README) is
  enforced only by hard-coded JSON reactions, the rules table has no effect.
* `chemistry/SolventSystem` is only used by `ChemistrySelfTest` — README "Solvent system: numeric pH
  in water, acidity levels in organic solvents" is test-only (the GUI calls `PhCalculator` directly).
* `chemistry/SubstanceResolver` has **zero** callers (the formula dispenser was removed in 1.32);
  `chemistry/Overflow.amount` has no production caller (see #14);
  `reaction/Stoichiometry.availableExtent` (`Stoichiometry.java:53-69`) has no caller at all.
* `chemistry/Indicators.Indicator.transitionPh` is parsed (`Indicators.java:120`) but
  `colourOf()` (`:51-66`) only uses the acid/base flags, so the data's `transition_ph` is ignored
  (an acid+base mix always shows the neutral colour, even with a large acid excess).

Fix: wire the rules/API into the engine where the docs promise them, or delete the dead classes and
the corresponding doc claims.

### 23. The whole "stage 6" reaction feature set has zero shipped content; docs/README advertise it as gameplay
`grep` over `src/main/resources/data/chemical/reactions/*.json`:

| documented field | occurrences in shipped data |
| --- | --- |
| `thermal_window`, `over_reaction`, `time_behavior`, `side_reactions`, `conversion_curve`, `excess_reactant_behavior`, `selectivity`, `side_products`, `steps`, `ph_range`, `pressure_range_kpa`, `catalyst_loss`, `route` | **0** |

So "Side reactions and selectivity", "multi-step (serial) reactions", "Reaction conditions: pH and
pressure windows", "concentration-dependent kinetics + catalyst deactivation" (README lines 12-16,
31-32) are unreachable in the shipped mod; only synthetic self-test reactions exercise them. Several
of those code paths are themselves broken (#3, #8, #9, #13, #19). Additionally docs/05 §5.8 says
"已迁移 8 条" but the data contains **9** `solver:"ode"` reactions (`urotropine_synthesis` in
`urotropine.json:39-47` is the extra one); the self-test only asserts the 8 old ids are ODE
(`ChemistrySelfTest:1113-1124`), so the discrepancy is not caught.

Fix: either add at least one shipped example per documented mechanism (and fix the code above), or
demote these claims in README/docs to "API ready, no built-in content".

### 24. Performance/maintenance: whole-registry copies and a rebuilt ODE network on every engine tick
* `ReactionRegistry.all()` returns `List.copyOf(PRIORITY)` (`ReactionRegistry.java:111-114`);
  `ReactionEngine.findMatching` iterates it (`:908`) on every rematch (every content change / 3 K /
  60 engine ticks) and `eligibleOdeReactions` iterates it (`:1172`) on **every** engine tick while an
  ODE reaction is active. That is a 122-element list allocation + scan per ODE reactor per 10 game
  ticks, and per vessel rematch.
* `OdeReactionAdapter.step` rebuilds `Species` list, two maps, `ReactionSpec`s, `ReactionNetwork`
  (dense `double[][] stoich/order` arrays), `ChemSolver` and `Rk4Solver` from scratch on every call
  (`OdeReactionAdapter.java:90-125`), then re-reads/re-writes the whole container through
  `extract`/`insert` for every species (`:171-183`, which also marks the container dirty and forces a
  rematch). The kernel itself is zero-allocation, but the adapter is not, so the documented
  "ODE 只对 solver:ode 反应运行 / 内核零分配" performance claim does not hold per vessel once a
  handful of ODE reactors are active.

Fix: cache the compiled network/solver keyed by the reaction-set + species-set signature, and expose
a read-only `ReactionRegistry` view (or iterate the backing list) instead of copying it.

---

## Verified OK (checked, no defect found)

* **No concurrent modification in the engine**: every loop that mutates the container iterates an
  `ArrayList` copy (`ReactionEngine:437,483,510,538,734`; `Safety:50`; `OdeReactionAdapter:81`), and
  registry iteration is over a copied list (`ReactionRegistry:111-114`). All remaining
  `getContents().keySet()` loops are read-only/terminal streams.
* **Tick order is consistent**: `updateTemperature` -> `conductHeat` (every 5) -> `updatePressureBoost`
  -> seal -> `doseTick` -> `engine.tick` (every 10) -> particles -> sync (every 20). No stored pressure
  or stale derived state; `Safety.vent` recomputes from live contents (only gas produced in the same
  engine tick is vented one engine tick later, which is within the 0.5 s integration window).
* **Single reaction at a time in legacy mode**, ODE conversion clamped to 0..1
  (`OdeReactionAdapter:218`), `progress/totalDuration` guarded against 0 (`ReactionEngine:129`).
* **All seven `OperationRegistry` operations are reachable**: the JSON `op` values are exactly
  `distill, filter, extract, refine, recrystallize, dissolve, cool_crystallize` and each has a
  `findMatching` gate and a registry entry (`OperationRegistry:16-25`).
* **Division-by-zero guards are present and effective** for: kinetic rate (`KineticSolver:44`
  `max(1e-9)`), concentration factor (`:58` `1e-9`, `:67` `1e-12`), energy balance capacity
  (`EnergyBalance:55`), pressure volume (`PressureModel:51`), azeotrope fraction 0/1
  (`ReactionEngine:661-667`), extraction free volume (`:747`), `Stoichiometry` molar mass
  (`Stoichiometry:35`), pH (`PhCalculator:73-86` all `max(...,1e-12)`), `insert/extract` clipping.
* **Kernel mass conservation**: stoichiometric matrix is built from mol coefficients
  (`ReactionNetwork:71-77`), `Rk4Solver` clamps negative amounts, and `sim` has zero Minecraft
  imports (grep `net.minecraft` in `com.chemical.sim` = 0).
* **Rejected-step path does not allocate** (`Rk4Solver` uses preallocated `n/trial/delta/k1..k4`;
  JUnit `AdaptiveStabilityTest.rejectionPathDoesNotAllocate` asserts 0 B).
* **ODE write-back preserves assay**: purity is read before extraction and re-applied after insert
  (`OdeReactionAdapter:174-182`); `SimpleChemicalContainer.deserializeNBT` purity loss is being
  fixed by another agent in the current working tree (out of this scope).
* **NaN-free paths verified**: heater/coolant/ambient terms are finite for finite input, injection is
  capped to the funnel reservoir (`OdeReactionAdapter:281-282`), `doseTick` is disabled while ODE is
  active (`VesselBlockEntity:127`) so the funnel is not injected twice, and `subtractInjected` uses
  exactly the integrated moles.
* **Data audit clean**: `python tools/audit_data.py` -> 182 substances / 122 reactions / 0 problems.
  All 9 ODE reactions have finite, sane parameters; max Ea in the shipped data is 80 kJ (so P0 #1 is
  data-pack-only today).
* **Legacy stoichiometry does not create mass for well-formed data**: `hasInput()` checks the full
  written amount with a 0.1 % tolerance (`ReactionEngine:458-465`) and `extract()` clips, so outputs
  are only over/under-applied within that tolerance (the larger mass sinks are listed in #14/#21).
* **`OperationRegistry.register` keeps the first registration** (`putIfAbsent`), so a data pack
  cannot silently replace built-in operations — matches docs/08 §8.4 intent.
* **FormulaParser handles ordinary formulas**: parentheses, hydrates (`·`/`*`/`.`), unknown element
  and unbalanced-parenthesis errors are thrown as `IllegalArgumentException` (caught by the loaders);
  only deep *balanced* nesting breaks the loader (P0 #2).
