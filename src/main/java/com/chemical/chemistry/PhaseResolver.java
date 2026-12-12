package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.core.species.SpeciesApi.Phase;

/**
 * P6a.1: automatic aggregation state from a substance's normal melting and
 * boiling points.
 *
 * <p>Problem: {@link Substance#state()} is only a room-temperature hint, so a
 * vessel heated past the boiling point still reports liquid. This resolver maps
 * a substance plus a temperature/pressure pair to SOLID, LIQUID or GAS without
 * touching the world or the VLE models.</p>
 *
 * <p>Invariants: the boundaries are the normal melting/boiling points at the
 * 1 atm baseline (101.325 kPa). Pressure is validated but does not shift either
 * boundary; the Clausius-Clapeyron correction is deliberately not modelled yet
 * (same simplification as the bundled data, which is authored at 1 atm).
 * Temperature and boundaries are compared at whole-kelvin resolution because
 * the bundled points are authored in whole-degree Celsius: the nominal
 * 0&nbsp;&deg;C / 100&nbsp;&deg;C pair of water resolves at 273 K / 373 K, and
 * the 0.15 K difference from the SI conversion is below the data's resolution.
 * A boiling point at or below the melting point (authored sublimation or
 * decomposition entries) leaves no liquid window: below melting is solid,
 * everything at or above the boiling point is gas. Non-finite data falls back
 * to the room-temperature state hint.</p>
 *
 * <p>Callers: apparatus/vessel phase reporting, P6b feasibility tests and data
 * audits. Composition-dependent VLE remains in Raoult/NRTL models (P6a.2).</p>
 */
public final class PhaseResolver
{
    /** Standard-pressure baseline used by the bundled melting/boiling data, kPa. */
    public static final double STANDARD_PRESSURE_KPA = 101.325;

    /** SI Celsius-to-kelvin offset; converted points are quantised below. */
    private static final double CELSIUS_OFFSET_K = 273.15;

    private PhaseResolver()
    {
    }

    /**
     * Resolves the single-substance phase at {@code temperatureK} and
     * {@code pressureKPa}. Pressure is a 1 atm baseline only (see class docs).
     *
     * @param substance     substance whose normal melting/boiling points apply
     * @param temperatureK  temperature in kelvin, strictly positive
     * @param pressureKPa   pressure in kilopascal, strictly positive (baseline only)
     * @return SOLID, LIQUID or GAS; never null
     */
    public static Phase resolve(Substance substance, double temperatureK, double pressureKPa)
    {
        if (substance == null) throw new IllegalArgumentException("substance is required");
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new IllegalArgumentException("temperatureK must be finite and positive, got " + temperatureK);
        if (!Double.isFinite(pressureKPa) || pressureKPa <= 0.0)
            throw new IllegalArgumentException("pressureKPa must be finite and positive, got " + pressureKPa);
        if (!Double.isFinite(substance.meltingC()) || !Double.isFinite(substance.boilingC()))
            return roomState(substance);

        long temperature = Math.round(temperatureK);
        long melting = Math.round(kelvinOf(substance.meltingC()));
        long boiling = Math.round(kelvinOf(substance.boilingC()));
        if (temperature < melting) return Phase.SOLID;
        if (temperature >= boiling) return Phase.GAS;
        return Phase.LIQUID;
    }

    /** Convenience overload at the 1 atm data baseline. */
    public static Phase resolveAtStandardPressure(Substance substance, double temperatureK)
    {
        return resolve(substance, temperatureK, STANDARD_PRESSURE_KPA);
    }

    /** Normal melting point in kelvin, or NaN when the substance has no usable value. */
    public static double normalMeltingPointK(Substance substance)
    {
        if (substance == null) throw new IllegalArgumentException("substance is required");
        return Double.isFinite(substance.meltingC()) ? kelvinOf(substance.meltingC()) : Double.NaN;
    }

    /** Normal boiling point in kelvin, or NaN when the substance has no usable value. */
    public static double normalBoilingPointK(Substance substance)
    {
        if (substance == null) throw new IllegalArgumentException("substance is required");
        return Double.isFinite(substance.boilingC()) ? kelvinOf(substance.boilingC()) : Double.NaN;
    }

    private static double kelvinOf(double celsius)
    {
        return celsius + CELSIUS_OFFSET_K;
    }

    private static Phase roomState(Substance substance)
    {
        return switch (substance.state())
        {
            case SOLID -> Phase.SOLID;
            case LIQUID -> Phase.LIQUID;
            case GAS -> Phase.GAS;
        };
    }
}
