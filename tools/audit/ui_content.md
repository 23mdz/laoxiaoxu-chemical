# Chemical — UI / content audit (read-only)

Auditor: `ui-audit`. Scope: `ChemicalMod`, `ChemicalRegistries`, `command/`, `content/`, `compat/`,
`client/{AttachmentModels,GlassGeometry,ClientRenderSelfTest,VesselBlockEntityRenderer,PumpBlockEntityRenderer}`,
`item/ConfigWandItem`, all of `assets/chemical/**` and `data/chemical/**`, `META-INF/**`, `pack.mcmeta`,
`build.gradle`, `gradle.properties`, plus `art/*.py` for asset provenance.

## Snapshot (important)

* Primary findings are pinned to **git HEAD `b6a97a0` ("1.32.3 rebuild after final headless verification")**,
  which is also what `build/libs/chemical-1.32.3.jar` was built from.
* **The working tree was being modified concurrently while this audit ran** (`git status` shows 17 modified
  files + `block/BlockDrops.java`, `block/DecorativeApparatusBlock.java`). Findings whose working-tree
  copy is already patched carry **`[WT fixed]`** or **`[WT partial]`**; a regression that exists only in
  the working tree is marked **`[WT only]`**.
* Method: scripted cross-reference code→asset and asset→code (68 blockstates, 102 item models, 324 block
  models, 12 block + 99 item textures, 499 lang keys × 2), `python tools/audit_data.py`
  (`182 substances / 122 reactions / 0 problems / 0 warnings`), `python tools/jar_audit.py`
  (`911 entries / 99 apparatus / 0 problems`), plus a direct zip listing of `chemical-1.32.3.jar`.

Severity key — P0 load/startup failure; P1 feature exists but cannot be reached/benefited; P2 wrong or
missing detail (naming, docs, partial data).

---

## P0

### P0-1. `[WT only]` UTF-8 BOM was written into `assets/chemical/lang/en_us.json` — Minecraft rejects the file, so every English string is lost

`src/main/resources/assets/chemical/lang/en_us.json:1` (working tree bytes 0-5):
```
EF BB BF 7B 0D 0A     <- UTF-8 BOM + "{\r\n"
```
HEAD bytes 0-5 are `7B 0D 0A` (`{\r\n`, no BOM); `zh_cn.json` in the same working tree also has **no**
BOM, so the two lang files diverged.

**Why it breaks**: 1.20.1 `LanguageManager.loadFrom` parses each lang file with
`GsonHelper.parse(reader)`; Gson's `JsonReader` does not skip a BOM, so it throws
`JsonParseException`/`MalformedJsonException` on line 1 column 1. The exception is caught and only
logged (`Couldn't read strings from …`), so there is no crash — but **all 499 English keys stop
resolving** and every tooltip, GUI label and chat message falls back to raw keys. This is a load-time
failure of a required asset, hence P0.

**Repro**: write the current working-tree file into a jar, start the client, hover any glassware item
(`chemical.tooltip.capacity` instead of `Capacity: …`), or check the log for
`Couldn't read strings from chemical:lang/en_us.json`.

**Fix**: re-save `en_us.json` as UTF-8 without BOM (strip the 3 bytes; keep the JSON identical to HEAD
plus the intended `chemical.msg.pump_full` edit) before the next build.

*Baseline HEAD has no P0-class defect* — see "Verified OK" for the negative checks (models/blockstates,
recipes/advancements, packet ids, `getUpdatePacket`, `mods.toml`/`pack.mcmeta` expansion, JSON parse of every
file under `assets/` and `data/`).

---

## P1 — unreachable features / broken UI

### P1-1. `[WT fixed]` No in-game way to obtain a chemical: the documented `/chemistry give` only gives *apparatus*, and the formula dispenser was removed

`src/main/java/com/chemical/command/ChemicalCommands.java:41-45` (HEAD):
```java
.then(Commands.literal("give")
        .then(Commands.literal("apparatus")
                .then(Commands.argument("id", StringArgumentType.word())
                        .executes(ctx -> giveApparatus(ctx.getSource(), ...)))))
```
`README.md:58`: `1. Use /chemistry give or the apparatus items to obtain reagents bottle (purity buttons 98 / 68 / 36 / 95 %).`
`docs/09-changelog-and-roadmap.md:29`: `1.32.0 | 删除分子式生成器（方块/物品/菜单/界面/网络包/资源）；泵改为只装水…`

