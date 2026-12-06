# Chemical 1.46.0 release candidate

Status: **VERIFICATION_INCOMPLETE**. The build and the non-soak checks pass, but
the 2-hour soak was aborted at 4040 s; the two-client test passed (2/8,
identical simultaneous `flowsheet report`, kick/reconnect). The artifact is not
a fully verified release.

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

- Build: `gradlew build` — **BUILD SUCCESSFUL**. Jar
  `release/chemical-1.46.0.jar` is **2,652,603 B**, SHA-256
  `67FD1AF9BD416EBE402946E18BB922FA449ECBBD40BCA1B9407C038EE482382C`
  (same size and SHA-256 as the deployed
  `ch-test/mods/chemical-1.46.0.jar`). This is the jar rebuilt by the final
  verify; it is deployed as `ch-test/mods/chemical-1.46.0.jar`.
  最终 verify 重建后的 jar；已部署 ch-test。
- JUnit: **895 tests / 119 suites / 0 failures**.
- Headless SELFTEST: **2091 checks + 29 walkthroughs, 0 FAIL**.
- JAR audit: **entries=1769 apparatus=99 placeable=60, problems=0 warnings=0**.
- Data audit: **208 substances / 137 reactions / 13 channel reactions /
  28 channels / 2 polymers**, 0 problems.
- Ionic audit: 24 substances / 24 descriptors, 0 problems.
- Client boot smoke (dev `runClient`, cert workaround): **22 PASS / 0 FAIL**.
- Real client GUI: five process blocks opened, parameters adjusted,
  gas-separation/electrolyzer titles and dense layouts fixed.
- Dedicated-server sandbox evidence: H⁺+OH⁻, saponification, brine
  electrolysis, B2b lime carbonation, B3b SO₂ oxidation.

## Acceptance status

| Item | Status |
| --- | --- |
| Build artifact | PASS — 2,652,603 B, SHA-256 `67FD1AF9…E482382C` |
| JUnit / SELFTEST | PASS — 895/0, 2091/0 |
| JAR audit | PASS — 1769 entries / 99 apparatus / 60 placeable, 0 problems |
| Client boot smoke | PASS — 22 PASS / 0 FAIL (dev runClient, cert workaround) |
| Real client GUI for five new devices | PASS |
| Dedicated-server sandbox steps | PASS for recorded steps; not a full 10-step chain |
| 2-hour six-device soak | **ABORTED / INCOMPLETE** — 4040 s watch, not 7200 s (last sample 4020.8 s); not a pass |
| Two-client multiplayer | **PASS** — `laoxiaoxu` + `p3client3`, `list` 2/8, simultaneous identical `flowsheet report`, kick → 1/8, reconnect → 2/8 |
| ContentPack v3 runtime consumers | templates/electrolytes/chains only; ionic_reactions/equilibria are validated but not consumed |
| Full 3 organic + 3 inorganic + 1 cross chain | **PARTIAL** |

## Known limitations

- The sandbox is capability/template based, not a complete reaction predictor.
- New ContentPack template ids without mass-action parameters are skipped as
  `MISSING_THERMO`; overriding bundled ids reuses their parameters.
- B2/B3 server evidence is single-step `sandboxat`, not a full flowsheet.
- The 2-hour soak was aborted before 7200 s (the run ended externally at
  4040 s with no graceful `stop`); `docs/p4/p4.5-soak-evidence.md` records it as
  ABORTED / INCOMPLETE. P4.5 acceptance remains open.
- Two-client multiplayer passed on the real clients; the only remaining
  acceptance gap is the full 7200 s soak.
- The dev client boot needed the Forge Gradle certificate check disabled
  (`-Dnet.minecraftforge.gradle.check.certs=false`); that is a local tooling
  workaround, not a code change.

## Artifact policy

`release/chemical-1.46.0.jar` (2,652,603 B, SHA-256
`67FD1AF9BD416EBE402946E18BB922FA449ECBBD40BCA1B9407C038EE482382C`) is the
built candidate; it is deployed as `ch-test/mods/chemical-1.46.0.jar` and all
older jars were moved to `ch-test/mods-backup-p4/`. Generated jars are not
added to git; only documentation is committed.

## Evidence

- Soak: `docs/p4/p4.5-soak-evidence.md` (ABORTED / INCOMPLETE).
- Logs: `tools/logs/build.log`, `tools/logs/selftest.log`,
  `tools/logs/jar-audit.log`, `tools/logs/client-release.log`.
