package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeviceSpiTest
{
    private static final NamespacedId HEATER = NamespacedId.parse("alpha:heater");

    private static List<PortSpec> ports()
    {
        return List.of(
                new PortSpec("in", PortType.LIQUID, PortDirection.IN, 100.0, false),
                new PortSpec("out", PortType.LIQUID, PortDirection.OUT, 100.0, false));
    }

    private static DeviceSpi.Descriptor descriptor(String capabilities)
    {
        return new DeviceSpi.Descriptor("alpha:heater", "alpha", ports(), Set.of(capabilities));
    }

    @Test
    void registersDescriptorWithPortsCapabilitiesAndOwner()
    {
        DeviceSpi.Registry registry = new DeviceSpi.Registry();
        DeviceSpi.Descriptor descriptor = new DeviceSpi.Descriptor("alpha:heater", "alpha",
                ports(), Set.of("tick", "heater", "alpha:controlled"));
        assertSame(descriptor, registry.register(descriptor));
        assertEquals(1, registry.size());
        assertEquals(List.of(HEATER), registry.ids());
        assertEquals(List.of(descriptor), registry.all());
        assertSame(descriptor, registry.require(HEATER));
        assertEquals(2, registry.require(HEATER).ports().size());
        assertEquals(Set.of("tick", "heater", "alpha:controlled"),
                registry.require(HEATER).capabilities());
        assertEquals(PortType.LIQUID, registry.require(HEATER).ports().get(0).type());
        assertEquals(PortDirection.IN, registry.require(HEATER).ports().get(0).direction());
        assertThrows(UnsupportedOperationException.class,
                () -> registry.all().add(descriptor));
        assertThrows(UnsupportedOperationException.class,
                () -> registry.require(HEATER).ports().clear());
    }

    @Test
    void duplicateIdIsRejectedAndFirstRegistrationWins()
    {
        DeviceSpi.Registry registry = new DeviceSpi.Registry();
        DeviceSpi.Descriptor first = descriptor("tick");
        registry.register(first);
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> registry.register(descriptor("other")));
        assertEquals(ApiContractException.Code.DUPLICATE_ID, error.code());
        assertEquals("device.id", error.field());
        assertEquals("alpha:heater", error.identifier());
        assertTrue(error.reason().contains("never overwrite"), error.reason());
        assertTrue(error.getMessage().contains("fix:"), error.getMessage());
        assertSame(first, registry.require(HEATER));
        assertEquals(Set.of("tick"), registry.require(HEATER).capabilities());
        assertEquals(1, registry.size());
    }

    @Test
    void ownerMustOwnTheIdNamespaceOnConstructionAndRegistration()
    {
        ApiContractException constructor = assertThrows(ApiContractException.class,
                () -> new DeviceSpi.Descriptor("alpha:heater", "beta", List.of(), Set.of()));
        assertEquals(ApiContractException.Code.INVALID_OWNER, constructor.code());
        assertTrue(constructor.field().contains("owner"), constructor.field());
        assertTrue(constructor.getMessage().contains("fix:"), constructor.getMessage());

        DeviceSpi mismatched = new DeviceSpi()
        {
            @Override
            public String id()
            {
                return "alpha:heater";
            }

            @Override
            public String owner()
            {
                return "beta";
            }
        };
        DeviceSpi.Registry registry = new DeviceSpi.Registry();
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> registry.register(mismatched));
        assertEquals(ApiContractException.Code.INVALID_OWNER, error.code());
        assertEquals("device.owner", error.field());
        assertEquals(0, registry.size());

        ApiContractException invalidId = assertThrows(ApiContractException.class,
                () -> new DeviceSpi.Descriptor("heater", "beta", List.of(), Set.of()));
        assertEquals(ApiContractException.Code.INVALID_ID, invalidId.code());
    }

    @Test
    void onlyTheOwnerMayUnregister()
    {
        DeviceSpi.Registry registry = new DeviceSpi.Registry();
        DeviceSpi.Descriptor descriptor = descriptor("tick");
        registry.register(descriptor);
        ApiContractException denied = assertThrows(ApiContractException.class,
                () -> registry.unregister(HEATER, "beta"));
        assertEquals(ApiContractException.Code.NOT_OWNED, denied.code());
        assertEquals("requester", denied.field());
        assertTrue(denied.reason().contains("alpha"), denied.reason());
        assertTrue(registry.find(HEATER).isPresent());

        assertSame(descriptor, registry.unregister(HEATER, "alpha"));
        assertFalse(registry.find(HEATER).isPresent());
        assertEquals(0, registry.size());
        ApiContractException missing = assertThrows(ApiContractException.class,
                () -> registry.unregister(HEATER, "alpha"));
        assertEquals(ApiContractException.Code.UNKNOWN_ID, missing.code());
    }

    @Test
    void interfaceDefaultsGiveAnEmptyUsableDevice() throws Exception
    {
        DeviceSpi minimal = new DeviceSpi()
        {
            @Override
            public String id()
            {
                return "alpha:minimal";
            }

            @Override
            public String owner()
            {
                return "alpha";
            }
        };
        DeviceSpi.Registry registry = new DeviceSpi.Registry();
        registry.register(minimal);
        assertTrue(minimal.ports().isEmpty());
        assertTrue(minimal.capabilities().isEmpty());
        minimal.tick(new DeviceSpi.TickContext("placed-1", 0.05, 10L,
                Map.of("powerW", 600.0)));
        assertEquals(1, registry.size());
    }

    @Test
    void customTickCallbackReceivesContextAndReportsDeviceFailure() throws Exception
    {
        final double[] energy = {0.0};
        DeviceSpi counter = new DeviceSpi()
        {
            @Override
            public String id()
            {
                return "alpha:counter";
            }

            @Override
            public String owner()
            {
                return "alpha";
            }

            @Override
            public void tick(TickContext context)
            {
                energy[0] += context.parameters().getOrDefault("powerW", 600.0)
                        * context.dtSeconds();
            }
        };
        counter.tick(new DeviceSpi.TickContext("placed-1", 0.05, 10L, Map.of("powerW", 600.0)));
        counter.tick(new DeviceSpi.TickContext("placed-1", 0.10, 12L, Map.of("powerW", 200.0)));
        assertEquals(30.0 + 20.0, energy[0], 1.0e-9);

        DeviceSpi failing = new DeviceSpi()
        {
            @Override
            public String id()
            {
                return "alpha:failing";
            }

            @Override
            public String owner()
            {
                return "alpha";
            }

            @Override
            public void tick(TickContext context) throws DeviceException
            {
                throw new DeviceException(context.deviceId(), "INVALID_POWER",
                        "powerW must be finite and >= 0");
            }
        };
        DeviceException error = assertThrows(DeviceException.class,
                () -> failing.tick(new DeviceSpi.TickContext("placed-2", 0.05, 10L, Map.of())));
        assertEquals("placed-2", error.deviceId());
        assertEquals("INVALID_POWER", error.diagnosticCode());
    }

    @Test
    void invalidPortsAndCapabilitiesAreRejected()
    {
        ApiContractException duplicatePort = assertThrows(ApiContractException.class,
                () -> new DeviceSpi.Descriptor("alpha:heater", "alpha",
                        List.of(new PortSpec("in", PortType.LIQUID, PortDirection.IN, 1.0, false),
                                new PortSpec("in", PortType.GAS, PortDirection.OUT, 1.0, false)),
                        Set.of()));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, duplicatePort.code());
        assertTrue(duplicatePort.field().startsWith("device.ports"), duplicatePort.field());

        ApiContractException capability = assertThrows(ApiContractException.class,
                () -> new DeviceSpi.Descriptor("alpha:heater", "alpha", List.of(),
                        Set.of("Bad Cap")));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, capability.code());
        assertTrue(capability.field().startsWith("device.capabilities"), capability.field());

        ApiContractException nullPorts = assertThrows(ApiContractException.class,
                () -> new DeviceSpi.Descriptor("alpha:heater", "alpha", null, Set.of()));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, nullPorts.code());

        DeviceSpi badPorts = new DeviceSpi()
        {
            @Override
            public String id()
            {
                return "alpha:bad";
            }

            @Override
            public String owner()
            {
                return "alpha";
            }

            @Override
            public List<PortSpec> ports()
            {
                return null;
            }
        };
        DeviceSpi.Registry registry = new DeviceSpi.Registry();
        ApiContractException fromRegistry = assertThrows(ApiContractException.class,
                () -> registry.register(badPorts));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, fromRegistry.code());
        assertEquals(0, registry.size());
    }

    @Test
    void tickContextValidatesItsInputs()
    {
        for (Runnable operation : List.<Runnable>of(
                () -> new DeviceSpi.TickContext(" ", 0.05, 0L, Map.of()),
                () -> new DeviceSpi.TickContext(null, 0.05, 0L, Map.of()),
                () -> new DeviceSpi.TickContext("dev", 0.0, 0L, Map.of()),
                () -> new DeviceSpi.TickContext("dev", Double.NaN, 0L, Map.of()),
                () -> new DeviceSpi.TickContext("dev", 0.05, -1L, Map.of()),
                () -> new DeviceSpi.TickContext("dev", 0.05, 0L, Map.of(" ", 1.0)),
                () -> new DeviceSpi.TickContext("dev", 0.05, 0L, Map.of("powerW", Double.NaN))))
        {
            ApiContractException error = assertThrows(ApiContractException.class, operation::run);
            assertEquals(ApiContractException.Code.INVALID_DEFINITION, error.code());
            assertTrue(error.getMessage().contains("fix:"), error.getMessage());
        }
        Map<String, Double> params = new HashMap<>();
        params.put("powerW", null);
        ApiContractException nullValue = assertThrows(ApiContractException.class,
                () -> new DeviceSpi.TickContext("dev", 0.05, 0L, params));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, nullValue.code());
    }

    @Test
    void unknownDeviceLookupFailsWithId()
    {
        DeviceSpi.Registry registry = new DeviceSpi.Registry();
        assertTrue(registry.find(HEATER).isEmpty());
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> registry.require(HEATER));
        assertEquals(ApiContractException.Code.UNKNOWN_ID, error.code());
        assertEquals("alpha:heater", error.identifier());
        assertEquals("device.id", error.field());
        assertEquals(0, registry.size());
    }
}
