package com.chemical.testindustry.device;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.testindustry.TestIndustryIds;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sink with one LIQUID IN port. It does not retain the solver context or its
 * streams; it only stores an immutable snapshot of the last input stream so
 * tests can read the line's product without depending on implementation-only
 * stream classes.
 */
public final class SinkFlowDevice implements FlowDevice
{
    /** Immutable snapshot of the last input stream seen by the sink. */
    public record Snapshot(Map<String, Double> flows, double temperatureK,
                           double pressurePa, String phase)
    {
        public Snapshot
        {
            flows = Map.copyOf(flows);
        }
    }

    private final String id;
    private volatile Snapshot lastInput;

    public SinkFlowDevice(String deviceId)
    {
        if (deviceId == null || deviceId.isBlank())
            throw new IllegalArgumentException("deviceId must not be blank");
        this.id = deviceId;
    }

    @Override
    public String id()
    {
        return id;
    }

    @Override
    public List<PortSpec> ports()
    {
        return List.of(new PortSpec(TestIndustryIds.PORT_LIQUID_IN, PortType.LIQUID,
                PortDirection.IN, 100.0, false));
    }

    @Override
    public void evaluate(DeviceContext context)
    {
        MaterialStream in = context.inputStreams().get(TestIndustryIds.PORT_LIQUID_IN);
        if (in == null)
        {
            lastInput = new Snapshot(Map.of(), 0.0, 0.0, "");
            return;
        }
        Map<String, Double> flows = new LinkedHashMap<>();
        for (SpeciesId species : in.components())
        {
            double flow = in.molarFlow(species);
            if (flow > 0.0) flows.put(species.value(), flow);
        }
        lastInput = new Snapshot(flows, in.temperatureK(), in.pressurePa(), in.phase().name());
    }

    /** Snapshot of the last evaluated input, or {@code null} before the first solve. */
    public Snapshot lastInput()
    {
        return lastInput;
    }
}
