package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * One concrete candidate reaction produced from a {@link TemplateMatch}.
 *
 * <p>The instance carries the exact species amounts, not just ids: the device
 * and diagnostics layers must be able to consume stoichiometry without
 * re-running the template. Both maps are sorted by species id and are
 * immutable; amounts are strictly positive.</p>
 *
 * <p>{@link #dedupeKey()} is the canonical identity of the input side
 * (template id plus reactant multiset). Two matches that differ only in slot
 * order or catalyst binding collapse to one instance, which is what keeps
 * symmetrical templates from flooding the candidate list.</p>
 */
public record ReactionInstance(
        String templateId,
        TemplateFamily family,
        Map<SpeciesId, Double> reactants,
        Map<SpeciesId, Double> products,
        Map<String, SpeciesId> bindings)
{
    public ReactionInstance
    {
        if (templateId == null || templateId.isBlank())
            throw new IllegalArgumentException("template id is required");
        if (family == null)
            throw new IllegalArgumentException("template family is required");
        reactants = normalizeAmounts("reactants", reactants);
        products = normalizeAmounts("products", products);
        if (bindings == null)
            throw new IllegalArgumentException("slot bindings are required");
        Map<String, SpeciesId> bindingCopy = new LinkedHashMap<>();
        for (Map.Entry<String, SpeciesId> entry : bindings.entrySet())
        {
            if (entry.getKey() == null || entry.getKey().isBlank())
                throw new IllegalArgumentException("slot key is required");
            if (entry.getValue() == null)
                throw new IllegalArgumentException("species is required for slot '" + entry.getKey() + "'");
            bindingCopy.put(entry.getKey(), entry.getValue());
        }
        bindings = Collections.unmodifiableMap(bindingCopy);
    }

    /**
     * Builds an instance from a completed match: reactants are the matched
     * {@link SpeciesRole#REACTANT} slots (amount = slot stoichiometry),
     * catalysts are kept only in {@code bindings}.
     *
     * @param products species produced by the template, keyed by species id
     */
    public static ReactionInstance of(TemplateMatch match, Map<SpeciesId, Double> products)
    {
        if (match == null)
            throw new IllegalArgumentException("template match is required");
        ReactionTemplate template = match.template();
        Map<SpeciesId, Double> reactants = new LinkedHashMap<>();
        Set<String> slotKeys = new LinkedHashSet<>();
        for (ReactionTemplate.Slot slot : template.slots())
        {
            slotKeys.add(slot.key());
            if (!match.bindings().containsKey(slot.key()))
                throw new IllegalArgumentException("match is missing slot '" + slot.key()
                        + "' of template '" + template.id() + "'");
            if (slot.role() == SpeciesRole.REACTANT)
                reactants.merge(match.species(slot.key()), slot.stoichiometry(), Double::sum);
        }
        for (String boundKey : match.bindings().keySet())
        {
            if (!slotKeys.contains(boundKey))
                throw new IllegalArgumentException("binding for unknown slot '" + boundKey
                        + "' of template '" + template.id() + "'");
        }
        return new ReactionInstance(template.id(), template.family(), reactants, products, match.bindings());
    }

    /** Canonical input identity: template id plus sorted reactant multiset. */
    public String dedupeKey()
    {
        StringBuilder key = new StringBuilder(templateId);
        for (Map.Entry<SpeciesId, Double> entry : reactants.entrySet())
            key.append('|').append(entry.getKey().value()).append('=').append(entry.getValue());
        return key.toString();
    }

    private static Map<SpeciesId, Double> normalizeAmounts(String label, Map<SpeciesId, Double> amounts)
    {
        if (amounts == null)
            throw new IllegalArgumentException(label + " are required");
        if (amounts.isEmpty())
            throw new IllegalArgumentException(label + " must not be empty");
        Map<SpeciesId, Double> sorted = new TreeMap<>(Comparator.comparing(SpeciesId::value));
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
        {
            SpeciesId species = entry.getKey();
            if (species == null)
                throw new IllegalArgumentException(label + " species id is required");
            Double amount = entry.getValue();
            if (amount == null || !Double.isFinite(amount) || amount <= 0.0)
                throw new IllegalArgumentException("invalid " + label + " amount for " + species + ": " + amount);
            sorted.put(species, amount);
        }
        return Collections.unmodifiableMap(sorted);
    }
}
