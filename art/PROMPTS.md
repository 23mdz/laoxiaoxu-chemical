# MC 原生风格提示词（SDXL 本地 4090）

## 为什么原来的提示词不行

我第一版写的是"pixel art game item icon, 16-bit style"——SDXL 把它理解成高清插画加像素滤镜，
出来是 48px 一格的"假像素"，缩到 16×16 必然糊。MC 原版风格需要显式约束三件事：
**网格（真像素）／调色板（少色、平涂）／描边（1px 深色轮廓）**。

## 可用模板

正向：

```
Minecraft item texture, 16x16 pixel art upscaled with nearest neighbor,
visible large square pixels, single <物体>, vanilla Minecraft art style,
flat colors, hard pixel edges, one pixel dark outline, limited palette,
isolated on solid magenta background, inventory icon
```

反向：

```
3d render, smooth shading, gradient, blur, anti-aliasing, multiple objects,
sprite sheet, grid, pattern, frame, text, watermark, photorealistic, shadow,
background texture
```

参数：768×768，steps 36，cfg 8.5–9。单张约 6.4 秒（RTX 4090 Laptop 16 GB）。

## 实测经验

- 必写 `16x16 ... upscaled with nearest neighbor` + `visible large square pixels`，
  否则出的是高清插画
- 必写 `vanilla Minecraft art style` + `flat colors` + `one pixel dark outline` + `limited palette`
- 只写 `Minecraft potion item icon` 会跑成人物立绘/场景，物体必须写成 `single <物体>` 并描述关键细节
- `magenta background` 会被 SDXL 误当成物体内部颜色（瓶子内部变洋红），
  转换脚本里要用洋红 despill 去掉
- 同一个提示词换 seed 结果差异极大，**一次出 3–4 张再挑**，不要指望单张
- 768→16 结构会丢，768→32 明显更清楚

## 转换（SDXL 出图 → 游戏贴图）

```bat
python art\png_to_texture.py art\generated\xxx.png 输出.png --size 32 --colors 24
```

流程：边缘 flood fill 抠背景 → 取最大连通块 → 1px 腐蚀去毛边 → 洋红 despill →
裁切 → 正方补白 → **按逻辑像素网格取中位色**（`--no-grid` 可退回普通缩放）→
调色板量化 → 写 8 倍预览图。
