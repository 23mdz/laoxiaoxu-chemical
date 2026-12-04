# One-time per-player setup: stand in front of the line, looking at the flash
# drum (the flowsheet commands use the crosshair to pick the network).
# yaw 180 = facing north (-Z); pitch -14 = slightly up towards the flash drum
# centre at (9.5, 202.5, -2) from eye height 201.62 -> 3.5 blocks away.
tp @s 9.5 200 1.5 180 -14
clear @s
give @s chemical:config_wand
tag @s add p3_gui_ready
title @s title {"text":"P3.4-C ethyl-acetate line ready","color":"green"}
title @s subtitle {"text":"right-click the machines with the config wand / empty hand"}
