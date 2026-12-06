package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Authored capability tags per species.
 *
 * <p>The sandbox matches templates against capabilities, never against literal
 * species ids, so one template works for every species the data layer tags
 * with the required capabilities. Unknown species have no capabilities; no
 * capability is ever derived from a species name or formula.</p>
 */
public interface CapabilityCatalog
{
    /** Capabilities of one species; empty when the species is unknown. */
    Set<SpeciesCapability> capabilities(SpeciesId species);

    /** True when every required capability is present (an empty set matches everything). */
    default boolean supports(SpeciesId species, Set<SpeciesCapability> requiredCapabilities)
    {
        if (species == null) return false;
        if (requiredCapabilities == null || requiredCapabilities.isEmpty()) return true;
        return capabilities(species).containsAll(requiredCapabilities);
    }

    /** Catalog that knows no species; no capability requirement can be satisfied. */
    static CapabilityCatalog empty()
    {
        return MapCapabilityCatalog.EMPTY;
    }

    /** Immutable catalog built from per-species capability tags. */
    static CapabilityCatalog of(Map<SpeciesId, ? extends Collection<SpeciesCapability>> capabilities)
    {
        if (capabilities == null)
            throw new IllegalArgumentException("capability map is required");
        Map<SpeciesId, Set<SpeciesCapability>> copy = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, ? extends Collection<SpeciesCapability>> entry : capabilities.entrySet())
        {
            SpeciesId species = entry.getKey();
            if (species == null)
                throw new IllegalArgumentException("capability species id is required");
            Collection<SpeciesCapability> tags = entry.getValue();
            if (tags == null)
                throw new IllegalArgumentException("capability tags are required for " + species);
            EnumSet<SpeciesCapability> set = EnumSet.noneOf(SpeciesCapability.class);
            for (SpeciesCapability tag : tags)
            {
                if (tag == null)
                    throw new IllegalArgumentException("null capability for " + species);
                set.add(tag);
            }
            copy.put(species, Collections.unmodifiableSet(set));
        }
        return new MapCapabilityCatalog(Map.copyOf(copy));
    }

    /** Immutable map-backed implementation. */
    final class MapCapabilityCatalog implements CapabilityCatalog
    {
        private static final MapCapabilityCatalog EMPTY =
                new MapCapabilityCatalog(Map.of());

        private final Map<SpeciesId, Set<SpeciesCapability>> bySpecies;

        private MapCapabilityCatalog(Map<SpeciesId, Set<SpeciesCapability>> bySpecies)
        {
            this.bySpecies = bySpecies;
        }

        @Override
        public Set<SpeciesCapability> capabilities(SpeciesId species)
        {
            if (species == null) return Set.of();
            return bySpecies.getOrDefault(species, Set.of());
        }
    }
}
