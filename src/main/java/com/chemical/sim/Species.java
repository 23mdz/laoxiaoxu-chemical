package com.chemical.sim;

/**
 * Pure-data species description for the simulation kernel. No Minecraft
 * references are allowed anywhere in {@code com.chemical.sim}.
 *
 * <p>{@code gas} marks a species whose rate law uses the dimensionless gas
 * activity {@code a_i = x_i * P_total / P0} instead of the molar concentration.
 * The three-argument constructor keeps every pre-pressure-coupling call site
 * compiling and means "liquid / dissolved".</p>
 *
 * @param id                stable substance id
 * @param molarMass         g/mol
 * @param molarHeatCapacity J/(mol K)
 * @param gas               true for the gas phase (activity rate law)
 */
public record Species(String id, double molarMass, double molarHeatCapacity, boolean gas)
{
    /** Liquid / dissolved species: rate law uses the molar concentration. */
    public Species(String id, double molarMass, double molarHeatCapacity)
    {
        this(id, molarMass, molarHeatCapacity, false);
    }

    public Species
    {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("species id");
        if (molarMass <= 0) throw new IllegalArgumentException("molar mass of " + id + " must be > 0");
        if (molarHeatCapacity <= 0)
            throw new IllegalArgumentException("heat capacity of " + id + " must be > 0");
    }
}
