/**
 * Public, Minecraft-free extension API of the Chemical mod.
 *
 * <p>This package and the nested {@code *Api} contract types of
 * {@code com.chemical.core} form the stable API surface described by
 * {@link com.chemical.api.ApiVersion}. Mods and data-driven add-ons extend the
 * chemical engine without touching its implementation: device computation
 * models are contributed as {@link com.chemical.api.DeviceModelProvider}
 * ServiceLoader services, and physical/thermodynamic data is contributed as
 * {@code com.chemical.core.species.SpeciesApi.PropertyProvider} services. Both
 * are discovered and queried through {@link com.chemical.api.ApiExtensions}.
 *
 * <p>V17 adds owned, explicit registration for the industrial-ecosystem
 * surface. {@link com.chemical.api.ChemicalApi} is the entry point:
 * {@link com.chemical.api.SubstanceOwnership} enforces B-type ownership of
 * {@code namespace:path} substance ids, {@link com.chemical.api.DeviceSpi}
 * declares device types with ports, capabilities and a tick callback, and
 * {@link com.chemical.api.SolverSpi} registers flowsheet solvers with
 * capabilities, implementation versions and one default. These registries
 * require the registering mod to own the id's namespace and reject duplicate
 * ids instead of overwriting them; errors carry the stable fields of
 * {@link com.chemical.api.ApiContractException}. Version checks use
 * {@link com.chemical.api.ApiVersion}, schema migration uses
 * {@link com.chemical.api.SchemaVersion}, and the read-only example pack is
 * loaded through {@code com.chemical.content.ExamplePack} (content layer, so
 * this package keeps its JDK-plus-core-contract dependency rule). The contract is
 * written in {@code design-docs/系统设计/API-CONTRACT-v1.md} and the L3 guide
 * {@code design-docs/系统设计/V17-L3-开发者指南.md}.</p>
 *
 * <h2>Minimal runnable example</h2>
 *
 * <p>The example has two independent halves: contributing a device model (top)
 * and contributing a property provider (bottom). A full runnable version of
 * this example lives in the test source tree at
 * {@code src/test/java/com/chemical/api/ApiUsageExample.java}.</p>
 *
 * <pre>{@code
 * // (1) Implement the device-model SPI. 'create' returns a pure-Java
 * // FlowsheetApi.FlowDevice whose evaluate() writes its output streams.
 * public final class MyHeater implements DeviceModelProvider
 * {
 *     public String modelId() { return "example.my_heater"; }
 *
 *     public FlowDevice create(String deviceId, Map<String, Double> parameters)
 *     {
 *         double target = parameters.getOrDefault("targetTemperatureK", 350.0);
 *         return new FlowDevice()
 *         {
 *             public String id() { return deviceId; }
 *             public List<PortSpec> ports()
 *             {
 *                 return List.of(
 *                         new PortSpec("in", PortType.LIQUID, PortDirection.IN, 100.0, false),
 *                         new PortSpec("out", PortType.LIQUID, PortDirection.OUT, 100.0, false));
 *             }
 *             public void evaluate(DeviceContext context) throws DeviceException
 *             {
 *                 MaterialStream in = context.inputStreams().get("in");
 *                 MutableMaterialStream out = context.outputStreams().get("out");
 *                 out.clear();
 *                 for (SpeciesId species : in.components())
 *                     out.setMolarFlow(species, in.molarFlow(species));
 *                 out.setTemperatureK(target);
 *                 out.setPressurePa(in.pressurePa());
 *                 out.setPhase(in.phase());
 *             }
 *         };
 *     }
 * }
 *
 * // (2) Register it. Instead of the manual call you can ship
 * // META-INF/services/com.chemical.api.DeviceModelProvider and let reload()
 * // discover the class; ApiExtensions loads classpath services on first use.
 * ApiExtensions.registerDeviceModel(new MyHeater());
 * FlowDevice heater = ApiExtensions.deviceModel("example.my_heater")
 *         .orElseThrow()
 *         .create("heater-1", Map.of("targetTemperatureK", 350.0));
 *
 * // (3) Use the provider-created device in an ordinary flowsheet. No engine
 * // change is needed: the sequential solver evaluates it like a built-in device.
 * CompiledFlowsheet flowsheet = new PortGraphBuilder()
 *         .addDevice(feedDevice)
 *         .addDevice(heater)
 *         .addDevice(sinkDevice)
 *         .connect("feed-heater", "feed", "out", "heater", "in")
 *         .connect("heater-sink", "heater", "out", "sink", "in")
 *         .build()
 *         .requireFlowsheet();
 * SolveReport report = new SequentialSolver().solve(flowsheet, 1.0);
 * if (!report.converged())
 *     throw new IllegalStateException("solve failed: " + report);
 *
 * // (4) Property provider: same SPI/reload mechanism, queried through the registry.
 * ApiExtensions.registerPropertyProvider(new MyProperties()); // or ServiceLoader
 * OptionalDouble cp = ApiExtensions.property(
 *         new SpeciesId("water"), "heat_capacity", 298.15, 101_325.0);
 * }</pre>
 *
 * <h2>Stability and compatibility</h2>
 * <p>Public types in this package are stable (see
 * {@link com.chemical.api.ApiVersion}): existing public members are only added
 * to, never changed or removed inside a major version, and deprecation precedes
 * removal by at least one minor release. Content-pack schemas and save
 * {@code data_version} schemas evolve independently from this API version; read
 * them from their owning classes instead of reusing
 * {@link com.chemical.api.ApiVersion#VERSION}.</p>
 *
 * <h2>Thread model</h2>
 * <p>Registry methods in {@link com.chemical.api.ApiExtensions} are safe for
 * concurrent use. Extension providers are invoked on the caller's thread
 * (normally the server/solver thread); they must not retain the
 * {@code DeviceContext} or its streams after {@code evaluate} returns, and they
 * must be thread-safe when several flowsheets or queries can run concurrently.
 * No method in this package may block on the client or on Minecraft ticks:
 * the API itself never touches the game.</p>
 *
 * <h2>Failure reporting</h2>
 * <p>No extension failure is silent and none aborts the engine. A broken,
 * duplicate or blank-id extension is skipped and recorded in
 * {@link com.chemical.api.ExtensionReport}; the report keeps at most
 * {@link com.chemical.api.ExtensionReport#MAX_FAILURES} entries and then flags
 * truncation. Solver-level failures remain {@code SolveReport} values with
 * player-visible diagnostics; a device model reports its own failure through
 * {@code FlowsheetApi.DeviceException} and must never throw raw exceptions from
 * {@code evaluate}.</p>
 */
package com.chemical.api;
