package com.chemical.sim;

import com.chemical.ChemConstants;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BDF1 implicit solver tests: stiff stability, Newton convergence, the
 * strong-exotherm safety path and the explicit-RK4 contrast at the same step
 * size. Pure kernel only, no Minecraft bootstrap.
 */
class ImplicitSolverTest
{
    /** Stiff rate used by the decay/exotherm cases (1/s). */
    private static final double FAST_RATE = 1.0e5;
    /** One game tick: the step an explicit RK4 cannot take on this system. */
    private static final double STIFF_DT = 0.05;

    private static ReactionNetwork decayNetwork(double k, double enthalpyJPerMol, double heatCapacity)
    {
        return new ReactionNetwork(
                List.of(new Species("A", 1.0, heatCapacity),
                        new Species("B", 1.0, heatCapacity)),
                List.of(new ReactionSpec("decay", Map.of("A", 1.0), Map.of("B", 1.0),
                        Map.of("A", 1.0), k, 0.0, enthalpyJPerMol)));
    }

    private static SimState initialState(ReactionNetwork network, double molesA, double temperatureK)
    {
        SimState state = new SimState(network.speciesCount(), 1.0);
        state.setMoles(0, molesA);
        state.setTemperatureK(temperatureK);
        return state;
    }

    private static SimulationInput adiabaticInput(ReactionNetwork network)
    {
        SimulationInput input = new SimulationInput(network.speciesCount());
        input.setAmbientTemperatureK(298.15);
        input.setHeatLossWPerK(0.0);
        return input;
    }

    private static ImplicitEulerSolver solverFor(ReactionNetwork network)
    {
        return new ImplicitEulerSolver(network.speciesCount(), network.reactionCount());
    }

    @Test
    void stiffDecayIsSolvedInOneFullImplicitStep()
    {
        ReactionNetwork network = decayNetwork(FAST_RATE, 0.0, 100.0);
        ImplicitEulerSolver solver = solverFor(network);
        SimState state = initialState(network, 1.0, 298.15);

        solver.step(network, state, adiabaticInput(network), STIFF_DT);

        // BDF1 on A' = -k A is exactly A / (1 + k dt); k dt = 5000 here.
        double expected = 1.0 / (1.0 + FAST_RATE * STIFF_DT);
        assertEquals(expected, state.moles(0), expected * 1e-6,
                "implicit amplification must be 1/(1+k*dt)");
        assertEquals(1.0, state.moles(0) + state.moles(1), 1e-9, "A -> B conserves moles");
        assertEquals(STIFF_DT, solver.lastH(), 1e-12, "full step must be accepted");
        assertEquals(0, solver.dtHalvings(), "stiff step must not need halving");
        assertEquals(0, solver.fallbackSteps(), "implicit solve must not need the RK4 fallback");
        assertTrue(solver.lastNewtonIterations() <= 2,
                "linear stiff decay should converge in at most 2 corrections, got "
                        + solver.lastNewtonIterations());
    }

    @Test
    void twentyStiffLargeStepsStayBoundedFiniteAndMonotone()
    {
        ReactionNetwork network = decayNetwork(FAST_RATE, 0.0, 100.0);
        ImplicitEulerSolver solver = solverFor(network);
        SimState state = initialState(network, 1.0, 298.15);
        SimulationInput input = adiabaticInput(network);

        double previous = 1.0;
        for (int step = 0; step < 20; step++)
        {
            solver.step(network, state, input, STIFF_DT);
            double amount = state.moles(0);
            assertTrue(Double.isFinite(amount) && amount >= 0.0,
                    "step " + step + ": A must stay finite and non-negative, got " + amount);
            assertTrue(amount <= previous + 1e-15,
                    "step " + step + ": A must not increase (" + previous + " -> " + amount + ")");
            previous = amount;
        }

        assertTrue(previous < 1e-6, "stiff decay must fall below 1e-6 of the initial amount");
        assertEquals(0, solver.dtHalvings(), "20 full stiff steps must run without halving");
        assertEquals(0, solver.fallbackSteps(), "no RK4 fallback expected");
    }

