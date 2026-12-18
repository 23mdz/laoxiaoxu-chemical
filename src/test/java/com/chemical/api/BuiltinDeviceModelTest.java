package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V17.1 acceptance evidence for built-in device models and the
 * {@code DeviceSpi} model association (R-I3, R-I5).
 */
class BuiltinDeviceModelTest
{
    @BeforeEach
    void resetBefore()
    {
        ChemicalApi.reset();
        ApiExtensions.reset();
    }

    @AfterEach
    void resetAfter()
    {
        ChemicalApi.reset();
        ApiExtensions.reset();
    }

    private static DeviceModelProvider provider(String modelId)
    {
        return new DeviceModelProvider()
        {
            @Override
            public String modelId()
            {
                return modelId;
            }

            @Override
            public FlowDevice create(String deviceId, Map<String, Double> parameters)
            {
                return ApiExtensions.builtinDeviceModel("chemical.pump").orElseThrow()
                        .create(deviceId, parameters);
            }
        };
    }

    @Test
    void builtinModelsAreListedAndCreatable()
    {
        List<String> expected = List.of(
                "chemical.mixer", "chemical.splitter", "chemical.pump",
                "chemical.tank", "chemical.compressor");
        assertEquals(expected, ApiExtensions.builtinDeviceModelIds());
        assertEquals(expected, ApiExtensions.deviceModelIds(),
                "deviceModelIds() includes the built-in models");
        assertEquals(expected.size(), ApiExtensions.builtinDeviceModelProviders().size());
        assertEquals(expected.size(), ApiExtensions.deviceModelProviders().size());
        assertEquals(expected, ApiExtensions.report().loadedDeviceModels());

        for (String modelId : expected)
        {
            assertTrue(ApiExtensions.deviceModel(modelId).isPresent(), modelId);
            assertTrue(ApiExtensions.builtinDeviceModel(modelId).isPresent(), modelId);
            assertEquals(modelId, ApiExtensions.deviceModel(modelId).orElseThrow().modelId());
        }

        FlowDevice mixer = ApiExtensions.deviceModel("chemical.mixer").orElseThrow()
                .create("mixer-1", Map.of("inlet_count", 3.0));
        assertEquals("mixer-1", mixer.id());
        assertEquals(List.of("in0", "in1", "in2", "out"),
                mixer.ports().stream().map(port -> port.name()).toList());
        assertEquals(5, ApiExtensions.deviceModel("chemical.splitter").orElseThrow()
                .create("splitter-1", Map.of("outlet_count", 4.0)).ports().size());
        assertEquals(2, ApiExtensions.deviceModel("chemical.pump").orElseThrow()
                .create("pump-1", Map.of()).ports().size());
        assertEquals(2, ApiExtensions.deviceModel("chemical.tank").orElseThrow()
                .create("tank-1", Map.of("capacity_mol", 10.0, "outlet_flow_mol_per_s", 1.0))
                .ports().size());
        assertEquals(3, ApiExtensions.deviceModel("chemical.compressor").orElseThrow()
                .create("compressor-1", Map.of()).ports().size());

        assertTrue(ApiExtensions.deviceModel("chemical.not_a_model").isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.deviceModel("chemical.mixer").orElseThrow()
                        .create("bad", Map.of("inlet_count", 0.0)));
        assertThrows(IllegalArgumentException.class,
                () -> ApiExtensions.deviceModel("chemical.splitter").orElseThrow()
                        .create("bad", Map.of("outlet_count", 1.5)));
    }

    @Test
    void builtinModelIdsCannotBeShadowedByAddonRegistration()
    {
        DeviceModelProvider hijack = provider("chemical.mixer");
        assertFalse(ApiExtensions.registerDeviceModel(hijack),
                "an add-on must not replace a built-in model");
        assertTrue(ApiExtensions.report().failures().stream()
                        .anyMatch(failure -> failure.extensionId().equals("chemical.mixer")
                                && failure.message().contains("reserved")),
                ApiExtensions.report()::toString);
        DeviceModelProvider original = ApiExtensions.deviceModel("chemical.mixer").orElseThrow();
        assertFalse(original == hijack);
        assertEquals(List.of("chemical.mixer", "chemical.splitter", "chemical.pump",
                "chemical.tank", "chemical.compressor"), ApiExtensions.deviceModelIds());
    }

