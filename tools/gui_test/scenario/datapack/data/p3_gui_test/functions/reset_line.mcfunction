# P3.4-C line charge and parameters - data merge only, NEVER setblock.
# Rebuilding the blocks would replace the block entities and stale the device
# references of an already-compiled flowsheet.
#
# Charge basis (identical to ProductionLineSelfTest, see line_charge.py):
#   feed tank 8000 mL fresh mixture, acidPerEthanol = 3.0,
#              H2SO4 = 5 g per 46 g ethanol -> 33.933 mol ethanol
#   CSTR      3000 mL equilibrium mixture at 80 C -> x(ethanol) = 0.92475
#              (the state a running plant is in; a flash of the fresh mixture
#               would be single phase and the line would never start)
# Temperatures are stored in degrees Celsius, pressures in Pa.
#
# GUI-tunable settings (per ProcessMenu button map):
#   CSTR target 80 C / controller 50 kW      (buttons -/+ 5 C)
#   heater duty 5000 W                       (buttons -/+ 500 W)
#   flash 20 C, 5.7 kPa vacuum               (buttons -/+ 5 C, -/+ 5 kPa)
#   HX UA 150 W/K, coolant 5 C, 1.0 L/s      (buttons -/+ 50 W/K, 5 C, 0.1 L/s)
#   feed pump 20 RPM (validated hydraulic window, see README)
data merge block 8 201 -2 {container:{capacity:10000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"ethanol",mass:1563.313,purity:1.0,dissolved:0b,ground:0b},{id:"acetic_acid",mass:6113.107,purity:1.0,dissolved:0b,ground:0b},{id:"sulfuric_acid",mass:361.760,purity:1.0,dissolved:0b,ground:0b}]}}
data merge block 8 201 -3 {speed_rpm:20,tank:{capacity:2000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 9 201 -3 {container:{capacity:1000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]},settings:{target_temperature_c:25.0,pressure_pa:101325.0,heat_duty_w:5000.0,ua_w_per_k:0.0,coolant_temperature_c:20.0,coolant_flow_lps:0.0,controller_max_w:0.0}}
data merge block 9 202 -3 {container:{capacity:4000,temperature:80.0,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"ethanol",mass:44.093,purity:1.0,dissolved:0b,ground:0b},{id:"acetic_acid",mass:1585.018,purity:1.0,dissolved:0b,ground:0b},{id:"ethyl_acetate",mass:1036.338,purity:1.0,dissolved:0b,ground:0b},{id:"water",mass:211.949,purity:1.0,dissolved:0b,ground:0b},{id:"sulfuric_acid",mass:135.595,purity:1.0,dissolved:0b,ground:0b}]},settings:{target_temperature_c:80.0,pressure_pa:101325.0,heat_duty_w:0.0,ua_w_per_k:0.0,coolant_temperature_c:20.0,coolant_flow_lps:0.0,controller_max_w:50000.0}}
data merge block 9 202 -2 {container:{capacity:2000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]},settings:{target_temperature_c:20.0,pressure_pa:5700.0,heat_duty_w:0.0,ua_w_per_k:0.0,coolant_temperature_c:20.0,coolant_flow_lps:0.0,controller_max_w:0.0}}
data merge block 8 202 -2 {speed_rpm:60,tank:{capacity:2000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 9 203 -2 {container:{capacity:1000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]},settings:{target_temperature_c:25.0,pressure_pa:101325.0,heat_duty_w:0.0,ua_w_per_k:150.0,coolant_temperature_c:5.0,coolant_flow_lps:1.0,controller_max_w:0.0}}
data merge block 10 203 -2 {container:{capacity:10000,temperature:20.0,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
