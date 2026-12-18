package com.chemical.core.flowsheet;

import com.chemical.core.flowsheet.impl.PortGraphBuilder;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * P3 flowsheet contract: ports, devices, solver results and diagnostics.
 * Pure Java; the Minecraft adapter compiles world blocks into this model.
 */
public final class FlowsheetApi
{
    private FlowsheetApi()
    {
    }

    public enum PortType
    {
        LIQUID,
        GAS,
        SOLID,
        ENERGY,
        CONTROL
    }

    public enum PortDirection
    {
        IN,
        OUT
    }

    /**
     * One connection point. Pressure drop is not stored here: the edge model
     * computes it from flow and fluid state.
     */
    public record PortSpec(String name, PortType type, PortDirection direction, double capacity, boolean hasValve)
    {
        public PortSpec
        {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("port name");
            if (type == null) throw new IllegalArgumentException("port type");
            if (direction == null) throw new IllegalArgumentException("port direction");
            if (!(capacity >= 0.0) || !Double.isFinite(capacity))
                throw new IllegalArgumentException("port capacity must be finite and >= 0");
        }
    }

    /** How a channel's intrinsic rate is referenced before converting to mol/s. */
    public enum RateBasis
    {
        REACTOR_LIQUID_VOLUME,
        REACTOR_GAS_VOLUME,
        CATALYST_MASS,
        CATALYST_AREA
    }

    /** Edge-level hydraulic model: pressure drop as a function of flow/state. */
    public interface EdgeModel
    {
        /** Pressure drop in Pa for the given flow and fluid state. */
        double pressureDropPa(double volumetricFlowM3PerS, double densityKgPerM3, double viscosityPaS, double lengthM);
    }

    /** One edge of the compiled graph; stream identity lives in the flowsheet. */
    public record PortEdge(String edgeId, String fromDevice, String fromPort, String toDevice, String toPort)
    {
        public PortEdge
        {
            if (edgeId == null || edgeId.isBlank()) throw new IllegalArgumentException("edge id");
            if (fromDevice == null || fromPort == null || toDevice == null || toPort == null)
                throw new IllegalArgumentException("edge endpoints");
        }
    }

    /** One device/node in the compiled flowsheet. */
    public interface FlowDevice
    {
        String id();

        List<PortSpec> ports();

        /** Called by the scheduler once per solve step. */
        void evaluate(DeviceContext context) throws DeviceException;
    }

    /**
     * Everything a device needs for one solve step. Streams are owned by the
     * flowsheet; the device reads inputs and writes mutable outputs/inventory.
     */
    public record DeviceContext(String deviceId,
                                double dtSeconds,
                                Map<String, MaterialStream> inputStreams,
                                Map<String, MutableMaterialStream> outputStreams,
                                Inventory inventory,
                                Map<String, Double> parameters)
    {
        public DeviceContext
        {
            if (deviceId == null || deviceId.isBlank()) throw new IllegalArgumentException("device id");
            if (!(dtSeconds > 0.0) || !Double.isFinite(dtSeconds))
                throw new IllegalArgumentException("dtSeconds must be finite and > 0");
            if (inventory == null) throw new IllegalArgumentException("inventory");
            inputStreams = Map.copyOf(inputStreams);
            outputStreams = Map.copyOf(outputStreams);
            parameters = Map.copyOf(parameters);
        }
    }

    public static final class DeviceException extends Exception
    {
        private final String deviceId;
        private final String diagnosticCode;

        public DeviceException(String deviceId, String diagnosticCode, String message)
        {
            super(message);
            this.deviceId = deviceId;
            this.diagnosticCode = diagnosticCode;
        }

        public String deviceId()
        {
            return deviceId;
        }

        public String diagnosticCode()
        {
            return diagnosticCode;
        }
    }

    public enum SolveStatus
    {
        CONVERGED,
        MAX_ITERATIONS,
        DEVICE_FAILED,
        INVALID_TOPOLOGY,
        PAUSED_UNLOADED
    }