    @Test
    void deviceSpiModelBindingIsValidatedAndResolved()
    {
        DeviceSpi.Descriptor unbacked = new DeviceSpi.Descriptor(
                "acceptance:demo", "acceptance", List.of(), Set.of(), "acceptance.demo_model");
        assertThrows(ApiContractException.class,
                () -> ChemicalApi.devices().register(unbacked),
                "model id must exist before the device type is registered");

        DeviceModelProvider provider = provider("acceptance.demo_model");
        assertTrue(ApiExtensions.registerDeviceModel(provider));
        DeviceSpi.Descriptor device = new DeviceSpi.Descriptor(
                "acceptance:demo", "acceptance", List.of(), Set.of(), "acceptance.demo_model");
        ChemicalApi.devices().register(device);
        assertEquals("acceptance.demo_model", device.modelId());
        assertSame(provider, ApiExtensions.deviceModelFor(device).orElseThrow());
        assertSame(provider, ApiExtensions.requireDeviceModel(device));

        ApiContractException notOwned = assertThrows(ApiContractException.class,
                () -> new DeviceSpi.Descriptor("acceptance:bad_model", "acceptance",
                        List.of(), Set.of(), "other.demo_model"));
        assertEquals(ApiContractException.Code.INVALID_OWNER, notOwned.code());
        assertEquals("device.modelId", notOwned.field());

        ApiContractException malformed = assertThrows(ApiContractException.class,
                () -> new DeviceSpi.Descriptor("acceptance:bad_model", "acceptance",
                        List.of(), Set.of(), "Bad Model!"));
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, malformed.code());
        assertEquals(1, ChemicalApi.devices().size());
    }

    @Test
    void deviceTypeCanBindToABuiltinModel()
    {
        DeviceSpi.Descriptor pumpSkid = new DeviceSpi.Descriptor(
                "acceptance:pump_skid", "acceptance", List.of(), Set.of("pump"), "chemical.pump");
        ChemicalApi.devices().register(pumpSkid);
        assertEquals("chemical.pump", pumpSkid.modelId());
        DeviceModelProvider pump = ApiExtensions.deviceModel("chemical.pump").orElseThrow();
        assertSame(pump, ApiExtensions.deviceModelFor(pumpSkid).orElseThrow());
        assertSame(pump, ApiExtensions.requireDeviceModel(pumpSkid));
        FlowDevice created = ApiExtensions.requireDeviceModel(pumpSkid).create("skid-1", Map.of());
        assertEquals("skid-1", created.id());
        assertEquals(2, created.ports().size());
    }

    @Test
    void deviceWithoutModelIsLegalAndQueryReportsTheGap()
    {
        DeviceSpi.Descriptor device = new DeviceSpi.Descriptor(
                "acceptance:no_model", "acceptance", List.of(), Set.of());
        ChemicalApi.devices().register(device);
        assertEquals(null, device.modelId());
        assertTrue(ApiExtensions.deviceModelFor(device).isEmpty());
        ApiContractException error = assertThrows(ApiContractException.class,
                () -> ApiExtensions.requireDeviceModel(device));
        assertEquals(ApiContractException.Code.UNKNOWN_ID, error.code());
        assertEquals("device.modelId", error.field());
        assertTrue(error.remedy().contains("modelId"), error.remedy());
    }

    @Test
    void builtinModelsSurviveResetAndReloadWhileAddonModelsDoNot()
    {
        DeviceModelProvider custom = provider("test.custom_model");
        assertTrue(ApiExtensions.registerDeviceModel(custom));
        assertTrue(ApiExtensions.deviceModelIds().contains("test.custom_model"));
        assertEquals(ApiExtensions.builtinDeviceModelIds().size() + 1,
                ApiExtensions.deviceModelIds().size());

        ApiExtensions.reset();
        assertEquals(ApiExtensions.builtinDeviceModelIds(), ApiExtensions.deviceModelIds());
        assertTrue(ApiExtensions.deviceModel("test.custom_model").isEmpty());
        assertTrue(ApiExtensions.deviceModel("chemical.pump").isPresent());
        assertTrue(ApiExtensions.propertyProviders().isEmpty());

        ApiExtensions.reload();
        assertTrue(ApiExtensions.deviceModel(ConstantHeaterModel.MODEL_ID).isPresent(),
                "reload still discovers classpath extensions");
        assertEquals(ApiExtensions.builtinDeviceModelIds().size() + 1,
                ApiExtensions.deviceModelIds().size());
        assertTrue(ApiExtensions.deviceModelIds().containsAll(ApiExtensions.builtinDeviceModelIds()));
    }
}
