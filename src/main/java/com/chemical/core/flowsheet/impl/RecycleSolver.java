package com.chemical.core.flowsheet.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;

import java.util.Arrays;
import java.util.Objects;

/**
 * Standalone Wegstein fixed-point accelerator for one recycle vector:
 * {@code x = g(x)}. Used by {@link SequentialSolver} for a single recycle loop
 * and directly testable with any closure.
 *
 * <p>The first iteration uses damped direct substitution; later iterations use
 * Wegstein's secant extrapolation with the classic
 * {@code q = s/(s-1), x' = q*x + (1-q)*f} formula. Per-component secants that
 * are not finite, too short, or produce an out-of-range {@code q} fall back to
 * damped substitution. The function may change the vector dimension; new
 * components are treated as previously zero and the secant history restarts.</p>
 *
 * <p>Device failures are propagated as {@link DeviceException} so the calling
 * solver can convert them into a {@code DEVICE_FAILED} report; the solver never
 * throws out of the public API.</p>
 */
public final class RecycleSolver
{
    public static final int DEFAULT_MAX_ITERATIONS = 100;
    public static final double DEFAULT_TOLERANCE = 1.0e-10;
    public static final double DEFAULT_DAMPING = 0.5;
    public static final double DEFAULT_MIN_Q = -5.0;
    public static final double DEFAULT_MAX_Q = 0.99;

    private int maxIterations = DEFAULT_MAX_ITERATIONS;
    private double tolerance = DEFAULT_TOLERANCE;
    private double damping = DEFAULT_DAMPING;
    private double minQ = DEFAULT_MIN_Q;
    private double maxQ = DEFAULT_MAX_Q;

    public RecycleSolver()
    {
    }

    public RecycleSolver(int maxIterations, double tolerance, double damping)
    {
        maxIterations(maxIterations);
        tolerance(tolerance);
        damping(damping);
    }

    public RecycleSolver maxIterations(int maxIterations)
    {
        if (maxIterations <= 0) throw new IllegalArgumentException("maxIterations must be > 0");
        this.maxIterations = maxIterations;
        return this;
    }

    public RecycleSolver tolerance(double tolerance)
    {
        if (!(tolerance > 0.0) || !Double.isFinite(tolerance))
            throw new IllegalArgumentException("tolerance must be finite and > 0");
        this.tolerance = tolerance;
        return this;
    }

    public RecycleSolver damping(double damping)
    {
        if (!(damping > 0.0 && damping <= 1.0))
            throw new IllegalArgumentException("damping must be within (0, 1]");
        this.damping = damping;
        return this;
    }

    public RecycleSolver wegsteinBounds(double minQ, double maxQ)
    {
        if (!Double.isFinite(minQ) || !Double.isFinite(maxQ))
            throw new IllegalArgumentException("Wegstein bounds must be finite");
        if (!(minQ < maxQ) || maxQ >= 1.0)
            throw new IllegalArgumentException("Wegstein bounds must satisfy minQ < maxQ < 1");
        this.minQ = minQ;
        this.maxQ = maxQ;
        return this;
    }

    public int maxIterations()
    {
        return maxIterations;
    }

    public double tolerance()
    {
        return tolerance;
    }

    public double damping()
    {
        return damping;
    }

    /** One evaluation of the recycle function: returns {@code g(guess)}. */
    @FunctionalInterface
    public interface RecycleFunction
    {
        double[] evaluate(double[] guess) throws DeviceException;
    }

    /** Result of one Wegstein attempt; failures are values, not exceptions. */
    public record RecycleResult(boolean converged, int iterations, double residual, double[] values)
    {
        public RecycleResult
        {
            if (iterations < 0) throw new IllegalArgumentException("iterations");
            if (!Double.isFinite(residual))
                throw new IllegalArgumentException("residual must be finite");
            values = values == null ? new double[0] : values.clone();
        }

        @Override
        public double[] values()
        {
            return values.clone();
        }
    }

    /**
     * Solves {@code x = g(x)} from {@code initialGuess}.
     *
     * @throws DeviceException when the wrapped function reports a device fault
     */
    public RecycleResult solve(RecycleFunction function, double[] initialGuess) throws DeviceException
    {
        Objects.requireNonNull(function, "recycle function");
        Objects.requireNonNull(initialGuess, "initial guess");
        double[] x = initialGuess.clone();
        for (int i = 0; i < x.length; i++)
        {
            if (!Double.isFinite(x[i]))
                throw new IllegalArgumentException("initial guess[" + i + "] must be finite");
        }

        double[] previousX = null;
        double[] previousF = null;
        int iterations = 0;
        double residual = Double.POSITIVE_INFINITY;

        while (iterations < maxIterations)
        {
            double[] f = function.evaluate(x.clone());
            if (f == null) throw new IllegalStateException("recycle function returned null");
            iterations++;
            for (int i = 0; i < f.length; i++)
            {
                if (!Double.isFinite(f[i]))
                    throw new IllegalStateException("recycle function returned a non-finite value at " + i);
            }

            if (f.length != x.length)
            {
                // New variables had a previous guess of zero; restart the secant history.
                x = Arrays.copyOf(x, f.length);
                previousX = null;
                previousF = null;
            }

            residual = residualNorm(f, x);
            if (residual <= tolerance)
            {
                return new RecycleResult(true, iterations, residual, f);
            }

            double[] next = new double[f.length];
            for (int j = 0; j < f.length; j++)
            {
                next[j] = nextValue(x, f, previousX, previousF, j);
            }
            previousX = x;
            previousF = f;
            x = next;
        }
        return new RecycleResult(false, iterations, residual, x);
    }

    private double nextValue(double[] x, double[] f, double[] previousX, double[] previousF, int j)
    {
        if (previousX != null && previousF != null)
        {
            double step = x[j] - previousX[j];
            double scale = Math.max(1.0, Math.abs(x[j]));
            if (Math.abs(step) > 1.0e-14 * scale)
            {
                double s = (f[j] - previousF[j]) / step;
                if (Double.isFinite(s))
                {
                    double q = s / (s - 1.0);
                    if (Double.isFinite(q))
                    {
                        q = Math.max(minQ, Math.min(maxQ, q));
                        double candidate = q * x[j] + (1.0 - q) * f[j];
                        if (Double.isFinite(candidate)) return candidate;
                    }
                }
            }
        }
        double candidate = x[j] + damping * (f[j] - x[j]);
        return Double.isFinite(candidate) ? candidate : f[j];
    }

    private double residualNorm(double[] f, double[] x)
    {
        double largestDifference = 0.0;
        double largestValue = 1.0;
        for (int i = 0; i < f.length; i++)
        {
            largestDifference = Math.max(largestDifference, Math.abs(f[i] - x[i]));
            largestValue = Math.max(largestValue, Math.abs(f[i]));
        }
        return largestDifference / largestValue;
    }
}
