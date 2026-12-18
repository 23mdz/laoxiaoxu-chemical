package com.chemical.testindustry.solver;

import com.chemical.api.SolverSpi;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.testindustry.TestIndustryIds;
import com.chemical.testindustry.flow.AddonFlowsheet;
import com.chemical.testindustry.flow.MutableStream;
import com.chemical.testindustry.flow.SimpleInventory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Custom {@code SolverSpi} of the test addon: a single-pass, topological
 * solver for acyclic flowsheets. Loops are reported, never silently iterated.
 *
 * <p>All failures come back as a {@code SolveReport} with a diagnostic code;
 * the solver never throws for topology or device problems. It consumes only
 * the public {@code Flowsheet} contract, so it also solves flowsheets built
 * by other mods and is not tied to Chemical's internal classes.</p>
 */
public final class SinglePassSolver implements SolverSpi
{
    /** Solver implementation version (semantic version string). */
    public static final String VERSION = "1.0.0";
    /** Capability tag that marks the single-pass strategy. */
    public static final String CAPABILITY_SINGLE_PASS = TestIndustryIds.MOD_ID + ":single_pass";

    private final Map<Flowsheet, Map<String, SimpleInventory>> inventories =
            Collections.synchronizedMap(new WeakHashMap<>());

    @Override
    public String id()
    {
        return TestIndustryIds.SOLVER_SINGLE_PASS;
    }

    @Override
    public String owner()
    {
        return TestIndustryIds.OWNER;
    }

    @Override
    public String version()
    {
        return VERSION;
    }

    @Override
    public Set<String> capabilities()
    {
        return Set.of(SolverSpi.CAPABILITY_SEQUENTIAL, SolverSpi.CAPABILITY_MODULAR, CAPABILITY_SINGLE_PASS);
    }

    @Override
    public boolean isDefault()
    {
        return false;
    }

    @Override
    public SolveReport solve(Flowsheet flowsheet, double dtSeconds)
    {
        long start = System.nanoTime();
        if (flowsheet == null)
            return finish(null, invalid("INVALID_INPUT", "flowsheet must not be null", null, start));
        if (!Double.isFinite(dtSeconds) || !(dtSeconds > 0.0))
            return finish(flowsheet, invalid("INVALID_INPUT",
                    "dtSeconds must be finite and > 0: " + dtSeconds, null, start));

        LinkedHashMap<String, FlowDevice> devices = new LinkedHashMap<>();
        for (FlowDevice device : flowsheet.devices())
        {
            if (device == null || device.id() == null || device.id().isBlank())
                return finish(flowsheet, invalid("INVALID_TOPOLOGY",
                        "every device needs a non-blank id", null, start));
            if (devices.putIfAbsent(device.id(), device) != null)
                return finish(flowsheet, invalid("INVALID_TOPOLOGY",
                        "duplicate device id: " + device.id(), device.id(), start));
        }

        LinkedHashMap<String, PortEdge> edgeById = new LinkedHashMap<>();
        for (PortEdge edge : flowsheet.edges())
        {
            if (edge == null)
                return finish(flowsheet, invalid("INVALID_TOPOLOGY", "edge must not be null", null, start));
            if (edgeById.putIfAbsent(edge.edgeId(), edge) != null)
                return finish(flowsheet, invalid("INVALID_TOPOLOGY",
                        "duplicate edge id: " + edge.edgeId(), null, start));
            FlowDevice from = devices.get(edge.fromDevice());
            FlowDevice to = devices.get(edge.toDevice());
            if (from == null || to == null)
                return finish(flowsheet, invalid("UNKNOWN_DEVICE",
                        "edge '" + edge.edgeId() + "' references an unknown device", null, start));
            PortSpec fromPort = portSpec(from, edge.fromPort());
            PortSpec toPort = portSpec(to, edge.toPort());
            if (fromPort == null || toPort == null)
                return finish(flowsheet, invalid("UNKNOWN_PORT",
                        "edge '" + edge.edgeId() + "' references an unknown port", null, start));
            if (fromPort.direction() != PortDirection.OUT || toPort.direction() != PortDirection.IN)
                return finish(flowsheet, invalid("PORT_DIRECTION",
                        "edge '" + edge.edgeId() + "' must run OUT -> IN", null, start));
        }

        Map<String, Map<String, Integer>> inputCounts = new HashMap<>();
        Map<String, Map<String, Integer>> outputCounts = new HashMap<>();
        LinkedHashMap<String, MutableStream> edgeStreams = new LinkedHashMap<>();
        for (PortEdge edge : flowsheet.edges())
        {
            edgeStreams.put(edge.edgeId(), new MutableStream());
            inputCounts.computeIfAbsent(edge.toDevice(), key -> new HashMap<>())
                    .merge(edge.toPort(), 1, Integer::sum);
            outputCounts.computeIfAbsent(edge.fromDevice(), key -> new HashMap<>())
                    .merge(edge.fromPort(), 1, Integer::sum);
        }

        Map<String, Map<String, MaterialStream>> inputs = new HashMap<>();
        Map<String, Map<String, MutableMaterialStream>> outputs = new HashMap<>();
        for (String deviceId : devices.keySet())
        {
            LinkedHashMap<String, MaterialStream> in = new LinkedHashMap<>();
            LinkedHashMap<String, MutableMaterialStream> out = new LinkedHashMap<>();
            for (PortEdge edge : flowsheet.edges())
            {
                MutableStream stream = edgeStreams.get(edge.edgeId());
                if (edge.toDevice().equals(deviceId))
                {
                    int count = inputCounts.getOrDefault(deviceId, Map.of())
                            .getOrDefault(edge.toPort(), 1);
                    String key = count > 1 ? edge.toPort() + '@' + edge.edgeId() : edge.toPort();
                    in.put(key, stream);
                }
                if (edge.fromDevice().equals(deviceId))
                {
                    int count = outputCounts.getOrDefault(deviceId, Map.of())
                            .getOrDefault(edge.fromPort(), 1);
                    String key = count > 1 ? edge.fromPort() + '@' + edge.edgeId() : edge.fromPort();
                    out.put(key, stream);
                }
            }
            inputs.put(deviceId, in);
            outputs.put(deviceId, out);
        }

        List<String> order = topologicalOrder(devices.keySet(), flowsheet.edges());
        if (order == null)
            return finish(flowsheet, invalid("CYCLE",
                    "recycle loops are not supported by the single-pass solver", null, start));

        Map<String, SimpleInventory> deviceInventories = inventories.computeIfAbsent(flowsheet,
                key -> Collections.synchronizedMap(new LinkedHashMap<>()));
        for (String deviceId : order)
        {
            FlowDevice device = devices.get(deviceId);
            SimpleInventory inventory = deviceInventories.computeIfAbsent(deviceId,
                    key -> new SimpleInventory());
            DeviceContext context = new DeviceContext(deviceId, dtSeconds,
                    inputs.getOrDefault(deviceId, Map.of()),
                    outputs.getOrDefault(deviceId, Map.of()),
                    inventory, Map.of());
            try
            {
                device.evaluate(context);
            }
            catch (DeviceException error)
            {
                String code = blank(error.diagnosticCode()) ? "DEVICE_FAILED" : error.diagnosticCode();
                String message = blank(error.getMessage()) ? "device failed" : error.getMessage();
                return finish(flowsheet, new SolveReport(SolveStatus.DEVICE_FAILED, 0, 0.0,
                        elapsed(start), List.of(deviceId),
                        List.of(new Diagnostic(code, message, deviceId))));
            }
            catch (RuntimeException error)
            {
                String message = blank(error.getMessage()) ? error.getClass().getName() : error.getMessage();
                return finish(flowsheet, new SolveReport(SolveStatus.DEVICE_FAILED, 0, 0.0,
                        elapsed(start), List.of(deviceId),
                        List.of(new Diagnostic("DEVICE_ERROR", message, deviceId))));
            }
        }

        return finish(flowsheet, new SolveReport(SolveStatus.CONVERGED, 1, 0.0,
                elapsed(start), List.of(), List.of()));
    }

