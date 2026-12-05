package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * One ideal cross-current liquid-liquid equilibrium stage under the explicit
 * tier-1 simplification that the two liquid phases are <strong>mutually
 * insoluble</strong>: the feed carrier and the solvent never leave their own
 * phase, no volume/density data are needed and the only distributed component is
 * one declared solute.
 *
 * <h2>Model</h2>
 * <p>With amounts in mol (or mol/s), solute-free carrier amount {@code C},
 * solute-free solvent amount {@code S}, total solute amount {@code n} and a
 * distribution coefficient {@code K = c_extract / c_raffinate} applied on the
 * solute-free mole basis,</p>
 * <pre>
 *   Y = n_solute_extract / S   (extract, solute-free basis)
 *   X = n_solute_raffinate / C (raffinate, solute-free basis)
 *   K = Y / X
 *   n = Y*S + X*C  =>  X = n / (C + K*S),  Y = K*X
 * </pre>
 * <p>so {@code n_extract = n*K*S/(C + K*S)} and
 * {@code n_raffinate = n*C/(C + K*S)}. The stage closes the solute and every
 * carrier/solvent component balance by construction. A stage with no solute is
 * a valid no-op (the phases simply pass through).</p>
 *
 * <p>This is a distribution-coefficient model: it cannot reproduce partial
 * miscibility, phase-density effects or a full activity-based LLE. Both
 * {@link DistributionCoefficientLleModel} and {@link ExtractorDevice} document
 * that limitation and this helper never pretends otherwise.</p>
 */
final class ImmiscibleStageEquilibrium
{
    private ImmiscibleStageEquilibrium()
    {
    }

    /** Result of one equilibrium stage; all amounts use the caller's basis (mol or mol/s). */
    record StageSplit(Map<SpeciesId, Double> extract,
                      Map<SpeciesId, Double> raffinate,
                      double soluteInExtract,
                      double soluteInRaffinate)
    {
        StageSplit
        {
            extract = Map.copyOf(extract);
            raffinate = Map.copyOf(raffinate);
            if (!Double.isFinite(soluteInExtract) || soluteInExtract < 0.0)
                throw new IllegalArgumentException("extracted solute amount must be finite and >= 0, got "
                        + soluteInExtract);
            if (!Double.isFinite(soluteInRaffinate) || soluteInRaffinate < 0.0)
                throw new IllegalArgumentException("raffinate solute amount must be finite and >= 0, got "
                        + soluteInRaffinate);
        }

        /** Fraction of the contacted solute that leaves in the extract, 0..1. */
        double extractedFraction()
        {
            double total = soluteInExtract + soluteInRaffinate;
            return total > 0.0 ? soluteInExtract / total : 0.0;
        }
    }

    /**
     * Contacts one feed amount vector with one solvent amount vector.
     *
     * @param solute                 the only component that distributes
     * @param feedAmounts            feed components (solute plus carrier); non-negative
     * @param solventAmounts         solvent components (solvent species, optionally already carrying solute)
     * @param distributionCoefficient {@code K = c_extract / c_raffinate} on the solute-free mole basis, > 0
     */
    static StageSplit split(SpeciesId solute,
                            Map<SpeciesId, Double> feedAmounts,
                            Map<SpeciesId, Double> solventAmounts,
                            double distributionCoefficient)
    {
        Objects.requireNonNull(solute, "solute");
        Objects.requireNonNull(feedAmounts, "feed amounts");
        Objects.requireNonNull(solventAmounts, "solvent amounts");
        if (!Double.isFinite(distributionCoefficient) || !(distributionCoefficient > 0.0))
            throw new IllegalArgumentException("distribution coefficient must be finite and > 0, got "
                    + distributionCoefficient);

        LinkedHashMap<SpeciesId, Double> feed = checkedCopy(feedAmounts, "feed");
        LinkedHashMap<SpeciesId, Double> solvent = checkedCopy(solventAmounts, "solvent");

        double carrierTotal = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : feed.entrySet())
        {
            if (!entry.getKey().equals(solute)) carrierTotal += entry.getValue();
        }
        double solventTotal = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : solvent.entrySet())
        {
            if (!entry.getKey().equals(solute)) solventTotal += entry.getValue();
        }
        if (!(carrierTotal > 0.0))
            throw new IllegalArgumentException("feed has no carrier component besides '" + solute
                    + "', so no raffinate phase exists");
        if (!(solventTotal > 0.0))
            throw new IllegalArgumentException("solvent stream has no solvent component besides '" + solute
                    + "', so no extract phase exists");

        double soluteTotal = amountOf(feed, solute) + amountOf(solvent, solute);
        LinkedHashMap<SpeciesId, Double> raffinate = new LinkedHashMap<>();
        LinkedHashMap<SpeciesId, Double> extract = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : feed.entrySet())
        {
            if (!entry.getKey().equals(solute) && entry.getValue() > 0.0)
                raffinate.put(entry.getKey(), entry.getValue());
        }
        for (Map.Entry<SpeciesId, Double> entry : solvent.entrySet())
        {
            if (!entry.getKey().equals(solute) && entry.getValue() > 0.0)
                extract.put(entry.getKey(), entry.getValue());
        }
        if (soluteTotal <= 0.0) return new StageSplit(extract, raffinate, 0.0, 0.0);

        double raffinateSolute = soluteTotal * carrierTotal / (carrierTotal + distributionCoefficient * solventTotal);
        double extractSolute = soluteTotal - raffinateSolute;
        if (raffinateSolute > 0.0) raffinate.put(solute, raffinateSolute);
        if (extractSolute > 0.0) extract.put(solute, extractSolute);
        return new StageSplit(extract, raffinate, extractSolute, raffinateSolute);
    }

    private static LinkedHashMap<SpeciesId, Double> checkedCopy(Map<SpeciesId, Double> amounts, String what)
    {
        LinkedHashMap<SpeciesId, Double> copy = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
        {
            SpeciesId species = Objects.requireNonNull(entry.getKey(), what + " species");
            Double value = entry.getValue();
            if (value == null || !Double.isFinite(value) || value < 0.0)
                throw new IllegalArgumentException(what + " amount of " + species
                        + " must be finite and >= 0, got " + value);
            copy.put(species, value);
        }
        return copy;
    }

    private static double amountOf(Map<SpeciesId, Double> amounts, SpeciesId species)
    {
        return amounts.getOrDefault(species, 0.0);
    }
}
