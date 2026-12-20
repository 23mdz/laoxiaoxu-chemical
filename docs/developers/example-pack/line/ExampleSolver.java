package examplepack.line;

import com.chemical.api.SimpleInventory;
import com.chemical.api.SimpleMaterialStream;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A minimal one-pass, topological {@code SolverSpi}. It is deliberately simple:
 * it validates the graph, creates one stream per edge and one inventory per
 * device, evaluates devices in topological order, and returns a
 * {@code SolveReport} for every failure instead of throwing.
 *
 * <p>This is the addon-side solver pattern from the internal acceptance sample. It uses the
 * public {@code SimpleMaterialStream}/{@code SimpleInventory} implementations
 * (V17.1) for its edge streams and per-device inventories. Chemical's built-in
 * {@code chemical:sequential} solver consumes the same
 * {@code FlowsheetBuilder}-compiled flowsheet and the same device models; the
 * example runs both.</p>
 */
public final class ExampleSolver implements SolverSpi
{
    /** Solver id in {@code namespace:path} form. */
    public static final String ID = "examplepack:line_solver";
    /** Owner of the solver. */
    public static final String OWNER = "examplepack";

    @Override
    public String id()
    {
        return ID;
    }

    @Override
    public String owner()
    {
        return OWNER;
    }

    @Override
    public String version()
    {
        return "1.0.0";
    }

    @Override
    public java.util.Set<String> capabilities()
    {
        return java.util.Set.of("sequential", "examplepack:single_pass");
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
            return failure(null, SolveStatus.INVALID_TOPOLOGY, "INVALID_INPUT",
                    "flowsheet must not be null", null, start);
        if (!Double.isFinite(dtSeconds) || !(dtSeconds > 0.0))
            return failure(flowsheet, SolveStatus.INVALID_TOPOLOGY, "INVALID_INPUT",
                    "dtSeconds must be finite and > 0: " + dtSeconds, null, start);

        LinkedHashMap<String, FlowDevice> devices = new LinkedHashMap<>();
        for (FlowDevice device : flowsheet.devices())
        {
            if (device == null || device.id() == null || device.id().isBlank())
                return failure(flowsheet, SolveStatus.INVALID_TOPOLOGY, "INVALID_TOPOLOGY",
                        "every device needs a non-blank id", null, start);
            if (devices.putIfAbsent(device.id(), device) != null)
                return failure(flowsheet, SolveStatus.INVALID_TOPOLOGY, "INVALID_TOPOLOGY",
                        "duplicate device id: " + device.id(), device.id(), start);
        }

        LinkedHashMap<String, PortEdge> edgeById = new LinkedHashMap<>();
        for (PortEdge edge : flowsheet.edges())
        {
            if (edge == null)
                return failure(flowsheet, SolveStatus.INVALID_TOPOLOGY, "INVALID_TOPOLOGY",
                        "edge must not be null", null, start);
            if (edgeById.putIfAbsent(edge.edgeId(), edge) != null)
                return failure(flowsheet, SolveStatus.INVALID_TOPOLOGY, "INVALID_TOPOLOGY",
                        "duplicate edge id: " + edge.edgeId(), null, start);
            FlowDevice from = devices.get(edge.fromDevice());
            FlowDevice to = devices.get(edge.toDevice());
            if (from == null || to == null)
                return failure(flowsheet, SolveStatus.INVALID_TOPOLOGY, "UNKNOWN_DEVICE",
                        "edge '" + edge.edgeId() + "' references an unknown device", null, start);
            PortSpec fromPort = findPort(from, edge.fromPort());
            PortSpec toPort = findPort(to, edge.toPort());
            if (fromPort == null || toPort == null)
                return failure(flowsheet, SolveStatus.INVALID_TOPOLOGY, "UNKNOWN_PORT",
                        "edge '" + edge.edgeId() + "' references an unknown port", null, start);
            if (fromPort.direction() != PortDirection.OUT || toPort.direction() != PortDirection.IN)
                return failure(flowsheet, SolveStatus.INVALID_TOPOLOGY, "PORT_DIRECTION",
                        "edge '" + edge.edgeId() + "' must run OUT -> IN", null, start);
        }

        // One stream object per edge; the producing output and consuming input share it.
        LinkedHashMap<String, MutableMaterialStream> edgeStreams = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> inputCounts = new HashMap<>();
        Map<String, Map<String, Integer>> outputCounts = new HashMap<>();
        for (PortEdge edge : edgeById.values())
        {
            edgeStreams.put(edge.edgeId(), new SimpleMaterialStream());
            inputCounts.computeIfAbsent(edge.toDevice(), key -> new HashMap<>())
                    .merge(edge.toPort(), 1, Integer::sum);
            outputCounts.computeIfAbsent(edge.fromDevice(), key -> new HashMap<>())
                    .merge(edge.fromPort(), 1, Integer::sum);
        }

        Map<String, Map<String, MaterialStream>> inputs = new LinkedHashMap<>();
        Map<String, Map<String, MutableMaterialStream>> outputs = new LinkedHashMap<>();
        for (String deviceId : devices.keySet())
        {
            LinkedHashMap<String, MaterialStream> in = new LinkedHashMap<>();
            LinkedHashMap<String, MutableMaterialStream> out = new LinkedHashMap<>();
            for (PortEdge edge : edgeById.values())
            {
                MutableMaterialStream stream = edgeStreams.get(edge.edgeId());
                if (edge.toDevice().equals(deviceId))
                {
                    int count = inputCounts.getOrDefault(deviceId, Map.of())
                            .getOrDefault(edge.toPort(), 1);
                    in.put(count > 1 ? edge.toPort() + "@" + edge.edgeId() : edge.toPort(), stream);
                }
                if (edge.fromDevice().equals(deviceId))
                {
                    int count = outputCounts.getOrDefault(deviceId, Map.of())
                            .getOrDefault(edge.fromPort(), 1);
                    out.put(count > 1 ? edge.fromPort() + "@" + edge.edgeId() : edge.fromPort(), stream);
                }
            }
            inputs.put(deviceId, in);
            outputs.put(deviceId, out);
        }

        List<String> order = topologicalOrder(devices.keySet(), edgeById.values());
        if (order == null)
            return failure(flowsheet, SolveStatus.INVALID_TOPOLOGY, "CYCLE",
                    "recycle loops are not supported by the single-pass solver", null, start);

        Map<String, SimpleInventory> inventories = new LinkedHashMap<>();
        for (String deviceId : order)
        {
            FlowDevice device = devices.get(deviceId);
            SimpleInventory inventory = inventories.computeIfAbsent(deviceId, key -> new SimpleInventory());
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
                return failure(flowsheet, SolveStatus.DEVICE_FAILED, code, message, deviceId, start);
            }
            catch (RuntimeException error)
            {
                String message = blank(error.getMessage()) ? error.getClass().getName() : error.getMessage();
                return failure(flowsheet, SolveStatus.DEVICE_FAILED, "DEVICE_ERROR", message, deviceId, start);
            }
        }

