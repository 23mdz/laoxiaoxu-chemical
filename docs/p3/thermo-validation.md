# P3.5 热力学 tier-2 验证报告（NRTL / γ-φ VLE / 求解器选择）

> 版本：P3.5-1（`core/thermo` tier-2，接口冻结于 `ThermoApi.java`，commit `3b81328`）　最后更新：2026-12-05
>
> 本报告记录 `NrtlActivityModel`、`GammaPhiVleModel`、二元活度数据与 `SolverSelector` 的实现、数据来源、拟合/验证分离、数值误差与限制。测试命令见 §9。

## 1. 交付范围

| 项 | 内容 |
| --- | --- |
| 活度模型 | `core/thermo/impl/NrtlActivityModel`：τij = aij + bij/T（a 无量纲、b K），αij = αji，双向非对称；二元闭式 + 多元通式；缺数据/越界显式失败 |
| 数据 | `data/chemical/properties/binary/`：`index.json` + 4 个 pair 文件（水-乙醇、水-乙酸、苯-甲苯、乙醇-乙酸乙酯）；每文件含 pair/双向参数/α/公式/单位/T 范围/source/uncertainty/confidence、`fit` 与 `validation` 分开 |
| 加载 | `BinaryVleDataLoader`：严格 schema；能量形式 g_ij 只在加载层显式换算 `b = g/R`、`a = 0`，禁止与 a/b 混写；缺方向/缺来源/单位错误全部拒绝 |
| VLE | `GammaPhiVleModel`：γ-φ（**φ = 1 显式标注**）泡点/露点/等温闪蒸/共沸检测；缺参数拒绝精确模式；显式 ideal 近似单独 API + warning |
| 求解器 | `SolverSelector`：RK4 / BDF1 选择策略、`-Dchemical.solver` 词汇、BDF2 未实现且永不返回（刚性测试证据见 §8） |
| 测试 | 新增 JUnit 46 项（`BinaryVleDataLoaderTest` 9、`NrtlActivityModelTest` 13、`GammaPhiVleModelTest` 14、`ThermoValidationTest` 3、`SolverSelectorTest` 7）；`com.chemical.core.thermo` 共 102 项全绿 |

## 2. 数据约定

- 单位：T = K、P = Pa、τ 与 α 无量纲、b = K、`g_ij` = J/mol（仅加载层输入）。
- 公式：`tau_ij = a_ij + b_ij/T_K`，`alpha_ij = alpha_ji`，`G_ij = exp(-alpha_ij * tau_ij)`。
- 能量形式：数据文件也可以用 `g_ij_j_per_mol` 给出一个方向；加载器按 `tau_ij = g_ij/(R*T)` 换算为 `b_ij = g_ij/R`、`a_ij = 0`（R = 8.314462618 J/(mol·K)）。同一方向同时给 `g_ij` 与 `a`/`b` 会被拒绝，避免隐式重复换算。
- 方向：每个 pair 文件必须同时有 `first->second` 与 `second->first`；NRTL 非对称，两个方向不可互换。
- 温度窗口：pair 窗口与两个物种的 Antoine 窗口取交集；超出即 `MissingThermoDataException`，不外推、不截断。
- 拟合/验证分离：`fit` 对象只描述参数来源与拟合点；`validation` 对象列出独立点（`independent: true`）或显式标注的非独立锚点（`independent: false`），校验时只把独立点计入误差。

## 3. 二元数据一览

