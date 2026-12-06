# P4 Execution Ledger

Baseline: `679663d` (1.40.0). Worktree: `F:\mod\Chemical\.agents\worktrees\p4-inorganic`.
This ledger is updated only with actual command results.

| Task | Phase | Agent | Files | Dependencies | Code | Test | GUI | Server | Review | Commit | Remaining |
|---|---|---|---|---|---|---|---|---|---|---|---|
| P4.0-min | P4.0 | lead | `core/electrolyte/*`, `ElectrolyteFoundationTest` | none | IMPLEMENTED | VERIFIED | N/A | N/A | pending | pending | Full P4.0 data/loader/audit still open |

## Verified now

- Command: `.\gradlew.bat test --tests "com.chemical.core.electrolyte.*" --console=plain`
- Result: `BUILD SUCCESSFUL`, exit 0; 6 tests, 0 failures, 0 errors.
- Evidence: `build/test-results/test/TEST-com.chemical.core.electrolyte.ElectrolyteFoundationTest.xml`, timestamp `2026-12-06T03:40:03`.
- Tests:
  - ideal HCl 0.100 mol/kg -> pH 1.000
  - Davies HCl shifts pH into 1.05..1.20
  - ideal acetic acid 0.100 mol/kg, pKa 4.756 -> pH 2.878
  - electroneutrality and charge authority
  - descriptor kind/charge rejection
  - Davies range / unsupported water activity

## Not done / not verified

- No ionic JSON data, no `IonicRegistry` loader, no `audit_data.py --ionic`.
- No P4.1 reaction model, P4.2 devices, P4.3 chains, P4.4 content pack, P4.5 full acceptance.
- No real client / ServerLevel / dedicated server run for P4.0.
- Full P4.0 acceptance (20 ions, 25 JUnit, audit) is NOT complete.

## Budget

Balance around CNY 6.27 after the test run; full P4 budget is outside the remaining balance.
