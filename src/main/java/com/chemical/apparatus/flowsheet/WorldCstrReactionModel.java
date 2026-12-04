package com.chemical.apparatus.flowsheet;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.unitop.impl.CstrReactionModel;
import com.chemical.reaction.OdeReactionAdapter;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@link CstrReactionModel} adapter for the continuous stirred-tank reactor.
 *
 * <p>Every call evaluates the reaction <em>rates</em> at the supplied substep
 * state without advancing anything: it selects the eligible reactions with the
 * same registry/gating rules as the batch vessel (ODE kinetics, vessel flags,
 * temperature window, heat/stir/seal requirements, catalyst presence and
 * reversible product-side activation), then asks
 * {@link OdeReactionAdapter#ratesMolPerSecond} for the net species production
 * in mol/s. The compiled kernel is cached, so a substep costs one derivative
 * evaluation.</p>
 *
 * <p>Deliberate tier-2 limits (documented, not silent): the continuous reactor
 * has no aqueous speciation, so pH windows are not evaluated; input assay
 * gates are not applied (the CSTR feed composition is the world container's,
 * and its purities are not part of the mol-based flowsheet inventory). Pressure
 * conditions are evaluated from the ideal-gas holdup plus the compressor boost.</p>
 */
public final class WorldCstrReactionModel implements CstrReactionModel
{
    /** Vessel flags a CSTR supports. */
    private static final Set<String> SUPPORTED_FLAGS = Set.of("REACTOR", "MIXES");

    private final OdeReactionAdapter.KernelCache kernel = new OdeReactionAdapter.KernelCache();
    private final InventoryContainerView view = new InventoryContainerView(null);

    private boolean heated = true;
    private boolean stirred = true;
    private boolean sealed = true;
    private double pressureBoostKpa;
    private double lastTemperatureK;
    private List<Reaction> lastEligible = List.of();
    private Map<String, Double> lastRates = Map.of();
    private final Map<String, Double> metrics = new LinkedHashMap<>();

    /** CSTR is continuously heated only while its controller is enabled. */
    public void setHeated(boolean heated)
    {
        this.heated = heated;
    }

    public void setStirred(boolean stirred)
    {
        this.stirred = stirred;
    }

    public void setSealed(boolean sealed)
    {
        this.sealed = sealed;
    }

    public void setPressureBoostKpa(double pressureBoostKpa)
    {
        this.pressureBoostKpa = Math.max(0.0, pressureBoostKpa);
    }

    public List<Reaction> lastEligibleReactions()
    {
        return lastEligible;
    }

    public Map<String, Double> lastRatesMolPerSecond()
    {
        return lastRates;
    }

    public double lastTemperatureK()
    {
        return lastTemperatureK;
    }

    /** Human-readable reaction summary for the menu/diagnostics. */
    public Map<String, Double> metrics()
    {
        return metrics;
    }

    @Override
    public Map<SpeciesId, Double> react(double temperatureK, Inventory inventory, double dtSeconds)
    {
        lastTemperatureK = temperatureK;
        if (inventory == null || !(inventory.totalAmount() > 0.0) || !(temperatureK > 0.0))
        {
            lastEligible = List.of();
            lastRates = Map.of();
            metrics.clear();
            return Map.of();
        }
        view.bind(inventory);
        Map<String, Double> masses = view.getContents();
        List<Reaction> eligible = selectEligible(masses, temperatureK, inventory);
        lastEligible = eligible;
        if (eligible.isEmpty())
        {
            lastRates = Map.of();
            metrics.clear();
            return Map.of();
        }
        Map<String, Double> rates = OdeReactionAdapter.ratesMolPerSecond(
                view, eligible, temperatureK, pressureBoostKpa, kernel);
        lastRates = rates;

        metrics.clear();
        metrics.put("reactions", (double) eligible.size());
        double production = 0.0;
        double consumption = 0.0;
        for (double rate : rates.values())
        {
            if (rate > 0.0) production += rate;
            else consumption -= rate;
        }
        metrics.put("production_mol_s", production);
        metrics.put("consumption_mol_s", consumption);
        metrics.put("volume_l", view.getTotalVolume() / 1000.0);

        LinkedHashMap<SpeciesId, Double> result = new LinkedHashMap<>();
        for (Map.Entry<String, Double> entry : rates.entrySet())
            result.put(new SpeciesId(entry.getKey()), entry.getValue());
        return result;
    }

    /**
     * Candidate selection mirroring the batch engine gates (the batch method is
     * private): registry candidates by present species, environment flags,
     * temperature window, catalyst charge and forward/product-side presence.
     */
    private List<Reaction> selectEligible(Map<String, Double> masses, double temperatureK,
                                          Inventory inventory)
    {
        List<Reaction> eligible = new ArrayList<>();
        double pressureKpa = pressureKpa(inventory, temperatureK);
        double temperatureC = temperatureK - 273.15;
        for (Reaction reaction : ReactionRegistry.candidatesFor(masses.keySet()))
        {
            if (!OdeReactionAdapter.supports(reaction) || reaction.isOperation()) continue;
            if (!reaction.vesselFlags().isEmpty()
                    && !SUPPORTED_FLAGS.containsAll(reaction.vesselFlags())) continue;
            // the data temperature window is in degrees Celsius
            if (temperatureC < reaction.minTemperature() || temperatureC > reaction.maxTemperature())
                continue;
            if (reaction.requiresHeat() && !heated) continue;
            if (reaction.requiresStir() && !stirred) continue;
            if (reaction.requiresSealed() && !sealed) continue;
            Reaction.Condition condition = reaction.conditions();
            if (condition != null)
            {
                // no aqueous speciation in a mol-based CSTR: only the pressure
                // window can be evaluated here
                if (condition.minPressureKpa() > 0 || condition.maxPressureKpa() < Double.MAX_VALUE)
                {
                    if (pressureKpa < condition.minPressureKpa()
                            || pressureKpa > condition.maxPressureKpa()) continue;
                }
            }
            if (!reaction.forwardInputsPresent(masses) && !reaction.productSidePresent(masses))
                continue;
            boolean catalystsPresent = true;
            for (Reaction.Catalyst catalyst : reaction.catalystSpecs())
            {
                double threshold = Math.max(1e-9, catalyst.grams() * 0.01);
                if (masses.getOrDefault(catalyst.id(), 0.0) <= threshold)
                {
                    catalystsPresent = false;
                    break;
                }
            }
            if (catalystsPresent) eligible.add(reaction);
        }
        return eligible;
    }

    /** Ideal-gas pressure of the holdup plus the compressor boost, kPa. */
    private double pressureKpa(Inventory inventory, double temperatureK)
    {
        double volumeL = view.getTotalVolume() / 1000.0;
        if (!(volumeL > 1e-9)) return pressureBoostKpa;
        double gasMoles = 0.0;
        for (SpeciesId species : inventory.components())
        {
            if (com.chemical.chemistry.SubstanceManager.getOrFallback(species.value()).state()
                    == com.chemical.api.SubstanceState.GAS)
                gasMoles += Math.max(0.0, inventory.amount(species));
        }
        double ideal = gasMoles * com.chemical.ChemConstants.GAS_CONSTANT * temperatureK / volumeL;
        return Math.max(0.0, pressureBoostKpa) + ideal;
    }
}
