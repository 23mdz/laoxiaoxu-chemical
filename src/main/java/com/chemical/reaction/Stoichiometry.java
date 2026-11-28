package com.chemical.reaction;

import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.IChemicalContainer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Stoichiometry of a reaction as written: grams are converted to moles with the
 * substance molar masses, a "batch" is one reaction as written, and the
 * limiting reagent decides how far a batch can run.
 *
 * <p>The JSON format keeps grams (mass conservation and the audit rely on it);
 * moles are derived here so the engine can work with reaction extents without
 * changing any content.</p>
 */
public record Stoichiometry(Map<String, Double> moles, Map<String, Double> ratio,
                            double batchExtentMol, String limiting)
{
    public static Stoichiometry of(Reaction reaction)
    {
        return of(reaction.inputs());
    }

    public static Stoichiometry of(List<Reaction.Amount> inputs)
    {
        Map<String, Double> moles = new LinkedHashMap<>();
        double min = Double.MAX_VALUE;
        for (Reaction.Amount input : inputs)
        {
            double molar = SubstanceManager.get(input.id())
                    .map(com.chemical.api.Substance::molarMass).orElse(0.0);
            if (molar <= 0 || input.grams() <= 0) continue;
            double value = input.grams() / molar;
            moles.put(input.id(), value);
            min = Math.min(min, value);
        }
        if (moles.isEmpty() || !Double.isFinite(min) || min <= 0)
            return new Stoichiometry(moles, Map.of(), 0.0, "");

        Map<String, Double> ratio = new LinkedHashMap<>();
        String limiting = "";
        for (var entry : moles.entrySet())
        {
            ratio.put(entry.getKey(), entry.getValue() / min);
            if (entry.getValue() == min && limiting.isEmpty()) limiting = entry.getKey();
        }
        return new Stoichiometry(moles, ratio, min, limiting);
    }

    /**
     * Extent (mol) available in the container for this stoichiometry, capped at
     * {@code maxBatches} reaction batches.
     */
    public double availableExtent(IChemicalContainer container, double maxBatches)
    {
        if (batchExtentMol <= 0 || ratio.isEmpty()) return 0;
        double extent = Double.MAX_VALUE;
        for (var entry : ratio.entrySet())
        {
            double availableMoles = container.getMass(entry.getKey())
                    / SubstanceManager.getOrFallback(entry.getKey()).molarMass();
            extent = Math.min(extent, availableMoles / entry.getValue());
        }
        if (!Double.isFinite(extent) || extent <= 0) return 0;
        return Math.min(extent, batchExtentMol * Math.max(0, maxBatches));
    }

    /** Moles of the substance in the container divided by its stoichiometric moles in one batch. */
    public double batchesOf(IChemicalContainer container, String substanceId)
    {
        Double stoichiometric = moles.get(substanceId);
        if (stoichiometric == null || stoichiometric <= 0) return 0;
        double available = container.getMass(substanceId)
                / SubstanceManager.getOrFallback(substanceId).molarMass();
        return available / stoichiometric;
    }

    /** Molar ratio of {@code substanceId} relative to the limiting reagent (1.0 = exactly stoichiometric). */
    public double molarRatio(IChemicalContainer container, String substanceId)
    {
        if (batchExtentMol <= 0 || ratio.isEmpty()) return 0;
        if (substanceId == null || substanceId.isEmpty())
            return batchesOf(container, limiting);
        return batchesOf(container, substanceId);
    }
}
