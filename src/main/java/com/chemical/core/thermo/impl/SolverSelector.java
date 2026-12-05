package com.chemical.core.thermo.impl;

import java.util.Locale;

/**
 * Deterministic solver-selection policy for the reaction/energy ODE: explicit
 * RK4 when the proposed step lies inside the explicit stability envelope, BDF1
 * (backward Euler, already implemented by {@code com.chemical.sim.ImplicitEulerSolver})
 * when it does not.
 *
 * <p>This class is deliberately pure policy: it owns the thresholds, the
 * override vocabulary and the refusal to pretend that BDF2 exists. Wiring the
 * chosen kind into the {@code com.chemical.sim} kernel is a separate layer (the
 * kernel already reads {@code -Dchemical.solver=implicit}); the selector exposes
 * the decision so the kernel, the command layer or future unit operations can
 * share one rule.</p>
 *
 * <p>BDF2 is <b>not implemented</b> and is never returned. The rigid JUnit
 * evidence in {@code SolverSelectorTest} shows RK4 collapsing on
 * {@code k = 1e5 s^-1, dt = 0.05 s} while BDF1 takes the full step with the
 * analytic {@code 1/(1 + k dt)} decay; the remaining accuracy gap is dominated by
 * the engine's fixed 0.5 s scheduling step, not by BDF1's order, so a
 * history-carrying BDF2 (variable steps, event resets) would add state without a
 * demonstrated need. If a future network shows a first-order truncation error
 * above tolerance at the engine step, the extension point is
 * {@link Kind} plus a history-aware solver behind the same {@link Selection}
 * contract.</p>
 */
public final class SolverSelector
{
    /** System property understood by the kernel; same vocabulary as the existing implicit hook. */
    public static final String SYSTEM_PROPERTY = "chemical.solver";

    /** Explicit RK4 stability boundary on the real axis, |lambda| h <= 2.78. */
    public static final double RK4_STABILITY_LIMIT = 2.78;

    /** Fraction of the explicit stability limit allowed for RK4. */
    public static final double RK4_SAFETY_FACTOR = 0.5;

    private SolverSelector()
    {
    }

    /** Available integrator kinds. BDF2 is intentionally absent until required. */
    public enum Kind
    {
        RK4,
        BDF1
    }

    /**
     * Stiffness data the selector needs.
     *
     * @param fastestRatePerSecond largest |Jacobian eigenvalue| estimate, 1/s
     * @param slowestRatePerSecond smallest dynamic rate of interest, 1/s (must be >= 0)
     * @param stepSeconds          proposed step length, s
     * @param discontinuousForcing true when the step contains events (dosing,
     *                             redstone switching, clamps) that must not be
     *                             smoothed across the step
     */
    public record StiffnessEstimate(double fastestRatePerSecond,
                                    double slowestRatePerSecond,
                                    double stepSeconds,
                                    boolean discontinuousForcing)
    {
        public StiffnessEstimate
        {
            if (!Double.isFinite(fastestRatePerSecond) || fastestRatePerSecond < 0.0)
                throw new IllegalArgumentException("fastest rate must be finite and >= 0, got "
                        + fastestRatePerSecond);
            if (!Double.isFinite(slowestRatePerSecond) || slowestRatePerSecond < 0.0)
                throw new IllegalArgumentException("slowest rate must be finite and >= 0, got "
                        + slowestRatePerSecond);
            if (slowestRatePerSecond > fastestRatePerSecond)
                throw new IllegalArgumentException("slowest rate (" + slowestRatePerSecond
                        + ") must not exceed the fastest rate (" + fastestRatePerSecond + ")");
            if (!Double.isFinite(stepSeconds) || stepSeconds <= 0.0)
                throw new IllegalArgumentException("step must be finite and > 0 s, got " + stepSeconds);
        }

        /** lambda_max * dt; the explicit stability parameter at the proposed step. */
        public double explicitStabilityParameter()
        {
            return fastestRatePerSecond * stepSeconds;
        }

        /** Lambda_max / lambda_min; 0 when completely non-stiff. */
        public double stiffnessRatio()
        {
            if (slowestRatePerSecond <= 0.0) return 0.0;
            return fastestRatePerSecond / slowestRatePerSecond;
        }

        /** True when RK4 at this step is inside the safety-margin explicit envelope. */
        public boolean explicitStepIsSafe()
        {
            return fastestRatePerSecond == 0.0
                    || stepSeconds <= RK4_SAFETY_FACTOR * RK4_STABILITY_LIMIT / fastestRatePerSecond;
        }
    }

