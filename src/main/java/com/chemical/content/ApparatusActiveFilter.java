package com.chemical.content;

import com.chemical.apparatus.ApparatusRegistry;

/**
 * P3b-2 internal test-only switch for the official-apparatus active view.
 *
 * <p>This is deliberately <em>not</em> a player-facing control: no config key,
 * command, network message or {@code com.chemical.api} entry reaches it, and
 * {@code disabled_packs: [chemical_official]} does not drive it. It exists only
 * so tests can exercise the boundary where official apparatus definitions are
 * absent from the active catalog while their Forge registration shell and old
 * NBT keep working. The default is off: the active catalog holds all 107
 * bundled apparatus types.</p>
 *
 * <p>Enabling it installs a {@link ApparatusRegistry} active-view exclusion
 * predicate that asks {@link ContentOwnership#provider} for each id; every id
 * owned by the {@code chemical_official} provider is hidden from the active view
 * (lookups, families, variants, sorted listings and
 * {@link ContentAvailability#present}), while the registration shell, the
 * family/alias metadata and old-item fallbacks stay intact. User-visible
 * control plane and guide semantics are untouched: the control plane still
 * reports official content as enabled unless its own config disables it.</p>
 */
public final class ApparatusActiveFilter
{
    private ApparatusActiveFilter()
    {
    }

    /**
     * Installs or clears the internal official-apparatus active filter.
     * {@code false} restores the default state (everything active).
     */
    public static synchronized void setOfficialFilterEnabledForTests(boolean enabled)
    {
        ApparatusRegistry.setActiveExclusionForTests(enabled
                ? id -> ContentOwnership.provider(ContentOwnership.Kind.APPARATUS, id)
                        == ContentOwnership.Provider.OFFICIAL
                : null);
    }

    /** True when the internal official-apparatus active filter is installed. */
    public static boolean isOfficialFilterEnabledForTests()
    {
        return ApparatusRegistry.hasActiveExclusionForTests();
    }
}
