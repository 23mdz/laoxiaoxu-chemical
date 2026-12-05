# P3.9 dual-client evidence — real game windows (2026-12-05, server 127.0.0.1:25581)

Two real Forge 1.20.1 game clients (`laoxiaoxu`, `p3client2`) were joined to the
running dedicated server on `127.0.0.1:25581` (RCON `25591`, password
`p3guittest`) and the real Windows desktop was captured with
`System.Drawing.CopyFromScreen`. The clients are the actual game windows
(`Minecraft* Forge 1.20.1 - 多人游戏（第三方服务器）`), not the HMCL account
dialog and not a crash dialog.

## Validity of the screenshots

- **`01-two-clients.png` (20:11:10) and `02-two-clients-after-reconnect.png`
  (20:12:38) are NOT valid two-client screenshots** — they show the HMCL
  account/crash dialog. Do not cite them as GUI evidence.
- The valid evidence captured in this run is
  `02-two-clients-real.png` (+ `-crop`), `03-after-disconnect-p3client2.png`
  (+ `-crop`) and `04-after-reconnect-p3client2.png` (+ `-crop`).

## Evidence files

| File | Time | `list` at capture | Content |
| --- | --- | --- | --- |
| `02-two-clients-real.png` / `-crop` | 2026-12-05 21:33:28 | **2/8** `laoxiaoxu, p3client2` | Full 2560x1600 desktop; both Windows tiled side by side at 1280x776: left `laoxiaoxu` in-game (dark, ESC menu open), right `p3client2` in-game world view with hotbar/crosshair. Window titles `Minecraft* Forge 1.20.1 - 多人游戏（第三方服务器）` on both. |
| `03-after-disconnect-p3client2.png` / `-crop` | 2026-12-05 21:33:53 | **1/8** `laoxiaoxu` | `p3client2` client killed; its window is gone; the remaining real window shows the in-game chat line `p3client2 退出了游戏`. |
| `04-after-reconnect-p3client2.png` / `-crop` | 2026-12-05 21:34:25 | **2/8** `laoxiaoxu, p3client2` | `p3client2` relaunched from the copied launch script and rejoined; both game windows side by side again; chat shows `p3client2 加入了游戏` on the left client. |
| `server-console.log` | 21:28–21:34 | — | RCON transcript (timestamps + every `list` result + kill/launch actions) plus the authoritative server-side excerpt from `run/logs/latest.log` (joined / lost connection / left the game). |
| `server-console-25579.log` | 20:11–20:12 | — | Earlier `25579` server console log, kept for the earlier claims (not the 25581 run). This filename is new; the content was restored from git `HEAD` (`83b760a`) because this task overwrote `server-console.log` for the 25581 run. The overwritten working copy may have had a few extra tail lines after 20:12:32 that are not in the commit; the join/lost-connection lines used by the docs are present. |
| `launch/launch-laoxiaoxu.bat`, `launch/launch-p3client2.bat` | 21:28 | — | Copies of `tools/logs/launch-game.bat` with `--username` / `--uuid` / `--quickPlayMultiplayer 127.0.0.1:25581` substituted, used to (re)launch the real clients. |

Every screenshot is a real full-desktop capture (2560x1600 physical, 150% DPI);
the `-crop` variant is only the top 2560x800 band of the same capture.

## Sequence (all times 2026-12-05)

1. **Start state**: RCON `list` = `1/8` — only `p3client2` online; the
   `laoxiaoxu` client that had been started at 21:25:15 was stuck (its login was
   dropped at `21:26:03 ... name=laoxiaoxu ... lost connection: Disconnected`).
2. **Recover second client**: killed the stuck `laoxiaoxu` `javaw` (CIM match on
   `--username laoxiaoxu`, PID 10420) and relaunched it with
   `launch/launch-laoxiaoxu.bat` (quickPlay). Server log
   `21:28:55 laoxiaoxu joined the game`; `list` = `2/8`
   (`2 of a max of 8 players online: p3client2, laoxiaoxu`).
3. **Real two-client screenshot**: both windows moved with `MoveWindow` to
   (0,0) and (1280,0) at 1280x776, raised, desktop captured — `02-two-clients-real.png`.
4. **Incident (recorded honestly)**: at `21:32:02` both `javaw` clients crashed
   simultaneously with `EXCEPTION_ACCESS_VIOLATION` in `glfw.dll`
   (`hs_err_pid45508.log`, `hs_err_pid43484.log` in
   `D:\hmcl\.minecraft\versions\ch-test`, 21:32:02). No client crash report was
   produced by the mod itself, and the server stayed up (`list` = `0/8` at
   21:32:47). The crash happened while this task was doing window/input
   automation on the two GLFW windows, so the native GLFW crash is attributed to
   that automation, not to the Chemical mod. Both clients were relaunched
   (21:32:47 / 21:32:55), server log `21:33:07 laoxiaoxu joined`,
   `21:33:16 p3client2 joined`, `list` = `2/8` at 21:33:20.
5. **Disconnect test**: `Stop-Process` on the `javaw` whose command line matches
   `--username p3client2` (PID 37704) at 21:33:45; `list` = `1/8` at 21:33:50;
   server log `21:33:46 p3client2 lost connection` / `left the game`; screenshot
   `03-after-disconnect-p3client2.png` (remaining window shows
   `p3client2 退出了游戏`).
6. **Reconnect test**: relaunched the real client with
   `launch/launch-p3client2.bat` (username `p3client2`, uuid
   `6f0e7d9a-2c1b-4a3d-8f5e-9b7c1d2e3f40`, `--quickPlayMultiplayer
   127.0.0.1:25581`) at 21:33:57; server log `21:34:16 p3client2 joined the
   game`; `list` = `2/8` at 21:34:18 and at 21:34:25 during the screenshot;
   `04-after-reconnect-p3client2.png`.
7. **Later state**: the soak server was stopped at `21:34:31` by an external RCON
   `stop` (server log `[Rcon: Stopping the server]` → `Stopping server`, ports
   25581/25591 closed). This task only ever sent `list` on RCON and did not stop
   it; all evidence above was captured while the server was running.

## Note about the pause menu in the screenshots

The client profile (`D:\hmcl\.minecraft\versions\ch-test\options.txt`) has
`pauseOnLostFocus:true`, so the *unfocused* window shows the in-game ESC menu
(`游戏菜单` with `回到游戏` / `断开连接`). That menu is still in-game evidence: the
same window shows the live world/HUD/chat, and `断开连接` only exists inside a
multiplayer session. The focused window (`p3client2`) shows the plain world view.
`guiScale:0`, `fullscreen:false`.

## What this proves / does not prove

- Proves: two real game clients were simultaneously online on the same dedicated
  server (`list` 2/8), each rendered in its own real window; disconnecting one
  dropped the count to 1/8 and its leave message was visible in the other
  client; reconnecting restored 2/8.
- Not covered: block-level mutation visible to both clients (no block was placed
  by a client during this capture), chunk unload/reload while both are online,
  and inventory/GUI content comparison between the two clients.
