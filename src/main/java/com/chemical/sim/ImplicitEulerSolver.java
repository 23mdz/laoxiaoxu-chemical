package com.chemical.sim;

import com.chemical.ChemConstants;

/**
 * Backward Euler (BDF1) integrator with a dense Newton corrector.
 *
 * <p>The unknown vector is {@code x = [n_0 .. n_s-1, T]} (mol, K). One macro
 * step solves the implicit equation</p>
 *
 * <pre>
 *   F(x) = x - x_n - dt * f(x) = 0
 *   x_{n+1} = x_n + dt * f(x_{n+1})
 * </pre>
 *
 * <p>with a Newton iteration: a forward-difference numerical Jacobian
 * (step {@code max(1e-9, 1e-6 * |x_j|)}), a Gaussian elimination with partial
 * pivoting, and a simple halving line search. Negative amounts are never
 * accepted by the line search; non-finite iterates or a singular Jacobian
 * halve the current step (up to {@link #MAX_HALVINGS} times). If the step
 * cannot be made to work, a cached {@link Rk4Solver} advances that small step
 * instead, so the container state stays finite. All work buffers are allocated
 * in the constructor: stepping does not allocate {@code double[]} buffers.</p>
 *
 * <p>BDF1 is unconditionally stable for the stiff decay/heat-release terms
 * that force the explicit RK4 solver onto its {@link Rk4Solver#MIN_H}, so it
 * accepts the full {@code dt} where RK4 sub-steps. The default solver is not
 * changed; a future selector can opt in through
 * {@link #fromSystemProperty(ReactionNetwork)} using
 * {@code -Dchemical.solver=implicit}.</p>
 */
public final class ImplicitEulerSolver implements OdeSolver
{
    /** Newton corrections attempted per macro step (design range 2-6). */
    public static final int MAX_NEWTON_ITERATIONS = 6;
    /** Times the current step may be halved before the RK4 fallback takes it. */
    public static final int MAX_HALVINGS = 8;
    /** Relative residual tolerance of the Newton corrector. */
    public static final double NEWTON_TOLERANCE = 1e-8;
    /** Steps shorter than this are handed to the RK4 fallback. */
    public static final double MIN_STEP_SECONDS = 1e-9;
    /** System property a future solver selector may use. */
    public static final String SOLVER_PROPERTY = "chemical.solver";

    private static final double FD_RELATIVE_STEP = 1e-6;
    private static final double FD_ABSOLUTE_STEP = 1e-9;
    private static final double PIVOT_EPSILON = 1e-14;
    private static final int MAX_LINE_SEARCH_HALVINGS = 6;
    private static final int MAX_LOOP_ITERATIONS = 100_000;
    private static final double AMOUNT_FLOOR = 1e-12;

    private final int speciesCount;
    private final int reactionCount;
    private final int dimension;
    private final Derivatives derivative;
    private final Rk4Solver rk4Fallback;

    /** Base state of the current macro step: [moles..., temperatureK]. */
    private final double[] xOld;
    /** Current Newton iterate / accepted state. */
    private final double[] x;
    /** Trial iterate of the line search. */
    private final double[] xTry;
    /** Residual F(x) of the current iterate. */
    private final double[] residual;
    /** Residual F(x_try) of the line-search candidate. */
    private final double[] residualTry;
    /** Newton direction (overwritten by J * delta = -F). */
    private final double[] delta;
    /** d n_i / dt at the current iterate. */
    private final double[] fMoles;
    /** d n_i / dt at the line-search candidate. */
    private final double[] fMolesTry;
    /** d n_i / dt at the finite-difference perturbed iterate. */
    private final double[] fMolesPerturbed;
    /** Scratch amounts handed to {@link Derivatives}; always length species. */
    private final double[] scratchMoles;
    /** Snapshot taken before the RK4 fallback to detect a step that cannot advance. */
    private final double[] fallbackSnapshot;
    /** Dense row-major Jacobian, dimension * dimension. */
    private final double[] jacobian;

    private double lastH;
    private double lastResidual;
    private int lastNewtonIterations;
    private int totalNewtonIterations;
    private int dtHalvings;
    private int fallbackSteps;
    private int nonConvergedSteps;
    private int linearSolveFailures;

