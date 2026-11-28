package com.chemical.sim;

import java.util.List;
import java.util.Map;

/** Shared fixtures for the pure kernel tests. */
final class SimFixtures
{
    static final double CP = 100.0; // J/(mol K)
    static final double R = RateModel.GAS_CONSTANT;

    private SimFixtures()
    {
    }

    static Species species(String id)
    {
        return new Species(id, 1.0, CP);
    }

    static ReactionSpec firstOrder(String id, double k0, double ea, double dh)
    {
        return new ReactionSpec(id, Map.of("A", 1.0), Map.of("B", 1.0),
                Map.of("A", 1.0), k0, ea, dh);
    }

    static ReactionNetwork network(List<Species> species, List<ReactionSpec> reactions)
    {
        return new ReactionNetwork(species, reactions);
    }

    static BoundaryConditions adiabatic()
    {
        return BoundaryConditions.builder()
                .ambientTemperatureK(298.15)
                .heatLossWPerK(0.0)
                .build();
    }

    static SimulationInput input(ReactionNetwork network)
    {
        return new SimulationInput(network.speciesCount());
    }

    static SimulationInput input(ReactionNetwork network, BoundaryConditions conditions)
    {
        return conditions.toInput(network);
    }

    static ChemSolver solver(ReactionNetwork network, double maxSubStep)
    {
        return new ChemSolver(network, new Rk4Solver(network.speciesCount(),
                network.reactionCount()));
    }

    static double arrheniusPreFactor(double kAt298, double ea)
    {
        return kAt298 * Math.exp(ea / (R * 298.15));
    }
}
