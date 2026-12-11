# P4 Execution Ledger

Baseline: `679663d` (1.40.0). Worktree: `F:\mod\Chemical\.agents\worktrees\p4-inorganic`.

| Task | Phase | Agent | Files | Code | Test | GUI | Server | Commit | Remaining |
|---|---|---|---|---|---|---|---|---|---|
| P4.0 core/data/loader/audit | P4.0 | lead/p4-data/p4-loader | ions, electrolyte, audit, schema, wiring | IMPLEMENTED | VERIFIED | N/A | boot verified | 52365c4..96f4b50 | jsonschema branch NOT_RUN |
| P4.0 runtime boot | P4.0 | lead | ChemicalMod wiring | IMPLEMENTED | VERIFIED | N/A | headless | c3a97be | — |
| P4.1 discovery/template core | P4.1 | p4-loader | `core/reaction/sandbox/*` | IMPLEMENTED | VERIFIED | N/A | N/A | 0b16b37, 62e8b7b | — |
| P4.1 capability/template JSON | P4.1 | p4-data/p4-loader | capabilities/templates/loaders | IMPLEMENTED | VERIFIED | N/A | N/A | ed15604, 9e3a0f3 | only 2 seed templates |
| P4.1 runtime/partial amounts | P4.1 | p4-loader | SandboxRuntime, network fix | IMPLEMENTED | VERIFIED | N/A | N/A | 6da3847 | — |
| P4.1 seed templates | P4.1 | p4-data/p4-loader | `data/chemical/templates/sandbox.json`, capabilities | IMPLEMENTED | VERIFIED (11 templates) | N/A | N/A | ea0aaff, 1f15b01, 6ee6895 | 11 templates; 12 model families |
| P4.1 12 model families | P4.1 | p4-data/p4-loader | complexation, gas separation, templates | IMPLEMENTED | VERIFIED (838 tests) | N/A | VERIFIED (auto tick) | 843e513, 6b518c1 | — |
| P4.1 in-game command | P4.1 | p4-loader | VesselSandboxRunner, ChemicalCommands | IMPLEMENTED | VERIFIED (compile/command/tests) | NOT_RUN | VERIFIED (RCON sandboxat) | f11b47d, 4b1d36c | GUI not run |
| P4.1 12 model families | P4.1 | — | — | NOT_STARTED | — | — | — | — | only acid-base + AgCl seed |
| P4.2 five devices | P4.2 | p4-data/p4-loader/p4-tests | Compressor, Absorber, Electrolyzer, Roaster, GasSeparation | IMPLEMENTED | VERIFIED (853 tests) | NOT_RUN | NOT_RUN | ee1f559, 4d98f6f | flowsheet/GUI/server integration pending |
| P4.3 saponification | P4.3 | p4-data | vegetable_oil/sodium_oleate/reaction + sandbox template | IMPLEMENTED | VERIFIED (855 tests) | NOT_RUN | VERIFIED (RCON) | a6b6eca, e6f0967, e3c92ae | full 10-step chain pending |
| P4.3 B1/B2/B3, cross | P4.3 | — | — | NOT_STARTED | — | — | — | — | — |
| P4.4 ContentPack v3 | P4.4 | — | — | NOT_STARTED | — | — | — | — | — |
| P4.5 full acceptance | P4.5 | — | — | NOT_STARTED | — | — | — | — | — |

## Latest verified

- Full `gradlew test`: **829 tests, 0 failures**.
- Ionic data audit: 24/24, 0 problems; `audit_data.py --ionic` ok.
- `P4.1` seed templates:
  - H+ + OH- -> water, 0.1 mol container run produces water and consumes ions (`VesselSandboxRunnerTest`).
  - Ag+ + Cl- -> AgCl enumeration (`SandboxTemplateDataTest`).
  - Partial reactant amounts allowed by network; `SandboxRuntimeTest` passes.
- Command `sandboxat <pos> <seconds>` registered and command tests pass; not executed on a real server yet.

## Next

1. Run `/chemical debug sandboxat` on a dedicated server with a real vessel; record before/after.
2. Expand templates/models to the 12 families (precipitation kinetics, complexation, redox, absorption, electrolysis, calcination, gas separation).
3. P4.2 devices, P4.3 chains, P4.4 ContentPack v3, P4.5 full acceptance.
