# P2 数据迁移报告：legacy duration → ODE kinetics

生成工具：`tools/migrate_legacy_ode.py`（`--write/--recompute/--catalysts/--report`，全部幂等，可重复生成）。
数据目录：`src/main/resources/data/chemical/reactions/*.json`。

P2-A2 变更：k0 时间基准由 0.05 修正为 **0.5 s/engine tick**（`--recompute` 覆盖 105 条）；给 34 个催化剂条目写入显式失活参数；pseudo 反应保持 `solver="ode"`、审计白名单。

## 统计

- 反应总数：**123**（op:none 116，单元操作 op≠none 7）
- op:none 且 `solver="ode"`：**116/116**
- k0 时间基准：**0.5 s/engine tick**（`OdeReactionAdapter.DT_SECONDS`）；`--recompute` 覆盖 **105** 条
- 迁移前已 ODE、脚本跳过：**11**
- 单元操作跳过：**7**
- pseudo（纯消耗型、无 outputs、审计白名单）：**2**（evaporate_water, dry_contents）
- 催化剂显式失活参数：**34** 个催化剂条目 / **34** 条反应（声明 `catalysts` 的反应 **35** 条）
- 需人工复核：**47**

## 迁移规则

- `solver`：`"ode"`；
- `order`：`min(3, 输入物种数)`，至少 1（已有值保留）；
- `rate_constant_per_s`：`-ln(0.05) / (duration_ticks × 0.5)`（P2-A2 修正：内核每 engine tick 积分 0.5 s，即 `OdeReactionAdapter.DT_SECONDS`；95% 转化时间原来快 10 倍），`duration_ticks` 缺省 200（`--recompute` 覆盖重算）；
- `activation_energy_kj_per_mol` / `enthalpy_kj_per_mol`：按类别关键词表（已有值保留）；
- 可逆反应保留数据里的 `reversible` / `keq`（`equilibrium_constant` 兼容）；
- 催化剂显式失活：`deactivation_rate_per_s` 1e-6（酸催化 2e-6）、`deactivation_energy_kj_per_mol` 80、`rate_order` 1；
- 纯消耗型 pseudo 反应（`evaporate_water`/`dry_contents`）保持 `solver="ode"`，无 outputs，内核支持空产物 ODE，审计白名单；
- `ester_hydrolysis_acid` 已删除：酸水解由可逆 `esterification` 的逆反应表达。

类别关键词表（按 id / name_en / name_zh 顺序匹配，首个命中生效）：

| 类别 | 关键词 | Ea (kJ/mol) | ΔH (kJ/mol) |
| --- | --- | ---: | ---: |
| combustion | `combust|respiration` | 100 | -890 |
| nitration | `nitration` | 60 | -120 |
| sulfonation | `sulfonation` | 80 | -150 |
| halogen/chlorination | `halogen|chlorinat|brominat` | 45 | -100 |
| electrolysis | `electrolys` | 80 | 200 |
| polymerization | `polymeri[sz]ation|polyethylene` | 90 | -90 |
| fermentation | `fermentation` | 40 | -60 |
| saponification | `saponification` | 70 | -40 |
| esterification | `esterification` | 60 | -5 |
| dehydration/elimination | `elimination|dehydration|dehydrogenation` | 90 | 45 |
| hydrolysis | `hydrolysis|hydration` | 60 | 5 |
| condensation | `condensation|claisen|aldol|peptide|amide` | 70 | -60 |
| oxidation | `oxidation` | 50 | -400 |
| reduction | `reduction|hydrogenation` | 60 | -200 |
| decomposition | `decomposition|calcination` | 100 | 150 |
| precipitation | `precipitation` | 30 | -65 |
| neutralization | `neutralization` | 20 | -57 |
| default | （未命中） | 60 | -50 |

人工复核判定：类别落 default；保留的既有 ΔH 与类表不同；既有 kinetics 只补 solver；pseudo 反应无 outputs（纯消耗型）。

## 催化剂失活参数（显式写入）

