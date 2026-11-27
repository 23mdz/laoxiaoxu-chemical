package com.chemical.chemistry;

import com.chemical.container.IChemicalContainer;

/**
 * Dilution / mixing safety, the way it is taught in the lab:
 * pouring concentrated acid into water is exothermic but safe; pouring
 * water into concentrated acid boils and splatters.
 */
public final class DilutionSafety
{
    /** Concentrated sulfuric acid is the reference here (assay >= 0.9). */
    public static final double CONCENTRATED = 0.9;

    private DilutionSafety()
    {
    }

    /** True when the operation is the dangerous "water into concentrated acid" direction. */
    public static boolean waterIntoConcentratedAcid(String incomingId, double incomingPurity,
                                                    IChemicalContainer target)
    {
        if (!"water".equals(incomingId)) return false;
        return concentratedAcidAssay(target, "sulfuric_acid") >= CONCENTRATED
                || concentratedAcidAssay(target, "nitric_acid") >= 0.6;
    }

    /** Temperature rise in celsius for adding the incoming substance to the target. */
    public static double heatDelta(String incomingId, double incomingPurity, IChemicalContainer target)
    {
        double delta = 0;
        boolean targetHasWater = target.getMass("water") > 0 || "water".equals(incomingId);

        if ("sulfuric_acid".equals(incomingId) && incomingPurity >= CONCENTRATED && targetHasWater)
            delta += 55;   // dilution of concentrated sulfuric acid
        if ("nitric_acid".equals(incomingId) && incomingPurity >= 0.6 && targetHasWater)
            delta += 20;
        if (waterIntoConcentratedAcid(incomingId, incomingPurity, target))
            delta += 110;  // boiling / splattering
        if ("sodium_hydroxide".equals(incomingId) && targetHasWater)
            delta += 25;   // dissolving lye is strongly exothermic
        return delta;
    }

    private static double concentratedAcidAssay(IChemicalContainer target, String acid)
    {
        return target.getMass(acid) > 0 ? target.getPurity(acid) : 0;
    }
}
