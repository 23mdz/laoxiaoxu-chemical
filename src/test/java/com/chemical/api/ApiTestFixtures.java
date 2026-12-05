package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.List;
import java.util.Map;

/**
 * Shared pure-Java fixtures for the API extension tests: a two-component feed
 * source and a pass-through sink. Both are ordinary {@link FlowDevice}s so the
 * production {@code SequentialSolver} can schedule them.
 */
final class ApiTestFixtures
{
    static final SpeciesId A = new SpeciesId("test.a");
    static final SpeciesId B = new SpeciesId("test.b");
    static final double FEED_A = 2.0;
    static final double FEED_B = 1.0;
    static final double FEED_TEMPERATURE_K = 320.0;
    static final double FEED_PRESSURE_PA = 200_000.0;
    static final double DT = 1.0;

    private ApiTestFixtures()
    {
    }

    static PortSpec in(String name)
    {
        return new PortSpec(name, PortType.LIQUID, PortDirection.IN, 100.0, false);
    }

    static PortSpec out(String name)
    {
        return new PortSpec(name, PortType.LIQUID, PortDirection.OUT, 100.0, false);
    }

    /** Constant two-component source with one OUT port named {@code "out"}. */
    static FlowDevice feed(String id)
    {
        return new FlowDevice()
        {
            private final List<PortSpec> ports = List.of(out("out"));

            @Override
            public String id()
            {
                return id;
            }

            @Override
            public List<PortSpec> ports()
            {
                return ports;
            }

            @Override
            public void evaluate(DeviceContext context) throws DeviceException
            {
                MutableMaterialStream stream = context.outputStreams().get("out");
                if (stream == null)
                    throw new DeviceException(context.deviceId(), "MISSING_PORT",
                            "feed needs a connected 'out' port");
                stream.clear();
                for (Map.Entry<SpeciesId, Double> entry
                        : Map.of(A, FEED_A, B, FEED_B).entrySet())
                {
                    stream.setMolarFlow(entry.getKey(), entry.getValue());
                }
                stream.setTemperatureK(FEED_TEMPERATURE_K);
                stream.setPressurePa(FEED_PRESSURE_PA);
                stream.setPhase(Phase.LIQUID);
            }
        };
    }

    /** Sink with one IN port named {@code "in"}; it only marks the stream consumed. */
    static FlowDevice sink(String id)
    {
        return new FlowDevice()
        {
            private final List<PortSpec> ports = List.of(in("in"));

            @Override
            public String id()
            {
                return id;
            }

            @Override
            public List<PortSpec> ports()
            {
                return ports;
            }

            @Override
            public void evaluate(DeviceContext context)
            {
                // The solver owns the streams; a sink intentionally does nothing.
            }
        };
    }
}
