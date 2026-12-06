# 01 项目概览

[文档库首页](README.md) · 上一章：[00 新手入门](00-新手入门.md) · 下一章：[02 架构](02-architecture.md)

> 适用版本：`chemical-1.46.0（Forge 1.20.1-47.4.28，Java 17）`　最后更新：2026-12-06

## 1.1 项目定位

Chemistry 是一个 **Forge 1.20.1 的“半拟真化学实验”模组**：玩家在 Minecraft 里搭建玻璃仪器、加热/冷却、
蒸馏/过滤/结晶，用 JSON 定义的物质与反应做真实感更强的实验。目标是“Create 式的空间工程乐趣 + 专业化工仿真内核”。

它同时是：

- **可扩展内容平台**：物质、反应、器材、规则、删除清单全部是 JSON；默认内容也是一个内容包。
- **纯 Java 仿真内核**：`com.chemical.sim` 不依赖 Minecraft，可单独跑 JUnit；游戏侧只是适配器。
- **可诊断的实验系统**：温度、相态、纯度、主/副速率、管网流量都能从面板/命令看到。

## 1.2 设计原则（不可破坏）

| 原则 | 含义 |
| --- | --- |
| 服务端权威 | 所有化学状态在服务端计算；客户端只渲染同步快照 |
| 质量守恒 | 反应/传输/注入只搬运或转化质量，不允许凭空产生或丢失（数值截断除外，需 clamp 并记录） |
| 数据驱动 | 引擎不硬编码具体物质；新增内容优先靠 JSON |
| ODE 内核 | 连续浓度/温度演化，不用“扣一份原料”的离散配方；全部化学反应走 ODE，没有一次性结算路径 |
| MC 边界 | `com.chemical.sim` 禁止 `import net.minecraft`；适配器负责单位与 NBT |
| 性能预算 | 20 网络/100 节点 <2 ms/tick；休眠、缓存、拓扑变化才重建 |
| 向后兼容 | 旧存档可读；旧 JSON 缺字段有默认值；已发布 API 不静默删除（1.34 删除的旧 API 见 08/09） |
| 可诊断 | 失败/超温/超压有阶段（phase）、速率、警告，可定位 |

## 1.3 当前能力

- 178→**208 种物质**（含乌洛托品、氨水、多聚甲醛、低聚物与 P4 离子/电解质等），熔沸点/密度/摩尔质量/热容/颜色/状态；
  其中 **25 种带分子结构图、28 种带官能团标签**（P3.6）。
- **137 条反应**：中和、沉淀、氧化还原、燃烧、酯化（可逆）、分解、电解精炼、蒸馏/过滤/萃取/结晶等。
  - **130 条 `op:"none"` 化学反应用 ODE**（全部 `solver:"ode"`，连续积分；其中 **13 条是多通道反应，
    共 28 个通道**，同底物按条件走不同通道）；**7 条单元操作**按 `duration_ticks` 节拍执行
    （见 [05 §5.8](05-content-schema.md)）。
- **99 件器材**（60 件可放置）：烧杯/烧瓶/冷凝管/分馏柱/滴加漏斗/分液漏斗/布氏漏斗/抽滤瓶/加热套/搅拌器/泵/管道/夹套等。
- **管网**：管道是节点（250 mL 缓冲），泵按有效 RPM 推流量；泵储罐 2 L（自动补水到 1 L 留出水桶空间），夹套通过式换热，蒸馏经管道送到接收瓶。
- **流程仿真（P3）**：`com.chemical.core` 的 species/thermo/stream/flowsheet/unitop 纯 Java 契约；P3.4 的 5 个连续设备
  （CSTR/真空闪蒸/管壳换热器/原料产品储罐/在线加热器）由固定步长 flowsheet 调度器驱动；第一条完整产线
  乙醇 + 乙酸 → 乙酸乙酯（两级闪蒸、回收、92.76 wt% 自动化口径），`chemical:protective_coating` 作为
  闪蒸罐/换热器的进阶材料（见 [11](11-p3-flowsheet.md)）。
