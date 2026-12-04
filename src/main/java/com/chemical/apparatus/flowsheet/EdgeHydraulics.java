package com.chemical.apparatus.flowsheet;

import com.chemical.core.flowsheet.FlowsheetApi.EdgeModel;

/**
 * Simplified hydraulic model shared by the world-flow devices.
 *
 * <p>Only one short pipe segment per adjacency is modelled (Darcy-Weisbach with
 * a laminar Hagen-Poiseuille floor and the Blasius turbulent friction factor),
 * so the solve stays cheap and always finite. The pump head is a linear
 * function of RPM; when the head of a pump cannot cover the drop of its
 * discharge edge the flow is gated to zero and a diagnostic is emitted instead
 * of silently transporting against a closed pressure gradient.</p>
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
    /** Pump head per RPM, pascals; a 300 RPM pump gives 75 kPa. */
    public static final double PUMP_HEAD_PA_PER_RPM = 250.0;
    /** Above this Reynolds number the Blasius turbulent factor is used. */
    private static final double LAMINAR_LIMIT = 2000.0;
    private static final double AREA_M2 = Math.PI * PIPE_DIAMETER_M * PIPE_DIAMETER_M / 4.0;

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

    /** Pump head in pascals for a (redstone-modulated) RPM reading. */
    public static double pumpHeadPa(int rpm)
    {
        if (rpm <= 0) return 0.0;
        return PUMP_HEAD_PA_PER_RPM * rpm;
    }

    /** Convenience: drop of one standard edge at a volumetric flow in mL/s. */
    public static double edgeDropPa(double millilitresPerSecond)
    {
        return new EdgeHydraulics().pressureDropPa(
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
