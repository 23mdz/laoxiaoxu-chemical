package com.chemical.core.unitop.impl;

/**
 * Stable diagnostic codes emitted by the P3.4 unit operations. Every code is
 * carried by a {@code FlowsheetApi.DeviceException} so the solver turns it into
 * a player-visible {@code Diagnostic}; nothing in this package fails silently.
 *
 * <p>Codes are part of the debug/GUI contract and must not be renamed without
 * updating {@code /chemical flowsheet} documentation and the unit-op tests.</p>
 */
public final class UnitOpDiagnostics
{
    private UnitOpDiagnostics()
    {
    }

    /** A required input port has no connected stream. */
    public static final String MISSING_INPUT = "MISSING_INPUT";
    /** The context passed to a device belongs to a different device id. */
    public static final String DEVICE_ID_MISMATCH = "DEVICE_ID_MISMATCH";
    /** A stream, parameter or device state carries NaN/Inf or an out-of-domain value. */
    public static final String INVALID_PARAMETER = "INVALID_PARAMETER";
    /** An input stream carries a negative or non-finite flow/temperature/pressure. */
    public static final String NON_FINITE_INPUT = "NON_FINITE_INPUT";
    /** Tier-1 enthalpy/heat-capacity data are missing or out of the declared range. */
    public static final String THERMO_UNAVAILABLE = "THERMO_UNAVAILABLE";
    /** The requested duty needs an outlet temperature outside the data range. */
    public static final String TEMPERATURE_NOT_BRACKETED = "TEMPERATURE_NOT_BRACKETED";
    /** A device needs at least one positive molar flow. */
    public static final String NO_FLOW = "NO_FLOW";

    /** Mixer/splitter/tank topology has no usable input where one is required. */
    public static final String INVALID_SPLIT_FRACTION = "INVALID_SPLIT_FRACTION";
    /** The sum of splitter fractions is not 1 (mass would not be conserved). */
    public static final String SPLIT_NOT_CONSERVED = "SPLIT_NOT_CONSERVED";

    /** Tank holdup would exceed its declared capacity. */
    public static final String TANK_OVERFLOW = "TANK_OVERFLOW";
    /** Strict tank outlet requested more liquid than the holdup can supply. */
    public static final String TANK_INSUFFICIENT_HOLDUP = "TANK_INSUFFICIENT_HOLDUP";

    /** The pump is energised but the suction stream has zero flow. */
    public static final String PUMP_DRY_RUN = "PUMP_DRY_RUN";
    /** The requested discharge pressure exceeds the configured maximum. */
    public static final String PUMP_OVERPRESSURE = "PUMP_OVERPRESSURE";

    /** One heat-exchanger side has zero flow (no heat transfer is defined). */
    public static final String HX_NO_FLOW = "HX_NO_FLOW";
    /** The hot inlet is not hotter than the cold inlet. */
    public static final String HX_TEMPERATURE_CROSS = "HX_TEMPERATURE_CROSS";
    /** The LMTD duty iteration did not converge. */
    public static final String HX_NOT_CONVERGED = "HX_NOT_CONVERGED";

    /** CSTR inventory is empty (pre-charge it before solving). */
    public static final String CSTR_NO_HOLDUP = "CSTR_NO_HOLDUP";
    /** The injected reaction callback returned null, non-finite or threw. */
    public static final String CSTR_REACTION_FAILURE = "CSTR_REACTION_FAILURE";
    /** The step is too stiff for the configured substep budget. */
    public static final String CSTR_STEP_TOO_LARGE = "CSTR_STEP_TOO_LARGE";
    /** A substep would drive a holdup amount below zero. */
    public static final String CSTR_NEGATIVE_HOLDUP = "CSTR_NEGATIVE_HOLDUP";
    /** A substep produced a non-finite holdup amount. */
    public static final String CSTR_NON_FINITE_HOLDUP = "CSTR_NON_FINITE_HOLDUP";
    /** A substep produced a non-positive/non-finite temperature. */
    public static final String CSTR_INVALID_TEMPERATURE = "CSTR_INVALID_TEMPERATURE";
    /** Tier-1 CSTR energy support covers liquid/AQUEOUS holdup only. */
    public static final String CSTR_UNSUPPORTED_PHASE = "CSTR_UNSUPPORTED_PHASE";
    /** The holdup heat capacity is zero (no thermal inertia). */
    public static final String CSTR_INVALID_HEAT_CAPACITY = "CSTR_INVALID_HEAT_CAPACITY";

    /** Flash drum feed has zero total molar flow. */
    public static final String FLASH_NO_FEED = "FLASH_NO_FEED";
    /** The requested state is single phase: there is no vapour/liquid split. */
    public static final String FLASH_SINGLE_PHASE = "FLASH_SINGLE_PHASE";
    /** VLE data/model could not evaluate the requested state (missing data, no convergence). */
    public static final String FLASH_NOT_AVAILABLE = "FLASH_NOT_AVAILABLE";
    /** The VLE model returned a split outside 0 < beta < 1. */
    public static final String FLASH_INVALID_SPLIT = "FLASH_INVALID_SPLIT";
    /** Vapour/liquid compositions do not close the overall material balance. */
    public static final String FLASH_MATERIAL_BALANCE_FAILED = "FLASH_MATERIAL_BALANCE_FAILED";
}