    @Test
    void resolvedDecayMatchesAnalyticExponentialWithinOnePercent()
    {
        // Same stiff rate, but a step short enough that BDF1 truncation is resolved:
        // dt = 1e-7 s -> k*dt = 0.01, 20 steps -> t = 2e-6 s (exp(-0.2) is representable).
        double dt = 1e-7;
        ReactionNetwork stiff = decayNetwork(FAST_RATE, 0.0, 100.0);
        ImplicitEulerSolver solver = solverFor(stiff);
        SimState state = initialState(stiff, 1.0, 298.15);
        SimulationInput input = adiabaticInput(stiff);
        for (int step = 0; step < 20; step++) solver.step(stiff, state, input, dt);

        double analytic = Math.exp(-FAST_RATE * dt * 20.0);
        double stiffError = Math.abs(state.moles(0) - analytic) / analytic;
        assertTrue(stiffError < 0.01,
                "stiff BDF1 relative error vs exp(-k t) must be < 1 %, got " + stiffError);

        // Non-stiff reference: k = 1/s, dt = 0.01 s, 100 steps -> t = 1 s.
        ReactionNetwork slow = decayNetwork(1.0, 0.0, 100.0);
        ImplicitEulerSolver slowSolver = solverFor(slow);
        SimState slowState = initialState(slow, 1.0, 298.15);
        SimulationInput slowInput = adiabaticInput(slow);
        for (int step = 0; step < 100; step++) slowSolver.step(slow, slowState, slowInput, 0.01);

        double slowAnalytic = Math.exp(-1.0);
        double slowError = Math.abs(slowState.moles(0) - slowAnalytic) / slowAnalytic;
        assertTrue(slowError < 0.01,
                "non-stiff BDF1 relative error vs exp(-1) must be < 1 %, got " + slowError);
    }

    @Test
    void strongExothermStaysFiniteAndClamped()
    {
        // 1e-4 mol A, dH = -1e6 J/mol, cp = 1 J/(mol K): the adiabatic rise would be
        // ~1e6 K, far above the 1500 K simulation clamp.
        ReactionNetwork network = decayNetwork(FAST_RATE, -1.0e6, 1.0);
        ImplicitEulerSolver solver = solverFor(network);
        SimState state = initialState(network, 1.0e-4, 300.0);

        solver.step(network, state, adiabaticInput(network), STIFF_DT);

        assertTrue(Double.isFinite(state.temperatureK()), "temperature must be finite");
        assertEquals(ChemConstants.MAX_TEMPERATURE_C, state.temperatureK(), 1e-9,
                "exotherm must be clamped at the simulation limit");
        for (int i = 0; i < state.size(); i++)
            assertTrue(Double.isFinite(state.moles(i)) && state.moles(i) >= 0.0,
                    "amount " + i + " must stay finite and non-negative");
        assertEquals(1.0e-4, state.moles(0) + state.moles(1), 1e-12, "moles are conserved");
        assertTrue(state.moles(0) < 1.0e-6, "the fast reaction must consume A");
        assertEquals(0, solver.dtHalvings(), "the implicit solve must handle the exotherm");
        assertEquals(0, solver.fallbackSteps(), "no RK4 fallback for the exotherm");
    }

    @Test
    void rk4NeedsSubSteppingWhereImplicitTakesTheFullStep()
    {
        ReactionNetwork network = decayNetwork(FAST_RATE, 0.0, 100.0);
        SimulationInput input = adiabaticInput(network);

        Rk4Solver rk4 = new Rk4Solver(network.speciesCount(), network.reactionCount());
        SimState explicitState = initialState(network, 1.0, 298.15);
        rk4.step(network, explicitState, input, STIFF_DT);
        assertTrue(rk4.rejectedSteps() + rk4.minStepHits() > 0,
                "explicit RK4 must hit its step limiter on k=1e5 at dt=0.05");
        assertEquals(0.0, explicitState.moles(0), 1e-12,
                "explicit min-step clamping drives the stiff amount to zero");

        ImplicitEulerSolver implicit = solverFor(network);
        SimState implicitState = initialState(network, 1.0, 298.15);
        implicit.step(network, implicitState, input, STIFF_DT);
        assertTrue(implicitState.moles(0) > explicitState.moles(0),
                "implicit must keep tracking the physical decay where RK4 collapses");
        assertEquals(STIFF_DT, implicit.lastH(), 1e-12);
        assertEquals(0, implicit.dtHalvings());
    }

    @Test
    void largeStepsUpToFiftySecondsAreAccepted()
    {
        double[] steps = {0.5, 5.0, 50.0};
        SimulationInput input = null;
        for (double dt : steps)
        {
            ReactionNetwork network = decayNetwork(FAST_RATE, 0.0, 100.0);
            if (input == null) input = adiabaticInput(network);
            ImplicitEulerSolver solver = solverFor(network);
            SimState state = initialState(network, 1.0, 298.15);

            solver.step(network, state, input, dt);

            double expected = 1.0 / (1.0 + FAST_RATE * dt);
            assertEquals(expected, state.moles(0), expected * 1e-6,
                    "dt=" + dt + " must be a single stable BDF1 step");
            assertEquals(0, solver.dtHalvings(), "dt=" + dt + " must not be halved");
            assertEquals(0, solver.fallbackSteps(), "dt=" + dt + " must not fall back to RK4");
            assertEquals(dt, solver.lastH(), 1e-12);
            assertTrue(Double.isFinite(state.moles(0)) && state.moles(0) >= 0.0);
            assertTrue(Double.isFinite(state.temperatureK()));
        }
    }
}