| pair（文件） | 模型 | α | τ 方向（a + b/T） | T 窗口 / K | 拟合类型与点数 | confidence |
| --- | --- | --- | --- | --- | --- | --- |
| 乙醇/水 `water-ethanol.json` | NRTL | 0.3 | 乙醇→水：-5.281482 + 1786.681176/T；水→乙醇：4.883421 − 1000.072519/T | 351.0–369.0 | `fit_in_project`，11 点（14 点表中留 3 点做验证） | 0.75 |
| 水/乙酸 `water-acetic_acid.json` | NRTL | 0.3 | 水→乙酸：-0.4；乙酸→水：-0.5（b = 0） | 298.15–391.0 | `provisional_estimate`，0 点（**非拟合值**） | 0.2 |
| 苯/甲苯 `benzene-toluene.json` | ideal | 0.3（无效） | τ = 0 双方向 | 300.0–390.0（受 Antoine 限制实际 308.52–354.07） | `ideal_baseline`，0 点 | 0.9 |
| 乙醇/乙酸乙酯 `ethanol-ethyl_acetate.json` | NRTL | 0.3 | 乙酸乙酯→乙醇：0.336675；乙醇→乙酸乙酯：0.609273（b = 0） | 292.77–350.3 | `single_point_calibration`，1 点（1 atm 共沸锚点） | 0.4 |

### 3.1 乙醇-水：拟合与独立验证

拟合数据：经典 101.325 kPa 乙醇(1)-水(2) VLE 表（78.41–95.5 °C，14 点，标准教材/Perry 类 VLE 表），取 11 点拟合 4 个 τ 参数（α 固定 0.3），留 3 点 + 1 atm 共沸点做独立验证。

拟合残差（对 tier-1 Antoine 曲线）：max |Δy| = **0.0079**（0.79 %）、max |ΔP/P| = **0.0171**（1.71 %）、对数残差 RMS **0.00425**。

独立验证结果（由 `ThermoValidationTest` 打印并断言）：

| 验证点 | 参考 T / K | 模型 T / K | ΔT / K | 参考 y（乙醇） | 模型 y | Δy |
| --- | --- | --- | --- | --- | --- | --- |
| 共沸点 x_乙醇 = 0.8943 | 351.32 | 351.3565 | +0.0365 | 0.8943 | 0.90947（x） | +0.01517 |
| 留出点 x_乙醇 = 0.1661 | 357.25 | 357.0982 | **−0.1518** | 0.50890 | 0.50977 | +0.00087 |
| 留出点 x_乙醇 = 0.5079 | 352.95 | 353.0145 | +0.0645 | 0.65640 | 0.65248 | −0.00392 |
| 留出点 x_乙醇 = 0.6763 | 351.89 | 351.9587 | +0.0687 | 0.73850 | 0.73674 | −0.00176 |

共沸误差：**ΔT = +0.037 K、Δx = +0.0152**（声明容差 0.5 K / 0.03）。留出点最大 |ΔT| = 0.152 K、最大 |Δy| = 0.0039（声明容差 1 K / 0.02）。共沸组成对 γ 极敏感：γ 约 2 % 的偏差即可把 x 推约 0.02，因此该误差与拟合残差量级一致。

### 3.2 苯-甲苯：显式 ideal 基准

τ = 0 使 G = 1、γ = 1，模型严格退化为 Raoult。40 kPa、x_苯 = 0.5 时：T = **336.5722 K**、y_苯 = **0.73521**，与 `RaoultVleModel` 的差 ≤ 1e−9 K / 1e−12（测试断言）。任意压力扫描均无内部共沸点（`azeotrope(...)` 返回 empty）。

注意：1 atm 下苯-甲苯混合物泡点约 365 K，超出 tier-1 苯 Antoine 上限 354.07 K；混合 VLE 在该压力下会显式报“不在数据窗口”，不会外推。基准测试因此使用 40 kPa。

### 3.3 乙醇-乙酸乙酯：共沸锚定的临时参数

数据：常用共沸表给出的 101.325 kPa 最低共沸点 T = 71.8 °C（344.95 K）、x_乙醇 = 0.46（30.8 wt% 乙醇）。α 固定 0.3，用两个共沸方程 `γ1Psat1 = P`、`γ2Psat2 = P` 反解两个 τ；b 不可辨识，显式声明 b = 0。模型在 1 atm 检测到共沸点 T = 344.95 K、x_乙酸乙酯 = 0.54（与锚点一致，容差 0.05 K / 0.002）。

