package com.chemical.core.unitop.distillation;

/**
 * Stable diagnostic codes emitted by the P3.5 distillation column.
 *
 * <p>Every code is carried by a {@code FlowsheetApi.DeviceException}, so the
 * solver turns it into a player-visible {@code Diagnostic}. The column never
 * fails silently and never writes a partial product. Codes are part of the
 * debug/GUI contract (P3.5-3a specification section 6.1): do not rename them
 * without updating {@code docs/p3/distillation-spec.md} and
 * {@code DistillationColumnDeviceTest}.</p>
 *
 * <p>The set is deliberately disjoint from {@code UnitOpDiagnostics} and
 * {@code PfrDiagnostics}: P3.5 devices own their own prefixed code space.</p>
 */
public final class DistillationDiagnostics
{
    private DistillationDiagnostics()
    {
    }

    /** F/z/Tf/P/N/f/R/D are invalid (non-finite, out of domain, inconsistent). */
    public static final String DIST_INVALID_INPUT = "DIST_INVALID_INPUT";
    /** A mode the first version does not implement (cmo = 0, partial condenser, non-equilibrium reboiler). */
    public static final String DIST_UNSUPPORTED_MODE = "DIST_UNSUPPORTED_MODE";
    /** The feed port is missing or its total molar flow is at most 1e-12 mol/s. */
    public static final String DIST_NO_FEED = "DIST_NO_FEED";
    /** The VLE model cannot solve a bubble/dew point: missing Antoine/activity parameters or no convergence. */
    public static final String DIST_VLE_UNAVAILABLE = "DIST_VLE_UNAVAILABLE";
    /** A stage/reboiler bubble point is outside the declared Antoine/activity temperature window. */
    public static final String DIST_TEMPERATURE_OUT_OF_RANGE = "DIST_TEMPERATURE_OUT_OF_RANGE";
    /** An internal CMO liquid/vapour flow is negative. */
    public static final String DIST_NEGATIVE_FLOW = "DIST_NEGATIVE_FLOW";
    /** A rectifying/stripping liquid flow is at or below the dry-stage threshold. */
    public static final String DIST_DRY_STAGE = "DIST_DRY_STAGE";
    /** The stripping-section vapour flow is at or below the no-vapour threshold. */
    public static final String DIST_NO_VAPOR_FLOW = "DIST_NO_VAPOR_FLOW";
    /** The composition profile became negative, non-finite or impossible to normalise. */
    public static final String DIST_PROFILE_INVALID = "DIST_PROFILE_INVALID";
    /** The tridiagonal matrix has a near-zero pivot (usually a symptom of infeasible flows). */
    public static final String DIST_SINGULAR_MATRIX = "DIST_SINGULAR_MATRIX";
    /** The final verify pass failed the material closure threshold. */
    public static final String DIST_MATERIAL_CLOSURE_FAILED = "DIST_MATERIAL_CLOSURE_FAILED";
    /** Enthalpy data were available but the CMO energy residual exceeded the configured tolerance. */
    public static final String DIST_ENERGY_CLOSURE_FAILED = "DIST_ENERGY_CLOSURE_FAILED";
    /** Qc/Qr/R_E cannot be computed: enthalpy data are missing or the temperatures are out of range. */
    public static final String DIST_ENTHALPY_UNAVAILABLE = "DIST_ENTHALPY_UNAVAILABLE";
    /** A stage/product composition lies outside the activity-model fit range; result warning, not a failure. */
    public static final String DIST_COMPOSITION_EXTRAPOLATION = "DIST_COMPOSITION_EXTRAPOLATION";
    /** The Wang-Henke iteration (and its fallback) did not converge within the iteration budget. */
    public static final String DIST_NOT_CONVERGED = "DIST_NOT_CONVERGED";
    /** The top composition reached the binary azeotrope limit; ordinary distillation cannot exceed it. */
    public static final String DIST_AZEOTROPE_LIMIT = "DIST_AZEOTROPE_LIMIT";
    /** More than one of D, x_D, x_B, B, L_r was specified (an over-specified problem). */
    public static final String DIST_OVERSPECIFIED = "DIST_OVERSPECIFIED";
}
