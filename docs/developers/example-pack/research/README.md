# addon 自建研究记录示例（只读）

本目录演示 **Chemical V17/V17.1 没有研究/进度扩展 API** 时的推荐做法：addon 自带 JSON，
由 addon 自己的加载器读取、校验和保存进度。它不依赖 Chemical 的任何内部类，也不会被
`ExamplePack.load`、运行时内容包加载器或 Chemical 的研究/进度系统读取。

| 文件 | 用途 |
| --- | --- |
| `records.json` | schema 1 的研究记录示例（owner `examplepack`） |

## 最小 schema

```json
{
  "schema_version": 1,
  "owner": "examplepack",
  "records": [
    {
      "id": "examplepack:demo_coolant_basics",
      "title": "Demo coolant basics",
      "requires": [],
      "unlocks": ["examplepack:demo_coolant"],
      "notes": "自由文本"
    }
  ]
}
```

- `id` 必须是 `namespace:path`，且 namespace 等于 `owner`（可用公开的
  `NamespacedId.parse` 校验语法）。
- `requires` 引用本 addon 的研究记录 id；加载时自己检查存在性与无环。
- `unlocks` 只是标签列表，可以写 `chemical:water` 这类本体内容 id；Chemical 不会读取它，
  也不会因此解锁任何东西。
- 记录持久化由 addon 自己负责：例如写进自己的 BlockEntity NBT，或 `SavedData`。
  Chemical 的 `SaveSchema` / `MigrationRegistry` 只覆盖本体存档，不迁移 addon 数据。

## 放置与加载

- 建议放在 addon jar 的 `data/<modid>/research/records.json`（与运行时内容包的
  `data/chemical/` 分开；不要把研究记录放进 `data/chemical/`，那会被当作内容包资源）。
- 用 `YourMod.class.getClassLoader().getResourceAsStream("data/<modid>/research/records.json")`
  读取；或换成你喜欢的配置目录。不要期待 Chemical 提供 `ResearchSpi` 或注册表。
- 参考实现：`chemical_test_industry/src/main/java/com/chemical/testindustry/research/`
  的 `ResearchBook`（严格校验 schema/owner/前置存在/无环）与 `ResearchRecord`；
  测试模组的资源在 `chemical_test_industry/src/main/resources/data/chemical_test_industry/research/records.json`。
  本目录的 `records.json` 是同一形状的最小示例。
- 只有 addon 自己的 GUI/命令/BlockEntity 会用到这些记录；如要与本体主线进度互通，
  当前 V17/V17.1 没有公开入口（V17.1 的 `ChemicalApi`/`DeviceSpi` Javadoc 也明确
  “research/progression is not part of the v1 API”）。

背景与边界见 [`V17-L3-开发者指南.md`](../../系统设计/V17-L3-开发者指南.md) §11。
