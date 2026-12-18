package com.chemical.testindustry.device;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.testindustry.TestIndustryIds;

import java.util.List;
import java.util.Map;

/**
 * Flowsheet computation model of the retort.
 *
 * <p>The model is deliberately conservative: liquid water (Chemical's built-in
 * {@code water} species) is split by {@code recovery} into the addon's new
 * {@code retort_distillate} substance and leftover water. Every other liquid
 * component passes through unchanged, and the gas stream passes through the
 * gas ports. The total molar flow into the device always equals the total
 * molar flow out of it.</p>
 */
public final class RetortFlowDevice implements FlowDevice
{
    /** Default fraction of water converted to distillate. */
    public static final double DEFAULT_RECOVERY = 1.0;

    private final String id;
    private final double recovery;

    /**
     * @param deviceId  flowsheet device id
     * @param recovery  fraction of water converted to distillate, within [0, 1]
     */
    public RetortFlowDevice(String deviceId, double recovery)
    {
        if (deviceId == null || deviceId.isBlank())
            throw new IllegalArgumentException("deviceId must not be blank");
        if (!Double.isFinite(recovery) || recovery < 0.0 || recovery > 1.0)
            throw new IllegalArgumentException("recovery must be finite and within [0, 1], got " + recovery);
        this.id = deviceId;
        this.recovery = recovery;
    }

    @Override
    public String id()
    {
        return id;
    }

    @Override
    public List<PortSpec> ports()
    {
        return RetortPorts.ports();
    }

    @Override
    public void evaluate(DeviceContext context) throws DeviceException
    {
        Map<String, MaterialStream> inputs = context.inputStreams();
        Map<String, MutableMaterialStream> outputs = context.outputStreams();
        MutableMaterialStream liquidOut = outputs.get(TestIndustryIds.PORT_LIQUID_OUT);
        MutableMaterialStream gasOut = outputs.get(TestIndustryIds.PORT_GAS_OUT);
        if (liquidOut != null) liquidOut.clear();
        if (gasOut != null) gasOut.clear();

        SpeciesId water = new SpeciesId(TestIndustryIds.BUILTIN_WATER_SPECIES);
        SpeciesId distillate = new SpeciesId(TestIndustryIds.SUBSTANCE_DISTILLATE);

        MaterialStream liquidIn = inputs.get(TestIndustryIds.PORT_LIQUID_IN);
        if (liquidIn != null)
        {
            if (liquidOut == null)
                throw new DeviceException(context.deviceId(), "MISSING_PORT",
                        "liquid_in has flow but no liquid_out port is connected");
            for (SpeciesId species : liquidIn.components())
            {
                if (species.equals(water)) continue;
                double flow = liquidIn.molarFlow(species);
                if (flow > 0.0) liquidOut.addMolarFlow(species, flow);
            }
            double waterFlow = liquidIn.molarFlow(water);
            if (waterFlow > 0.0)
            {
                double converted = waterFlow * recovery;
                double remaining = waterFlow - converted;
                if (converted > 0.0) liquidOut.addMolarFlow(distillate, converted);
                if (remaining > 0.0) liquidOut.addMolarFlow(water, remaining);
            }
            liquidOut.setTemperatureK(liquidIn.temperatureK());
            liquidOut.setPressurePa(liquidIn.pressurePa());
            liquidOut.setPhase(liquidIn.phase());
        }

        MaterialStream gasIn = inputs.get(TestIndustryIds.PORT_GAS_IN);
        if (gasIn != null)
        {
            if (gasOut == null)
                throw new DeviceException(context.deviceId(), "MISSING_PORT",
                        "gas_in has flow but no gas_out port is connected");
            for (SpeciesId species : gasIn.components())
            {
                double flow = gasIn.molarFlow(species);
                if (flow > 0.0) gasOut.addMolarFlow(species, flow);
            }
            gasOut.setTemperatureK(gasIn.temperatureK());
            gasOut.setPressurePa(gasIn.pressurePa());
            gasOut.setPhase(gasIn.phase());
        }
    }

    /** Configured water-to-distillate recovery fraction. */
    public double recovery()
    {
        return recovery;
    }
}
