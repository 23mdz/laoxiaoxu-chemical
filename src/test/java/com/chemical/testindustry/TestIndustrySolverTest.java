package com.chemical.testindustry;

import com.chemical.api.ChemicalApi;
import com.chemical.api.NamespacedId;
import com.chemical.api.SolverSpi;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.testindustry.device.RetortModelProvider;
import com.chemical.testindustry.device.SinkFlowDevice;
import com.chemical.testindustry.device.SinkModelProvider;
import com.chemical.testindustry.device.WaterFeedModelProvider;
import com.chemical.testindustry.flow.AddonFlowsheet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 17-03 custom solver evidence: the addon solver is registered through
 * {@code SolverSpi} and participates in real flow computation on a flowsheet
 * built only from public interfaces. Chemical's built-in
 * {@code chemical:sequential} solves the same graph, proving interoperability.
 */
class TestIndustrySolverTest
{
    private record Line(AddonFlowsheet sheet, SinkFlowDevice sink)
    {
    }

    @AfterEach
    void cleanUp()
    {
        TestIndustryFixtures.reset();
    }

    private static Line line(double recovery)
    {
        SinkFlowDevice sink = (SinkFlowDevice) new SinkModelProvider().create("sink", Map.of());
        AddonFlowsheet sheet = new AddonFlowsheet()
                .addDevice(new WaterFeedModelProvider().create("feed", Map.of("flowMolPerS", 2.0)))
                .addDevice(new RetortModelProvider().create("retort", Map.of("recovery", recovery)))
                .addDevice(sink)
                .connect("feed-retort", "feed", "liquid_out", "retort", "liquid_in")
                .connect("retort-sink", "retort", "liquid_out", "sink", "liquid_in");
        return new Line(sheet, sink);
    }

    @Test
    void customSolverSolvesTheAcyclicLine()
    {
        TestIndustryFixtures.resetAndRegister();
        SolverSpi solver = ChemicalApi.solvers().require(
                NamespacedId.parse(TestIndustryIds.SOLVER_SINGLE_PASS));
        Line line = line(1.0);
        SolveReport report = solver.solve(line.sheet(), 0.05);

        assertEquals(SolveStatus.CONVERGED, report.status());
        assertTrue(report.converged());
        assertEquals(1, report.iterations());
        assertEquals(0.0, report.residual(), 0.0);
        assertTrue(report.failedDevices().isEmpty());
        assertTrue(report.diagnostics().isEmpty());
        assertEquals(SolveStatus.CONVERGED, line.sheet().lastReport().status(),
                "the addon solver records its report on the addon flowsheet");

        SinkFlowDevice.Snapshot snapshot = line.sink().lastInput();
        assertNotNull(snapshot);
        assertEquals(2.0, snapshot.flows().get(TestIndustryIds.SUBSTANCE_DISTILLATE), 1.0e-9);
        assertFalse(snapshot.flows().containsKey(TestIndustryIds.BUILTIN_WATER_SPECIES));
        assertEquals(2.0, snapshot.flows().values().stream().mapToDouble(Double::doubleValue).sum(),
                1.0e-9);
        assertEquals(320.0, snapshot.temperatureK(), 1.0e-9);
        assertEquals(200_000.0, snapshot.pressurePa(), 1.0e-6);
        assertEquals("LIQUID", snapshot.phase());
    }

    @Test
    void recoverySplitsWaterAndConservesMoles()
    {
        TestIndustryFixtures.resetAndRegister();
        SolverSpi solver = ChemicalApi.solvers().require(
                NamespacedId.parse(TestIndustryIds.SOLVER_SINGLE_PASS));
        Line line = line(0.8);
        assertTrue(solver.solve(line.sheet(), 1.0).converged());

        SinkFlowDevice.Snapshot snapshot = line.sink().lastInput();
        assertEquals(1.6, snapshot.flows().get(TestIndustryIds.SUBSTANCE_DISTILLATE), 1.0e-9);
        assertEquals(0.4, snapshot.flows().get(TestIndustryIds.BUILTIN_WATER_SPECIES), 1.0e-9);
        assertEquals(2.0, snapshot.flows().values().stream().mapToDouble(Double::doubleValue).sum(),
                1.0e-9, "no mole is created or lost");
    }

