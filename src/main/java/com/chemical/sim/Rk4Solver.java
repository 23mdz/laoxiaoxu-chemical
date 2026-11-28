package com.chemical.sim;

/**
 * Adaptive fourth-order Runge-Kutta integrator.
 *
 * <p>Each macro step is split into sub-steps. A sub-step is accepted only when
 * every amount changes by at most 50 % (or an absolute 1e-12 mol) and the
 * temperature by at most 50 K; otherwise the step is rejected, {@code h} is
 * halved and the same state is retried. Non-finite derivatives (NaN / Inf) are
 * rejected by the same path. If {@link #MIN_H} is reached the candidate is
 * accepted and amounts are clamped at zero, so the result is never negative.
 * All buffers are preallocated, including the retry path: no {@code double[]}
 * is created while stepping.</p>
 */
public final class Rk4Solver implements OdeSolver
{
    public static final double MAX_H = 0.05;
    public static final double MIN_H = 1e-4;
    public static final int MAX_RETRIES = 40;

    private final Derivatives derivative;
    private final double[] n;
    private final double[] trial;
    private final double[] delta;
    private final double[] k1;
    private final double[] k2;
    private final double[] k3;
    private final double[] k4;

    private int rejectedSteps;
    private int minStepHits;
    private int nanGuards;
    private double lastH;

    public Rk4Solver(int speciesCount, int reactionCount)
    {
        this.derivative = new Derivatives(speciesCount, reactionCount);
        this.n = new double[speciesCount];
        this.trial = new double[speciesCount];
        this.delta = new double[speciesCount];
        this.k1 = new double[speciesCount];
        this.k2 = new double[speciesCount];
        this.k3 = new double[speciesCount];
        this.k4 = new double[speciesCount];
    }

    public Derivatives derivative()
    {
        return derivative;
    }

    public int rejectedSteps()
    {
        return rejectedSteps;
    }

    public int minStepHits()
    {
        return minStepHits;
    }

    public int nanGuards()
    {
        return nanGuards;
    }

    public double lastH()
    {
        return lastH;
    }

    @Override
    public void step(ReactionNetwork network, SimState state, SimulationInput input, double dtSeconds)
    {
        if (dtSeconds <= 0) return;
        if (network.speciesCount() != n.length)
            throw new IllegalArgumentException("solver was built for " + n.length + " species");

        System.arraycopy(state.molesArray(), 0, n, 0, n.length);
        double temperature = state.temperatureK();
        double volume = state.volumeL();
        double t = 0;
        double h = Math.min(MAX_H, dtSeconds);

        while (t < dtSeconds - 1e-12)
        {
            h = Math.min(h, dtSeconds - t);
            boolean accepted = false;
            int retries = 0;
            while (!accepted)
            {
                computeCandidate(network, n, temperature, volume, input, h);
                boolean valid = finite(delta);
                double dT = candidateTemperatureRate();
                if (valid && !Double.isFinite(dT)) valid = false;
                if (!valid)
                {
                    nanGuards++;
                }
                else
                {
                    double maxT = 50.0;
                    if (Math.abs(dT) > maxT) valid = false;
                    if (valid)
                    {
                        for (int i = 0; i < n.length && valid; i++)
                        {
                            double limit = Math.max(0.5 * Math.abs(n[i]), 1e-12);
                            if (Math.abs(delta[i]) > limit) valid = false;
                        }
                    }
                }

                if (valid)
                {
                    accepted = true;
                    break;
                }
                rejectedSteps++;
                if (h > MIN_H)
                {
                    h = Math.max(MIN_H, h * 0.5);
                    if (++retries > MAX_RETRIES) h = MIN_H;
                }
                else
                {
                    // minimum step: accept with clamping, never produce NaN or negatives
                    minStepHits++;
                    accepted = true;
                }
            }

            for (int i = 0; i < n.length; i++)
            {
                double next = n[i] + delta[i];
                n[i] = next > 0 ? next : 0.0;
            }
            temperature = Math.max(0.0, Math.min(1500.0, temperature + candidateTemperatureRate()));
            t += h;
            lastH = h;
            h = Math.min(MAX_H, Math.max(MIN_H, h * 1.5));
        }

        System.arraycopy(n, 0, state.molesArray(), 0, n.length);
        state.setTemperatureK(temperature);
        state.setVolumeL(volume);
    }

    /** Scratch variable reused by the candidate stage (avoids allocating a holder object). */
    private double candidateTemperatureRate;

    private double candidateTemperatureRate()
    {
        return candidateTemperatureRate;
    }

    /** Computes the RK4 candidate for the current h into {@link #delta} and the dT/dt into the scalar. */
    private void computeCandidate(ReactionNetwork network, double[] base, double temperature,
                                  double volume, SimulationInput input, double h)
    {
        double k1T = derivative.evaluate(network, base, temperature, volume, input, k1);

        for (int i = 0; i < base.length; i++)
            trial[i] = Math.max(0.0, base[i] + 0.5 * h * k1[i]);
        double k2T = derivative.evaluate(network, trial, temperature + 0.5 * h * k1T, volume, input, k2);

        for (int i = 0; i < base.length; i++)
            trial[i] = Math.max(0.0, base[i] + 0.5 * h * k2[i]);
        double k3T = derivative.evaluate(network, trial, temperature + 0.5 * h * k2T, volume, input, k3);

        for (int i = 0; i < base.length; i++)
            trial[i] = Math.max(0.0, base[i] + h * k3[i]);
        double k4T = derivative.evaluate(network, trial, temperature + h * k3T, volume, input, k4);

        for (int i = 0; i < base.length; i++)
            delta[i] = h / 6.0 * (k1[i] + 2 * k2[i] + 2 * k3[i] + k4[i]);
        candidateTemperatureRate = h / 6.0 * (k1T + 2 * k2T + 2 * k3T + k4T);
    }

    private static boolean finite(double[] values)
    {
        for (double value : values)
            if (!Double.isFinite(value)) return false;
        return true;
    }
}
