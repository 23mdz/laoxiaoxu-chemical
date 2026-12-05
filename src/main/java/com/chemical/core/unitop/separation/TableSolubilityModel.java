package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Table-backed tier-1 {@link ThermoApi.SolubilityModel}: the measured
 * solute/solvent saturation table of {@link SolubilityDataset}, converted to
 * mole fraction with the tabulated molar masses.
 *
 * <h2>Lookup rules (explicit, never guessed)</h2>
 * <ul>
 *   <li>the solute must have a table for the solvent that is actually present:
 *       the solvent mixture must contain exactly one positive component besides
 *       the solute and it must equal the table solvent. A mixed solvent
 *       (water + ethanol, ...) has no data and returns empty;</li>
 *   <li>the temperature must be inside the declared validity range; outside it
 *       (and outside the measured point span) the result is empty. Nothing is
 *       clamped or extrapolated;</li>
 *   <li>the published g/100 g value is interpolated linearly in temperature
 *       between the two bracketing measured points and then converted with
 *       {@code x = (s/M_s) / (s/M_s + 100/M_w)}.</li>
 * </ul>
 */
public final class TableSolubilityModel implements ThermoApi.SolubilityModel
{
    private final SolubilityDataset dataset;

    public TableSolubilityModel(SolubilityDataset dataset)
    {
        this.dataset = Objects.requireNonNull(dataset, "solubility dataset");
    }

    /** Loads the bundled {@code data/chemical/properties/solubility/*.json} tables. */
    public static TableSolubilityModel loadBundled()
    {
        return new TableSolubilityModel(SolubilityDataLoader.loadBundled());
    }

    public SolubilityDataset dataset()
    {
        return dataset;
    }

    /** Solute-specific table for a pure solvent, when present. */
    public Optional<SolubilityDataset.Entry> entry(SpeciesId solute, SpeciesId solvent)
    {
        return dataset.find(solute, solvent);
    }

    @Override
    public OptionalDouble saturatedMoleFraction(SpeciesId solute,
                                                double temperatureK,
                                                Map<SpeciesId, Double> solventMoleFractions)
    {
        if (solute == null || solventMoleFractions == null) return OptionalDouble.empty();
        SpeciesId solvent = singleSolvent(solute, solventMoleFractions);
        if (solvent == null) return OptionalDouble.empty();
        Optional<SolubilityDataset.Entry> entry = dataset.find(solute, solvent);
        if (entry.isEmpty()) return OptionalDouble.empty();
        return entry.get().saturatedMoleFraction(temperatureK);
    }

    /**
     * The one positive solvent component of a mixture, or {@code null} when the
     * mixture is empty, contains the solute as its only component, or mixes
     * several solvents (no table covers a mixture).
     */
    private static SpeciesId singleSolvent(SpeciesId solute, Map<SpeciesId, Double> composition)
    {
        SpeciesId found = null;
        for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
        {
            SpeciesId species = entry.getKey();
            Double fraction = entry.getValue();
            if (species == null || fraction == null)
                throw new IllegalArgumentException("solvent composition must not contain null species or values");
            if (!Double.isFinite(fraction) || fraction < 0.0)
                throw new IllegalArgumentException(String.format(Locale.ROOT,
                        "solvent mole fraction of %s must be finite and >= 0, got %s", species, fraction));
            if (fraction == 0.0 || species.equals(solute)) continue;
            if (found != null && !found.equals(species)) return null;
            found = species;
        }
        return found;
    }

    /** Convenience for pure-solvent callers/tests. */
    public OptionalDouble saturatedMoleFractionInPureSolvent(SpeciesId solute, SpeciesId solvent,
                                                             double temperatureK)
    {
        if (solute == null || solvent == null) return OptionalDouble.empty();
        LinkedHashMap<SpeciesId, Double> composition = new LinkedHashMap<>();
        composition.put(solvent, 1.0);
        return saturatedMoleFraction(solute, temperatureK, composition);
    }
}
