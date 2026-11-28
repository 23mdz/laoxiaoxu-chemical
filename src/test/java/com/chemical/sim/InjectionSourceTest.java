package com.chemical.sim;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dropping-funnel source term: injection adds moles continuously and carries
 * sensible heat when the injected liquid has a different temperature.
 */
class InjectionSourceTest
{
    private ReactionNetwork network()
    {
        return new ReactionNetwork(List.of(SimFixtures.species("A")), List.of());
    }

    @Test
    void injectionAddsMolesAndMass()
    {
        ReactionNetwork network = network();
        ChemSolver solver = SimFixtures.solver(network, 0.02);
        SimState state = solver.newState(1.0);
        SimulationInput input = solver.newInput();
        input.setInjection(0, 0.1, 293.15);

        solver.step(state, input, 1.0);

        assertEquals(0.1, state.moles(0), 1e-6);
        assertEquals(0.1 * network.molarMass(0), state.totalMass(network), 1e-6);
    }

    @Test
    void hotInjectionWarmsTheReactor()
    {
        ReactionNetwork network = network();
        ChemSolver solver = SimFixtures.solver(network, 0.02);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setTemperatureK(300.0);
        SimulationInput input = solver.newInput();
        input.setInjection(0, 0.05, 400.0);

        solver.step(state, input, 1.0);

        assertTrue(state.temperatureK() > 300.0,
                "hot reagent must heat the reactor (" + state.temperatureK() + " K)");
    }

    @Test
    void coldInjectionCoolsTheReactor()
    {
        ReactionNetwork network = network();
        ChemSolver solver = SimFixtures.solver(network, 0.02);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setTemperatureK(400.0);
        SimulationInput input = solver.newInput();
        input.setInjection(0, 0.05, 300.0);

        solver.step(state, input, 1.0);

        assertTrue(state.temperatureK() < 400.0,
                "cold reagent must cool the reactor (" + state.temperatureK() + " K)");
    }
}
