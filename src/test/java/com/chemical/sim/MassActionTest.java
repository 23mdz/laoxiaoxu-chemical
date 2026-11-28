package com.chemical.sim;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Mass-action kinetics with continuous concentrations. */
class MassActionTest
{
    @Test
    void secondOrderConversionConservesMass()
    {
        ReactionNetwork network = new ReactionNetwork(
                List.of(SimFixtures.species("A"), SimFixtures.species("B"),
                        new Species("C", 2.0, SimFixtures.CP)),
                List.of(new ReactionSpec("condensation",
                        Map.of("A", 1.0, "B", 1.0), Map.of("C", 1.0),
                        Map.of("A", 1.0, "B", 1.0), 0.1, 0.0, 0.0)));
        ChemSolver solver = SimFixtures.solver(network, 0.02);

        SimState state = solver.newState(1.0);
        state.setMoles(0, 1.0);
        state.setMoles(1, 1.0);
        solver.step(state, SimFixtures.input(network), 10.0);

        assertEquals(2.0, state.totalMass(network), 1e-9,
                "mass is conserved even though the mole count falls");
        assertEquals(0.5, state.moles(2), 0.02);
        assertEquals(state.moles(0), state.moles(1), 1e-6);
    }

    @Test
    void traceConcentrationsStillReact()
    {
        ReactionNetwork network = new ReactionNetwork(
                List.of(SimFixtures.species("A"), SimFixtures.species("B"),
                        new Species("C", 2.0, SimFixtures.CP)),
                List.of(new ReactionSpec("trace",
                        Map.of("A", 1.0, "B", 1.0), Map.of("C", 1.0),
                        Map.of("A", 1.0, "B", 1.0), 1.0, 0.0, 0.0)));
        ChemSolver solver = SimFixtures.solver(network, 0.01);
        SimState state = solver.newState(1.0);
        state.setMoles(0, 1e-9);
        state.setMoles(1, 1.0);
        solver.step(state, SimFixtures.input(network), 1.0);

        assertTrue(state.moles(2) > 0.0,
                "no 'less than one batch' threshold: any positive concentration reacts");
    }
}
