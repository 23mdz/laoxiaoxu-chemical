package com.chemical.apparatus.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi.EdgeModel;

/**
 * Simplified hydraulic model shared by the world-flow devices.
 *
 * <p>Only one short pipe segment per adjacency is modelled (Darcy-Weisbach with
 * a laminar Hagen-Poiseuille floor and the Blasius turbulent friction factor),
 * so the solve stays cheap and always finite.</p>
 *
 * <p>Pump head follows the affinity law of a centrifugal pump: the head rises
 * with the square of the speed,
 * {@code H(rpm) = H_rated * (rpm / rpm_rated)^2}. The previous linear model
 * (250 Pa per RPM, i.e. 75 kPa at 300 RPM) was weaker than the 200 kPa drop of
 * its own design flow and gated high speeds to zero - a pump that stopped
 * pumping when it was turned up. With the rated point ({@value #RATED_RPM} RPM,
 * {@value #RATED_HEAD_PA} Pa) the head covers the design flow's drop at every
 * speed; if a discharge still needs more head than available (a very long or
 * narrow restriction, or a nearly stalled speed) the planner throttles the flow
 * to the head-limited value and warns instead of silently dropping to zero.</p>
 */
public final class EdgeHydraulics implements EdgeModel
{
    /** Hydraulic diameter of one tube segment, metres. */
    public static final double PIPE_DIAMETER_M = 0.008;
    /** Representative length of one block-to-block edge, metres. */
    public static final double EDGE_LENGTH_M = 0.5;
    /** Water-like defaults when the world container has no measured property. */
    public static final double DEFAULT_DENSITY_KG_M3 = 1000.0;
    public static final double DEFAULT_VISCOSITY_PA_S = 1.0e-3;
    /** Rated pump speed of the head curve (the legacy full-speed setting). */
    public static final int RATED_RPM = 300;
    /** Rated head at {@link #RATED_RPM}, pascals (400 kPa). */
    public static final double RATED_HEAD_PA = 400_000.0;
    /** Safety upper bound of the throttling search, mL/s. */
    private static final double MAX_SEARCH_FLOW_ML_PER_S = 1.0e5;
    /** Above this Reynolds number the Blasius turbulent factor is used. */
    private static final double LAMINAR_LIMIT = 2000.0;
    private static final double AREA_M2 = Math.PI * PIPE_DIAMETER_M * PIPE_DIAMETER_M / 4.0;

    private static final EdgeHydraulics INSTANCE = new EdgeHydraulics();

    @Override
    public double pressureDropPa(double volumetricFlowM3PerS,
                                 double densityKgPerM3,
                                 double viscosityPaS,
                                 double lengthM)
    {
        double flow = Math.abs(volumetricFlowM3PerS);
        if (!Double.isFinite(flow) || flow <= 0.0) return 0.0;
        double density = densityKgPerM3 > 0.0 && Double.isFinite(densityKgPerM3)
                ? densityKgPerM3 : DEFAULT_DENSITY_KG_M3;
        double viscosity = viscosityPaS > 0.0 && Double.isFinite(viscosityPaS)
                ? viscosityPaS : DEFAULT_VISCOSITY_PA_S;
        double length = lengthM > 0.0 && Double.isFinite(lengthM) ? lengthM : EDGE_LENGTH_M;

        double velocity = flow / AREA_M2;
        double reynolds = density * velocity * PIPE_DIAMETER_M / viscosity;
        double laminar = 128.0 * viscosity * length * flow
                / (Math.PI * Math.pow(PIPE_DIAMETER_M, 4.0));
        if (!Double.isFinite(reynolds) || reynolds < LAMINAR_LIMIT)
        {
            return finite(Math.max(0.0, laminar));
        }
        double friction = 0.3164 / Math.pow(reynolds, 0.25);
        double turbulent = friction * (length / PIPE_DIAMETER_M) * density * velocity * velocity / 2.0;
        return finite(Math.max(0.0, laminar + turbulent));
    }

    /**
     * Pump head in pascals for a (redstone-modulated) RPM reading. Centrifugal
     * affinity law: the head grows with the square of the speed, so a faster
     * pump can always push at least as much flow as a slower one.
     */
    public static double pumpHeadPa(int rpm)
    {
        if (rpm <= 0) return 0.0;
        double ratio = rpm / (double) RATED_RPM;
        return RATED_HEAD_PA * ratio * ratio;
    }

    /**
     * Largest flow (mL/s) one standard edge can carry for the given pump head.
     * Used by {@link FlowPlanner} to throttle a discharge that would need more
     * head than the pump provides (instead of silently transporting nothing).
     * Monotonic in the flow, deterministic bisection.
     */
    public static double maxFlowMlPerSForHead(double headPa)
    {
        if (!(headPa > 0.0) || !Double.isFinite(headPa)) return 0.0;
        double low = 0.0;
        double high = 1.0;
        while (edgeDropPa(high) < headPa && high < MAX_SEARCH_FLOW_ML_PER_S) high *= 2.0;
        // 48 halvings take a mL/s-scale interval below 1e-12 mL/s
        for (int i = 0; i < 48; i++)
        {
            double middle = (low + high) / 2.0;
            if (edgeDropPa(middle) < headPa) low = middle;
            else high = middle;
        }
        return finite(high);
    }

    /** Convenience: drop of one standard edge at a volumetric flow in mL/s. */
    public static double edgeDropPa(double millilitresPerSecond)
    {
        return INSTANCE.pressureDropPa(
                millilitresPerSecond * 1.0e-6,
                DEFAULT_DENSITY_KG_M3,
                DEFAULT_VISCOSITY_PA_S,
                EDGE_LENGTH_M);
    }

    private static double finite(double value)
    {
        return Double.isFinite(value) ? value : 0.0;
    }
}
