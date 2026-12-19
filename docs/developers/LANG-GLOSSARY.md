# 语言术语表（LANG-GLOSSARY）

> **状态：社区校对中（community review in progress）** · V13 · 2026-12-18
>
> 本表是 Chemical 多语言的第一版术语约定，**尚未经过外部译者或审校者定稿**。欢迎在 issue/PR 中提出修正；
> 校对完成后请更新本行状态与改动记录。表内 `zh_cn` 列是当前参考译法，不代表其余 8 语言已经翻译完成。
>
> 适用文件：`src/main/resources/assets/chemical/lang/*.json`。`en_us.json` 是基准语言，也是运行时缺键回退语言；
> 新增语言（`ja_jp`、`ko_kr`、`ru_ru`、`de_de`、`fr_fr`、`es_es`、`pt_br`、`zh_tw`）按本表理解英文术语，再用目标语言习惯表达。
>
> 使用约定：
> 1. **不改键名、不删键**；新语言复制 `en_us.json` 的键集。缺键在游戏内回退 `en_us`，但仍必须报告并补齐；
>    `en_us` / `zh_cn` 保持 100% 完整，其他语言首次提交 ≥95%（`--min 0.95`）。
> 2. **占位符原样保留**：`%s`、`%1$s`、`%d`、`%.1f`、`%n`、`%%` 不得翻译、删除或改写；需要调整语序时使用
>    `%1$s` / `%2$s` 定位索引。`%%` 是字面百分号。普通文本里的 `20%,` / `0 %.` 不是占位符。
> 3. 术语优先按本表；表外术语沿用 `en_us` 的化学含义，不要按日常词义直译。同一概念在同一界面内保持一致。
> 4. 危害、事故与药物词只表达**游戏内抽象效果与数据语义**；不写现实操作、剂量、医疗/毒理指导，不写违禁品制备或使用方式。
> 5. 不用机器翻译、占位翻译、英文整句拷贝（专有名词除外）与空值；每条值都应是可读的目标语言。
> 6. “定义 / 禁用译法”里的“现有”指当前 `zh_cn.json` 已出现的写法，列为待社区校对项，不代表本表已强制改键。

## 1. 元素与基础物质（Elements & substances）

| en | zh_cn | 定义 / 禁用译法 |
| --- | --- | --- |
| hydrogen | 氢气 | 元素 H、单质 H₂；物质名用“氢气”，元素泛指写“氢（元素）”；不要把物质名译成单字“氢” |
| oxygen | 氧气 | 单质 O₂；元素泛指用“氧”；不要与“氧化物”混用 |
| chlorine | 氯气 | 单质 Cl₂；危害按六类抽象效果表达；不要把物质名译成“氯” |
| sodium | 钠 | 金属单质 Na；化合物中的钠仍用“钠”，不要音译 |
| sulfur | 硫 | 元素/单质 S；不要用“硫磺”作物质名（矿石/原料俗名在对应键里保留） |
| carbon | 碳 | 元素 C；木炭、活性炭等用“炭”，不要与“碳”混用 |
| water | 水 | H₂O；作为纯物质/溶剂译“水”，不要译成“水溶液” |
| hydrogen chloride | 氯化氢 | 气体 HCl；不要与 hydrochloric acid“盐酸”混用 |
| hydrochloric acid | 盐酸 | HCl 水溶液；不要译成“氯化氢” |
| sulfuric acid | 硫酸 | H₂SO₄；不要用旧称或俗名作 UI 名称 |
| sulfur dioxide | 二氧化硫 | SO₂；不要写成“亚硫酸酐” |
| sodium chloride | 氯化钠 | NaCl；俗名“食盐/岩盐”仅用于对应矿物或生活化文本，UI 名称用“氯化钠” |
| sodium hydroxide | 氢氧化钠 | NaOH；不要用“烧碱/火碱”作 UI 名称（可在释义中提及） |
| ammonia | 氨气 | NH₃；不要译成“氨水”（氨水是溶液） |

## 2. 官能团与结构标签（Functional groups & structure tags）