    public ImplicitEulerSolver(int speciesCount, int reactionCount)
    {
        if (speciesCount < 1) throw new IllegalArgumentException("species count");
        if (reactionCount < 0) throw new IllegalArgumentException("reaction count");
        this.speciesCount = speciesCount;
        this.reactionCount = reactionCount;
        this.dimension = speciesCount + 1;
        this.derivative = new Derivatives(speciesCount, reactionCount);
        this.rk4Fallback = new Rk4Solver(speciesCount, reactionCount);

        this.xOld = new double[dimension];
        this.x = new double[dimension];
        this.xTry = new double[dimension];
        this.residual = new double[dimension];
        this.residualTry = new double[dimension];
        this.delta = new double[dimension];
        this.fMoles = new double[speciesCount];
        this.fMolesTry = new double[speciesCount];
        this.fMolesPerturbed = new double[speciesCount];
        this.scratchMoles = new double[speciesCount];
        this.fallbackSnapshot = new double[dimension];
        this.jacobian = new double[dimension * dimension];
    }

    /** Solver sized for an existing network. */
    public static ImplicitEulerSolver forNetwork(ReactionNetwork network)
    {
        return new ImplicitEulerSolver(network.speciesCount(), network.reactionCount());
    }

    /**
     * Future opt-in selector: returns an implicit solver when the JVM is
     * started with {@code -Dchemical.solver=implicit} (or {@code bdf1}),
     * otherwise the existing RK4 default. Nothing in the mod calls this yet.
     */
    public static OdeSolver fromSystemProperty(ReactionNetwork network)
    {
        String mode = System.getProperty(SOLVER_PROPERTY, "rk4");
        if ("implicit".equalsIgnoreCase(mode) || "bdf1".equalsIgnoreCase(mode))
            return new ImplicitEulerSolver(network.speciesCount(), network.reactionCount());
        return new Rk4Solver(network.speciesCount(), network.reactionCount());
    }

    @Override
    public void step(ReactionNetwork network, SimState state, SimulationInput input, double dtSeconds)
    {
        if (dtSeconds <= 0) return;
        if (network.speciesCount() != speciesCount || network.reactionCount() != reactionCount)
            throw new IllegalArgumentException("solver was built for " + speciesCount + " species / "
                    + reactionCount + " reactions");
        if (state.size() != speciesCount)
            throw new IllegalArgumentException("state has " + state.size() + " species");

        double volume = state.volumeL();
        double remaining = dtSeconds;
        double step = dtSeconds;
        int failures = 0;
        int guard = 0;

        while (remaining > 1e-15 && guard++ < MAX_LOOP_ITERATIONS)
        {
            step = Math.min(step, remaining);
            if (tryStep(network, state, input, step, volume))
            {
                remaining -= step;
                lastH = step;
                failures = 0;
                if (remaining <= 1e-15) break;
                step = Math.min(remaining, step * 2.0);
                continue;
            }

            failures++;
            if (failures > MAX_HALVINGS || step <= MIN_STEP_SECONDS)
            {
                double fallback = Math.min(Math.max(step, MIN_STEP_SECONDS), remaining);
                if (fallback <= 0.0) break;
                for (int i = 0; i < speciesCount; i++) fallbackSnapshot[i] = state.moles(i);
                fallbackSnapshot[speciesCount] = state.temperatureK();
                rk4Fallback.step(network, state, input, fallback);
                sanitizeState(state, input);
                fallbackSteps++;
                remaining -= fallback;

                // An impossible source term (e.g. withdrawing from an empty
                // amount) pins the solution at the non-negativity boundary:
                // every attempt clamps to the same state. Advancing further
                // would only spin through halvings, so freeze the step.
                boolean advanced = state.temperatureK() != fallbackSnapshot[speciesCount];
                for (int i = 0; i < speciesCount && !advanced; i++)
                    if (state.moles(i) != fallbackSnapshot[i]) advanced = true;
                if (!advanced)
                {
                    remaining = 0.0;
                    break;
                }

                lastH = fallback;
                failures = 0;
                step = Math.min(remaining, fallback * 2.0);
            }
            else
            {
                step *= 0.5;
                dtHalvings++;
            }
        }
    }

    // ------------------------------------------------------------ step body ----

