package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import com.chemical.core.thermo.impl.ThermoException;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * Mass-balance crystallisation model driven by an injected
 * {@link ThermoApi.SolubilityModel}.
 *
 * <h2>Model</h2>
 * <p>For a feed of {@code F} mol with solute mole fraction {@code z} at
 * temperature {@code T}, the solubility model gives the saturated solute mole
 * fraction {@code x_sat(T)} of the mother liquor. If {@code z <= x_sat} the feed
 * is unsaturated and nothing crystallises. Otherwise the crystallised amount
 * {@code C} follows from the two equations "the solid is pure solute" and "the
 * remaining liquid is saturated":</p>
 * <pre>
 *   n_solute - C = x_sat * (F - C)   =>   C = F * (z - x_sat) / (1 - x_sat)
 * </pre>
 * <p>The result is therefore always extensive in the feed amount and is never a
 * fixed split ratio: it changes with the feed composition, the temperature and
 * the solubility data. The solid/mother-liquor split is verified to close the
 * component balance.</p>
 *
 * <h2>Explicit limitations</h2>
 * <ul>
 *   <li>one declared solute crystallises; every other component (including other
 *       dissolved salts) stays in the mother liquor and is not allowed to
 *       co-crystallise;</li>
 *   <li>the solid is pure solute: no hydrate, solvate or inclusion formation and
 *       no crystal-size/kinetics model;</li>
 *   <li>the mother liquor is in equilibrium with the solid, i.e. the stage is an
 *       ideal equilibrium stage;</li>
 *   <li>missing or out-of-range solubility data raise
 *       {@link MissingThermoDataException} (a {@link ThermoException}); the
 *       caller must map that to its own diagnostic, never replace it by a
 *       default saturation value.</li>
 * </ul>
 */
public final class SolubilityCrystallizationModel implements ThermoApi.CrystallizationModel
{
    private static final double CLOSURE_TOLERANCE = 1.0e-12;

    private final ThermoApi.SolubilityModel solubilityModel;
    private final SpeciesId solute;

    public SolubilityCrystallizationModel(ThermoApi.SolubilityModel solubilityModel, SpeciesId solute)
    {
        this.solubilityModel = Objects.requireNonNull(solubilityModel, "solubility model");
        this.solute = Objects.requireNonNull(solute, "solute");
    }

    public ThermoApi.SolubilityModel solubilityModel()
    {
        return solubilityModel;
    }

    public SpeciesId solute()
    {
        return solute;
    }

    @Override
    public CrystallizationResult crystallize(Map<SpeciesId, Double> feedMoleFractions,
                                             double temperatureK,
                                             double pressurePa,
                                             double feedMoles)
    {
        Objects.requireNonNull(feedMoleFractions, "feed mole fractions");
        if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + temperatureK);
        if (!Double.isFinite(pressurePa) || !(pressurePa > 0.0))
            throw new IllegalArgumentException("pressure must be finite and > 0 Pa, got " + pressurePa);
        if (!Double.isFinite(feedMoles) || feedMoles < 0.0)
            throw new IllegalArgumentException("feed amount must be finite and >= 0 mol, got " + feedMoles);

        LinkedHashMap<SpeciesId, Double> amounts = amountsOf(feedMoleFractions, feedMoles);
        if (amounts.isEmpty() || feedMoles == 0.0)
            return new CrystallizationResult(Map.of(), Map.of());

        double soluteMoles = amounts.getOrDefault(solute, 0.0);
        double soluteFraction = soluteMoles / feedMoles;
        if (!(soluteMoles > 0.0) || !(soluteFraction > 0.0))
        {
            // Nothing of the declared solute is present: everything stays liquid.
            return new CrystallizationResult(Map.of(), withoutZeros(amounts));
        }

        LinkedHashMap<SpeciesId, Double> solventComposition = new LinkedHashMap<>();
        double solventTotal = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
        {
            if (entry.getKey().equals(solute) || entry.getValue() <= 0.0) continue;
            solventComposition.put(entry.getKey(), entry.getValue());
            solventTotal += entry.getValue();
        }
        if (!(solventTotal > 0.0))
            throw MissingThermoDataException.of(solute, "solubility",
                    "the feed has no solvent component besides the solute, so no saturated mole fraction "
                            + "is defined");
        for (Map.Entry<SpeciesId, Double> entry : solventComposition.entrySet())
            entry.setValue(entry.getValue() / solventTotal);

