package examplepack.line;

import com.chemical.api.ApiContractException;
import com.chemical.api.ApiExtensions;
import com.chemical.api.ApiVersion;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceSpi;
import com.chemical.api.FlowsheetBuilder;
import com.chemical.api.NamespacedId;
import com.chemical.api.SolverSpi;
import com.chemical.api.SubstanceOwnership;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;

import java.util.Map;
import java.util.Set;

/**
 * Complete headless cross-mod production line assembled from the public V17.1
 * API: built-in {@code water} species + addon feed/heater/sink models +
 * Chemical's built-in {@code chemical.mixer}/{@code chemical.pump} models, then
 * solved by Chemical's built-in {@code chemical:sequential} and the addon's
 * own {@code examplepack:line_solver}.
 *
 * <p>Run it with {@code javac} + {@code java} against the Chemical jar (see
 * {@code line/README.md}). It is a documentation example, not part of the
 * Chemical build and not in-world: no block, BlockEntity, GUI or pipe network
 * is involved.</p>
 */
public final class ExampleProductionLine
{
    private ExampleProductionLine()
    {
    }

    public static void main(String[] args)
    {
        ApiVersion.requireCompatible("1.1.0");
        System.out.println("API " + ChemicalApi.versionString());

        // Ownership layer: the addon's own base definition works normally.
        NamespacedId ownBase = NamespacedId.parse("examplepack:line_coolant");
        if (ChemicalApi.substances().find(ownBase).isEmpty())
            ChemicalApi.substances().register(SubstanceOwnership.Definition.of(
                    "examplepack:line_coolant", "examplepack",
                    Map.of("formula", "H2O", "state", "liquid",
                            "name_en", "Line Coolant (example)")));

        // V17.1 pre-registers the 208 built-in substances (including
        // chemical:water) as chemical-owned definitions, so an add-on can
        // explicitly extend the built-in instead of getting UNKNOWN_ID.
        NamespacedId builtinWater = NamespacedId.parse("chemical:water");
        try
        {
            ChemicalApi.substances().extend(builtinWater, "examplepack",
                    Map.of("examplepack_line_grade", "feed"));
            System.out.println("extend(chemical:water): OK "
                    + ChemicalApi.substances().effectiveAttributes(builtinWater)
                    .get("examplepack_line_grade"));
        }
        catch (ApiContractException error)
        {
            System.out.println("extend(chemical:water): " + error.code());
            throw error;
        }

        // Register the add-on model providers first: DeviceSpi registration
        // validates a declared modelId against the already-registered models.
        if (!ApiExtensions.registerDeviceModel(new ExampleDevices.FeedProvider()))
            System.out.println("feed model was already registered");
        if (!ApiExtensions.registerDeviceModel(new ExampleDevices.HeaterProvider()))
            System.out.println("heater model was already registered");
        if (!ApiExtensions.registerDeviceModel(new ExampleDevices.SinkProvider()))
            System.out.println("sink model was already registered");

        // Device type + device model are two registrations; V17.1 can bind
        // them through DeviceSpi.modelId() (the model must exist first).
        ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                "examplepack:line_heater", "examplepack",
                ExampleDevices.heaterPorts(), Set.of("heater", "examplepack:line"),
                ExampleDevices.HEATER_MODEL_ID));

        ChemicalApi.solvers().register(new ExampleSolver());

        System.out.println("built-in model ids: " + ApiExtensions.builtinDeviceModelIds());
        System.out.println("device model ids: " + ApiExtensions.deviceModelIds());

        Flowsheet customLine = line();
        SolverSpi customSolver = ChemicalApi.solvers().require(NamespacedId.parse(ExampleSolver.ID));
        SolveReport customReport = customSolver.solve(customLine, 0.05);
        ExampleDevices.Sink customSink = (ExampleDevices.Sink) customLine.device("sink").orElseThrow();
        print("custom ", customSolver, customReport, customSink);

        Flowsheet builtinLine = line();
        SolverSpi builtinSolver = ChemicalApi.solvers().defaultSolver().orElseThrow();
        SolveReport builtinReport = builtinSolver.solve(builtinLine, 0.05);
        ExampleDevices.Sink builtinSink = (ExampleDevices.Sink) builtinLine.device("sink").orElseThrow();
        print("builtin", builtinSolver, builtinReport, builtinSink);

        boolean ok = customReport.converged() && builtinReport.converged()
                && correct(customSink) && correct(builtinSink);
        System.out.println("line: " + (ok ? "OK" : "FAIL"));
        if (!ok) System.exit(1);
    }

    /**
     * Builds two water feeds -> built-in mixer -> built-in pump -> addon heater
     * -> addon sink with {@link FlowsheetBuilder} and a fresh set of models.
     */
    private static Flowsheet line()
    {
        return new FlowsheetBuilder()
                .addDevice(ApiExtensions.deviceModel(ExampleDevices.FEED_MODEL_ID).orElseThrow()
                        .create("feed-a", Map.of("flowMolPerS", 0.05, "temperatureK", 298.15,
                                "pressurePa", 101_325.0)))
                .addDevice(ApiExtensions.deviceModel(ExampleDevices.FEED_MODEL_ID).orElseThrow()
                        .create("feed-b", Map.of("flowMolPerS", 0.05, "temperatureK", 298.15,
                                "pressurePa", 101_325.0)))
                .addDevice(ApiExtensions.deviceModel("chemical.mixer").orElseThrow()
                        .create("mixer", Map.of("inlet_count", 2.0)))
                .addDevice(ApiExtensions.deviceModel("chemical.pump").orElseThrow()
                        .create("pump", Map.of("head_pa", 100_000.0)))
                .addDevice(ApiExtensions.deviceModel(ExampleDevices.HEATER_MODEL_ID).orElseThrow()
                        .create("heater", Map.of("deltaK", 10.0)))
                .addDevice(ApiExtensions.deviceModel(ExampleDevices.SINK_MODEL_ID).orElseThrow()
                        .create("sink", Map.of()))
                .connect("feed-a-mixer", "feed-a", ExampleDevices.FEED_OUT, "mixer", "in0")
                .connect("feed-b-mixer", "feed-b", ExampleDevices.FEED_OUT, "mixer", "in1")
                .connect("mixer-pump", "mixer", "out", "pump", "in")
                .connect("pump-heater", "pump", "out", "heater", "in")
                .connect("heater-sink", "heater", "out", "sink", "in")
                .build();
    }

    private static void print(String label, SolverSpi solver, SolveReport report,
                              ExampleDevices.Sink sink)
    {
        ExampleDevices.Sink.Snapshot snapshot = sink.lastInput();
        double water = snapshot == null ? -1.0
                : snapshot.flows().getOrDefault(ExampleDevices.WATER_SPECIES_ID, -1.0);
        double temperature = snapshot == null ? -1.0 : snapshot.temperatureK();
        double pressure = snapshot == null ? -1.0 : snapshot.pressurePa();
        System.out.println(label + " solver=" + solver.id() + " status=" + report.status()
                + " water=" + water + " T=" + temperature + " P=" + pressure);
    }

    private static boolean correct(ExampleDevices.Sink sink)
    {
        ExampleDevices.Sink.Snapshot snapshot = sink.lastInput();
        return snapshot != null
                && Math.abs(snapshot.flows().getOrDefault(ExampleDevices.WATER_SPECIES_ID, 0.0) - 0.1) < 1.0e-9
                && Math.abs(snapshot.temperatureK() - 308.15) < 1.0e-9
                && Math.abs(snapshot.pressurePa() - 201_325.0) < 1.0e-6;
    }
}
