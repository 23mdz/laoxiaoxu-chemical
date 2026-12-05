package com.chemical.core.thermo.impl;

import java.util.Locale;

/**
 * One directed NRTL interaction parameter, {@code tau_ij = a_ij + b_ij / T}.
 *
 * <p>{@code a_ij} is dimensionless and {@code b_ij} is in kelvin. The
 * temperature-dependent form is the only in-model form; the energy form
 * {@code g_ij} is converted once in {@link BinaryVleDataLoader} with
 * {@code b_ij = g_ij / R} and {@code a_ij = 0}, never inferred later. Direction
 * matters: NRTL is asymmetric, so every pair file must carry both
 * {@code first -> second} and {@code second -> first}.</p>
 */
public record NrtlDirection(double a, double b, String source, String uncertainty, double confidence)
{
    public static final String UNIT = "tau_ij = a_ij + b_ij/T_K, a_ij dimensionless, b_ij K";

    public NrtlDirection
    {
        if (!Double.isFinite(a)) throw new IllegalArgumentException("NRTL a_ij must be finite, got " + a);
        if (!Double.isFinite(b)) throw new IllegalArgumentException("NRTL b_ij must be finite, got " + b);
        if (source == null || source.isBlank()) throw new IllegalArgumentException("NRTL direction source is required");
        if (uncertainty == null || uncertainty.isBlank())
            throw new IllegalArgumentException("NRTL direction uncertainty is required");
        if (!Double.isFinite(confidence) || confidence < 0.0 || confidence > 1.0)
            throw new IllegalArgumentException("NRTL direction confidence must be within 0..1, got " + confidence);
    }

    /** tau_ij at a temperature in kelvin. */
    public double tau(double temperatureK)
    {
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + temperatureK);
        return a + b / temperatureK;
    }

    /** Explicit energy-form conversion used only by the loader. */
    public static double bFromEnergyJPerMol(double gJPerMol)
    {
        if (!Double.isFinite(gJPerMol))
            throw new IllegalArgumentException("interaction energy g_ij must be finite, got " + gJPerMol);
        return gJPerMol / BinaryVleDataLoader.GAS_CONSTANT_J_PER_MOL_K;
    }

    @Override
    public String toString()
    {
        return String.format(Locale.ROOT, "tau = %.6g + %.6g/T", a, b);
    }
}
