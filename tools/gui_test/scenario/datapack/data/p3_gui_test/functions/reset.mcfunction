# Resets the P3 GUI scenario contents and re-applies the view position:
#   /function p3_gui_test:reset
# Block entities are kept, so a running flowsheet keeps its device references.
function p3_gui_test:reset_contents
execute as @a run tp @s -0.5 200 1.5 180 0
