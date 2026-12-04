package com.chemical.core.species.impl;

import com.chemical.core.species.SpeciesApi.SpeciesCatalog;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Immutable, read-only {@link com.chemical.core.species.SpeciesApi.SpeciesCatalog}
 * backed by an explicitly supplied list of descriptors.
 *
 * <p>Pure Java: the data-loading layer maps legacy substance JSON (or any other
 * source) to {@link SpeciesDescriptor}s and hands them over here. Unknown ids
 * resolve to an empty {@link Optional}; duplicates and structurally broken
 * graphs are rejected instead of being silently accepted.</p>
 */
public final class DataSpeciesCatalog implements SpeciesCatalog
{
    private final Map<String, SpeciesDescriptor> byId;
    private final List<SpeciesId> ids;

    private DataSpeciesCatalog(Map<String, SpeciesDescriptor> byId, List<SpeciesId> ids)
    {
        this.byId = byId;
        this.ids = ids;
    }

    /**
     * Builds a catalog from descriptors.
     *
     * @throws IllegalArgumentException on a null entry, a duplicate species id,
     *                                  or a graph whose bond endpoints do not
     *                                  reference declared atoms
     */
    public static DataSpeciesCatalog of(Collection<SpeciesDescriptor> descriptors)
    {
        if (descriptors == null) throw new IllegalArgumentException("descriptors must not be null");
        Map<String, SpeciesDescriptor> byId = new LinkedHashMap<>();
        List<SpeciesId> ids = new ArrayList<>();
        for (SpeciesDescriptor descriptor : descriptors)
        {
            if (descriptor == null) throw new IllegalArgumentException("null species descriptor");
            String id = descriptor.id().value();
            if (byId.put(id, descriptor) != null)
                throw new IllegalArgumentException("duplicate species id '" + id + "'");
            ids.add(descriptor.id());
            validateGraph(descriptor);
        }
        return new DataSpeciesCatalog(Collections.unmodifiableMap(byId), List.copyOf(ids));
    }

    private static void validateGraph(SpeciesDescriptor descriptor)
    {
        if (descriptor.graph().isEmpty()) return;
        var graph = descriptor.graph().get();
        List<com.chemical.core.species.SpeciesApi.Atom> atoms = graph.atoms();
        List<com.chemical.core.species.SpeciesApi.Bond> bonds = graph.bonds();
        if (atoms == null || bonds == null)
            throw new IllegalArgumentException("species '" + descriptor.id() + "' has a null graph component list");
        for (var bond : bonds)
        {
            if (bond.first() >= atoms.size() || bond.second() >= atoms.size())
                throw new IllegalArgumentException("species '" + descriptor.id() + "' bond "
                        + bond.first() + "-" + bond.second() + " is outside " + atoms.size() + " atoms");
        }
    }

    @Override
    public Optional<SpeciesDescriptor> find(SpeciesId id)
    {
        if (id == null) return Optional.empty();
        return Optional.ofNullable(byId.get(id.value()));
    }

    public Optional<SpeciesDescriptor> find(String id)
    {
        if (id == null) return Optional.empty();
        return Optional.ofNullable(byId.get(id));
    }

    @Override
    public Collection<SpeciesId> ids()
    {
        return ids;
    }

    /** Insertion-order descriptors; the list itself is immutable. */
    public Collection<SpeciesDescriptor> all()
    {
        return byId.values();
    }

    public int size()
    {
        return byId.size();
    }

    public boolean contains(String id)
    {
        return id != null && byId.containsKey(id);
    }
}
