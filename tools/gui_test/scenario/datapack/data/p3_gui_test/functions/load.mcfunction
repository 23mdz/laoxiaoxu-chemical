# P3.4-C GUI / dedicated-server scenario: idempotent world setup for the
# ethyl-acetate production line (8 blocks, 6 process-device kinds + 2 pumps).
# The rig is only built when the feed tank block is missing, so a world restart
# (save/reload persistence check) does NOT reset the apparatus or its charge.
forceload add -32 -32 32 32
gamerule spawnRadius 0
gamerule doMobSpawning false
gamerule doDaylightCycle false
gamerule doWeatherCycle false
gamerule keepInventory true
gamerule randomTickSpeed 0
gamerule doFireTick false
time set noon
setworldspawn 9 200 1
execute unless block 8 201 -2 chemical:process_tank run function p3_gui_test:build_line
