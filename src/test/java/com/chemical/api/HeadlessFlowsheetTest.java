package com.chemical.api;

import com.chemical.core.flowsheet.FlowsheetApi;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V17.1 acceptance evidence for headless flowsheet assembly (R-I4/R-G1):
 * a public builder, public simple stream/inventory implementations, and
 * public validation/compilation entry points that work without Minecraft.
 */
class HeadlessFlowsheetTest
{
    private static final SpeciesId A = ApiTestFixtures.A;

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

    @Test
    void publicSimpleStreamAndInventoryImplementTheContracts()
    {
        SimpleMaterialStream stream = new SimpleMaterialStream();
        assertEquals(SimpleMaterialStream.DEFAULT_TEMPERATURE_K, stream.temperatureK(), 0.0);
        assertEquals(SimpleMaterialStream.DEFAULT_PRESSURE_PA, stream.pressurePa(), 0.0);
        assertEquals(Phase.LIQUID, stream.phase());
        assertEquals(0, stream.componentCount());
        assertEquals(0.0, stream.totalMolarFlow(), 0.0);

        stream.setMolarFlow(A, 2.0);
        stream.addMolarFlow(A, 1.0);
        assertEquals(3.0, stream.molarFlow(A), 0.0);
        assertEquals(3.0, stream.totalMolarFlow(), 0.0);
        assertEquals(List.of(A), List.copyOf(stream.components()));
        stream.setTemperatureK(350.0);
        stream.setPressurePa(200_000.0);
        stream.setPhase(Phase.GAS);

        SimpleMaterialStream copy = new SimpleMaterialStream(stream);
        assertEquals(3.0, copy.molarFlow(A), 0.0);
        assertEquals(350.0, copy.temperatureK(), 0.0);
        assertEquals(200_000.0, copy.pressurePa(), 0.0);
        assertEquals(Phase.GAS, copy.phase());
        copy.clear();
        assertEquals(0.0, copy.totalMolarFlow(), 0.0);
        assertEquals(3.0, stream.molarFlow(A), 0.0, "the copy is independent");

        MutableMaterialStream fromFactory = StreamApi.newMaterialStream(List.of(A));
        fromFactory.setMolarFlow(A, 1.0);
        assertEquals(1.0, StreamApi.copyMaterialStream(fromFactory).molarFlow(A), 0.0);
        assertThrows(IllegalArgumentException.class, () -> stream.setMolarFlow(A, -1.0));
        assertThrows(IllegalArgumentException.class, () -> stream.setTemperatureK(0.0));

        SimpleInventory inventory = new SimpleInventory();
        assertEquals(0.0, inventory.totalAmount(), 0.0);
        inventory.add(A, 2.5);
        inventory.add(A, 0.5);
        assertEquals(3.0, inventory.amount(A), 0.0);
        assertEquals(3.0, inventory.totalAmount(), 0.0);
        assertEquals(3.0, inventory.remove(A, 4.0), 0.0,
                "remove never goes below zero and returns the amount removed");
        assertEquals(0.0, inventory.totalAmount(), 0.0);
        inventory.setAmount(A, 1.25);
        inventory.setTemperatureK(310.0);
        inventory.setPressurePa(150_000.0);
        inventory.setPhase(Phase.LIQUID);
        SimpleInventory inventoryCopy = new SimpleInventory(inventory);
        assertEquals(1.25, inventoryCopy.amount(A), 0.0);
        assertEquals(310.0, inventoryCopy.temperatureK(), 0.0);
        inventoryCopy.clear();
        assertEquals(0.0, inventoryCopy.totalAmount(), 0.0);
        assertEquals(1.25, inventory.amount(A), 0.0);
        assertThrows(IllegalArgumentException.class, () -> inventory.add(A, -1.0));
    }

    @Test
    void flowsheetBuilderAssemblesAndSolvesAHeadlessLine()
    {
        FlowDevice feed = ApiTestFixtures.feed("feed");
        FlowDevice sink = ApiTestFixtures.sink("sink");
        FlowsheetBuilder builder = new FlowsheetBuilder()
                .addDevice(feed)
                .addDevice(sink)
                .connect("feed-sink", "feed", "out", "sink", "in");
        assertTrue(builder.validate().isEmpty(), builder.validate()::toString);
        assertEquals(List.of(feed, sink), builder.devices());
        assertEquals(1, builder.edges().size());

        Flowsheet sheet = builder.build();
        assertEquals(2, sheet.devices().size());
        assertEquals(1, sheet.edges().size());
        assertTrue(sheet.device("feed").isPresent());
        assertTrue(sheet.device("sink").isPresent());

        SolverSpi solver = ChemicalApi.solvers().defaultSolver().orElseThrow();
        SolveReport report = solver.solve(sheet, 0.05);
        assertEquals(SolveStatus.CONVERGED, report.status(), report.diagnostics()::toString);
        assertTrue(report.converged());

        SolveReport convenience = builder.solve(solver, 0.05);
        assertEquals(SolveStatus.CONVERGED, convenience.status());
    }

