# Chemical 1.46.0 release candidate

Status: **RELEASE CANDIDATE / NOT RELEASE_VERIFIED**. The 2-hour soak and the
two-client test are still in progress; do not present this build as fully
accepted.

## Scope

P4.0–P4.4 are implemented in this worktree:

- P4.0: ionic descriptors/catalog, Davies activity, electrolyte solutions,
  acid/base pH, `IonicRegistry`, ionic audit and JSON schemas.
- P4.1: 12 inorganic model families, 20 sandbox templates, generic
  `SandboxReactionNetwork`/`MassActionKinetics`/`SandboxRuntime`, per-vessel
  opt-in fallback inside `ReactionEngine`.
- P4.2: five process devices (compressor, absorber, gas separation, roaster,
  electrolyzer) with core models, `ProcessUnits` adapters, blocks, GUI, and
  ServerLevel self-tests.
- P4.3: saponification, chlor-alkali, lime and sulfuric-acid sandbox data
  chains; dedicated-server evidence for selected steps.
- P4.4: ContentPack schema v3 with `ionic_reactions`, `electrolytes`,
  `equilibria`, `sandbox_templates`, `chains`, plus a runtime overlay for
  templates/electrolytes/chains.

## Verified numbers

- JUnit: **895 tests / 119 suites / 0 failures**.
- Headless SELFTEST: **2091 checks + 29 walkthroughs, 0 FAIL**.
- Data audit: **208 substances / 137 reactions / 13 channel reactions /
  28 channels / 2 polymers**, 0 problems.
- Ionic audit: 24 substances / 24 descriptors, 0 problems.
- Real client GUI: five process blocks opened, parameters adjusted,
  gas-separation/electrolyzer titles and dense layouts fixed.
- Dedicated-server sandbox evidence: H⁺+OH⁻, saponification, brine
  electrolysis, B2b lime carbonation, B3b SO₂ oxidation.

## Acceptance status

| Item | Status |
| --- | --- |
| JUnit / SELFTEST | PASS |
| Real client GUI for five new devices | PASS |
| Dedicated-server sandbox steps | PASS for recorded steps; not a full 10-step chain |
| 2-hour six-device soak | **IN PROGRESS**, not yet accepted |
| Two-client multiplayer | **IN PROGRESS**, not yet accepted |
| ContentPack v3 runtime consumers | templates/electrolytes/chains only; ionic_reactions/equilibria are validated but not consumed |
| Full 3 organic + 3 inorganic + 1 cross chain | **PARTIAL** |

## Known limitations

- The sandbox is capability/template based, not a complete reaction predictor.
- New ContentPack template ids without mass-action parameters are skipped as
  `MISSING_THERMO`; overriding bundled ids reuses their parameters.
- B2/B3 server evidence is single-step `sandboxat`, not a full flowsheet.
- The 2h soak must finish before any `RELEASE_VERIFIED` claim.

## Artifact policy

`release/chemical-1.46.0.jar` will be built only after the soak finishes and
the final `verify.ps1 -SkipClient` run is clean. Generated jars are not added
to git.
