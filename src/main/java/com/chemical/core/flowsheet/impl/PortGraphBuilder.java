package com.chemical.core.flowsheet.impl;

import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Collects devices/ports/edges and validates them into a
 * {@link CompiledFlowsheet}. Invalid topology never throws: it returns a
 * {@link BuildResult} carrying {@link SolveStatus#INVALID_TOPOLOGY}, a
 * {@link SolveReport} and player-visible {@link Diagnostic}s.
 *
 * <p>Validation covers port existence, direction (OUT to IN), type compatibility,
 * duplicate edge ids, duplicate endpoint pairs, self loops (opt-in) and the
 * multi-connection policy for one port. A device may have many IN and many OUT
 * ports; only multiple connections to the <em>same</em> port are policed.</p>
 */
public final class PortGraphBuilder
{
    /** How many edges one port may accept. */
    public enum MultiplicityPolicy
    {
        /** Default: each port accepts exactly one edge. */
        SINGLE_PORT_CONNECTION,
        /** IN ports may be manifolds, OUT ports stay single. */
        ALLOW_IN_MANIFOLD,
        /** Both IN and OUT ports may have several connections (splitter/mixer). */
        ALLOW_MULTI_MANIFOLD
    }

    private final List<FlowDevice> devices = new ArrayList<>();
    private final List<PortEdge> edges = new ArrayList<>();
    private MultiplicityPolicy policy = MultiplicityPolicy.SINGLE_PORT_CONNECTION;
    private boolean allowSelfLoop;

    public PortGraphBuilder addDevice(FlowDevice device)
    {
        devices.add(Objects.requireNonNull(device, "device"));
        return this;
    }

    public PortGraphBuilder connect(String edgeId, String fromDevice, String fromPort,
                                    String toDevice, String toPort)
    {
        return connect(new PortEdge(edgeId, fromDevice, fromPort, toDevice, toPort));
    }

    public PortGraphBuilder connect(PortEdge edge)
    {
        edges.add(Objects.requireNonNull(edge, "edge"));
        return this;
    }

    public PortGraphBuilder multiplicityPolicy(MultiplicityPolicy policy)
    {
        this.policy = Objects.requireNonNull(policy, "multiplicity policy");
        return this;
    }

    public MultiplicityPolicy multiplicityPolicy()
    {
        return policy;
    }

    /** Allows an edge whose endpoints are the same device (in-device recycle). */
    public PortGraphBuilder allowSelfLoop(boolean allow)
    {
        this.allowSelfLoop = allow;
        return this;
    }

    /** Current diagnostics; empty when the collected graph is valid. */
    public List<Diagnostic> validate()
    {
        return validate(devices, edges, policy, allowSelfLoop);
    }

    public BuildResult build()
    {
        List<Diagnostic> diagnostics = validate();
        if (!diagnostics.isEmpty())
        {
            return new BuildResult(Optional.empty(), invalidReport(diagnostics), diagnostics);
        }
        CompiledFlowsheet flowsheet = new CompiledFlowsheet(devices, edges);
        SolveReport notSolved = new SolveReport(SolveStatus.PAUSED_UNLOADED, 0, 0.0, 0L,
                List.of(), List.of(new Diagnostic("not_solved", "flowsheet has not been solved yet", null)));
        return new BuildResult(Optional.of(flowsheet), notSolved, List.of());
    }

    /** Build result: either a flowsheet or diagnostics, never an exception. */
    public record BuildResult(Optional<CompiledFlowsheet> flowsheet,
                              SolveReport report,
                              List<Diagnostic> diagnostics)
    {
        public BuildResult
        {
            flowsheet = flowsheet == null ? Optional.empty() : flowsheet;
            report = Objects.requireNonNull(report, "report");
            diagnostics = List.copyOf(diagnostics);
        }

        public boolean valid()
        {
            return flowsheet.isPresent();
        }

        public CompiledFlowsheet requireFlowsheet()
        {
            return flowsheet.orElseThrow(() -> new IllegalStateException(
                    "flowsheet is invalid: " + diagnostics));
        }
    }

    /**
     * Validates a graph without building it. Used by {@link PortGraphBuilder}
     * and by the solver (which re-checks hand-built sheets).
     */
    public static List<Diagnostic> validate(Collection<? extends FlowDevice> devices,
                                            Collection<? extends PortEdge> edges,
                                            MultiplicityPolicy policy,
                                            boolean allowSelfLoop)
    {
        Objects.requireNonNull(devices, "devices");
        Objects.requireNonNull(edges, "edges");
        Objects.requireNonNull(policy, "policy");
        List<Diagnostic> diagnostics = new ArrayList<>();

        LinkedHashMap<String, FlowDevice> deviceById = new LinkedHashMap<>();
        LinkedHashMap<String, Map<String, PortSpec>> portsByDevice = new LinkedHashMap<>();
        for (FlowDevice device : devices)
        {
            if (device == null)
            {
                diagnostics.add(new Diagnostic("NULL_DEVICE", "device list contains null", null));
                continue;
            }
            if (deviceById.putIfAbsent(device.id(), device) != null)
            {
                diagnostics.add(new Diagnostic("DUPLICATE_DEVICE",
                        "duplicate device id '" + device.id() + "'", device.id()));
                continue;
            }
            LinkedHashMap<String, PortSpec> ports = new LinkedHashMap<>();
            for (PortSpec port : device.ports())
            {
                if (port == null)
                {
                    diagnostics.add(new Diagnostic("NULL_PORT",
                            "device '" + device.id() + "' has a null port", device.id()));
                    continue;
                }
                if (ports.putIfAbsent(port.name(), port) != null)
                {
                    diagnostics.add(new Diagnostic("DUPLICATE_PORT",
                            "device '" + device.id() + "' declares port '" + port.name() + "' twice",
                            device.id()));
                }
            }
            portsByDevice.put(device.id(), ports);
        }

        Set<String> edgeIds = new LinkedHashSet<>();
        Set<String> connections = new LinkedHashSet<>();
        Map<String, Integer> portUse = new LinkedHashMap<>();
        for (PortEdge edge : edges)
        {
            if (edge == null)
            {
                diagnostics.add(new Diagnostic("NULL_EDGE", "edge list contains null", null));
                continue;
            }
            String edgeLabel = "edge '" + edge.edgeId() + "'";
            if (!edgeIds.add(edge.edgeId()))
            {
                diagnostics.add(new Diagnostic("DUPLICATE_EDGE",
                        "duplicate " + edgeLabel, null));
            }

            FlowDevice fromDevice = deviceById.get(edge.fromDevice());
            if (fromDevice == null)
            {
                diagnostics.add(new Diagnostic("UNKNOWN_DEVICE",
                        edgeLabel + " starts at unknown device '" + edge.fromDevice() + "'",
                        edge.fromDevice()));
            }
            FlowDevice toDevice = deviceById.get(edge.toDevice());
            if (toDevice == null)
            {
                diagnostics.add(new Diagnostic("UNKNOWN_DEVICE",
                        edgeLabel + " ends at unknown device '" + edge.toDevice() + "'",
                        edge.toDevice()));
            }

            String connectionKey = edge.fromDevice() + '\u0000' + edge.fromPort()
                    + '\u0000' + edge.toDevice() + '\u0000' + edge.toPort();
            if (!connections.add(connectionKey))
            {
                diagnostics.add(new Diagnostic("DUPLICATE_CONNECTION",
                        edgeLabel + " repeats connection " + edge.fromDevice() + '.' + edge.fromPort()
                                + " -> " + edge.toDevice() + '.' + edge.toPort(),
                        edge.toDevice()));
            }

            PortSpec fromPort = null;
            PortSpec toPort = null;
            if (fromDevice != null)
            {
                Map<String, PortSpec> ports = portsByDevice.get(edge.fromDevice());
                fromPort = ports == null ? null : ports.get(edge.fromPort());
                if (fromPort == null)
                {
                    diagnostics.add(new Diagnostic("UNKNOWN_PORT",
                            edgeLabel + " uses unknown port '" + edge.fromPort()
                                    + "' on device '" + edge.fromDevice() + "'",
                            edge.fromDevice()));
                }
            }
            if (toDevice != null)
            {
                Map<String, PortSpec> ports = portsByDevice.get(edge.toDevice());
                toPort = ports == null ? null : ports.get(edge.toPort());
                if (toPort == null)
                {
                    diagnostics.add(new Diagnostic("UNKNOWN_PORT",
                            edgeLabel + " uses unknown port '" + edge.toPort()
                                    + "' on device '" + edge.toDevice() + "'",
                            edge.toDevice()));
                }
            }

            if (fromDevice != null && toDevice != null
                    && edge.fromDevice().equals(edge.toDevice()) && !allowSelfLoop)
            {
                diagnostics.add(new Diagnostic("SELF_LOOP",
                        edgeLabel + " connects device '" + edge.fromDevice() + "' to itself; "
                                + "self loops must be enabled explicitly",
                        edge.fromDevice()));
            }

            if (fromPort != null)
            {
                if (fromPort.direction() != PortDirection.OUT)
                {
                    diagnostics.add(new Diagnostic("DIRECTION_MISMATCH",
                            edgeLabel + " leaves non-OUT port '" + edge.fromPort()
                                    + "' on device '" + edge.fromDevice() + "'",
                            edge.fromDevice()));
                }
                checkMultiplicity(diagnostics, portUse, policy, edge.fromDevice(), fromPort,
                        edgeLabel, false);
            }
            if (toPort != null)
            {
                if (toPort.direction() != PortDirection.IN)
                {
                    diagnostics.add(new Diagnostic("DIRECTION_MISMATCH",
                            edgeLabel + " enters non-IN port '" + edge.toPort()
                                    + "' on device '" + edge.toDevice() + "'",
                            edge.toDevice()));
                }
                checkMultiplicity(diagnostics, portUse, policy, edge.toDevice(), toPort,
                        edgeLabel, true);
            }
            if (fromPort != null && toPort != null && fromPort.type() != toPort.type())
            {
                diagnostics.add(new Diagnostic("PORT_TYPE_MISMATCH",
                        edgeLabel + " connects " + fromPort.type() + " port '" + edge.fromPort()
                                + "' to " + toPort.type() + " port '" + edge.toPort() + "'",
                        edge.toDevice()));
            }
        }
        return diagnostics;
    }

    /** Convenience overload for a compiled sheet (self loops allowed). */
    public static List<Diagnostic> validate(Flowsheet flowsheet, MultiplicityPolicy policy)
    {
        Objects.requireNonNull(flowsheet, "flowsheet");
        return validate(flowsheet.devices(), flowsheet.edges(), policy, true);
    }

    private static void checkMultiplicity(List<Diagnostic> diagnostics,
                                          Map<String, Integer> portUse,
                                          MultiplicityPolicy policy,
                                          String deviceId,
                                          PortSpec port,
                                          String edgeLabel,
                                          boolean input)
    {
        String key = deviceId + '\u0000' + port.name();
        int use = portUse.merge(key, 1, Integer::sum);
        if (use <= 1) return;
        boolean allowed = input
                ? policy == MultiplicityPolicy.ALLOW_IN_MANIFOLD
                        || policy == MultiplicityPolicy.ALLOW_MULTI_MANIFOLD
                : policy == MultiplicityPolicy.ALLOW_MULTI_MANIFOLD;
        if (!allowed)
        {
            diagnostics.add(new Diagnostic("PORT_ALREADY_CONNECTED",
                    edgeLabel + " is at least the second connection to "
                            + (input ? "IN" : "OUT") + " port '" + port.name()
                            + "' on device '" + deviceId + "' (policy " + policy + ")",
                    deviceId));
        }
    }

    private static SolveReport invalidReport(List<Diagnostic> diagnostics)
    {
        return new SolveReport(SolveStatus.INVALID_TOPOLOGY, 0, 0.0, 0L, List.of(),
                List.copyOf(diagnostics));
    }
}