该点只是标定锚点（`independent: false`），**不是独立验证**；本数据集中没有该 pair 的独立 VLE 数据，因此置信度 0.4，报告中不声称验证精度。

### 3.4 水-乙酸：显式 provisional estimate（非拟合）

tier-1 数据只有 5 个物种，没有乙酸的 Antoine/Cp/汽化焓；γ-φ 的 φ = 1 也无法表达乙酸在气相的缔合/二聚。因此该 pair 只提供“中等负偏差”（γ < 1）的临时常数 τ（confidence 0.2，`estimate: true`，0 个拟合点、0 个验证点），用于活度模型管线与“缺参必须报错”用例。

**精确 VLE 对该 pair 直接失败**：`bubblePoint`/`azeotrope` 均在缺失乙酸 Antoine 数据处抛 `MissingThermoDataException`（消息含 `acetic_acid`），不做 ideal 伪装。该 pair 不应被用于设计或精度声明。

## 4. NRTL 模型

### 4.1 二元闭式（独立 JUnit 与多元通式互校）

对组分 1/2，x2 = 1 − x1：

```
ln γ1 = x2² [ τ21 (G21/(x1 + x2 G21))² + τ12 G12/(x2 + x1 G12)² ]
ln γ2 = x1² [ τ12 (G12/(x2 + x1 G12))² + τ21 G21/(x1 + x2 G21)² ]
```

`NrtlActivityModel.gammaBinary` 暴露该闭式；`NrtlActivityModelTest.binaryClosedFormMatchesTheMulticomponentFormula` 用合成非对称 pair 对比二元闭式与多元通式（1e−12 内一致）。

### 4.2 多元通式（Renon–Prausnitz）

```
Q_i = Σ_j x_j τ_ji G_ji ,   D_i = Σ_k x_k G_ki
ln γ_i = Q_i/D_i + Σ_j x_j G_ij (τ_ij − Q_j/D_j) / D_j
```

注意 j = i 项贡献 −x_i Q_i/D_i²，不能省略（省略会破坏 γ∞ = exp(τji + τij Gij) 的极限；实现中已按上式保留）。

### 4.3 覆盖检查与边界

- `ensureCoverage` / `requireCovering`：三元及以上缺少任一 pair 即抛异常并列出缺失 pair（如 `water/ethyl_acetate`），禁止“缺 pair 就当 ideal”。
- 温度：pair 声明的窗口外抛 `MissingThermoDataException`（如乙醇-水在 340 K）。
- 数值：`G_ij` 非有限/非正时抛 `VleConvergenceException`（参数超出数值有效域），不静默 clamp。
- 相态：`activity()` 对 LIQUID/AQUEOUS 返回 γx；GAS 显式返回 x（理想气体参考态，文档写明）；SOLID 抛 `UnsupportedOperationException`，不静默给理想值。

## 5. γ-φ VLE（φ = 1 显式）

模型：`y_i P = x_i γ_i(T,x) Psat_i(T)`，其中 γ 来自 NRTL、Psat 来自 tier-1 Antoine；气相 fugacity coefficient **φ = 1**（理想气体、无 EOS、无气相缔合）。`GammaPhiVleModel.ASSUMPTIONS` 与 `assumptions()` 明文包含 `phi = 1`，`GammaPhiVleModelTest` 断言该字符串。

算法：