    @Test
    void builtinChemicalSolverSolvesTheSameAddonLine()
    {
        TestIndustryFixtures.resetAndRegister();
        SolverSpi builtin = ChemicalApi.solvers().defaultSolver().orElseThrow();
        assertEquals("chemical:sequential", builtin.id());
        assertEquals("chemical", builtin.owner());

        Line line = line(1.0);
        SolveReport report = builtin.solve(line.sheet(), 0.05);
        assertTrue(report.converged(), "chemical:sequential must accept an addon-built Flowsheet");
        assertEquals(2.0, line.sink().lastInput().flows()
                .get(TestIndustryIds.SUBSTANCE_DISTILLATE), 1.0e-9);
    }

    @Test
    void cycleIsReportedAsInvalidTopology()
    {
        TestIndustryFixtures.resetAndRegister();
        SolverSpi solver = ChemicalApi.solvers().require(
                NamespacedId.parse(TestIndustryIds.SOLVER_SINGLE_PASS));
        AddonFlowsheet sheet = new AddonFlowsheet()
                .addDevice(new RetortModelProvider().create("retort_a", Map.of()))
                .addDevice(new RetortModelProvider().create("retort_b", Map.of()))
                .connect("a-b", "retort_a", "liquid_out", "retort_b", "liquid_in")
                .connect("b-a", "retort_b", "liquid_out", "retort_a", "liquid_in");
        SolveReport report = solver.solve(sheet, 0.05);

        assertEquals(SolveStatus.INVALID_TOPOLOGY, report.status());
        assertFalse(report.converged());
        assertEquals("CYCLE", report.diagnostics().get(0).code());
        assertTrue(report.diagnostics().get(0).message().contains("loop"), report.diagnostics().toString());
    }

    @Test
    void missingRequiredPortBecomesADeviceFailure()
    {
        TestIndustryFixtures.resetAndRegister();
        SolverSpi solver = ChemicalApi.solvers().require(
                NamespacedId.parse(TestIndustryIds.SOLVER_SINGLE_PASS));
        AddonFlowsheet sheet = new AddonFlowsheet()
                .addDevice(new WaterFeedModelProvider().create("feed", Map.of("flowMolPerS", 2.0)))
                .addDevice(new RetortModelProvider().create("retort", Map.of("recovery", 1.0)))
                .connect("feed-retort", "feed", "liquid_out", "retort", "liquid_in");
        SolveReport report = solver.solve(sheet, 0.05);

        assertEquals(SolveStatus.DEVICE_FAILED, report.status());
        assertEquals(java.util.List.of("retort"), report.failedDevices());
        Diagnostic diagnostic = report.diagnostics().get(0);
        assertEquals("retort", diagnostic.deviceId());
        assertEquals("MISSING_PORT", diagnostic.code());
        assertTrue(diagnostic.message().contains("liquid_out"), diagnostic.message());
    }

    @Test
    void unknownEdgePortIsReportedBeforeEvaluation()
    {
        TestIndustryFixtures.resetAndRegister();
        SolverSpi solver = ChemicalApi.solvers().require(
                NamespacedId.parse(TestIndustryIds.SOLVER_SINGLE_PASS));
        AddonFlowsheet sheet = new AddonFlowsheet()
                .addDevice(new WaterFeedModelProvider().create("feed", Map.of()))
                .addDevice(new RetortModelProvider().create("retort", Map.of()))
                .connect("bad-port", "feed", "liquid_out", "retort", "no_such_port");
        SolveReport report = solver.solve(sheet, 0.05);

        assertEquals(SolveStatus.INVALID_TOPOLOGY, report.status());
        assertEquals("UNKNOWN_PORT", report.diagnostics().get(0).code());
    }
}
