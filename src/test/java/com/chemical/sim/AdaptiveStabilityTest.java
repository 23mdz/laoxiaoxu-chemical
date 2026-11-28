package com.chemical.sim;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Adaptive sub-stepping: violent injection / exotherm must never produce NaN or
 * negative amounts, and the rejection path must not allocate.
 */
class AdaptiveStabilityTest
{
    private ReactionNetwork violentNetwork()
    {
        // extremely fast exothermic second-order step with a tiny heat capacity
        return new ReactionNetwork(
                List.of(new Species("A", 1.0, 1.0), new Species("B", 1.0, 1.0),
                        new Species("C", 2.0, 1.0)),
                List.of(new ReactionSpec("burst", Map.of("A", 1.0, "B", 1.0), Map.of("C", 1.0),
                        Map.of("A", 1.0, "B", 1.0), 1e6, 0.0, -500_000.0)));
    }

    @Test
    void violentExothermStaysFiniteAndNonNegative()
    {
        ReactionNetwork network = violentNetwork();
        Rk4Solver solver = new Rk4Solver(network.speciesCount(), network.reactionCount());
        SimState state = new SimState(network.speciesCount(), 0.001);
        state.setMoles(0, 1.0);
        state.setMoles(1, 1.0);
        state.setTemperatureK(400.0);
        SimulationInput input = new SimulationInput(network.speciesCount());
        input.setAmbientTemperatureK(298.15);

        for (int i = 0; i < 20; i++) solver.step(network, state, input, 0.5);

        for (int i = 0; i < state.size(); i++)
        {
            assertTrue(Double.isFinite(state.moles(i)) && state.moles(i) >= 0.0,
                    "amount " + i + " must stay finite and non-negative: " + state.moles(i));
        }
        assertTrue(Double.isFinite(state.temperatureK()) && state.temperatureK() >= 0.0,
                "temperature must stay finite");
        assertTrue(solver.rejectedSteps() > 0 || solver.minStepHits() > 0,
                "the adaptive guard must have engaged");
    }

    @Test
    void violentInjectionStaysFinite()
    {
        ReactionNetwork network = new ReactionNetwork(
                List.of(SimFixtures.species("A")), List.of());
        Rk4Solver solver = new Rk4Solver(network.speciesCount(), network.reactionCount());
        SimState state = new SimState(1, 0.0001);
        SimulationInput input = new SimulationInput(1);
        input.setInjection(0, 1000.0, 1000.0); // 1000 mol/s into 0.1 mL

        solver.step(network, state, input, 0.5);

        assertTrue(Double.isFinite(state.moles(0)) && state.moles(0) >= 0.0);
        assertTrue(Double.isFinite(state.temperatureK()));
        assertTrue(solver.rejectedSteps() > 0 || solver.minStepHits() > 0);
    }

    @Test
    void rejectionPathDoesNotAllocate()
    {
        ReactionNetwork network = violentNetwork();
        Rk4Solver solver = new Rk4Solver(network.speciesCount(), network.reactionCount());
        SimState state = new SimState(network.speciesCount(), 0.001);
        state.setMoles(0, 1.0);
        state.setMoles(1, 1.0);
        state.setTemperatureK(400.0);
        SimulationInput input = new SimulationInput(network.speciesCount());

        for (int i = 0; i < 200; i++) solver.step(network, state, input, 0.5); // warm-up

        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().getId();
        long before = threads.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 2_000; i++) solver.step(network, state, input, 0.5);
        long allocated = threads.getThreadAllocatedBytes(threadId) - before;

        assertEquals(0, allocated, "adaptive retries must not allocate (got " + allocated + " bytes)");
    }
}