共 **34** 个催化剂条目（**34** 条反应；另有 1 条反应只声明了空 `catalysts` 数组）。酸催化（`phosphoric_acid` / `sulfuric_acid`）用 2e-06 /s，其余 1e-06 /s；`deactivation_energy_kj_per_mol`=80，`rate_order`=1。

| 文件 | 反应 id | 催化剂 | deactivation_rate_per_s | deactivation_energy_kj_per_mol | rate_order |
| --- | --- | --- | ---: | ---: | ---: |
| chemistry_extra.json | `toluene_nitration` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| chemistry_extra.json | `acetaldehyde_reduction` | `iron_trichloride` | 1.000e-06 | 80 | 1 |
| chemistry_extra.json | `benzaldehyde_reduction` | `iron_trichloride` | 1.000e-06 | 80 | 1 |
| organic.json | `esterification` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| organic.json | `methyl_esterification` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| organic.json | `ethyl_benzoate_synthesis` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| organic.json | `ethanol_oxidation_to_aldehyde` | `potassium_permanganate` | 1.000e-06 | 80 | 1 |
| organic.json | `aldehyde_oxidation` | `potassium_permanganate` | 1.000e-06 | 80 | 1 |
| organic.json | `toluene_oxidation` | `potassium_permanganate` | 1.000e-06 | 80 | 1 |
| organic.json | `ethanol_dehydration` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| organic.json | `ethene_hydration` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| organic.json | `ether_synthesis` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| organic.json | `ethene_hydrogenation` | `iron_trichloride` | 1.000e-06 | 80 | 1 |
| organic.json | `ethyne_hydrogenation` | `iron_trichloride` | 1.000e-06 | 80 | 1 |
| organic.json | `ethanol_hydrobromination` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| organic.json | `benzene_nitration` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| organic.json | `benzene_chlorination` | `iron_trichloride` | 1.000e-06 | 80 | 1 |
| organic.json | `friedel_crafts_ethylation` | `aluminium_chloride` | 1.000e-06 | 80 | 1 |
| organic.json | `ethylbenzene_dehydrogenation` | `iron_trichloride` | 1.000e-06 | 80 | 1 |
| organic.json | `acetamide_synthesis` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| round10.json | `claisen_condensation` | `sodium_ethoxide` | 1.000e-06 | 80 | 1 |
| round10.json | `friedel_crafts_acylation` | `iron_trichloride` | 1.000e-06 | 80 | 1 |
| round14.json | `polyethylene` | `iron_trichloride` | 1.000e-06 | 80 | 1 |
| round15.json | `aldol_condensation` | `sodium_hydroxide` | 1.000e-06 | 80 | 1 |
| round15.json | `isopropanol_oxidation` | `copper` | 1.000e-06 | 80 | 1 |
| round16.json | `aspirin_synthesis` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| round16.json | `phenyl_acetate_synthesis` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| round16.json | `amide_dehydration` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| round3.json | `nitrobenzene_reduction` | `iron_trichloride` | 1.000e-06 | 80 | 1 |
| round5.json | `transesterification` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| round5.json | `amide_hydrolysis` | `sulfuric_acid` | 2.000e-06 | 80 | 1 |
| round5.json | `styrene_polymerisation` | `iron_trichloride` | 1.000e-06 | 80 | 1 |
| round5.json | `sucrose_hydrolysis` | `hydrochloric_acid` | 1.000e-06 | 80 | 1 |
| round7.json | `sulfur_dioxide_oxidation` | `iron_trichloride` | 1.000e-06 | 80 | 1 |

## 逐条迁移结果（op:none，k0 按 0.5 s/engine tick 重算）

