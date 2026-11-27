# 资源生成器 mcgen.py

一个 JSON 规格书 → 贴图 + 模型 + blockstate + 语言文件 + 预览图。两种出图来源：
程序化（默认，确定性）和本机 ComfyUI 的 SDXL（可选）。

## 命令

```bat
python art\mcgen.py list  --spec art\specs\chemical.json      :: 列出规格条目
python art\mcgen.py build --spec art\specs\chemical.json      :: 程序化生成全部（16px）
python art\mcgen.py build --spec art\specs\chemical.json --size 32
python art\mcgen.py ai    --spec art\specs\chemical.json --id chemical_flask --size 32 --seed 7
python art\mcgen.py logo  --seed 3                            :: 调 SDXL 出模组 logo -> art\logo_128.png
python art\mcgen.py sheet --spec art\specs\chemical.json      :: 只重出预览拼图
```

`build` 输出：

```
assets/<ns>/textures/item/<id>.png        物品贴图
assets/<ns>/textures/block/<id>.png       方块贴图
assets/<ns>/models/item/<id>.json         物品/方块物品模型
assets/<ns>/models/block/<id>.json        cube_all 方块模型
assets/<ns>/blockstates/<id>.json         单变体 blockstate
assets/<ns>/lang/{en_us,zh_cn}.json       语言文件
art/previews/<ns>_sheet.png               8 倍预览拼图
```

## 规格书格式

```json
{
  "namespace": "chemical",
  "items": [
    {"id": "chemical_flask", "shape": "bottle", "base": "#3ea55a",
     "glass": "#cfe9f5", "cork": "#8a5a2b", "liquid": 0.55,
     "display": "Chemical Flask", "display_zh": "化学烧瓶",
     "prompt": "glass bottle two thirds filled with bright green liquid, brown cork"}
  ],
  "blocks": [
    {"id": "chemical_reactor", "shape": "machine", "base": "#8f9aa6",
     "accent": "#3ea55a", "display": "Chemical Reactor", "display_zh": "化学反应釜"}
  ]
}
```

- `shape`：`bottle` `tube` `ingot` `dust` `crystal` `machine` `pipe`
- `base` 主色；`accent` 第二色；`glass`/`cork` 仅 bottle/tube；`liquid` 0–1 液面
- `prompt`：仅 `ai` 子命令使用，写成"物体+关键细节"，不要写画风（程序已拼好 MC 风格模板）
- 颜色用 `#rrggbb`，程序自动派生高光/暗部

## 新增形状

在 `SHAPES` 里加一个函数 `def shape_xxx(d, size, s)`，用 16×16 整数坐标画；
所有坐标写成 `x * k`（k = size/16）即可自动支持 32/64 尺寸。

## 已知边界

- `ai` 通道会把背景残渣一起带进贴图，偶尔需要重跑或换 seed；物品贴图默认用程序化更稳
- SDXL 出 16×16 会糊，`ai` 建议 `--size 32`
- `logo` 直接全幅出图不抠背景，适合当模组图标（mods.toml 的 `logoFile`）
