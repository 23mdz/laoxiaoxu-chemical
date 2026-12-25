package com.chemical.content;

import com.chemical.apparatus.ApparatusRegistry;

/**
 * P3b-2/P3b-5a active-view filter for official apparatus.
 *
 * <p>P3b-5a wires the administrative control plane into this filter:
 * {@code disabled_packs: ["chemical_official"]} hides every apparatus id owned
 * by the official provider, while an empty (or absent) entry keeps all 107
 * bundled apparatus types active. {@link ContentPackRuntime} applies the switch
 * at startup, hot reload and whenever the control plane changes. There is no
 * player-facing command, network message or {@code com.chemical.api} entry;
 * the internal test setter below remains for focused boundary tests.</p>
 *
 * <p>The filter hides matching ids from the active view (lookups, families,
 * variants, sorted listings and {@link ContentAvailability#present}) while the
 * registration shell, family/alias metadata and old-item fallbacks stay
 * intact. {@link ContentAvailability#enabled} continues to follow the control
 * plane; the predicate only changes the active view.</p>
 *
 * <p>P3b-5b adds the recipe, loot-table and world-generation entry gates in
 * {@link OfficialEntryGate}; this class only covers the active apparatus view.
 * P3 still needs the real dedicated-server/client verification (P5).</p>
 */
public final class ApparatusActiveFilter
{
    private ApparatusActiveFilter()
    {
    }

    /**
     * Internal test seam: installs or clears the official-apparatus active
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
        ApparatusRegistry.setActiveExclusionForTests(hideOfficial
                ? id -> ContentOwnership.provider(ContentOwnership.Kind.APPARATUS, id)
                        == ContentOwnership.Provider.OFFICIAL
                : null);
    }

    /**
     * True when the official-apparatus active filter is installed, whether by
     * the control plane (P3b-5a) or by the internal test seam.
     */
    public static boolean isOfficialFilterEnabledForTests()
    {
        return ApparatusRegistry.hasActiveExclusionForTests();
    }
}
