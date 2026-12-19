// Read-only example for the V17 DeviceSpi; this file is documentation, not
// part of the Chemical build. Copy it into your own mod and change the
// namespace to your mod id.
package examplepack;

import com.chemical.api.DeviceSpi;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;

import java.util.List;
import java.util.Set;

/**
 * Illustrative device type with a real tick callback. The bundled
 * {@code devices.json} declares the same id as a data-only descriptor; load
 * one or the other, never both (duplicate ids are rejected).
 */
public final class ExampleHeaterDevice implements DeviceSpi
{
    private double energyJ;

    @Override
    public String id()
    {
        return "examplepack:demo_heater";
    }

    @Override
    public String owner()
    {
        return "examplepack";
    }

    @Override
    public List<PortSpec> ports()
    {
        return List.of(
                new PortSpec("in", PortType.LIQUID, PortDirection.IN, 100.0, false),
                new PortSpec("out", PortType.LIQUID, PortDirection.OUT, 100.0, false));
    }

    @Override
    public Set<String> capabilities()
    {
        return Set.of("tick", "heater", "examplepack:controlled");
    }

    @Override
    public void tick(TickContext context) throws DeviceException
    {
        double powerW = context.parameters().getOrDefault("powerW", 600.0);
        if (!Double.isFinite(powerW) || powerW < 0.0)
            throw new DeviceException(context.deviceId(), "INVALID_POWER",
                    "powerW must be finite and >= 0");
        energyJ += powerW * context.dtSeconds();
    }

    /** Energy delivered by tick callbacks so far, in joules. */
    public double energyJ()
    {
        return energyJ;
    }
}
