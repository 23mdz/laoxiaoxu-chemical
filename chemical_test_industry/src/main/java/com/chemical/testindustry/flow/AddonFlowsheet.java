package com.chemical.testindustry.flow;

import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Flowsheet graph built from the public {@code FlowsheetApi} interfaces only.
 *
 * <p>Chemical ships no public flowsheet builder or compiled-flowsheet class;
 * the addon therefore keeps a small insertion-ordered graph that any
 * {@code FlowSolver} (the addon's or Chemical's built-in
 * {@code chemical:sequential}) can consume. The report recorded here is the
 * addon solver's last result; Chemical's built-in solver returns its report
 * directly.</p>
 */
public final class AddonFlowsheet implements Flowsheet
{
    private final LinkedHashMap<String, FlowDevice> devices = new LinkedHashMap<>();
    private final List<PortEdge> edges = new ArrayList<>();
    private volatile SolveReport lastReport;

    public AddonFlowsheet()
    {
        lastReport = new SolveReport(SolveStatus.PAUSED_UNLOADED, 0, 0.0, 0L, List.of(),
                List.of(new Diagnostic("not_solved", "flowsheet has not been solved yet", null)));
    }

    /** Adds one device; duplicate ids are rejected. */
    public AddonFlowsheet addDevice(FlowDevice device)
    {
        if (device == null) throw new IllegalArgumentException("device");
        if (device.id() == null || device.id().isBlank())
            throw new IllegalArgumentException("device id must not be blank");
        if (devices.putIfAbsent(device.id(), device) != null)
            throw new IllegalArgumentException("duplicate device id: " + device.id());
        return this;
    }

    /** Adds one directed port edge. */
    public AddonFlowsheet connect(String edgeId, String fromDevice, String fromPort,
                                  String toDevice, String toPort)
    {
        edges.add(new PortEdge(edgeId, fromDevice, fromPort, toDevice, toPort));
        return this;
    }

    @Override
    public Collection<FlowDevice> devices()
    {
        return List.copyOf(devices.values());
    }

    @Override
    public Collection<PortEdge> edges()
    {
        return List.copyOf(edges);
    }

    @Override
    public Optional<FlowDevice> device(String id)
    {
        if (id == null) return Optional.empty();
        return Optional.ofNullable(devices.get(id));
    }

    @Override
    public SolveReport lastReport()
    {
        return lastReport;
    }

    /** Records the newest report; called by the addon solver. */
    public void recordReport(SolveReport report)
    {
        if (report != null) lastReport = report;
    }

    /** Read-only device map for diagnostics. */
    public Map<String, FlowDevice> deviceMap()
    {
        return java.util.Collections.unmodifiableMap(devices);
    }
}
