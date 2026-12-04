package com.chemical.core.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.impl.DeviceContextFactory;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.chemical.core.flowsheet.TestDevices.device;
import static com.chemical.core.flowsheet.TestDevices.in;
import static com.chemical.core.flowsheet.TestDevices.out;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeviceContextFactoryTest
{
    private static final SpeciesId WATER = new SpeciesId("water");

    @Test
    void singleConnectionsUsePlainPortNamesAndShareTheEdgeStream()
    {
        FlowDevice feed = device("feed", List.of(out("out")), context -> { });
        FlowDevice sink = device("sink", List.of(in("in")), context -> { });
        List<PortEdge> edges = List.of(new PortEdge("e1", "feed", "out", "sink", "in"));

        MutableMaterialStream stream = new ArrayMaterialStream();
        stream.setMolarFlow(WATER, 1.5);
        Map<String, MutableMaterialStream> streams = new LinkedHashMap<>();
        streams.put("e1", stream);

        Map<String, MutableMaterialStream> outputs =
                DeviceContextFactory.outputStreams(feed, edges, streams);
        Map<String, ? extends MaterialStream> inputs =
                DeviceContextFactory.inputStreams(sink, edges, streams);

        assertEquals(List.of("out"), List.copyOf(outputs.keySet()));
        assertEquals(List.of("in"), List.copyOf(inputs.keySet()));
        assertSame(stream, outputs.get("out"));
        assertSame(stream, inputs.get("in"));
        assertEquals(1.5, inputs.get("in").molarFlow(WATER), 0.0);

        DeviceContext context = DeviceContextFactory.create(feed, 2.0, new ArrayInventory(),
                Map.of("speed", 120.0), Map.of("in", stream), outputs);
        assertEquals("feed", context.deviceId());
        assertEquals(2.0, context.dtSeconds(), 0.0);
        assertEquals(120.0, context.parameters().get("speed"), 0.0);
        assertSame(outputs.get("out"), context.outputStreams().get("out"));
        assertTrue(DeviceContextFactory.port(feed, "out").isPresent());
        assertTrue(DeviceContextFactory.port(feed, "nope").isEmpty());
    }

    @Test
    void manifoldConnectionsUsePortAtEdgeKeys()
    {
        FlowDevice mixer = device("mixer", List.of(in("feed"), in("recycle"), out("out")), context -> { });
        List<PortEdge> edges = List.of(
                new PortEdge("e1", "feed-a", "out", "mixer", "feed"),
                new PortEdge("e2", "feed-b", "out", "mixer", "feed"));
        MutableMaterialStream first = new ArrayMaterialStream();
        MutableMaterialStream second = new ArrayMaterialStream();
        Map<String, MutableMaterialStream> streams = new LinkedHashMap<>();
        streams.put("e1", first);
        streams.put("e2", second);

        Map<String, ? extends MaterialStream> inputs =
                DeviceContextFactory.inputStreams(mixer, edges, streams);

        assertEquals(2, inputs.size());
        assertSame(first, inputs.get("feed@e1"));
        assertSame(second, inputs.get("feed@e2"));
        assertEquals("feed@e1", DeviceContextFactory.connectionKey("feed", "e1"));
    }
}
