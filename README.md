# Chemical

A Create-style chemistry and laboratory-glassware mod for Minecraft 1.20.1 (Forge 47.4.28).

- ~98 pieces of data-driven laboratory apparatus (test tubes, flasks, burettes, condensers, funnels, balances, electrolysis cell, ...); every container is placeable
- 178 chemistry-aware substances (solid / liquid / gas, density, molar mass, melting/boiling points, hazards)
- 125 realistic reactions/operations gated by assay (purity), temperature and vessel flags: esterification, transesterification, Claisen condensation, peptide bonds, soap making, oxidation, fermentation, halogenation, elimination/hydrolysis, nitration, sulfonation, Friedel-Crafts alkylation/acylation, reductions, Kolbe-Schmitt, iodometry, polymerisation, precipitation (solubility rules), metal displacement, electrolysis and refining, thermal decomposition, gas generation, combustion, precipitations, aqua regia, contact-process sulfuric acid, lime chemistry, distillation, staged distillation, reflux, fractional distillation, filtration, extraction, dissolution and cooling crystallisation
- Settable bench machines: heating mantle temperature (20-400 C) and magnetic hotplate temperature + stirring speed (0-1200 RPM) via a settings screen
- Reaction kinetics: optional rate constant / activation energy / catalyst / stir factors drive duration; reversible reactions reach a partial equilibrium
- P1 final: funnel source terms, adaptive RK4 (rejection/retry, zero allocation), instrument dashboards (power/dose/status), 8 sample reactions migrated to ODE
- Pure ODE simulation kernel (`com.chemical.sim`): dense stoichiometric matrix, RK4 with sub-steps, zero-allocation hot path (1.27 us/step), JUnit dynamics tests
- Generic N-ary reaction engine: extent/limiting reagent, thermal window, over/side reactions, persistent serial state, thermal model, cooling jacket, config wand
- Pump flow driven by RPM, condenser cooling, bounded snapshot sync; optional JEI information categories and a Create compat skeleton
- Multi-step (serial) reactions with step-by-step advance and reaction-graph queries
- Solvent system: numeric pH in water, acidity levels in organic solvents
- Concentration-dependent kinetics (`orders`), catalyst deactivation (`catalyst_loss`) and heat conduction between adjacent vessels
- Content packs: `content_pack.json` schema version, datapack+config manifest merge, startup reference check, `/chemistry vessel export|clear` for deleted content
- Pluggable node behaviors and reaction operations: data packs reference registered behaviors, third-party mods add operations without touching the engine
- Pipe block entities with fluid buffers: liquid/gas really moves along the player's pipe layout
- Distillation can deposit into pipes and be delivered to a receiver through the network
- Fluid transport primitives: mass-conserving liquid/gas levelling for the apparatus network
- Runtime apparatus: placeable apparatus defined by JSON at runtime use one generic block/item (id in NBT), `/chemistry reload` refreshes definitions, deleted ones degrade to a placeholder
- Apparatus networks: vessels/pipes/pumps form discoverable networks (`/chemistry debug network`), idle networks sleep
- Port standards (ground joint/flange/tube/thermometer) with leak diagnostics
- Continuous network distillation/filtration/separation into a receiver
- Deletable content: `content_pack.json` disable/remove + `/chemistry audit content`
- Gas compressor: pressurises the sealed vessel above (+200 kPa), persisted and vented correctly
- Receiver overflow: a full collection flask spills with a warning instead of silently losing material
- Condenser efficiency: air < Liebig/Allihn < coil condenser scales distillate recovery
- Visible reaction state: bubbling / reflux drips / precipitate crystals as particles
- Reaction conditions: pH and pressure windows gate whether a reaction can run
- Side reactions and selectivity: reactions declare a selectivity and side products, engine splits the yield
- Differentiated glassware: cylindrical/pear/pressure-equalising funnels and a thermometer-port distillation head
- Performance budget self-test: 20 active reactors stay under ~20 us/tick/reactor (budget 2 ms)
- `/chemistry` debug commands: dump substance/reaction, debug reactor, reload data tables
- Reactor status GUI (right-click empty hand): substances, temperature, pressure, pH, progress, warnings
- Burette titration with a numeric pH endpoint
- Sealed-vessel pressure (ideal gas) with configurable overpressure venting and superheating "bumping"
- Energy balance: reaction enthalpy x heat capacity drives temperature (real enthalpies for combustion/neutralisation), not a fixed step
- Every stoichiometric reaction conserves its elements - enforced by the data audit
- Thermal decomposition table: substances held above their stability temperature break down (nitric acid, urea, oxalic acid, ...)
- Engine cost: ~17 us per tick idle, ~9 us per tick with the full reaction scan (measured in the self-test)
- Assay follows composition: pouring water into concentrated acid really dilutes it (and ends metal passivation)
- Passivation: aluminium/iron do not react with cold concentrated nitric or sulfuric acid
- Minimum-boiling azeotropes cap distillation (95.6 % ethanol, 68 % nitric acid, 20.2 % hydrochloric acid)
- Dilution safety: heat release, and "never pour water into concentrated acid" splatter
- Placed vessels scale with capacity (100 mL – 10 L), contents render as tinted fill / gas fog
- Contents live in item/block NBT and transfer between any container (pour in / scoop out)
- Reactions run only inside suitable vessels (organic chemistry first, all data-driven)
- Gases must be sealed in — otherwise they **leak with particle effects and hazards**
- Create-style modular equipment: mounted apparatus are 3D models that depend on their vessel and drop when it is dismantled
- Create-style plumbing: pipes carry **pressure**, not fluid — one pump pushes up to 16 blocks, longer lines need booster pumps, dead ends leak
- Creative-only **Formula Dispenser**: type a molecular formula, get a bottle of that substance
- Full documentation index: [docs/README.md](docs/README.md)
- Everything is data-driven and replaceable — see [docs/08-extending.md](docs/08-extending.md); JSON field reference in [docs/05-content-schema.md](docs/05-content-schema.md); acceptance/test checklist in [docs/TESTING.md](docs/TESTING.md); full implementation & API details in [docs/IMPLEMENTATION.md](docs/IMPLEMENTATION.md)

