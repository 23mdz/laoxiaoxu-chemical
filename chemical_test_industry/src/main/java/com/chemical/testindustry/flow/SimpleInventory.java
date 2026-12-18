package com.chemical.testindustry.flow;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;

import java.util.LinkedHashMap;
import java.util.List;

/**
 * Minimal pure-Java {@code Inventory} for the addon's own solver. It exists
 * only because Chemical exposes the stream/inventory contracts as interfaces
 * without a public implementation.
 */
public final class SimpleInventory implements Inventory
{
    /** Default temperature, K. */
    public static final double DEFAULT_TEMPERATURE_K = 298.15;
    /** Default pressure, Pa. */
    public static final double DEFAULT_PRESSURE_PA = 101_325.0;
    private static final double ZERO = 1.0e-15;

    private final LinkedHashMap<SpeciesId, Double> amounts = new LinkedHashMap<>();
    private double temperatureK = DEFAULT_TEMPERATURE_K;
    private double pressurePa = DEFAULT_PRESSURE_PA;
    private Phase phase = Phase.LIQUID;

    @Override
    public double amount(SpeciesId species)
    {
        if (species == null) throw new IllegalArgumentException("species");
        return amounts.getOrDefault(species, 0.0);
    }

    @Override
    public void add(SpeciesId species, double mol)
    {
        requireSpecies(species);
        if (!Double.isFinite(mol))
            throw new IllegalArgumentException("amount must be finite, got " + mol);
        double next = amounts.getOrDefault(species, 0.0) + mol;
        if (next < -1.0e-12)
            throw new IllegalArgumentException("inventory amount must not become negative: " + next);
        if (next <= ZERO) amounts.remove(species);
        else amounts.put(species, next);
    }

    @Override
    public double remove(SpeciesId species, double mol)
    {
        requireSpecies(species);
        if (!Double.isFinite(mol) || mol < 0.0)
            throw new IllegalArgumentException("amount must be finite and >= 0, got " + mol);
        double current = amounts.getOrDefault(species, 0.0);
        double removed = Math.min(current, mol);
        double next = current - removed;
        if (next <= ZERO) amounts.remove(species);
        else amounts.put(species, next);
        return removed;
    }

    @Override
    public void setAmount(SpeciesId species, double mol)
    {
        requireSpecies(species);
        if (!Double.isFinite(mol) || mol < 0.0)
            throw new IllegalArgumentException("amount must be finite and >= 0, got " + mol);
        if (mol <= ZERO) amounts.remove(species);
        else amounts.put(species, mol);
    }

    @Override
    public double totalAmount()
    {
        double total = 0.0;
        for (double amount : amounts.values()) total += amount;
        return total;
    }

    @Override
    public java.util.Collection<SpeciesId> components()
    {
        return List.copyOf(amounts.keySet());
    }

    @Override
    public double temperatureK()
    {
        return temperatureK;
    }

    @Override
    public void setTemperatureK(double kelvin)
    {
        if (!Double.isFinite(kelvin) || !(kelvin > 0.0))
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + kelvin);
        temperatureK = kelvin;
    }

    @Override
    public double pressurePa()
    {
        return pressurePa;
    }

    @Override
    public void setPressurePa(double pascals)
    {
        if (!Double.isFinite(pascals) || pascals < 0.0)
            throw new IllegalArgumentException("pressure must be finite and >= 0 Pa, got " + pascals);
        pressurePa = pascals;
    }

    @Override
    public Phase phase()
    {
        return phase;
    }

    @Override
    public void setPhase(Phase newPhase)
    {
        if (newPhase == null) throw new IllegalArgumentException("phase");
        phase = newPhase;
    }

    @Override
    public void clear()
    {
        amounts.clear();
    }

    private static void requireSpecies(SpeciesId species)
    {
        if (species == null) throw new IllegalArgumentException("species");
    }
}
