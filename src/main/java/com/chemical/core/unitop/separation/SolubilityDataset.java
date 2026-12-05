package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Immutable tier-1 solubility dataset: measured saturation values of one solute
 * in one solvent, with unit, validity range, molar masses and provenance.
 *
 * <p>Values are stored exactly as published ({@code g solute / 100 g solvent},
 * unit {@code g_solute_per_100g_solvent}); the molar masses are part of the data
 * and convert the published mass solubility to the mole fraction required by
 * {@link com.chemical.core.thermo.ThermoApi.SolubilityModel}. A missing or
 * out-of-range state is represented by {@link OptionalDouble#empty()}, never by
 * an interpolated/extrapolated guess.</p>
 */
public final class SolubilityDataset
{
    /** Published solubility unit accepted by this dataset. */
    public static final String UNIT_GRAMS_PER_100G_SOLVENT = "g_solute_per_100g_solvent";
    /** Molar mass unit accepted by this dataset. */
    public static final String UNIT_GRAMS_PER_MOL = "g/mol";

    /** One published (T, solubility) point. */
    public record Point(double temperatureK, double gramsPer100g)
    {
        public Point
        {
            if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
                throw new IllegalArgumentException("solubility temperature must be finite and > 0 K, got "
                        + temperatureK);
            if (!Double.isFinite(gramsPer100g) || !(gramsPer100g > 0.0))
                throw new IllegalArgumentException("solubility must be finite and > 0 g/100 g solvent, got "
                        + gramsPer100g);
        }
    }

    /** Molar mass with provenance; required to convert mass solubility to mole fraction. */
    public record MolarMass(double gramsPerMol, String unit, String source, double confidence, boolean estimate)
    {
        public MolarMass
        {
            if (!Double.isFinite(gramsPerMol) || !(gramsPerMol > 0.0))
                throw new IllegalArgumentException("molar mass must be finite and > 0 g/mol, got " + gramsPerMol);
            if (unit == null || unit.isBlank()) throw new IllegalArgumentException("molar mass unit is required");
            if (source == null || source.isBlank())
                throw new IllegalArgumentException("molar mass source is required");
            if (!(confidence >= 0.0 && confidence <= 1.0))
                throw new IllegalArgumentException("molar mass confidence must be within 0..1, got " + confidence);
        }
    }

    /** One solute/solvent table. */
    public record Entry(SpeciesId solute,
                        SpeciesId solvent,
                        List<Point> points,
                        MolarMass soluteMolarMass,
                        MolarMass solventMolarMass,
                        double validMinK,
                        double validMaxK,
                        String property,
                        String unit,
                        String source,
                        String uncertainty,
                        double confidence,
                        boolean estimate)
    {
        public Entry
        {
            Objects.requireNonNull(solute, "solute");
            Objects.requireNonNull(solvent, "solvent");
            if (solute.equals(solvent))
                throw new IllegalArgumentException("solute and solvent must be different species");
            if (points == null || points.size() < 3)
                throw new IllegalArgumentException("a solubility table needs at least three measured points");
            points = List.copyOf(points);
            for (int index = 0; index < points.size(); index++)
            {
                Point point = points.get(index);
                if (point == null) throw new IllegalArgumentException("solubility point must not be null");
                if (index > 0 && !(point.temperatureK() > points.get(index - 1).temperatureK()))
                    throw new IllegalArgumentException("solubility points must be strictly ascending in temperature");
            }
            Objects.requireNonNull(soluteMolarMass, "solute molar mass");
            Objects.requireNonNull(solventMolarMass, "solvent molar mass");
            if (!Double.isFinite(validMinK) || !Double.isFinite(validMaxK) || !(validMaxK > validMinK))
                throw new IllegalArgumentException("solubility validity range must be finite and ascending, got ["
                        + validMinK + ", " + validMaxK + "]");
            if (validMinK < points.get(0).temperatureK() - 1.0e-9
                    || validMaxK > points.get(points.size() - 1).temperatureK() + 1.0e-9)
                throw new IllegalArgumentException("the declared range [" + validMinK + ", " + validMaxK
                        + "] K must lie inside the measured point span ["
                        + points.get(0).temperatureK() + ", " + points.get(points.size() - 1).temperatureK()
                        + "] K; the table forbids extrapolation");
            if (property == null || property.isBlank())
                throw new IllegalArgumentException("solubility property name is required");
            if (!UNIT_GRAMS_PER_100G_SOLVENT.equals(unit))
                throw new IllegalArgumentException("solubility unit must be '" + UNIT_GRAMS_PER_100G_SOLVENT
                        + "', got '" + unit + "'");
            if (source == null || source.isBlank())
                throw new IllegalArgumentException("solubility source is required");
            if (uncertainty == null || uncertainty.isBlank())
                throw new IllegalArgumentException("solubility uncertainty is required");
            if (!(confidence >= 0.0 && confidence <= 1.0))
                throw new IllegalArgumentException("solubility confidence must be within 0..1, got " + confidence);
        }

        /**
         * Published solubility interpolated linearly in temperature between the
         * two bracketing measured points; empty outside the measured span.
         */
        public OptionalDouble gramsPer100gAt(double temperatureK)
        {
            if (!Double.isFinite(temperatureK) || temperatureK < validMinK || temperatureK > validMaxK)
                return OptionalDouble.empty();
            for (Point point : points)
            {
                if (temperatureK == point.temperatureK()) return OptionalDouble.of(point.gramsPer100g());
            }
            for (int index = 1; index < points.size(); index++)
            {
                Point lower = points.get(index - 1);
                Point upper = points.get(index);
                if (temperatureK > lower.temperatureK() && temperatureK < upper.temperatureK())
                {
                    double weight = (temperatureK - lower.temperatureK())
                            / (upper.temperatureK() - lower.temperatureK());
                    return OptionalDouble.of(lower.gramsPer100g()
                            + weight * (upper.gramsPer100g() - lower.gramsPer100g()));
                }
            }
            return OptionalDouble.empty();
        }

        /**
         * Saturated solute mole fraction in the solvent at {@code temperatureK}:
         * {@code x = n_solute / (n_solute + n_solvent)} with
         * {@code n_solute = s/M_solute} and {@code n_solvent = 100/M_solvent} from
         * the published g/100 g value.
         */
        public OptionalDouble saturatedMoleFraction(double temperatureK)
        {
            OptionalDouble grams = gramsPer100gAt(temperatureK);
            if (grams.isEmpty()) return OptionalDouble.empty();
            double soluteMoles = grams.getAsDouble() / soluteMolarMass.gramsPerMol();
            double solventMoles = 100.0 / solventMolarMass.gramsPerMol();
            double total = soluteMoles + solventMoles;
            if (!(total > 0.0)) return OptionalDouble.empty();
            double moleFraction = soluteMoles / total;
            if (!Double.isFinite(moleFraction) || !(moleFraction > 0.0) || !(moleFraction < 1.0))
                return OptionalDouble.empty();
            return OptionalDouble.of(moleFraction);
        }
    }

    /** Solute/solvent pair used as the lookup key. */
    private record Pair(SpeciesId solute, SpeciesId solvent)
    {
    }

    private final Map<Pair, Entry> entries;

    public SolubilityDataset(Collection<Entry> entries)
    {
        if (entries == null) throw new IllegalArgumentException("solubility entries are required");
        Map<Pair, Entry> indexed = new LinkedHashMap<>();
        for (Entry entry : entries)
        {
            if (entry == null) throw new IllegalArgumentException("solubility entry must not be null");
            Pair pair = new Pair(entry.solute(), entry.solvent());
            Entry previous = indexed.put(pair, entry);
            if (previous != null)
                throw new IllegalArgumentException("duplicate solubility table for solute '" + entry.solute()
                        + "' in solvent '" + entry.solvent() + "'");
        }
        this.entries = Map.copyOf(indexed);
    }

    public Optional<Entry> find(SpeciesId solute, SpeciesId solvent)
    {
        if (solute == null || solvent == null) return Optional.empty();
        return Optional.ofNullable(entries.get(new Pair(solute, solvent)));
    }

    public Collection<Entry> entries()
    {
        return entries.values();
    }

    public int size()
    {
        return entries.size();
    }

    public boolean isEmpty()
    {
        return entries.isEmpty();
    }
}
