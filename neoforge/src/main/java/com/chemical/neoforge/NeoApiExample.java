package com.chemical.neoforge;

import com.chemical.api.ApiExtensions;
import com.chemical.api.ApiVersion;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceModelProvider;
import com.chemical.api.DeviceSpi;
import com.chemical.api.FlowsheetBuilder;
import com.chemical.api.NamespacedId;
import com.chemical.api.SolverSpi;
import com.chemical.api.SubstanceOwnership;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.flowsheet.impl.SequentialSolver;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * V20 P4f built-in example extension ({@code examplepack}) of the public API.
 *
 * <p>It is the NeoForge counterpart of the V17 addon sample: a real consumer
 * of {@code com.chemical.api} that</p>
 * <ul>
 *   <li>registers one base substance ({@code examplepack:demo_coolant}),</li>
 *   <li>explicitly extends the built-in {@code chemical:water} (a base
 *       definition in the reserved {@code chemical} namespace cannot be
 *       registered by an add-on, only extended),</li>
 *   <li>registers a device model ({@code examplepack.demo_heater}), a device
 *       type ({@code examplepack:demo_heater}) bound to it and a solver
 *       ({@code examplepack:demo_solver}),</li>
 *   <li>assembles and solves a real flowsheet
 *       {@code feed -> chemical.pump -> examplepack:demo_heater -> sink}
 *       through {@link com.chemical.api.FlowsheetBuilder} and the registered
 *       solver SPI.</li>
 * </ul>
 *
 * <p>The extension is registered at mod construction
 * ({@link ChemicalNeo}) and re-checked by {@code /chemical neo api}. All
 * methods are idempotent: each registration is only attempted when the shared
 * registry does not already contain it, so the example survives
 * {@link ChemicalApi#reset()} / {@link ApiExtensions#reset()} calls in tests
 * and reloads. Everything here is pure Java: no Minecraft or NeoForge type is
 * touched.</p>
 */
public final class NeoApiExample
{
    /** Owner (mod id) of the example extension. */
    public static final String OWNER = "examplepack";
    /** API version the extension is compiled against and requires at runtime. */
    public static final String REQUIRED_API_VERSION = "1.1.0";

    /** Namespaced id of the example substance. */
    public static final String SUBSTANCE_ID = "examplepack:demo_coolant";
    /** Namespaced id of the example device type. */
    public static final String DEVICE_ID = "examplepack:demo_heater";
    /** Namespaced id of the example solver. */
    public static final String SOLVER_ID = "examplepack:demo_solver";
    /** Model id of the example heater; namespaced as {@code <owner>.<model>}. */
    public static final String MODEL_ID = "examplepack.demo_heater";

    /** Built-in substance the example explicitly extends. */
    public static final String WATER_ID = "chemical:water";
    /** Attribute key the example adds to {@code chemical:water}. */
    public static final String WATER_EXTENSION_KEY = "examplepack_grade";
    /** Value of the example's {@code chemical:water} extension. */
    public static final String WATER_EXTENSION_VALUE = "reagent";

    /** Heater model parameter: target outlet temperature, K. */
    public static final String PARAM_TARGET_TEMPERATURE_K = "target_temperature_k";
    /** Default target temperature of the example heater, K. */
    public static final double DEFAULT_TARGET_TEMPERATURE_K = 350.0;
    /** Built-in pump model used in the example line. */
    public static final String PUMP_MODEL_ID = "chemical.pump";
    /** Feed molar flow of the example line, mol/s. */
    public static final double DEMO_FEED_MOL_PER_SECOND = 2.0;
    /** Feed temperature of the example line, K. */
    public static final double DEMO_FEED_TEMPERATURE_K = 300.0;
    /** Feed pressure of the example line, Pa. */
    public static final double DEMO_FEED_PRESSURE_PA = 150_000.0;
    /** Solve step of the example line, s. */
    public static final double DEMO_DT_SECONDS = 0.05;

    private static final NamespacedId SUBSTANCE = NamespacedId.parse(SUBSTANCE_ID);
    private static final NamespacedId DEVICE = NamespacedId.parse(DEVICE_ID);
    private static final NamespacedId SOLVER = NamespacedId.parse(SOLVER_ID);
    private static final NamespacedId WATER = NamespacedId.parse(WATER_ID);
    private static final SpeciesId WATER_SPECIES = new SpeciesId("water");

    private NeoApiExample()
    {
    }

    /**
     * Registers every missing piece of the example extension.
     *
     * @return {@code true} when at least one registration was added,
     *         {@code false} when the extension was already complete
     * @throws IllegalStateException when a piece cannot be registered
     */
    public static synchronized boolean ensureRegistered()
    {
        ApiVersion.requireCompatible(REQUIRED_API_VERSION);
        boolean changed = false;
        if (ApiExtensions.deviceModel(MODEL_ID).isEmpty())
        {
            if (!ApiExtensions.registerDeviceModel(new DemoHeaterModel()))
                throw new IllegalStateException("device model " + MODEL_ID + " was rejected");
            changed = true;
        }
        if (ChemicalApi.substances().find(SUBSTANCE).isEmpty())
        {
            ChemicalApi.substances().register(SubstanceOwnership.Definition.of(
                    SUBSTANCE_ID, OWNER,
                    Map.of("formula", "C3H8O2", "state", "liquid",
                            "name", "Example Coolant", "origin", "examplepack")));
            changed = true;
        }
        if (ChemicalApi.substances().extension(WATER, OWNER).isEmpty())
        {
            SubstanceOwnership.extend(WATER_ID, OWNER,
                    Map.of(WATER_EXTENSION_KEY, WATER_EXTENSION_VALUE));
            changed = true;
        }
        if (ChemicalApi.devices().find(DEVICE).isEmpty())
        {
            ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                    DEVICE_ID, OWNER,
                    List.of(new PortSpec("in", PortType.LIQUID, PortDirection.IN, 100.0, false),
                            new PortSpec("out", PortType.LIQUID, PortDirection.OUT, 100.0, false)),
                    Set.of("heater", "tick"),
                    MODEL_ID));
            changed = true;
        }
        if (ChemicalApi.solvers().find(SOLVER).isEmpty())
        {
            ChemicalApi.solvers().register(new DemoSequentialSolver());
            changed = true;
        }
        return changed;
    }

    /**
     * Builds and solves the example production line through the public
     * {@code FlowsheetBuilder} + {@code SolverSpi} path.
     *
     * <p>Line: water feed ({@link #DEMO_FEED_MOL_PER_SECOND} mol/s at
     * {@link #DEMO_FEED_TEMPERATURE_K} K) -> built-in {@code chemical.pump} ->
     * example heater model (350 K target) -> capturing sink. The sink records
     * what the solver actually delivered, so the result does not rely on
     * internal solver state.</p>
     *
     * @return the solve result plus the sink observation
     */
    public static synchronized Demo runDemo()
    {
        ensureRegistered();
        FlowDevice pump = ApiExtensions.deviceModel(PUMP_MODEL_ID).orElseThrow()
                .create("pump", Map.of("head_pa", 100_000.0));
        FlowDevice heater = ApiExtensions.deviceModel(MODEL_ID).orElseThrow()
                .create("heater", Map.of(PARAM_TARGET_TEMPERATURE_K, DEFAULT_TARGET_TEMPERATURE_K));
        CapturingSink sink = new CapturingSink("sink");
        FlowsheetBuilder builder = new FlowsheetBuilder()
                .addDevice(new FeedDevice("feed"))
                .addDevice(pump)
                .addDevice(heater)
                .addDevice(sink)
                .connect("feed-pump", "feed", "out", "pump", "in")
                .connect("pump-heater", "pump", "out", "heater", "in")
                .connect("heater-sink", "heater", "out", "sink", "in");
        if (!builder.validate().isEmpty())
            throw new IllegalStateException("example flowsheet is invalid: " + builder.validate());
        SolverSpi solver = ChemicalApi.solvers().require(SOLVER);
        SolveReport report = solver.solve(builder.build(), DEMO_DT_SECONDS);
        String line = "solver=" + solver.id() + " status=" + report.status()
                + " converged=" + report.converged()
                + " iterations=" + report.iterations()
                + " devices=4 edges=3"
                + " outlet_temperature_k=" + number(sink.temperatureK())
                + " outlet_pressure_pa=" + number(sink.pressurePa())
                + " outlet_total_mol_per_s=" + number(sink.totalMolarFlow())
                + " diagnostics=" + report.diagnostics().size();
        return new Demo(report, sink.temperatureK(), sink.pressurePa(),
                sink.totalMolarFlow(), line);
    }

    /**
     * Status lines printed by {@code /chemical neo api}: API version and
     * ownership rule, ownership counts per namespace, registry counts and the
     * example extension + flowsheet result.
     *
     * @return immutable list of lines, never empty
     */
    public static synchronized List<String> statusLines()
    {
        ensureRegistered();
        Demo demo = runDemo();
        List<String> lines = new ArrayList<>();
        lines.add("api version=" + ApiVersion.VERSION
                + " required=" + REQUIRED_API_VERSION
                + " compatible=" + ApiVersion.isCompatible(REQUIRED_API_VERSION)
                + " owner=" + ChemicalApi.OWNER
                + " versionString=" + ChemicalApi.versionString());
        lines.add("ownership " + ownershipCounts()
                + " extensions=" + extensionCount()
                + " reserved=" + ChemicalApi.OWNER + ":*"
                + " rule=add-ons register <owner>:* and extend built-ins");
        lines.add("registries substances=" + ChemicalApi.substances().size()
                + " devices=" + ChemicalApi.devices().size()
                + " solvers=" + ChemicalApi.solvers().size()
                + " deviceModels=" + ApiExtensions.deviceModelIds().size()
                + " builtinModels=" + ApiExtensions.builtinDeviceModelIds().size()
                + " propertyProviders=" + ApiExtensions.propertyProviders().size()
                + " loadedExtensions=" + ApiExtensions.report().loadedExtensions()
                + " failures=" + ApiExtensions.report().failures().size());
        lines.add("example owner=" + OWNER
                + " substance=" + SUBSTANCE_ID
                + " device=" + DEVICE_ID
                + " model=" + MODEL_ID
                + " solver=" + SOLVER_ID
                + " extends=" + WATER_ID + "(" + WATER_EXTENSION_KEY + "="
                + extensionValue() + ")");
        lines.add("example flowsheet " + demo.line());
        return List.copyOf(lines);
    }

    /**
     * One-line startup summary for the server log.
     *
     * @return the summary line
     */
    public static synchronized String startupLine()
    {
        return "Chemical API " + ApiVersion.VERSION + " example extension " + OWNER
                + ": substances=" + ChemicalApi.substances().size()
                + " devices=" + ChemicalApi.devices().size()
                + " solvers=" + ChemicalApi.solvers().size()
                + " deviceModels=" + ApiExtensions.deviceModelIds().size()
                + "; " + runDemo().line();
    }

    private static String ownershipCounts()
    {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (SubstanceOwnership.Definition definition : ChemicalApi.substances().definitions())
            counts.merge(definition.owner(), 1, Integer::sum);
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Integer> entry : counts.entrySet())
        {
            if (text.length() > 0) text.append(' ');
            text.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return text.length() == 0 ? "<none>" : text.toString();
    }

    private static int extensionCount()
    {
        int count = 0;
        for (SubstanceOwnership.Definition definition : ChemicalApi.substances().definitions())
            count += ChemicalApi.substances().extensions(definition.id()).size();
        return count;
    }

    private static String extensionValue()
    {
        return ChemicalApi.substances().extension(WATER, OWNER)
                .map(extension -> extension.attributes().getOrDefault(WATER_EXTENSION_KEY, "<absent>"))
                .orElse("<none>");
    }

    private static String number(double value)
    {
        return String.format(Locale.ROOT, "%.4f", value);
    }

    /**
     * Result of one example solve.
     *
     * @param report               solve report returned by the SPI solver
     * @param outletTemperatureK   temperature observed at the sink inlet, K
     * @param outletPressurePa     pressure observed at the sink inlet, Pa
     * @param outletTotalMolarFlow total molar flow observed at the sink inlet, mol/s
     * @param line                 one-line summary
     */
    public record Demo(SolveReport report, double outletTemperatureK, double outletPressurePa,
                       double outletTotalMolarFlow, String line)
    {
        public Demo
        {
            if (line == null || line.isBlank()) throw new IllegalArgumentException("line");
        }

        /** True when the example line converged and delivered the expected outlet state. */
        public boolean solved()
        {
            return report.status() == SolveStatus.CONVERGED
                    && Math.abs(outletTemperatureK - DEFAULT_TARGET_TEMPERATURE_K) < 1.0e-6
                    && Math.abs(outletTotalMolarFlow - DEMO_FEED_MOL_PER_SECOND) < 1.0e-9;
        }
    }

    // ------------------------------------------------------------ extension --

    /** Device model provider of the example heater; public no-arg constructor. */
    public static final class DemoHeaterModel implements DeviceModelProvider
    {
        public DemoHeaterModel()
        {
        }

        @Override
        public String modelId()
        {
            return MODEL_ID;
        }

        @Override
        public FlowDevice create(String deviceId, Map<String, Double> parameters)
        {
            if (deviceId == null || deviceId.isBlank())
                throw new IllegalArgumentException("deviceId must not be blank");
            Map<String, Double> params = parameters == null ? Map.of() : parameters;
            double target = params.getOrDefault(PARAM_TARGET_TEMPERATURE_K,
                    DEFAULT_TARGET_TEMPERATURE_K);
            if (!(target > 0.0) || !Double.isFinite(target))
                throw new IllegalArgumentException(
                        PARAM_TARGET_TEMPERATURE_K + " must be finite and > 0, got " + target);
            return new DemoHeater(deviceId, target);
        }
    }

    /** Example heater device: forwards the inlet flow at a fixed outlet temperature. */
    private static final class DemoHeater implements FlowDevice
    {
        private final String id;
        private final double targetTemperatureK;
        private final List<PortSpec> ports = List.of(
                new PortSpec("in", PortType.LIQUID, PortDirection.IN, 100.0, false),
                new PortSpec("out", PortType.LIQUID, PortDirection.OUT, 100.0, false));

        private DemoHeater(String id, double targetTemperatureK)
        {
            this.id = id;
            this.targetTemperatureK = targetTemperatureK;
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public List<PortSpec> ports()
        {
            return ports;
        }

        @Override
        public void evaluate(DeviceContext context) throws DeviceException
        {
            MaterialStream in = context.inputStreams().get("in");
            MutableMaterialStream out = context.outputStreams().get("out");
            if (in == null || out == null)
                throw new DeviceException(id, "MISSING_PORT",
                        "example heater needs connected 'in' and 'out' ports");
            out.clear();
            for (SpeciesId species : in.components())
                out.setMolarFlow(species, in.molarFlow(species));
            out.setTemperatureK(targetTemperatureK);
            out.setPressurePa(in.pressurePa());
            out.setPhase(in.phase());
        }
    }

    /** Example solver: wraps the shipped sequential-modular solver behind the SPI. */
    public static final class DemoSequentialSolver implements SolverSpi
    {
        /** Solver implementation version; independent of the API version. */
        public static final String VERSION = "1.0.0";

        public DemoSequentialSolver()
        {
        }

        @Override
        public String id()
        {
            return SOLVER_ID;
        }

        @Override
        public String owner()
        {
            return OWNER;
        }

        @Override
        public String version()
        {
            return VERSION;
        }

        @Override
        public Set<String> capabilities()
        {
            return Set.of(SolverSpi.CAPABILITY_SEQUENTIAL);
        }

        @Override
        public SolveReport solve(Flowsheet flowsheet, double dtSeconds)
        {
            if (flowsheet == null)
                throw new IllegalArgumentException("flowsheet must not be null");
            return new SequentialSolver().solve(flowsheet, dtSeconds);
        }
    }

    /** Example feed: constant water flow at a fixed temperature and pressure. */
    private record FeedDevice(String id, double molarFlow)
            implements FlowDevice
    {
        private FeedDevice(String id)
        {
            this(id, DEMO_FEED_MOL_PER_SECOND);
        }

        @Override
        public List<PortSpec> ports()
        {
            return List.of(new PortSpec("out", PortType.LIQUID, PortDirection.OUT, 100.0, false));
        }

        @Override
        public void evaluate(DeviceContext context) throws DeviceException
        {
            MutableMaterialStream out = context.outputStreams().get("out");
            if (out == null)
                throw new DeviceException(id, "MISSING_PORT", "feed needs a connected 'out' port");
            out.clear();
            out.setMolarFlow(WATER_SPECIES, molarFlow);
            out.setTemperatureK(DEMO_FEED_TEMPERATURE_K);
            out.setPressurePa(DEMO_FEED_PRESSURE_PA);
            out.setPhase(Phase.LIQUID);
        }
    }

    /** Sink that records the inlet stream it received during the last solve step. */
    private static final class CapturingSink implements FlowDevice
    {
        private final String id;
        private double temperatureK = Double.NaN;
        private double pressurePa = Double.NaN;
        private double totalMolarFlow = Double.NaN;

        private CapturingSink(String id)
        {
            this.id = id;
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public List<PortSpec> ports()
        {
            return List.of(new PortSpec("in", PortType.LIQUID, PortDirection.IN, 100.0, false));
        }

        @Override
        public void evaluate(DeviceContext context) throws DeviceException
        {
            MaterialStream in = context.inputStreams().get("in");
            if (in == null)
                throw new DeviceException(id, "MISSING_PORT", "sink needs a connected 'in' port");
            temperatureK = in.temperatureK();
            pressurePa = in.pressurePa();
            totalMolarFlow = in.totalMolarFlow();
        }

        private double temperatureK()
        {
            return temperatureK;
        }

        private double pressurePa()
        {
            return pressurePa;
        }

        private double totalMolarFlow()
        {
            return totalMolarFlow;
        }
    }
}
