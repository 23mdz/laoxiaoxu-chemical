# P2-G 高温催化剂失活参数校准

生成工具：`tools/tune_catalyst_deactivation.py --report`（幂等，可重复生成）。
数据目录：`src/main/resources/data/chemical/reactions/*.json`；只改 `catalysts[].deactivation_rate_per_s` 与 `catalysts[].deactivation_energy_kj_per_mol`，不触碰主反应 kinetics / k0 / Ea / enthalpy / rate_order。

## 数据语义（内核锚定）

`deactivation_rate_per_s` 是 **298.15 K 参考速率**，内核按 `Derivatives.java` 的相对 Arrhenius 形式计算：

```
k_d(T) = k0 * exp(-Ea/R * (1/T - 1/298.15))     R = 8.314462618 J/(mol K)
```

P2-A2 现值（Ea=80 kJ/mol、k0=1e-6 /s，酸催化 2e-6）在 723.15 K (450 C) 时 kd≈1.726e+02 /s，半衰期≈4.0 ms：催化剂瞬间耗尽，SO2 氧化、异丙醇氧化、聚乙烯、硝基苯还原等高温反应产率被压低。

## 分档规则（按反应 `min_temperature`）

| 档位 | 条件 | `deactivation_energy_kj_per_mol` | `deactivation_rate_per_s` |
| --- | --- | ---: | ---: |
| 高温档 | min_temperature ≥ 150 °C | **20** | **1e-06** |
| 中温档 | 100 °C ≤ min_temperature < 150 °C | **40** | **1e-06** |
| 保持现状 | min_temperature < 100 °C | 80（酸催化 80） | 1e-6（酸催化 2e-6） |

## 统计

- 催化剂条目总数：**34**；受影响 **14** 条（高温档 8 + 中温档 6），保持现状 **20** 条。
- `--report` 前用 `--check` 校验：高温/中温条目字段与档位一致、`rate_order` 保持 1。

## 受影响条目

过程温度取该反应数据声明的 `min_temperature`（同时是分档依据）。“旧”值为 P2-A2 现状：酸催化 2e-6 / 其他 1e-6，Ea=80 kJ/mol。

| 文件 | 反应 id | 催化剂 | 温度窗口 | 档位 | 旧 k0 (1/s) / Ea (kJ/mol) | 新 Ea (kJ/mol) | kd(过程温度) (1/s) | 半衰期 |
| --- | --- | --- | --- | --- | --- | ---: | ---: | ---: |
| chemistry_extra.json | `acetaldehyde_reduction` | `iron_trichloride` | 100..∞ C | 中温 | 1e-06 / 80 | 40 | 2.561e-05 | 7.52 h |
| organic.json | `ethanol_dehydration` | `sulfuric_acid` | 160..300 C | 高温 | 2e-06 / 80 | 20 | 1.236e-05 | 15.58 h |
| organic.json | `ether_synthesis` | `sulfuric_acid` | 130..200 C | 中温 | 2e-06 / 80 | 40 | 6.686e-05 | 2.88 h |
| organic.json | `ethene_hydrogenation` | `iron_trichloride` | 100..300 C | 中温 | 1e-06 / 80 | 40 | 2.561e-05 | 7.52 h |
| organic.json | `ethyne_hydrogenation` | `iron_trichloride` | 100..300 C | 中温 | 1e-06 / 80 | 40 | 2.561e-05 | 7.52 h |
| organic.json | `ethanol_hydrobromination` | `sulfuric_acid` | 100..200 C | 中温 | 2e-06 / 80 | 40 | 2.561e-05 | 7.52 h |
| organic.json | `ethylbenzene_dehydrogenation` | `iron_trichloride` | 500..700 C | 高温 | 1e-06 / 80 | 20 | 1.421e-04 | 1.35 h |
| organic.json | `acetamide_synthesis` | `sulfuric_acid` | 150..250 C | 高温 | 2e-06 / 80 | 20 | 1.084e-05 | 17.76 h |
| round14.json | `polyethylene` | `iron_trichloride` | 180..300 C | 高温 | 1e-06 / 80 | 20 | 1.579e-05 | 12.19 h |
| round15.json | `isopropanol_oxidation` | `copper` | 250..∞ C | 高温 | 1e-06 / 80 | 20 | 3.213e-05 | 5.99 h |
| round16.json | `amide_dehydration` | `sulfuric_acid` | 200..300 C | 高温 | 2e-06 / 80 | 20 | 1.977e-05 | 9.74 h |
| round3.json | `nitrobenzene_reduction` | `iron_trichloride` | 150..∞ C | 高温 | 1e-06 / 80 | 20 | 1.084e-05 | 17.76 h |
| round5.json | `amide_hydrolysis` | `sulfuric_acid` | 100..200 C | 中温 | 2e-06 / 80 | 40 | 2.561e-05 | 7.52 h |
| round7.json | `sulfur_dioxide_oxidation` | `iron_trichloride` | 400..∞ C | 高温 | 1e-06 / 80 | 20 | 8.952e-05 | 2.15 h |

