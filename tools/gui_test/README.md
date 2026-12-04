# tools/gui_test - Chemical P3 GUI / dedicated-server acceptance tooling

Repeatable harness for the P3.3 flowsheet work and the P3.4-C ethyl-acetate
production line: a real Minecraft client driven by synthetic mouse/keyboard
input, plus an isolated dedicated server driven over RCON. Nothing here changes
game code, data or the player's survival save.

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
```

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
`10.5 200 0.5 180 -50`. The device screens are 220x166 GUI units, the pump
dashboard 240x250; the `-`/`+` buttons are at client pixels (650/694, 236/280/324)
for parameter rows 0/1/2 and the pump RPM slider maps client x=430 to 50 RPM
(180 px wide, `guiScale=2`).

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
- **The process-device screen (`ProcessScreen`) metrics/diagnostics panel is
  empty on the client** even though the block entity publishes them: the sync
  tag carries `metrics`/`diagnostics` but `ContinuousProcessBlockEntity.load()`
  only restores `container`/`settings`/`status`. The GUI therefore shows the
  title and `Status: ...` only; every reading in the line acceptance comes from
  `/data get`, `/chemical stream` or the saved region NBT. Fixing this needs a
  Java change and is out of scope for the harness.
- The `-`/`+` parameter rows do not render the current value; a click is
  verified with `data get block <pos> settings` afterwards.
- The pump dashboard RPM slider quantises to 50 RPM steps. A pump actually
  running at 20 RPM opens with the slider label `Speed 0 RPM` (the status line
  above it still shows `Speed 20 RPM`); a slider click sends the quantised value
  (50 RPM at client x=430 on the 1280x720/guiScale=2 window).
- All GUI coordinates assume the 1280x720 outer window / 1258x664 client area
  with `guiScale=2` pinned by `launch-client.ps1`; re-measure them if that
  changes. Only one client may run at a time; the line script always closes it
  in `finally`.
