package com.chemical.testindustry;

import com.chemical.api.ApiExtensions;
import com.chemical.api.ChemicalApi;
import com.chemical.api.DeviceModelProvider;
import com.chemical.api.NamespacedId;
import com.chemical.api.SubstanceOwnership;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.testindustry.device.RetortFlowDevice;
import com.chemical.testindustry.device.SinkFlowDevice;
import com.chemical.testindustry.device.SinkModelProvider;
import com.chemical.testindustry.device.WaterFeedModelProvider;
import com.chemical.testindustry.flow.AddonFlowsheet;
import com.chemical.testindustry.flow.MutableStream;
import com.chemical.testindustry.flow.SimpleInventory;
import com.chemical.testindustry.solver.SinglePassSolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03 cross-mod production-line evidence: Chemical's built-in water species
 * enters the addon device and leaves as the addon's new substance, with the
 * line solved by the addon solver. The feed uses the real data-file id
 * {@code water}; the addon's new species is owned through the public registry.
 */
class TestIndustryProductionLineTest
{
    @AfterEach
    void cleanUp()
    {
        TestIndustryFixtures.reset();
    }

    private record Line(AddonFlowsheet sheet, SinkFlowDevice sink)
    {
    }

    private static Line line(double recovery, boolean throughRegistry)
    {
        FlowDevice feed = throughRegistry
                ? ApiExtensions.deviceModel(TestIndustryIds.MODEL_WATER_FEED).orElseThrow()
                        .create("feed", Map.of("flowMolPerS", 2.0, "temperatureK", 320.0,
                                "pressurePa", 200_000.0))
                : new WaterFeedModelProvider().create("feed",
                        Map.of("flowMolPerS", 2.0, "temperatureK", 320.0, "pressurePa", 200_000.0));
        FlowDevice retort = throughRegistry
                ? ApiExtensions.deviceModel(TestIndustryIds.MODEL_RETORT).orElseThrow()
                        .create("retort", Map.of("recovery", recovery))
                : new com.chemical.testindustry.device.RetortModelProvider()
                        .create("retort", Map.of("recovery", recovery));
        SinkFlowDevice sinkDevice = (SinkFlowDevice) (throughRegistry
                ? ApiExtensions.deviceModel(TestIndustryIds.MODEL_SINK).orElseThrow()
                        .create("sink", Map.of())
                : new SinkModelProvider().create("sink", Map.of()));
        AddonFlowsheet sheet = new AddonFlowsheet()
                .addDevice(feed)
                .addDevice(retort)
                .addDevice(sinkDevice)
                .connect("feed-retort", "feed", "liquid_out", "retort", "liquid_in")
                .connect("retort-sink", "retort", "liquid_out", "sink", "liquid_in");
        return new Line(sheet, sinkDevice);
    }

    @Test
    void chemicalWaterBecomesAddonDistillateThroughTheRetort() throws Exception
    {
        TestIndustryFixtures.resetAndRegister();
        assertTrue(chemicalDataDeclaresWater(), "chemical's built-in water data must exist");

        Line line = line(1.0, false);
        var report = new SinglePassSolver().solve(line.sheet(), 0.05);
        assertTrue(report.converged(), report.diagnostics().toString());

        SinkFlowDevice.Snapshot snapshot = line.sink().lastInput();
        assertNotNull(snapshot);
        assertEquals(2.0, snapshot.flows().get(TestIndustryIds.SUBSTANCE_DISTILLATE), 1.0e-9);
        assertFalse(snapshot.flows().containsKey(TestIndustryIds.BUILTIN_WATER_SPECIES),
                "all feed water is converted at recovery=1");
        assertEquals(2.0, snapshot.flows().values().stream().mapToDouble(Double::doubleValue).sum(),
                1.0e-9);

        NamespacedId product = NamespacedId.parse(TestIndustryIds.SUBSTANCE_DISTILLATE);
        SubstanceOwnership.Definition definition = ChemicalApi.substances().require(product);
        assertEquals("chemical_test_industry", definition.owner());
        assertEquals("H2O", definition.attribute("formula"));
    }

    @Test
    void lineIsBuiltFromRegisteredModelProviders()
    {
        TestIndustryFixtures.resetAndRegister();
        for (String modelId : List.of(TestIndustryIds.MODEL_WATER_FEED,
                TestIndustryIds.MODEL_RETORT, TestIndustryIds.MODEL_SINK))
        {
            DeviceModelProvider provider = ApiExtensions.deviceModel(modelId).orElseThrow();
            assertNotNull(provider);
            assertEquals(modelId, provider.modelId());
        }
        Line line = line(0.5, true);
        var report = new SinglePassSolver().solve(line.sheet(), 0.5);
        assertTrue(report.converged(), report.diagnostics().toString());
        SinkFlowDevice.Snapshot snapshot = line.sink().lastInput();
        assertEquals(1.0, snapshot.flows().get(TestIndustryIds.SUBSTANCE_DISTILLATE), 1.0e-9);
        assertEquals(1.0, snapshot.flows().get(TestIndustryIds.BUILTIN_WATER_SPECIES), 1.0e-9);
    }

    @Test
    void gasPortsPassAStreamThroughUnchanged() throws Exception
    {
        RetortFlowDevice retort = new RetortFlowDevice("retort", 1.0);
        MutableStream gasIn = new MutableStream();
        SpeciesId nitrogen = new SpeciesId("nitrogen");
        gasIn.setMolarFlow(nitrogen, 1.25);
        gasIn.setTemperatureK(350.0);
        gasIn.setPressurePa(150_000.0);
        gasIn.setPhase(Phase.GAS);
        MutableStream gasOut = new MutableStream();
        DeviceContext context = new DeviceContext("retort", 0.1,
                Map.of(TestIndustryIds.PORT_GAS_IN, gasIn),
                Map.of(TestIndustryIds.PORT_GAS_OUT, gasOut),
                new SimpleInventory(), Map.of());
        retort.evaluate(context);

        assertEquals(1.25, gasOut.molarFlow(nitrogen), 1.0e-9);
        assertEquals(350.0, gasOut.temperatureK(), 0.0);
        assertEquals(150_000.0, gasOut.pressurePa(), 0.0);
        assertEquals(Phase.GAS, gasOut.phase());
    }

    @Test
    void gasInputWithoutGasOutletIsADeviceError()
    {
        RetortFlowDevice retort = new RetortFlowDevice("retort", 1.0);
        MutableStream gasIn = new MutableStream();
        gasIn.setMolarFlow(new SpeciesId("nitrogen"), 1.0);
        DeviceContext context = new DeviceContext("retort", 0.1,
                Map.of(TestIndustryIds.PORT_GAS_IN, gasIn), Map.of(),
                new SimpleInventory(), Map.of());
        DeviceException error = assertThrows(DeviceException.class, () -> retort.evaluate(context));
        assertEquals("MISSING_PORT", error.diagnosticCode());
        assertEquals("retort", error.deviceId());
    }

    private static boolean chemicalDataDeclaresWater() throws Exception
    {
        try (InputStream stream = TestIndustryProductionLineTest.class.getClassLoader()
                .getResourceAsStream("data/chemical/substances/builtin.json"))
        {
            assertNotNull(stream, "data/chemical/substances/builtin.json must be on the test classpath");
            String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return json.contains("\"id\": \"water\"");
        }
    }
}
