package com.chemical.content;

import com.chemical.chemistry.SubstanceManager;

/**
 * P3b-4 internal test-only switch for the official-substance active view.
 *
 * <p>This is deliberately <em>not</em> a player-facing control: no config key,
 * command, network message or {@code com.chemical.api} entry reaches it, and
 * {@code disabled_packs: [chemical_official]} does not drive it. It exists only
 * so tests can exercise the boundary where the 207 official non-water substance
 * definitions are absent from the active catalog while the raw table, the 60
 * element records, the 62 element-derived core substance records, old NBT and
 * the user control plane keep working. The default is off: the active catalog
 * holds all 208 authored substances plus the 62 element-derived records.</p>
 *
 * <p>Enabling it installs a {@link SubstanceManager} active-view exclusion
 * predicate that asks {@link ContentOwnership#provider} for each id; every id
 * owned by the {@code chemical_official} provider is hidden from the active
 * view (lookups, formula resolution, listings, fallbacks and the substance
 * catalogs derived from them, plus {@link ContentAvailability#present}), while
 * the raw registration table, snapshots, content-pack rollback, ownership
 * (207 official ids + water, 208-entry public catalogue) and the control plane
 * stay intact. Old container/item NBT tooltips degrade to the existing
 * placeholder instead of throwing, and chemistry/reaction paths skip sources
 * that reference a hidden substance rather than changing stoichiometry or
 * kinetics. User-visible control plane and guide semantics are untouched.</p>
 */
public final class SubstanceActiveFilter
{
    private SubstanceActiveFilter()
    {
    }

    /**
     * Installs or clears the internal official-substance active filter.
     * {@code false} restores the default state (everything active).
     */
    public static synchronized void setOfficialFilterEnabledForTests(boolean enabled)
    {
        SubstanceManager.setActiveExclusionForTests(enabled
                ? id -> ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, id)
                        == ContentOwnership.Provider.OFFICIAL
                : null);
    }

    /** True when the internal official-substance active filter is installed. */
    public static boolean isOfficialFilterEnabledForTests()
    {
        return SubstanceManager.hasActiveExclusionForTests();
    }
}
