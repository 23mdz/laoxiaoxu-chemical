package com.chemical.core;

/**
 * Internal unit contract for the P3 core. All simulation math uses these
 * units; GUI layers convert to display units (L, C, kPa) at the boundary.
 *
 * <ul>
 *   <li>amount: mol</li>
 *   <li>molar flow: mol/s</li>
 *   <li>mass: kg</li>
 *   <li>temperature: K</li>
 *   <li>pressure: Pa</li>
 *   <li>volume: m^3</li>
 *   <li>energy: J</li>
 *   <li>power: W</li>
 *   <li>molar enthalpy: J/mol</li>
 * </ul>
 */
public final class Units
{
    /** Kelvin offset for Celsius. */
    public static final double CELSIUS_OFFSET = 273.15;

    private Units()
    {
    }

    public static double celsiusToKelvin(double celsius)
    {
        return celsius + CELSIUS_OFFSET;
    }

    public static double kelvinToCelsius(double kelvin)
    {
        return kelvin - CELSIUS_OFFSET;
    }

    public static double litresToCubicMetres(double litres)
    {
        return litres * 1.0e-3;
    }

    public static double millilitresToCubicMetres(double millilitres)
    {
        return millilitres * 1.0e-6;
    }

    public static double cubicMetresToLitres(double cubicMetres)
    {
        return cubicMetres * 1.0e3;
    }

    public static double kpaToPa(double kPa)
    {
        return kPa * 1.0e3;
    }

    public static double paToKpa(double Pa)
    {
        return Pa * 1.0e-3;
    }

    public static double gramsToKilograms(double grams)
    {
        return grams * 1.0e-3;
    }

    public static double kilogramsToGrams(double kilograms)
    {
        return kilograms * 1.0e3;
    }

    public static double kilojoulesToJoules(double kilojoules)
    {
        return kilojoules * 1.0e3;
    }

    public static double joulesToKilojoules(double joules)
    {
        return joules * 1.0e-3;
    }

    public static double molPerSecondToKmolPerSecond(double molPerSecond)
    {
        return molPerSecond * 1.0e-3;
    }

    /** Throws when a value is not finite; core code must never propagate NaN. */
    public static double requireFinite(double value, String what)
    {
        if (!Double.isFinite(value))
            throw new IllegalArgumentException(what + " must be finite, got " + value);
        return value;
    }

    /** Converts a temperature in K to Celsius, rejecting non-positive Kelvin. */
    public static double requireKelvin(double kelvin, String what)
    {
        requireFinite(kelvin, what);
        if (kelvin <= 0.0)
            throw new IllegalArgumentException(what + " must be > 0 K, got " + kelvin);
        return kelvin;
    }
}