| en | zh_cn | 定义 / 禁用译法 |
| --- | --- | --- |
| functional group | 官能团 | 决定分子性质的原子或基团；不要译成“功能组” |
| structure | 结构 | 分子结构（原子/键）；不要译成“构造” |
| hydroxyl | 羟基 | –OH；不要与 hydroxide“氢氧根/氢氧化物”都译成“羟基” |
| hydroxide | 氢氧根 / 氢氧化物 | OH⁻ 或金属氢氧化物；不要译成“羟基” |
| carboxyl | 羧基 | –COOH；不要译成“羧酸基” |
| carbonyl | 羰基 | C=O；不要与 carboxyl、ketone 混用 |
| aldehyde | 醛基 | –CHO；作基团用“醛基”，化合物类别用“醛” |
| ketone | 酮（酮羰基） | 含 C=O 的化合物类别；作结构标签可用“酮羰基”，不要只写“羰基” |
| ester | 酯（酯基） | –COO–；作标签用“酯基”，化合物类别用“酯” |
| methyl | 甲基 | –CH₃；不要译成“甲烷基” |
| alkyl | 烷基 | 饱和烃基；不要与 alkane“烷烃”混用 |
| alkene | 烯烃 / 烯基 | 含 C=C；作结构标签可用“烯基”，化合物类别用“烯烃” |
| alkyne | 炔烃 / 炔基 | 含 C≡C；作结构标签可用“炔基”，化合物类别用“炔烃” |
| aromatic | 芳香族（芳环） | 含芳香环；不要译成“香味/芳香剂” |
| amine | 氨基 / 胺 | –NH₂ 基团用“氨基”，化合物类别用“胺”；不要与 ammonia“氨”混用 |
| nitro | 硝基 | –NO₂；不要与 nitrate“硝酸根”、nitrite“亚硝酸根”混用 |
| halo | 卤代（卤基） | 卤素取代基；不要只译成“卤素”（丢失取代义） |
| acid (tag) | 酸性基团 | 结构标签 `acid` 指酸性官能团；不要与化合物类别“酸”混为一谈 |
| base (tag) | 碱性基团 | 结构标签 `base` 指碱性基团；不要与 alkali“碱金属”混用 |
| polymer | 聚合物 | 重复单元链；作标签时统一“聚合物”，不要译成“高分子材料” |
| ether | 醚 | R–O–R；不要与 ester“酯”混用 |

## 3. 单元操作与设备（Unit operations & equipment）

| en | zh_cn | 定义 / 禁用译法 |
| --- | --- | --- |
| reactor | 反应器 | 设备/界面统称；玻璃反应容器组合现有“反应釜”（Ponder/指南）；不要译成“反应炉” |
| reaction vessel | 反应容器 | 玻璃容器与附件组合；不要与 reactor 混用 |
| unit operation | 单元操作 | 设备级过程操作；不要译成“单元运营” |
| distillation | 蒸馏 | 按沸点差异分离；不要与“精馏”混用 |
| fractional distillation | 精馏 | 多级分离；工艺设备统一“精馏塔”；不要写成“分馏”作设备名 |
| distillation column | 精馏塔 | 工艺标题现有“平衡级精馏塔”；Ponder 现有“分馏柱”是待社区校对项 |
| condensation | 冷凝 | 蒸气变液体；不要译成“凝聚” |
| reflux | 回流 | 塔顶返回塔内的液流；不要译成“反流” |
| distillate | 馏出液 | 塔顶产品；不要译成“蒸馏液” |
| bottoms | 釜液 | 塔底产品；不要译成“底料” |
| feed | 进料 | 进入设备的物料；不要译成“喂养/饲料” |
| feed stage | 进料级 | 精馏进料位置；理论板语境可用“进料板” |
| absorber | 吸收塔 | 气体吸收设备（工艺吸收塔）；不要译成“吸收器” |
| compressor | 压缩机 | 工艺压缩机；不要译成“压缩器” |
| heat exchanger | 换热器 | 管壳式换热器；不要另造设备名 |
| pump | 泵 | 不要一律译成“水泵”（介质未必是水） |
| heating mantle | 加热套 | 实验室加热设备；不要译成“加热垫” |
| cooling jacket | 冷却夹套 | 夹套冷却设备；不要译成“水冷套” |
| magnetic stirrer | 磁力搅拌器 | 搅拌设备；不要与 mixer“混合器”混用 |
| mixer | 混合器 | 物料混合设备；不要译成“搅拌器” |
| crystallizer | 结晶器 | 连续结晶器；不要译成“结晶机” |
| dryer | 干燥器 | 对流干燥器；不要译成“烘干机” |
| extractor | 萃取器 | 液液萃取器；不要译成“提取器” |
| flash drum | 闪蒸罐 | 闪蒸分离容器；不要译成“闪蒸器” |
| gas separator | 气液分离器 | 设备；`gas separation` 另译“工艺气体分离” |
| electrolyzer | 电解槽 | 工艺电解槽；不要译成“电解器” |
| roaster | 焙烧炉 | 工艺焙烧炉；不要译成“焙烧器” |
| splitter | 分流器 | 物流分配设备；不要与 mixer 混用 |
| tank | 储罐 | 工艺储罐/储气罐按 key 区分；不要一律译成“水箱” |
| CSTR | 连续搅拌反应釜（CSTR） | 缩写保留 CSTR；不要只写“连续搅拌罐” |
| PFR | 管式活塞流反应器（PFR） | 缩写保留 PFR；“平推流”可作同义解释，UI 名称统一本表 |
| catalyst | 催化剂 | 不要用“触媒”作 UI 名称 |
| spent catalyst | 失效催化剂 | 诊断文本；不要译成“用过的催化剂” |
| catalyst poisoning | 催化剂中毒 | 与人体 chemical poisoning 区分；诊断里的“poisoned”可译“中毒” |
| gas separation | 工艺气体分离 | 设备标题；与 gas separator“气液分离器”区分 |

