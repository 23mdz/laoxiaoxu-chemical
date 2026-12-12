# 多语言现状（en_us / zh_cn）

> 1.50.0 只有 `en_us` 与 `zh_cn` 两个语言文件；V5 计划里的 `ja_jp` / `ru_ru` **尚未创建**，
> 本文件不伪造任何新语言翻译。

## 键数（2026-12-13 实测）

用 Python 读取 `src/main/resources/assets/chemical/lang/` 下两个 JSON 统计：

| 语言 | 文件 | 键数 | 空值键 | 备注 |
| --- | --- | --- | --- | --- |
| 英文 | `en_us.json` | **1321** | 0 | 基准语言 |
| 中文 | `zh_cn.json` | **1321** | 0 | 与 en_us 键集完全一致 |

- `en_us - zh_cn` 缺失：**0**
- `zh_cn - en_us` 多余：**0**
- 交集：**1321**
- 两语言值完全相同的键：**14**（专有名词/缩写等；不是空翻译）

复现命令：

```powershell
python -c "import json,io; en=json.load(io.open('src/main/resources/assets/chemical/lang/en_us.json',encoding='utf-8')); zh=json.load(io.open('src/main/resources/assets/chemical/lang/zh_cn.json',encoding='utf-8')); print('en_us',len(en)); print('zh_cn',len(zh)); print('missing_in_zh',len(set(en)-set(zh))); print('extra_in_zh',len(set(zh)-set(en))); print('shared',len(set(en)&set(zh)))"
```

## 键的分布（按前缀 top 15）

| 前缀 | 键数 | 说明 |
| --- | --- | --- |
| `chemical.substance.*` | 208 | 物质显示名 |
| `chemical.process.*` | 187 | 流程设备/参数/诊断 |
| `item.chemical.*` | 153 | 物品名 |
| `chemical.reaction.*` | 138 | 反应标题/说明 |
| `block.chemical.*` | 132 | 方块名 |
| `chemical.guide.*` | 127 | 实验手册章节/页/行 |
| `chemical.msg.*` | 55 | 聊天/命令消息 |
| `chemical.streams.*` | 42 | 流股表 |
| `chemical.controller.*` | 36 | PID/控制器 |
| `advancements.chemical.*` | 34 | 进度 |
| `chemical.reactor.*` | 34 | 反应釜面板 |
| `chemical.polymer.*` | 24 | 聚合物 |
| `chemical.route.*` | 20 | 路线浏览器 |
| `chemical.status.*` | 17 | 状态屏 |
| `chemical.pour.*` | 11 | 倒入量界面 |

其余前缀（`chemical.raw_material`、`chemical.overlay`、`chemical.tooltip`、`chemical.indicator`、
`chemical.drug` 等）合计覆盖剩余键。

## 约定

1. **en_us 是基准**：新增 UI 文案先加 en_us，再补 zh_cn；两个文件的键必须一一对应。
2. **不提交机器翻译/占位翻译**：`zh_cn` 的每条值都应是可读中文；新语言必须由能审校的人提交，
   不允许用 `TODO`、英文原文或直译器输出批量填充。
3. **键名用 `chemical.<domain>.<thing>`**：避免把可翻译文本写死在 Java 里（现有测试/实现基本遵守）。
4. 物品/方块名键由 `jar_audit.py` 校验：每个已注册器材在两语言里都必须有
   `item.chemical.<id>` / `block.chemical.<id>`（见 `tools/jar_audit.py` 的 lang 段）。
5. UI 文本长度：中文/英文长度差异不做自动换行测试，改文案后需要看真实 GUI（`runClient`）。

## 验证

- `gradlew test`：与语言相关的现有测试为 `GlossaryLangTest`、`ProcessScreenLangTest`、
  `ChemicalDamageTest`（两语言文件都要可解析/含键），不是全量键奇偶测试。
- `python tools/jar_audit.py`：校验器材物品/方块名在两语言里存在（缺失记 problem/warning）。
- CI（`.github/workflows/ci.yml`）**没有**单独的“全量 lang 键奇偶”步骤；上面的 Python 复现命令是当前唯一全量检查方式，
  建议后续加进 CI 或 `audit_data.py`。

## 新增语言的步骤（当有真实译者时）

1. 复制 `en_us.json` 为 `xx_xx.json`（例如 `ja_jp.json`），保持键完全相同。
2. 只翻译值，不改键；专有名词保留英文。
3. 用上面的 Python 命令确认 `missing/extra` 都为 0。
4. 跑 `gradlew test` + `python tools/jar_audit.py`；进客户端切语言检查关键界面（反应釜、连续设备面板、手册）。
5. 同步本文的键数表，并在 CREDITS/PR 里记录译者与审校者。

## 已知缺口

- 只有 `en_us` / `zh_cn`；`ja_jp`、`ru_ru` 不存在（V5 5.7 的“起步”未做）。
- `jar_audit` 只覆盖器材物品/方块名，不覆盖全部 1321 键。
- 没有自动 UI 溢出/截断测试；长文案（尤其德语/俄语风格）未验证。
- `docs/README.md` 里的测试数字与本文键数无关，但同类“数字会过期”的问题值得注意：改语言后请只更新本文实测表。
