package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Generic competitive Langmuir adsorption model for gas separation.
 *
 * <p>For one equilibrium stage the adsorbed loading of component {@code i} is</p>
 *
 * <pre>{@code
 * q_i = qmax * b_i * p_i / (1 + sum_j b_j * p_j)     [mol/kg]
 * }</pre>
 *
 * <p>where {@code qmax} is the saturation capacity (mol/kg), {@code b_i} the
 * Langmuir affinity (Pa^-1) and {@code p_i = x_i * P} the feed-side partial
 * pressure (Pa). The model evaluates that stage at the feed partial pressures,
 * caps each component at the moles actually available, and reports the
 * remaining gas inventory. It is deliberately not a multi-stage/PSA simulator:
 * one call is one equilibrium stage.</p>
 *
 * <p>Selectivity is computed from the result, never hard-coded:
 * {@code selectivity_i = (adsorbed fraction_i) / (remaining gas fraction_i)}.
 * It therefore responds to both affinity and pressure/mass through the
 * Langmuir denominator. A component absent from either phase has selectivity
 * {@code 0} because the ratio is undefined.</p>
 *
 * <p>Regeneration energy is the generic isothermal desorption work scale
 * {@code n_ads * R * T} (no heat-of-adsorption data exists in this core model);
 * callers that have a measured heat of adsorption must replace this estimate
 * instead of treating it as a thermal duty.</p>
 */
public final class GasSeparationModel
{
    public static final double GAS_CONSTANT_J_PER_MOL_K = 8.314462618;

    /** Tolerance for the feed mole-fraction sum. */
    private static final double COMPOSITION_TOLERANCE = 1.0e-6;

    private GasSeparationModel()
    {
    }

    /**
     * Feed state.
     *
     * @param moleFractions dry mole fractions, each >= 0 and summing to 1
     * @param totalMoles    total feed amount, mol (> 0)
     * @param temperatureK  adsorber temperature, K (> 0)
     */
    public record Feed(Map<SpeciesId, Double> moleFractions, double totalMoles, double temperatureK)
    {
        public Feed
        {
            if (moleFractions == null || moleFractions.isEmpty())
                throw new IllegalArgumentException("feed composition is required");
            Map<SpeciesId, Double> copy = new LinkedHashMap<>();
            double sum = 0.0;
            boolean positive = false;
            for (Map.Entry<SpeciesId, Double> entry : moleFractions.entrySet())
            {
                if (entry.getKey() == null)
                    throw new IllegalArgumentException("feed component id is required");
                Double fraction = entry.getValue();
                if (fraction == null || !Double.isFinite(fraction) || fraction < 0.0)
                    throw new IllegalArgumentException("invalid feed mole fraction for "
                            + entry.getKey() + ": " + fraction);
                copy.put(entry.getKey(), fraction);
                sum += fraction;
                if (fraction > 0.0) positive = true;
            }
            if (!positive)
                throw new IllegalArgumentException("feed composition must contain a positive fraction");
            if (Math.abs(sum - 1.0) > COMPOSITION_TOLERANCE)
                throw new IllegalArgumentException("feed mole fractions must sum to 1, got " + sum);
            if (!Double.isFinite(totalMoles) || totalMoles <= 0.0)
                throw new IllegalArgumentException("feed totalMoles must be finite and > 0, got " + totalMoles);
            if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
                throw new IllegalArgumentException("temperatureK must be finite and > 0, got " + temperatureK);
            moleFractions = Collections.unmodifiableMap(copy);
        }
    }

    /**
     * Adsorbent parameters.
     *
     * @param qmaxMolPerKg     saturation capacity, mol/kg (> 0)
     * @param affinityPaInverse Langmuir affinity {@code b_i}, Pa^-1 (>= 0);
     *                           a missing component has zero affinity
     */
    public record Adsorbent(double qmaxMolPerKg, Map<SpeciesId, Double> affinityPaInverse)
    {
        public Adsorbent
        {
            if (!Double.isFinite(qmaxMolPerKg) || qmaxMolPerKg <= 0.0)
                throw new IllegalArgumentException("qmaxMolPerKg must be finite and > 0, got " + qmaxMolPerKg);
            if (affinityPaInverse == null)
                throw new IllegalArgumentException("affinity map is required (use Map.of() for none)");
            Map<SpeciesId, Double> copy = new LinkedHashMap<>();
            for (Map.Entry<SpeciesId, Double> entry : affinityPaInverse.entrySet())
            {
                if (entry.getKey() == null)
                    throw new IllegalArgumentException("affinity component id is required");
                Double affinity = entry.getValue();
                if (affinity == null || !Double.isFinite(affinity) || affinity < 0.0)
                    throw new IllegalArgumentException("invalid Langmuir affinity for "
                            + entry.getKey() + ": " + affinity);
                copy.put(entry.getKey(), affinity);
            }
            affinityPaInverse = Collections.unmodifiableMap(copy);
        }

        /** Affinity of one component; 0 when the adsorbent has none. */
        public double affinity(SpeciesId species)
        {
            return affinityPaInverse.getOrDefault(species, 0.0);
        }
    }