        return new SolveReport(SolveStatus.CONVERGED, 1, 0.0,
                elapsed(start), List.of(), List.of());
    }

    private static SolveReport failure(Flowsheet flowsheet, SolveStatus status, String code,
                                       String message, String deviceId, long start)
    {
        return new SolveReport(status, 0, 0.0, elapsed(start),
                deviceId == null ? List.of() : List.of(deviceId),
                List.of(new Diagnostic(code, message, deviceId)));
    }

    private static List<String> topologicalOrder(java.util.Set<String> deviceIds, Iterable<PortEdge> edges)
    {
        Map<String, Integer> indegree = new LinkedHashMap<>();
        for (String id : deviceIds) indegree.put(id, 0);
        for (PortEdge edge : edges) indegree.merge(edge.toDevice(), 1, Integer::sum);
        List<String> order = new ArrayList<>();
        List<String> queue = new ArrayList<>();
        for (String id : deviceIds)
            if (indegree.get(id) == 0) queue.add(id);
        int head = 0;
        while (head < queue.size())
        {
            String id = queue.get(head++);
            order.add(id);
            for (PortEdge edge : edges)
            {
                if (!edge.fromDevice().equals(id)) continue;
                if (indegree.merge(edge.toDevice(), -1, Integer::sum) == 0) queue.add(edge.toDevice());
            }
        }
        return order.size() == deviceIds.size() ? order : null;
    }

    private static PortSpec findPort(FlowDevice device, String name)
    {
        for (PortSpec port : device.ports())
            if (port.name().equals(name)) return port;
        return null;
    }

    private static long elapsed(long startNanos)
    {
        return Math.max(0L, System.nanoTime() - startNanos);
    }

    private static boolean blank(String value)
    {
        return value == null || value.isBlank();
    }
}
