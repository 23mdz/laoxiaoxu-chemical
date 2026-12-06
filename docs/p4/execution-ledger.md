# P4 Execution Ledger

Baseline: `679663d` (1.40.0). Worktree: `F:\mod\Chemical\.agents\worktrees\p4-inorganic`.
Only actual command results are recorded.

| Task | Phase | Agent | Files | Dependencies | Code | Test | GUI | Server | Review | Commit | Remaining |
|---|---|---|---|---|---|---|---|---|---|---|---|
| P4.0-core | P4.0 | lead | `core/electrolyte/*` | none | IMPLEMENTED | VERIFIED | N/A | N/A | pending | 52365c4 | — |
| P4.0-data | P4.0 | p4-data | `substances/p4_ions.json`, `electrolytes/ions.json`, `equilibria/acid_base.json` | core | IMPLEMENTED | VERIFIED (24/24) | N/A | N/A | pending | b8b0c26 | — |
| P4.0-loader | P4.0 | p4-loader | `chemistry/ionic/*` | core/data | IMPLEMENTED | VERIFIED | N/A | N/A | pending | b8b0c26 | startup boot not run |
| P4.0-tests | P4.0 | lead/p4-tests | 4 test classes | core | IMPLEMENTED | VERIFIED | N/A | N/A | pending | b8b0c26 | — |
| P4.0-audit | P4.0 | lead/p4-data | `tools/audit_ionic.py`, `tools/audit_data.py`, `schema/*` | data | IMPLEMENTED | VERIFIED | N/A | N/A | pending | pending | jsonschema branch NOT_RUN |
| P4.0-wiring | P4.0 | lead | `ChemicalMod.java` | loader | IMPLEMENTED | VERIFIED (compile/test) | N/A | N/A | pending | c3a97be | server boot not run |
| P4.0-ids/lang | P4.0 | p4-data | ion JSON + lang | data | IMPLEMENTED | VERIFIED | N/A | N/A | pending | 3b83780 | — |

## Verified now

- `python tools/audit_ionic.py`
  - `substances=24 descriptors=24 problems=0 warnings=0`
- `python tools/audit_data.py`
  - `substances=206 reactions=136 channel_reactions=13 channels=28 polymers=2 problems=0 warnings=0`
- `python tools/audit_data.py --ionic`
  - same default line + `ionic schema=ok substances=24 descriptors=24 acid_base=1`
- `.\gradlew.bat test --console=plain`
  - `BUILD SUCCESSFUL`, exit 0, **804 tests, 0 failures, 0 errors, 0 skipped**.
- P4 foundation tests: 25 total:
  - `IonicJsonLoaderTest` 4
  - `ElectrolyteFoundationTest` 6
  - `ExtendedFoundationTest` 10
  - `FoundationEdgeTest` 5
- `compileJava test` after `IonicRegistry` wiring: `BUILD SUCCESSFUL`, exit 0.

## Not verified / remaining

- No real Minecraft client, ServerLevel, dedicated server, or 2h run for P4.0.
- `IonicRegistry.loadBuiltin()` is wired into `ChemicalMod` but mod boot was not run; only compile/test.
- `jsonschema` Python package is absent; `audit_data.py --ionic` used the built-in equivalent validator, not real Draft 2020-12 validation. This is `NOT_RUN`.
- No P4.1 sandbox templates/network; no P4.2 devices; no P4.3 chains; no P4.4 ContentPack; no P4.5 acceptance.
- Data currently adds 24 ions to 206 substances; old 182 hardcoded test updated to 206.

## Next

1. P4.1: generic `ReactionTemplate` / `SandboxReactionNetwork` and 12 model families.
2. Then P4.2 devices, P4.3 chains, P4.4 API, P4.5 full verification.

## Budget

Around CNY 5.5 after this slice; stop/收尾 near CNY 1.5 per user instruction. Remaining P4 is far larger than remaining budget.
