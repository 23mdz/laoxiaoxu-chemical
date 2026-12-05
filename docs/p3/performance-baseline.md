# P3.5 performance baseline (1.35.0, before P3.5)

Recorded 2026-12-05 from docs/07 and the P3.4 reports.

| Item | Value |
| --- | --- |
| JVM | Java 17 isolated toolchain (F:/mod/tools/jdk17), Gradle 8.8 |
| SELFTEST | 847 checks + 29 walkthroughs, 0 FAIL |
| JUnit | 251 tests |
| Client | 19 render checks (main menu) |
| RK4 single step | ~0.58 us (existing kernel benchmark) |
| Single network tick | avg 1.32 us / worst 19 us |
| 20 networks / 100 nodes | avg 60.68 us / worst 992 us |
| 20 reactors x 100 ticks | 21.79 us/tick/reactor |
| Idle container tick | 3.5 us/tick |
| Production line test | ~28 s (two-loop Newton, 8 devices, two-stage flash) |

P3.5 must re-run the same suite on the same machine and report
avg/P95/P99, allocation/GC and full server tick. A >20% regression on
identical workload/hardware is a blocker. Hardware/JVM/args must be
recorded with each run; these numbers are not portable guarantees.