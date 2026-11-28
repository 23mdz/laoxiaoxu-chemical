package com.chemical.sim;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** External boundary conditions: injection rate and coolant flow. */
class BoundaryConditionsTest
{
    @Test
    void injectionAddsMatterContinuously()
    {
        ReactionNetwork network = SimFixtures.network(
                List.of(SimFixtures.species("A")), List.of());
        ChemSolver solver = SimFixtures.solver(network, 0.05);
        SimState state = solver.newState(1.0);

        BoundaryConditions dosing = BoundaryConditions.builder()
                .inject("A", 0.01).build();
        solver.step(state, SimFixtures.input(network, dosing), 10.0);

        assertEquals(0.1, state.moles(0), 1e-3);
    }

    @Test
    void zeroCoolantFlowMeansNoCooling()
    {
        ReactionNetwork network = SimFixtures.network(
                List.of(SimFixtures.species("A")), List.of());
        ChemSolver solver = SimFixtures.solver(network, 0.05);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setTemperatureK(400.0);

        BoundaryConditions noFlow = BoundaryConditions.builder()
                .ambientTemperatureK(298.15).heatLossWPerK(0.0)
                .coolantInletTemperatureK(293.15).coolantFlowLPerS(0.0)
                .heatExchangerMaxW(100.0).build();
        solver.step(state, SimFixtures.input(network, noFlow), 1.0);

        assertEquals(400.0, state.temperatureK(), 1e-9);
    }

    @Test
    void fasterCoolantFlowRemovesMoreHeat()
    {
        ReactionNetwork network = SimFixtures.network(
                List.of(SimFixtures.species("A")), List.of());
        SimState slow = SimFixtures.solver(network, 0.05).newState(1.0);
        SimState fast = SimFixtures.solver(network, 0.05).newState(1.0);
        for (SimState s : List.of(slow, fast))
        {
            s.setMoles(0, 1.0);
            s.setTemperatureK(400.0);
        }
        BoundaryConditions base = BoundaryConditions.builder()
                .ambientTemperatureK(298.15).heatLossWPerK(0.0)
                .coolantInletTemperatureK(293.15).heatExchangerMaxW(10_000.0).build();
        SimFixtures.solver(network, 0.05).step(slow, SimFixtures.input(network,
                withFlow(base, 0.01)), 1.0);
        SimFixtures.solver(network, 0.05).step(fast, SimFixtures.input(network,
                withFlow(base, 0.05)), 1.0);

        assertTrue(fast.temperatureK() < slow.temperatureK());
    }

    private static BoundaryConditions withFlow(BoundaryConditions base, double flow)
    {
        return new BoundaryConditions(base.heaterPowerW(), base.ambientTemperatureK(),
                base.heatLossWPerK(), base.coolantInletTemperatureK(), flow,
                base.coolantDensityKgPerL(), base.coolantHeatCapacityJPerKgK(),
                base.heatExchangerMaxW(), Map.of());
    }
}
