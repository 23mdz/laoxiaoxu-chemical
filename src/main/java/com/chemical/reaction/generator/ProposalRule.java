package com.chemical.reaction.generator;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * P6b.6: one authored functional-group/capability proposal rule.
 *
 * <p>A rule says "a template of this kind can consume species carrying these
 * capabilities and produce a product of this target category". It is a
 * candidate description only: it is never a claim that a reaction exists or is
 * thermodynamically feasible. {@link #source()} is always
 * {@value #SOURCE_TEMPLATE} for the shipped generator rules, which is why the
 * command prints {@code source=TEMPLATE, verified=false, feasibility=UNKNOWN}
 * next to every one of them.</p>
 *
 * <p>Capability names are data provenance, exactly like the sandbox
 * {@code SpeciesCapability} tags and the functional-group names of the
 * substance data. They are never derived from a species name or formula; a
 * rule the data author did not write does not exist.</p>
 *
 * @param id                   unique rule id
 * @param target               product category token (normalised lower case)
 * @param requiredCapabilities capability/functional-group tags the reactants must carry
 * @param source               provenance tag; must be {@value #SOURCE_TEMPLATE}
 */
public record ProposalRule(
        String id,
        String target,
        List<String> requiredCapabilities,
        String source)
{
    /** Provenance tag of every shipped generator rule. */
    public static final String SOURCE_TEMPLATE = "TEMPLATE";

    public ProposalRule
    {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("rule id is required");
        id = id.trim();
        if (target == null || target.isBlank()) throw new IllegalArgumentException("rule target is required: " + id);
        target = normalizeToken(target);
        if (requiredCapabilities == null || requiredCapabilities.isEmpty())
            throw new IllegalArgumentException("rule " + id + " needs at least one required capability");
        Set<String> unique = new LinkedHashSet<>();
        for (String capability : requiredCapabilities)
        {
            if (capability == null || capability.isBlank())
                throw new IllegalArgumentException("rule " + id + " has a blank required capability");
            unique.add(capability.trim().toUpperCase(Locale.ROOT));
        }
        requiredCapabilities = List.copyOf(unique);
        if (source == null || source.isBlank())
            throw new IllegalArgumentException("rule " + id + " needs a source");
        source = source.trim().toUpperCase(Locale.ROOT);
        if (!SOURCE_TEMPLATE.equals(source))
            throw new IllegalArgumentException("rule " + id + " must declare source " + SOURCE_TEMPLATE);
    }

    /**
     * Normalises a target/capability token: trimmed, lower case and with spaces
     * or dashes folded to underscores, so {@code "Carboxylic Acid"} and
     * {@code "carboxylic_acid"} name the same category.
     */
    public static String normalizeToken(String value)
    {
        if (value == null) return "";
        return value.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
    }

    /** True when the rule targets the given category token (normalised). */
    public boolean targets(String token)
    {
        return target.equals(normalizeToken(token));
    }

    /** Human-readable requirement list, e.g. {@code "ACID, BASE"}. */
    public String requiredCapabilitiesText()
    {
        return String.join(", ", requiredCapabilities);
    }
}