- **P3.5 单元操作与热力学 tier-2**：活塞流反应器（串联 CSTR 1–100 段）、多级精馏（CMO 平衡级、
  标准案例 xD=0.759347/xB=0.216384、D\*=0.154 mol/s 设计受限）、液液萃取、冷却/蒸发结晶、对流干燥；
  NRTL 活度系数（τ=a+b/T）与 γ-φ 泡/露点/闪蒸/共沸，4 个二元对与 3 种溶解度数据；对应 5 个新方块
  `pfr_reactor`/`extractor`/`crystallizer`/`dryer`/`distillation_column` 与扩展 `ProcessScreen`
  （见 [P3.5 报告](p3/p3.5-report.md) / [11 §11.8](11-p3-flowsheet.md)）。
- **P3.6 结构沙盒 / 反应通道 / 路线发现**：`core/sandbox` 提供分子图、确定性规范键（Kekulé 芳香归一）、
  价态/元素/质量/电荷守恒、可扩展官能团子图匹配、反应模板与图变换，并把产物映射到已登记物质
  （未登记不造物性）；`Reaction.channels` 让同一底物按温度/溶剂/pH/官能团/催化剂活性/相态走不同通道，
  所有合格通道在同一 ODE 网络中按速率竞争；路线发现从实际反应网络计算多步路线，`/chemical routes`、
  可选 JEI 类别、`RouteScreen` 与 `/chemical vessel channels` 提供查询/查看入口（见 [12](12-p3.6-sandbox.md)
  / [P3.6 报告](p3/p3.6-report.md)）。
- **P3.7-1 资源世界生成（1.37.0 已含）**：盐岩/石灰石/硫矿/泥炭在主世界生成，配合原料物品与
  预处理链（盐→盐水/盐、石灰石→CaO/CO₂、硫→SO₂/H₂SO₄ 原料、生物质→糖/乙醇原料）闭合生存入口
  （见 [p3.7-worldgen](p3/p3.7-worldgen.md)）。
- **P3.7 聚合物/产品/生存经济（1.40.0）**：纯 Java `PolymerDescriptor`（PE/PS 的 DP/PDI、模型 Mn/Mw、
  Tg、密度、力学、加工/回收属性）；10 个产品物品 + 可放置 `polymer_insulation_block`；9 条设备/建筑替代
  配方真实消耗产品；机械/热解/溶剂三条回收闭环逐元素守恒；`SurvivalEconomySelfTest` 在真实 ServerLevel
  上闭合三条生存链（生物质→乙醇→乙酸乙酯→涂层；盐/石灰石/硫→盐水/盐/CaO/SO₂/H₂SO₄/HCl；乙醇→乙烯→
  聚乙烯 800.0 g→产品/回收），**303 checks**（见 [13](13-p3.7-economy.md) / [p3.7-economy](p3/p3.7-economy.md)）。
- **P3.8 趋势/PID/流程可视化（1.40.0）**：固定容量零分配 `TrendRecorder`、按订阅采样的
  `TrendService`（200 样本/包、400 样本后重同步）；`controller` 方块用离散 PID（抗饱和/测量微分/
  无扰切换/锁存故障）输出 0–15 红石，真实闭环 **40.193 °C**（设定 40 °C、末 60 s 带宽 **0.193 °C**、
  61 checks）；`BalanceSnapshot` 同时驱动 StreamTableScreen（三页/基础/高级）、`TopologyOverlay`
  （`B` 键）与 `/chemical balance`；实验手册扩到 3 章/10 页（见 [14](14-p3.8-visualization.md)）。
- **P3.9 存档/内容包/API（1.40.0）**：五个持久化 block entity 写 `data_version` 并按纯 Java 迁移链
  v1→v2（失败保留原 tag、update tag 不迁移；合成旧 tag + 真实磁盘 round-trip **41 PASS**）；内容包 schema v2 可声明
  物质/官能团/模板/反应/路线并原子加载；`com.chemical.api` 1.0.0 + ServiceLoader `DeviceModelProvider`/
  `PropertyProvider` 扩展（见 [P3.9 报告](p3/p3.9-report.md) / [p3.9-save-api](p3/p3.9-save-api.md)）。
