package com.chemical;

/**
 * Physical and protocol constants shared by the simulation kernel and the
 * game-side adapters. Having one definition keeps the two from drifting apart
 * (the reactor, the kernel and the jacket all used their own copy of the tick
 * duration, the Kelvin offset and the temperature clamp).
 */
public final class ChemConstants
{
    /** One game tick in seconds. */
    public static final double TICK_SECONDS = 0.05;
    /** Celsius -> Kelvin offset. */
    public static final double KELVIN_OFFSET = 273.15;
    /** Standard ambient temperature used by the kernel (293.15 K = 20 C). */
    public static final double STANDARD_TEMPERATURE_K = 293.15;
    /** No container contents are simulated above this temperature. */
    public static final double MAX_TEMPERATURE_C = 1500.0;
    /** Molar gas constant in J/(mol K). */
    public static final double GAS_CONSTANT = 8.314462618;
    /** Number of species sent to the reactor panel snapshot. */
    public static final int SNAPSHOT_SPECIES = 12;
    /** Number of reaction rates sent to the reactor panel snapshot. */
    public static final int SNAPSHOT_RATES = 6;

    private ChemConstants()
    {
    }

    /** Clamps a temperature to the simulated range [0, 1500] C. */
    public static double clampTemperature(double celsius)
    {
        return Math.max(0.0, Math.min(MAX_TEMPERATURE_C, celsius));
    }
}
