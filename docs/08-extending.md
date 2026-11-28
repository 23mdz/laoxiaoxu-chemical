# 08 扩展指南

[文档库首页](README.md) · 上一章：[07 测试与性能](07-testing-and-performance.md) · 下一章：[09 版本与路线](09-changelog-and-roadmap.md)

> 适用版本：`chemical-1.30.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-11-28

## 8.1 加物质

1. 在 `data/chemical/substances/` 新建 JSON（数组或 `{"substances":[...]}`）。
2. 必填：`id/formula/state/molar_mass/density/melting_c/boiling_c`；显示名/颜色/flags 可选但有默认。
3. 运行 `python tools/audit_data.py` 检查引用；`/chemistry reload` 热加载。

## 8.2 加反应（legacy 或 ODE）

**legacy**：只写 `inputs/outputs/duration_ticks/min_temperature` 等，引擎一次性结算。

**ODE**：补 `kinetics` 并设 `"solver":"ode"`：

```json
"kinetics": {
  "order": 2,
  "rate_constant_per_s": 0.5,
  "activation_energy_kj_per_mol": 15,
  "orders": {"hydrochloric_acid": 1, "sodium_hydroxide": 1},
  "solver": "ode"
},
"enthalpy_kj_per_mol": -57.3
```

标定方法：

1. 选定工作温度与目标 95% 转化时间 `t95`（秒）。
2. 由级数反推 `k(T)`：一级 `k≈3/t95`；二级等浓度 `k≈19/(t95·C0)`。
3. `k(298)=k(T)·exp(Ea/R·(1/T−1/298))`。
4. `A0` 不用写：适配器由 `k(298)` 与 `Ea` 计算。
5. `ΔH` 用文献/现有 `enthalpy_kj_per_mol`；没有则用 `exotherm × 批热容 / 批摩尔数` 估算。
6. 运行 JUnit/自测：曲线平滑、无 NaN、质量守恒 ±0.5%。

可逆反应：设 `reversible:true` 与 `keq`；适配器自动展开正/逆两条基元反应。

## 8.3 加器材

在 `assets/chemical/apparatus/builtin.json`（或数据包同名文件）添加：

```json
{"id":"my_flask","name_en":"My Flask","name_zh":"我的烧瓶","shape":"flask",
 "capacity":500,"capacities":[250,500,1000],"flags":["PLACEABLE","REACTOR"],
 "port_type":"GROUND_JOINT","condensing_efficiency":1.0,"behaviors":[],
 "color":"#CFE9F5","prompt":"glass flask"}
```

- 内置器材随 jar 注册方块/物品；**运行时新增**的 `PLACEABLE` 器材使用通用方块 `chemical:apparatus`（NBT id），`/chemistry give apparatus <id>` 获取。
- 外观由 `shape` 与生成脚本决定；新 shape 需要模型/贴图管线。
- 删除/覆盖：`content_pack.json` 或同名覆盖文件。

## 8.4 加节点行为 / 反应操作

```java
NetworkNodeBehaviorRegistry.register(new NetworkNodeBehavior() {
    public String id() { return "my_behavior"; }
    public void onNetworkTick(NetworkNode node, ApparatusNetwork net) { /* ... */ }
});
```

- 器材 JSON `behaviors:["my_behavior"]` 即启用；未知行为被忽略并记录。
- 反应操作：`OperationRegistry.register("my_op", (engine, reaction) -> { ... });`，JSON `op:"my_op"`。
- 行为/操作实现需要 Java；**使用**完全由 JSON 决定。

## 8.5 规则扩展

- `thermo/`：给物质补比热（J/g/K）。
- `acidity/`：pKa/酸碱强度；`indicators/` 颜色。
- `solubility/`：溶解度曲线；`solubility_rules/` 规则开关。
- `azeotropes/`：共沸组成/沸点。
- `passivation/`：钝化金属。
- `decomposition/`：高温分解。
- `safety/`：压力/暴沸/毒气开关。

字段细节见 [05-content-schema.md](05-content-schema.md)。

## 8.6 内容包与删除

```json
{"schema_version":1,"disabled":["water"],"removed":["some_reaction"]}
```

- 可来自任意模组数据包或 `config/chemical/content_pack.json`；按顺序合并。
- `schema_version` 大于当前会被拒绝。
- 删除后旧存档安全（missing 标记 + 导出/清除）。
- `/chemistry audit content` 报告引用缺失。

## 8.7 可选兼容

- **JEI**：`compat/jei` 信息分类，compileOnly 本地 jar；无 JEI 不加载。
- **Create**：`compat/CreateCompat` 条件映射（config/chemical/compat/create.json），无 Create 不崩。
- 新增兼容层必须条件加载，不能成为硬依赖。

## 8.8 API 稳定性

| API | 状态 |
| --- | --- |
| `SubstanceManager`、`ReactionRegistry`、`ApparatusRegistry`、`PortType/PortRegistry` | 稳定 |
| `IChemicalContainer`、`ContainerTransfer`、Capability | 稳定 |
| `reaction.Stoichiometry`、`chemistry.ThermalModel` | 稳定（1.27+） |
| `sim.*` 内核 | 实验（1.28+，接口可能扩展） |
| `NetworkNodeBehavior`、`ReactionOperation` | 稳定（1.21+） |
| `compat.jei.*`、`compat.CreateCompat` | 实验 |

已发布 API 删除前需标注 `@Deprecated` 并保留至少一个大版本。

## 8.9 测试建议

- 纯数据：`audit_data.py` + 游戏 `/chemistry dump ...`。
- ODE 参数：JUnit 固定/变温曲线 + 质量/能量守恒。
- 新器材/行为：自测（无头）暴露最小用例在 `com.chemical.debug`。
- 兼容层：无依赖环境启动冒烟 + 条件加载日志。
