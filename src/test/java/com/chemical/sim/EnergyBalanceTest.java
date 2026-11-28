package com.chemical.sim;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Energy balance: enthalpy, heater power, ambient loss and coolant flow. */
class EnergyBalanceTest
{
    @Test
    void adiabaticExothermRaisesTemperatureByEnthalpyOverCapacity()
    {
        ReactionNetwork network = SimFixtures.network(
                List.of(SimFixtures.species("A"), SimFixtures.species("B")),
                List.of(SimFixtures.firstOrder("exotherm", 1.0, 0.0, -50_000.0)));
        ChemSolver solver = SimFixtures.solver(network, 0.01);

        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        solver.step(state, SimFixtures.input(network, SimFixtures.adiabatic()), 20.0);

        assertEquals(1.0, state.moles(0) + state.moles(1), 1e-9);
        assertEquals(0.0, state.moles(0), 1e-4);
        double capacity = state.heatCapacity(network);
        double expectedRise = 50_000.0 / capacity;
        assertEquals(298.15 + expectedRise, state.temperatureK(), expectedRise * 0.02);
    }

    @Test
    void heaterPowerIntegratesIntoTemperature()
    {
        ReactionNetwork network = SimFixtures.network(
                List.of(SimFixtures.species("A")), List.of());
        ChemSolver solver = SimFixtures.solver(network, 0.05);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setTemperatureK(298.15);

        BoundaryConditions heater = BoundaryConditions.builder()
                .heaterPowerW(100.0).heatLossWPerK(0.0).build();
        solver.step(state, SimFixtures.input(network, heater), 10.0);

        double expected = 298.15 + 100.0 * 10.0 / state.heatCapacity(network);
        assertEquals(expected, state.temperatureK(), 0.5);
    }

    @Test
    void coolantFlowRemovesHeat()
    {
        ReactionNetwork network = SimFixtures.network(
                List.of(SimFixtures.species("A")), List.of());
        ChemSolver solver = SimFixtures.solver(network, 0.05);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setTemperatureK(400.0);

        BoundaryConditions cooling = BoundaryConditions.builder()
                .ambientTemperatureK(298.15).heatLossWPerK(0.0)
                .coolantInletTemperatureK(293.15).coolantFlowLPerS(0.01)
                .heatExchangerMaxW(100.0).build();
        solver.step(state, SimFixtures.input(network, cooling), 1.0);

        assertTrue(state.temperatureK() < 400.0);
    }
}