- **P4 无机化学与通用沙盒（1.46.0，发布候选）**：P4.0 新增 24 个离子描述符、Davies 活度、电解质溶液与酸碱 pH、
  `IonicRegistry`、ionic audit/JSON schema；P4.1 提供 12 类无机模型、**20 条沙盒模板**与
  `SandboxReactionNetwork`/`MassActionKinetics`/`SandboxRuntime`（在 `ReactionEngine` 内按容器 opt-in，可回退）；
  P4.2 新增 **5 个流程设备**（压缩机、吸收塔、气体分离、焙烧炉、电解槽）及 core 模型、`ProcessUnits` 适配、
  方块、GUI 与 ServerLevel 自测；P4.3 提供皂化、氯碱、石灰、硫酸沙盒数据链与专用服务器单步证据；P4.4
  ContentPack schema v3 新增 `ionic_reactions`/`electrolytes`/`equilibria`/`sandbox_templates`/`chains`，运行时
  overlay 覆盖 templates/electrolytes/chains（`ionic_reactions`/`equilibria` 目前只校验、未消费）。**1.46.0 是
  release candidate**：2 h soak 与双客户端验收未完成，不得标 `RELEASE_VERIFIED`
  （见 [release-1.46.0](p4/release-1.46.0.md)）。
- **试剂获取**：`/chemical give substance <id> [克数] [纯度]` 填充手持容器或直接发放试剂瓶；所有方块被破坏时都会掉落自身（容器保留内容物）。
- **纯度/溶解态随数据持久化**：倒液、读档、重新放置、滴加漏斗都保留 assay，不再被重置为 100 %。
- **反应物理**：ODE 连续速率/温度/平衡（可逆反应按 Van't Hoff 变化）、催化剂失活（298.15 K 锚定的
  `deactivation_rate_per_s`/`deactivation_energy_kj_per_mol`/`rate_order`）与气相压力耦合（`a_i=x_iP/P0`、Le Chatelier），
  见 [03](03-simulation-kernel.md)。
- **红石自动化与教学**：机器/泵/滴加/温度计支持红石控制与 SWITCH 闭环控温，`chemical:lab_manual` Ponder 式实验手册（见 [04 §4.7](04-apparatus-network.md) / [06 §6.8](06-gameplay-and-instruments.md)）。
- **持久化**：滴加漏斗储液、冷却液、容器内容/纯度/压力全部 NBT 持久化；旧存档里的旧引擎状态机 NBT 在加载时被忽略并重置。
- **可视化**：反应釜面板（mol、dT/dt、主/副反应速率、漏斗/冷却、温度计配置）、机器功率/控制模式、夹套/泵状态屏。
- **可选兼容**：JEI 信息分类（compileOnly，无 JEI 不崩）、Create 映射层（无 Create 不崩）。

## 1.4 术语表

| 术语 | 定义 |
| --- | --- |
| 容器（container） | 克数/纯度/温度/体积/密封/溶解集合的数据模型；`IChemicalContainer` |
| 器材（apparatus） | JSON 定义的玻璃/金属器件；`ApparatusType` |
| 装置网络 | 由容器/泵/管道/夹套通过端口和管道组成的连通图 |
| 节点 / 边 | 网络里可 tick 的对象 / 两个节点之间的连接（管道本身也是节点） |
| 端口 / 密封 | `PortType` + `SealState`，决定能否连接与是否漏气 |
| ODE 反应 | `kinetics.solver:"ode"`（唯一化学路径），由 `com.chemical.sim` 连续积分 |
| 反应通道 | 同一反应内的可选子步骤（id/计量/动力学/焓/条件）；无 `channels` 时退化为单通道 |
| 结构沙盒 | `core/sandbox`：分子图/规范键/价态守恒/官能团匹配/反应模板/图变换；只做编目与显式模板，不预测反应 |
| 规范结构键 | 分子图换原子顺序/换显式隐式氢写法不变的确定性 key；用于结构去重与已登记物质映射 |
| 路线 | 从原料到目标的多步动力学步骤序列；由反应网络实时计算，只保证化学计量可达性 |
| 单元操作 | `op != "none"` 的 7 条数据条目，按 `duration_ticks` 节拍执行一次 |
| extent（反应进度） | 摩尔反应进度，用于极限试剂/部分转化（面板进度条） |
| phase（阶段） | `ode` / `operating` / `idle` / `finished`，供面板显示 |
| 催化剂失活 | 催化剂按浓度参与速率并按 `k_d(T)` 一阶衰减；补加催化剂试剂恢复活性 |
| 流程（flowsheet） | 世界装置图编译出的设备/边有向图；`PortGraph` + `FlowSolver` 在固定步长上求解 |
| 连续设备 | P3.4 的 CSTR/闪蒸罐/换热器/储罐/加热器与 P3.5 的 PFR/萃取器/结晶器/干燥器/精馏塔；物料以 mol/s 流股在设备间输运（不是批次容器） |
| 活度模型 / γ-φ | NRTL 给出液相活度系数，`y_iP = x_iγ_iPsat_i`（φ=1）；缺参数显式失败，ideal 只走单独命名 API |
| 精馏（CMO） | 恒摩尔流平衡级模型；N 只数塔内平衡级，全凝器不计、再沸器为独立边界；不是严格 MESH |
| PFR | 串联 CSTR 近似（1–100 段），逐段持留/温度/反应速率；段数越多越接近理想 PFR |
| 产线指标 | 单程转化率、总流程转化率、收率、选择性、纯度；口径见 [11 §11.7](11-p3-flowsheet.md) |

