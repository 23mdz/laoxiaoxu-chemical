# Fresh "feed vessel -> pump -> connecting tube -> product vessel" rig.
# Layout (world coords):
#   floor top y=200, player walks there; machines sit at y=201 on a stone row,
#   so a player standing on the floor looks straight into them.
#   beaker A (-2 201 -2)  ->  pump (-1 201 -2, facing west = intake side)
#   ->  connecting tube (0 201 -2)  ->  beaker B (1 201 -2)
# Call manually to reset after a run:  /function p3_gui_test:build_rig
fill -6 199 -5 6 199 5 minecraft:stone_bricks replace
fill -6 200 -5 6 203 5 minecraft:air replace
fill -3 200 -2 2 200 -2 minecraft:stone_bricks replace
# placement order matters: the last neighbour placed refreshes the tube arms
setblock -2 201 -2 chemical:beaker replace
setblock -1 201 -2 chemical:pump[facing=west,extract=true] replace
setblock 0 201 -2 chemical:connecting_tube replace
setblock 1 201 -2 chemical:beaker replace
# 400 g water in the feed vessel, empty pump tank / pipe buffer / product vessel.
# NOTE: container "temperature" is stored in degrees Celsius, not Kelvin.
# The pump runs at 60 RPM: the flowsheet pumps 200 mL/s there and the pump head
# (15 kPa) covers the modelled pipe drop, while 300 RPM plans 1000 mL/s which
# needs ~200 kPa and is gated as INSUFFICIENT_HEAD.
data merge block -2 201 -2 {container:{capacity:500,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"water",mass:400.0,purity:1.0,dissolved:0b,ground:0b}]}}
data merge block -1 201 -2 {speed_rpm:60}
data merge block -1 201 -2 {tank:{capacity:2000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 0 201 -2 {buffer:{capacity:250,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 1 201 -2 {container:{capacity:500,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
