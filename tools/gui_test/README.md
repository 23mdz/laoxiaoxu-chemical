# tools/gui_test - Chemical P3 GUI / dedicated-server acceptance tooling

Repeatable harness for the P3.3 flowsheet work, the P3.4-C ethyl-acetate
production line, the P3.4-E GUI re-checks, the P3.4-H/J dedicated-server line
tests, the P3.5-6a five-device acceptance and the P3.6-6 channel/route browser:
a real Minecraft client driven by synthetic mouse/keyboard input, plus an
isolated dedicated server driven over RCON. Nothing here changes game code, data
or the player's survival save.

The current scenario (P3.4-C, 2026-12-05) is the **first complete production
line**: feed tank -> pump -> heater -> CSTR -> flash drum -> condenser/HX ->
product tank, with the flash liquid returned by a recycle pump. The P3.3
"vessel -> pump -> vessel" rig is still available as `build_rig` for history
but is no longer built by the world load function.


## What the harness can do

| Script | Purpose |
| --- | --- |
| `prepare-server.ps1` | creates the isolated dedicated-server level `run/p3_gui_server` with the scenario datapack, test `server.properties`, RCON on 25575 (backs up `run/server.properties`, `run/ops.json`) |
| `start-server.ps1` | starts `gradlew runServer`, waits for `Done (` and RCON; `-KeepAlive` blocks until the server is stopped |
| `rcon.ps1` | minimal Source-RCON client (dot-source for `Connect-Rcon` / `Send-RconCommand`, or run with `-Command`) |
| `run-server-test.ps1` | automated dedicated-server acceptance: content reload, scenario rig, server-authoritative pump transport with **zero clients**, player-source command limitation, save + restart persistence (all hard checks); plus a best-effort two-client SLP probe. Writes `evidence/server/` |
| `prepare-client-world.ps1` | copies the generated test world into the HMCL `ch-test` instance (`saves/p3-gui-test`) and enables cheats (`patch-world-cheats.py`) |
| `launch-client.ps1` | installs the current `build/libs/chemical-1.34.0.jar` into the `ch-test` instance, pins render options, pre-registers the server in `servers.dat`, generates the launch `.bat` (`make-client-launch.py`) and starts the client |
| `run-gui-test.ps1` | scripted real-client GUI run for the P3.3 leg: enter world, read flowsheet, `commit true`, reset rig, watch 400 g water move, open pump dashboard, save & quit, re-enter and verify persistence. Screenshots in `evidence/client/scripted/` |
| `run-line-gui-test.ps1` | **P3.4-C line acceptance**: enter the line world, set every device parameter in its real GUI, read the flowsheet, `commit true`, watch material move/CSTR react/flash split/product tank gain, change parameters (CSTR 80→85 ℃, pump 20→50 RPM), save/quit/re-enter and verify persistence. Writes `evidence/line/` |
| `run-line-conversion-check.ps1` | supplementary line run: resets the charge, commits, then samples the feed tank and CSTR holdup at the same instants (10/25/40 s) for the single-pass conversion. Writes `evidence/line/conversion/` |
| `run-line-panel-reverify.ps1` | **P3.4-E GUI re-check** with the deployed fixed jar (does not replace `mods/`): enters `p3-gui-line`, screenshots the CSTR/flash/HX panels (metrics, diagnostics, value labels) and the pump 20 RPM dashboard, provokes and restores the flash `FLASH_SINGLE_PHASE` diagnostic, saves/quits/re-enters and screenshots a panel again. Writes `evidence/line/reverify/` |
| `run-server-line-test.ps1` | **P3.4-H dedicated-server line acceptance (no client)**: boots `gradlew runServer` on an isolated level/ports with the line datapack, reads all eight block entities over RCON, runs the line for 120 s with no client, saves/restarts/re-checks, does two SLP pings, and adds a `CHEMICAL_SELFTEST=1` automated line run. Writes `evidence/server/line/` (pre-task-35 build: records the player-source limitation) |
| `run-server-line-test-console.ps1` | **P3.4-J console/RCON commit re-check**: isolated level `p3_gui_line2_server`, RCON `chemical flowsheet` (8 devices / 8 edges / CONVERGED), `chemical flowsheet commit true`, 150 s sampling of all eight containers (product gain + non-catalyst mass conservation), save/restart recovery, two SLP pings. Writes `evidence/server/line2/` |
| `run-p35-gui-test.ps1` | **P3.5-6a GUI acceptance (real client)**: enters `p3-gui-line`, resets the five P3.5 rigs, opens each device GUI with the mouse, changes one parameter, commits, reads running metrics/data in the GUI and feed/product containers, saves/re-enters. Writes `evidence/p35/` |
| `run-p35-server-test.ps1` | **P3.5-6a dedicated-server/perf acceptance (no client)**: six networks (P3.4 line + five P3.5 rigs), topology/status, commit, 120 s sampling, per-rig conservation, distillation P95/P99, JVM/GC/CPU, save/restart, SLP x2, and (unless `-SkipSelfTest`) a `CHEMICAL_SELFTEST=1` smoke/20-reactor leg. Writes `evidence/p35/server/` |
| `run-p36-gui-test.ps1` | **P3.6-6 real GUI (no server)**: builds a toluene-nitration beaker (toluene/nitric acid/sulfuric acid/water on a heating mantle), opens ReactorScreen basic/advanced channel tables, GuideScreen -> RouteScreen basic/advanced, runs `/chemical routes ethyl_acetate 4`, saves/re-enters. Writes `evidence/p36/` |
| `run-p36-server-test.ps1` | **P3.6-6 dedicated server (no client)**: RCON places/charges the vessel, waits for nitrotoluene, reads vessel NBT, runs `/chemical routes`, SLP x2. Writes `evidence/p36/server/` |
| `scenario/read_line_save.py` | reads the line block entities directly from the Anvil region files into `world-state.json` (independent of screenshots) |
| `scenario/measure.py` | combines `world-state.json` with the values transcribed from the `/data get` and `/chemical stream` screenshots into `measurements.json` |
| `scenario/line_charge.py` | charge calculation for the line (same basis as `ProductionLineSelfTest`) |
| `gui-driver.ps1` | window discovery, focus, DPI-aware screenshots, absolute clicks, keyboard text (en-US layout workaround), chat commands |
| `stop-client.ps1` | graceful window close (`WM_CLOSE`), force-stop after a timeout |
| `ping-server.ps1` | protocol-level simulated client (Server List Ping, protocol 763) for the two-client check |
| `manual-two-clients.md` | manual acceptance checklist for two real clients |
| `scenario/datapack/` | the scenario: P3.4-C line (8 blocks, 6 process-device kinds) built at world load with `data merge` charge/settings (`reset_line`), plus the legacy P3.3 rig functions |

