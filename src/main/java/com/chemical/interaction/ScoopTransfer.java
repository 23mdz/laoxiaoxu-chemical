package com.chemical.interaction;

import com.chemical.chemistry.FluidTransport;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.IChemicalContainer;

import java.util.ArrayList;
import java.util.Map;

/**
 * The scoop-out half of the V2.4 precise amount chooser: a mass-conserving
 * transfer of at most {@code maxMl} millilitres out of a vessel into a held
 * container.
 *
 * <p>The moved amount is taken from every substance in proportion to the
 * volume it occupies in the source, so a mixture arrives with the same
 * composition instead of being fractionated. Whatever a substance carries
 * (assay / purity, the mortar "ground" flag, a dissolved solid and the
 * temperature) travels with the material; the source never keeps more than it
 * had and nothing is duplicated.</p>
 */
public final class ScoopTransfer
{
    private ScoopTransfer()
    {
    }

    /**
     * Moves up to {@code maxMl} millilitres from {@code source} to
     * {@code target}, clamped to the source volume and the target's free
     * capacity. Returns the millilitres actually moved.
     */
    public static double scoop(IChemicalContainer source, IChemicalContainer target, double maxMl)
    {
        if (source == null || target == null || source == target) return 0;
        if (!(maxMl > 1e-6)) return 0;
        double sourceMl = source.getTotalVolume();
        if (sourceMl <= 1e-9) return 0;
        double budgetMl = Math.min(maxMl, Math.min(sourceMl, target.getFreeVolume()));
        if (budgetMl <= 1e-6) return 0;

        double sourceTemp = source.getTemperature();
        double targetMlBefore = target.getTotalVolume();
        double targetTemp = target.getTemperature();
        double fraction = Math.min(1.0, budgetMl / sourceMl);
        double remainingMl = budgetMl;
        double movedMl = 0;

        for (Map.Entry<String, Double> entry
                : new ArrayList<>(source.getContents().entrySet()))
        {
            if (remainingMl <= 1e-9) break;
            String id = entry.getKey();
            double perGram = SubstanceManager.getOrFallback(id).volumeOf(1.0);
            if (perGram <= 1e-12) continue;
            double availableMl = entry.getValue() * perGram;
            double takeMl = Math.min(availableMl * fraction, remainingMl);
            if (takeMl <= 1e-9) continue;
            double grams = takeMl / perGram;

            // read the carried properties before extract() drops them when the
            // source runs empty; the target's own assay is also needed before
            // insert() mixes the incoming (assumed pure) material
            double purity = source.getPurity(id);
            boolean ground = source.isGround(id);
            boolean dissolved = source.isDissolved(id);
            double existing = target.getMass(id);
            double existingPurity = existing > 0 ? target.getPurity(id) : purity;

            double got = FluidTransport.move(source, target, id, grams);
            if (got <= 1e-9) continue;
            double total = existing + got;
            if (total > 1e-12)
            {
                double mixedPurity = (existingPurity * existing + purity * got) / total;
                if (Math.abs(mixedPurity - target.getPurity(id)) > 1e-9)
                    target.setPurity(id, mixedPurity);
            }
            if (ground) target.setGround(id, true);
            if (dissolved) target.setDissolved(id, true);

            double gotMl = got * perGram;
            movedMl += gotMl;
            remainingMl -= gotMl;
        }
        if (movedMl <= 1e-6) return 0;

        // an empty receiver arrives at the source temperature; mixing into
        // material already in the container averages by volume
        if (targetMlBefore <= 1e-9)
            target.setTemperature(sourceTemp);
        else
            target.setTemperature((targetTemp * targetMlBefore + sourceTemp * movedMl)
                    / (targetMlBefore + movedMl));
        return movedMl;
    }
}
