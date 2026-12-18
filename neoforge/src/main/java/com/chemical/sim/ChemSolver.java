package com.chemical.sim;

/**
 * Facade of the pure simulation kernel. It owns no game state: the caller
 * builds a {@link ReactionNetwork}, a {@link SimState} and a
 * {@link SimulationInput}, then calls {@link #step} repeatedly.
 */
public final class ChemSolver
{
    private final ReactionNetwork network;
    private final OdeSolver solver;

    public ChemSolver(ReactionNetwork network, OdeSolver solver)
    {
        if (network == null || solver == null) throw new IllegalArgumentException("network/solver");
        this.network = network;
        this.solver = solver;
    }

    /** RK4, 20 ms internal sub-steps, at most 1000 sub-steps per call. */
    public static ChemSolver defaultFor(ReactionNetwork network)
    {
        return new ChemSolver(network, new Rk4Solver(network.speciesCount(), network.reactionCount()));
    }

    public ReactionNetwork network()
    {
        return network;
    }

    public OdeSolver solver()
    {
        return solver;
    }

    public SimState newState(double volumeL)
    {
        return new SimState(network.speciesCount(), volumeL);
    }

    public SimulationInput newInput()
    {
        return new SimulationInput(network.speciesCount());
    }

    /** Advances the state in place by {@code dtSeconds}. */
    public void step(SimState state, SimulationInput input, double dtSeconds)
    {
        solver.step(network, state, input, dtSeconds);
    }

    public double totalMass(SimState state)
    {
        return state.totalMass(network);
    }

    /** Rates from the last derivative evaluation (mol/(L s)); no allocation. */
    public double[] lastRates()
    {
        if (solver instanceof Rk4Solver rk4) return rk4.derivative().rates();
        return new double[network.reactionCount()];
    }

    public double lastReactionPowerW()
    {
        if (solver instanceof Rk4Solver rk4) return rk4.derivative().reactionPowerW();
        return 0.0;
    }
}
