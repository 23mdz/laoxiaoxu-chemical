package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.FlowSolver;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;

import java.util.ArrayList;
import java.util.List;

/**
 * Public headless builder for a flowsheet graph (V17.1, acceptance report
 * R-I4/R-G1).
 *
 * <p>Add devices (built-in models from
 * {@link ApiExtensions#deviceModel(String)} or your own
 * {@link DeviceModelProvider}s) and directed port connections, then call
 * {@link #build()} to obtain a solver-ready {@link Flowsheet}. The result can
 * be handed to {@link SolverSpi} from {@link ChemicalApi#solvers()} — including
 * the built-in {@code chemical:sequential} — with no Minecraft bootstrap.</p>
 *
 * <pre>{@code
 * Flowsheet sheet = new FlowsheetBuilder()
 *         .addDevice(ApiExtensions.deviceModel("chemical.pump")
 *                 .orElseThrow().create("feed-pump", Map.of()))
 *         .addDevice(ApiExtensions.deviceModel("chemical.mixer")
 *                 .orElseThrow().create("mixer", Map.of("inlet_count", 1.0)))
 *         .connect("pump-mixer", "feed-pump", "out", "mixer", "in0")
 *         .build();
 * SolveReport report = ChemicalApi.solvers().defaultSolver().orElseThrow()
 *         .solve(sheet, 0.05);
 * }</pre>
 *
 * <p>Validation uses the same port/edge rules as the built-in solver
 * ({@link FlowsheetApi#validateTopology}); a graph with diagnostics never
 * produces a partial flowsheet. {@link #build()} throws
 * {@link ApiContractException} with code {@code INVALID_DEFINITION} and the
 * diagnostics in the reason, while {@link #validate()} lets callers inspect
 * them without an exception.</p>
 */
public final class FlowsheetBuilder
{
    private final List<FlowDevice> devices = new ArrayList<>();
    private final List<PortEdge> edges = new ArrayList<>();

    /** Adds one device; null is rejected immediately. */
    public FlowsheetBuilder addDevice(FlowDevice device)
    {
        if (device == null)
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "flowsheet.device", "device must not be null",
                    "pass a FlowDevice created by a DeviceModelProvider");
        devices.add(device);
        return this;
    }

    /** Adds one directed port edge. */
    public FlowsheetBuilder connect(String edgeId, String fromDevice, String fromPort,
                                    String toDevice, String toPort)
    {
        return connect(new PortEdge(edgeId, fromDevice, fromPort, toDevice, toPort));
    }

    /** Adds one pre-built directed port edge; null is rejected immediately. */
    public FlowsheetBuilder connect(PortEdge edge)
    {
        if (edge == null)
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "flowsheet.edge", "edge must not be null",
                    "pass a PortEdge with an id and two device/port endpoints");
        edges.add(edge);
        return this;
    }

    /** Devices added so far, in insertion order; immutable. */
    public List<FlowDevice> devices()
    {
        return List.copyOf(devices);
    }

    /** Edges added so far, in insertion order; immutable. */
    public List<PortEdge> edges()
    {
        return List.copyOf(edges);
    }

    /**
     * Validates the graph without building it.
     *
     * @return validation diagnostics; empty when {@link #build()} will succeed
     */
    public List<Diagnostic> validate()
    {
        return FlowsheetApi.validateTopology(devices, edges);
    }

    /**
     * Compiles the graph into a solver-ready flowsheet.
     *
     * @throws ApiContractException {@code INVALID_DEFINITION} when validation
     *                              reports diagnostics
     */
    public Flowsheet build()
    {
        List<Diagnostic> diagnostics = validate();
        if (!diagnostics.isEmpty())
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "flowsheet", "flowsheet",
                    "invalid flowsheet topology: " + diagnostics,
                    "fix the reported device/port/edge diagnostics"
                            + " (see FlowsheetApi.Diagnostic codes) before solving");
        return FlowsheetApi.compile(devices, edges);
    }

    /**
     * Convenience: build and solve once with the supplied solver.
     *
     * @throws ApiContractException {@code INVALID_DEFINITION} for an invalid
     *                              graph
     */
    public SolveReport solve(FlowSolver solver, double dtSeconds)
    {
        if (solver == null)
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "solver", "solver must not be null",
                    "pass ChemicalApi.solvers().defaultSolver().orElseThrow()");
        return solver.solve(build(), dtSeconds);
    }
}
