package com.chemical.testindustry.device;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.testindustry.TestIndustryIds;

import java.util.List;

/**
 * Constant liquid-water source used to feed the cross-mod production line.
 * It emits Chemical's built-in {@code water} species, not an addon species.
 */
public final class WaterFeedFlowDevice implements FlowDevice
{
    private final String id;
    private final double flowMolPerS;
    private final double temperatureK;
    private final double pressurePa;

    /**
     * @param deviceId     flowsheet device id
     * @param flowMolPerS  water molar flow, finite and > 0
     * @param temperatureK feed temperature, finite and > 0
     * @param pressurePa   feed pressure, finite and >= 0
     */
    public WaterFeedFlowDevice(String deviceId, double flowMolPerS, double temperatureK, double pressurePa)
    {
        if (deviceId == null || deviceId.isBlank())
            throw new IllegalArgumentException("deviceId must not be blank");
        if (!Double.isFinite(flowMolPerS) || !(flowMolPerS > 0.0))
            throw new IllegalArgumentException("flowMolPerS must be finite and > 0, got " + flowMolPerS);
        if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
            throw new IllegalArgumentException("temperatureK must be finite and > 0, got " + temperatureK);
        if (!Double.isFinite(pressurePa) || pressurePa < 0.0)
            throw new IllegalArgumentException("pressurePa must be finite and >= 0, got " + pressurePa);
        this.id = deviceId;
        this.flowMolPerS = flowMolPerS;
        this.temperatureK = temperatureK;
        this.pressurePa = pressurePa;
    }

    @Override
    public String id()
    {
        return id;
    }

    @Override
    public List<PortSpec> ports()
    {
        return List.of(new PortSpec(TestIndustryIds.FEED_OUT, PortType.LIQUID, PortDirection.OUT,
                100.0, false));
    }

    @Override
    public void evaluate(DeviceContext context) throws DeviceException
    {
        MutableMaterialStream out = context.outputStreams().get(TestIndustryIds.FEED_OUT);
        if (out == null)
            throw new DeviceException(context.deviceId(), "MISSING_PORT",
                    "water feed needs a connected 'liquid_out' port");
        out.clear();
        out.setMolarFlow(new SpeciesId(TestIndustryIds.BUILTIN_WATER_SPECIES), flowMolPerS);
        out.setTemperatureK(temperatureK);
        out.setPressurePa(pressurePa);
        out.setPhase(Phase.LIQUID);
    }
}
