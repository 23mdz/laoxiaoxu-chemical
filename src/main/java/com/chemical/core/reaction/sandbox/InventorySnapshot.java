package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Immutable inventory snapshot: species amounts (in moles) at one instant.
 *
 * <p>Only positive amounts are kept; zero entries are dropped and negative or
 * non-finite amounts are rejected, because a reaction network must never
 * invent or silently clamp matter. Species are sorted by id so candidate
 * enumeration is deterministic regardless of the map order handed in.</p>
 */
public record InventorySnapshot(Map<SpeciesId, Double> amounts)
{
    public InventorySnapshot
    {
        if (amounts == null)
            throw new IllegalArgumentException("inventory amounts are required");
        Map<SpeciesId, Double> normalized = new TreeMap<>(Comparator.comparing(SpeciesId::value));
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
        {
            SpeciesId species = entry.getKey();
            if (species == null)
                throw new IllegalArgumentException("inventory species id is required");
            Double amount = entry.getValue();
            if (amount == null || !Double.isFinite(amount) || amount < 0.0)
                throw new IllegalArgumentException("invalid inventory amount for " + species + ": " + amount);
            if (amount > 0.0) normalized.put(species, amount);
        }
        amounts = Collections.unmodifiableMap(normalized);
    }

    public static InventorySnapshot empty()
    {
        return new InventorySnapshot(Map.of());
    }

    public static InventorySnapshot of(Map<SpeciesId, Double> amounts)
    {
        return new InventorySnapshot(amounts);
    }

    /** Amount of one species; zero when it is absent. */
    public double amount(SpeciesId species)
    {
        if (species == null)
            throw new IllegalArgumentException("species id is required");
        return amounts.getOrDefault(species, 0.0);
    }

    /** Present species in deterministic id order. */
    public List<SpeciesId> species()
    {
        return List.copyOf(amounts.keySet());
    }

    public boolean isEmpty()
    {
        return amounts.isEmpty();
    }

    public int size()
    {
        return amounts.size();
    }
}
