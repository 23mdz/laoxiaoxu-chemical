package com.chemical.core.thermo;

import com.chemical.core.thermo.impl.SolverSelector;
import com.chemical.sim.ImplicitEulerSolver;
import com.chemical.sim.ReactionNetwork;
import com.chemical.sim.ReactionSpec;
import com.chemical.sim.Rk4Solver;
import com.chemical.sim.SimState;
import com.chemical.sim.SimulationInput;
import com.chemical.sim.Species;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Solver selection policy plus the rigid JUnit evidence that justifies the
 * RK4/BDF1-only choice (no BDF2 history is implemented).
 */
class SolverSelectorTest
{
    @Test
    void nonStiffStepSelectsRk4()
    {
        SolverSelector.StiffnessEstimate estimate = new SolverSelector.StiffnessEstimate(2.0, 0.1, 0.05, false);
        SolverSelector.Selection selection = SolverSelector.select(estimate);
        assertEquals(SolverSelector.Kind.RK4, selection.kind());
        assertFalse(selection.bdf2Required());
        assertTrue(selection.reason().contains("RK4"), selection.reason());
        assertTrue(estimate.explicitStepIsSafe());
        assertEquals(0.1, estimate.explicitStabilityParameter(), 1.0e-15);
        assertEquals(20.0, estimate.stiffnessRatio(), 1.0e-12);
    }

    @Test
    void stiffStepSelectsBdf1()
    {
        SolverSelector.StiffnessEstimate estimate = new SolverSelector.StiffnessEstimate(1.0e5, 1.0, 0.05, false);
        SolverSelector.Selection selection = SolverSelector.select(estimate);
        assertEquals(SolverSelector.Kind.BDF1, selection.kind());
        assertTrue(selection.reason().contains("BDF1"), selection.reason());
        assertTrue(selection.reason().contains("exceeds"), selection.reason());
        assertFalse(estimate.explicitStepIsSafe());
    }

    @Test
    void overrideVocabularyIsExplicitAndRefusesBdf2()
    {
        SolverSelector.StiffnessEstimate stiff = new SolverSelector.StiffnessEstimate(1.0e5, 1.0, 0.05, true);
        assertEquals(SolverSelector.Kind.RK4, SolverSelector.select(stiff, "rk4").kind());
        assertEquals(SolverSelector.Kind.RK4, SolverSelector.select(stiff, "explicit").kind());
        assertEquals(SolverSelector.Kind.BDF1, SolverSelector.select(stiff, "bdf1").kind());
        assertEquals(SolverSelector.Kind.BDF1, SolverSelector.select(stiff, "implicit").kind());
        assertEquals(SolverSelector.Kind.BDF1, SolverSelector.select(stiff, "auto").kind(),
                "auto uses the heuristic on the stiff case");
        assertEquals(SolverSelector.Kind.BDF1, SolverSelector.select(stiff, " AUTO ").kind());

        IllegalArgumentException bdf2 = assertThrows(IllegalArgumentException.class,
                () -> SolverSelector.select(stiff, "bdf2"));
        assertTrue(bdf2.getMessage().contains("not implemented"), bdf2.getMessage());
        assertThrows(IllegalArgumentException.class, () -> SolverSelector.select(stiff, "radau"));
        assertThrows(IllegalArgumentException.class, () -> SolverSelector.select(stiff, "gear"));
    }

    @Test
    void systemPropertyHookMatchesTheKernelVocabulary()
    {
        SolverSelector.StiffnessEstimate nonStiff = new SolverSelector.StiffnessEstimate(1.0, 0.1, 0.05, false);
        SolverSelector.StiffnessEstimate stiff = new SolverSelector.StiffnessEstimate(1.0e5, 1.0, 0.05, false);
        assertEquals(SolverSelector.Kind.RK4, SolverSelector.fromSystemProperty(nonStiff, null).kind());
        assertEquals(SolverSelector.Kind.BDF1, SolverSelector.fromSystemProperty(stiff, "implicit").kind());
        assertEquals(SolverSelector.Kind.RK4, SolverSelector.fromSystemProperty(stiff, "explicit").kind());
        assertThrows(IllegalArgumentException.class,
                () -> SolverSelector.fromSystemProperty(stiff, "bdf2"));

        String previous = System.getProperty(SolverSelector.SYSTEM_PROPERTY);
        try
        {
            System.setProperty(SolverSelector.SYSTEM_PROPERTY, "implicit");
            assertEquals(SolverSelector.Kind.BDF1, SolverSelector.fromSystemProperty(nonStiff).kind(),
                    "-Dchemical.solver=implicit must force BDF1 through the shared property");
        }
        finally
        {
            if (previous == null) System.clearProperty(SolverSelector.SYSTEM_PROPERTY);
            else System.setProperty(SolverSelector.SYSTEM_PROPERTY, previous);
        }
    }

