# PCLFE 的 Forge profile 缺少 `jar` 字段：原因与修复

[文档库首页](README.md) · [00 新手入门](00-新手入门.md) · [07 测试与性能](07-testing-and-performance.md)

> 适用对象：使用 PCLFE（PCL 的分支启动器）启动 Forge 1.20.1 时，游戏在加载 mod 前就失败的情况。
>
> 先说结论：这是**启动器版本配置（profile JSON）的问题**，不是 Chemical 模组的 bug，也不是 Forge 版本范围或 Java 版本的问题。修复入口是启动器生成的 profile JSON，不需要改模组。

## 症状

- Forge 版本看起来能启动到很早期的阶段，但还没进主菜单/模组列表就失败；`Mods` 列表里既没有 Chemical，也没有其他 mod。
- 缺字段时，PCLFE 会把该 Forge profile 当作 vanilla jar 启动：启动命令的 `-cp` 主游戏 jar 指向 `versions\1.20.1\1.20.1.jar`，而 `-DignoreList` 里仍把 Forge version jar 当作重复项处理。于是 **vanilla 1.20.1 client jar** 与 **Forge client jar** 被当成冲突的两个模块，真正的 mod 加载阶段根本到不了。
- 在 PCLFE + Forge 47.4.29 上的实际复现（补 `jar` 之前）给出的崩溃是：

  ```text
  java.lang.module.ResolutionException: Module minecraft contains package com.mojang.blaze3d.systems,
  module _1._20._1 exports package com.mojang.blaze3d.systems to minecraft
  ```

  同一 profile 补上显式 `jar` 字段后，`-cp` 改用 `versions\1.20.1-forge-47.4.29\1.20.1-forge-47.4.29.jar`，不再包含 vanilla `1.20.1.jar`，启动到主菜单和 Mods 列表。
- 换成别的 Java、提高 Forge 版本、重装 Chemical，都不能修好这个问题；要把 profile 的 `jar` 字段补对。

## 正确的 profile 长什么样

以 `.minecraft\versions\1.20.1-forge-47.3.19\1.20.1-forge-47.3.19.json` 为例，顶层必须同时有 `id`、`inheritsFrom` 和 `jar`，且 `jar` 等于本 profile 的 `id`：

```json
{
  "id": "1.20.1-forge-47.3.19",
  "inheritsFrom": "1.20.1",
  "jar": "1.20.1-forge-47.3.19",
  "mainClass": "cpw.mods.bootstraplauncher.BootstrapLauncher"
}
```

同时，版本目录里要有同名的 jar 文件：

```text
.minecraft\versions\1.20.1-forge-47.3.19\
├─ 1.20.1-forge-47.3.19.json
└─ 1.20.1-forge-47.3.19.jar
```

几个容易写错的地方：

- `jar` 必须等于该 Forge profile 的 `id`（如 `1.20.1-forge-47.4.29`），**不是** `inheritsFrom` 的 `1.20.1`。
- 这个字段是 Forge profile 自己的；不要往 `versions\1.20.1\1.20.1.json` 这种 vanilla profile 里补。
- 不要手动改 `libraries`、`mainClass` 或 mod 的 `mods.toml` 来绕过它。

坏 profile 则是在 `id`/`inheritsFrom` 之外**没有顶层 `jar` 字段**。PCLFE 不会把它自动补成该 profile 的 `id`，于是按继承来的 vanilla jar 组装启动参数。Forge 安装器生成的 profile 也可能不显式写 `jar`，所以从别处复制版本目录、或换用 PCLFE 启动时，要特别检查这个字段。

## 自动修复（推荐）

仓库提供脚本 [tools/fix_pclfe_profile.ps1](../tools/fix_pclfe_profile.ps1)。它扫描 PCLFE 的版本目录，只对 **Forge profile** 操作：缺少 `jar` 就补成该 profile 的 `id`，写入前生成备份，写入后重新校验 JSON。

1. 先完全退出游戏和 PCLFE。
2. 在仓库根目录先预览（默认不写文件）：