| 功能 | 方法 | 说明 |
| --- | --- | --- |
| 泡点 | `bubblePoint(x,P)` | 对 T 二分 `Σ x_i γ_i(T,x) Psat_i(T) = P`；无括号区间抛 `VleConvergenceException` |
| 露点 | `dewPoint(y,P)` | 外层对 T 二分 `ln Σ y_i/K_i = 0`，内层对 x 做逐次代入 `x_i = (y_i/K_i)/Σ`；不收敛显式抛出 |
| 等温闪蒸 | `flashWithFraction(z,T,P)` | 逐次代入 K_i = γ_i(x) Psat_i/P，内层 Rachford-Rice 二分求 β；单相抛 `VleConvergenceException`（subcooled/superheated 命名） |
| 共沸 | `azeotrope(a,b,P)` | 扫描 x 的 ln(γ1Psat1/(γ2Psat2)) 变号，再二分；无内部交点返回 empty；纯组分端不可评估（Antoine 窗口）时跳过该端点，不影响内部扫描 |

缺参策略：

- `ThermoApi.VleModel` 三个精确方法遇到缺 pair / 缺 Antoine / 超窗口一律抛 `MissingThermoDataException`，错误消息含 species 与 pair 名。
- 显式 ideal 近似是**另一个命名 API**：`bubblePointIdealFallback` / `dewPointIdealFallback` / `flashIdealFallback` 返回 `ApproximateVle(result, idealApproximation, warnings)`；warning 以 `EXPLICIT IDEAL APPROXIMATION (gamma_i = 1)` 开头，且精确调用本身不会走该路径。
- 例：水-乙酸乙酯 pair 缺参数 → 精确 `bubblePoint` 抛错；fallback 在 50 kPa、x=0.5 时返回 T = 340.289 K（与 Raoult 完全一致），且 warnings 非空。

## 6. 数值案例（JUnit 断言值）

| 案例 | 条件 | 结果 |
| --- | --- | --- |
| 乙醇-水泡点 | x_乙醇 = 0.3、101.325 kPa | T = **354.8721 K**、y_乙醇 = **0.57432** |
| 乙醇-水闪蒸 | z = 0.5、355 K、101.325 kPa | β = **0.75057**、x_乙醇 = 0.28884、y_乙醇 = 0.57017；物料衡算 `βy+(1−β)x = z` 误差 ≤ 1e−8 |
| 乙醇-水泡/露点往返 | 泡点气相组成 → 露点 | ΔT ≤ 1e−3 K、Δx ≤ 1e−4 |
| 苯-甲苯（ideal） | x = 0.5、40 kPa | T = 336.5722 K、y_苯 = 0.73521；与 Raoult 差 ≤ 1e−9 |
| 水-乙酸乙酯（显式 ideal fallback） | x = 0.5、50 kPa | T = 340.2891 K，warning 非空 |
| 单相闪蒸 | 乙醇-水 z = 0.5、352 K | 抛 `VleConvergenceException`（subcooled） |
| 闪蒸越界 | 乙醇-水 370 K | 抛 `MissingThermoDataException`（超窗口） |

## 7. 求解器选择（RK4 / BDF1）

`SolverSelector` 是纯策略对象（位于 `core/thermo/impl`，不 import `com.chemical.sim`，由 kernel/命令层消费）：

| 规则 | 值 |
| --- | --- |
| RK4 显式稳定边界 | `|λ|·h ≤ 2.78` |
| 安全系数 | `0.5`（即 `λ_max·h ≤ 1.39` 才选 RK4） |
| 选择 | 非刚性/步长在包络内 → RK4；否则 BDF1（无条件稳定） |
| Override 词汇 | `auto`、`rk4`/`explicit`、`bdf1`/`implicit`；`bdf2`/`radau` 显式拒绝（未实现） |
| 系统属性 | `chemical.solver`（与 kernel 现有的 `implicit` 钩子同词汇） |
| BDF2 | **未实现**，`bdf2Implemented() == false`，`Selection.bdf2Required == false`，选择结果永远不会是 BDF2 |

刚性证据（`SolverSelectorTest.rigidDecayShowsRk4CollapseAndBdf1Sufficiency`）：A→B，k = 1e5 s⁻¹，dt = 0.05 s。

