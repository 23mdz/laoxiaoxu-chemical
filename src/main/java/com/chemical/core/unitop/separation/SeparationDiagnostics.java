package com.chemical.core.unitop.separation;

/**
 * Stable diagnostic codes emitted by the P3.5 separation devices (extraction,
 * crystallisation, drying).
 *
 * <p>Every code is carried by a {@code FlowsheetApi.DeviceException}, so the
 * flowsheet solver turns it into a player-visible {@code Diagnostic}: no
 * separation device fails silently or invents a split. The {@code SEP_} prefix
 * keeps these codes disjoint from the P3.4 {@code UnitOpDiagnostics} codes (in
 * {@code unitop.impl}) and from the PFR codes (in {@code unitop.pfr}), which are
 * not extended by P3.5.</p>
 *
 * <p>Codes are part of the debug/GUI contract: do not rename them without
 * updating {@code /chemical flowsheet} documentation and the separation tests.</p>
 */
public final class SeparationDiagnostics
{
    private SeparationDiagnostics()
    {
    }

    /** A device parameter is non-finite, out of domain or mutually exclusive with another one. */
    public static final String SEP_INVALID_PARAMETER = "SEP_INVALID_PARAMETER";

    /** The extractor feed stream is missing or has zero total molar flow. */
    public static final String SEP_EXTRACTOR_NO_FEED = "SEP_EXTRACTOR_NO_FEED";
    /** The extractor solvent stream is missing, empty or has no solvent component. */
    public static final String SEP_EXTRACTOR_NO_SOLVENT = "SEP_EXTRACTOR_NO_SOLVENT";
    /** The extractor feed has no carrier component, so no raffinate phase can exist. */
    public static final String SEP_EXTRACTOR_NO_CARRIER = "SEP_EXTRACTOR_NO_CARRIER";
    /** The injected LLE model has no distribution coefficient for the solute at this temperature. */
    public static final String SEP_EXTRACTOR_LLE_UNAVAILABLE = "SEP_EXTRACTOR_LLE_UNAVAILABLE";
    /** The requested stage count is not an integer within 1..{@code MAX_STAGES}. */
    public static final String SEP_EXTRACTOR_INVALID_STAGE_COUNT = "SEP_EXTRACTOR_INVALID_STAGE_COUNT";
    /** The computed extract/raffinate flows do not close the component material balance. */
    public static final String SEP_EXTRACTOR_MATERIAL_BALANCE_FAILED = "SEP_EXTRACTOR_MATERIAL_BALANCE_FAILED";

    /** The crystalliser feed stream is missing or has zero total molar flow. */
    public static final String SEP_CRYSTALLIZER_NO_FEED = "SEP_CRYSTALLIZER_NO_FEED";
    /** The solubility/crystallisation model cannot evaluate the requested state (missing or out-of-range data). */
    public static final String SEP_CRYSTALLIZER_NOT_AVAILABLE = "SEP_CRYSTALLIZER_NOT_AVAILABLE";
    /** The requested operating point has no physical crystalliser solution (no liquid left, no mother liquor). */
    public static final String SEP_CRYSTALLIZER_INFEASIBLE = "SEP_CRYSTALLIZER_INFEASIBLE";
    /** The model solid/mother-liquor result does not close the material balance or carries invalid amounts. */
    public static final String SEP_CRYSTALLIZER_MATERIAL_BALANCE_FAILED = "SEP_CRYSTALLIZER_MATERIAL_BALANCE_FAILED";
    /** Energy accounting was requested but the enthalpy service has no solid/fusion data. */
    public static final String SEP_CRYSTALLIZER_ENERGY_UNAVAILABLE = "SEP_CRYSTALLIZER_ENERGY_UNAVAILABLE";

    /** The dryer wet feed stream is missing or has zero total molar flow. */
    public static final String SEP_DRYER_NO_FEED = "SEP_DRYER_NO_FEED";
    /** The dryer model cannot evaluate the requested state (missing latent heat or heat capacity data). */
    public static final String SEP_DRYER_DATA_UNAVAILABLE = "SEP_DRYER_DATA_UNAVAILABLE";
    /** The dryer model result is physically invalid (energy created, temperature dropped, several species lost). */
    public static final String SEP_DRYER_INVALID_RESULT = "SEP_DRYER_INVALID_RESULT";
    /** The model dried composition does not close the material balance with the wet feed. */
    public static final String SEP_DRYER_MATERIAL_BALANCE_FAILED = "SEP_DRYER_MATERIAL_BALANCE_FAILED";
}
