# 跨模组产线示例（headless，只读）

本目录是 [`V17-L3-开发者指南.md`](../../系统设计/V17-L3-开发者指南.md) §12 的可编译示例：
用 V17.1 的公开 `FlowsheetBuilder`、`SimpleMaterialStream`/`SimpleInventory`（在示例求解器里）、
`DeviceModelProvider` 和 `SolverSpi`，把 addon 的进水/加热/收集模型与本体内置的
`chemical.mixer`/`chemical.pump` 组成一条 headless 产线，再用本体内置 `chemical:sequential`
与 addon 自己的 `examplepack:line_solver` 各解一次。

> 这是文档示例，不是 `chemical_test_industry` 的一部分，也不参与 Chemical 的
> Gradle 构建（与 `ExampleDevice.java` 相同）。它是 **headless flowsheet**，
> 不涉及方块、BlockEntity、GUI、世界 tick 或世界内管网。

## 文件

| 文件 | 内容 |
| --- | --- |
| `ExampleDevices.java` | 进水 `Feed`、+10 K 加热 `Heater`、收集 `Sink` 三个 `FlowDevice`，以及对应的三个 `DeviceModelProvider` |
| `ExampleSolver.java` | 单程拓扑 `SolverSpi`；边流用公开 `SimpleMaterialStream`，每设备库存用公开 `SimpleInventory`；失败一律返回 `SolveReport` |
| `ExampleProductionLine.java` | 注册、用 `FlowsheetBuilder` 组线、两种求解器运行与结果检查的入口 |
| `README.md` | 本文件 |

## 编译与运行

在仓库根目录（Windows PowerShell，Java 17）：

```powershell
$out = Join-Path $env:TEMP 'v17-example-line'
javac -encoding UTF-8 -Xlint:all -cp build\libs\chemical-0.0.1-alpha.jar -d $out `
(Get-ChildItem docs\developers\example-pack\line -Filter *.java).FullName
java -cp "$out;build\libs\chemical-0.0.1-alpha.jar" examplepack.line.ExampleProductionLine
```

本次提交前实测：`javac exit=0`（无警告），`java exit=0`，输出：

```text
API 1.1.0
extend(chemical:water): OK feed
built-in model ids: [chemical.mixer, chemical.splitter, chemical.pump, chemical.tank, chemical.compressor]
device model ids: [chemical.mixer, chemical.splitter, chemical.pump, chemical.tank, chemical.compressor, examplepack.line_feed, examplepack.line_heater, examplepack.line_sink]
custom  solver=examplepack:line_solver status=CONVERGED water=0.1 T=308.15 P=201325.0
builtin solver=chemical:sequential status=CONVERGED water=0.1 T=308.15 P=201325.0
line: OK
```

（产线：两个 0.05 mol/s 的 `water` feed → `chemical.mixer`（2 入口）→ `chemical.pump`
（+100000 Pa）→ addon heater（+10 K）→ addon sink；sink 为 0.1 mol/s、308.15 K、201325 Pa。）

## 它演示了什么

- **版本**：V17.1 的 API 版本为 `1.1.0`（`1.0.0` 的 additive 升级）；示例入口要求
  `requireCompatible("1.1.0")`。只要求 `1.0.0` 无法排除没有上述新类型的旧 `1.0.0` 构建。
- **内置所有权可扩展（V17.1）**：`chemical:water` 已由本体预注册为 `chemical` 拥有的基础定义，
  示例的 `extend(chemical:water)` 成功；`effectiveAttributes` 含新增键。公开 `register`
  仍拒绝 `owner=chemical`（`NOT_OWNED`），`chemical` 命名空间保留给本体。
- **内置设备模型**：`ApiExtensions.builtinDeviceModelIds()` 列出 5 个 service-free 模型；
  `ApiExtensions.deviceModelIds()` 返回内置 + addon（内置在前）。示例用
  `ApiExtensions.deviceModel("chemical.mixer")` / `"chemical.pump"` 创建本体模型。
- **设备类型绑定模型**：`DeviceSpi.Descriptor` 的 5 参构造带 `modelId`；示例先用
  `ApiExtensions.registerDeviceModel` 注册模型，再注册带 `modelId` 的设备类型。
- **流股/库存/图**：示例求解器用公开 `SimpleMaterialStream`/`SimpleInventory`；
  `FlowsheetBuilder` 构建并校验图（`FlowsheetApi.validateTopology`/`compile` 也可直接使用）。
- **求解器**：自研 `ExampleSolver` 与 Chemical 内置 `chemical:sequential` 都接受同一
  `Flowsheet`，均返回 `CONVERGED`；`Sink` 只保存输入流快照。

## 明确限制（V17.1）

1. **内置设备模型清单有限**：只有 `chemical.mixer`/`chemical.splitter`/`chemical.pump`/
   `chemical.tank`/`chemical.compressor` 这 5 个 service-free 单元操作。加热器、换热器、闪蒸、
   反应器、分离等需要热力学/反应服务的模型不在内置清单里，仍由 addon 用
   `DeviceModelProvider` 提供（示例的 heater 就是 addon 模型）。
2. **不是世界内产线**：没有方块/BlockEntity/端口/管网/tick 接入，只有 flowsheet 计算；
   V17.1 的 `ChemicalApi`/`DeviceSpi` Javadoc 也明确把方块/GUI/世界 tick 排除在 v1 之外。
3. **所有权限制**：基础 owner 才能 `update`/`remove`；addon 只能 `extend`；扩展不能写基础键
   （`IMMUTABLE_BASE`）或别人已占的键（`EXTENSION_CONFLICT`）；`chemical` 命名空间保留。
   旧的 1.0.0 基线（无内置预注册）才会让 `extend(chemical:water)` 得到 `UNKNOWN_ID`；如要兼容
   旧构建，捕获后记录警告并跳过。
4. **无研究 API**：研究/进度数据由 addon 自建（§11）；V17.1 明确它不在 v1 公共 API 内。
5. **默认求解器不可替换**：`chemical:sequential` 保持默认；addon 求解器按 id 或能力显式选择。
6. **不要在 mod 的 common setup 里调用 `ChemicalApi.reset()` / `ApiExtensions.reset()`**：
   示例入口按独立 JVM 运行，不需要 reset；reset 会清空共享注册表（内置所有权/内置模型会恢复，
   addon 注册不会保留），只适合测试隔离。

完整背景、所有权与设备模型说明见
[`V17-L3-开发者指南.md`](../../系统设计/V17-L3-开发者指南.md) §12，以及
[`V17-06-独立验收报告.md`](../../系统设计/V17-06-独立验收报告.md) §2.5、§5 与文末 V17.1 修复记录。