## 1.5 版本与兼容

- 当前发布：`chemical-1.46.0`（**release candidate**：2 h soak 与双客户端验收进行中，未标 `RELEASE_VERIFIED`）；
  历史版本见 [09](09-changelog-and-roadmap.md)。1.38.0/1.39.0 **未单独发行**，
  P3.7/P3.8/P3.9 合并为 1.40.0 一次交付。
- 旧存档：新字段有默认；删除内容时容器保留 id+质量，面板显示 missing，可用 `/chemistry vessel export|clear` 处理。
- 旧 API：保留至少一个大版本并在 [08](08-extending.md) 标注稳定性；1.34.0 删除的旧引擎/字段/API 列在 [09 §9.4](09-changelog-and-roadmap.md)。
- 1.35.0 是 **P3.4 里程碑**：新增 core 流程契约、5 个连续设备与产线内容，数据/旧存档向后兼容；
  新增 JSON 字段均可缺省，不需要迁移旧数据包（见 [09 §9.5](09-changelog-and-roadmap.md)）。
- 1.36.0 是 **P3.5 里程碑**：新增 tier-2 热力学、PFR/精馏/萃取/结晶/干燥 5 个设备与数据文件，属于新增内容；
  旧数据包/旧存档不需要迁移（见 [09 §9.6](09-changelog-and-roadmap.md)）。
- 1.37.0 是 **P3.6 里程碑**：新增结构沙盒、反应通道（13 反应/28 通道）、路线发现/命令/JEI/RouteScreen 与
  `/chemical vessel channels`；物质结构/官能团与反应通道均为可选字段，旧数据包/旧存档不需要迁移
  （见 [09 §9.7](09-changelog-and-roadmap.md)）。同版包含 P3.7-1 资源世界生成。
- 1.40.0 是 **P3.7–P3.9 合并里程碑**：新增资源/聚合物/产品/回收与生存经济（P3.7）、趋势/PID/流程
  可视化（P3.8）、存档 v2 迁移/内容包 v2/公共 API 1.0.0（P3.9）。旧存档自动迁移（失败原样保留）；
  内容包 v1 语义不变（v1 声明 `content` 段被拒绝）；API 只增不改。1.38.0/1.39.0 未单独发行
  （见 [09 §9.8](09-changelog-and-roadmap.md) 与 [P3.9 报告](p3/p3.9-report.md)）。
- 1.46.0 是 **P4 无机化学与通用沙盒里程碑（发布候选）**：P4.0–P4.4（离子/电解质、12 类无机模型与
  20 条沙盒模板、5 个流程设备、皂化/氯碱/石灰/硫酸数据链、ContentPack v3）。当前口径：208 物质 /
  137 反应（130 ODE + 7 单元操作）/ 13 通道反应 / 28 通道 / 20 模板 / 5 设备 / 895 JUnit（119 套件）/
  2091 SELFTEST；2 h soak 与双客户端未完成（见 [release-1.46.0](p4/release-1.46.0.md)）。
