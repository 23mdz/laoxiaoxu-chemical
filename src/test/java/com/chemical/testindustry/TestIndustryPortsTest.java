package com.chemical.testindustry;

import com.chemical.api.ApiContractException;
import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceSpi;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.testindustry.device.RetortDevice;
import com.chemical.testindustry.device.RetortFlowDevice;
import com.chemical.testindustry.device.RetortModelProvider;
import com.chemical.testindustry.device.RetortPorts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03 custom port evidence: the device exposes LIQUID/GAS ports in both
 * directions, the flowsheet model uses the same list, invalid ports are
 * rejected, and the tick callback validates its power parameter.
 */
class TestIndustryPortsTest
{
    @AfterEach
    void cleanUp()
    {
        TestIndustryFixtures.reset();
    }

    @Test
    void deviceDeclaresLiquidAndGasPortsInBothDirections()
    {
        TestIndustryFixtures.reset();
        ApiExtensions.registerDeviceModel(new RetortModelProvider());
        ChemicalApi.devices().register(new RetortDevice());
        DeviceSpi device = ChemicalApi.devices().require(
                com.chemical.api.NamespacedId.parse(TestIndustryIds.DEVICE_RETORT));
        List<PortSpec> ports = device.ports();
        assertEquals(4, ports.size(), "LIQUID/GAS x IN/OUT");

        Map<String, PortSpec> byName = new HashMap<>();
        for (PortSpec port : ports) byName.put(port.name(), port);
        assertPort(byName.get("liquid_in"), PortType.LIQUID, PortDirection.IN, 100.0, true);
        assertPort(byName.get("gas_in"), PortType.GAS, PortDirection.IN, 50.0, true);
        assertPort(byName.get("liquid_out"), PortType.LIQUID, PortDirection.OUT, 100.0, true);
        assertPort(byName.get("gas_out"), PortType.GAS, PortDirection.OUT, 50.0, true);
    }

    @Test
    void flowsheetModelDeclaresTheSamePorts()
    {
        RetortFlowDevice model = (RetortFlowDevice) new RetortModelProvider().create("retort", Map.of());
        assertEquals(RetortPorts.ports(), model.ports());
        assertEquals("retort", model.id());
        assertEquals(1.0, model.recovery(), 0.0);
        assertEquals(0.5, ((RetortFlowDevice) new RetortModelProvider()
                .create("r", Map.of("recovery", 0.5))).recovery(), 0.0);
    }

    @Test
    void descriptorWithDuplicatePortNamesIsRejected()
    {
        TestIndustryFixtures.reset();
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ChemicalApi.devices().register(new DeviceSpi.Descriptor(
                        "chemical_test_industry:duplicate_ports", TestIndustryIds.OWNER,
                        List.of(new PortSpec("same", PortType.LIQUID, PortDirection.IN, 1.0, false),
                                new PortSpec("same", PortType.GAS, PortDirection.OUT, 1.0, false)),
                        Set.of())));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, error.code());
        assertTrue(error.field().startsWith("device.ports"), error.field());
        assertTrue(error.getMessage().contains("duplicate port name"));
        assertEquals(0, ChemicalApi.devices().size());
    }

    @Test
    void tickValidatesPowerAndAccumulatesEnergy() throws Exception
    {
        RetortDevice device = new RetortDevice();
        device.tick(new DeviceSpi.TickContext(TestIndustryIds.DEVICE_RETORT, 2.0, 0,
                Map.of("powerW", 50.0)));
        assertEquals(100.0, device.energyJ(), 1.0e-9);
        assertEquals(1, device.ticks());

        Double previous = device.energyJ();
        DeviceException error = assertThrows(DeviceException.class,
                () -> device.tick(new DeviceSpi.TickContext(TestIndustryIds.DEVICE_RETORT,
                        0.5, 1, Map.of("powerW", -10.0))));
        assertEquals(TestIndustryIds.DEVICE_RETORT, error.deviceId());
        assertEquals("INVALID_POWER", error.diagnosticCode());
        assertEquals(previous, device.energyJ());

        device.reset();
        assertEquals(0.0, device.energyJ(), 0.0);
        assertEquals(0, device.ticks());
    }

    private static void assertPort(PortSpec port, PortType type, PortDirection direction,
                                   double capacity, boolean valve)
    {
        assertTrue(port != null, "missing port");
        assertEquals(type, port.type());
        assertEquals(direction, port.direction());
        assertEquals(capacity, port.capacity(), 0.0);
        assertEquals(valve, port.hasValve());
    }
}