    /** Attempts one BDF1 step of length {@code dt}; commits only when finite. */
    private boolean tryStep(ReactionNetwork network, SimState state, SimulationInput input,
                            double dt, double volume)
    {
        int n = speciesCount;
        for (int i = 0; i < n; i++) xOld[i] = state.moles(i);
        xOld[n] = state.temperatureK();
        System.arraycopy(xOld, 0, x, 0, dimension);

        double merit = Double.POSITIVE_INFINITY;
        boolean converged = false;
        int iteration = 0;
        for (; iteration < MAX_NEWTON_ITERATIONS; iteration++)
        {
            double dTdt = evaluate(network, x, input, volume, fMoles);
            if (!Double.isFinite(dTdt)) return false;
            merit = residualMerit(x, fMoles, dTdt, residual, dt);
            if (!Double.isFinite(merit)) return false;
            if (merit <= NEWTON_TOLERANCE)
            {
                converged = true;
                break;
            }

            if (!buildJacobian(network, input, volume, dt, dTdt)) return false;
            for (int i = 0; i < dimension; i++) delta[i] = -residual[i];
            if (!solveInPlace(jacobian, dimension, delta))
            {
                linearSolveFailures++;
                return false;
            }
            if (!lineSearch(network, input, volume, dt, merit)) return false;
        }

        lastNewtonIterations = iteration;
        totalNewtonIterations += iteration;
        if (!converged) nonConvergedSteps++;
        lastResidual = merit;

        for (int i = 0; i < n; i++)
        {
            double amount = x[i];
            if (!Double.isFinite(amount)) return false;
            state.setMoles(i, amount);
        }
        double temperature = x[n];
        if (!Double.isFinite(temperature)) return false;
        state.setTemperatureK(ChemConstants.clampTemperature(temperature));
        return true;
    }

    /** Evaluates f at the composite state vector; the derivative allocates nothing. */
    private double evaluate(ReactionNetwork network, double[] stateVector, SimulationInput input,
                            double volume, double[] dMoles)
    {
        System.arraycopy(stateVector, 0, scratchMoles, 0, speciesCount);
        return derivative.evaluate(network, scratchMoles, stateVector[speciesCount], volume, input, dMoles);
    }

    /** Fills {@code out} with F and returns the max scaled residual (merit). */
    private double residualMerit(double[] stateVector, double[] dMoles, double dTdt, double[] out, double dt)
    {
        int n = speciesCount;
        for (int i = 0; i < n; i++)
            out[i] = stateVector[i] - xOld[i] - dt * dMoles[i];
        out[n] = stateVector[n] - xOld[n] - dt * dTdt;

        double merit = 0.0;
        for (int i = 0; i <= n; i++)
        {
            double scale = AMOUNT_FLOOR + Math.abs(stateVector[i]) + Math.abs(xOld[i]);
            double scaled = Math.abs(out[i]) / scale;
            if (scaled > merit) merit = scaled;
        }
        return merit;
    }

    /**
     * Forward-difference Jacobian of the BDF1 residual. Uses the current
     * {@link #fMoles}/{@code dTdt} evaluation and perturbs one unknown at a
     * time; buffers are preallocated.
     */
    private boolean buildJacobian(ReactionNetwork network, SimulationInput input, double volume,
                                  double dt, double dTdt)
    {
        int n = speciesCount;
        int m = dimension;
        for (int j = 0; j < m; j++)
        {
            double value = x[j];
            double step = Math.max(FD_ABSOLUTE_STEP, FD_RELATIVE_STEP * Math.abs(value));
            x[j] = value + step;
            double dTdtPerturbed = evaluate(network, x, input, volume, fMolesPerturbed);
            x[j] = value;
            if (!Double.isFinite(dTdtPerturbed) || !finite(fMolesPerturbed)) return false;

            for (int i = 0; i < n; i++)
                jacobian[i * m + j] = -dt * (fMolesPerturbed[i] - fMoles[i]) / step;
            jacobian[n * m + j] = -dt * (dTdtPerturbed - dTdt) / step;
        }
        for (int i = 0; i < m; i++) jacobian[i * m + i] += 1.0;
        for (int i = 0; i < m * m; i++)
            if (!Double.isFinite(jacobian[i])) return false;
        return true;
    }

    /** Halving line search: only non-negative amounts and T > 0 are candidates. */
    private boolean lineSearch(ReactionNetwork network, SimulationInput input, double volume,
                               double dt, double currentMerit)
    {
        int n = speciesCount;
        double alpha = 1.0;
        for (int attempt = 0; attempt < MAX_LINE_SEARCH_HALVINGS; attempt++)
        {
            for (int i = 0; i < dimension; i++) xTry[i] = x[i] + alpha * delta[i];
            boolean valid = Double.isFinite(xTry[n]) && xTry[n] > 0.0;
            for (int i = 0; i < n && valid; i++)
                if (!(xTry[i] >= 0.0) || !Double.isFinite(xTry[i])) valid = false;

            if (valid)
            {
                double dTdtTry = evaluate(network, xTry, input, volume, fMolesTry);
                if (Double.isFinite(dTdtTry) && finite(fMolesTry))
                {
                    double meritTry = residualMerit(xTry, fMolesTry, dTdtTry, residualTry, dt);
                    if (Double.isFinite(meritTry)
                            && (meritTry < currentMerit || meritTry <= NEWTON_TOLERANCE))
                    {
                        System.arraycopy(xTry, 0, x, 0, dimension);
                        return true;
                    }
                }
            }
            alpha *= 0.5;
        }
        return false;
    }

