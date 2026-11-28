package com.chemical.sim;

/** Integrates one time step of the reaction network ODE. */
public interface OdeSolver
{
    void step(ReactionNetwork network, SimState state, SimulationInput input, double dtSeconds);
}
