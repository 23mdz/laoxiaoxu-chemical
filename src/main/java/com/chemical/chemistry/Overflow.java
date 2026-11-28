package com.chemical.chemistry;

import com.chemical.container.IChemicalContainer;

/**
 * Receiver overflow: how much of a liquid/gas does not fit in a receiving
 * vessel. Pure so it is unit-testable; the engine turns a non-zero result
 * into a diagnostic warning and a visible spill.
 */
public final class Overflow
{
    private Overflow()
    {
    }

    /** Grams of {@code id} that cannot fit in {@code receiver} (0 = all fits). */
    public static double amount(IChemicalContainer receiver, String id, double grams)
    {
        if (grams <= 0) return 0.0;
        var substance = SubstanceManager.get(id);
        if (substance.isEmpty()) return grams;
        double free = receiver.getFreeVolume();
        if (free <= 1e-6) return grams;
        double fits = Math.min(grams, free / substance.get().volumeOf(1.0));
        return Math.max(0.0, grams - fits);
    }
}
