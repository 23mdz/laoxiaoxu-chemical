package com.chemical.apparatus.flowsheet;

import com.chemical.api.Substance;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.IChemicalContainer;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Read-only {@link IChemicalContainer} view over a mol-based P3
 * {@link Inventory}, so the ODE adapter's derivative-only API can consume a
 * CSTR substep state without copying it into a game container.
 *
 * <p>Only the read accessors used by the rate evaluation are implemented;
 * mutating calls fail loudly rather than silently doing nothing. The view is
 * reused by the continuous-reaction adapter and re-bound to each substep
 * inventory (zero allocation in the hot path).</p>
 */
public final class InventoryContainerView implements IChemicalContainer
{
    /** Registered density fallback for gases (ideal gas at 25 C / 1 atm, mL/mol). */
    private static final double GAS_MOLAR_VOLUME_ML = Substance.GAS_MOLAR_VOLUME_ML;

    private Inventory inventory;

    public InventoryContainerView(Inventory inventory)
    {
        this.inventory = inventory;
    }

    public InventoryContainerView bind(Inventory target)
    {
        this.inventory = target;
        return this;
    }

    public Inventory inventory()
    {
        return inventory;
    }

    private Inventory require()
    {
        if (inventory == null) throw new IllegalStateException("inventory view is not bound");
        return inventory;
    }

    @Override
    public int getCapacity()
    {
        return Integer.MAX_VALUE;
    }

    @Override
    public void setCapacity(int capacity)
    {
        throw new UnsupportedOperationException("inventory view is read-only");
    }

    @Override
    public Map<String, Double> getContents()
    {
        LinkedHashMap<String, Double> grams = new LinkedHashMap<>();
        for (SpeciesId species : require().components())
        {
            double mass = getMass(species.value());
            if (mass > 0.0 && Double.isFinite(mass)) grams.put(species.value(), mass);
        }
        return grams;
    }

    @Override
    public double insert(String substanceId, double grams)
    {
        throw new UnsupportedOperationException("inventory view is read-only");
    }

    @Override
    public double extract(String substanceId, double grams)
    {
        throw new UnsupportedOperationException("inventory view is read-only");
    }

    @Override
    public double getMass(String substanceId)
    {
        double mol = require().amount(new SpeciesId(substanceId));
        if (!(mol > 0.0)) return 0.0;
        return mol * molarMass(substanceId);
    }

    @Override
    public double getVolume(String substanceId)
    {
        double grams = getMass(substanceId);
        if (grams <= 0.0) return 0.0;
        return volumeOf(substanceId, grams);
    }

    @Override
    public double getTotalVolume()
    {
        double total = 0.0;
        for (SpeciesId species : require().components())
        {
            double grams = getMass(species.value());
            if (grams <= 0.0) continue;
            double volume = volumeOf(species.value(), grams);
            if (Double.isFinite(volume) && volume > 0.0) total += volume;
        }
        return total;
    }

    @Override
    public void clear()
    {
        throw new UnsupportedOperationException("inventory view is read-only");
    }

    @Override
    public double getTemperature()
    {
        return require().temperatureK() - 273.15;
    }

    @Override
    public void setTemperature(double celsius)
    {
        throw new UnsupportedOperationException("inventory view is read-only");
    }

    @Override
    public boolean isSealed()
    {
        return true;
    }

    @Override
    public void setSealed(boolean sealed)
    {
        throw new UnsupportedOperationException("inventory view is read-only");
    }

    private static double molarMass(String substanceId)
    {
        double mass = SubstanceManager.getOrFallback(substanceId).molarMass();
        return mass > 1e-9 ? mass : 1.0;
    }

    private static double volumeOf(String substanceId, double grams)
    {
        Substance substance = SubstanceManager.getOrFallback(substanceId);
        if (substance.state() == com.chemical.api.SubstanceState.GAS)
            return grams / molarMass(substanceId) * GAS_MOLAR_VOLUME_ML;
        double density = substance.density();
        return density > 1e-9 ? grams / density : grams;
    }
}
