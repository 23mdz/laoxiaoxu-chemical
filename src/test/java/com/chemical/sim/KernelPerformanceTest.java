package com.chemical.sim;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The hot path must be allocation-free and fast: after a warm-up, 10,000 RK4
 * steps of a 4-species / 2-reaction network must allocate almost nothing and
 * stay in the microsecond range per step.
 */
class KernelPerformanceTest
{
    @Test
    void stepIsAllocationFreeAndFast()
    {
        ReactionNetwork network = new ReactionNetwork(
                List.of(SimFixtures.species("A"), SimFixtures.species("B"),
                        SimFixtures.species("C"), SimFixtures.species("D")),
                List.of(
                        new ReactionSpec("r1", Map.of("A", 1.0), Map.of("C", 1.0),
                                Map.of("A", 1.0), 0.05, 20_000.0, -30_000.0),
                        new ReactionSpec("r2", Map.of("B", 1.0, "C", 1.0), Map.of("D", 1.0),
                                Map.of("B", 1.0, "C", 1.0), 0.02, 30_000.0, -10_000.0)));
        ChemSolver solver = SimFixtures.solver(network, 0.05);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setMoles(1, 1.0);
        state.setMoles(2, 0.0);
        state.setMoles(3, 0.0);
        state.setTemperatureK(320.0);
        SimulationInput input = SimFixtures.input(network);
        input.setHeaterPowerW(50);
        input.setHeatLossWPerK(1.5);
        input.setAmbientTemperatureK(298.15);
        input.setCoolantInletTemperatureK(293.15);
        input.setCoolantFlowLPerS(0.01);
        input.setHeatExchangerUAWPerK(20);

        // warm-up (JIT + first-time class init deliberately excluded)
        for (int i = 0; i < 2_000; i++) solver.step(state, input, 0.05);

        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().getId();
        long before = threads.getThreadAllocatedBytes(threadId);
        long start = System.nanoTime();
        for (int i = 0; i < 10_000; i++) solver.step(state, input, 0.05);
        long elapsed = System.nanoTime() - start;
        long allocated = threads.getThreadAllocatedBytes(threadId) - before;

        double microsPerStep = elapsed / 1000.0 / 10_000.0;
        double bytesPerStep = allocated / 10_000.0;
        System.out.println("RK4: " + String.format("%.3f", microsPerStep) + " us/step, "
                + String.format("%.2f", bytesPerStep) + " bytes/step (" + allocated + " bytes total)");
        assertTrue(microsPerStep < 50.0,
                "RK4 step must be fast (" + microsPerStep + " us/step)");
        assertTrue(bytesPerStep < 128.0,
                "hot path must be zero-allocation (" + bytesPerStep + " bytes/step, "
                        + allocated + " bytes total)");
    }
}
