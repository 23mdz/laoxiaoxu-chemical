# P3.9 dual-client evidence (real clients)

- Server: dedicated 6-network/33-device clean soak, 127.0.0.1:25579, online-mode=false.
- Client A: laoxiaoxu (HMCL instance ch-test), Client B: p3client2 (offline account created via HMCL, UUID 6f0e7d9a-2c1b-4a3d-8f5e-9b7c1d2e3f40).
- Both joined: server log 'p3client2 joined the game', 'laoxiaoxu joined the game'; list = 2/8.
- Server-authoritative flowsheet at the same time: 6 networks/33 devices, all CONVERGED, mode=COMMIT, step 853/sim 426.5 s.
- Disconnect test: killed p3client2 -> list = 1/8 (laoxiaoxu), server logged 'p3client2 lost connection'.
- Reconnect test: relaunched p3client2 -> joined again, list = 2/8.
- Screenshots: 01-two-clients.png, 02-two-clients-after-reconnect.png; full server console: server-console.log.
- Remaining unverified: block-level mutation visible to both clients (both were at the same spawn; no interaction performed), chunk unload/reload while both online.