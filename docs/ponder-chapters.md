# 实验手册（Ponder 式）章节清单

> 用途：V5 5.4「核心 3 章引导」的现状盘点与截图占位清单。
> **注意**：这是 `GuideScreen` 的文字 + 粒子全息手册，不是 Create 的 Ponder 场景动画；
> 截至 1.50.0 没有引入 Create/Ponder 类，也没有动画章节（见文末缺口）。

## 现有章节（代码事实）

来源：[`GuideScreen.java`](../src/main/java/com/chemical/client/GuideScreen.java) 的
`PAGES_PER_CHAPTER = {4, 3, 3, 5}`、`PAGE_TITLE_KEYS`、`PAGE_SHORT_KEYS`、`PAGE_LINE_KEYS`，
章节标题键 `chemical.guide.chapter.1..4`（en_us 值）：

| 章 | 标题键 / 英文 | 页数 | 页面主题（标题） |
| --- | --- | --- | --- |
| 1 | `chemical.guide.chapter.1` — Lesson 1: Setup | 4 | 加热套、反应容器、冷却夹套、温度计 |
| 2 | `chemical.guide.chapter.2` — Lesson 2: Reading | 3 | 温度 T 与 dT/dt、主/副反应速率、进度与操作 |
| 3 | `chemical.guide.chapter.3` — Lesson 3: Column & Control | 3 | 精馏柱、PID 控制器、流量诊断 |
| 4 | `chemical.guide.chapter.4` — Lesson 4: Apparatus Families | 5 | 容器、测量、蒸馏与接口、漏斗与工具、机器 |

- 合计 **4 章 / 15 页**；第 1–3 章 = **3 章 / 10 页**，即核心教学章节。
- 第 4 章是器材图鉴（P1.10 追加），属于参考章节，不是“3 章核心教学”的一部分。
- 章节按钮 A–D 都已接入（`chapterA`–`chapterD`），第 3 章有「高级」开关（`advancedToggle`）。
- 「预览」按钮在客户端生成 100 tick（5 s）的粒子全息，不依赖 Create/Ponder。

> 文档口径不一致：根 `README.md` 与 `docs/README.md` 仍写「Ponder 式 3 章 10 页」，
> 这是第 1–3 章的旧口径；代码实际是 4 章 15 页。本文件以代码为准，不修改 README（V5 写入范围限定）。

## 核心 3 章与截图占位路径

截图目录 `docs/images/ponder/` **尚未创建**（本轮不提交二进制），下列路径是待补占位；
拍图时建议 1920×1080、GUI 缩放 2、对应章节打开到第 1 页。

| 章 | 内容 | 截图占位路径 | 现有本地证据（`tools/gui_test/evidence/`，被 `.gitignore` 忽略） |
| --- | --- | --- | --- |
| 1 Setup | 加热套 + 容器 + 夹套 + 温度计装配 | `docs/images/ponder/ch1-setup.png` | `p39/30-guide.png`（手册总览）、`p36/20-guide.png` |
| 2 Reading | 反应釜面板读数：T、dT/dt、主/副速率、进度 | `docs/images/ponder/ch2-reading.png` | 无对应手册页截图；反应釜面板可参考 `p39/ui-fix/reactor-basic-real2.png` |
| 3 Column & Control | 精馏柱、PID、流量诊断；含「高级」页 | `docs/images/ponder/ch3-column.png` | `p39/31-guide-ch3-p1.png`、`32-guide-ch3-p2.png`、`33-guide-ch3-p3.png` |

补充：第 4 章如需展示，占位路径为 `docs/images/ponder/ch4-apparatus.png`；器材总览可用
[`art/previews/apparatus_sheet.png`](../art/previews/apparatus_sheet.png)。

## 缺口（V5 5.4 对照）

| 缺口 | 说明 |
| --- | --- |
| 无真实 Ponder 动画 | 只有文字页 + 客户端粒子全息；没有 Create Ponder 的旋转/拆装/分镜，也没有 `ponder` 注册 |
| 3 章主题与计划不同 | V5 5.4 建议的核心 3 章是 Vat/蒸馏/危害；现有核心 3 章是 Setup/Reading/Column，危害/药物没有独立章节 |
| 截图未入库 | `tools/gui_test/evidence/` 被 ignore；`docs/images/ponder/` 不存在，上表全是占位 |
| 第 4 章无截图证据 | 器材图鉴只有代码与语言键，没有手册内截图 |
| 无自动化测试 | `GuideScreen` 无 GUI 自动化；章节/翻页目前只有客户端人工验收（07 §7.5 第 22 条只写了「两章 7 页」旧口径） |

## 后续验收建议

1. 新增 3 章动画（或至少就地引导）时，保持 `GuideScreen` 无硬依赖；若接 Create Ponder，必须条件加载。
2. 每章至少 1 张入库截图（`docs/images/ponder/`），并更新 [store-page](store-page.md) 的素材清单。
3. 手册页数/章节变化时，同步根 README、`docs/README.md`、07 §7.5 的旧口径。
4. 客户端验收至少覆盖：4 个章节按钮、每章首/末页、第 3 章高级开关、预览全息 5 s 后关闭。
