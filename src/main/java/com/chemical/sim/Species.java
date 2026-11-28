package com.chemical.sim;

/**
 * Pure-data species description for the simulation kernel. No Minecraft
 * references are allowed anywhere in {@code com.chemical.sim}.
 *
 * @param id                stable substance id
 * @param molarMass         g/mol
 * @param molarHeatCapacity J/(mol K)
 */
public record Species(String id, double molarMass, double molarHeatCapacity)
{
    public Species
    {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("species id");
        if (molarMass <= 0) throw new IllegalArgumentException("molar mass of " + id + " must be > 0");
        if (molarHeatCapacity <= 0)
            throw new IllegalArgumentException("heat capacity of " + id + " must be > 0");
    }
}
