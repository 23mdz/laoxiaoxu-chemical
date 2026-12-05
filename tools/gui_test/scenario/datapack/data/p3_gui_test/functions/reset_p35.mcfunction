# P3.5 rig charge/settings - data merge only (keeps block entities and an
# already-compiled flowsheet).  Values mirror P35DevicesSelfTest and
# DistillationDeviceSelfTest (see gen_p35_datapack.py).
# PFR line (three 46.07/60.05/5.00208 g-per-mol species, 118.35 mL/mol)
data merge block 26 201 0 {container:{capacity:10000,temperature:80.000,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"ethanol",mass:1167.807,purity:1.0,dissolved:0b,ground:0b},{id:"acetic_acid",mass:1522.180,purity:1.0,dissolved:0b,ground:0b},{id:"sulfuric_acid",mass:126.795,purity:1.0,dissolved:0b,ground:0b}]}}
data merge block 27 201 0 {speed_rpm:60,tank:{capacity:2000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 28 201 0 {container:{capacity:3000,temperature:80.000,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"ethanol",mass:311.415,purity:1.0,dissolved:0b,ground:0b},{id:"acetic_acid",mass:405.915,purity:1.0,dissolved:0b,ground:0b},{id:"sulfuric_acid",mass:33.812,purity:1.0,dissolved:0b,ground:0b}]},settings:{target_temperature_c:80.0,pressure_pa:101325.0,heat_duty_w:0.0,ua_w_per_k:0.0,coolant_temperature_c:20.0,coolant_flow_lps:0.0,controller_max_w:0.0,segment_count:20.0,stages:0.0,extract_k:0.0,evaporation_g_per_s:0.0,stage_count:0.0,feed_stage:0.0,reflux_ratio:0.0,distillate_flow_mol_s:0.0,condenser_temperature_c:0.0,condenser_total:0.0}}
data merge block 29 201 0 {container:{capacity:10000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
# extractor line
data merge block 26 201 4 {container:{capacity:10000,temperature:25.000,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"water",mass:900.000,purity:1.0,dissolved:0b,ground:0b},{id:"acetic_acid",mass:100.000,purity:1.0,dissolved:0b,ground:0b}]}}
data merge block 27 201 4 {speed_rpm:60,tank:{capacity:2000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 28 201 4 {solute:"acetic_acid",container:{capacity:4000,temperature:25.000,pressureBoostKpa:0.0,sealed:0b,contents:[]},settings:{target_temperature_c:25.0,pressure_pa:101325.0,heat_duty_w:0.0,ua_w_per_k:0.0,coolant_temperature_c:20.0,coolant_flow_lps:0.0,controller_max_w:0.0,segment_count:0.0,stages:3.0,extract_k:6.0,evaporation_g_per_s:0.0,stage_count:0.0,feed_stage:0.0,reflux_ratio:0.0,distillate_flow_mol_s:0.0,condenser_temperature_c:0.0,condenser_total:0.0}}
data merge block 29 201 4 {container:{capacity:10000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 28 200 4 {container:{capacity:10000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 28 202 3 {container:{capacity:10000,temperature:25.000,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"ethyl_acetate",mass:4000.000,purity:1.0,dissolved:0b,ground:0b}]}}
data merge block 28 202 4 {speed_rpm:60,tank:{capacity:2000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
# crystalliser line
data merge block 26 201 8 {container:{capacity:10000,temperature:80.000,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"water",mass:1000.000,purity:1.0,dissolved:0b,ground:0b},{id:"potassium_nitrate",mass:900.000,purity:1.0,dissolved:0b,ground:0b}]}}
data merge block 27 201 8 {speed_rpm:60,tank:{capacity:2000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 28 201 8 {container:{capacity:4000,temperature:10.000,pressureBoostKpa:0.0,sealed:0b,contents:[]},settings:{target_temperature_c:10.0,pressure_pa:101325.0,heat_duty_w:0.0,ua_w_per_k:0.0,coolant_temperature_c:20.0,coolant_flow_lps:0.0,controller_max_w:0.0,segment_count:0.0,stages:0.0,extract_k:0.0,evaporation_g_per_s:0.0,stage_count:0.0,feed_stage:0.0,reflux_ratio:0.0,distillate_flow_mol_s:0.0,condenser_temperature_c:0.0,condenser_total:0.0}}
data merge block 29 201 8 {container:{capacity:10000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 28 200 8 {container:{capacity:10000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
# dryer line
data merge block 26 201 12 {container:{capacity:10000,temperature:30.000,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"water",mass:700.000,purity:1.0,dissolved:0b,ground:0b},{id:"sodium_chloride",mass:300.000,purity:1.0,dissolved:0b,ground:0b}]}}
data merge block 27 201 12 {speed_rpm:20,tank:{capacity:2000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 28 201 12 {container:{capacity:2000,temperature:30.000,pressureBoostKpa:0.0,sealed:0b,contents:[]},settings:{target_temperature_c:25.0,pressure_pa:101325.0,heat_duty_w:120000.0,ua_w_per_k:0.0,coolant_temperature_c:20.0,coolant_flow_lps:0.0,controller_max_w:0.0,segment_count:0.0,stages:0.0,extract_k:0.0,evaporation_g_per_s:0.0,stage_count:0.0,feed_stage:0.0,reflux_ratio:0.0,distillate_flow_mol_s:0.0,condenser_temperature_c:0.0,condenser_total:0.0}}
data merge block 29 201 12 {container:{capacity:10000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
# distillation column: ethanol 12 mol / water 28 mol feed at the 1 atm bubble point
data merge block 26 201 16 {container:{capacity:10000,temperature:81.722,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"ethanol",mass:552.840,purity:1.0,dissolved:0b,ground:0b},{id:"water",mass:504.560,purity:1.0,dissolved:0b,ground:0b}]}}
data merge block 27 201 16 {speed_rpm:15,tank:{capacity:2000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 28 201 16 {container:{capacity:6000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[{id:"water",mass:3000.000,purity:1.0,dissolved:0b,ground:0b}]},settings:{target_temperature_c:25.0,pressure_pa:101325.0,heat_duty_w:0.0,ua_w_per_k:0.0,coolant_temperature_c:20.0,coolant_flow_lps:0.0,controller_max_w:0.0,segment_count:0.0,stages:0.0,extract_k:0.0,evaporation_g_per_s:0.0,stage_count:10.0,feed_stage:5.0,reflux_ratio:2.0,distillate_flow_mol_s:0.154,condenser_temperature_c:25.0,condenser_total:1.0}}
data merge block 28 202 16 {container:{capacity:10000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
data merge block 28 200 16 {container:{capacity:10000,temperature:20.000,pressureBoostKpa:0.0,sealed:0b,contents:[]}}
