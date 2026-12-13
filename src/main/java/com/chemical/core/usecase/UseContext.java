package com.chemical.core.usecase;

import com.chemical.api.Substance;
import com.chemical.chemistry.FertilizerInference;
import com.chemical.chemistry.FormulaParser;
import com.chemical.core.effect.SarEngine;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Derived material properties that the use rules match against.
 *
 * <p>Built once per substance by {@link UseInference}; every field is a
 * read-only view of data that already exists elsewhere: the formula parser,
 * {@link FertilizerInference} (N/P/K), the combustion estimator (heat of
 * combustion), the SAR engine (drug dimensions), the solubility registry,
 * authored functional-group tags (structure) and the substance flags.</p>
 */
final class UseContext
{
    final Substance substance;
    final FormulaParser.Composition composition;
    final Set<String> groups;
    final Set<String> flags;
    final FertilizerInference.Profile fertiliser;
    final SarEngine.Assessment sar;

    final double nitrogenPercent;
    final double phosphorusPercent;
    final double potassiumPercent;
    final double totalNutrientPercent;

    /** Oxygen balance in percent; {@link UseInference#UNKNOWN_OB} when unknown. */
    final double oxygenBalancePercent;
    final boolean oxygenBalanceKnown;

    /** Estimated heat of combustion magnitude, kJ/mol; NaN when unknown. */
    final double deltaHcKjPerMol;
    final boolean deltaHcKnown;
    final boolean combustible;
    final String combustionSource;
    final String combustionReason;

    final int sarLevel;
    final boolean sarKnown;
    final boolean sarHandwritten;

    final boolean oxidizing;
    final boolean inert;
    final boolean polymer;
    final double colorSaturation;

    final double solubilityAt20;
    final boolean solubilityKnown;

    UseContext(Substance substance, FormulaParser.Composition composition,
               Set<String> groups, Set<String> flags,
               FertilizerInference.Profile fertiliser,
               UseInference.OxygenBalance oxygenBalance,
               double deltaHcKjPerMol, boolean deltaHcKnown, String combustionSource,
               String combustionReason, boolean combustible,
               SarEngine.Assessment sar, int sarLevel, boolean sarKnown, boolean sarHandwritten,
               boolean oxidizing, boolean inert, boolean polymer, double colorSaturation,
               double solubilityAt20, boolean solubilityKnown)
    {
        this.substance = substance;
        this.composition = composition;
        this.groups = groups == null ? Set.of() : Collections.unmodifiableSet(groups);
        this.flags = flags == null ? Set.of() : Collections.unmodifiableSet(flags);
        this.fertiliser = fertiliser;
        this.sar = sar;
        this.nitrogenPercent = fertiliser == null ? 0.0 : fertiliser.nitrogenPercent();
        this.phosphorusPercent = fertiliser == null ? 0.0 : fertiliser.phosphorusPercent();
        this.potassiumPercent = fertiliser == null ? 0.0 : fertiliser.potassiumPercent();
        this.totalNutrientPercent = fertiliser == null ? 0.0 : fertiliser.totalNutrientPercent();
        this.oxygenBalancePercent = oxygenBalance == null ? Double.NaN : oxygenBalance.percent();
        this.oxygenBalanceKnown = oxygenBalance != null && oxygenBalance.known();
        this.deltaHcKjPerMol = Double.isFinite(deltaHcKjPerMol) ? deltaHcKjPerMol : Double.NaN;
        this.deltaHcKnown = deltaHcKnown && Double.isFinite(this.deltaHcKjPerMol)
                && this.deltaHcKjPerMol > 0.0;
        this.combustionSource = combustionSource == null ? "" : combustionSource;
        this.combustionReason = combustionReason == null ? "" : combustionReason;
        this.combustible = combustible;
        this.sarLevel = sarLevel;
        this.sarKnown = sarKnown;
        this.sarHandwritten = sarHandwritten;
        this.oxidizing = oxidizing;
        this.inert = inert;
        this.polymer = polymer;
        this.colorSaturation = finiteUnit(colorSaturation);
        this.solubilityAt20 = Double.isFinite(solubilityAt20) ? solubilityAt20 : Double.NaN;
        this.solubilityKnown = solubilityKnown && Double.isFinite(this.solubilityAt20);
    }

    private static double finiteUnit(double value)
    {
        return Double.isFinite(value) ? Math.max(0.0, Math.min(1.0, value)) : 0.0;
    }

    /** Mass fraction (wt%) of one N/P/K nutrient; 0 for anything else. */
    double nutrientPercent(String element)
    {
        if (element == null) return 0.0;
        return switch (element.trim().toUpperCase(Locale.ROOT))
        {
            case "N" -> nitrogenPercent;
            case "P" -> phosphorusPercent;
            case "K" -> potassiumPercent;
            default -> 0.0;
        };
    }

    /** Parsed composition, or null when the formula could not be parsed. */
    FormulaParser.Composition composition()
    {
        return composition;
    }

    /** Lower-cased authored functional-group tags. */
    Set<String> groups()
    {
        return groups;
    }

    /** Lower-cased substance flags. */
    Set<String> flags()
    {
        return flags;
    }

    /** Case-insensitive helper for the rule predicates. */
    static Set<String> normalise(java.util.Collection<String> values)
    {
        if (values == null || values.isEmpty()) return Set.of();
        Set<String> result = new LinkedHashSet<>();
        for (String value : values)
            if (value != null && !value.isBlank()) result.add(value.trim().toLowerCase(Locale.ROOT));
        return result;
    }
}
