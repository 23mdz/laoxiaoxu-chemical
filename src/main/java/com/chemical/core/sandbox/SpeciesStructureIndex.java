package com.chemical.core.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesCatalog;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/**
 * Read-only index from canonical structure keys to registered
 * {@link SpeciesDescriptor}s.
 *
 * <p>Built from any {@link SpeciesCatalog}: only descriptors that carry a
 * structure graph are indexed (the P3.5 catalog has eight such examples). The
 * key is computed on the hydrogen-normalized graph, so catalog data authored
 * with explicit H atoms and generated products with implicit H still match.
 * Duplicate keys resolve deterministically to the descriptor with the
 * lexicographically smallest species id; descriptors without a graph or with a
 * structure that cannot be canonicalized are counted as skipped, never guessed.</p>
 */
public final class SpeciesStructureIndex
{
    private final Map<String, SpeciesDescriptor> byKey;
    private final int indexed;
    private final int skipped;

    private SpeciesStructureIndex(Map<String, SpeciesDescriptor> byKey, int indexed, int skipped)
    {
        this.byKey = Collections.unmodifiableMap(byKey);
        this.indexed = indexed;
        this.skipped = skipped;
    }

    public static SpeciesStructureIndex empty()
    {
        return new SpeciesStructureIndex(Map.of(), 0, 0);
    }

    public static SpeciesStructureIndex of(SpeciesCatalog catalog)
    {
        if (catalog == null) throw new SandboxException("catalog must not be null");
        List<SpeciesId> ids = new ArrayList<>(catalog.ids());
        ids.sort((first, second) -> first.value().compareTo(second.value()));
        Map<String, SpeciesDescriptor> byKey = new TreeMap<>();
        int indexed = 0;
        int skipped = 0;
        for (SpeciesId id : ids)
        {
            Optional<SpeciesDescriptor> found = catalog.find(id);
            if (found.isEmpty())
            {
                skipped++;
                continue;
            }
            SpeciesDescriptor descriptor = found.get();
            if (descriptor.graph().isEmpty())
            {
                skipped++;
                continue;
            }
            try
            {
                MolecularGraph graph = SpeciesGraphAdapter.fromSpecies(descriptor.graph().get());
                String key = CanonicalStructure.of(graph).key();
                if (byKey.putIfAbsent(key, descriptor) == null) indexed++;
            }
            catch (SandboxException exception)
            {
                skipped++;
            }
        }
        return new SpeciesStructureIndex(byKey, indexed, skipped);
    }

    /** Finds a registered species whose structure equals the supplied graph. */
    public Optional<SpeciesDescriptor> find(MolecularGraph graph)
    {
        if (graph == null) throw new SandboxException("graph must not be null");
        return findByCanonicalKey(CanonicalStructure.of(graph).key());
    }

    public Optional<SpeciesDescriptor> findByCanonicalKey(String canonicalKey)
    {
        if (canonicalKey == null) return Optional.empty();
        return Optional.ofNullable(byKey.get(canonicalKey));
    }

    public int size()
    {
        return indexed;
    }

    public int skipped()
    {
        return skipped;
    }

    public Set<String> canonicalKeys()
    {
        return byKey.keySet();
    }
}
