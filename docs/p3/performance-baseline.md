# P3.5 performance baseline (1.35.0 code line)

> Recorded from the P3.5-6a dedicated-server / GUI acceptance run before the 1.36.0 version bump;
> the shipped `chemical-1.36.0.jar` is built from the same code line, so these numbers are the
> P3.5 milestone baseline. The final release run (`verify.ps1 -SkipClient`) is 1116 SELFTEST checks
> + 29 walkthroughs, 470 JUnit and 44/0 server checks (see [P3.5 report](p3.5-report.md)).

Recorded 2026-12-05 from the P3.5-6a dedicated-server / GUI acceptance run
(`tools/gui_test/run-p35-server-test.ps1`, evidence
`tools/gui_test/evidence/p35/server/results.json`). The task-45 baseline with the
two original blockers is preserved in
`tools/gui_test/evidence/p35/task45-baseline-server/`; the numbers below are the
task-47 re-run after the `FlowPlanner` fix (`44 checks / 0 failed`).

## Environment

| Item | Value |
| --- | --- |
| CPU | Intel Core i9-14900HX (Windows 11 host) |
| JVM | OpenJDK 17.0.21.1+2-LTS, G1, max heap 8,510,242,816 B |
| Server | Forge 47.4.28 dev `runServer`, no graphical client, 0 players |
| World | `p3_gui_p35_server`: five P3.5 rigs + the P3.4 line, 6 networks / 33 devices / 28 edges |
| Workload | 120 s committed (`flowsheet commit true`), 10-stage distillation N=10/f=5/R=2/D=0.154 mol/s |
| Evidence | `results.json` (checks, performance, jstat/jcmd snapshots, SLP), `rcon-transcript.txt`, `console.*.log` |

## Fixed-step / tick numbers

| Item | Target | Measured | Result |
| --- | --- | --- | --- |
| **10-stage distillation fixed step** | **P95 ≤ 2 ms** | n=120: avg **0.3036 ms**, **P95 0.448 ms**, P99 0.878 ms, max 0.878 ms | **PASS** (task-46 optimisation) |
| All six networks, fixed step | — | n=720: avg 1.0356 ms, P95 5.945 ms, P99 6.322 ms | — |
| 20 reactors × 100 ticks | < 2000 µs/tick/reactor | **20.91 µs/tick/reactor** | PASS (baseline SELFTEST) |
| 20 networks / 100 nodes | < 2000 µs/tick | avg **230.07 µs**, worst 1883 µs | PASS (baseline SELFTEST) |
| Single network tick | < 2000 µs | avg 5.11 µs, worst 23 µs | PASS (baseline SELFTEST) |
| Idle container tick | — | 3.3 µs/tick (20,000 ticks / 66.0 ms) | — (baseline SELFTEST) |
| 125-reaction vessel | — | 144.0 ms / 20,000 ticks = 7.2 µs/tick | — (baseline SELFTEST) |
| Server TPS | 20 TPS | 381 ticks / 19.43 s ≈ **19.6 TPS** | sampled window includes RCON polling |
| Server CPU | — | 4953.1 ms CPU / 19428 ms wall = **25.5 % of one core** | — |

## Material balance (extractor regression)

| Item | Task-45 baseline | Task-47 re-run |
| --- | --- | --- |
| Extractor world mass, 120 s | 5000.000 → 4010.491 g, drift **−989.5086 g** | 5000.000 → **5000.000 g**, drift **0.0000 g** |
| Feed / solvent / extract / raffinate | — | 1000→565.424 / 4000→2628.4812 / 0→1411.964 / 0→394.1308 g |
| Other rigs | PFR +0.0122 g; crystallizer 0; distillation 0 | unchanged |

Root cause: `FlowPlanner` let demand propagation lower only a pump's discharge edge
while its suction kept the pump budget; the water-only pump tank then discarded the
non-water remainder each commit. Fixed in Java (`FlowPlanner.java`: pump edges are
fixed flow sources); the rig keeps the 2/5 rpm differential speeds as regression.

## GC / heap (task-47 re-run)

| Item | Before | After | Delta |
| --- | --- | --- | --- |
| Young GC count / time | 49 / 0.294 s | 50 / 0.302 s | +1 / +0.008 s |
| Full GC | 0 / 0.000 s | 0 / 0.000 s | 0 |
| Concurrent GC cycles / time | 10 / 0.019 s | 10 / 0.019 s | 0 |
| Total GC time | 0.313 s | 0.321 s | +0.008 s |
| Heap used | 899 MB | 1084.8 MB | sampled via `jcmd GC.heap_info` |
| Metaspace used | 103.8 MB | 104.1 MB | — |

**Allocation rate (B/step) was not instrumented** — no Java agent/TLAB counter was
attached; do not read the GC counts as an allocation-rate measurement.

## Interpretation

1. **The 10-stage distillation P95 blocker is cleared** by task-46: 15.324 ms →
   0.448 ms (about 34× faster). The number is the flowsheet `SolveReport` elapsed
   time for the column network, 120 samples at ~10 Hz; P99 0.878 ms.
2. **The extractor long-run balance blocker is cleared** by task-47: −989.5 g →
   0.0 g over 120 s, with the 2/5 rpm differential pump speeds kept.
3. 20 reactors, the 20-network/100-node scale and TPS remain within budget; no full
   GC and a small young-GC delta in the sampled window.
4. The short SELFTEST suite (task-45 baseline boot) reports 1073 PASS / 4 known
   unload-chunk FAIL, production line 0 failures, P3.5 device tests 0,
   distillation 0. The full SELFTEST was not re-run after task-46/47; JUnit 465 is
   the code gate and was not re-run here.
5. Numbers are specific to this machine/JVM workload; do not compare them directly
   with the pre-P3.5 1.34 baseline.
