# P4 Execution Ledger

Baseline: `679663d` (1.40.0). Worktree: `F:\mod\Chemical\.agents\worktrees\p4-inorganic`.

| Task | Phase | Agent | Files | Code | Test | GUI | Server | Review | Commit | Remaining |
|---|---|---|---|---|---|---|---|---|---|---|
| P4.0-core | P4.0 | lead | `core/electrolyte/*` | IMPLEMENTED | VERIFIED | N/A | N/A | pending | 52365c4 | — |
| P4.0-data | P4.0 | p4-data | 24 ion substances + descriptors + acid_base | IMPLEMENTED | VERIFIED | N/A | N/A | pending | b8b0c26 / 3b83780 | — |
| P4.0-loader | P4.0 | p4-loader | `chemistry/ionic/*` | IMPLEMENTED | VERIFIED | N/A | N/A | pending | b8b0c26 | — |
| P4.0-audit | P4.0 | lead/p4-data | `tools/audit_ionic.py`, `tools/audit_data.py`, schemas | IMPLEMENTED | VERIFIED (fallback) | N/A | N/A | pending | 96f4b50 | jsonschema NOT_RUN |
| P4.0-tests | P4.0 | lead/p4-tests | 4 test classes | IMPLEMENTED | VERIFIED | N/A | N/A | pending | b8b0c26 | — |
| P4.0-wiring | P4.0 | lead | `ChemicalMod.java` | IMPLEMENTED | VERIFIED (boot) | N/A | VERIFIED (headless) | pending | c3a97be | — |
| P4.1-discovery | P4.1 | p4-loader | `core/reaction/sandbox/*` | IMPLEMENTED | VERIFIED | N/A | N/A | pending | 0b16b37 | not wired |
| P4.1-kinetics | P4.1 | lead | `MassActionKinetics`, test | IMPLEMENTED | VERIFIED | N/A | N/A | pending | 62e8b7b | not wired |

## Verified

- `.\gradlew.bat test --console=plain`: 804 tests, 0 failures (before P4.1 additions).
- `.\gradlew.bat test --tests "com.chemical.core.electrolyte.*" --tests "com.chemical.chemistry.ionic.*"`: 25 tests, 0 failures.
- `.\gradlew.bat test --tests "com.chemical.core.reaction.sandbox.*"`: 10 tests, 0 failures.
- `python tools/audit_ionic.py`: 24 substances / 24 descriptors / 0 problems.
- `python tools/audit_data.py --ionic`: default 206/136/0 problems + `ionic schema=ok substances=24 descriptors=24 acid_base=1`.
- `tools/verify.ps1 -SkipClient`:
  - AUDIT/JAR/BUILD OK
  - SELFTEST **2031 PASS / 0 FAIL / 29 walkthroughs**
  - This run booted the dedicated server with `IonicRegistry` wired; no crash.
  - Log: `tools/logs/p4-verify-skip2.log`, `tools/logs/selftest.log`.

## NOT_RUN / remaining

- `jsonschema` Python package absent; `--ionic` used the built-in equivalent validator, not Draft 2020-12. Mark NOT_RUN.
- No real graphical client, dual client, RCON interaction, or 2h soak for P4.
- P4.1 templates/models are only core + synthetic tests; not connected to `ReactionEngine`, no real inorganic template data.
- P4.2–P4.5 not started.

## Budget / stop

Platform warned near the CNY 5 stop line; user asked stop near CNY 1.5. Current balance is below the safe full-P4 budget, so work is paused after this P4.0 minimum milestone. Do not start P4.1 integration until recharge/approval.
