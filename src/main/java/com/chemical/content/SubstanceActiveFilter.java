package com.chemical.content;

import com.chemical.chemistry.SubstanceManager;

/**
 * P3b-4/P3b-5a active-view filter for official substances.
 *
 * <p>P3b-5a wires the administrative control plane into this filter:
 * {@code disabled_packs: ["chemical_official"]} hides the 207 official
 * non-water substance definitions from the active catalog, while an empty (or
 * absent) entry keeps all 208 authored substances plus the 62 element-derived
 * records active. {@link ContentPackRuntime} applies the switch at startup,
 * hot reload and whenever the control plane changes. There is no
 * player-facing command, network message or {@code com.chemical.api} entry;
 * the internal test setter below remains for focused boundary tests.</p>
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
 * kinetics. {@link ContentAvailability#enabled} continues to follow the
 * control plane; the predicate only changes the active view.</p>
 *
 * <p>P3b-5b adds the recipe, loot-table and world-generation entry gates in
 * {@link OfficialEntryGate}; this class only covers the active substance view.
 * P3 still needs the real dedicated-server/client verification (P5).</p>
 */
public final class SubstanceActiveFilter
{
    private SubstanceActiveFilter()
    {
    }

    /**
     * Internal test seam: installs or clears the official-substance active
     * filter. {@code false} restores the default state (everything active)
     * when the control plane does not disable the official pack.
     */
    public static synchronized void setOfficialFilterEnabledForTests(boolean enabled)
    {
        applyControlPlane(enabled);
    }

    /**
     * P3b-5a production path: installs (when {@code hideOfficial}) or clears the
     * provider-based exclusion predicate. Package-private: only
     * {@link OfficialContentGate} drives it from the control plane.
     */
    static synchronized void applyControlPlane(boolean hideOfficial)
    {
        SubstanceManager.setActiveExclusionForTests(hideOfficial
                ? id -> ContentOwnership.provider(ContentOwnership.Kind.SUBSTANCE, id)
                        == ContentOwnership.Provider.OFFICIAL
                : null);
    }

    /**
     * True when the official-substance active filter is installed, whether by
     * the control plane (P3b-5a) or by the internal test seam.
     */
    public static boolean isOfficialFilterEnabledForTests()
    {
        return SubstanceManager.hasActiveExclusionForTests();
    }
}
