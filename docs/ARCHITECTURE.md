# Architecture

High-level map of the codebase. Everything gameplay-relevant is data-driven
(JSON) and everything mechanical is a small focused class.

```
com.chemical
├── ChemicalMod           entry point: loads data, registers content, wires the bus
├── ChemicalRegistries    public DeferredRegister handles + apparatus->item maps
│
├── api/                  public API surface for other mods
│   ├── Substance         immutable chemical substance record
│   └── SubstanceState    SOLID / LIQUID / GAS
│
├── apparatus/            data-driven apparatus definitions
│   ├── ApparatusType     record parsed from JSON
│   └── ApparatusRegistry JSON loader (assets + config) + API
│
├── chemistry/
│   ├── SubstanceManager  registry + JSON loader + getOrGuess()
│   └── FormulaParser     "H2O" -> elemental composition, state heuristics
│
├── container/            the content model
│   ├── IChemicalContainer   capacity, mass-based contents, temperature, seal
│   ├── SimpleChemicalContainer  NBT-persisted implementation
│   ├── ContainerTransfer      pour/scoop math shared by everything
│   └── ChemicalContainerCapability  Forge capability
│
├── reaction/             the reaction engine
│   ├── Reaction          record parsed from JSON (inputs/catalysts/output routes/ops)
│   ├── ReactionRegistry  JSON loader + API
│   ├── ReactionEngine    one reaction at a time; gas capture + leak effects
│   ├── VesselReactionHost  vessel -> engine environment (flags/heat/stir)
│   └── GasEffects        leak particles + poison/flame hazards (nested)
│
├── block/                blocks (thin, no behaviour beyond state)
│   ├── VesselBlock       placed apparatus, SIZE follows capacity
│   ├── PipeBlock         glass pipe; static network BFS lives elsewhere
│   ├── PumpBlock         EXTRACT/INSERT modes + FACING
│   ├── HeatingMantleBlock / MagneticStirrerBlock
│   └── FormulaBlock      creative formula dispenser + server handler
│
├── blockentity/
│   ├── VesselBlockEntity container + attachments + temperature + engine host
│   ├── PumpBlockEntity   1 L tank + pressure-aware network transfer
│   └── PipeNetwork       Create-style pressure model (16-block segments)
│
├── item/
│   ├── GlasswareItem     handheld apparatus (container NBT via ContainerItemBehavior)
│   ├── VesselItem        block item for placed apparatus
│   └── FormulaBlockItem  creative-only placement
│
├── interaction/
│   └── VesselInteractions  all right-click behaviour, one method per interaction
│
├── menu/ + client/       FormulaMenu, FormulaScreen, VesselBlockEntityRenderer
├── network/              SimpleChannel + formula packet
└── util/
    └── ContainerItemBehavior  shared NBT/tooltip logic for container items
```

## Key invariants

- **One source of truth per content kind.** `art/data_gen.py` generates the
  apparatus/substance/lang JSON; `art/mcgen.py apparatus` generates item
  textures/models; `art/gen_block_models.py` generates block models. Java
  never hard-codes content.
- **Amounts are mass (grams).** Volume is derived from density
  (liquid/solid) or the ideal-gas molar volume (gas, 25 C / 1 atm). Capacity
  is millilitres.
- **Reactions only run in placed vessels** (VesselBlockEntity); items never
  react in the inventory.
- **Gas is conserved or leaked.** Unsealed gas products are captured by
  adjacent sealed gas containers first; only the remainder becomes world
  effects.
- **Pipes carry pressure, not fluid.** Flow is pump-to-pump; a segment over
  `PipeNetwork.MAX_PRESSURE_DISTANCE` (16) blocks does not transmit, exactly
  like Create's fluid pipes.

## Adding a feature

- New apparatus → edit `art/data_gen.py` APPARATUS (+ a shape in
  `art/mcgen.py` if needed), run `python art/data_gen.py &&
  python art/mcgen.py apparatus && python art/gen_block_models.py`.
- New substance → `art/data_gen.py` SUBSTANCES.
- New reaction → `data/chemical/reactions/*.json`.
- New interaction → add a method to `VesselInteractions` and call it from
  `handle()` in the dispatch chain.