## Play loop (creative)

1. Take a `Formula Dispenser` (creative tab), place it, type `H2O`, `C2H5OH`, `NaCl`, `CH3COOH`... and receive a reagent bottle (purity buttons 98 / 68 / 36 / 95 %).
2. Place a beaker, right-click with the bottle to pour in, bare-hand right-click to measure, sneak-right-click to seal/unseal.
3. Put a heating mantle below and combine substances for reactions, e.g. ethanol + acetic acid + a bit of sulfuric acid at 70 C = ethyl acetate.
4. Leave it unsealed while it produces a gas (e.g. fermentation) and watch the leak effects; collect it by water displacement in a gas bottle.
5. Automate: pump (extract) -> connecting tube network -> pump (insert) into another vessel. A single pump pressurises 16 blocks of pipe; add booster pumps for longer lines.

## Experiment index

Ready-to-follow recipes are in [docs/06-gameplay-and-instruments.md](docs/06-gameplay-and-instruments.md). Highlights:

| experiment | chain |
| --- | --- |
| 95 % ethanol | glucose -> fermentation -> distillation (azeotrope capped) |
| ethyl acetate | ethanol + acetic acid + conc. sulfuric acid -> esterification |
| soap | glyceryl tristearate + lye + heat/stir -> soap + glycerin |
| nitrobenzene | benzene + 68 % nitric acid + conc. sulfuric acid |
| fuming nitric acid | potassium nitrate + conc. sulfuric acid -> 98 % acid |
| aqua regia | gold + nitric acid + hydrochloric acid -> chloroauric acid |
| salicylic acid / aspirin | phenol -> phenoxide -> Kolbe-Schmitt -> acidify -> acetylate |
| sulfuric acid | S -> SO2 -> SO3 (contact process) -> H2SO4 |
| electrolysis | water, copper sulfate, molten salt, brine (electrolysis cell) |
| purifications | filtration, extraction, evaporation, recrystallisation, cooling crystallisation |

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
```

The script kills stale game servers, runs the headless chemistry self-test
(the server halts itself), replays every documented experiment through the
reaction engine, and for the client smoke test it waits for the main menu and
then kills the game - no human supervision required. Logs land in `tools\logs\`.
A green run currently reports `SELFTEST: OK (132 checks + 27 walkthroughs)`.

## Data files

| what | where |
| --- | --- |
| apparatus | `assets/chemical/apparatus/builtin.json` (generated by `art/data_gen.py`) |
| substances | `data/chemical/substances/builtin.json` |
| reactions | `data/chemical/reactions/organic.json` |
| textures / models | generated by `art/mcgen.py apparatus` + `art/gen_block_models.py` |

## Project layout

```
com.chemical
  api           Substance, SubstanceState (public API)
  chemistry     SubstanceManager, FormulaParser
  apparatus     ApparatusType, ApparatusRegistry (data-driven)
  container     IChemicalContainer, SimpleChemicalContainer, capability
  reaction      Reaction, ReactionRegistry, ReactionEngine (+ gas leak effects)
  block         VesselBlock, PipeBlock, PumpBlock, HeatingMantleBlock, MagneticStirrerBlock, FormulaBlock
  blockentity   VesselBlockEntity, PumpBlockEntity, PipeNetwork
  item          GlasswareItem, VesselItem
  menu/client   FormulaMenu / FormulaScreen
  network       ChemicalNetwork
```
