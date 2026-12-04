# One-time per-player setup: put the player in front of the pump, looking at it.
# yaw 180 = facing north (-Z); pitch 0 = horizontal. The rig machines sit one
# block above the walking floor, so the crosshair (eye height 1.62) hits them.
execute as @a[tag=!p3_gui_ready] run function p3_gui_test:init_player