**Why**: after 1.32.0 the only substance source in the world is the pump absorbing water from a water
block. `ContainerItemBehavior.makeStack` creates an *empty* container (`ContainerItemBehavior.java:219,231`
writes only `capacity`/`temperature`/`sealed`), `GlasswareItem`/`VesselItem` have no `use()` that fills
them, no recipe/NBT result contains a substance, and `chemistry/SubstanceResolver` has **no callers at
all** (`SubstanceResolver.java:13`). A player can therefore never load ethanol, acid or any other of the
182 substances, which makes all 122 reactions unreachable — including the headline experiments in
`docs/06`.

**Repro**: enter a creative world, `/chemistry give` → `Unknown command`; `/chemical give apparatus reagent_bottle`
→ empty bottle that nothing can fill.

**Fix**: ship a substance-giving path (the working tree's `/chemical give substance <id> [grams] [purity]`
is exactly that) and delete/redirect the stale `/chemistry give` docs.

### P1-2. `[WT fixed]` The command tree is registered as `/chemical`, while README, every doc page and two lang strings tell players to type `/chemistry`

`src/main/java/com/chemical/command/ChemicalCommands.java:28` (HEAD):
```java
dispatcher.register(Commands.literal("chemical")
```
Documented as `/chemistry` in 24 places, e.g. `README.md:17,22,23,26,35,58`,
`docs/02-architecture.md:40,62,63,64`, `docs/05-content-schema.md:114`, `docs/06-gameplay-and-instruments.md:86-91`,
`docs/08-extending.md:11,52,90,113`, and in-game `en_us.json:471` / `zh_cn.json:471`
(`"chemical.reactor.missing_content": "WARNING: content deleted (use /chemistry vessel clear)"`).

**Why**: every documented command (`give`, `inspect`, `reload`, `dump`, `audit content`, `vessel export|clear`,
`debug reactor|network`) is unreachable under the documented name — brigadier replies `Unknown command`,
which a player reads as "the feature does not exist". The in-game warning points at a command that does
not exist either.

**Fix**: register `/chemistry` as an alias (working tree does `.redirect(...)`) or change all docs/lang to `/chemical`.

### P1-3. No `chemical.reaction.*` translation exists, so the reactor GUI always prints a raw key as the running reaction's name

`src/main/java/com/chemical/client/ReactorScreen.java:135` (HEAD):
```java
graphics.drawString(font, Component.translatable("chemical.reaction." + reactionId), …);
```
`assets/chemical/lang/en_us.json`: **0** keys start with `chemical.reaction.`; data holds **122** reactions
(`data/chemical/reactions/*.json`). `zh_cn.json` is equally empty.

**Why**: the mod has no fallback here (unlike the contents list, which checks `Substance` emptiness), so the
panel shows e.g. `chemical.reaction.esterification` as the green headline instead of a name. It is the
main "what is happening" line of the only chemistry GUI, so it is raw-key garbage in every language.

**Repro**: run any reaction (or `/chemical dump reaction esterification` to confirm the id), open the
reactor panel with an empty hand → green line reads `chemical.reaction.esterification`.

**Fix**: add `chemical.reaction.<id>` for all 122 ids to both lang files (or fall back to
`Reaction.id()`/`name_en` when `I18n.exists` is false).

### P1-4. Four substances have no translation — including the product and all inputs of the documented urotropine experiment

`src/main/java/com/chemical/util/ContainerItemBehavior.java:297` and `client/ReactorScreen.java:191`:
```java
Component.translatable("chemical.substance." + s.id())
```
Missing in **both** `en_us.json` and `zh_cn.json` (182 substances in data, 178 `chemical.substance.*` keys):
```
chemical.substance.ammonium_hydroxide   (氨水)
chemical.substance.paraformaldehyde     (多聚甲醛)
chemical.substance.urotropine           (乌洛托品)
chemical.substance.hexamine_oligomer    (乌洛托品低聚物)
```
**Why**: these are exactly the reagents/product/side-product of `docs/06-gameplay-and-instruments.md:29-40`
(§6.3 控温实验：乌洛托品) and of the ODE showcase reaction `urotropine_synthesis`, so the one experiment
the docs walk through displays raw keys for its product and two of its three inputs.