## Quick start

```powershell
# 1. dedicated server + world scenario (generates the world on first boot)
powershell -File tools/gui_test/prepare-server.ps1 -Fresh
powershell -File tools/gui_test/start-server.ps1          # second console; stop with:
powershell -File tools/gui_test/rcon.ps1 -Command "stop"

# 2. automated dedicated-server acceptance (self-contained, starts/stops the server)
powershell -File tools/gui_test/run-server-test.ps1

# 3. real GUI client run (P3.3 rig, legacy)
.\gradlew.bat jar
powershell -File tools/gui_test/prepare-client-world.ps1 -Force
powershell -File tools/gui_test/run-gui-test.ps1

# 4. P3.4-C production line acceptance (current scenario)
powershell -File tools/gui_test/prepare-server.ps1          # install the new datapack in the existing test world
powershell -File tools/gui_test/prepare-client-world.ps1 -Force -SaveName p3-gui-line
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-line-gui-test.ps1
# optional: paired feed/CSTR samples for the single-pass conversion
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-line-conversion-check.ps1
python tools/gui_test/scenario/read_line_save.py --save "D:\hmcl\.minecraft\versions\ch-test\saves\p3-gui-line" --out tools/gui_test/evidence/line/world-state.json
python tools/gui_test/scenario/measure.py --evidence tools/gui_test/evidence/line

# 5. P3.4-E panel / pump-slider re-check with the deployed fixed jar
#    (uses the jar already installed in ch-test/mods, does not replace it)
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-line-panel-reverify.ps1

# 6. P3.4-H dedicated-server line acceptance (no client, ~5-6 min: starts and
#    stops its own dev server on level p3_gui_line_server, ports 25566/25576)
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-server-line-test.ps1

# 7. P3.4-J console/RCON flowsheet + commit re-check (needs the task-35
#    player-less flowsheet/stream/commit support; ~6 min, level p3_gui_line2_server)
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-server-line-test-console.ps1

# 8. P3.5-6a five-device GUI acceptance (real client, ~7-8 min; needs the
#    P3.5 jar in ch-test/mods and the extended scenario datapack in the save)
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-p35-gui-test.ps1

# 9. P3.5-6a dedicated server + performance (no client, ~8-10 min including the
#    full CHEMICAL_SELFTEST leg; add -SkipSelfTest to reuse an earlier smoke log)
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-p35-server-test.ps1

# 10. P3.6-6 channel/route real GUI (~7 min, client world p3-gui-line)
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-p36-gui-test.ps1

# 11. P3.6-6 channel/route dedicated server (no client, ~3 min)
powershell -NoProfile -ExecutionPolicy Bypass -File tools/gui_test/run-p36-server-test.ps1
```