    /** Player-visible diagnostic (GUI / chat / debug command), not just a log line. */
    public record Diagnostic(String code, String message, String deviceId)
    {
        public Diagnostic
        {
            if (code == null || code.isBlank()) throw new IllegalArgumentException("diagnostic code");
            if (message == null || message.isBlank()) throw new IllegalArgumentException("diagnostic message");
        }
    }

    /** Result of one solve attempt; always returned, never a silent failure. */
    public record SolveReport(SolveStatus status,
                              int iterations,
                              double residual,
                              double elapsedNanos,
                              List<String> failedDevices,
                              List<Diagnostic> diagnostics)
    {
        public SolveReport
        {
            if (status == null) throw new IllegalArgumentException("status");
            if (iterations < 0) throw new IllegalArgumentException("iterations");
            if (!Double.isFinite(residual) || !Double.isFinite(elapsedNanos))
                throw new IllegalArgumentException("report numbers must be finite");
            failedDevices = List.copyOf(failedDevices);
            diagnostics = List.copyOf(diagnostics);
        }

        public boolean converged()
        {
            return status == SolveStatus.CONVERGED;
        }
    }

    /** Compiled flowsheet view used by the solver and the debug/GUI layer. */
    public interface Flowsheet
    {
        Collection<FlowDevice> devices();

        Collection<PortEdge> edges();

        Optional<FlowDevice> device(String id);

        SolveReport lastReport();
    }

    /**
     * Solver SPI: implementations choose sequential-modular, Wegstein, damped
     * Newton etc., but must always return a {@link SolveReport}.
     */
    public interface FlowSolver
    {
        SolveReport solve(Flowsheet flowsheet, double dtSeconds);
    }

    /**
     * Validates a headless device/edge set with the same permissive manifold
     * policy the built-in sequential solver uses. Empty means the topology is
     * accepted by {@link #compile(Collection, Collection)}.
     *
     * <p>This is the contract-level entry behind
     * {@code com.chemical.api.FlowsheetBuilder}; callers that only have the
     * public interfaces can check a graph without implementing a
     * {@code Flowsheet} themselves.</p>
     */
    public static List<Diagnostic> validateTopology(Collection<? extends FlowDevice> devices,
                                                    Collection<? extends PortEdge> edges)
    {
        if (devices == null || edges == null)
            throw new IllegalArgumentException("devices and edges must not be null");
        return PortGraphBuilder.validate(devices, edges,
                PortGraphBuilder.MultiplicityPolicy.ALLOW_MULTI_MANIFOLD, false);
    }

    /**
     * Compiles a headless device/edge set into a solver-ready
     * {@link Flowsheet}.
     *
     * <p>Device ids, port names, edge endpoints and manifold usage are
     * validated first; diagnostics are reported through
     * {@link IllegalArgumentException} instead of a half-built sheet. The
     * default built-in solver can solve the returned sheet directly.</p>
     *
     * @throws IllegalArgumentException when the graph has validation
     *                                  diagnostics or a null device/edge
     */
    public static Flowsheet compile(Collection<? extends FlowDevice> devices,
                                    Collection<? extends PortEdge> edges)
    {
        if (devices == null || edges == null)
            throw new IllegalArgumentException("devices and edges must not be null");
        PortGraphBuilder builder = new PortGraphBuilder()
                .multiplicityPolicy(PortGraphBuilder.MultiplicityPolicy.ALLOW_MULTI_MANIFOLD);
        for (FlowDevice device : devices) builder.addDevice(device);
        for (PortEdge edge : edges) builder.connect(edge);
        PortGraphBuilder.BuildResult result = builder.build();
        if (!result.valid())
            throw new IllegalArgumentException("invalid flowsheet topology: " + result.diagnostics());
        return result.requireFlowsheet();
    }
}
