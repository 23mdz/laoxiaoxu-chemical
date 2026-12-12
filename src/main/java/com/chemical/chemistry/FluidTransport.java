package com.chemical.chemistry;

import com.chemical.api.SubstanceState;
import com.chemical.container.IChemicalContainer;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure fluid/gas transfer primitives used by the apparatus network (stage 2).
 * Liquids are volumes (mL); gases are moles/grams. Every method is
 * mass-conserving: whatever leaves one container is inserted into the other,
 * and any part that does not fit is returned to the source.
 *
 * <p>The network passes a reusable scratch id list into the hot methods so the
 * per-tick flow pass does not allocate a list per edge.</p>
 *
 * <p>Invariant: {@link #equalizeLiquid} and {@link #transferLiquid} allocate a
 * millilitre budget by each species' volume share of the source, not in map
 * iteration order. A 50/50 water/ethanol source therefore stays 50/50 after a
 * partial transfer, and reversing the key order cannot change the result.</p>
 */
public final class FluidTransport
{
    private FluidTransport()
    {
    }

    /** Moves up to {@code grams} of one substance; returns grams actually moved. */
    public static double move(IChemicalContainer from, IChemicalContainer to, String substanceId, double grams)
    {
        if (from == null || to == null || substanceId == null || grams <= 0) return 0;
        double available = Math.min(grams, from.getMass(substanceId));
        if (available <= 1e-9) return 0;
        double taken = from.extract(substanceId, available);
        if (taken <= 1e-9) return 0;
        double leftover = to.insert(substanceId, taken);
        if (leftover > 1e-9) from.insert(substanceId, leftover);
        return taken - leftover;
    }

    /**
     * Balances the liquid phase between two containers: the fuller one sends up
     * to {@code maxMl} per step towards the other. Returns millilitres moved.
     */
    public static double equalizeLiquid(IChemicalContainer a, IChemicalContainer b, double maxMl)
    {
        return equalizeLiquid(a, b, maxMl, new ArrayList<>(8));
    }

    /** Allocation-free variant of {@link #equalizeLiquid(IChemicalContainer, IChemicalContainer, double)}. */
    public static double equalizeLiquid(IChemicalContainer a, IChemicalContainer b, double maxMl,
                                        List<String> scratch)
    {
        if (a == null || b == null || maxMl <= 0) return 0;
        double volumeA = liquidVolume(a);
        double volumeB = liquidVolume(b);
        double difference = volumeA - volumeB;
        if (Math.abs(difference) < 1e-6) return 0;
        IChemicalContainer source = difference > 0 ? a : b;
        IChemicalContainer target = difference > 0 ? b : a;
        double sourceVolume = liquidVolume(source);
        double targetFree = target.getFreeVolume();
        double budget = Math.min(Math.min(maxMl, Math.abs(difference) / 2.0),
                Math.min(sourceVolume, targetFree));
        if (budget <= 1e-6 || sourceVolume <= 1e-6) return 0;

        // Move the same volume fraction of every species: composition is
        // conserved and map order cannot bias the transfer.
        double fraction = Math.min(1.0, budget / sourceVolume);
        double moved = 0;
        liquids(source, scratch);
        for (String id : scratch)
        {
            double grams = source.getMass(id) * fraction;
            if (grams <= 1e-9) continue;
            double got = move(source, target, id, grams);
            moved += volumeOf(source, id, got);
        }
        return moved;
    }

    /**
     * Moves up to {@code maxMl} of liquid from {@code from} to {@code to}
     * (one-way, mass-conserving). Returns millilitres moved.
     */
    public static double transferLiquid(IChemicalContainer from, IChemicalContainer to, double maxMl)
    {
        return transferLiquid(from, to, maxMl, new ArrayList<>(8));
    }

    /** Allocation-free variant of {@link #transferLiquid(IChemicalContainer, IChemicalContainer, double)}. */
    public static double transferLiquid(IChemicalContainer from, IChemicalContainer to, double maxMl,
                                        List<String> scratch)
    {
        if (from == null || to == null || maxMl <= 0) return 0;
        double sourceVolume = liquidVolume(from);
        double budget = Math.min(maxMl, Math.min(sourceVolume, to.getFreeVolume()));
        if (budget <= 1e-6 || sourceVolume <= 1e-6) return 0;

        // Proportional allocation by volume share (see class invariant).
        double fraction = Math.min(1.0, budget / sourceVolume);
        double moved = 0;
        liquids(from, scratch);
        for (String id : scratch)
        {
            double grams = from.getMass(id) * fraction;
            if (grams <= 1e-9) continue;
            double got = move(from, to, id, grams);
            moved += volumeOf(from, id, got);
        }
        return moved;
    }

    /**
     * Balances the gas phase between two containers by mass (approximating
     * partial-pressure equalisation). Returns grams moved.
     */
    public static double equalizeGas(IChemicalContainer a, IChemicalContainer b, double maxGrams)
    {
        return equalizeGas(a, b, maxGrams, new ArrayList<>(8));
    }

    /** Allocation-free variant of {@link #equalizeGas(IChemicalContainer, IChemicalContainer, double)}. */
    public static double equalizeGas(IChemicalContainer a, IChemicalContainer b, double maxGrams,
                                     List<String> scratch)
    {
        if (a == null || b == null || maxGrams <= 0) return 0;
        double moved = equalizeGasFrom(a, b, maxGrams, scratch);
        if (moved < maxGrams) moved += equalizeGasFrom(b, a, maxGrams - moved, scratch);
        return moved;
    }

    /** Moves half of every gas surplus of {@code from} over {@code to}. */
    private static double equalizeGasFrom(IChemicalContainer from, IChemicalContainer to,
                                          double budgetGrams, List<String> scratch)
    {
        double moved = 0;
        gases(from, scratch);
        for (String id : scratch)
        {
            if (moved >= budgetGrams) break;
            double difference = from.getMass(id) - to.getMass(id);
            if (difference <= 1e-9) continue;
            double budget = Math.min(budgetGrams - moved, difference / 2.0);
            if (budget <= 1e-9) continue;
            moved += move(from, to, id, budget);
        }
        return moved;
    }

    public static double liquidVolume(IChemicalContainer container)
    {
        double total = 0;
        for (String id : container.getContents().keySet())
        {
            if (container.getMass(id) <= 0) continue;
            if (SubstanceManager.getOrFallback(id).state() != SubstanceState.LIQUID) continue;
            total += container.getVolume(id);
        }
        return total;
    }

    private static void liquids(IChemicalContainer container, List<String> out)
    {
        out.clear();
        for (String id : container.getContents().keySet())
        {
            if (container.getMass(id) <= 0) continue;
            if (SubstanceManager.getOrFallback(id).state() == SubstanceState.LIQUID)
                out.add(id);
        }
    }

    private static void gases(IChemicalContainer container, List<String> out)
    {
        out.clear();
        for (String id : container.getContents().keySet())
        {
            if (container.getMass(id) <= 0) continue;
            if (SubstanceManager.getOrFallback(id).state() == SubstanceState.GAS)
                out.add(id);
        }
    }

    private static double volumeOf(IChemicalContainer container, String id, double grams)
    {
        var substance = SubstanceManager.getOrFallback(id);
        return substance.volumeOf(grams);
    }

    private static double gramsForMl(IChemicalContainer container, String id, double ml)
    {
        var substance = SubstanceManager.getOrFallback(id);
        if (substance.state() == SubstanceState.GAS) return ml / substance.volumeOf(1.0);
        return ml * substance.density();
    }
}
