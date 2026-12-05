package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable binary liquid-activity dataset: one {@link BinaryPairData} per
 * unordered species pair plus the declared independent validation points.
 *
 * <p>No pair is invented. {@link #require(SpeciesId, SpeciesId)} fails with a
 * {@link MissingThermoDataException} naming the pair; callers that want an
 * explicit ideal approximation must do so in their own named API and say so in
 * a warning, never by silently returning gamma = 1 from the exact path.</p>
 */
public final class BinaryVleDataset
{
    /** Unordered pair key; both species must be supplied. */
    public record PairKey(SpeciesId first, SpeciesId second)
    {
        public PairKey
        {
            if (first == null || second == null) throw new IllegalArgumentException("pair species are required");
            if (first.equals(second)) throw new IllegalArgumentException("pair species must differ");
            if (first.value().compareTo(second.value()) > 0)
                throw new IllegalArgumentException("pair key must be canonical (first <= second)");
        }

        public static PairKey of(SpeciesId a, SpeciesId b)
        {
            if (a == null || b == null) throw new IllegalArgumentException("pair species are required");
            if (a.equals(b)) throw new IllegalArgumentException("pair species must differ");
            return a.value().compareTo(b.value()) <= 0 ? new PairKey(a, b) : new PairKey(b, a);
        }

        public String label()
        {
            return first.value() + "/" + second.value();
        }
    }

    /** Independent validation case declared next to the fitted parameters. */
    public record ValidationPoint(Kind kind,
                                  PairKey pair,
                                  double temperatureK,
                                  double pressurePa,
                                  Map<SpeciesId, Double> liquidMoleFractions,
                                  Map<SpeciesId, Double> vapourMoleFractions,
                                  double temperatureToleranceK,
                                  double compositionTolerance,
                                  String source,
                                  boolean independent,
                                  String note)
    {
        public enum Kind
        {
            AZEOTROPE,
            VLE_POINT
        }

        public ValidationPoint
        {
            if (kind == null) throw new IllegalArgumentException("validation kind is required");
            if (pair == null) throw new IllegalArgumentException("validation pair is required");
            if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
                throw new IllegalArgumentException("validation temperature must be finite and > 0 K");
            if (!Double.isFinite(pressurePa) || pressurePa <= 0.0)
                throw new IllegalArgumentException("validation pressure must be finite and > 0 Pa");
            liquidMoleFractions = immutableFractions(liquidMoleFractions, "validation liquid");
            vapourMoleFractions = immutableFractions(vapourMoleFractions, "validation vapour");
            if (!Double.isFinite(temperatureToleranceK) || temperatureToleranceK <= 0.0)
                throw new IllegalArgumentException("validation temperature tolerance must be > 0 K");
            if (!Double.isFinite(compositionTolerance) || compositionTolerance <= 0.0)
                throw new IllegalArgumentException("validation composition tolerance must be > 0");
            if (source == null || source.isBlank()) throw new IllegalArgumentException("validation source is required");
            note = note == null ? "" : note;
        }

        private static Map<SpeciesId, Double> immutableFractions(Map<SpeciesId, Double> input, String what)
        {
            if (input == null || input.isEmpty()) throw new IllegalArgumentException(what + " composition is required");
            Map<SpeciesId, Double> copy = new LinkedHashMap<>();
            for (Map.Entry<SpeciesId, Double> entry : input.entrySet())
            {
                if (entry.getKey() == null) throw new IllegalArgumentException(what + " composition has a null species");
                if (entry.getValue() == null || !Double.isFinite(entry.getValue()) || entry.getValue() < 0.0)
                    throw new IllegalArgumentException(what + " mole fraction for " + entry.getKey()
                            + " must be finite and >= 0");
                copy.put(entry.getKey(), entry.getValue());
            }
            double total = 0.0;
            for (double value : copy.values()) total += value;
            if (!(total > 0.0)) throw new IllegalArgumentException(what + " composition has no positive mole fraction");
            return Map.copyOf(copy);
        }
    }

    private final Map<PairKey, BinaryPairData> pairs;
    private final List<ValidationPoint> validationPoints;

    public BinaryVleDataset(Collection<BinaryPairData> pairs, Collection<ValidationPoint> validationPoints)
    {
        if (pairs == null) throw new IllegalArgumentException("binary pair data is required");
        Map<PairKey, BinaryPairData> byKey = new LinkedHashMap<>();
        for (BinaryPairData pair : pairs)
        {
            if (pair == null) throw new IllegalArgumentException("binary pair must not be null");
            PairKey key = PairKey.of(pair.first(), pair.second());
            BinaryPairData previous = byKey.put(key, pair);
            if (previous != null)
                throw new IllegalArgumentException("duplicate binary pair data for " + key.label());
        }
        this.pairs = Map.copyOf(byKey);
        List<ValidationPoint> points = new ArrayList<>();
        if (validationPoints != null)
        {
            for (ValidationPoint point : validationPoints)
            {
                if (point == null) throw new IllegalArgumentException("validation point must not be null");
                if (!byKey.containsKey(point.pair()))
                    throw new IllegalArgumentException("validation point references an undeclared pair "
                            + point.pair().label());
                points.add(point);
            }
        }
        this.validationPoints = List.copyOf(points);
        validateValidationCoverage();
    }

    private void validateValidationCoverage()
    {
        for (ValidationPoint point : validationPoints)
        {
            BinaryPairData pair = pairs.get(point.pair());
            if (!pair.covers(point.temperatureK()))
                throw new IllegalArgumentException("validation point temperature " + point.temperatureK()
                        + " K lies outside the declared range " + pair.validityRange() + " for "
                        + pair.pairLabel());
            Set<SpeciesId> pairSpecies = Set.of(point.pair().first(), point.pair().second());
            for (SpeciesId species : point.liquidMoleFractions().keySet())
                if (!pairSpecies.contains(species))
                    throw new IllegalArgumentException("validation liquid composition names foreign species " + species);
            for (SpeciesId species : point.vapourMoleFractions().keySet())
                if (!pairSpecies.contains(species))
                    throw new IllegalArgumentException("validation vapour composition names foreign species " + species);
        }
    }

    public Optional<BinaryPairData> find(SpeciesId a, SpeciesId b)
    {
        if (a == null || b == null || a.equals(b)) return Optional.empty();
        return Optional.ofNullable(pairs.get(PairKey.of(a, b)));
    }

    /**
     * Range-checked pair lookup. A missing pair is a hard failure: exact VLE
     * must not silently fall back to ideal mixing.
     */
    public BinaryPairData require(SpeciesId a, SpeciesId b)
    {
        if (a == null || b == null) throw new IllegalArgumentException("pair species are required");
        if (a.equals(b))
            throw new MissingThermoDataException("binary interaction data requested for identical species '"
                    + a.value() + "'; a pure component has no pair parameters");
        PairKey key = PairKey.of(a, b);
        BinaryPairData pair = pairs.get(key);
        if (pair == null)
            throw MissingThermoDataException.of(null, "binary NRTL parameters",
                    "no parameters for pair (" + key.label() + "); exact mode refuses to assume ideal mixing. "
                            + "Declared pairs: " + pairLabels());
        return pair;
    }

    public BinaryPairData requireCovering(SpeciesId a, SpeciesId b, double temperatureK)
    {
        BinaryPairData pair = require(a, b);
        if (!pair.covers(temperatureK))
            throw MissingThermoDataException.of(null, "binary NRTL parameters",
                    "T = " + temperatureK + " K is outside the declared range " + pair.validityRange()
                            + " for pair " + pair.pairLabel() + "; refusing to extrapolate");
        return pair;
    }

    /** Fails explicitly when any pair among the components has no declared data. */
    public void ensureCoverage(Collection<SpeciesId> components)
    {
        if (components == null || components.isEmpty())
            throw new IllegalArgumentException("component list is required");
        List<SpeciesId> list = new ArrayList<>(components);
        for (int i = 0; i < list.size(); i++)
            for (int j = i + 1; j < list.size(); j++)
                require(list.get(i), list.get(j));
    }

    public Collection<BinaryPairData> pairs()
    {
        return pairs.values();
    }

    public Optional<BinaryPairData> pair(SpeciesId a, SpeciesId b)
    {
        return find(a, b);
    }

    public List<ValidationPoint> validationPoints()
    {
        return validationPoints;
    }

    public List<ValidationPoint> independentValidationPoints()
    {
        List<ValidationPoint> independent = new ArrayList<>();
        for (ValidationPoint point : validationPoints)
            if (point.independent()) independent.add(point);
        return List.copyOf(independent);
    }

    public int size()
    {
        return pairs.size();
    }

    public String pairLabels()
    {
        List<String> labels = new ArrayList<>();
        for (PairKey key : pairs.keySet()) labels.add(key.label());
        return String.join(", ", labels);
    }
}