**Repro**: `/chemical give substance ammonium_hydroxide` (WT) or pour it in; hover the bottle / open the
reactor panel → `chemical.substance.ammonium_hydroxide`.

**Fix**: add the four `chemical.substance.*` entries to `en_us.json` and `zh_cn.json`.

### P1-5. `[WT fixed]` The mod ships no loot tables at all: breaking any of the 68 blocks destroys it

No `data/chemical/loot_tables/**` file exists in HEAD (`git ls-tree -r HEAD` has no loot entry) nor in
`build/libs/chemical-1.32.3.jar` (zip has no `loot` entries). The working tree only has an empty
`data/chemical/loot_tables/blocks/` directory (empty dirs are not shipped).

**Why**: Forge resolves a block's drops from `chemical:blocks/<id>`; with no table the list is empty, so a
placed vessel / pipe / pump / jacket / compressor / mantle / stirrer is silently lost when broken. The only
vessel that survives is a creative middle-click (`getCloneItemStack`). Crafted items *are* obtainable
(14 recipes), which makes the loss worse: a survival player who crafts a beaker and places it can never get
it back. `README.md` never says survival is unsupported.

**Repro**: survival world → craft a `chemical:beaker` (glass ×4) → place → punch it → nothing drops.

**Fix**: provide loot tables (or the working tree's `BlockDrops.self` override on every block class) so each
block returns its own item; keep `VesselBlock.onRemove`’s attachment drop.

### P1-6. `[WT partial]` Only `reload` is op-gated; `/chemical give`, `debug`, `dump`, `vessel clear` and `audit` are runnable by any player

`src/main/java/com/chemical/command/ChemicalCommands.java:41` vs `:52` (HEAD):
```java
.then(Commands.literal("give")                                   // no .requires(...)
.then(Commands.literal("reload").requires(src -> src.hasPermission(2))
```
**Why**: on a server any non-op can spawn arbitrary apparatus items (`give apparatus`), dump internal vessel
state, read every reaction/substance definition (`dump`), and wipe "missing content" from a vessel they are
looking at (`vessel clear`). `give` is an unmistakable cheat surface and the only subcommand that is gated
is the *least* exploitable one. The working tree adds `requires(hasPermission(2))` on `give` only —
`debug`, `dump`, `audit`, `vessel` remain open.

**Repro**: as a non-op on a server, `/chemical give apparatus round_flask` → item is added.

**Fix**: require permission level 2 on the whole `/chemical` tree (or at least `give`, `debug`, `vessel`,
`audit`, `dump`).

### P1-7. Five keys referenced from GUI/chat do not exist: JEI category titles, the indicator pH readout and the compressor on/off message show raw keys

Missing in `en_us.json` **and** `zh_cn.json` (verified absent in HEAD and in the working tree):
```
chemical.jei.substances     -> compat/jei/ChemicalJeiPlugin.java:122
chemical.jei.reactions      -> compat/jei/ChemicalJeiPlugin.java:185
chemical.msg.ph             -> interaction/VesselInteractions.java:155
chemical.msg.compressor_on  -> block/CompressorBlock.java:65
chemical.msg.compressor_off -> block/CompressorBlock.java:65
```
**Why**: `ChemicalJeiPlugin` declares two recipe categories whose `getTitle()` is a translatable with no
translation, so the JEI sidebar shows `chemical.jei.substances`/`chemical.jei.reactions` as category names
(the substance/reaction info pages the README advertises are therefore unreadable as categories). With an
indicator (litmus/phenolphthalein/methyl orange) in hand, the pH line always reads
`chemical.msg.ph 4.52`; right-clicking the compressor prints `chemical.msg.compressor_on`.

**Repro**: install JEI → open the JEI recipe list → category names are raw keys. Or right-click a compressor
while holding nothing.

**Fix**: add the five keys to both lang files.

---

## P2 — inconsistent / dead / wrong detail

### P2-1. `data/chemical/activity/series.json` is shipped but never loaded — the metal activity series is not data-driven

`src/main/resources/data/chemical/activity/series.json:1-3` (14 metals); no Java class reads `activity`
(a repo-wide grep for `activity|Activity` only hits unrelated identifiers, and every registry loader
hard-codes a different directory via `findResource("data","chemical", …)`).

**Why**: a data pack author (or the docs' "everything is data driven") will edit a file that has no effect;
adding a metal to the series never changes displacement behaviour.

**Fix**: either load it from a registry (e.g. `ActivitySeries`) or delete the file and the undocumented
`activity/` folder.

### P2-2. Data-pack file names documented for solubility/decomposition do not match the directories the loaders scan

`docs/05-content-schema.md:14` lists `solubility/ solubility_rules/ … decomposition/` and `:102,:104`
document `solubility_rules/` and `decomposition/`; the code reads:
* `chemistry/DecompositionRegistry.java:75-77` → `findResource("data","chemical","rules")`
* `chemistry/SolubilityRules.java:62-64` → `findResource("data","chemical","rules")`
* actual files: `data/chemical/rules/decomposition.json`, `data/chemical/rules/solubility_rules.json`.

**Why**: following the docs and adding `data/chemical/decomposition/mine.json` (or a mod jar with that
path) is silently ignored — the documented extension point does not exist.

**Fix**: correct docs 05 §5.1/§5.6/§8.5 to `rules/` (or accept both paths in the loaders).

### P2-3. World `datapacks/` are never scanned, although docs claim data packs can replace the built-in content

`docs/05-content-schema.md:19`: `默认内容也是内容包：… 也可被数据包替换。`; `docs/08-extending.md:43`:
`在 assets/chemical/apparatus/builtin.json（或数据包同名文件）添加`.

The loaders only read the mod's own jar and the config dir:
`content/ContentPackLoader.java:43-55` iterates `ModList.get().getMods()` /
`IModFile.findResource("data","chemical")` and then `config/chemical/content_pack.json`; every registry does
the same (`chemistry/SubstanceManager.java:207`, `AzeotropeRegistry.java:60`, …) plus `config/chemical/<table>/`
(`:228` etc.).

**Why**: dropping a JSON into `saves/<world>/datapacks/` (the normal datapack workflow the docs invoke) does
nothing; only editing the mod jar or `config/chemical/**` works. Content packs from *other mods'* jars do work.

**Fix**: document `config/chemical/**` as the user path and reword "数据包" to "mod jar / config", or add a
`SimpleJsonResourceReloadListener` path.

### P2-4. Port-standard leak detection can never trigger with the shipped data: no apparatus declares `port_type`, and GROUND_JOINT ↔ THERMOMETER mates

`apparatus/PortType.java:24-27`:
```java
public static PortType defaultFor(String shape) {
    return "thermometer".equals(shape) ? THERMOMETER : GROUND_JOINT;
}
```
`apparatus/ApparatusRegistry.java:188-189` (default when the key is absent) and **zero** occurrences of
`port_type` in any resource file (`assets/chemical/apparatus/builtin.json` has no such key for any of the 99
entries). `PortType.canMate` returns true for `GROUND_JOINT`↔`GROUND_JOINT` and `GROUND_JOINT`↔`THERMOMETER`;
`FLANGE`/`TUBE` appear on no item.

**Why**: `reactor.warn_leak` (`client/ReactorScreen.java:226-227`) and the README's "Port standards … with
leak diagnostics" are dead content — `SealState.LEAK` is unreachable because only `NONE` cannot mate and no
definition produces `NONE`. FLANGE/TUBE are documented port standards that no data can reach either.

**Repro**: mount any attachment on any vessel → never a leak warning.

**Fix**: give at least one attachment/vessel a non-default `port_type` (e.g. FLANGE pump ports) or drop the
leak-warning feature and the README claim.

### P2-5. `chemical:cooling_jacket` and the generic `chemical:apparatus` block are rendered with the opaque solid layer although their models use the transparent glass texture

`src/main/java/com/chemical/ChemicalMod.java:191-193` (HEAD):
```java
for (var block : ChemicalRegistries.VESSEL_BLOCKS.values())
    net.minecraft.client.renderer.ItemBlockRenderTypes.setRenderLayer(block.get(), RenderType.cutout());
```
`assets/chemical/models/block/cooling_jacket.json` → `"glass": "chemical:block/glass"`;
`apparatus_s1..s5.json` → `"glass": "chemical:block/glass"` (PNG has alpha 210).
`VESSEL_BLOCKS` contains only the 59 apparatus vessels; `cooling_jacket` and `GENERIC_APPARATUS_BLOCK` are
not in it.

**Why**: on `solid` the glass texels render as an opaque block — the cooling jacket and every runtime-defined
(datapack) apparatus look like solid grey-blue cubes instead of glassware, contradicting the code comment
"transparent thin-glass silhouettes".

**Repro**: place a cooling jacket (creative tab) → it is opaque; compare with a beaker.

**Fix**: also register cutout for `COOLING_JACKET_BLOCK` and `GENERIC_APPARATUS_BLOCK` (and any future
glass-using block) in `clientSetup`.

### P2-6. Advancements do not test the actions they describe; `soap_making` and `first_reaction` share identical criteria and always unlock together

`data/chemical/advancements/soap_making.json:18-27` and `first_reaction.json:17-26`:
```json
"criteria": { "has": { "trigger": "minecraft:inventory_changed",
                       "conditions": { "items": [{ "items": ["chemical:beaker"] }] } } }
```
All 8 non-root advancements use `inventory_changed` on a glassware item, e.g. `distillation` on
`chemical:distillation_flask`, `fuming_nitric` on `chemical:round_flask`, `salicylic_acid` on
`chemical:erlenmeyer`.

**Why**: "First Reaction" is awarded for *owning a beaker* (craftable from 4 glass before any chemistry),
"Distillation"/"Fractional Distillation" for owning a flask/column, "Soap Making" for the same beaker as
"First Reaction" (so both toasts fire on the same inventory change). No advancement can be earned by
actually reacting, distilling or making soap — the reward loses its meaning.

**Fix**: trigger on the real events (custom `criteria`/`player_tick` checking vessel contents, or
impossible-trigger + manual `PlayerAdvancements.award` when a reaction produces the product).

### P2-7. Reactor panel prints raw substance ids for ODE vessels while the legacy branch prints localized names

`src/main/java/com/chemical/client/ReactorScreen.java:173-182`:
```java
if (!vessel.getSimEntryIds().isEmpty()) {
    … graphics.drawString(font, Component.literal(vessel.getSimEntryIds().get(i))
            .append(String.format("  %.3f mol", …)), …);
```
vs the fallback branch at `:185-199` which uses `Component.translatable("chemical.substance." + …)`.

**Why**: for the 8 ODE reactions (the ones the docs showcase) the contents list shows `ethyl_acetate  0.412 mol`
instead of the translated name; for the same vessel after the snapshot empties it shows the translation.
`chemical.substance.*` keys already exist for 178/182 substances, so this is pure inconsistency.

**Fix**: localize snapshot ids the same way (`Component.translatable("chemical.substance." + id)` with the
same `hasFlag("placeholder")` guard).

### P2-8. `compat/CreateCompat` reads a mapping but nothing in the mod ever consumes it

`src/main/java/com/chemical/compat/CreateCompat.java:75-84` (`stirringRpm`, `pumpMlPerTick`); the only
callers in the whole source are `ChemicalMod.java:69` (`init()`) and the headless self-test
(`debug/ChemistrySelfTest.java:1397-1403`). `PumpBlockEntity` and `MachineSettingsBlockEntity` never call
them.

**Why**: `docs/08-extending.md:95` presents Create as "condition mapping (config/chemical/compat/create.json)";
a Create player who writes that config gets no effect at all — stirring RPM and pump flow stay user-set.
`docs/09:47` admits "未读真实转速", but the mapping code path that exists is entirely unused.

**Fix**: either wire the values into pump flow / stirrer speed (guarded by `present()`), or delete the
mapping file support and label the compat layer as "presence only".

### P2-9. Four recipes produce stacks larger than their item's max stack size

`data/chemical/recipes/test_tube.json:14` `"count": 2`, `glass_stopper.json:10` `"count": 2`,
`reagent_bottle.json:15` `"count": 2`, `litmus_paper.json:16` `"count": 3`; the produced items are
`VesselItem`/`GlasswareItem` constructed with `new Item.Properties().stacksTo(1)`
(`item/VesselItem.java:28`, `item/GlasswareItem.java:27`).

**Why**: the crafting result slot hands the player an over-stacked stack (`count 2/3` of a max-stack-1 item);
that stack then sits in one inventory slot in violation of the item's own limit, so anything that enforces
`getMaxStackSize()` (automation, container insert logic, `/give`) disagrees with it.

**Fix**: set `count: 1` (or give the items `stacksTo(16)` if stacks of tubes are intended) and balance the
recipes accordingly.

### P2-10. `chemical.reactor.funnel` has one placeholder but the GUI passes two values — the dose readout is silently dropped

`assets/chemical/lang/en_us.json:480`: `"chemical.reactor.funnel": "Funnel %s mL"`;
`client/ReactorScreen.java:206-208`:
```java
graphics.drawString(font, Component.translatable("chemical.reactor.funnel",
        String.format("%.0f", vessel.getSimFunnelMl()),
        String.format("%.1f", vessel.getSimFunnelDose())), …);
```
**Why**: `String.format` ignores the extra argument, so the panel shows only the remaining volume, never the
0–10 mL/tick dose — although `docs/06-gameplay-and-instruments.md:25` (§6.2) promises both the dose slider and
the remainder. (The slider's own label does show the dose, so this is a text/data loss rather than a crash.)

**Fix**: `"Funnel %s mL (dose %s mL/tick)"` in both lang files.

### P2-11. Orphan lang keys and a hard-coded port label

Referenced nowhere in Java (lower severity — dead translations left from the removed formula dispenser):
```
chemical.msg.gave_substance   en_us.json:108
chemical.msg.bad_formula      en_us.json:107
chemical.msg.creative_only    en_us.json:106
chemical.msg.gave_purity      en_us.json:352
chemical.msg.guessed_substance en_us.json:353
chemical.msg.measure          en_us.json:114
chemical.msg.ports            en_us.json:181
```
Additionally, `chemical.status.interfaces` is a *hard-coded claim* rather than live data:
`en_us.json:487` `"Ports: TUBE x6"` used at `client/StatusScreen.java:111` for the cooling jacket, whose
`PortRegistry` entry is the default `GROUND_JOINT` and which is not an apparatus at all.
Also 33 `block.chemical.<id>` keys exist for the 33 non-placeable glassware items (e.g.
`block.chemical.air_condenser`), where only an `item.chemical.*` key is ever looked up.

**Fix**: delete the seven `chemical.msg.*` keys (or restore the feature), localize `chemical.status.interfaces`
with real port data, and drop the 33 stray `block.chemical.*` keys.

### P2-12. Three different apparatus counts in shipped metadata

`gradle.properties:66` (mods.toml description) `97 pieces of data-driven apparatus`;
`README.md:5` `~98 pieces`; `docs/05-content-schema.md:15` `器材定义（99 件）`;
`assets/chemical/apparatus/builtin.json` actually contains **99** entries (60 placeable, 33 handheld, 6 machines/pipes).

**Why**: the number in the Mods list / README is wrong for the shipped data and is the first thing a user
reads.

**Fix**: use 99 (or a computed count) in `mod_description` and the README.

---

## Already fixed / in progress in the concurrent working tree (uncommitted, not verified by build)

| finding | working-tree evidence |
| --- | --- |
| P1-1 no reagent source | `ChemicalCommands.java` adds `give substance <id> [grams] [purity]` + `giveSubstance(...)` calling `container.insert`/`setPurity` |
| P1-2 `/chemistry` missing | `register(...)` now also does `dispatcher.register(Commands.literal("chemistry").redirect(...))` |
| P1-5 no loot tables | new `block/BlockDrops.self(state)` + `getDrops` overrides on `VesselBlock`, `PipeBlock`, `PumpBlock`, `CompressorBlock`, `CoolingJacketBlock`, `HeatingMantleBlock`, `MagneticStirrerBlock`, `DecorativeApparatusBlock` |
| P1-6 permission | `give` now has `.requires(src -> src.hasPermission(2))`; `debug`/`dump`/`audit`/`vessel` still ungated |
| — (new regression) | `en_us.json` BOM — see P0-1 |

---

## Verified OK

Cross-reference (scripted, both directions, HEAD):
* 68 registered blocks ↔ 68 blockstates; 102 registered items ↔ 102 item models; **0** orphan blockstates,
  **0** orphan item models, **0** missing block models, **0** missing model parents, **0** missing textures
  (12 block + 99 item PNGs); every `parent`/texture ref resolves; blockstate variant keys match the code
  properties (`size` 1..5 for `VesselBlock`/`GenericApparatusBlock`, `facing`+`extract` for `PumpBlock`,
  six bools for `PipeBlock`, empty definition for mantle/stirrer/compressor/jacket/balance).
* Jar (`chemical-1.32.3.jar`, 911 entries) contains `META-INF/mods.toml` and `pack.mcmeta` with all
  `${…}` placeholders expanded (`version="1.32.3"`, `pack_format: 15`), `logo.png`, both lang files;
  `tools/jar_audit.py` reports `problems=0 warnings=0`.
* All JSON in `assets/` + `data/` parses (0 failures); `tools/audit_data.py` reports
  `182 substances / 122 reactions / 0 problems / 0 warnings`.
* Recipes: all 14 results and ingredients resolve to registered ids; no `chemical:` item tag references.
* Advancements: all 9 parents exist, all icons are registered items, all criteria triggers are valid.
* Reactions: all 122 `vessel_flags` values exist on at least one apparatus; all 7 `op` values
  (`filter/extract/distill/recrystallize/dissolve/cool_crystallize/refine`) are registered in
  `OperationRegistry`; all referenced substances exist; apparatus `behaviors` are empty everywhere so the
  behaviour check cannot fail, and node behaviours still work through `idsFromFlags`.
* Lang: `en_us` and `zh_cn` have identical key sets (499 each at HEAD); `item.chemical.*` complete
  (102/102), `block.chemical.*` covers all 68 blocks, `chemical.state.*`, `chemical.indicator.*` (9),
  `chemical.machine.*`, `chemical.reactor.*`, `chemical.status.*` all present; the 4 substance keys and
  the 5 keys in P1-7 are the only missing ones and the 7 keys in P2-11 the only unused ones I found.
* Client wiring: 3 `MenuType`s (`machine_settings`, `reactor`, `status`) all have `MenuScreens` registrations
  and each is opened from a block entity/machine (`VesselBlockEntity.configure`, `PumpBlockEntity.configure`,
  `CoolingJacketBlockEntity.configure`, `MachineSettingsBlockEntity.configure`,
  `HeatingMantleBlock`/`MagneticStirrerBlock.use`, `VesselInteractions.openStatus`); packet ids 1,2,3 are
  unique in `ChemicalNetwork.init`; the five stateful BE types (vessel, pump, machine settings, jacket,
  compressor) implement both `getUpdateTag` and `getUpdatePacket` (`PipeBlockEntity` has neither by design —
  pipe topology is transient and never synced, docs 02 §2.5);
  every one of the 28 ATTACH apparatus has a modelled shape in `AttachmentShape`/`AttachmentModels` and no
  shape falls back unexpectedly; `GlassGeometry` samples an opaque white `fill.png` at uv(0,0) and its
  frustum basis is well-defined for axis-aligned tubes (no NaN/zero-length divisions);
  `ClientRenderSelfTest` is env-gated (`CHEMICAL_SELFTEST`) and only logs `[CLIENT-PASS/FAIL]`.
* Optional deps: JEI is `compileOnly` from `libs/jei-1.20.1-forge-15.20.0.129.jar` (present), the plugin is
  discovered only through `@JeiPlugin` (no hard class reference from the base mod), and `CreateCompat.init`
  is guarded by `ModList.get().isLoaded("create")`.
* No custom sounds are registered or referenced, so the missing `sounds.json` is not a defect (all playback
  uses vanilla `SoundEvents`). Creative tab emits every one of the 99 apparatus items (plus capacity
  variants), `cooling_jacket` and `config_wand`; the runtime `chemical:apparatus` item is intentionally
  reachable only through `give apparatus` for datapack ids.
* Safety default `pressure_limit_kpa = 300` matches `docs/06` §6.9; `REACTOR/MIXES/ELECTROLYSES/…` flags
  used by reactions exist on the right apparatus.