    @Test
    void flowsheetBuilderConnectsABuiltinModelWithCustomDevices()
    {
        FlowDevice pump = ApiExtensions.builtinDeviceModel("chemical.pump").orElseThrow()
                .create("pump", Map.of("head_pa", 50_000.0));
        Flowsheet sheet = new FlowsheetBuilder()
                .addDevice(ApiTestFixtures.feed("feed"))
                .addDevice(pump)
                .addDevice(ApiTestFixtures.sink("sink"))
                .connect("feed-pump", "feed", "out", "pump", "in")
                .connect("pump-sink", "pump", "out", "sink", "in")
                .build();
        assertEquals(3, sheet.devices().size());
        assertTrue(sheet.device("pump").isPresent());
        SolveReport report = ChemicalApi.solvers().defaultSolver().orElseThrow()
                .solve(sheet, 0.05);
        assertEquals(SolveStatus.CONVERGED, report.status(), report.diagnostics()::toString);
    }

    @Test
    void flowsheetBuilderReportsTopologyDiagnosticsInsteadOfHalfBuiltSheets()
    {
        FlowsheetBuilder unknownEdge = new FlowsheetBuilder()
                .addDevice(ApiTestFixtures.feed("feed"))
                .connect("bad", "feed", "out", "missing", "in");
        List<Diagnostic> diagnostics = unknownEdge.validate();
        assertFalse(diagnostics.isEmpty());
        assertTrue(diagnostics.stream().anyMatch(d -> "UNKNOWN_DEVICE".equals(d.code())),
                diagnostics::toString);
        ApiContractException error = assertThrows(ApiContractException.class, unknownEdge::build);
        assertEquals(ApiContractException.Code.INVALID_DEFINITION, error.code());
        assertEquals("flowsheet", error.field());
        assertTrue(error.reason().contains("UNKNOWN_DEVICE"), error.reason());
        assertTrue(error.getMessage().contains("fix:"), error.getMessage());

        FlowsheetBuilder duplicate = new FlowsheetBuilder()
                .addDevice(ApiTestFixtures.feed("feed"))
                .addDevice(ApiTestFixtures.feed("feed"));
        assertTrue(duplicate.validate().stream().anyMatch(d -> "DUPLICATE_DEVICE".equals(d.code())),
                duplicate.validate()::toString);

        assertThrows(ApiContractException.class, () -> new FlowsheetBuilder().addDevice(null));
        assertThrows(ApiContractException.class, () -> new FlowsheetBuilder().connect(null));
        assertThrows(UnsupportedOperationException.class, () -> builderDevices().add(null));
    }

    private static List<FlowDevice> builderDevices()
    {
        return new FlowsheetBuilder().addDevice(ApiTestFixtures.feed("feed")).devices();
    }

    @Test
    void flowsheetApiExposesPublicValidationAndCompileEntryPoints()
    {
        FlowDevice feed = ApiTestFixtures.feed("feed");
        FlowDevice sink = ApiTestFixtures.sink("sink");
        List<FlowsheetApi.PortEdge> edges = List.of(
                new FlowsheetApi.PortEdge("feed-sink", "feed", "out", "sink", "in"));
        assertTrue(FlowsheetApi.validateTopology(List.of(feed, sink), edges).isEmpty());
        Flowsheet sheet = FlowsheetApi.compile(List.of(feed, sink), edges);
        assertNotNull(sheet);
        assertEquals(2, sheet.devices().size());
        assertEquals(1, sheet.edges().size());

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> FlowsheetApi.compile(List.of(feed), edges));
        assertTrue(error.getMessage().contains("UNKNOWN_DEVICE"), error.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> FlowsheetApi.compile(null, edges));
        assertThrows(IllegalArgumentException.class,
                () -> FlowsheetApi.validateTopology(List.of(feed), null));
    }
}