| 文件 | id | 类别 | 旧 duration (ticks) | 新 k0 (1/s) | Ea (kJ/mol) | ΔH (kJ/mol) | 需人工复核 |
| --- | --- | --- | ---: | ---: | ---: | ---: | --- |
| chemistry_extra.json | `fat_saponification` | saponification | 900 | 0.006657183 | 70 | -40 | 否 |
| chemistry_extra.json | `toluene_nitration` | nitration | 700 | 0.008559235 | 60 | -120 | 否 |
| chemistry_extra.json | `glycine_salt` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| chemistry_extra.json | `acetaldehyde_reduction` | reduction | 400 | 0.014978661 | 60 | -200 | 否 |
| chemistry_extra.json | `acetylation_anhydride` | default | 300 | 0.019971548 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| chemistry_extra.json | `benzaldehyde_reduction` | reduction | 400 | 0.014978661 | 60 | -200 | 否 |
| inorganic.json | `neutralization_h2so4_naoh` | neutralization | 200 | 0.029957323 | 20 | -57 | 否 |
| inorganic.json | `caco3_hcl` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `bicarbonate_acid` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `h2so4_nacl` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `ammonia_hcl` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `zinc_copper_sulfate` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `iron_copper_sulfate` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `zinc_hcl` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `iron_hcl` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `magnesium_hcl` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `aluminium_hcl` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `aluminium_dilute_nitric` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `copper_dilute_nitric` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `copper_concentrated_nitric` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `silver_concentrated_nitric` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `carbon_dioxide_limewater` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `carbon_dioxide_water` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| inorganic.json | `aqua_regia_gold` | default | 400 | 0.014978661 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| organic.json | `methyl_esterification` | esterification | 500 | 0.011982929 | 60 | -5 | 否 |
| organic.json | `ethyl_benzoate_synthesis` | default | 700 | 0.008559235 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| organic.json | `saponification` | saponification | 500 | 0.011982929 | 70 | -40 | 否 |
| organic.json | `ethanol_oxidation_to_aldehyde` | oxidation | 400 | 0.014978661 | 50 | -400 | 否 |
| organic.json | `aldehyde_oxidation` | oxidation | 400 | 0.014978661 | 50 | -400 | 否 |
| organic.json | `toluene_oxidation` | oxidation | 800 | 0.007489331 | 50 | -400 | 否 |
| organic.json | `ethanol_dehydration` | dehydration/elimination | 500 | 0.011982929 | 90 | 45 | 否 |
| organic.json | `ethene_hydration` | hydrolysis | 600 | 0.009985774 | 60 | 5 | 否 |
| organic.json | `ether_synthesis` | default | 500 | 0.011982929 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| organic.json | `ethene_hydrogenation` | reduction | 400 | 0.014978661 | 60 | -200 | 否 |
| organic.json | `ethyne_hydrogenation` | reduction | 400 | 0.014978661 | 60 | -200 | 否 |
| organic.json | `ethene_hydrobromination` | halogen/chlorination | 200 | 0.029957323 | 45 | -100 | 否 |
| organic.json | `ethanol_hydrobromination` | halogen/chlorination | 400 | 0.014978661 | 45 | -100 | 否 |
| organic.json | `benzene_nitration` | nitration | 800 | 0.007489331 | 60 | -120 | 否 |
| organic.json | `benzene_sulfonation` | sulfonation | 700 | 0.008559235 | 80 | -150 | 否 |
| organic.json | `benzene_chlorination` | halogen/chlorination | 500 | 0.011982929 | 45 | -100 | 否 |
| organic.json | `friedel_crafts_ethylation` | default | 500 | 0.011982929 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| organic.json | `ethylbenzene_dehydrogenation` | dehydration/elimination | 600 | 0.009985774 | 90 | 45 | 否 |
| organic.json | `phenol_bromination` | halogen/chlorination | 500 | 0.011982929 | 45 | -100 | 否 |
| organic.json | `phenol_naoh` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| organic.json | `chloroethane_amination` | default | 500 | 0.011982929 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| organic.json | `ethylamine_hcl` | default | 100 | 0.059914645 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| organic.json | `acetamide_synthesis` | condensation | 600 | 0.009985774 | 70 | -60 | 否 |
| organic.json | `fermentation` | fermentation | 2400 | 0.002496444 | 40 | -60 | 否 |
| organic.json | `hydrogen_combustion` | combustion | 60 | 0.099857742 | 100 | -890 | 否 |
| organic.json | `sulfur_combustion` | combustion | 60 | 0.099857742 | 100 | -890 | 否 |
| organic.json | `methane_chlorination` | halogen/chlorination | 300 | 0.019971548 | 45 | -100 | 否 |
| organic.json | `ethane_chlorination` | halogen/chlorination | 300 | 0.019971548 | 45 | -100 | 否 |
| organic.json | `evaporate_water` | default | 300 | 0.019971548 | 60 | -50 | 类表未命中，按默认 60/−50 迁移；纯消耗型 pseudo 反应（无 outputs；内核支持空产物 ODE，审计白名单） |
| organic.json | `dry_contents` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移；纯消耗型 pseudo 反应（无 outputs；内核支持空产物 ODE，审计白名单） |
| round10.json | `claisen_condensation` | condensation | 600 | 0.009985774 | 70 | -60 | 否 |
| round10.json | `peptide_bond` | condensation | 900 | 0.006657183 | 70 | -60 | 否 |
| round10.json | `friedel_crafts_acylation` | default | 600 | 0.009985774 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round10b.json | `aluminium_copper_sulfate` | default | 400 | 0.014978661 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round10b.json | `iron_silver_nitrate` | default | 400 | 0.014978661 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round12.json | `water_electrolysis` | electrolysis | 500 | 0.011982929 | 80 | 200 | 否 |
| round12.json | `copper_sulfate_electrolysis` | electrolysis | 700 | 0.008559235 | 80 | 200 | 否 |
| round12.json | `molten_salt_electrolysis` | electrolysis | 800 | 0.007489331 | 80 | 200 | 否 |
| round12.json | `brine_electrolysis` | electrolysis | 700 | 0.008559235 | 80 | 200 | 否 |
| round13.json | `hydrogen_chloride_synthesis` | default | 300 | 0.019971548 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round13.json | `hydrochloric_acid_synthesis` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round13.json | `bleach_formation` | default | 300 | 0.019971548 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round13.json | `sodium_bicarbonate_decomposition` | decomposition | 400 | 0.014978661 | 100 | 150 | 否 |
| round13.json | `ammonium_nitrate_decomposition` | decomposition | 300 | 0.019971548 | 100 | 150 | 否 |
| round14.json | `lead_iodide_precipitation` | precipitation | 300 | 0.019971548 | 30 | -65 | 否 |
| round14.json | `silver_bromide_precipitation` | precipitation | 300 | 0.019971548 | 30 | -65 | 否 |
| round14.json | `copper_hydroxide_precipitation` | precipitation | 300 | 0.019971548 | 30 | -65 | 否 |
| round14.json | `iron_hydroxide_precipitation` | precipitation | 300 | 0.019971548 | 30 | -65 | 否 |
| round14.json | `polyethylene` | polymerization | 700 | 0.008559235 | 90 | -90 | 否 |
| round15.json | `ammonolysis_ester` | default | 400 | 0.014978661 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round15.json | `ethene_bromination` | halogen/chlorination | 200 | 0.029957323 | 45 | -100 | 否 |
| round15.json | `aldol_condensation` | condensation | 600 | 0.009985774 | 70 | -60 | 否 |
| round15.json | `isopropanol_oxidation` | oxidation | 500 | 0.011982929 | 50 | -400 | 否 |
| round16.json | `aspirin_synthesis` | default | 600 | 0.009985774 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round16.json | `phenyl_acetate_synthesis` | esterification | 700 | 0.008559235 | 60 | -5 | 否 |
| round16.json | `chlorobenzene_hydrolysis` | hydrolysis | 900 | 0.006657183 | 60 | 5 | 否 |
| round16.json | `amide_dehydration` | dehydration/elimination | 600 | 0.009985774 | 90 | 45 | 否 |
| round3.json | `zinc_concentrated_sulfuric` | default | 500 | 0.011982929 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round3.json | `zinc_dilute_sulfuric` | default | 300 | 0.019971548 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round3.json | `carbon_concentrated_sulfuric` | default | 600 | 0.009985774 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round3.json | `nitrobenzene_reduction` | reduction | 600 | 0.009985774 | 60 | -200 | 否 |
| round3.json | `sodium_benzoate_synthesis` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round3.json | `salicylic_salt_synthesis` | default | 800 | 0.007489331 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round3.json | `salicylic_acid_free` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round3.json | `iodine_titration` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round5.json | `transesterification` | esterification | 500 | 0.011982929 | 60 | -5 | 否 |
| round5.json | `amide_hydrolysis` | hydrolysis | 600 | 0.009985774 | 60 | 5 | 否 |
| round5.json | `alkoxide_formation` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round5.json | `haloalkane_elimination` | dehydration/elimination | 400 | 0.014978661 | 90 | 45 | 否 |
| round5.json | `styrene_polymerisation` | polymerization | 800 | 0.007489331 | 90 | -90 | 否 |
| round5.json | `sucrose_hydrolysis` | hydrolysis | 600 | 0.009985774 | 60 | 5 | 否 |
| round5.json | `respiration_glucose` | combustion | 200 | 0.029957323 | 100 | -890 | 否 |
| round7.json | `lime_slaking` | default | 200 | 0.029957323 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round7.json | `limestone_calcination` | decomposition | 600 | 0.009985774 | 100 | 150 | 否 |
| round7.json | `sulfur_dioxide_oxidation` | oxidation | 600 | 0.009985774 | 50 | -400 | 否 |
| round7.json | `sulfur_trioxide_hydration` | hydrolysis | 200 | 0.029957323 | 60 | 5 | 否 |
| round7.json | `nitrogen_dioxide_water` | default | 300 | 0.019971548 | 60 | -50 | 类表未命中，按默认 60/−50 迁移 |
| round7.json | `carbon_monoxide_combustion` | combustion | 100 | 0.059914645 | 100 | -890 | 否 |
| round7.json | `sulfur_dioxide_water` | default | 200 | 0.029957323 | 5 | -50 | 类表未命中，按默认 60/−50 迁移；既有 kinetics（保留 order/Ea/keq，k0 由 --recompute 重算覆盖） |
| round7.json | `chloroethane_hydrolysis` | hydrolysis | 400 | 0.014978661 | 60 | 5 | 否 |
| round7.json | `sodium_water` | default | 100 | 0.059914645 | 60 | -368 | 类表未命中，按默认 60/−50 迁移；保留既有 ΔH=-368（类表 -50） |

