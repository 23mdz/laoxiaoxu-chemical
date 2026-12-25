package com.chemical.content;

import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.chemical.reaction.ReactionRegistry;
import com.chemical.reaction.route.RouteChainRegistry;
import com.chemical.reaction.sandbox.VesselSandboxRunner;

import java.util.function.Predicate;

/**
 * P3b-3/P3b-5a active-view filter for official reactions and the bundled
 * sandbox/template/chain data.
 *
 * <p>P3b-5a wires the administrative control plane into this filter:
 * {@code disabled_packs: ["chemical_official"]} hides official reaction
 * definitions and the bundled official sandbox/template/chain data, while an
 * empty (or absent) entry keeps all 147 bundled reactions, 20 sandbox
 * templates, 40 reaction-family templates and the authored route chains
 * active. {@link ContentPackRuntime} applies the switch at startup, hot reload
 * and whenever the control plane changes. There is no player-facing command,
 * network message or {@code com.chemical.api} entry; the internal test setter
 * below remains for focused boundary tests.</p>
 *
 * <p>Enabling it installs the {@link ReactionRegistry} active-view exclusion
 * predicate that asks {@link ContentOwnership#provider} for each id; every id
 * owned by the {@code chemical_official} provider is hidden from the active
 * view, except the seven unit-operation reactions ({@code op != none}) and the
 * two platform pseudo reactions {@code dry_contents} and
 * {@code evaporate_water}, which stay active. The internal official-catalog
 * filters of {@link RouteChainRegistry} and {@link ReactionTemplateRegistry}
 * are installed at the same time, and {@link VesselSandboxRunner} stops
 * exposing or executing the bundled capability/template data. Both the
 * sandbox entry points and the {@code ReactionEngine} fallback check consult
 * the filter. {@link ContentAvailability#present} reports filtered reactions
 * as absent while ownership and the control-plane {@code enabled} state are
 * unchanged; guide semantics are untouched.</p>
 *
 * <p>All other kinds and the default configuration are unaffected. Passing
 * {@code false} clears every gate and restores the default catalog.</p>
 *
 * <p>P3b-5b adds the recipe, loot-table and world-generation entry gates in
 * {@link OfficialEntryGate}; this class only covers the active reaction/sandbox
 * view. P3 still needs the real dedicated-server/client verification (P5).</p>
 */
public final class ReactionActiveFilter
{
    private ReactionActiveFilter()
    {
    }

    /**
     * Internal test seam: installs or clears the official reaction/sandbox
     * active filter. {@code false} restores the default state (everything
     * active) when the control plane does not disable the official pack.
     */
    public static synchronized void setOfficialFilterEnabledForTests(boolean enabled)
    {
        applyControlPlane(enabled);
    }

    /**
     * P3b-5a production path: installs (when {@code hideOfficial}) or clears
     * every reaction/sandbox/template/chain gate. Package-private: only
     * {@link OfficialContentGate} drives it from the control plane. The four
     * underlying flags are restored together if a partial install throws.
     */
    static synchronized void applyControlPlane(boolean hideOfficial)
    {
        boolean reaction = ReactionRegistry.hasActiveExclusionForTests();
        boolean sandbox = VesselSandboxRunner.isOfficialFilterEnabledForTests();
        boolean chains = RouteChainRegistry.isOfficialFilterEnabledForTests();
        boolean templates = ReactionTemplateRegistry.isOfficialFilterEnabledForTests();
        try
        {
            ReactionRegistry.setActiveExclusionForTests(officialExclusion(hideOfficial));
            VesselSandboxRunner.setOfficialFilterEnabledForTests(hideOfficial);
            RouteChainRegistry.setOfficialFilterEnabledForTests(hideOfficial);
            ReactionTemplateRegistry.setOfficialFilterEnabledForTests(hideOfficial);
        }
        catch (RuntimeException | LinkageError e)
        {
            restore(reaction, sandbox, chains, templates);
            throw e;
        }
    }

    private static Predicate<String> officialExclusion(boolean enabled)
    {
        return enabled
                ? id -> ContentOwnership.provider(ContentOwnership.Kind.REACTION, id)
                        == ContentOwnership.Provider.OFFICIAL
                : null;
    }

    private static void restore(boolean reaction, boolean sandbox, boolean chains,
                                boolean templates)
    {
        try
        {
            ReactionRegistry.setActiveExclusionForTests(officialExclusion(reaction));
        }
        catch (RuntimeException | LinkageError ignored)
        {
            // best effort
        }
        try
        {
            VesselSandboxRunner.setOfficialFilterEnabledForTests(sandbox);
        }
        catch (RuntimeException | LinkageError ignored)
        {
            // best effort
        }
        try
        {
            RouteChainRegistry.setOfficialFilterEnabledForTests(chains);
        }
        catch (RuntimeException | LinkageError ignored)
        {
            // best effort
        }
        try
        {
            ReactionTemplateRegistry.setOfficialFilterEnabledForTests(templates);
        }
        catch (RuntimeException | LinkageError ignored)
        {
            // best effort
        }
    }

    /**
     * True when the official reaction/sandbox active filter is installed,
     * whether by the control plane (P3b-5a) or by the internal test seam.
     */
    public static boolean isOfficialFilterEnabledForTests()
    {
        return ReactionRegistry.hasActiveExclusionForTests();
    }
}