    @Test
    void stiffnessEstimateIsValidatedAndBoundaryIsInclusive()
    {
        assertThrows(IllegalArgumentException.class,
                () -> new SolverSelector.StiffnessEstimate(-1.0, 0.0, 0.05, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SolverSelector.StiffnessEstimate(1.0, 2.0, 0.05, false));
        assertThrows(IllegalArgumentException.class,
                () -> new SolverSelector.StiffnessEstimate(1.0, 0.5, 0.0, false));
        assertThrows(IllegalArgumentException.class,
                () -> SolverSelector.select((SolverSelector.StiffnessEstimate) null));

        // Exactly at the safety boundary is still explicit-safe (<= comparison).
        double rate = SolverSelector.RK4_SAFETY_FACTOR * SolverSelector.RK4_STABILITY_LIMIT / 0.05;
        SolverSelector.StiffnessEstimate boundary =
                new SolverSelector.StiffnessEstimate(rate, 1.0, 0.05, false);
        assertTrue(boundary.explicitStepIsSafe());
        assertEquals(SolverSelector.Kind.RK4, SolverSelector.select(boundary).kind());
        SolverSelector.StiffnessEstimate justStiff =
                new SolverSelector.StiffnessEstimate(rate * 1.0001, 1.0, 0.05, false);
        assertEquals(SolverSelector.Kind.BDF1, SolverSelector.select(justStiff).kind());
    }

    @Test
    void bdf2IsNotImplementedAndNeverReturned()
    {
        assertFalse(SolverSelector.bdf2Implemented(),
                "BDF2 must stay unimplemented until a rigid test proves BDF1 order insufficient");
        for (double rate : new double[] {0.1, 10.0, 1.0e5, 1.0e9})
        {
            SolverSelector.Selection selection = SolverSelector.select(
                    new SolverSelector.StiffnessEstimate(rate, Math.max(1.0e-3, rate * 1.0e-4), 0.05, true));
            assertTrue(selection.kind() == SolverSelector.Kind.RK4
                    || selection.kind() == SolverSelector.Kind.BDF1);
            assertFalse(selection.bdf2Required());
        }
    }

    @Test
    void rigidDecayShowsRk4CollapseAndBdf1Sufficiency()
    {
        double rate = 1.0e5;
        double dt = 0.05;
        ReactionNetwork network = new ReactionNetwork(
                List.of(new Species("A", 1.0, 100.0), new Species("B", 1.0, 100.0)),
                List.of(new ReactionSpec("decay", Map.of("A", 1.0), Map.of("B", 1.0),
                        Map.of("A", 1.0), rate, 0.0, 0.0)));

        SimulationInput input = new SimulationInput(network.speciesCount());
        input.setAmbientTemperatureK(298.15);
        input.setHeatLossWPerK(0.0);

        Rk4Solver rk4 = new Rk4Solver(network.speciesCount(), network.reactionCount());
        SimState explicitState = new SimState(network.speciesCount(), 1.0);
        explicitState.setMoles(0, 1.0);
        explicitState.setTemperatureK(298.15);
        rk4.step(network, explicitState, input, dt);
        assertTrue(rk4.rejectedSteps() + rk4.minStepHits() > 0,
                "RK4 must hit its limiter at k = 1e5 s^-1, dt = 0.05 s");
        assertEquals(0.0, explicitState.moles(0), 1.0e-12, "explicit min-step clamping collapses the stiff amount");

        ImplicitEulerSolver bdf1 = new ImplicitEulerSolver(network.speciesCount(), network.reactionCount());
        SimState implicitState = new SimState(network.speciesCount(), 1.0);
        implicitState.setMoles(0, 1.0);
        implicitState.setTemperatureK(298.15);
        bdf1.step(network, implicitState, input, dt);
        double analyticStep = 1.0 / (1.0 + rate * dt);
        assertEquals(analyticStep, implicitState.moles(0), analyticStep * 1.0e-9,
                "BDF1 takes the full step with the analytic amplification 1/(1 + k dt)");
        assertTrue(implicitState.moles(0) > 0.0, "BDF1 stays finite and non-negative where RK4 is clamped to zero");
        assertEquals(dt, bdf1.lastH(), 1.0e-12);
        assertEquals(0, bdf1.fallbackSteps(), "BDF1 must not need the RK4 fallback");

        SolverSelector.Selection selection = SolverSelector.select(
                new SolverSelector.StiffnessEstimate(rate, 1.0, dt, false));
        assertEquals(SolverSelector.Kind.BDF1, selection.kind(),
                "the rigid case is exactly the one the selector must route to BDF1");
        assertFalse(SolverSelector.bdf2Implemented(),
                "BDF1 keeps the full step finite/non-negative; no rigid test shows BDF2 order is required");
    }
}
