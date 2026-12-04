package com.chemical.core.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.flowsheet.impl.CompiledFlowsheet;
import com.chemical.core.flowsheet.impl.PortGraphBuilder;
import com.chemical.core.flowsheet.impl.SequentialSolver;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.chemical.core.flowsheet.TestDevices.device;
import static com.chemical.core.flowsheet.TestDevices.in;
import static com.chemical.core.flowsheet.TestDevices.out;
import static com.chemical.core.flowsheet.TestDevices.read;
import static com.chemical.core.flowsheet.TestDevices.species;
import static com.chemical.core.flowsheet.TestDevices.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SequentialSolverTest
{
    private static final SpeciesId A = species("a");
    private static final SpeciesId B = species("b");
    private static final double DT = 1.0;

    private static FlowDevice feed(double flowA, double flowB)
    {
        return device("feed", List.of(out("out")),
                context -> write(context, "out", Map.of(A, flowA, B, flowB), 320.0, 200_000.0));
    }

    private static FlowDevice sink(String id)
    {
        return device(id, List.of(in("in")), context -> { });
    }

    private static CompiledFlowsheet solve(SequentialSolver solver, PortGraphBuilder builder)
    {
        CompiledFlowsheet flowsheet = builder.build().requireFlowsheet();
        solver.solve(flowsheet, DT);
        return flowsheet;
    }

    private static MaterialStream stream(SequentialSolver solver, CompiledFlowsheet flowsheet, String edge)
    {
        return solver.streamTable(flowsheet).stream(edge).orElseThrow();
    }

    private static boolean hasCode(List<Diagnostic> diagnostics, String code)
    {
        for (Diagnostic diagnostic : diagnostics)
        {
            if (diagnostic.code().equals(code)) return true;
        }
        return false;
    }

    @Test
    void acyclicThreeDeviceFlowsheetEvaluatesInOrderAndConservesMass()
    {
        FlowDevice reactor = device("reactor", List.of(in("in"), out("out")), context ->
        {
            double a = read(context, "in", A);
            double b = read(context, "in", B);
            // A -> B conversion; total moles are conserved.
            write(context, "out", Map.of(A, 0.5 * a, B, b + 0.5 * a));
        });

        SequentialSolver solver = new SequentialSolver();
        CompiledFlowsheet flowsheet = new PortGraphBuilder()
                .addDevice(feed(2.0, 1.0))
                .addDevice(reactor)
                .addDevice(sink("sink"))
                .connect("e1", "feed", "out", "reactor", "in")
                .connect("e2", "reactor", "out", "sink", "in")
                .build().requireFlowsheet();

        SolveReport report = solver.solve(flowsheet, DT);
        assertSame(report, flowsheet.lastReport(), "the solver reports must be recorded on the flowsheet");
        assertEquals(SolveStatus.CONVERGED, report.status());
        assertEquals(1, report.iterations());
        assertEquals(0.0, report.residual(), 0.0);
        assertTrue(report.converged());
        assertTrue(report.failedDevices().isEmpty());

        MaterialStream first = stream(solver, flowsheet, "e1");
        MaterialStream second = stream(solver, flowsheet, "e2");
        assertEquals(3.0, first.totalMolarFlow(), 1e-12);
        assertEquals(3.0, second.totalMolarFlow(), 1e-12, "the acyclic chain conserves total moles");
        assertEquals(1.0, second.molarFlow(A), 1e-12);
        assertEquals(2.0, second.molarFlow(B), 1e-12);
        assertEquals(200_000.0, first.pressurePa(), 0.0, "the feed state travels along its edge");

        assertTrue(solver.inventory(flowsheet, "reactor").isPresent());
        assertEquals(0.0, solver.inventory(flowsheet, "reactor").orElseThrow().totalAmount(), 0.0);
        assertTrue(solver.inventory(flowsheet, "missing").isEmpty());
    }

    @Test
    void singleRecycleLoopConvergesWithWegstein()
    {
        FlowDevice fresh = feed(1.0, 0.0);
        FlowDevice mixer = device("mixer", List.of(in("fresh"), in("recycle"), out("out")), context ->
        {
            double freshA = read(context, "fresh", A);
            double recycleA = read(context, "recycle", A);
            write(context, "out", Map.of(A, freshA + recycleA));
        });
        FlowDevice splitter = device("splitter", List.of(in("in"), out("product"), out("recycle")), context ->
        {
            double total = read(context, "in", A);
            write(context, "product", Map.of(A, 0.8 * total));
            write(context, "recycle", Map.of(A, 0.2 * total));
        });

        SequentialSolver solver = new SequentialSolver();
        CompiledFlowsheet flowsheet = solve(solver, new PortGraphBuilder()
                .addDevice(fresh)
                .addDevice(mixer)
                .addDevice(splitter)
                .addDevice(sink("product-sink"))
                .connect("e1", "feed", "out", "mixer", "fresh")
                .connect("e2", "mixer", "out", "splitter", "in")
                .connect("e3", "splitter", "product", "product-sink", "in")
                .connect("e4", "splitter", "recycle", "mixer", "recycle"));

        SolveReport report = flowsheet.lastReport();
        assertEquals(SolveStatus.CONVERGED, report.status());
        assertTrue(report.iterations() >= 2 && report.iterations() <= 20,
                "unexpected Wegstein iteration count " + report.iterations());
        assertTrue(report.residual() <= solver.tolerance(),
                "residual " + report.residual() + " must be within tolerance " + solver.tolerance());

        assertEquals(0.25, stream(solver, flowsheet, "e4").molarFlow(A), 1e-6,
                "recycle flow must satisfy r = 0.2 * (1 + r)");
        assertEquals(1.0, stream(solver, flowsheet, "e3").molarFlow(A), 1e-6,
                "product flow must equal the fresh feed");
        assertEquals(1.25, stream(solver, flowsheet, "e2").molarFlow(A), 1e-6);
    }

    @Test
    void multipleLoopsConvergeWithDampedNewton()
    {
        FlowDevice mixer = device("mixer",
                List.of(in("fresh"), in("ra"), in("rb"), out("out")), context ->
        {
            double total = read(context, "fresh", A) + read(context, "ra", A) + read(context, "rb", A);
            write(context, "out", Map.of(A, total));
        });
        FlowDevice splitter = device("splitter", List.of(in("in"), out("pa"), out("pb")), context ->
        {
            double total = read(context, "in", A);
            write(context, "pa", Map.of(A, 0.6 * total));
            write(context, "pb", Map.of(A, 0.4 * total));
        });
        FlowDevice unitA = device("unit-a", List.of(in("in"), out("ra")), context ->
                write(context, "ra", Map.of(A, 0.4 * read(context, "in", A))));
        FlowDevice unitB = device("unit-b", List.of(in("in"), out("rb")), context ->
                write(context, "rb", Map.of(A, 0.3 * read(context, "in", A))));

        SequentialSolver solver = new SequentialSolver();
        CompiledFlowsheet flowsheet = solve(solver, new PortGraphBuilder()
                .addDevice(feed(1.0, 0.0))
                .addDevice(mixer)
                .addDevice(splitter)
                .addDevice(unitA)
                .addDevice(unitB)
                .connect("e1", "feed", "out", "mixer", "fresh")
                .connect("e2", "mixer", "out", "splitter", "in")
                .connect("e3", "splitter", "pa", "unit-a", "in")
                .connect("e4", "splitter", "pb", "unit-b", "in")
                .connect("e5", "unit-a", "ra", "mixer", "ra")
                .connect("e6", "unit-b", "rb", "mixer", "rb"));

        SolveReport report = flowsheet.lastReport();
        assertEquals(SolveStatus.CONVERGED, report.status());
        assertTrue(report.iterations() > 1 && report.iterations() <= 60,
                "damped Newton iterations " + report.iterations());
        assertTrue(report.residual() <= solver.tolerance(),
                "residual " + report.residual() + " must be within tolerance " + solver.tolerance());
        assertEquals(0.375, stream(solver, flowsheet, "e5").molarFlow(A), 1e-6);
        assertEquals(0.1875, stream(solver, flowsheet, "e6").molarFlow(A), 1e-6);
        assertEquals(1.5625, stream(solver, flowsheet, "e2").molarFlow(A), 1e-6);
    }

    @Test
    void deviceExceptionBecomesDeviceFailedReport()
    {
        FlowDevice bad = device("bad-reactor", List.of(in("in"), out("out")), context ->
        {
            throw new DeviceException("bad-reactor", "OVERHEAT", "reactor too hot");
        });

        SequentialSolver solver = new SequentialSolver();
        CompiledFlowsheet flowsheet = new PortGraphBuilder()
                .addDevice(feed(1.0, 0.0))
                .addDevice(bad)
                .addDevice(sink("sink"))
                .connect("e1", "feed", "out", "bad-reactor", "in")
                .connect("e2", "bad-reactor", "out", "sink", "in")
                .build().requireFlowsheet();

        SolveReport report = solver.solve(flowsheet, DT);
        assertEquals(SolveStatus.DEVICE_FAILED, report.status());
        assertEquals(List.of("bad-reactor"), report.failedDevices());
        assertTrue(hasCode(report.diagnostics(), "OVERHEAT"));
        assertEquals("bad-reactor", report.diagnostics().get(0).deviceId());
        assertEquals(SolveStatus.DEVICE_FAILED, flowsheet.lastReport().status());
        assertFalse(report.converged());
    }

    @Test
    void runtimeDeviceFailureIsReportedNotThrown()
    {
        FlowDevice exploding = device("exploding", List.of(in("in"), out("out")), context ->
        {
            throw new IllegalStateException("boom");
        });

        SequentialSolver solver = new SequentialSolver();
        CompiledFlowsheet flowsheet = new PortGraphBuilder()
                .addDevice(feed(1.0, 0.0))
                .addDevice(exploding)
                .addDevice(sink("sink"))
                .connect("e1", "feed", "out", "exploding", "in")
                .connect("e2", "exploding", "out", "sink", "in")
                .build().requireFlowsheet();

        SolveReport report = solver.solve(flowsheet, DT);
        assertEquals(SolveStatus.DEVICE_FAILED, report.status());
        assertTrue(hasCode(report.diagnostics(), "DEVICE_RUNTIME_ERROR"));
        assertEquals(List.of("exploding"), report.failedDevices());
    }

    @Test
    void handBuiltInvalidTopologyReturnsInvalidTopology()
    {
        FlowDevice liquidFeed = feed(1.0, 0.0);
        FlowDevice gasSink = device("gas-sink",
                List.of(in("in", FlowsheetApi.PortType.GAS)), context -> { });
        CompiledFlowsheet mismatched = new CompiledFlowsheet(List.of(liquidFeed, gasSink),
                List.of(new PortEdge("e1", "feed", "out", "gas-sink", "in")));

        SequentialSolver solver = new SequentialSolver();
        SolveReport report = solver.solve(mismatched, DT);
        assertEquals(SolveStatus.INVALID_TOPOLOGY, report.status());
        assertTrue(hasCode(report.diagnostics(), "PORT_TYPE_MISMATCH"));
        assertEquals(SolveStatus.INVALID_TOPOLOGY, mismatched.lastReport().status());

        CompiledFlowsheet missingPort = new CompiledFlowsheet(List.of(liquidFeed, sink("sink")),
                List.of(new PortEdge("e1", "feed", "out", "sink", "nope")));
        SolveReport missing = solver.solve(missingPort, DT);
        assertEquals(SolveStatus.INVALID_TOPOLOGY, missing.status());
        assertTrue(hasCode(missing.diagnostics(), "UNKNOWN_PORT"));
    }

    @Test
    void parameterChangeRecomputesAndDirtyFlagsAreTracked()
    {
        FlowDevice gain = device("gain", List.of(in("in"), out("out")), context ->
        {
            double factor = context.parameters().getOrDefault("gain", 1.0);
            write(context, "out", Map.of(A, read(context, "in", A) * factor));
        });

        SequentialSolver solver = new SequentialSolver();
        CompiledFlowsheet flowsheet = new PortGraphBuilder()
                .addDevice(feed(1.0, 0.0))
                .addDevice(gain)
                .addDevice(sink("sink"))
                .connect("e1", "feed", "out", "gain", "in")
                .connect("e2", "gain", "out", "sink", "in")
                .build().requireFlowsheet();

        solver.solve(flowsheet, DT);
        assertEquals(1.0, stream(solver, flowsheet, "e2").molarFlow(A), 1e-12);
        assertFalse(flowsheet.isDirty());

        solver.setParameter("gain", "gain", 2.0);
        solver.setGlobalParameter("gain", 5.0);
        flowsheet.markParametersDirty();
        assertTrue(flowsheet.isDirty());
        assertTrue(flowsheet.dirtyState().parameterDirty());
        assertEquals(2.0, solver.parametersFor("gain").get("gain"), 0.0,
                "device parameter overrides the global one");

        solver.solve(flowsheet, DT);
        assertEquals(2.0, stream(solver, flowsheet, "e2").molarFlow(A), 1e-12,
                "re-solving after a parameter change must use the new value");
        assertTrue(flowsheet.isDirty(), "the solver does not clear the host's dirty flag");
        flowsheet.clearDirty();
        assertFalse(flowsheet.isDirty());
        assertFalse(flowsheet.dirtyState().parameterDirty());

        long topologyRevision = flowsheet.topologyRevision();
        flowsheet.markTopologyDirty();
        assertTrue(flowsheet.dirtyState().topologyDirty());
        assertTrue(flowsheet.topologyRevision() > topologyRevision);
        flowsheet.clearDirty();
        assertFalse(flowsheet.dirtyState().topologyDirty());
        assertFalse(flowsheet.isDirty());
    }

    @Test
    void nonConvergingLoopReportsMaxIterations()
    {
        FlowDevice fresh = feed(1.0, 0.0);
        FlowDevice mixer = device("mixer", List.of(in("fresh"), in("recycle"), out("out")), context ->
        {
            double total = read(context, "fresh", A) + 2.0 * read(context, "recycle", A);
            write(context, "out", Map.of(A, total));
        });
        FlowDevice splitter = device("splitter", List.of(in("in"), out("recycle")), context ->
                write(context, "recycle", Map.of(A, read(context, "in", A))));

        SequentialSolver solver = new SequentialSolver().maxIterations(10);
        CompiledFlowsheet flowsheet = solve(solver, new PortGraphBuilder()
                .addDevice(fresh)
                .addDevice(mixer)
                .addDevice(splitter)
                .connect("e1", "feed", "out", "mixer", "fresh")
                .connect("e2", "mixer", "out", "splitter", "in")
                .connect("e3", "splitter", "recycle", "mixer", "recycle"));

        SolveReport report = flowsheet.lastReport();
        assertEquals(SolveStatus.MAX_ITERATIONS, report.status());
        assertEquals(10, report.iterations());
        assertTrue(Double.isFinite(report.residual()) && report.residual() > solver.tolerance(),
                "residual " + report.residual());
        assertFalse(report.converged());
        assertTrue(Double.isFinite(stream(solver, flowsheet, "e3").molarFlow(A)));
    }

    @Test
    void resetDropsWarmStartStreams()
    {
        SequentialSolver solver = new SequentialSolver();
        CompiledFlowsheet flowsheet = solve(solver, new PortGraphBuilder()
                .addDevice(feed(1.0, 0.0))
                .addDevice(sink("sink"))
                .connect("e1", "feed", "out", "sink", "in"));
        assertNotNull(stream(solver, flowsheet, "e1"));

        solver.reset();
        assertTrue(solver.streamTable(flowsheet).isEmpty());
        assertTrue(solver.lastStreamTable().isEmpty());
        assertTrue(solver.inventory(flowsheet, "feed").isEmpty());
    }

    @Test
    void invalidArgumentsAreRejected()
    {
        SequentialSolver solver = new SequentialSolver();
        CompiledFlowsheet empty = new CompiledFlowsheet(List.of(), List.of());
        assertThrows(NullPointerException.class, () -> solver.solve(null, DT));
        assertThrows(IllegalArgumentException.class, () -> solver.solve(empty, 0.0));
        assertThrows(IllegalArgumentException.class, () -> solver.solve(empty, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> solver.maxIterations(0));
        assertThrows(IllegalArgumentException.class, () -> solver.tolerance(0.0));
        assertThrows(IllegalArgumentException.class, () -> solver.damping(0.0));
        assertEquals(SolveStatus.CONVERGED, solver.solve(empty, DT).status());
    }
}