## 4. 工艺量、化学与数据术语（Process quantities & chemistry）

| en | zh_cn | 定义 / 禁用译法 |
| --- | --- | --- |
| conversion | 转化率 | 反应物转化比例；guide 现有“转化度”，社区校对统一为“转化率” |
| yield | 收率 | 产品收率；不要译成“产量” |
| selectivity | 选择性 | 目标产物选择性；不要译成“选择度” |
| purity | 纯度 | 纯度/质量分数；百分号按占位符 `%%` 保留 |
| molar mass | 摩尔质量 | g/mol；不要用“分子量”代替 |
| density | 密度 | 质量/体积；不要与“浓度”混用 |
| enthalpy | 焓 | 热力学量；路由面板现有“焓变” |
| formation enthalpy | 生成焓 | 数据字段必须保留 `source`；不要伪造数值 |
| heat duty | 热负荷 | 设备换热功率；不要译成“热占空比” |
| boiling point | 沸点 | 不要译成“沸腾点” |
| solubility | 溶解度 | 与“溶解性”区分，数据/表格语境用“溶解度” |
| pH | pH | 保留写法；不要译成“酸碱值/酸碱度” |
| titration | 滴定 | 不要译成“滴定分析”作界面短标签 |
| endpoint | 终点 | 滴定终点；不要译成“端点” |
| indicator | 指示剂 | 化学指示剂；不要译成“指标/指示器” |
| coolant | 冷却液 | 现有 `status.coolant` 用“冷却液”；夹套只接受水时用“冷却水”，不要一律“冷却剂” |
| holdup | 持留量 | 设备内滞留物料量；`Holdup level` 现有“持留液位” |
| residence time | 停留时间 | 不要译成“驻留时间” |
| reflux ratio | 回流比 | 精馏操作参数 |
| stages | 级数 | 精馏/萃取级数；guide 现有“理论板/板数”，按理论板语境保留 |
| phase equilibrium | 相平衡 | VLE 可写“气液平衡（VLE）”；不要译成“阶段平衡” |
| reaction channel | 反应通道 | 不要译成“反应频道” |
| reaction route | 反应路线 | 不要译成“路由”（network route 才另译） |
| intermediate | 中间体 | 路线中间产物 |
| byproduct | 副产物 | 不要译成“副产品” |
| raw material | 原料 | 不要译成“原材料”作路线标题 |
| formula | 分子式 | 不要译成“公式” |

## 5. 危害类别（Hazard classes）

