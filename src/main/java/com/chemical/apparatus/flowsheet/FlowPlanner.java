package com.chemical.apparatus.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Turns the pump settings of one compiled flowsheet into a per-edge design
 * flow (mL/s), then propagates that flow through the oriented graph exactly
 * like a sequential-modular process flowsheet would:
 *
 * <ul>
 *   <li>A pump seeds its intake and discharge edges with its budget split
 *       equally over the parallel ports. A pump edge is a <b>flow source</b>:
 *       the demand propagation below may not lower one side of a pump, so the
 *       suction and discharge design flows of every pump stay equal (P3.5-8;
 *       an asymmetric plan would make a pump absorb more than it emits and the
 *       water-only pump tank would discard the non-water remainder at commit).</li>
 *   <li>A storage device with a known total input passes that total on to its
 *       outputs (pipes and jackets are pass-through); a device with known total
 *       outputs demands the same total from its inputs.</li>
 *   <li>Everything unreachable from a running pump stays at zero - an idle or
 *       stopped pump therefore transports nothing and is reported as
 *       {@code NO_FLOW}.</li>
 * </ul>
 *
 * <p>Hydraulic throttling: when a pump's head cannot cover the modelled
 * pressure drop of its discharge edge at the design flow, the flow is reduced
 * to the head-limited value and a {@code FLOW_THROTTLED} diagnostic is emitted.
 * Only a pump that cannot move even a trickle is reported as
 * {@code INSUFFICIENT_HEAD} and gated to zero, so a faster pump always
 * transports at least as much as a slower one. The plan always returns finite,
 * non-negative flows.</p>
 */
final class FlowPlanner
{
    /** Upper bound of propagation passes (the graph is small and acyclic). */
    private static final int MAX_PASSES = 64;
    /** Below this throttled flow (mL/s) a pump counts as hydraulically stalled. */
    static final double MIN_FLOW_ML_PER_S = 0.1;

    static final String CODE_NO_FLOW = "NO_FLOW";
    static final String CODE_INSUFFICIENT_HEAD = "INSUFFICIENT_HEAD";
    static final String CODE_FLOW_THROTTLED = "FLOW_THROTTLED";

    private FlowPlanner()
    {
    }

    /** Result of one planning pass: edge flows plus player-visible diagnostics. */
    record Plan(Map<String, Double> edgeFlowMlPerS, List<Diagnostic> diagnostics)
    {
        Plan
        {
            edgeFlowMlPerS = Map.copyOf(edgeFlowMlPerS);
            diagnostics = List.copyOf(diagnostics);
        }

        double flow(String edgeId)
        {
            return edgeFlowMlPerS.getOrDefault(edgeId, 0.0);
        }
    }

    static Plan plan(Collection<WorldFlowDevice> devices)
    {
        Map<String, Double> design = new LinkedHashMap<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        List<WorldFlowDevice> all = new ArrayList<>(devices);
        for (WorldFlowDevice device : all)
        {
            for (PortEdge edge : device.outputEdges().values()) design.put(edge.edgeId(), null);
        }
        for (WorldFlowDevice device : all)
        {
            for (PortEdge edge : device.inputEdges().values()) design.putIfAbsent(edge.edgeId(), null);
        }

        List<WorldFlowDevice> pumps = new ArrayList<>();
        // P3.5-8: pump edges are fixed by the pump's own (head-throttled) budget
        // on BOTH sides. The downstream demand propagation below must never
        // lower only one side of a pump: a pump absorbs at its suction design
        // and emits at its discharge design, so an asymmetric plan leaves the
        // non-water part of the holdup behind and the water-only pump tank drops
        // it at commit (silent mass loss). A pump is a flow source, not a demand.
        Set<String> pumpEdges = new LinkedHashSet<>();
        for (WorldFlowDevice device : all)
        {
            if (!device.isPump()) continue;
            pumps.add(device);
            for (PortEdge edge : device.outputEdges().values()) pumpEdges.add(edge.edgeId());
            for (PortEdge edge : device.inputEdges().values()) pumpEdges.add(edge.edgeId());
            double budget = device.pumpBudgetMlPerS();
            int rpm = device.pumpRpm();
            if (budget > 0.0 && rpm > 0)
            {
                double head = device.pumpHeadPa();
                double drop = EdgeHydraulics.edgeDropPa(budget);
                if (drop > head + 1.0e-9)
                {
                    // throttle to what the head can actually push instead of
                    // silently stopping: a faster pump must never transport less
                    double limited = EdgeHydraulics.maxFlowMlPerSForHead(head);
                    if (limited < MIN_FLOW_ML_PER_S)
                    {
                        diagnostics.add(new Diagnostic(CODE_INSUFFICIENT_HEAD,
                                String.format("pump '%s' stalls: head %.0f Pa cannot cover the %.0f Pa "
                                                + "drop at the %.1f mL/s minimum flow",
                                        device.id(), head, EdgeHydraulics.edgeDropPa(MIN_FLOW_ML_PER_S),
                                        MIN_FLOW_ML_PER_S),
                                device.id()));
                        limited = 0.0;
                    }
                    else
                    {
                        diagnostics.add(new Diagnostic(CODE_FLOW_THROTTLED,
                                String.format("pump '%s' throttled %.1f -> %.1f mL/s "
                                                + "(head %.0f Pa < %.0f Pa design drop)",
                                        device.id(), budget, limited, head, drop),
                                device.id()));
                    }
                    budget = limited;
                }
            }
            if (budget <= 0.0) budget = 0.0;
            seed(design, device.outputEdges().values(), budget, true);
            seed(design, device.inputEdges().values(), budget, true);
        }

        // propagate through storage devices until the plan stops changing
        boolean changed = true;
        for (int pass = 0; pass < MAX_PASSES && changed; pass++)
        {
            changed = false;
            for (WorldFlowDevice device : all)
            {
                if (device.isPump()) continue;
                changed |= propagate(device, design, true, pumpEdges);
                changed |= propagate(device, design, false, pumpEdges);
            }
        }

        Map<String, Double> resolved = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : design.entrySet())
        {
            double value = entry.getValue() == null ? 0.0 : entry.getValue();
            if (!Double.isFinite(value) || value < 0.0) value = 0.0;
            resolved.put(entry.getKey(), value);
        }