The dedicated-server script runs Leg A (datapack line over RCON + restart + two
SLP pings) and, unless `-SkipSelfTest` is passed, Leg B (a `CHEMICAL_SELFTEST=1`
boot that runs the automated `ProductionLineSelfTest` line and halts itself). It
waits for other Gradle builds in this checkout to be quiet before booting and
never kills other java processes; it stops only the server it started and frees
its own test port.

The line run takes about 10.5 minutes of real client time (25 steps, 630 s in
the recorded run). It always closes the client in its `finally` block, writes
`evidence/line/run.json`, and restores the launcher's `options.txt` /
`servers.dat` from their `*.p3-gui-backup` files; inspect the numbered
screenshots afterwards (the script is deterministic but a missed
right-click/escape shows up in them).

## Scenario coordinates

### P3.4-C ethyl-acetate line (current)

Floor top y=200. All devices are directly adjacent (no pipes): the P3 port
compiler discovers the graph through the block faces. The relative layout is
the same one `ProductionLineSelfTest` uses.

```
feed tank (8,201,-2) --pump (8,201,-3, facing=south)--> heater (9,201,-3)
      ^                                                     |
      |                                               CSTR (9,202,-3)
      |                                                     | south
recycle pump (8,202,-2, facing=east, intake=flash) <-- flash (9,202,-2)
                                                            | up = vapour
                                                   HX (9,203,-2) -> product tank (10,203,-2)

charge: 8000 mL fresh EtOH/AcOH 1:3 + H2SO4 5 g/46 g EtOH in the feed tank,
        3000 mL equilibrium mixture at 80 C in the CSTR (34.8905 mol ethanol total)
/function p3_gui_test:reset_line       # data merge only: contents + settings, block entities kept
/function p3_gui_test:build_line       # rebuild the blocks (only for a broken rig)
```

Stances used by the GUI script (feet position + yaw/pitch, measured on the real
window): CSTR from the east `10.5 200 -2.5 90 -40`; flash from the south
`9.5 200 0.5 180 -20`; HX (stacked above the flash) from the south
`9.5 200 0.5 180 -48`; feed pump from the north `8.5 200 -4.5 0 5`; recycle pump
from the west `7.5 200 -1.5 270 -42`; product tank from the south
`10.5 200 0.5 180 -50`. Since P3.4-D the device screen is 300x176 GUI units
(it was 220x166 before); at 1258x664 its `-`/`+` button centres are client
pixels x=570/614 and the parameter row centres y=226/270/314. The pump
dashboard stays 240x250; its RPM slider is 1-RPM quantised since P3.4-D, and a
synthetic click moves it in ~3.5 RPM steps (client x=430 is about 49 RPM, not
exactly 50).

### P3.3 vessel -> pump -> vessel rig (legacy)

The datapack functions are kept for the historical §5 record:

```
floor top y=200, machines on a stone row at y=201, player at (-0.5, 200, 1.5)
beaker A (-2 201 -2) -> pump (-1 201 -2, facing west = intake) -> tube (0 201 -2) -> beaker B (1 201 -2)
pump 60 RPM, EXTRACT; feed 400 g water
/function p3_gui_test:reset_contents   # reset contents only (keeps block entities)
/function p3_gui_test:build_rig        # rebuild the blocks (only for a broken rig)
```

The pump runs at **60 RPM** on purpose: at 300 RPM the flowsheet plans
1000 mL/s, which needs ~200 kPa of pipe drop while the pump head is 75 kPa, so
the planner gates the design flow to zero and reports `INSUFFICIENT_HEAD`.
60 RPM plans 200 mL/s, which the modelled pump head covers.

## Verified environment limits (kept honest)

- The zh-CN keyboard layout swallows synthetic keystrokes; `launch-client.ps1`
  switches the game window to `en-US` with `WM_INPUTLANGCHANGEREQUEST`. Without
  it chat commands never arrive.
- The first network-aware launch triggered a Windows Security Center firewall
  prompt (hosted by `PickerHost`, class `Shell_SystemDialog`). It is not a
  game window and blocks synthetic clicks; the evidence run dismissed it by
  ending `PickerHost` (the prompt is a Windows notification, not part of the
  game).
- The production client from the `ch-test` instance (Forge **47.4.29**) could
  **not** complete the FML login handshake against the ForgeGradle dev server
  (Forge **47.4.28**): the server sent its 22 registry-sync messages, got no
  client acknowledgement and the client timed out after 30 s
  (`Failed to connect ... Timed out`). The dev-server variant is fixed by
  `build.gradle`/`gradle.properties` (out of scope for this harness), so the
  graphical acceptance run uses a prepared singleplayer world; the dedicated
  server is verified with RCON and protocol-level checks instead. This is
  recorded as *not verified* in the plan, not worked around by faking results.