## 高温档窗口上限校验（半衰期需 > 30 min）

过程温度取各反应窗口上限；数据未声明 `max_temperature` 时取 `min_temperature`。

| 反应 id | 校验温度 (°C) | kd (1/s) | 半衰期 | > 30 min |
| --- | ---: | ---: | ---: | --- |
| `ethanol_dehydration` | 300 | 4.799e-05 | 4.01 h | yes |
| `ethylbenzene_dehydrogenation` | 700 | 2.694e-04 | 42.89 min | yes |
| `acetamide_synthesis` | 250 | 3.213e-05 | 5.99 h | yes |
| `polyethylene` | 300 | 4.799e-05 | 4.01 h | yes |
| `isopropanol_oxidation` | 250 | 3.213e-05 | 5.99 h | yes |
| `amide_dehydration` | 300 | 4.799e-05 | 4.01 h | yes |
| `nitrobenzene_reduction` | 150 | 1.084e-05 | 17.76 h | yes |
| `sulfur_dioxide_oxidation` | 400 | 8.952e-05 | 2.15 h | yes |

最坏点：`ethylbenzene_dehydrogenation` 在 700 °C 时半衰期 **42.89 min** > 30 min ✓

## 723 K（450 °C）参考

- 高温档新参数：kd ≈ **1.146e-04 /s**，半衰期 ≈ **100.8 min（1.68 h）**（验收参考 ≈1.2e-4 /s、≈100 min）；
- 旧参数（Ea=80）：kd ≈ 1.726e+02 /s，半衰期 ≈ 4.0 ms。

## 保持现状条目（min_temperature < 100 °C）

| 文件 | 反应 id | 催化剂 | k0 (1/s) | Ea (kJ/mol) |
| --- | --- | --- | ---: | ---: |
| chemistry_extra.json | `toluene_nitration` | `sulfuric_acid` | 2.000e-06 | 80 |
| chemistry_extra.json | `benzaldehyde_reduction` | `iron_trichloride` | 1.000e-06 | 80 |
| organic.json | `esterification` | `sulfuric_acid` | 2.000e-06 | 80 |
| organic.json | `methyl_esterification` | `sulfuric_acid` | 2.000e-06 | 80 |
| organic.json | `ethyl_benzoate_synthesis` | `sulfuric_acid` | 2.000e-06 | 80 |
| organic.json | `ethanol_oxidation_to_aldehyde` | `potassium_permanganate` | 1.000e-06 | 80 |
| organic.json | `aldehyde_oxidation` | `potassium_permanganate` | 1.000e-06 | 80 |
| organic.json | `toluene_oxidation` | `potassium_permanganate` | 1.000e-06 | 80 |
| organic.json | `ethene_hydration` | `sulfuric_acid` | 2.000e-06 | 80 |
| organic.json | `benzene_nitration` | `sulfuric_acid` | 2.000e-06 | 80 |
| organic.json | `benzene_chlorination` | `iron_trichloride` | 1.000e-06 | 80 |
| organic.json | `friedel_crafts_ethylation` | `aluminium_chloride` | 1.000e-06 | 80 |
| round10.json | `claisen_condensation` | `sodium_ethoxide` | 1.000e-06 | 80 |
| round10.json | `friedel_crafts_acylation` | `iron_trichloride` | 1.000e-06 | 80 |
| round15.json | `aldol_condensation` | `sodium_hydroxide` | 1.000e-06 | 80 |
| round16.json | `aspirin_synthesis` | `sulfuric_acid` | 2.000e-06 | 80 |
| round16.json | `phenyl_acetate_synthesis` | `sulfuric_acid` | 2.000e-06 | 80 |
| round5.json | `transesterification` | `sulfuric_acid` | 2.000e-06 | 80 |
| round5.json | `styrene_polymerisation` | `iron_trichloride` | 1.000e-06 | 80 |
| round5.json | `sucrose_hydrolysis` | `hydrochloric_acid` | 1.000e-06 | 80 |

## 校验

- `python tools/audit_data.py` → `problems=0 warnings=0`；
- `python tools/tune_catalyst_deactivation.py --check` → `RESULT: OK`；
- 主反应 `kinetics`、stoichiometry、enthalpy 与 `rate_order` 未改动（diff 仅催化剂两字段）。
