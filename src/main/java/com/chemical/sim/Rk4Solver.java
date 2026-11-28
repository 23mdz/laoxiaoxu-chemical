package com.chemical.sim;

/**
 * Classical fourth-order Runge-Kutta integrator for Y = [n_0 .. n_k, T]:
 *
 * <pre>
 *   k1 = f(Y)
 *   k2 = f(Y + h/2 k1)
 *   k3 = f(Y + h/2 k2)
 *   k4 = f(Y + h k3)
 *   Y(t+h) = Y + h/6 (k1 + 2k2 + 2k3 + k4)
 * </pre>
 *
 * All stage buffers are preallocated, so a complete step performs zero heap
 * allocations. Every stage clamps amounts at zero, which is the required
 * negative-concentration guard (a positive step can never produce a negative
 * physical amount); a macro step is split into sub-steps bounded by
 * {@code maxSubStepSeconds} for accuracy and stiffness tolerance.
 */
public final class Rk4Solver implements OdeSolver
{
    private final double maxSubStepSeconds;
    private final int maxSubSteps;
    private final Derivatives derivative;
    private final double[] n;
    private final double[] stage;
    private final double[] k1;
    private final double[] k2;
    private final double[] k3;
    private final double[] k4;

    public Rk4Solver(int speciesCount, int reactionCount, double maxSubStepSeconds, int maxSubSteps)
    {
        if (maxSubStepSeconds <= 0) throw new IllegalArgumentException("max sub-step");
        if (maxSubSteps < 1) throw new IllegalArgumentException("max sub-steps");
        this.maxSubStepSeconds = maxSubStepSeconds;
        this.maxSubSteps = maxSubSteps;
        this.derivative = new Derivatives(speciesCount, reactionCount);
        this.n = new double[speciesCount];
        this.stage = new double[speciesCount];
        this.k1 = new double[speciesCount];
        this.k2 = new double[speciesCount];
        this.k3 = new double[speciesCount];
        this.k4 = new double[speciesCount];
    }

    public Derivatives derivative()
    {
        return derivative;
    }

    @Override
    public void step(ReactionNetwork network, SimState state, SimulationInput input, double dtSeconds)
    {
        if (dtSeconds <= 0) return;
        int species = network.speciesCount();
        if (species != n.length)
            throw new IllegalArgumentException("solver was built for " + n.length + " species, network has " + species);

        int subSteps = (int) Math.ceil(dtSeconds / maxSubStepSeconds);
        subSteps = Math.max(1, Math.min(maxSubSteps, subSteps));
        double h = dtSeconds / subSteps;

        double[] moles = state.molesArray();
        System.arraycopy(moles, 0, n, 0, species);
        double temperature = state.temperatureK();
        double volume = state.volumeL();

        for (int step = 0; step < subSteps; step++)
        {
            double k1T = derivative.evaluate(network, n, temperature, volume, input, k1);

            for (int i = 0; i < species; i++)
                stage[i] = Math.max(0.0, n[i] + 0.5 * h * k1[i]);
            double k2T = derivative.evaluate(network, stage, temperature + 0.5 * h * k1T, volume, input, k2);

            for (int i = 0; i < species; i++)
                stage[i] = Math.max(0.0, n[i] + 0.5 * h * k2[i]);
            double k3T = derivative.evaluate(network, stage, temperature + 0.5 * h * k2T, volume, input, k3);

            for (int i = 0; i < species; i++)
                stage[i] = Math.max(0.0, n[i] + h * k3[i]);
            double k4T = derivative.evaluate(network, stage, temperature + h * k3T, volume, input, k4);

            for (int i = 0; i < species; i++)
            {
                double next = n[i] + h / 6.0 * (k1[i] + 2 * k2[i] + 2 * k3[i] + k4[i]);
                n[i] = next > 0 ? next : 0.0;
            }
            temperature = Math.max(0.0, temperature + h / 6.0 * (k1T + 2 * k2T + 2 * k3T + k4T));
        }

        System.arraycopy(n, 0, moles, 0, species);
        state.setTemperatureK(temperature);
        state.setVolumeL(volume);
    }
}