    /** Gaussian elimination with partial pivoting; right-hand side becomes the solution. */
    private boolean solveInPlace(double[] matrix, int m, double[] rhs)
    {
        for (int col = 0; col < m; col++)
        {
            int pivot = col;
            double best = Math.abs(matrix[col * m + col]);
            for (int row = col + 1; row < m; row++)
            {
                double candidate = Math.abs(matrix[row * m + col]);
                if (candidate > best)
                {
                    best = candidate;
                    pivot = row;
                }
            }
            if (!(best > PIVOT_EPSILON) || !Double.isFinite(best)) return false;

            if (pivot != col)
            {
                for (int c = 0; c < m; c++)
                {
                    double tmp = matrix[col * m + c];
                    matrix[col * m + c] = matrix[pivot * m + c];
                    matrix[pivot * m + c] = tmp;
                }
                double tmp = rhs[col];
                rhs[col] = rhs[pivot];
                rhs[pivot] = tmp;
            }

            double diagonal = matrix[col * m + col];
            for (int row = col + 1; row < m; row++)
            {
                double factor = matrix[row * m + col] / diagonal;
                if (factor == 0.0) continue;
                matrix[row * m + col] = 0.0;
                for (int c = col + 1; c < m; c++)
                    matrix[row * m + c] -= factor * matrix[col * m + c];
                rhs[row] -= factor * rhs[col];
            }
        }

        for (int row = m - 1; row >= 0; row--)
        {
            double sum = rhs[row];
            for (int c = row + 1; c < m; c++) sum -= matrix[row * m + c] * rhs[c];
            double diagonal = matrix[row * m + row];
            if (!(Math.abs(diagonal) > PIVOT_EPSILON)) return false;
            rhs[row] = sum / diagonal;
        }
        for (int i = 0; i < m; i++)
            if (!Double.isFinite(rhs[i])) return false;
        return true;
    }

    /** Safety net after the explicit fallback: never persist NaN/negative state. */
    private void sanitizeState(SimState state, SimulationInput input)
    {
        for (int i = 0; i < speciesCount; i++)
        {
            double amount = state.moles(i);
            if (!Double.isFinite(amount) || amount < 0.0) state.setMoles(i, 0.0);
        }
        double temperature = state.temperatureK();
        if (!Double.isFinite(temperature)) state.setTemperatureK(input.ambientTemperatureK());
        else state.setTemperatureK(ChemConstants.clampTemperature(temperature));
    }

    private static boolean finite(double[] values)
    {
        for (double value : values)
            if (!Double.isFinite(value)) return false;
        return true;
    }

    // ------------------------------------------------------------- accessors ----

    /** Derivative evaluator owned by this solver (rates of the last evaluation). */
    public Derivatives derivative()
    {
        return derivative;
    }

    /** Cached explicit solver used by the last-resort fallback. */
    public Rk4Solver rk4Fallback()
    {
        return rk4Fallback;
    }

    /** Newton corrections used by the last accepted macro step. */
    public int lastNewtonIterations()
    {
        return lastNewtonIterations;
    }

    /** Newton corrections accumulated since construction (diagnostics/tests). */
    public int totalNewtonIterations()
    {
        return totalNewtonIterations;
    }

    /** Steps (or retries) shortened because the Newton solve failed. */
    public int dtHalvings()
    {
        return dtHalvings;
    }

    /** Chunks advanced by the cached RK4 fallback. */
    public int fallbackSteps()
    {
        return fallbackSteps;
    }

    /** Macro steps accepted after exhausting the Newton iterations. */
    public int nonConvergedSteps()
    {
        return nonConvergedSteps;
    }

    /** Singular/ill-conditioned linear solves. */
    public int linearSolveFailures()
    {
        return linearSolveFailures;
    }

    /** Length of the last accepted (sub-)step. */
    public double lastH()
    {
        return lastH;
    }

    /** Scaled residual of the last accepted step (0 when fully converged). */
    public double lastResidual()
    {
        return lastResidual;
    }
}
