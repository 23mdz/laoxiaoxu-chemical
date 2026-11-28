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
        if (a == null || b == null || maxMl <= 0) return 0;
        double volumeA = liquidVolume(a);
        double volumeB = liquidVolume(b);
        double difference = volumeA - volumeB;
        if (Math.abs(difference) < 1e-6) return 0;
        IChemicalContainer source = difference > 0 ? a : b;
        IChemicalContainer target = difference > 0 ? b : a;
        double budget = Math.min(maxMl, Math.abs(difference) / 2.0);
        if (budget <= 1e-6) return 0;

        double moved = 0;
        for (String id : liquids(source))
        {
            if (budget - moved <= 1e-6) break;
            double grams = Math.min(gramsForMl(source, id, budget - moved), source.getMass(id));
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
        if (from == null || to == null || maxMl <= 0) return 0;
        double moved = 0;
        for (String id : liquids(from))
        {
            if (maxMl - moved <= 1e-6) break;
            double grams = Math.min(gramsForMl(from, id, maxMl - moved), from.getMass(id));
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
        if (a == null || b == null || maxGrams <= 0) return 0;
        List<String> gases = gases(a);
        gases.addAll(gases(b));
        double moved = 0;
        for (String id : gases)
        {
            if (moved >= maxGrams) break;
            double massA = a.getMass(id);
            double massB = b.getMass(id);
            double difference = massA - massB;
            if (Math.abs(difference) < 1e-9) continue;
            double budget = Math.min(maxGrams - moved, Math.abs(difference) / 2.0);
            if (budget <= 1e-9) continue;
            double got = difference > 0
                    ? move(a, b, id, budget)
                    : move(b, a, id, budget);
            moved += got;
        }
        return moved;
    }

    public static double liquidVolume(IChemicalContainer container)
    {
        double total = 0;
        for (String id : container.getContents().keySet())
        {
            if (container.getMass(id) <= 0) continue;
            if (com.chemical.chemistry.SubstanceManager.getOrFallback(id).state() != SubstanceState.LIQUID) continue;
            total += container.getVolume(id);
        }
        return total;
    }

    private static List<String> liquids(IChemicalContainer container)
    {
        List<String> ids = new ArrayList<>();
        for (String id : container.getContents().keySet())
        {
            if (container.getMass(id) <= 0) continue;
            if (com.chemical.chemistry.SubstanceManager.getOrFallback(id).state() == SubstanceState.LIQUID)
                ids.add(id);
        }
        return ids;
    }

    private static List<String> gases(IChemicalContainer container)
    {
        List<String> ids = new ArrayList<>();
        for (String id : container.getContents().keySet())
        {
            if (container.getMass(id) <= 0) continue;
            if (com.chemical.chemistry.SubstanceManager.getOrFallback(id).state() == SubstanceState.GAS)
                ids.add(id);
        }
        return ids;
    }

    private static double volumeOf(IChemicalContainer container, String id, double grams)
    {
        var substance = com.chemical.chemistry.SubstanceManager.getOrFallback(id);
        return substance.volumeOf(grams);
    }

    private static double gramsForMl(IChemicalContainer container, String id, double ml)
    {
        var substance = com.chemical.chemistry.SubstanceManager.getOrFallback(id);
        if (substance.state() == SubstanceState.GAS) return ml / substance.volumeOf(1.0);
        return ml * substance.density();
    }
}
