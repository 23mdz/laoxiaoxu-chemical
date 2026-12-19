package com.chemical.core.flowsheet.impl;

import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable compiled flowsheet: the device/edge graph plus the last solve
 * report and a mutable dirty flag. Topology changes produce a new instance
 * (see {@link PortGraphBuilder}); parameter changes are tracked in place.
 */
public final class CompiledFlowsheet implements Flowsheet
{
    private final Map<String, FlowDevice> devices;
    private final List<PortEdge> edges;
    private final Map<String, PortEdge> edgeById;
    private final DirtyState dirty = new DirtyState();
    private volatile SolveReport lastReport = new SolveReport(
            SolveStatus.PAUSED_UNLOADED, 0, 0.0, 0L, List.of(),
            List.of(new Diagnostic("not_solved", "flowsheet has not been solved yet", null)));

    public CompiledFlowsheet(Collection<? extends FlowDevice> devices, Collection<? extends PortEdge> edges)
    {
        Objects.requireNonNull(devices, "devices");
        Objects.requireNonNull(edges, "edges");
        LinkedHashMap<String, FlowDevice> deviceMap = new LinkedHashMap<>();
        for (FlowDevice device : devices)
        {
            Objects.requireNonNull(device, "device");
            FlowDevice previous = deviceMap.putIfAbsent(device.id(), device);
            if (previous != null)
                throw new IllegalArgumentException("duplicate device id: " + device.id());
        }
        this.devices = Collections.unmodifiableMap(deviceMap);

        List<PortEdge> edgeList = new ArrayList<>(edges.size());
        LinkedHashMap<String, PortEdge> edgeMap = new LinkedHashMap<>();
        for (PortEdge edge : edges)
        {
            Objects.requireNonNull(edge, "edge");
            PortEdge previous = edgeMap.putIfAbsent(edge.edgeId(), edge);
            if (previous != null)
                throw new IllegalArgumentException("duplicate edge id: " + edge.edgeId());
            edgeList.add(edge);
        }
        this.edges = List.copyOf(edgeList);
        this.edgeById = Collections.unmodifiableMap(edgeMap);
    }

    @Override
    public Collection<FlowDevice> devices()
    {
        return devices.values();
    }

    @Override
    public Collection<PortEdge> edges()
    {
        return edges;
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

    public Optional<PortEdge> edge(String id)
    {
        if (id == null) return Optional.empty();
        return Optional.ofNullable(edgeById.get(id));
    }

    /** Records the newest solve result; called by the solver. */
    void setLastReport(SolveReport report)
    {
        lastReport = Objects.requireNonNull(report, "solve report");
    }

    public DirtyState dirtyState()
    {
        return dirty;
    }

    public void markTopologyDirty()
    {
        dirty.markTopologyChanged();
    }

    public void markParametersDirty()
    {
        dirty.markParametersChanged();
    }

    public boolean isDirty()
    {
        return dirty.isDirty();
    }

    public long topologyRevision()
    {
        return dirty.topologyRevision();
    }

    public long parameterRevision()
    {
        return dirty.parameterRevision();
    }

    public void clearDirty()
    {
        dirty.clear();
    }
}
