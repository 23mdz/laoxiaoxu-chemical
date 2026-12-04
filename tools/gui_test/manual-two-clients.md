# Two-client acceptance checklist (manual)

The P3.3 flowsheet/server work must also be verified with **two real clients**
connected at the same time: both must see the same server-authoritative
apparatus state, and `/chemical flowsheet` must report the same network for
both players.

This environment cannot automate it:

- the only configured Minecraft account is `laoxiaoxu` (offline instance
  `D:\hmcl\.minecraft\versions\ch-test`); two logins with the same account
  cannot be online at once, and a second account/instance does not exist;
- the automated GUI driver (`tools/gui_test/gui-driver.ps1`) drives exactly one
  foreground window.

What *is* automated instead: `tools/gui_test/ping-server.ps1` performs two
protocol-level client handshakes (Server List Ping) against the running
dedicated server, which proves the server accepts additional connections and
reports its authoritative player list. Record its output in
`tools/gui_test/evidence/server/slp-pings.json`.

## Manual acceptance checklist

Preconditions: dedicated server running (`tools/gui_test/start-server.ps1`),
scenario reset on it (`/function p3_gui_test:reset`), client A at the pump
(`/chemical flowsheet` visible in chat).

| # | Step | Expected result | Pass/Fail |
| --- | --- | --- | --- |
| 1 | Client A joins `127.0.0.1:25565` | spawns at the pump rig, sees "P3 GUI scenario ready" title | |
| 2 | Client A runs `/chemical flowsheet` | compiled flowsheet for the 4-device / 3-edge network; status `CONVERGED` or `OBSERVE` | |
| 3 | Client B joins the same server with a second account/instance | client A sees the join message; `/data get entity <B> Pos` shows the rig position | |
| 4 | Client A runs `/chemical flowsheet commit true` while looking at the pump | "flowsheet commit mode ON" | |
| 5 | Client A and B both look at the pump, each runs `/chemical flowsheet report` | identical device/edge counts and simulated step count | |
| 6 | Client B runs `/chemical stream` | same edge names, mol/s and T/P as client A (server-authoritative stream table) | |
| 7 | Client A opens the pump dashboard (config wand right-click) and client B opens it too | both show the same tank level / RPM / redstone level | |
| 8 | Client B fills the feed vessel while A watches the dashboard | A's open dashboard updates (block-entity update tag, not client prediction) | |
| 9 | Client B disconnects, client A keeps the dashboard open | A's values keep updating; server keeps ticking the network while B is offline | |
| 10 | Client B reconnects | B sees the same holdup as A (single authoritative state, no client save involved) | |

Notes:

- `/chemical flowsheet` needs a **player** command source; it cannot be run from
  the server console (automated check in `tools/gui_test/run-server-test.ps1`).
- Both clients must run the same Chemical build (the jar copied by
  `tools/gui_test/launch-client.ps1`); a version mismatch shows a mod-list
  mismatch screen and is *not* a server bug.
