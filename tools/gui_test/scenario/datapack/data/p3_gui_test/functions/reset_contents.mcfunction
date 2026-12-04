# Resets the P3 GUI scenario for a clean rerun WITHOUT touching the block
# entities (recreating them would invalidate the already-compiled flowsheet and
# temporarily disconnect the device models from the world containers).
# The pump runs at the flowsheet-friendly 60 RPM; see EdgeHydraulics: at
# 300 RPM the planned 1000 mL/s needs ~200 kPa of pipe drop while the pump head
# is 75 kPa, so the planner gates the flow to zero and reports INSUFFICIENT_HEAD.
data merge block -2 201 -2 {container:{capacity:500,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"water",mass:400.0,purity:1.0,dissolved:0b,ground:0b}]}}
data merge block -1 201 -2 {speed_rpm:60}
data merge block -1 201 -2 {tank:{capacity:2000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 0 201 -2 {buffer:{capacity:250,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 1 201 -2 {container:{capacity:500,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
