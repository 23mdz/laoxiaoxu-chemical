# P3.3-E GUI / dedicated-server scenario: idempotent world setup.
# The rig is only built when the feed vessel has no container data yet, so a
# server restart (save/reload persistence check) does NOT reset the apparatus.
forceload add -32 -32 32 32
gamerule spawnRadius 0
gamerule doMobSpawning false
gamerule doDaylightCycle false
gamerule doWeatherCycle false
gamerule keepInventory true
gamerule randomTickSpeed 0
gamerule doFireTick false
time set noon
setworldspawn 0 200 2
execute unless data block -2 201 -2 container run function p3_gui_test:build_rig
