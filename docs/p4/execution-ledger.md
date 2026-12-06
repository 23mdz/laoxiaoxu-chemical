# P4 Execution Ledger

Baseline: `679663d` (1.40.0). Worktree: `F:\mod\Chemical\.agents\worktrees\p4-inorganic`.
Only actual command results are recorded.

| Task | Phase | Agent | Files | Dependencies | Code | Test | GUI | Server | Review | Commit | Remaining |
|---|---|---|---|---|---|---|---|---|---|---|---|
| P4.0-core | P4.0 | lead | `core/electrolyte/*` | none | IMPLEMENTED | VERIFIED | N/A | N/A | pending | 52365c4 | — |
| P4.0-data | P4.0 | p4-data | `substances/p4_ions.json`, `electrolytes/ions.json`, `equilibria/acid_base.json` | core | IMPLEMENTED | VERIFIED (24/24, audit) | N/A | N/A | pending | pending | runtime wiring |
| P4.0-loader | P4.0 | p4-loader | `chemistry/ionic/*` | core/data | IMPLEMENTED | VERIFIED | N/A | N/A | pending | pending | startup wiring |
| P4.0-tests | P4.0 | lead/p4-tests | 4 test classes | core | IMPLEMENTED | VERIFIED | N/A | N/A | pending | pending | — |
| P4.0-audit | P4.0 | lead | `tools/audit_ionic.py` | data | IMPLEMENTED | VERIFIED | N/A | N/A | pending | pending | full schema |

## Verified now

- `python tools/audit_ionic.py`
  - `substances=24 descriptors=24 problems=0 warnings=0`
- `.\gradlew.bat test --tests "com.chemical.core.electrolyte.*" --tests "com.chemical.chemistry.ionic.*" --console=plain`
  - `BUILD SUCCESSFUL`, exit 0; 25 tests, 0 failures.
- Full `.\gradlew.bat test --console=plain`
  - `BUILD SUCCESSFUL`, exit 0; **804 tests, 0 failures, 0 errors, 0 skipped**.
  - Updated `SpeciesJsonDataTest` expected substance count 182 -> 206 for 24 new ions.
- Evidence: `build/test-results/test/*.xml` (98 XML), timestamp 2026-12-06 11:49 local.

## Important integration notes

- New data uses IDs `iron2`, `iron3`, `copper2`, `aluminium3`, `zinc2`? **No** — current data uses `iron2_ion`, `iron3_ion`, `copper_ion`, `aluminium_ion`, `zinc_ion`; these must be normalized to the plan IDs before P4.1 or the plan IDs must be adopted consistently. Do not add a second set.
- Adding ions as substances makes `byFormula("Na")`, `byFormula("Fe")` ambiguous with existing elemental substances; downstream formula fallback must prefer explicit IDs and report ambiguity.
- `IonicRegistry` is not wired into `ChemicalMod` startup/reload; `loadBuiltin()` is manually verified only (24 ions).
- `tools/audit_ionic.py` is a seed-data checker, not the full JSON Schema validator.
- No JSON Schema files yet; no `audit_data.py --ionic` entry.
- No P4.1–P4.5, no client/ServerLevel/dedicated/2h tests.

## Next

1. Normalize ion IDs and add lang keys.
2. Wire `IonicRegistry` into data reload/startup with failure isolation.
3. Add JSON Schema + `audit_data.py --ionic`.
4. Then P4.1.

## Budget

Around CNY 6.0 after this slice; user instructed stop/收尾 near CNY 1.5. Full P4 remains unstarted beyond P4.0 foundation.
