# tools/gui_test - Chemical P3 GUI / dedicated-server acceptance tooling

Repeatable harness for the P3.3 flowsheet work: a real Minecraft client driven
by synthetic mouse/keyboard input, plus an isolated dedicated server driven over
RCON. Nothing here changes game code, data or the player's survival save.

## What the harness can do

| Script | Purpose |
| --- | --- |
| `prepare-server.ps1` | creates the isolated dedicated-server level `run/p3_gui_server` with the scenario datapack, test `server.properties`, RCON on 25575 (backs up `run/server.properties`, `run/ops.json`) |
| `start-server.ps1` | starts `gradlew runServer`, waits for `Done (` and RCON; `-KeepAlive` blocks until the server is stopped |
| `rcon.ps1` | minimal Source-RCON client (dot-source for `Connect-Rcon` / `Send-RconCommand`, or run with `-Command`) |
| `run-server-test.ps1` | automated dedicated-server acceptance: content reload, scenario rig, server-authoritative pump transport with **zero clients**, player-source command limitation, save + restart persistence (all hard checks); plus a best-effort two-client SLP probe. Writes `evidence/server/` |
| `prepare-client-world.ps1` | copies the generated test world into the HMCL `ch-test` instance (`saves/p3-gui-test`) and enables cheats (`patch-world-cheats.py`) |
| `launch-client.ps1` | installs the current `build/libs/chemical-1.34.0.jar` into the `ch-test` instance, pins render options, pre-registers the server in `servers.dat`, generates the launch `.bat` (`make-client-launch.py`) and starts the client |
| `run-gui-test.ps1` | scripted real-client GUI run: enter world, read flowsheet, `commit true`, reset rig, watch 400 g water move, open pump dashboard, save & quit, re-enter and verify persistence. Screenshots in `evidence/client/scripted/` |
| `gui-driver.ps1` | window discovery, focus, DPI-aware screenshots, absolute clicks, keyboard text (en-US layout workaround), chat commands |
| `stop-client.ps1` | graceful window close (`WM_CLOSE`), force-stop after a timeout |
| `ping-server.ps1` | protocol-level simulated client (Server List Ping, protocol 763) for the two-client check |
| `manual-two-clients.md` | manual acceptance checklist for two real clients |
| `scenario/datapack/` | the scenario: 400 g water in a beaker -> pump (60 RPM, EXTRACT) -> connecting tube -> product beaker, one-command reset |

## Quick start

```powershell
# 1. dedicated server + world scenario (generates the world on first boot)
powershell -File tools/gui_test/prepare-server.ps1 -Fresh
powershell -File tools/gui_test/start-server.ps1          # second console; stop with:
powershell -File tools/gui_test/rcon.ps1 -Command "stop"

# 2. automated dedicated-server acceptance (self-contained, starts/stops the server)
powershell -File tools/gui_test/run-server-test.ps1

# 3. real GUI client run
.\gradlew.bat jar
powershell -File tools/gui_test/prepare-client-world.ps1 -Force
powershell -File tools/gui_test/run-gui-test.ps1
```

## Scenario coordinates

The datapack builds the rig at world spawn, above the walking floor:

```
floor top y=200, machines on a stone row at y=201, player at (-0.5, 200, 1.5)
beaker A (-2 201 -2) -> pump (-1 201 -2, facing west = intake) -> tube (0 201 -2) -> beaker B (1 201 -2)
pump 60 RPM, EXTRACT; feed 400 g water
/function p3_gui_test:reset        # reset contents only (keeps block entities)
/function p3_gui_test:build_rig    # rebuild the blocks (only for a broken rig)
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
