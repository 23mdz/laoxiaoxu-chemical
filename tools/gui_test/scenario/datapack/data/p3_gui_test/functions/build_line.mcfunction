# P3.4-C ethyl-acetate production line scenario (real-GUI acceptance world).
#
# Layout (world coords). Floor top y=200, all devices are directly adjacent so
# the P3 apparatus/port compiler discovers the topology without pipes; the
# relative layout is exactly the one ProductionLineSelfTest uses:
#
#   feed tank (8,201,-2) --pump (8,201,-3,facing=south)--> heater (9,201,-3)
#        ^                                                       |
#        |                                                     CSTR (9,202,-3)
#        |                                                       | south
#   recycle pump (8,202,-2,facing=east,intake=flash) <--- flash (9,202,-2)
#                                                                 | up (vapour)
#                                                        HX (9,203,-2) --> product tank (10,203,-2)
#
# Call manually only when the rig is broken:  /function p3_gui_test:build_line
# The normal reset is p3_gui_test:reset_line (data merge only, block entities
# are kept so an already-compiled flowsheet keeps its device references).
#
# The old P3.3 vessel->pump->vessel rig (build_rig.mcfunction) is cleared here
# so the acceptance world only shows the production line.
fill -8 200 -8 6 206 6 minecraft:air replace
fill 6 200 -5 12 206 1 minecraft:air replace
fill -8 199 -8 12 199 6 minecraft:stone_bricks replace
# placement order: process blocks last so their port tables see the neighbours
setblock 8 201 -2 chemical:process_tank replace
setblock 8 201 -3 chemical:pump[facing=south,extract=true] replace
setblock 9 201 -3 chemical:process_heater replace
setblock 9 203 -2 chemical:heat_exchanger replace
setblock 10 203 -2 chemical:process_tank replace
setblock 9 202 -2 chemical:flash_drum replace
setblock 9 202 -3 chemical:cstr_reactor replace
setblock 8 202 -2 chemical:pump[facing=east,extract=true] replace
function p3_gui_test:reset_line