- A real second graphical client is not available (one offline account, one
  window); `ping-server.ps1` performs two protocol handshakes and
  `manual-two-clients.md` lists the manual steps.
- **P3.4-D (task-30, commit `e66a583`) fixed and §14 re-verified** the three
  client-GUI defects found in the P3.4-C run:
  1. the `ProcessScreen` metrics/diagnostics panel is restored from the update
     tag and is non-empty (CSTR 11 rows, flash 11 rows, HX 8 rows; healthy
     devices deliberately show "no diagnostics", the re-check provokes
     `FLASH_SINGLE_PHASE` by raising the flash pressure and restores it);
  2. parameter rows render their current value (`温度: 80 C`, `压力: 5.7 kPa`,
     `UA: 150 W/K`, ...) and refresh after a `+`/`-` click;
  3. the pump RPM slider is 1-RPM quantised; a pump running at 20 RPM shows
     `Speed 20 RPM` (status line) and `20 RPM` in the slider label.
  Evidence: `evidence/line/reverify/` (27 screenshots + `run.json`), plan §14.
- The harness' synthetic mouse has only 0.5 GUI-pixel resolution at
  `guiScale=2`: the 172-GUI-px slider covers 1200 RPM, i.e. ~3.49 RPM per
  physical pixel, so exactly 20 RPM cannot be hit by a synthetic click (17 or
  21). The 20 RPM re-check therefore uses the scenario-set value and verifies
  both displays; it does not try a 20 -> x -> 20 GUI round trip.
- The client language follows `ch-test/options.txt` (`lang:zh_cn` after the
  harness restores the user's options); `launch-client.ps1` pins a
  `language:en_us` key, but Minecraft reads `lang`, so screenshots can be
  Chinese. Values and units are unaffected.
- **Dedicated-server flowsheet/commit is console-capable since task-35.** The
  commands now accept a player-less command source (console/RCON) and act on the
  level's loaded flowsheet networks; `run-server-line-test-console.ps1` verifies
  `devices=8 / edges=8 / CONVERGED`, `chemical flowsheet commit true` (level-wide
  switch), 150 s of real transport with no client, product tank 0 -> 642.72 g
  (88.78 wt% ethyl acetate), non-catalyst mass 10553.818 -> 10553.740 g
  (drift -0.0778 g), plus restart recovery and two SLP pings — see
  `docs/p3/gui-test-plan.md` §16 and `evidence/server/line2/`. The older
  `run-server-line-test.ps1` / §15 evidence is kept as the historical
  pre-task-35 run where the console was rejected with
  `A player is required to run this command here`.
- **P3.5-6a blockers were fixed and re-checked (see §17).** Task-46 reduced the
  10-stage distillation fixed-step solve P95 from 15.324 ms to **0.448 ms**
  (target <= 2 ms); task-47 fixed the extractor long-run balance via
  `FlowPlanner` (5000 -> 5000 g, drift **0.0 g** instead of -989.5 g). The
  task-47 re-run of `run-p35-server-test.ps1 -SkipSelfTest` is **44 checks /
  0 failed**. The original failing evidence is preserved under
  `evidence/p35/task45-baseline-server/`.
  The dedicated-server RCON `chemical flowsheet` response for six networks is
  over the vanilla 4 KiB packet cap, so `run-p35-server-test.ps1` parses the
  compact `flowsheet devices`/`report` views instead.
- **P3.6 channel table is GUI-only (see §18).** `VesselBlockEntity` sends the
  channel names/rates/cumulative/activity/conditions in the client update tag;
  `data get`/RCON exposes only the vessel contents and `active` reaction, not the
  channel table. `run-p36-server-test.ps1` therefore verifies routes, vessel
  products and SLP, and states this boundary explicitly. The RouteScreen/command
  also shows `Double.MAX_VALUE`-sized upper bounds (e.g. `200-1.797e308 C`) for
  conditions without an upper limit — an observed UI/data formatting defect.
- Another agent may run `gradlew test/compileJava` in the same checkout; a
  concurrent `clean` can remove dev classes under a running `runServer`. The
  dedicated-server script waits for a 30 s quiet window before each boot, but
  the environment is shared, so a failed boot during a concurrent `clean` must
  be re-run (the committed evidence is a successful quiet-window run). Do not
  kill the other build's java processes.
- All GUI coordinates assume the 1280x720 outer window / 1258x664 client area
  with `guiScale=2` pinned by `launch-client.ps1`; re-measure them if that
  changes. Only one client may run at a time; the line scripts always close it
  in `finally` and restore `options.txt` / `servers.dat` from their
  `*.p3-gui-backup` files.
