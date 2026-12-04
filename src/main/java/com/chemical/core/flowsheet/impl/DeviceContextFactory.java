package com.chemical.core.flowsheet.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Builds {@link DeviceContext}s and maps port names to edge streams.
 *
 * <p>One stream object is shared by the producing output port and the consuming
 * input port of an edge, so devices read and write the same material.</p>
 *
 * <p>Port-key rule: a port connected exactly once maps to its plain port name.
 * When a port is connected more than once (manifold policy of
 * {@link PortGraphBuilder}), every connection maps to
 * {@code portName@edgeId} so both streams are reachable.</p>
 */
public final class DeviceContextFactory
{
    /** Separator between port name and edge id for manifold connections. */
    public static final char CONNECTION_KEY_SEPARATOR = '@';

    private DeviceContextFactory()
    {
    }

    public static String connectionKey(String portName, String edgeId)
    {
        if (portName == null || portName.isBlank()) throw new IllegalArgumentException("port name");
        if (edgeId == null || edgeId.isBlank()) throw new IllegalArgumentException("edge id");
        return portName + CONNECTION_KEY_SEPARATOR + edgeId;
    }

    /** Input streams keyed by port name (or {@code port@edgeId} for manifolds). */
    public static Map<String, MaterialStream> inputStreams(FlowDevice device,
                                                           Collection<PortEdge> edges,
                                                           Map<String, ? extends MutableMaterialStream> edgeStreams)
    {
        Objects.requireNonNull(device, "device");
        Map<String, Integer> connectionCount = countConnections(device, edges, true);
        LinkedHashMap<String, MaterialStream> result = new LinkedHashMap<>();
        for (PortEdge edge : edges)
        {
            if (!edge.toDevice().equals(device.id())) continue;
            MutableMaterialStream stream = requireStream(edgeStreams, edge);
            String key = connectionCount.getOrDefault(edge.toPort(), 0) > 1
                    ? connectionKey(edge.toPort(), edge.edgeId())
                    : edge.toPort();
            result.put(key, stream);
        }
        return result;
    }

    /** Mutable output streams keyed by port name (or {@code port@edgeId}). */
    public static Map<String, MutableMaterialStream> outputStreams(FlowDevice device,
                                                                   Collection<PortEdge> edges,
                                                                   Map<String, ? extends MutableMaterialStream> edgeStreams)
    {
        Objects.requireNonNull(device, "device");
        Map<String, Integer> connectionCount = countConnections(device, edges, false);
        LinkedHashMap<String, MutableMaterialStream> result = new LinkedHashMap<>();
        for (PortEdge edge : edges)
        {
            if (!edge.fromDevice().equals(device.id())) continue;
            MutableMaterialStream stream = requireStream(edgeStreams, edge);
            String key = connectionCount.getOrDefault(edge.fromPort(), 0) > 1
                    ? connectionKey(edge.fromPort(), edge.edgeId())
                    : edge.fromPort();
            result.put(key, stream);
        }
        return result;
    }

    /** Assembles one context from already-resolved inputs/outputs. */
    public static DeviceContext create(FlowDevice device,
                                       double dtSeconds,
                                       Inventory inventory,
                                       Map<String, Double> parameters,
                                       Map<String, MaterialStream> inputStreams,
                                       Map<String, MutableMaterialStream> outputStreams)
    {
        Objects.requireNonNull(device, "device");
        return new DeviceContext(device.id(), dtSeconds,
                inputStreams == null ? Map.of() : inputStreams,
                outputStreams == null ? Map.of() : outputStreams,
                inventory,
                parameters == null ? Map.of() : parameters);
    }

    /** Finds a port spec by name (empty when the device has no such port). */
    public static Optional<PortSpec> port(FlowDevice device, String portName)
    {
        Objects.requireNonNull(device, "device");
        if (portName == null) return Optional.empty();
        for (PortSpec spec : device.ports())
        {
            if (spec.name().equals(portName)) return Optional.of(spec);
        }
        return Optional.empty();
    }

    private static Map<String, Integer> countConnections(FlowDevice device,
                                                         Collection<PortEdge> edges,
                                                         boolean inputs)
    {
        LinkedHashMap<String, Integer> counts = new LinkedHashMap<>();
        for (PortEdge edge : edges)
        {
            boolean belongs = inputs
                    ? edge.toDevice().equals(device.id())
                    : edge.fromDevice().equals(device.id());
            if (!belongs) continue;
            String port = inputs ? edge.toPort() : edge.fromPort();
            counts.merge(port, 1, Integer::sum);
        }
        return counts;
    }

    private static MutableMaterialStream requireStream(Map<String, ? extends MutableMaterialStream> edgeStreams,
                                                       PortEdge edge)
    {
        MutableMaterialStream stream = edgeStreams.get(edge.edgeId());
        if (stream == null)
            throw new IllegalArgumentException("no stream for edge " + edge.edgeId());
        return stream;
    }
}
