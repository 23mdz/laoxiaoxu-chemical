# Chemical — Forge 1.20.1 开发环境说明

## 已安装 / 已配置

| 项目 | 位置或值 |
| --- | --- |
| JDK 17（Microsoft OpenJDK 17.0.21.1） | `F:\mod\tools\jdk17` |
| 系统默认 JDK 21（Oracle） | 未改动，`PATH` / `JAVA_HOME` 保持原样 |
| Gradle 8.8 | 项目自带 wrapper；发行版下载走腾讯镜像 |
| Forge（MDK） | `1.20.1-47.4.28` |
| mod id / 包名 | `chemical` / `com.chemical` |
| IDE | IntelliJ IDEA 2025.3，`C:\Users\13309\AppData\Local\Programs\IntelliJ IDEA 2025.3` |

## JDK 隔离方式

Forge 1.20.1 只能用 Java 17，而系统默认是 Java 21。`gradle.properties` 里已固定：

```properties
org.gradle.java.home=F:/mod/tools/jdk17
org.gradle.java.installations.paths=F:/mod/tools/jdk17
org.gradle.java.installations.auto-download=false
```

所以命令行 `gradlew` 和 IDEA 里的 Gradle 都跑在 17 上，系统里其他项目的 Java 21 不受影响，也不需要改全局环境变量。

## 常用命令

```bat
gradlew.bat build            :: 编译 + 出 jar -> build\libs\chemical-0.1.0.jar
gradlew.bat runClient        :: 启动开发客户端（带 mod）
gradlew.bat runServer        :: 启动开发服务端
gradlew.bat runData          :: 数据生成 -> src\generated\resources
gradlew.bat genIntellijRuns  :: 重新生成 IDEA 运行配置
```

IDEA：`File > Open` 选 `F:\mod\Chemical` 即可自动 Gradle 同步，运行配置里会出现 runClient / runServer。

## 镜像策略

- Gradle 发行版：`mirrors.cloud.tencent.com/gradle`
- Maven 依赖：阿里云 → BMCLAPI(Forge maven 镜像) → 腾讯 Nexus → 官方兜底，见 `settings.gradle` 与 `build.gradle`
- Mojang 的 client/server jar 与游戏资源没有可用镜像，走官方 CDN（首次 `runClient` 会下载几百 MB 资源）

## 注意

- 不要改全局 `JAVA_HOME`，也不要往系统 PATH 加 JDK 17，本项目已用项目级配置解决。
- 依赖下载卡住时：删掉 `C:\Users\13309\.gradle\caches\modules-2\files-2.1` 里对应目录后重试。
- 构建日志：`F:\mod\tools\build-compileJava.log`。
