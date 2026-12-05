package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.MissingThermoDataException;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * Tier-1 simplified LLE: an explicit distribution-coefficient model, <strong>not
 * an activity-based liquid-liquid equilibrium</strong>.
 *
 * <h2>Explicit simplifications</h2>
 * <ul>
 *   <li>the two liquid phases are assumed mutually insoluble: every non-solute
 *       feed component is an inert carrier that stays in the raffinate and every
 *       non-solute solvent-stream component stays in the extract. No
 *       mutual-solubility, density or volume data are used, and a second
 *       distributing component is outside this model;</li>
 *   <li>only the one declared solute distributes;</li>
 *   <li>the distribution coefficient follows the van 't Hoff form
 *       {@code K(T) = K_ref * exp(-(dH/R) * (1/T - 1/T_ref))}, with the
 *       temperature range and provenance supplied by the caller. Outside that
 *       range {@link #distributionCoefficient} returns empty instead of
 *       extrapolating.</li>
 * </ul>
 *
 * <p>The frozen {@link ThermoApi.LleModel#split} signature carries only
 * compositions, not flow amounts. This implementation therefore interprets the
 * normalised feed and solvent compositions as <strong>one mole of each</strong>
 * (an equal-molar contact). A stage with a real solvent-to-feed ratio must use
 * {@link #distributionCoefficient} and do the balance itself;
 * {@link ExtractorDevice} does exactly that.</p>
 */
public final class DistributionCoefficientLleModel implements ThermoApi.LleModel
{
    /** Molar gas constant, J/(mol K); the only place the van 't Hoff exponent is formed. */
    public static final double GAS_CONSTANT_J_PER_MOL_K = 8.314462618;

    /** Formula string reported in documentation/diagnostics. */
    public static final String DISTRIBUTION_FORMULA = "K(T) = K_ref * exp(-(dH/R) * (1/T - 1/T_ref))";

    /** Lower limit used by the unbounded "explicit K" factory, K (effectively unbounded). */
    private static final double UNBOUNDED_MIN_K = 1.0e-9;

    private final SpeciesId solute;
    private final double referenceDistributionCoefficient;
    private final double referenceTemperatureK;
    private final double distributionEnthalpyJPerMol;
    private final double temperatureMinK;
    private final double temperatureMaxK;
    private final String source;
    private final double confidence;

    /**
     * @param solute               the only distributed component
     * @param distributionCoefficientAtReference K at {@code referenceTemperatureK}, must be > 0
     * @param referenceTemperatureK reference temperature for {@code K_ref}, K
     * @param distributionEnthalpyJPerMol dH for the solute leaving the carrier phase for the
     *                                    solvent phase, J/mol (negative = extraction is favoured
     *                                    at lower temperature); 0 gives a temperature-independent K
     * @param temperatureMinK      lower validity limit of the correlation, K
     * @param temperatureMaxK      upper validity limit of the correlation, K, may be +infinity
     * @param source               provenance string for diagnostics/documentation
     * @param confidence           0..1 author confidence in the correlation
     */
    public DistributionCoefficientLleModel(SpeciesId solute,
                                           double distributionCoefficientAtReference,
                                           double referenceTemperatureK,
                                           double distributionEnthalpyJPerMol,
                                           double temperatureMinK,
                                           double temperatureMaxK,
                                           String source,
                                           double confidence)
    {
        this.solute = Objects.requireNonNull(solute, "solute");
        if (!Double.isFinite(distributionCoefficientAtReference) || !(distributionCoefficientAtReference > 0.0))
            throw new IllegalArgumentException("K_ref must be finite and > 0, got "
                    + distributionCoefficientAtReference);
        if (!Double.isFinite(referenceTemperatureK) || !(referenceTemperatureK > 0.0))
            throw new IllegalArgumentException("reference temperature must be finite and > 0 K, got "
                    + referenceTemperatureK);
        if (!Double.isFinite(distributionEnthalpyJPerMol))
            throw new IllegalArgumentException("distribution enthalpy must be finite, got "
                    + distributionEnthalpyJPerMol);
        boolean unboundedAbove = temperatureMaxK == Double.POSITIVE_INFINITY;
        if (!Double.isFinite(temperatureMinK) || !(temperatureMinK > 0.0)
                || (!unboundedAbove && (!Double.isFinite(temperatureMaxK) || !(temperatureMaxK > temperatureMinK))))
            throw new IllegalArgumentException("temperature validity range must be positive, finite at the lower "
                    + "limit, ascending and finite or +infinity at the upper limit, got ["
                    + temperatureMinK + ", " + temperatureMaxK + "]");
        if (source == null || source.isBlank())
            throw new IllegalArgumentException("distribution coefficient source is required");
        if (!(confidence >= 0.0 && confidence <= 1.0))
            throw new IllegalArgumentException("confidence must be within 0..1, got " + confidence);
        this.referenceDistributionCoefficient = distributionCoefficientAtReference;
        this.referenceTemperatureK = referenceTemperatureK;
        this.distributionEnthalpyJPerMol = distributionEnthalpyJPerMol;
        this.temperatureMinK = temperatureMinK;
        this.temperatureMaxK = temperatureMaxK;
        this.source = source;
        this.confidence = confidence;
    }

    /**
     * Explicit temperature-independent distribution coefficient supplied directly
     * by the caller (the "explicit K" route of the P3.5 separation contract). No
     * temperature range is implied: the value is used at every temperature the
     * device asks for.
     */
    public static DistributionCoefficientLleModel constantK(SpeciesId solute, double distributionCoefficient)
    {
        return new DistributionCoefficientLleModel(solute, distributionCoefficient, 298.15, 0.0,
                UNBOUNDED_MIN_K, Double.POSITIVE_INFINITY,
                "explicit constant distribution coefficient supplied by the caller "
                        + "(tier-1 simplified LLE, no temperature dependence)", 1.0);
    }

    /** Temperature-dependent correlation from a caller-supplied van 't Hoff form. */
    public static DistributionCoefficientLleModel vanTHoff(SpeciesId solute,
                                                           double distributionCoefficientAtReference,
                                                           double referenceTemperatureK,
                                                           double distributionEnthalpyJPerMol,
                                                           double temperatureMinK,
                                                           double temperatureMaxK,
                                                           String source,
                                                           double confidence)
    {
        return new DistributionCoefficientLleModel(solute, distributionCoefficientAtReference,
                referenceTemperatureK, distributionEnthalpyJPerMol, temperatureMinK, temperatureMaxK,
                source, confidence);
    }

    public SpeciesId solute()
    {
        return solute;
    }

    public String source()
    {
        return source;
    }

    public double confidence()
    {
        return confidence;
    }

    public double temperatureMinK()
    {
        return temperatureMinK;
    }

    public double temperatureMaxK()
    {
        return temperatureMaxK;
    }

    @Override
    public OptionalDouble distributionCoefficient(SpeciesId solute, double temperatureK)
    {
        if (solute == null || !this.solute.equals(solute)) return OptionalDouble.empty();
        if (!Double.isFinite(temperatureK) || temperatureK < temperatureMinK || temperatureK > temperatureMaxK)
            return OptionalDouble.empty();
        double coefficient = referenceDistributionCoefficient * Math.exp(
                -(distributionEnthalpyJPerMol / GAS_CONSTANT_J_PER_MOL_K)
                        * (1.0 / temperatureK - 1.0 / referenceTemperatureK));
        if (!Double.isFinite(coefficient) || !(coefficient > 0.0)) return OptionalDouble.empty();
        return OptionalDouble.of(coefficient);
    }

    @Override
    public LleSplit split(Map<SpeciesId, Double> feedMoleFractions,
                          Map<SpeciesId, Double> solventMoleFractions,
                          double temperatureK,
                          double pressurePa)
    {
        Objects.requireNonNull(feedMoleFractions, "feed mole fractions");
        Objects.requireNonNull(solventMoleFractions, "solvent mole fractions");
        if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + temperatureK);
        if (!Double.isFinite(pressurePa) || !(pressurePa > 0.0))
            throw new IllegalArgumentException("pressure must be finite and > 0 Pa, got " + pressurePa);
        double coefficient = distributionCoefficient(solute, temperatureK).orElseThrow(() ->
                MissingThermoDataException.of(solute, "distribution coefficient",
                        String.format(Locale.ROOT, "no K(T) in the declared range [%.2f, %.2f] K for T = %.4f K; "
                                + "refusing to extrapolate", temperatureMinK, temperatureMaxK, temperatureK)));

        ImmiscibleStageEquilibrium.StageSplit split = ImmiscibleStageEquilibrium.split(
                solute, unitAmounts(feedMoleFractions, "feed"), unitAmounts(solventMoleFractions, "solvent"),
                coefficient);
        return new LleSplit(toMoleFractions(split.extract()), toMoleFractions(split.raffinate()));
    }

    /** Normalises a composition to one mole of total amount. */
    private static Map<SpeciesId, Double> unitAmounts(Map<SpeciesId, Double> composition, String what)
    {
        LinkedHashMap<SpeciesId, Double> amounts = new LinkedHashMap<>();
        double total = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
        {
            Double value = entry.getValue();
            if (entry.getKey() == null)
                throw new IllegalArgumentException(what + " composition contains a null species");
            if (value == null || !Double.isFinite(value) || value < 0.0)
                throw new IllegalArgumentException(what + " mole fraction of " + entry.getKey()
                        + " must be finite and >= 0, got " + value);
            total += value;
        }
        if (!(total > 0.0))
            throw new IllegalArgumentException(what + " composition must have a positive total, got " + total);
        for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
            amounts.put(entry.getKey(), entry.getValue() / total);
        return amounts;
    }

    private static Map<SpeciesId, Double> toMoleFractions(Map<SpeciesId, Double> amounts)
    {
        double total = 0.0;
        for (double amount : amounts.values()) total += amount;
        if (!(total > 0.0)) return Map.of();
        LinkedHashMap<SpeciesId, Double> fractions = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
        {
            if (entry.getValue() <= 0.0) continue;
            fractions.put(entry.getKey(), entry.getValue() / total);
        }
        return fractions;
    }
}
