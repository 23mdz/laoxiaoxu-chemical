package com.chemical.testindustry.device;

import com.chemical.api.DeviceSpi;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.testindustry.TestIndustryIds;

import java.util.List;
import java.util.Set;

/**
 * The new device type registered through {@code ChemicalApi.devices()}.
 *
 * <p>It declares the four custom LIQUID/GAS IN/OUT ports and a tick callback
 * that turns a regulated {@code powerW} parameter into accumulated energy and
 * reports invalid power as a {@code DeviceException} with a diagnostic code.
 * Chemical v1 never calls {@code tick} itself; the addon's block entity ticker
 * is the runtime adapter that invokes it.</p>
 */
public final class RetortDevice implements DeviceSpi
{
    /** Default electrical power of the retort in W. */
    public static final double DEFAULT_POWER_W = 600.0;

    private double energyJ;
    private int ticks;

    @Override
    public String id()
    {
        return TestIndustryIds.DEVICE_RETORT;
    }

    @Override
    public String owner()
    {
        return TestIndustryIds.OWNER;
    }

    @Override
    public String modelId()
    {
        return TestIndustryIds.MODEL_RETORT;
    }

    @Override
    public List<PortSpec> ports()
    {
        return RetortPorts.ports();
    }

    @Override
    public Set<String> capabilities()
    {
        return Set.of("tick", "retort", TestIndustryIds.MOD_ID + ":controlled");
    }

    @Override
    public void tick(TickContext context) throws DeviceException
    {
        double powerW = context.parameters().getOrDefault("powerW", DEFAULT_POWER_W);
        if (!Double.isFinite(powerW) || powerW < 0.0)
            throw new DeviceException(context.deviceId(), "INVALID_POWER",
                    "powerW must be finite and >= 0, got " + powerW);
        energyJ += powerW * context.dtSeconds();
        ticks++;
    }

    /** Accumulated energy in J; reset by {@link #reset()}. */
    public double energyJ()
    {
        return energyJ;
    }

    /** Number of successful tick calls. */
    public int ticks()
    {
        return ticks;
    }

    /** Clears the runtime counters (used when a batch completes). */
    public void reset()
    {
        energyJ = 0.0;
        ticks = 0;
    }
}