## 附 A：迁移前已声明 `solver="ode"`（脚本跳过，未改写）

| 文件 | id | k0 (1/s) | Ea (kJ/mol) | ΔH (kJ/mol) |
| --- | --- | ---: | ---: | ---: |
| chemistry_extra.json | `fuming_nitric_acid` | 0.005 | 60 | — |
| inorganic.json | `neutralization_hcl_naoh` | 0.5 | 15 | -57.3 |
| inorganic.json | `silver_nitrate_chloride` | 3 | 12 | -65 |
| organic.json | `esterification` | 0.002 | 50 | -5 |
| organic.json | `methane_combustion` | 1.000e-06 | 80 | -890.3 |
| round10b.json | `copper_silver_nitrate` | 0.05 | 30 | -150 |
| round13.json | `hydrogen_peroxide_decomposition` | 0.001 | 75 | -98 |
| round14.json | `barium_sulfate_precipitation` | 5 | 10 | -100 |
| urotropine.json | `urotropine_synthesis` | 0.01 | 60 | -745 |
| urotropine.json | `urotropine_oligomerization` | 1.400e-08 | 300 | -600 |
| urotropine.json | `urotropine_tarring` | 1.700e-06 | 200 | -60 |

## 附 B：单元操作（`op != none`，P2-A 不迁移）

| 文件 | id | op |
| --- | --- | --- |
| organic.json | `distill_operation` | `distill` |
| organic.json | `filter_mixture` | `filter` |
| organic.json | `extract_layers` | `extract` |
| round13.json | `copper_refining` | `refine` |
| round4.json | `recrystallise` | `recrystallize` |
| round6.json | `dissolve` | `dissolve` |
| round6.json | `cool_crystallize` | `cool_crystallize` |
