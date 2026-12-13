package com.chemical.core.usecase;

import java.util.Locale;
import java.util.Optional;

/**
 * The eight use domains of the V7.2b use-inference layer.
 *
 * <p>Every shipped rule names one of these domains in {@code use_id}. The
 * command, the JEI line and the behaviour hooks all render the lower-case
 * {@link #id()} and never a translated marketing title, so a data pack can add
 * rules (not domains) without changing the display code.</p>
 */
public enum UseDomain
{
    /** Plant nutrient source (elemental N/P/K content). */
    FERTILIZER,
    /** Energetic material or oxygen carrier for a blast. */
    EXPLOSIVE,
    /** Chromophore that can colour wool. */
    DYE,
    /** Pharmacological scaffold inferred from the SAR rules. */
    DRUG,
    /** Combustible fuel (heat of combustion). */
    FUEL,
    /** Antimicrobial oxidiser. */
    DISINFECTANT,
    /** Structural / inert or polymeric material. */
    BUILDING,
    /** Liquid medium for dissolving other substances. */
    SOLVENT;

    /** Lower-case id used by the JSON rules, the command and the JEI line. */
    public String id()
    {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<UseDomain> byId(String id)
    {
        if (id == null || id.isBlank()) return Optional.empty();
        String normalised = id.trim().toLowerCase(Locale.ROOT);
        for (UseDomain domain : values())
            if (domain.id().equals(normalised)) return Optional.of(domain);
        return Optional.empty();
    }

    /** The eight shipped domain ids, in declaration order. */
    public static java.util.List<String> ids()
    {
        java.util.List<String> ids = new java.util.ArrayList<>(values().length);
        for (UseDomain domain : values()) ids.add(domain.id());
        return java.util.List.copyOf(ids);
    }
}
