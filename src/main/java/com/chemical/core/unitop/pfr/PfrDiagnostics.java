package com.chemical.core.unitop.pfr;

/**
 * Stable diagnostic codes emitted by the P3.5 plug-flow reactor device.
 *
 * <p>Every code is carried by a {@code FlowsheetApi.DeviceException}, so the
 * solver turns it into a player-visible {@code Diagnostic}; the PFR never fails
 * silently. The {@code PFR_} prefix keeps these codes disjoint from the P3.4
 * {@code UnitOpDiagnostics} codes (which live in the {@code unitop.impl}
 * package and must not be extended by P3.5 code). Codes are part of the
 * debug/GUI contract: do not rename them without updating
 * {@code /chemical flowsheet} documentation and {@code PfrDeviceTest}.</p>
 */
public final class PfrDiagnostics
{
    private PfrDiagnostics()
    {
    }

    /** The requested segment count is not an integer within 1..100. */
    public static final String PFR_INVALID_SEGMENT_COUNT = "PFR_INVALID_SEGMENT_COUNT";
    /** No feed stream is connected, or its total molar flow is not above the configured minimum. */
    public static final String PFR_NO_FLOW = "PFR_NO_FLOW";
    /** The reactor inventory is empty: a PFR needs a holdup to define its residence time. */
    public static final String PFR_NO_HOLDUP = "PFR_NO_HOLDUP";
    /** The holdup/feed flow implies a residence time above the configured limit. */
    public static final String PFR_RESIDENCE_TIME_OUT_OF_RANGE = "PFR_RESIDENCE_TIME_OUT_OF_RANGE";
    /** The injected reaction callback returned null, a non-finite rate or threw. */
    public static final String PFR_REACTION_FAILURE = "PFR_REACTION_FAILURE";
    /** A segment mole or energy balance did not converge within the iteration budget. */
    public static final String PFR_NOT_CONVERGED = "PFR_NOT_CONVERGED";
    /** A segment temperature left the configured [min_temperature_k, max_temperature_k] range. */
    public static final String PFR_TEMPERATURE_OUT_OF_RANGE = "PFR_TEMPERATURE_OUT_OF_RANGE";
    /** Tier-1 PFR support covers liquid/AQUEOUS holdup and feed only. */
    public static final String PFR_UNSUPPORTED_PHASE = "PFR_UNSUPPORTED_PHASE";
    /** A segment state became NaN/Inf or non-positive during the solve. */
    public static final String PFR_NON_FINITE_STATE = "PFR_NON_FINITE_STATE";
    /** Tier-1 enthalpy/heat-capacity data are missing or outside their declared range. */
    public static final String PFR_THERMO_UNAVAILABLE = "PFR_THERMO_UNAVAILABLE";
    /** Mutually exclusive parameters were supplied (isothermal setpoint plus a heat duty). */
    public static final String PFR_INCONSISTENT_PARAMETERS = "PFR_INCONSISTENT_PARAMETERS";
    /** The reaction model produced more distinct species than one solve step can track. */
    public static final String PFR_SPECIES_LIMIT = "PFR_SPECIES_LIMIT";
}
