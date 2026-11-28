package com.chemical.sim;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** RK4 accuracy against the analytic exponential decay. */
class Rk4AccuracyTest
{
    @Test
    void firstOrderDecayMatchesExponential()
    {
        ReactionNetwork network = SimFixtures.network(
                List.of(SimFixtures.species("A"), SimFixtures.species("B")),
                List.of(SimFixtures.firstOrder("decay", 1.0, 0.0, 0.0)));
        ChemSolver solver = SimFixtures.solver(network, 0.02);

        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        solver.step(state, SimFixtures.input(network), 1.0);

        assertEquals(Math.exp(-1.0), state.moles(0), 1e-5);
        assertEquals(1.0, state.moles(0) + state.moles(1), 1e-9);
    }

    @Test
    void smallerSubStepsAreMoreAccurate()
    {
        ReactionNetwork network = SimFixtures.network(
                List.of(SimFixtures.species("A"), SimFixtures.species("B")),
                List.of(SimFixtures.firstOrder("decay", 5.0, 0.0, 0.0)));

        SimState coarse = SimFixtures.solver(network, 0.1).newState(1.0);
        coarse.setMoles(0, 1.0);
        SimFixtures.solver(network, 0.1).step(coarse, SimFixtures.input(network), 1.0);

        SimState fine = SimFixtures.solver(network, 0.01).newState(1.0);
        fine.setMoles(0, 1.0);
        SimFixtures.solver(network, 0.01).step(fine, SimFixtures.input(network), 1.0);

        double analytic = Math.exp(-5.0);
        assertTrue(Math.abs(fine.moles(0) - analytic) <= Math.abs(coarse.moles(0) - analytic) + 1e-12);
        assertEquals(analytic, fine.moles(0), 1e-4);
    }

    @Test
    void negativeAmountsAreClamped()
    {
        // very fast decay would drive the explicit update negative without a guard
        ReactionNetwork network = SimFixtures.network(
                List.of(SimFixtures.species("A"), SimFixtures.species("B")),
                List.of(SimFixtures.firstOrder("fast", 1e6, 0.0, 0.0)));
        SimState state = SimFixtures.solver(network, 0.5).newState(1.0);
        state.setMoles(0, 1.0);
        SimFixtures.solver(network, 0.5).step(state, SimFixtures.input(network), 0.5);
        assertTrue(state.moles(0) >= 0.0 && state.moles(1) >= 0.0,
                "concentrations must never go negative");
    }
}
