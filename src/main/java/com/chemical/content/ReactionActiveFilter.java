package com.chemical.content;

import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.chemical.reaction.ReactionRegistry;
import com.chemical.reaction.route.RouteChainRegistry;
import com.chemical.reaction.sandbox.VesselSandboxRunner;

/**
 * P3b-3 internal test-only switch for the official reaction/sandbox active
 * view.
 *
 * <p>This is deliberately <em>not</em> a player-facing control: no config key,
 * command, network message or {@code com.chemical.api} entry reaches it, and
 * {@code disabled_packs: [chemical_official]} does not drive it. It exists only
 * so tests can exercise the boundary where official reaction definitions and
 * the bundled official sandbox/template/chain data are absent from the active
 * catalogs while the raw tables, platform operations, old NBT and the user
 * control plane stay intact. The default is off: the active catalog holds all
 * 147 bundled reactions, 20 sandbox templates, 40 reaction-family templates
 * and the authored route chains.</p>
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
 */
public final class ReactionActiveFilter
{
    private ReactionActiveFilter()
    {
    }

    /**
     * Installs or clears the internal official reaction/sandbox active filter.
     * {@code false} restores the default state (everything active).
     */
    public static synchronized void setOfficialFilterEnabledForTests(boolean enabled)
    {
        ReactionRegistry.setActiveExclusionForTests(enabled
                ? id -> ContentOwnership.provider(ContentOwnership.Kind.REACTION, id)
                        == ContentOwnership.Provider.OFFICIAL
                : null);
        VesselSandboxRunner.setOfficialFilterEnabledForTests(enabled);
        RouteChainRegistry.setOfficialFilterEnabledForTests(enabled);
        ReactionTemplateRegistry.setOfficialFilterEnabledForTests(enabled);
    }

    /** True when the internal official reaction/sandbox active filter is installed. */
    public static boolean isOfficialFilterEnabledForTests()
    {
        return ReactionRegistry.hasActiveExclusionForTests();
    }
}