        // a network with pumps that all sit at 0 RPM cannot transport anything
        if (!pumps.isEmpty())
        {
            boolean running = false;
            for (WorldFlowDevice pump : pumps)
            {
                if (pump.pumpBudgetMlPerS() > 0.0)
                {
                    running = true;
                    break;
                }
            }
            if (!running)
            {
                WorldFlowDevice first = pumps.get(0);
                diagnostics.add(new Diagnostic(CODE_NO_FLOW,
                        "pump '" + first.id() + "' is stopped (0 RPM): the network transports no material",
                        first.id()));
            }
        }
        return new Plan(resolved, diagnostics);
    }

    private static void seed(Map<String, Double> design,
                             Collection<PortEdge> edges,
                             double budget,
                             boolean splitEvenly)
    {
        if (edges.isEmpty()) return;
        double share = splitEvenly ? budget / edges.size() : budget;
        for (PortEdge edge : edges)
        {
            assign(design, edge.edgeId(), share);
        }
    }

    /**
     * One propagation rule for a non-pump device.
     *
     * @param downstream true: a known total input is passed on to the outputs;
     *                   false: a known total output demands the same from the
     *                   inputs
     * @param pumpEdges  edges owned by a pump; their design flow is fixed by the
     *                   pump budget and must never be lowered by demand
     *                   propagation (P3.5-8, otherwise the pump holdup
     *                   differential is discarded at commit)
     * @return true when at least one edge was assigned
     */
    private static boolean propagate(WorldFlowDevice device,
                                     Map<String, Double> design,
                                     boolean downstream,
                                     Set<String> pumpEdges)
    {
        Collection<String> knownSide;
        Collection<String> targetSide;
        if (downstream)
        {
            knownSide = edgeIds(device.inputEdges().values());
            targetSide = edgeIds(device.outputEdges().values());
        }
        else
        {
            knownSide = edgeIds(device.outputEdges().values());
            targetSide = edgeIds(device.inputEdges().values());
        }
        if (knownSide.isEmpty() || targetSide.isEmpty()) return false;

        double total = 0.0;
        for (String edgeId : knownSide)
        {
            Double value = design.get(edgeId);
            if (value == null) return false;
            total += value;
        }
        boolean changed = false;
        for (String edgeId : targetSide)
        {
            changed |= assign(design, edgeId, total / targetSide.size(), pumpEdges);
        }
        return changed;
    }

    private static Set<String> edgeIds(Collection<PortEdge> edges)
    {
        Set<String> ids = new LinkedHashSet<>();
        for (PortEdge edge : edges) ids.add(edge.edgeId());
        return ids;
    }

    /** Assigns a flow, keeping the smaller of two independent demands. */
    private static boolean assign(Map<String, Double> design, String edgeId, double value)
    {
        return assign(design, edgeId, value, Set.of());
    }

    /**
     * Assigns a flow, keeping the smaller of two independent demands, except for
     * pump edges: those keep the pump budget they were seeded with.
     */
    private static boolean assign(Map<String, Double> design, String edgeId, double value,
                                  Set<String> pumpEdges)
    {
        if (!Double.isFinite(value) || value < 0.0) value = 0.0;
        Double current = design.get(edgeId);
        if (current == null)
        {
            design.put(edgeId, value);
            return true;
        }
        if (pumpEdges.contains(edgeId)) return false;
        if (value < current - 1.0e-9)
        {
            design.put(edgeId, value);
            return true;
        }
        return false;
    }
}