    private static List<String> topologicalOrder(Set<String> deviceIds, Iterable<PortEdge> edges)
    {
        Map<String, Integer> indegree = new LinkedHashMap<>();
        for (String id : deviceIds) indegree.put(id, 0);
        for (PortEdge edge : edges) indegree.merge(edge.toDevice(), 1, Integer::sum);
        ArrayDeque<String> ready = new ArrayDeque<>();
        for (String id : deviceIds) if (indegree.get(id) == 0) ready.add(id);
        List<String> order = new ArrayList<>();
        while (!ready.isEmpty())
        {
            String id = ready.poll();
            order.add(id);
            for (PortEdge edge : edges)
            {
                if (!edge.fromDevice().equals(id)) continue;
                int remaining = indegree.merge(edge.toDevice(), -1, Integer::sum);
                if (remaining == 0) ready.add(edge.toDevice());
            }
        }
        return order.size() == deviceIds.size() ? order : null;
    }

    private static PortSpec portSpec(FlowDevice device, String name)
    {
        if (name == null) return null;
        for (PortSpec port : device.ports())
            if (name.equals(port.name())) return port;
        return null;
    }

    private static SolveReport invalid(String code, String message, String deviceId, long start)
    {
        List<String> failed = deviceId == null ? List.of() : List.of(deviceId);
        return new SolveReport(SolveStatus.INVALID_TOPOLOGY, 0, 0.0, elapsed(start), failed,
                List.of(new Diagnostic(code, message, deviceId)));
    }

    private static SolveReport finish(Flowsheet flowsheet, SolveReport report)
    {
        if (flowsheet instanceof AddonFlowsheet addon) addon.recordReport(report);
        return report;
    }

    private static long elapsed(long startNanos)
    {
        long elapsed = System.nanoTime() - startNanos;
        return Math.max(0L, elapsed);
    }

    private static boolean blank(String value)
    {
        return value == null || value.isBlank();
    }
}
