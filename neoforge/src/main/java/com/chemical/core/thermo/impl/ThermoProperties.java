package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable tier-1 property repository. A missing species is represented by
 * absence ({@link #find(SpeciesId)} empty), never by a placeholder record.
 */
public final class ThermoProperties
{
    private final Map<SpeciesId, ThermoPropertyData> byId;

    public ThermoProperties(Collection<ThermoPropertyData> data)
    {
        if (data == null) throw new IllegalArgumentException("thermo data is required");
        Map<SpeciesId, ThermoPropertyData> map = new LinkedHashMap<>();
        for (ThermoPropertyData entry : data)
        {
            if (entry == null) throw new IllegalArgumentException("thermo data entry must not be null");
            ThermoPropertyData previous = map.put(entry.species(), entry);
            if (previous != null)
                throw new IllegalArgumentException("duplicate thermo data for species '" + entry.species().value() + "'");
        }
        this.byId = Map.copyOf(map);
    }

    /** Loads the bundled dataset from {@code data/chemical/properties/*.json}. */
    public static ThermoProperties loadBundled()
    {
        return ThermoDataLoader.loadBundled();
    }

    public Optional<ThermoPropertyData> find(SpeciesId species)
    {
        if (species == null) return Optional.empty();
        return Optional.ofNullable(byId.get(species));
    }

    public ThermoPropertyData require(SpeciesId species)
    {
        if (species == null) throw new IllegalArgumentException("species is required");
        ThermoPropertyData data = byId.get(species);
        if (data == null)
            throw MissingThermoDataException.of(species, "tier-1 property set",
                    "species is not in the loaded dataset " + byId.keySet());
        return data;
    }

    public Collection<SpeciesId> ids()
    {
        return byId.keySet();
    }

    public Set<SpeciesId> species()
    {
        return byId.keySet();
    }

    public int size()
    {
        return byId.size();
    }

    public boolean isEmpty()
    {
        return byId.isEmpty();
    }
}
