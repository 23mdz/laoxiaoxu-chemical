## 这个 PR 做了什么

<!-- 1–3 句；关联 issue 用 Fixes #123 / Closes #123。 -->

## 类型

- [ ] Bug 修复
- [ ] 新功能 / 玩法
- [ ] 数据（物质/反应/物性/内容包）
- [ ] 兼容层（JEI/Create 等）
- [ ] 文档 / 模板
- [ ] 构建 / CI
- [ ] 性能优化

## 影响面

| 项 | 说明 |
| --- | --- |
| 是否改公共 API | 否 / 是（只增？弃用？） |
| 是否改存档 schema | 否 / 是（迁移已补？） |
| 是否改数据格式 | 否 / 是（审计通过？） |
| 是否新增硬依赖 | 否 / 是（为什么必须） |
| 是否默认开启新行为 | 否 / 是（可配置项？） |

## 测试证据（真实命令 + 真实结果）

| 命令 | 结果 |
| --- | --- |
| `.\gradlew.bat test --console=plain` | 例如 `BUILD SUCCESSFUL`，1366 tests / 0 failures |
| `python tools/audit_data.py` | 例如 `problems=0 warnings=0` |
| `.\gradlew.bat build --console=plain` | 例如 `BUILD SUCCESSFUL` |
| `pwsh -File tools/verify.ps1 -SkipClient` | 例如 `PASS=2322 FAIL=0 walkthroughs=29/0` |
| `python tools/jar_audit.py` | 例如 `problems=0 warnings=0` |
| `python tools/check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn` | 例如 `RESULT: OK (2 language(s) checked; ...)`，`en_us`/`zh_cn` 100% 且 0 占位符错误 |

<!-- 只粘贴真实输出；没跑就写“未运行/未验证”，不要编造。 -->

## 数据审计

- [ ] 新增/修改的 JSON 已通过 `tools/audit_data.py`
- [ ] `op:none` 反应使用 `solver:"ode"`；多通道反应动力学写在 channel 内
- [ ] 新增 `structure` 与 `formula`/`molar_mass` 一致；未登记产物显式 `UNREGISTERED`
- [ ] 热力学数据有 `source`，没有为了通过而 clamp/造值

## 不提交内容

- [ ] 没有提交 jar / 二进制 / `release/*.jar` / `build/` / `run/`
- [ ] 没有提交密钥、令牌、个人信息、未脱敏日志
- [ ] 新素材有来源与许可，并已更新 `ASSET_NOTICE.txt`（如适用）

## 内容红线

- [ ] 不包含“怎么做”的操作指南（试剂/配比/条件/步骤/收率）
- [ ] 不提供可执行危害指南；事故效果按 `SafetyRegistry` 可配置
- [ ] 药物内容只做游戏内效果语义，不写剂量/用法/真实生理指导
- [ ] 不做违禁品现实法律判定/提示

## 兼容性与文档

- [ ] 客户端/服务端同版本行为已考虑
- [ ] JEI/Create 等兼容层仍然条件加载，无硬依赖
- [ ] 公共 API 只增不改；破坏性变更已标注并升版本
- [ ] 存档迁移有测试（改 schema 时）
- [ ] 文档已同步（`docs/`、README 数字、语言键）
- [ ] 新 UI 文案 en_us/zh_cn 键一一对应，无机器翻译

## 翻译 / 多语言（如适用）

- [ ] 语言文件名 `xx_xx.json`（小写 `语言_地区`），键集与 `en_us.json` 一致；未改键名、未删键
- [ ] `en_us`/`zh_cn` 保持 100% 完整；其他语言 ≥95%，0 空值、0 占位符错误
- [ ] `python tools/check_lang.py --min 0.95 --strict-placeholders --require-complete en_us,zh_cn` 通过
- [ ] 已运行 `python tools/test_check_lang.py`（如改动检查器）
- [ ] 占位符 `%s` / `%1$s` / `%d` / `%.1f` / `%n` / `%%` 原样保留；重排语序使用定位索引；字面 `%`（如 `20%,`）未被误改
- [ ] 术语遵循 [docs/developers/LANG-GLOSSARY.md](../docs/developers/LANG-GLOSSARY.md)（社区校对中）；未使用机器翻译/占位翻译/空值
- [ ] 新语言注明译者与审校者；缺键回退 `en_us` 的现有行为未被改动
- [ ] `verify.ps1 -SkipClient` 的 `LANG: OK`；新语言已切目标语言做关键界面抽查（未做请写在“未验证”）

## 截图 / 证据（UI 改动必填）

<!-- 贴图或用 tools/gui_test/evidence/ 下的本地路径说明，不要提交 ignore 目录的大文件。 -->

## 未验证 / 已知限制

<!-- 明确写没跑的部分，例如“未做双客户端验收”。 -->