    /**
     * One equilibrium-stage result.
     *
     * @param adsorbedMol       adsorbed amount per component, mol
     * @param gasMol            remaining gas amount per component, mol
     * @param gasMoleFractions  remaining gas phase composition
     * @param selectivity       adsorbed/gas enrichment per component
     * @param saturation        total loading / (qmax * mass), 0..1
     * @param regenerationEnergyJ estimated desorption work {@code n_ads * R * T}, J
     */
    public record Result(
            Map<SpeciesId, Double> adsorbedMol,
            Map<SpeciesId, Double> gasMol,
            Map<SpeciesId, Double> gasMoleFractions,
            Map<SpeciesId, Double> selectivity,
            double saturation,
            double regenerationEnergyJ)
    {
        public Result
        {
            adsorbedMol = amounts("adsorbedMol", adsorbedMol);
            gasMol = amounts("gasMol", gasMol);
            gasMoleFractions = amounts("gasMoleFractions", gasMoleFractions);
            selectivity = amounts("selectivity", selectivity);
            if (!Double.isFinite(saturation))
                throw new IllegalArgumentException("saturation must be finite");
            saturation = Math.max(0.0, Math.min(1.0, saturation));
            if (!Double.isFinite(regenerationEnergyJ) || regenerationEnergyJ < 0.0)
                throw new IllegalArgumentException("regenerationEnergyJ must be finite and >= 0, got "
                        + regenerationEnergyJ);
        }

        private static Map<SpeciesId, Double> amounts(String label, Map<SpeciesId, Double> values)
        {
            if (values == null)
                throw new IllegalArgumentException(label + " map is required");
            Map<SpeciesId, Double> copy = new LinkedHashMap<>();
            for (Map.Entry<SpeciesId, Double> entry : values.entrySet())
            {
                if (entry.getKey() == null)
                    throw new IllegalArgumentException(label + " species id is required");
                Double amount = entry.getValue();
                if (amount == null || !Double.isFinite(amount) || amount < 0.0)
                    throw new IllegalArgumentException("invalid " + label + " amount for "
                            + entry.getKey() + ": " + amount);
                if (amount > 0.0) copy.put(entry.getKey(), amount);
            }
            return Collections.unmodifiableMap(copy);
        }
    }

    /**
     * Evaluates one equilibrium adsorption stage.
     *
     * @param feed             feed composition, total moles and temperature
     * @param totalPressurePa  total pressure, Pa (> 0)
     * @param adsorbent        Langmuir capacity and affinities
     * @param adsorbentMassKg  adsorbent mass, kg (> 0)
     */
    public static Result separate(Feed feed, double totalPressurePa, Adsorbent adsorbent,
                                  double adsorbentMassKg)
    {
        if (feed == null)
            throw new IllegalArgumentException("feed is required");
        if (adsorbent == null)
            throw new IllegalArgumentException("adsorbent is required");
        if (!Double.isFinite(totalPressurePa) || totalPressurePa <= 0.0)
            throw new IllegalArgumentException("totalPressurePa must be finite and > 0, got "
                    + totalPressurePa);
        if (!Double.isFinite(adsorbentMassKg) || adsorbentMassKg <= 0.0)
            throw new IllegalArgumentException("adsorbentMassKg must be finite and > 0, got "
                    + adsorbentMassKg);

        Map<SpeciesId, Double> partialPressures = new LinkedHashMap<>();
        double denominator = 1.0;
        for (Map.Entry<SpeciesId, Double> entry : feed.moleFractions().entrySet())
        {
            double partialPressure = entry.getValue() * totalPressurePa;
            partialPressures.put(entry.getKey(), partialPressure);
            denominator += adsorbent.affinity(entry.getKey()) * partialPressure;
        }

        Map<SpeciesId, Double> adsorbed = new LinkedHashMap<>();
        Map<SpeciesId, Double> gas = new LinkedHashMap<>();
        double totalAdsorbed = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : feed.moleFractions().entrySet())
        {
            SpeciesId species = entry.getKey();
            double feedMoles = entry.getValue() * feed.totalMoles();
            double partialPressure = partialPressures.get(species);
            double capacityMol = adsorbent.qmaxMolPerKg() * adsorbentMassKg
                    * adsorbent.affinity(species) * partialPressure / denominator;
            double taken = Math.min(feedMoles, capacityMol);
            if (!(taken > 0.0)) taken = 0.0;
            adsorbed.put(species, taken);
            gas.put(species, Math.max(0.0, feedMoles - taken));
            totalAdsorbed += taken;
        }

        double totalGas = feed.totalMoles() - totalAdsorbed;
        if (totalGas < 0.0 && totalGas > -1.0e-12) totalGas = 0.0;
        Map<SpeciesId, Double> gasFractions = new LinkedHashMap<>();
        Map<SpeciesId, Double> selectivity = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : feed.moleFractions().entrySet())
        {
            SpeciesId species = entry.getKey();
            double gasMoles = gas.get(species);
            gasFractions.put(species, totalGas > 0.0 ? gasMoles / totalGas : 0.0);
            double fractionAdsorbed = totalAdsorbed > 0.0 ? adsorbed.get(species) / totalAdsorbed : 0.0;
            double fractionGas = totalGas > 0.0 ? gasMoles / totalGas : 0.0;
            selectivity.put(species,
                    fractionAdsorbed > 0.0 && fractionGas > 0.0 ? fractionAdsorbed / fractionGas : 0.0);
        }

        double saturation = totalAdsorbed
                / (adsorbent.qmaxMolPerKg() * adsorbentMassKg);
        double regenerationEnergyJ = totalAdsorbed * GAS_CONSTANT_J_PER_MOL_K * feed.temperatureK();
        return new Result(adsorbed, gas, gasFractions, selectivity, saturation, regenerationEnergyJ);
    }
}