```powershell
powershell -ExecutionPolicy Bypass -File tools\fix_pclfe_profile.ps1 "<PCLFE目录>\.minecraft"
```

3. 确认预览输出中的 profile 路径、`id` 和 `jar` 目标无误后，再写入：

```powershell
powershell -ExecutionPolicy Bypass -File tools\fix_pclfe_profile.ps1 "<PCLFE目录>\.minecraft" -Apply
```

也可以只处理一个 profile JSON：

```powershell
powershell -ExecutionPolicy Bypass -File tools\fix_pclfe_profile.ps1 "<PCLFE目录>\.minecraft\versions\1.20.1-forge-47.3.19\1.20.1-forge-47.3.19.json" -Apply
```

脚本行为说明：

- 默认只预览；加 `-Apply` 才写文件。写之前会在原文件旁生成 `.bak-YYYYMMDD-HHmmss` 备份。
- 只修 Forge profile；vanilla 和其他版本 JSON 会被跳过。
- 已有 `jar` 且与 `id` 不一致时，脚本不会悄悄覆盖，而是提示需要确认；确认要用 `id` 覆盖时加 `-Force`。
- 如果同目录缺少 `<id>.jar`，脚本会给出警告并返回失败：说明 Forge 安装不完整，需要重新安装 Forge，而不是只改 JSON。
- 退出码：`0` 正常（含预览/跳过），`1` 有无效 JSON、未解决问题或写入失败，`2` 缺少路径参数。

## 手动修复

不想运行脚本时，可以手动改：

1. 关闭游戏和 PCLFE。
2. 用文本编辑器打开对应 Forge 版本目录下的 `<id>.json`。
3. 在顶层对象中加入一行（注意上一行末尾要有逗号）：

   ```json
   "jar": "<该 profile 的 id>",
   ```

   例如 id 是 `1.20.1-forge-47.3.19`，就写 `"jar": "1.20.1-forge-47.3.19",`。
4. 保存为 UTF-8，确认版本目录里存在 `<id>.jar`。
5. 重新启动 PCLFE 并选择该 Forge 版本。

修改后可以用下面的 PowerShell 片段确认 JSON 合法、字段正确：

```powershell
$profile = "<PCLFE目录>\.minecraft\versions\1.20.1-forge-47.3.19\1.20.1-forge-47.3.19.json"
$j = Get-Content $profile -Raw -Encoding UTF8 | ConvertFrom-Json
$j.id
$j.inheritsFrom
$j.jar
Test-Path (Join-Path (Split-Path $profile) ($j.id + ".jar"))
```

预期 `jar` 与 `id` 一致，最后一条输出 `True`。

## 修复后怎么确认

1. 启动日志中出现的是你选择的 Forge 版本（如 47.3.19 或 47.4.29），而不是模块加载失败。
2. 主菜单的 `Mods` 列表能看到 `Minecraft 1.20.1`、`Chemical 0.0.1-alpha` 和对应的 Forge 版本。
3. 进入世界后，`/chemical` 命令树和设备右击界面可用（命令需要有权限；单人世界可在“对局域网开放”里允许作弊）。

本次 47.3.19 兼容验证使用的正是带 `"jar"` 字段的 profile；在该 profile 上，Forge 47.3.19 + Java 17/18 都能进入主菜单并加载 Chemical。若你看到的仍是“模块/类冲突、加载不到任何 mod”，先按本文修 profile，再去怀疑 Java、Forge 或模组。

## 如果 PCLFE 之后又写坏了 profile

脚本修好的字段可能被启动器重新生成覆盖。确认备份和修复都已生效后仍然复发，建议：

- 用能正确生成 `jar` 字段的启动器/方式重新安装 Forge（例如通过 Forge 官方安装器或启动器自带的 Forge 安装流程），不要只复制别人的版本目录。
- 把该 profile JSON（可隐去令牌等敏感信息）和启动日志反馈给启动器；这是启动器生成配置的问题。

不要通过提高 Chemical 的最低 Forge 版本、改 Java 版本或删除 mod 的方式“解决”它，那些都不是这个问题的原因。
