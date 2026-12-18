package com.chemical.testindustry;

import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceModelProvider;
import com.chemical.api.DeviceSpi;
import com.chemical.api.FlowsheetBuilder;
import com.chemical.api.NamespacedId;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.testindustry.device.RetortModelProvider;
import com.chemical.testindustry.device.SinkFlowDevice;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V17.1 acceptance evidence that the independent test mod can compose a line
 * with Chemical's built-in device models and that its own device type is
 * associated with its model (R-I3/R-I4/R-I5).
 */
class TestIndustryBuiltinModelTest
{
    @AfterEach
    void cleanUp()
    {
        TestIndustryFixtures.reset();
    }

    @Test
    void addonLineComposesWithABuiltinPumpModel()
    {
        TestIndustryFixtures.resetAndRegister();
        assertTrue(ApiExtensions.builtinDeviceModelIds().contains("chemical.pump"),
                ApiExtensions.builtinDeviceModelIds()::toString);

        FlowDevice feed = ApiExtensions.deviceModel(TestIndustryIds.MODEL_WATER_FEED).orElseThrow()
                .create("feed", Map.of("flowMolPerS", 2.0, "temperatureK", 320.0,
                        "pressurePa", 200_000.0));
        FlowDevice pump = ApiExtensions.builtinDeviceModel("chemical.pump").orElseThrow()
                .create("pump", Map.of("head_pa", 50_000.0));
        SinkFlowDevice sink = (SinkFlowDevice) ApiExtensions
                .deviceModel(TestIndustryIds.MODEL_SINK).orElseThrow()
                .create("sink", Map.of());

        Flowsheet sheet = new FlowsheetBuilder()
                .addDevice(feed)
                .addDevice(pump)
                .addDevice(sink)
                .connect("feed-pump", "feed", TestIndustryIds.FEED_OUT, "pump", "in")
                .connect("pump-sink", "pump", "out", "sink", TestIndustryIds.PORT_LIQUID_IN)
                .build();

        SolveReport report = ChemicalApi.solvers().defaultSolver().orElseThrow()
                .solve(sheet, 0.05);
        assertEquals(SolveStatus.CONVERGED, report.status(), report.diagnostics()::toString);
        SinkFlowDevice.Snapshot snapshot = sink.lastInput();
        assertNotNull(snapshot, "the built-in sequential solver evaluated the line");
        assertEquals(2.0, snapshot.flows().getOrDefault(
                TestIndustryIds.BUILTIN_WATER_SPECIES, -1.0), 1.0e-9);
        assertEquals("water", TestIndustryIds.BUILTIN_WATER_SPECIES);
    }

    @Test
    void addonDeviceTypeDeclaresAndResolvesItsModel()
    {
        TestIndustryFixtures.resetAndRegister();
        DeviceSpi device = ChemicalApi.devices()
                .require(NamespacedId.parse(TestIndustryIds.DEVICE_RETORT));
        assertEquals(TestIndustryIds.MODEL_RETORT, device.modelId());
        DeviceModelProvider provider = ApiExtensions.deviceModelFor(device).orElseThrow();
        assertTrue(provider instanceof RetortModelProvider);
        assertSame(provider, ApiExtensions.requireDeviceModel(device));
        assertEquals(TestIndustryIds.MODEL_RETORT, provider.modelId());
    }
}
