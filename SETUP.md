# Chemical — Forge 1.20.1 开发环境说明

## 已安装 / 已配置

| 项目 | 位置或值 |
| --- | --- |
| JDK 17（Microsoft OpenJDK 17.0.21.1） | `F:\mod\tools\jdk17` |
| 系统默认 JDK 21（Oracle） | 未改动，`PATH` / `JAVA_HOME` 保持原样 |
| Gradle 8.8 | 项目自带 wrapper；发行版走腾讯镜像 |
| Forge（MDK） | `1.20.1-47.4.28` |
| mod id / 包名 | `chemical` / `com.chemical` |
| 主类 | `src/main/java/com/chemical/ChemicalMod.java` |
| IDE | IntelliJ IDEA 2025.3（统一版，免费层） |
| Git | 已初始化，2 个提交 |

## JDK 隔离方式

Forge 1.20.1 只能用 Java 17，而系统默认是 Java 21。**仓库不再固定 JDK**：项目里的
`gradle.properties` 不含本机 JDK 路径，JDK 17 配置在用户级
`~/.gradle/gradle.properties`（本机为 `C:\Users\13309\.gradle\gradle.properties`）：

```properties
org.gradle.java.home=F:/mod/tools/jdk17
org.gradle.java.installations.paths=F:/mod/tools/jdk17
org.gradle.java.installations.auto-download=false
```

命令行 `gradlew` 和 IDEA 里的 Gradle 都跑在 17 上；系统里其他项目的 Java 21 不受影响，也不需要改全局环境变量。
换机器/换用户时需自己补一份用户级配置，仓库不再带本机路径；CI 由
`.github/workflows/release.yml` 的 `actions/setup-java` 提供 Java 17。

## 常用命令

```bat
gradlew.bat build            :: 编译 + 出 jar -> build\libs\chemical-0.1.0.jar
gradlew.bat runClient        :: 启动开发客户端（带 mod）
gradlew.bat runServer        :: 启动开发服务端
gradlew.bat runData          :: 数据生成 -> src\generated\resources
gradlew.bat genIntellijRuns  :: 重新生成 IDEA 运行配置
```

IDEA：`File > Open` 选 `F:\mod\Chemical`，自动 Gradle 同步；运行配置已生成
（`.idea\runConfigurations\` 里的 runClient / runServer / runData / runGameTestServer）。
首次打开若弹许可证对话框，选免费/试用均可，核心 Java 功能不需要订阅。

## 建模 / 图片工具

| 工具 | 位置 | 说明 |
| --- | --- | --- |
| Blockbench 5.2.2 | `F:\mod\tools\blockbench\Blockbench_5.2.2_portable.exe` | MC 模型 + 像素贴图编辑；已建桌面/开始菜单快捷方式；签名有效、已验证可启动 |
| SDXL 文生图（generate_image） | ComfyUI 本机服务 | 文字描述 → 1024/768 PNG，单张 6–30 秒；输出目录 `art/generated/` |
| Pillow 12（脚本） | DSH 自带 Python | 像素贴图、GUI 图、.mcmeta 动画条、等距预览 |
| `art/mcgen.py` | 项目内 | **通用资源生成器**：`art/specs/chemical.json` 规格书 → 贴图 + 模型 + blockstate + 语言 + 预览；`ai` 子命令直连本机 ComfyUI 的 SDXL |
| `art/png_to_texture.py` | 项目内 | SDXL 出图 → 抠背景 → 最大连通块 → 缩放 → 调色板量化 → 16/32 像素贴图 + 8 倍预览 |
| `art/gen_iso_preview.py` | 项目内 | 把方块贴图渲染成等距 3D 预览 PNG（开 Blockbench 前先看效果） |

资源目录已建好：`assets/chemical/{textures,models,blockstates,lang,sounds}`、
`data/chemical/{recipes,loot_tables,tags,advancements}`。

`png_to_texture.py` 用法：

```bat
python art\png_to_texture.py art\generated\xxx.png src\main\resources\assets\chemical\textures\item\foo.png --size 16 --colors 12
```

实测结论（已跑 3 轮）：
- 适合：物品图标、模组 logo、GUI 底图、粒子/概念图 —— 32×32 以上效果可用
- 不适合：16×16 vanilla 风格（768→16 结构会糊）、无缝方块贴图（无 tiling 节点）、
  严格的单物件构图（SDXL 经常一次画 2–6 个）
- 最佳组合：SDXL 出概念/配色参考 → 代码或 Blockbench 出最终 16×16 成品

## 已验证

- `compileJava` / `build` 成功，产出 `chemical-0.1.0.jar`
- `runClient` 启动到主菜单，日志出现 `Chemical loaded (Minecraft 1.20.1 / Forge)`
- 首次构建约 23 分钟（下载 + 合并/重映射 MC），之后增量构建约 30 秒
- 游戏资源已缓存（`C:\Users\13309\.gradle\caches\forge_gradle\assets`，约 630 MB）

## 镜像策略

- Gradle 发行版：`mirrors.cloud.tencent.com/gradle`
- Maven：阿里云 → BMCLAPI（Forge maven 镜像）→ 腾讯 Nexus → 官方兜底
  （见 `settings.gradle`、`build.gradle`）
- Mojang 的 jar / 游戏资源无可用镜像，走官方 CDN；偶尔单文件超时，重跑同一命令即可续传

## 注意

- 不要改全局 `JAVA_HOME`，也不要往系统 PATH 加 JDK 17。
- 依赖下载卡住：删掉 `C:\Users\13309\.gradle\caches\modules-2\files-2.1` 里对应目录后重试。
- 构建日志：`F:\mod\tools\build-compileJava.log`、`build-ide2.log`、`runclient.log`。
