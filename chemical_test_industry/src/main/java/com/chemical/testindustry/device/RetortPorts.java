package com.chemical.testindustry.device;

import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.testindustry.TestIndustryIds;

import java.util.List;

/**
 * The custom port layout of the test addon device: one liquid and one gas
 * port in each direction. The same list is used by the {@code DeviceSpi}
 * declaration and by the flowsheet model so both layers agree.
 */
public final class RetortPorts
{
    /** Liquid port capacity in L/s (port contract unit). */
    public static final double LIQUID_CAPACITY = 100.0;
    /** Gas port capacity in L/s (port contract unit). */
    public static final double GAS_CAPACITY = 50.0;

    private static final List<PortSpec> PORTS = List.of(
            new PortSpec(TestIndustryIds.PORT_LIQUID_IN, PortType.LIQUID, PortDirection.IN,
                    LIQUID_CAPACITY, true),
            new PortSpec(TestIndustryIds.PORT_GAS_IN, PortType.GAS, PortDirection.IN,
                    GAS_CAPACITY, true),
            new PortSpec(TestIndustryIds.PORT_LIQUID_OUT, PortType.LIQUID, PortDirection.OUT,
                    LIQUID_CAPACITY, true),
            new PortSpec(TestIndustryIds.PORT_GAS_OUT, PortType.GAS, PortDirection.OUT,
                    GAS_CAPACITY, true));

    private RetortPorts()
    {
    }

    /** Immutable port list shared by the device type and the flowsheet model. */
    public static List<PortSpec> ports()
    {
        return PORTS;
    }
}
