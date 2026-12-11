package com.chemical.core.reaction.sandbox;

import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Generic, data-driven reaction template.
 *
 * <p>A template declares its input side as {@link Slot}s: each slot names a
 * {@link SpeciesCapability} requirement and a stoichiometric amount. The
 * {@link SandboxReactionNetwork} fills those slots from the current inventory
 * and capability catalog, then calls {@link #instantiate} once per complete
 * match. Templates must not branch on literal species ids; chemistry that
 * really depends on structure belongs in the P3.6 structure sandbox or in a
 * more specific family implementation, not in a capability match.</p>
 *
 * <p>Implementations are stateless with respect to the network: all mutable
 * state comes from the supplied context, so one template can serve many
 * vessels.</p>
 */
public interface ReactionTemplate
{
    /** Stable template id; unique inside a {@link TemplateRegistry}. */
    String id();

    TemplateFamily family();

    /** Input-side slots in matching order; must not be empty. */
    List<Slot> slots();

    /**
     * Turns one complete match into a candidate instance.
     *
     * <p>Returns empty when the species are matched but the template cannot
     * compute a result because required thermo or equilibrium data is absent;
     * the network records a
     * {@link SandboxReactionNetwork.DiagnosticCode#MISSING_THERMO} diagnostic
     * and keeps enumerating. A matched template must not silently drop the
     * candidate for any other reason.</p>
     */
    Optional<ReactionInstance> instantiate(TemplateMatch match, TemplateContext context);

    /**
     * One input slot.
     *
     * @param key                  slot name used in {@link TemplateMatch} bindings
     * @param role                 reactant slots are consumed; catalyst slots are not
     * @param requiredCapabilities all capabilities a filling species must have;
     *                             an empty set matches any inventory species
     * @param stoichiometry        amount consumed per reaction unit (for a
     *                             catalyst: minimum amount that must be present)
     */
    record Slot(String key, SpeciesRole role, Set<SpeciesCapability> requiredCapabilities,
                double stoichiometry)
    {
        public Slot
        {
            if (key == null || key.isBlank())
                throw new IllegalArgumentException("slot key is required");
            if (role == null)
                throw new IllegalArgumentException("slot role is required for '" + key + "'");
            if (!Double.isFinite(stoichiometry) || stoichiometry <= 0.0)
                throw new IllegalArgumentException("slot stoichiometry must be finite and positive for '"
                        + key + "', got " + stoichiometry);
            if (requiredCapabilities == null)
            {
                requiredCapabilities = Set.of();
            }
            else
            {
                EnumSet<SpeciesCapability> copy = EnumSet.noneOf(SpeciesCapability.class);
                for (SpeciesCapability capability : requiredCapabilities)
                {
                    if (capability == null)
                        throw new IllegalArgumentException("null capability requirement for slot '" + key + "'");
                    copy.add(capability);
                }
                requiredCapabilities = Collections.unmodifiableSet(copy);
            }
        }
    }
}