| en | zh_cn | 定义 / 禁用译法 |
| --- | --- | --- |
| hazard class | 危害类别 | 六类毒性分类的总称；不要译成“危险等级” |
| corrosive gas | 腐蚀性气体 | 六类之一；灼伤皮肤、磨损护甲（游戏效果）；不要译成“腐蚀气体” |
| asphyxiant gas | 窒息性气体 | 六类之一；虚弱、视野变暗；不要译成“窒息剂” |
| nerve agent | 神经毒剂 | 六类之一；只表现迟缓等抽象游戏效果；不写现实毒剂名称、配方或使用方式 |
| fluoride | 氟化物（危害类） | 六类之一；带来虚弱与挖掘疲劳；不要写成“氟中毒” |
| pulmonary irritant | 肺刺激物 | 六类之一；引起反胃、迟缓；Ponder 现有“肺刺激”待统一 |
| systemic poison | 全身性毒物 | 六类之一；虚弱并中毒；Ponder 现有“全身毒”待统一 |
| toxic | 有毒的 / 毒性 | 通用描述；不要与“毒剂”混用 |
| toxic gas | 有毒气体 | 危害/诊断语境；与 hazard class 区分 |
| flammable | 易燃 | 不要译成“可燃的”作分类标签 |
| corrosive | 腐蚀性 | 与 corrosive gas“腐蚀性气体”区分 |
| safety setting | 安全设置 | 服务器可逐类关闭；不要译成“安保设置” |
| protection | 防护 | “wear protection”现有“戴好防护”；短标签不要写成“保护措施” |
| slowness | 迟缓 | 项目 UI 统一“迟缓”；不要与“缓慢”（原版效果名）在同一界面混用 |
| weakness | 虚弱 | 游戏内效果；不要译成“薄弱” |
| mining fatigue | 挖掘疲劳 | 原版效果名；不要译成“采矿疲劳” |
| nausea | 反胃 | 原版效果名；不要译成“恶心”作效果名（可作解释） |
| poison (effect) | 中毒 | 游戏内效果；`chemical poisoning` 另译“化学中毒” |

## 6. 药物 8 维与感染（Drugs & infection）

| en | zh_cn | 定义 / 禁用译法 |
| --- | --- | --- |
| drug | 药物 | 游戏内药物系统；不要用“毒品”作中性 UI 名称 |
| tablet | 药片 | 不要译成“片剂”作物品名 |
| dose | 剂量 | 游戏内效果等级；不写现实剂量、用法或给药指导 |
| effect direction | 作用方向 | 药片 8 个作用方向；不要译成“效果向量” |
| effect level | 效果等级 | 由剂量决定；不要写成“效果级别” |
| analgesic | 镇痛 | 药物 8 维之一；不要译成“止痛药”（那是药物类别） |
| antipyretic | 退热 | 药物 8 维之一；不要译成“解热药” |
| antibiotic | 抗生素 | 药物 8 维之一；现有 UI 统一“抗生素”，不要写成“消炎药” |
| antihistamine | 抗过敏 | 药物 8 维之一（药理义为抗组胺）；UI 标签用“抗过敏” |
| anesthetic | 麻醉 | 药物 8 维之一；不要译成“麻醉剂”作效果标签 |
| stimulant | 兴奋 | 药物 8 维之一；不要译成“兴奋剂”作效果标签 |
| sedative | 镇静 | 药物 8 维之一；不要译成“镇静剂”作效果标签 |
| hallucinogen | 致幻 | 药物 8 维之一；只写游戏内抽象效果，不描述具体幻觉或现实使用 |
| tolerance | 耐受 | 连续用药累积；不要译成“耐药性” |
| addiction | 成瘾 | 不要译成“依赖”；现有 UI 用“成瘾” |
| withdrawal | 戒断 | 停药后出现；不要译成“撤退” |
| infection | 感染 | 伤口感染与感染等级 |
| disinfectant | 消毒液 | 物品/提示；不要译成“消毒剂”作物品名 |
| antibiotic course | 抗生素疗程 | 不要译成“抗生素课程” |
| right-click | 右键 | 现有 UI 用“右键”；不要用“右击” |
| main hand | 主手 | Minecraft 术语；不要译成“右手” |

## 7. 事故与安全（Accidents & safety）

