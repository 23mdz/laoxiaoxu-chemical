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


## Rendering pipeline (client/)

- `VesselBlockEntityRenderer` is deliberately thin: it resolves the fill
  colour, then delegates geometry to `GlassGeometry` (immediate-mode primitives
  in block-pixel space) and equipment to `AttachmentModels`.
- `AttachmentModels` maps each apparatus `shape` (data) to a model family and
  draws it stacked on the neck; `kindFor` falls back to an adapter tube so a
  data pack can never crash the renderer. The self-test asserts every
  `ATTACH` apparatus has a modelled shape.
- Renderer faults are caught, logged once and skipped for the frame, so a
  malformed legacy block entity cannot kill the client.

## Interaction invariants

- `VesselBlock.use` and `VesselInteractions.handle` must return a non-null
  `InteractionResult` (`PASS` when nothing applied). Vanilla
  `ServerPlayerGameMode` dereferences the result and would throw otherwise.
- Tooltip builders are wrapped in a fault guard and never throw on unknown
  substance / apparatus ids (they render a placeholder instead).


## Modular equipment (Create-inspired)

- Apparatus are blocks (vessels, pipes, pumps); equipment such as condensers,
  columns, funnels and thermometers mounts on a vessel neck and is owned by it.
  `VesselBlock.onRemove` drops the mounted pieces and the vessel item does not
  carry them, so a piece can never outlive its parent.
- Pipes hold one boolean per face. `PipeBlock.updateShape` only rewrites the
  face that changed, so a four-way junction keeps the other three branches
  when one neighbour disappears.
- Animation lives in the renderers: the stir rod turns around the vessel axis,
  the pump cogs and shaft turn with the game time and reverse with the pump
  mode. Geometry comes from `GlassGeometry` (no per-frame model allocation).
