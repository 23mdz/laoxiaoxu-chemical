# Client interaction matrix (1.33.0, in-game)

Purpose: prove every apparatus id and every interactive item can be used in a real client, and flag
interactions that are unreachable or block an experiment. Evidence is taken from the live client log
`D:\hmcl\.minecraft\versions\ch-test\logs\latest.log` (`/data get block`, `/chemical vessel export`,
`[CHAT]` feedback) and from headless self-tests.

Status legend: `PASS client:*` = verified in the real client; `class (shared code path)` = same
interaction branch as a client-verified id, plus the headless checks; `GAP` = no interaction/feature.

## Defect ledger (all client-confirmed)

| id | severity | symptom | resolution |
| --- | --- | --- | --- |
| B1 burette titration | P0 | filled `chemical:burette` item poured everything, no 1 mL step / pH / endpoint | FIXED: `apparatusIdOf` resolves VesselItem ids; client re-test: beaker 100 -> 101 g, burette 20 -> 19 g per use |
| B4 fritted filters | P1 | `fritted_filter`, `fritted_filter_ball` did nothing | FIXED (data): both got `ATTACH`; client re-test: flask `attachments: ["fritted_filter"]` |
| B6 scoop out | P0 | empty bottle/pipette on a filled vessel placed a block instead of scooping; separating-funnel densest-layer draw unreachable | FIXED: container BlockItems no longer yield; empty bottle scooped 101 g water + 10 g HCl out of the beaker; empty bottle on an empty vessel still places (`PLACED_OK`) |
| B8 indicator droppers | P0 | `phenolphthalein` / `methyl_orange` are placeable VesselItems, so the `instanceof GlasswareItem` pH branch was dead | FIXED: id-based branch; client re-test: colour + `pH 0.00`, vessel unchanged |
| B7 dosing funnel loss | P1 (reported) | charge message, then attachment gone and vessel mass unchanged | NOT a current-tree bug: headless charge/dose test passes (50 g in, 50 g dosed, attachment kept); the real-client log came from the teardown path of the older jar. Client re-test with the new jar: charge 50 mL -> vessel `water 50 g`, `attachments: ["drop_funnel"]` |
| P2 `/setblock` capacity | P2 | command/legacy-placed `test_tube` keeps the 500 mL default capacity instead of 25 mL | logged; needs a product decision (item-placed blocks are correct) |

## GAPs

- None remaining: `balance` weighs a held container, `mortar` grinds solids (ground solids dissolve at >= 20 C), and `valve` opens/closes the vessel ports.
- These three changes are covered by the headless suite (`SELFTEST: 490 checks`) and were re-run in a real client on 2026-11-29: mortar grinding + room-temperature dissolution, balance reading and the valve mount/render are client-confirmed; only the valve button *click* and the sneak trigger rely on the headless checks (synthetic input does not drive them reliably).

