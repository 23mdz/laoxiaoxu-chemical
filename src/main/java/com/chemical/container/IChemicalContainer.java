package com.chemical.container;

import java.util.Map;

/**
 * A chemical container: a vessel or bottle that can hold substances.
 * Amounts are stored as mass (grams); volume is derived from density
 * (liquids/solids) or the ideal-gas molar volume (gases, 25 C / 1 atm).
 */
public interface IChemicalContainer
{
    /** Maximum total volume in millilitres. */
    int getCapacity();

    void setCapacity(int capacity);

    /** Map of substance id -> mass in grams. */
    Map<String, Double> getContents();

    /**
     * Adds grams of a substance. Returns the amount (grams) that did not fit.
     */
    double insert(String substanceId, double grams);

    /**
     * Removes up to grams of a substance. Returns the amount actually removed.
     */
    double extract(String substanceId, double grams);

    double getMass(String substanceId);

    /** Volume occupied by one substance in millilitres. */
    double getVolume(String substanceId);

    /** Total occupied volume in millilitres. */
    double getTotalVolume();

    /** Sum of every substance mass in the container, in grams. */
    default double getTotalMass()
    {
        double total = 0;
        for (double mass : getContents().values()) total += mass;
        return total;
    }

    /** Free capacity in millilitres. */
    default double getFreeVolume()
    {
        return getCapacity() - getTotalVolume();
    }

    /** True when no substance is present. */
    default boolean isEmpty()
    {
        return getContents().isEmpty();
    }

    void clear();

    /** Temperature in celsius. */
    double getTemperature();

    void setTemperature(double celsius);

    /** Whether the container seals gases inside (corked, stoppered, ...). */
    boolean isSealed();

    void setSealed(boolean sealed);

    /** Purity of one contained substance, 0..1 (1 = pure). */
    default double getPurity(String substanceId)
    {
        return 1.0;
    }

    /** Sets the purity of one contained substance (0..1). */
    default void setPurity(String substanceId, double purity)
    {
    }

    /** Concentration of one substance in the container, in g/L. */
    default double getConcentration(String substanceId)
    {
        double litres = getTotalVolume() / 1000.0;
        if (litres <= 1e-9) return 0;
        return getMass(substanceId) / litres;
    }

    /**
     * Whether a solid is currently dissolved in the solvent (hot solution).
     * Dissolved solids stay in the liquid phase until the solution cools.
     */
    default boolean isDissolved(String substanceId)
    {
        return false;
    }

    default void setDissolved(String substanceId, boolean dissolved)
    {
    }

    /**
     * Whether a solid was ground to a powder in a mortar. Ground solids
     * dissolve at room temperature instead of needing a hot solvent.
     */
    default boolean isGround(String substanceId)
    {
        return false;
    }

    default void setGround(String substanceId, boolean ground)
    {
    }

    /** Extra pressure applied by a compressor (kPa), added only when sealed. */
    default double getPressureBoostKpa()
    {
        return 0.0;
    }

    default void setPressureBoostKpa(double boostKpa)
    {
    }

    /** True when a mismatched joint makes the vessel leak (seal overridden). */
    default boolean isSealLeaking()
    {
        return false;
    }

    default void setSealLeaking(boolean leaking)
    {
    }
}