        OptionalDouble saturated = solubilityModel.saturatedMoleFraction(solute, temperatureK,
                solventComposition);
        if (saturated.isEmpty())
            throw MissingThermoDataException.of(solute, "solubility",
                    String.format(Locale.ROOT, "no table covers solute '%s' in solvent mixture %s at %.4f K; "
                                    + "refusing to extrapolate or to guess a saturation value",
                            solute, solventComposition.keySet(), temperatureK));
        double saturatedFraction = saturated.getAsDouble();
        if (!Double.isFinite(saturatedFraction) || !(saturatedFraction > 0.0) || !(saturatedFraction < 1.0))
            throw new ThermoException("solubility model returned an invalid saturated mole fraction "
                    + saturatedFraction + " for solute '" + solute + "' at " + temperatureK + " K");

        if (soluteFraction <= saturatedFraction)
            return new CrystallizationResult(Map.of(), withoutZeros(amounts));

        double crystallized = feedMoles * (soluteFraction - saturatedFraction)
                / (1.0 - saturatedFraction);
        if (crystallized > soluteMoles) crystallized = soluteMoles;
        if (crystallized < 0.0) crystallized = 0.0;
        if (!Double.isFinite(crystallized))
            throw new ThermoException("crystallisation balance produced a non-finite solid amount for solute '"
                    + solute + "'");

        LinkedHashMap<SpeciesId, Double> motherLiquor = new LinkedHashMap<>(amounts);
        motherLiquor.put(solute, soluteMoles - crystallized);
        motherLiquor = withoutZeros(motherLiquor);
        LinkedHashMap<SpeciesId, Double> solid = new LinkedHashMap<>();
        if (crystallized > 0.0) solid.put(solute, crystallized);

        verifyClosure(amounts, solid, motherLiquor, feedMoles);
        return new CrystallizationResult(solid, motherLiquor);
    }

    private static LinkedHashMap<SpeciesId, Double> amountsOf(Map<SpeciesId, Double> fractions,
                                                              double totalMoles)
    {
        double totalFractions = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : fractions.entrySet())
        {
            if (entry.getKey() == null)
                throw new IllegalArgumentException("feed composition contains a null species");
            Double value = entry.getValue();
            if (value == null || !Double.isFinite(value) || value < 0.0)
                throw new IllegalArgumentException("feed mole fraction of " + entry.getKey()
                        + " must be finite and >= 0, got " + value);
            totalFractions += value;
        }
        LinkedHashMap<SpeciesId, Double> amounts = new LinkedHashMap<>();
        if (!(totalFractions > 0.0)) return amounts;
        for (Map.Entry<SpeciesId, Double> entry : fractions.entrySet())
        {
            double amount = totalMoles * entry.getValue() / totalFractions;
            if (amount > 0.0) amounts.put(entry.getKey(), amount);
        }
        return amounts;
    }

    private static LinkedHashMap<SpeciesId, Double> withoutZeros(LinkedHashMap<SpeciesId, Double> amounts)
    {
        LinkedHashMap<SpeciesId, Double> filtered = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
        {
            if (entry.getValue() > 0.0) filtered.put(entry.getKey(), entry.getValue());
        }
        return filtered;
    }

    private static void verifyClosure(Map<SpeciesId, Double> feed,
                                      Map<SpeciesId, Double> solid,
                                      Map<SpeciesId, Double> motherLiquor,
                                      double feedMoles)
    {
        double tolerance = CLOSURE_TOLERANCE * Math.max(1.0, feedMoles);
        java.util.LinkedHashSet<SpeciesId> species = new java.util.LinkedHashSet<>(feed.keySet());
        species.addAll(solid.keySet());
        species.addAll(motherLiquor.keySet());
        for (SpeciesId component : species)
        {
            double input = feed.getOrDefault(component, 0.0);
            double output = solid.getOrDefault(component, 0.0) + motherLiquor.getOrDefault(component, 0.0);
            if (Math.abs(input - output) > tolerance)
                throw new ThermoException("crystallisation solid/mother-liquor balance is not closed for "
                        + component + ": in " + input + ", out " + output);
        }
    }
}