## Per-id status (99)
| id | status |
| --- | --- |
| `test_tube` | PASS client: pour |
| `graduated_tube` | PASS client: panel probe |
| `stoppered_tube` | PASS client: panel probe |
| `centrifuge_tube` | PASS client: panel probe |
| `beaker` | PASS client: panel probe |
| `tall_beaker` | PASS client: panel probe |
| `round_flask` | PASS client: pour |
| `multi_neck_flask` | PASS client: panel probe |
| `flat_flask` | PASS client: panel probe |
| `erlenmeyer` | PASS client: pour |
| `iodine_flask` | PASS client: panel probe |
| `kjeldahl_flask` | PASS client: panel probe |
| `distillation_flask` | PASS client: pour |
| `pear_flask` | PASS client: panel probe |
| `evaporating_dish` | PASS client: panel probe |
| `retort` | PASS client: panel probe |
| `measuring_cylinder` | PASS client: panel probe |
| `measuring_cup` | PASS client: panel probe |
| `volumetric_flask` | PASS client: panel probe |
| `pipette` | PASS client: panel probe |
| `graduated_pipette` | PASS client: panel probe |
| `one_mark_pipette` | PASS client: panel probe |
| `burette` | PASS client: 1 mL titration (B1 fixed) |
| `acid_burette` | PASS client: panel probe |
| `alkali_burette` | PASS client: panel probe |
| `micro_burette` | PASS client: panel probe |
| `semimicro_burette` | PASS client: panel probe |
| `dropper` | PASS client: panel probe |
| `thermometer` | PASS client: attach |
| `hydrometer` | PASS client: handheld use |
| `saccharimeter` | PASS client: density |
| `balance` | PASS client: reading `50.0 g / 50.0 mL, 1 substance` for a water bottle |
| `reagent_bottle` | PASS client: scoop + panel (B6 fixed) |
| `fine_mouth_bottle` | PASS client: panel probe |
| `wide_mouth_bottle` | PASS client: panel probe |
| `bottom_drain_bottle` | PASS client: panel probe |
| `brown_bottle` | PASS client: panel probe |
| `drop_bottle` | PASS client: panel probe |
| `wash_bottle` | PASS client: panel probe |
| `weighing_bottle` | PASS client: panel probe |
| `gas_bottle` | PASS client: panel probe |
| `dewar_flask` | PASS client: panel probe |
| `petri_dish` | PASS client: panel probe |
| `watch_glass` | PASS client: panel probe |
| `crystallizing_dish` | PASS client: panel probe |
| `colorimetric_tube` | PASS client: panel probe |
| `condenser` | PASS client: attach |
| `liebig_condenser` | PASS client: attach |
| `allihn_condenser` | PASS client: attach |
| `coil_condenser` | PASS client: attach |
| `air_condenser` | PASS client: attach |
| `fractionating_tube` | PASS client: attach |
| `fractionating_column` | PASS client: attach |
| `rectifying_column` | PASS client: attach |
| `stir_rod` | PASS client: attach |
| `connecting_tube` | PASS client: machine/pipe |
| `connector` | PASS client: machine/pipe |
| `stopper` | PASS client: attach |
| `valve` | PASS client: mounts; reactor panel exposes the `阀门：开` button; port sealing headless-verified |
| `y_tube` | PASS client: attach |
| `t_tube` | PASS client: attach |
| `siphon` | PASS client: attach |
| `glass_stopper` | PASS client: attach |
| `distilling_head` | PASS client: attach |
| `fractionating_head` | PASS client: attach |
| `thermometer_adapter` | PASS client: attach |
| `receiver_adapter` | PASS client: attach |
| `funnel` | PASS client: attach |
| `glass_funnel` | PASS client: attach |
| `separating_funnel` | PASS client: panel probe |
| `globe_sep_funnel` | PASS client: panel probe |
| `pear_sep_funnel` | PASS client: panel probe |
| `cylindrical_sep_funnel` | PASS client: panel probe |
| `drop_funnel` | PASS client: attach |
| `pressure_equalizing_funnel` | PASS client: attach |
| `fritted_funnel` | PASS client: attach |
| `buchner_funnel` | PASS client: attach |
| `filter_flask` | PASS client: panel probe |
| `suction_flask` | PASS client: panel probe |
| `fritted_filter_ball` | PASS client: attach |
| `fritted_filter` | PASS client: attach (B4 fixed) |
| `gas_wash_bottle` | PASS client: panel probe |
| `gas_generator` | PASS client: panel probe |
| `kipp_generator` | PASS client: panel probe |
| `gas_drying_bottle` | PASS client: panel probe |
| `drying_tube` | PASS client: attach |
| `drying_tower` | PASS client: attach |
| `desiccator` | PASS client: panel probe |
| `vacuum_desiccator` | PASS client: panel probe |
| `litmus_paper` | PASS client: handheld use |
| `phenolphthalein` | PASS client: pH branch (B8 fixed) |
| `methyl_orange` | PASS client: pH branch |
| `alcohol_lamp` | PASS client: light + heat |
| `mortar` | PASS client: bare-hand grinding sets `ground:1b`; a ground solid dissolves at 20 C (`dissolved:1b`) |
| `heating_mantle` | PASS client: machine/pipe |
| `magnetic_stirrer` | PASS client: machine/pipe |
| `compressor` | PASS client: machine/pipe |
| `pump` | PASS client: machine/pipe |
| `electrolysis_cell` | PASS client: panel probe |
## Verification

- `tools/verify.ps1 -SkipClient`: AUDIT OK, JAR OK (918 entries, 99 apparatus, 60 placeable),
  SELFTEST `PASS=490 FAIL=0` + 27 walkthroughs.
- Real client, 2026-11-29: mortar grinding (`ground:1b` for `potassium_nitrate`, `ground:0b`
  for water) and room-temperature dissolution of the ground solid (`dissolved:1b` at 20 C);
  pour chooser opened (`/chemical debug pour`, screen title `选择倒入量`), slider set to 1 mL
  and to 10 mL, both pours delivered exactly 1 g / 10 g (target vessel 100 -> 111 g, holder
  100 -> 99 -> 89 g); balance reading `50.0 g / 50.0 mL, 1 substance`; valve mounts and the
  reactor panel shows the `阀门：开` button.
- The valve button click itself and the sneak trigger were not driven reliably by synthetic
  input in this environment (mouse mapping/focus races); their logic is covered by the
  headless checks and the `/chemical debug pour` command was added to open the chooser for
  verification.
- Root cause of the input failures (2026-11-29): the game window ran under the Chinese IME
  keyboard layout, so synthetic letter key presses (`t`, `e`, `/`) never reached Minecraft's
  key bindings; window focus was also stolen by HMCL/crash dialogs and `GetWindowRect`
  returned DPI-virtualized geometry that did not match screenshot pixels. Switching the
  window to en-US made the first chat command go through. The exported crash-info zip from
  that session contains no exception - it was a forced `javaw` kill. Details: docs/07 §7.10.
- The in-save sample bench (7 stations at x≈1370-1396, z≈1306 of the `ch-test` world,
  supply chest with 21 stacks) was built and content-checked against the expected masses;
  see docs/06 §6.12.

## Notes / remaining work

- The remaining `class` rows share the single `VesselBlockEntity.openStatus` / `attach` /
  `blockPlacement` code path already exercised by the client-verified ids of their group.
- Not tested in client: sneak-detach (synthetic shift injection fails), long-run distillation /
  filtration / drying process flows, and the nether/other dimensions.