- RK4：命中限幅（`rejectedSteps + minStepHits > 0`），A 被 clamp 到 **0**；显式步长不可用。
- BDF1：整步接受，A = `1/(1+k·dt)` = **1/5001 ≈ 1.9996e−4**，与解析放大因子误差 ≤ 1e−9（相对）；`lastH = 0.05`、`dtHalvings = 0`、`fallbackSteps = 0`；非负、有限。
- 结论：当前刚性包络（k·dt ~ 5e3）BDF1 已满足“整步稳定、有限、非负”的引擎要求；没有任何刚性测试显示一阶截断误差超出引擎固定 0.5 s 步长的容忍度，因此不引入 BDF2 的历史/变步长/事件重置状态。若未来某网络在引擎步长下出现可量化的一阶截断误差，扩展点是 `Kind` + 历史感知求解器，契约不变。

## 8. 限制

- **φ = 1**：无 EOS、无气相缔合；对乙酸体系（气相二聚）不成立，因此水-乙酸只用于活度管线/缺参用例，不做定量 VLE。
- **水-乙酸参数为临时估计**（`estimate: true`，confidence 0.2，0 拟合点）：不得用于设计、不得计入验证。
- **乙醇-乙酸乙酯只有单一共沸锚点**：b 不可辨识、无独立验证；置信度 0.4，仅覆盖低压泡点/共沸的定性行为。
- **苯-甲苯是 ideal 基准而非相关式**；且 1 atm 混合泡点超出 tier-1 苯 Antoine 窗口（354.07 K），只能用较低压力做定量案例。
- **乙醇-水拟合依赖经典 VLE 表**：表本身约有 0.01–0.02 摩尔分数散布；共沸组成误差 +0.015 与 γ 敏感性一致，属于数据/拟合精度范围，不是数值 bug。
- 本任务（P3.5-1）未实现：多级精馏、LLE、压力对液相参考态的修正（Poynting）、气相 EOS。
  其中多级精馏随后由 P3.5-3b 实现（CMO，见 [distillation-spec.md](distillation-spec.md)），
  LLE/Poynting/EOS 仍未实现。

## 9. 测试与复现

```powershell
.\gradlew.bat compileJava test
.\gradlew.bat test --tests "com.chemical.core.thermo.*"
```

新增 JUnit 46 项：

| 测试类 | 项数 | 覆盖 |
| --- | --- | --- |
| `BinaryVleDataLoaderTest` | 9 | 4 pair 加载/双向/α/provenance、fit/validation 分离、能量形式换算、混写/缺方向/坏 α/反范围/单位/重复 pair 拒绝、ideal 非零 τ 拒绝 |
| `NrtlActivityModelTest` | 13 | 二元闭式 vs 多元通式、方向交换、ideal γ=1、乙醇-水 γ(0.5) 与 γ∞、温度依赖、水-乙酸负偏差、缺 pair 名、越界、非法组成、相态语义、三元合成、G 溢出 |
| `GammaPhiVleModelTest` | 14 | φ=1 断言、泡点/露点/闪蒸/物料衡算/单相拒绝/越界、共沸检测（水-乙醇、乙醇-乙酸乙酯）、苯-甲苯 Raoult 等价与无共沸、缺 pair 显式 ideal fallback、水-乙酸缺参失败、非法输入 |
| `ThermoValidationTest` | 3 | 全部独立验证点在声明容差内、乙醇-水 1+3 点结构、标定锚点不计入独立验证 |
| `SolverSelectorTest` | 7 | 非刚性/刚性选择、override 词汇与 BDF2 拒绝、系统属性钩子、边界与非法估计、BDF2 未实现、刚性 RK4 vs BDF1 证据 |

`com.chemical.core.thermo` 合计 **102 项全绿**（新增 46 + 既有 56）。本任务完成时全仓 JUnit **342 项 / 49 套件全绿**（同时包含并行 P3.5-2 PFR 的测试；`.\gradlew.bat cleanTest test` 实测）。