    /**
     * One decision. {@code bdf2Required} is always false: no rigid test has
     * demonstrated a need for second-order history.
     */
    public record Selection(Kind kind, String reason, boolean bdf2Required)
    {
        public Selection
        {
            if (kind == null) throw new IllegalArgumentException("solver kind is required");
            if (reason == null || reason.isBlank()) throw new IllegalArgumentException("selection reason is required");
        }
    }

    /** Heuristic selection: RK4 inside the explicit envelope, otherwise BDF1. */
    public static Selection select(StiffnessEstimate estimate)
    {
        return select(estimate, null);
    }

    /**
     * Selection with an optional override: {@code null}/blank/{@code auto},
     * {@code rk4}/{@code explicit} or {@code bdf1}/{@code implicit}. A request
     * for {@code bdf2} is rejected explicitly instead of silently mapping to
     * BDF1.
     */
    public static Selection select(StiffnessEstimate estimate, String override)
    {
        if (estimate == null) throw new IllegalArgumentException("stiffness estimate is required");
        String mode = override == null ? "" : override.trim().toLowerCase(Locale.ROOT);
        if (mode.isEmpty() || "auto".equals(mode))
        {
            if (estimate.explicitStepIsSafe())
                return new Selection(Kind.RK4, String.format(Locale.ROOT,
                        "lambda_max*dt = %.3g s^-1 * %.3g s = %.3g <= %.3g (%.0f%% RK4 envelope); "
                                + "stiffness ratio %.3g",
                        estimate.fastestRatePerSecond(), estimate.stepSeconds(),
                        estimate.explicitStabilityParameter(),
                        RK4_SAFETY_FACTOR * RK4_STABILITY_LIMIT,
                        100.0 * RK4_SAFETY_FACTOR, estimate.stiffnessRatio()), false);
            return new Selection(Kind.BDF1, String.format(Locale.ROOT,
                    "lambda_max*dt = %.3g s^-1 * %.3g s = %.3g exceeds %.3g (%.0f%% RK4 envelope); "
                            + "stiffness ratio %.3g -> unconditionally stable BDF1, full step",
                    estimate.fastestRatePerSecond(), estimate.stepSeconds(),
                    estimate.explicitStabilityParameter(),
                    RK4_SAFETY_FACTOR * RK4_STABILITY_LIMIT,
                    100.0 * RK4_SAFETY_FACTOR, estimate.stiffnessRatio()), false);
        }
        if ("rk4".equals(mode) || "explicit".equals(mode))
            return new Selection(Kind.RK4,
                    "forced by override '" + override + "'; caller owns the stability check "
                            + "(lambda_max*dt = " + estimate.explicitStabilityParameter() + ")", false);
        if ("bdf1".equals(mode) || "implicit".equals(mode))
            return new Selection(Kind.BDF1,
                    "forced by override '" + override + "'; BDF1 is unconditionally stable for decay/heat terms", false);
        if ("bdf2".equals(mode) || "radau".equals(mode))
            throw new IllegalArgumentException("solver override '" + override
                    + "' is not implemented: BDF2/Radau would need history/variable-step/event-reset handling, "
                    + "and the rigid JUnit evidence shows BDF1 already covers the current stiffness envelope");
        throw new IllegalArgumentException("unknown solver override '" + override
                + "'; expected auto, rk4/explicit or bdf1/implicit");
    }

    /** Reads the shared system property and applies the policy. */
    public static Selection fromSystemProperty(StiffnessEstimate estimate)
    {
        return fromSystemProperty(estimate, System.getProperty(SYSTEM_PROPERTY));
    }

    /** Testable property hook; {@code propertyValue} may be null/blank. */
    public static Selection fromSystemProperty(StiffnessEstimate estimate, String propertyValue)
    {
        return select(estimate, propertyValue);
    }

    /** False until a rigid test demonstrates that BDF1 order is insufficient. */
    public static boolean bdf2Implemented()
    {
        return false;
    }
}