| en | zh_cn | 定义 / 禁用译法 |
| --- | --- | --- |
| accident | 事故 | 不要译成“意外/事件” |
| incident report | 事故报告 | 物品名；不要译成“事件报告” |
| accident type | 事故类型 | `Accident: %s` 现有“事故类型：%s” |
| tick | 游戏刻（保留 tick） | 现有文本保留 `tick`；不要译成“滴答/时钟周期” |
| overpressure | 超压 | 压力超过设定/额定；现有警告用“超压” |
| pressure explosion | 压力爆炸 | 死亡消息；不要译成“超压爆炸” |
| bumping | 暴沸 | 过热液体突然剧烈沸腾；不要译成“突沸/跳沸” |
| joint leak | 接口漏气 | 端口口径不匹配；不要译成“管道泄漏” |
| leak | 泄漏 | 通用泄漏；接口漏气用 joint leak 的“接口漏气” |
| chemical burn | 化学灼伤 | 伤害/死亡消息；不要译成“化学烧伤” |
| chemical poisoning | 化学中毒 | 死亡消息；与“中毒”效果/催化剂中毒区分 |
| toxic contents | 有毒物料 | 诊断文本；不要译成“有毒内容物” |
| purge | 排空 | 诊断动作；管线语境可译“吹扫”；不要译成“清洗” |
| unreadable record | 记录已损坏 | 事故报告提示 |
| safe output | 安全输出 | 控制故障时的安全输出值 |
| alarm | 报警 | 状态/控制；不要译成“警报器” |
| fault | 故障 | 状态灯三态之一；不要译成“错误” |
| warning | 警告 | 现有 UI 用“警告” |
| blocked | 堵塞 | 诊断；不要译成“阻塞” |
| hysteresis | 回差 | 温控参数；不要译成“滞后”（滞后是 lag） |
| setpoint | 设定值 | 控制参数；不要译成“设置点” |

## 8. 常见 UI 动词与界面术语（UI verbs & interface）

| en | zh_cn | 定义 / 禁用译法 |
| --- | --- | --- |
| confirm | 确认 | 按钮；统一“确认”，不要写“提交” |
| cancel | 取消 | 按钮 |
| close | 关闭 | 窗口/面板用“关闭”；阀门语境用“关” |
| open | 打开 / 开 | 容器/窗口用“打开”；阀门用“开” |
| refresh | 刷新 | 流股表按钮；不要译成“更新” |
| replay | 重播 | Ponder 按钮 |
| play | 播放 | Ponder 按钮 |
| pause | 暂停 | Ponder 按钮 |
| next | 下一步 | Ponder 步进；不要译成“下一个” |
| previous (prev) | 上一步 | Ponder 步进 |
| back | 返回 | 导航按钮 |
| done | 完成 | 状态/按钮 |
| apply | 应用 | 设置按钮；不要译成“申请” |
| reset | 重置 | 设置按钮；不要译成“复位” |
| clear | 清除 / 清通 | 数据用“清除”；管路阻塞语境用“清通” |
| search | 搜索 | `/chemical search` 子命令名保留 |
| toggle | 切换 | 叠加/开关；不要译成“拨动” |
| seal | 密封 | 容器状态；`Unsealed` 现有“已打开” |
| unseal | 打开（解封） | 容器状态；不要译成“未密封”作状态值 |
| pour | 倒入 | 容器转移；不要与“倒出”混用 |
| scoop | 舀出 | 现有 UI；不要译成“铲出” |
| insert (pump) | 注入 | 泵模式 push；现有 `msg.pump_insert` 用“充入”、`status.mode_insert` 用“注入”，社区校对统一 |
| extract (pump) | 抽取 | 泵模式 pull；不要译成“萃取”（萃取是单元操作） |
| attach | 安装（附件） | 现有“已安装”；不要译成“附加” |
| detach | 取下（附件） | 现有“已取下”；不要译成“分离” |
| capacity | 容量 | 容器容量；不要与 volume“体积”混用 |
| volume | 体积 | 当前体积；不要与 capacity 混用 |
| temperature | 温度 | 单位按 `°C` / `K` / `°F` 显示 |
| pressure | 压力 | 单位按 `kPa` / `bar` / `atm` 显示 |
| flow | 流量 | 不要译成“流速” |
| speed | 转速 | RPM 语境用“转速”；不要译成“速度” |
| status | 状态 | 面板/状态灯 |
| advanced | 高级 | 模式切换；不要译成“进阶” |
| basic | 基础 | 模式切换；不要译成“基本” |
| overlay | 叠加 | 世界叠加；不要译成“覆盖层” |
| right-click | 右键 | 现有 UI 用“右键”；不要用“右击” |
| mode | 模式 | 设备模式；不要译成“方式”作固定标签 |
| manual | 手动 | 控制模式 |
| redstone | 红石 | Minecraft 术语；不要译成“红石信号”作模式短标签 |
