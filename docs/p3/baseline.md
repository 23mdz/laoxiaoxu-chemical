# P3 baseline (1.34.0)

- Commit: 99069e6 (1.34.0: ODE-only reaction engine, P2 industrial simulation)
- Version: 1.34.0 / Forge 1.20.1-47.4.28 / Java 17
- JAR: release/chemical-1.34.0.jar (980267 bytes), SHA256 42681B91C2750F5B89F718536DE0382F1413D3A8D0E486E8EC237288B35DA4F8 (not tracked in git)
- Headless: SELFTEST 655 checks + 29 walkthroughs, 0 FAIL; JUnit 38
- Client: 19 render checks (main menu; guide/redstone screens)
- Data: 182 substances, 123 reactions (116 ODE + 7 unit operations), 99 apparatus, 15 recipes, 9 advancements
- Performance (1.34.0, existing docs): single network 1.32 us; 20 reactors 21.79 us/tick/reactor
- Known limits: gas activity basis, gas-volume dilution; no VLE/Holdup/flowsheet yet (P3 scope)