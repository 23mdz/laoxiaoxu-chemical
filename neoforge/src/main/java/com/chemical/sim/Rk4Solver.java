package com.chemical.sim;

/**
 * Adaptive fourth-order Runge-Kutta integrator.
 *
 * <p>Each macro step is split into sub-steps. A sub-step is accepted only when
 * every amount changes by at most 50 % (or an absolute 1e-12 mol) and the
 * temperature by at most 50 K; otherwise the step is rejected, {@code h} is
 * halved and the same state is retried. Non-finite derivatives (NaN / Inf) are
 * rejected by the same path. If {@link #MIN_H} is reached the candidate is
 * accepted, but it is first scaled down as a whole (amounts and temperature)
 * so no species crosses zero: scaling a stoichiometrically derived step keeps
 * the mass balance exact, unlike clamping negative moles, which would create
 * mass. All buffers are preallocated, including the retry path: no
 * {@code double[]} is created while stepping.</p>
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
                    // minimum step reached while the candidate was still invalid:
                    // never accept NaN/Infinity (it used to write Inf moles and a
                    // NaN temperature into the container). Freeze the state instead.
                    minStepHits++;
                    if (!finite(delta) || !Double.isFinite(candidateTemperatureRate()))
                    {
                        java.util.Arrays.fill(delta, 0.0);
                        candidateTemperatureRate = 0.0;
                    }
                    accepted = true;
                }
            }

            // --- stoichiometric safety net ---------------------------------
            // `delta` is built from derivatives that are each a stoichiometric
            // combination (plus injections / decay), so it conserves mass. A
            // stiff candidate accepted at MIN_H can still overshoot below zero
            // because the 50 % guard above is an accuracy control, not a
            // conservation one. Clamping the negative moles afterwards would
            // bring mass into existence (a reaction consuming 2 mol of A while
            // only 1 mol is available used to leave the product behind). Here
            // the whole step - amounts and temperature together - is scaled by
            // the largest factor that keeps every species non-negative; scaling
            // a mass-conserving step keeps it mass-conserving.
            double scale = 1.0;
            for (int i = 0; i < n.length; i++)
            {
                double d = delta[i];
                if (d < 0)
                {
                    double room = n[i] / -d;
                    if (room < scale) scale = room;
                }
            }
            if (!(scale >= 1.0))
            {
                double theta = scale > 0.0 ? scale : 0.0; // also catches NaN
                for (int i = 0; i < n.length; i++) delta[i] *= theta;
                candidateTemperatureRate *= theta;
            }

            for (int i = 0; i < n.length; i++)
            {
                double next = n[i] + delta[i];
                n[i] = next > 0 ? next : 0.0;
            }
            temperature = com.chemical.ChemConstants.clampTemperature(temperature + candidateTemperatureRate());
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
