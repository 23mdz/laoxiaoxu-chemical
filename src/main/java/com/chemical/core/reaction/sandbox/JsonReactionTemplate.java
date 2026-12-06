package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Data-backed {@link ReactionTemplate}: declared slots plus a fixed product
 * map, exactly as authored in JSON.
 *
 * <p>This is the generic template the data layer can ship without writing
 * Java: matching stays capability-driven, and the only chemistry encoded is
 * the fixed product stoichiometry. Templates whose products depend on which
 * species filled a slot need a dedicated family implementation instead.</p>
 *
 * <p>The instance is immutable; validation rejects duplicate slot keys, empty
 * slots/products and non-positive amounts early so malformed data never
 * reaches the network.</p>
 */
public final class JsonReactionTemplate implements ReactionTemplate
{
    private final String id;
    private final TemplateFamily family;
    private final List<Slot> slots;
    private final Map<SpeciesId, Double> products;

    /**
     * @param id       stable template id, unique inside the registry
     * @param family   generic model family
     * @param slots    input slots, at least one; slot keys unique
     * @param products fixed products, at least one; amounts finite and positive
     */
    public JsonReactionTemplate(String id, TemplateFamily family, List<Slot> slots,
                                Map<SpeciesId, Double> products)
    {
        if (id == null || id.isBlank())
            throw new IllegalArgumentException("template id is required");
        if (family == null)
            throw new IllegalArgumentException("template family is required for '" + id + "'");
        if (slots == null || slots.isEmpty())
            throw new IllegalArgumentException("template '" + id + "' declares no slots");
        List<Slot> slotCopy = new ArrayList<>();
        Set<String> slotKeys = new LinkedHashSet<>();
        for (Slot slot : slots)
        {
            if (slot == null)
                throw new IllegalArgumentException("null slot in template '" + id + "'");
            if (!slotKeys.add(slot.key()))
                throw new IllegalArgumentException("duplicate slot key '" + slot.key()
                        + "' in template '" + id + "'");
            slotCopy.add(slot);
        }
        if (products == null || products.isEmpty())
            throw new IllegalArgumentException("template '" + id + "' declares no products");
        Map<SpeciesId, Double> productCopy = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : products.entrySet())
        {
            SpeciesId species = entry.getKey();
            if (species == null)
                throw new IllegalArgumentException("product species id is required in template '" + id + "'");
            Double amount = entry.getValue();
            if (amount == null || !Double.isFinite(amount) || amount <= 0.0)
                throw new IllegalArgumentException("invalid product amount for " + species
                        + " in template '" + id + "': " + amount);
            productCopy.put(species, amount);
        }
        this.id = id;
        this.family = family;
        this.slots = List.copyOf(slotCopy);
        this.products = Collections.unmodifiableMap(productCopy);
    }

    @Override
    public String id()
    {
        return id;
    }

    @Override
    public TemplateFamily family()
    {
        return family;
    }

    @Override
    public List<Slot> slots()
    {
        return slots;
    }

    /** Fixed products of one reaction unit, in authored order. */
    public Map<SpeciesId, Double> products()
    {
        return products;
    }

    @Override
    public Optional<ReactionInstance> instantiate(TemplateMatch match, TemplateContext context)
    {
        if (match == null)
            throw new IllegalArgumentException("template match is required");
        if (context == null)
            throw new IllegalArgumentException("template context is required");
        if (match.template() != this)
            throw new IllegalArgumentException("match was produced for template '" + match.template().id()
                    + "', not '" + id + "'");
        return Optional.of(ReactionInstance.of(match, products));
    }
}
