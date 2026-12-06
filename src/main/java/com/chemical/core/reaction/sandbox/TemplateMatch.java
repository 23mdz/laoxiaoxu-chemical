package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One concrete binding of a template: every slot key maps to the inventory
 * species that fills it.
 *
 * <p>A match is only valid for the template it was produced from; the network
 * creates it solely after every slot is bound. Bindings keep slot declaration
 * order so diagnostics and instances are reproducible.</p>
 */
public record TemplateMatch(ReactionTemplate template, Map<String, SpeciesId> bindings)
{
    public TemplateMatch
    {
        if (template == null)
            throw new IllegalArgumentException("template is required");
        if (bindings == null || bindings.isEmpty())
            throw new IllegalArgumentException("slot bindings are required");
        Map<String, SpeciesId> copy = new LinkedHashMap<>();
        for (Map.Entry<String, SpeciesId> entry : bindings.entrySet())
        {
            String slotKey = entry.getKey();
            if (slotKey == null || slotKey.isBlank())
                throw new IllegalArgumentException("slot key is required");
            if (entry.getValue() == null)
                throw new IllegalArgumentException("species is required for slot '" + slotKey + "'");
            copy.put(slotKey, entry.getValue());
        }
        bindings = Collections.unmodifiableMap(copy);
    }

    /** Species bound to one slot. */
    public SpeciesId species(String slotKey)
    {
        SpeciesId species = bindings.get(slotKey);
        if (species == null)
            throw new IllegalArgumentException("no species bound to slot '" + slotKey + "'");
        return species;
    }
}
