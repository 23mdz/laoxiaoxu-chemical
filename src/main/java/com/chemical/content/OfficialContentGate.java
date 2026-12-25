package com.chemical.content;

/**
 * P3b-5a: applies the administrative control plane's official-pack switch
 * ({@code disabled_packs: ["chemical_official"]}) to the three active-view
 * filters.
 *
 * <p>This is the single production switch for the official active view: the
 * loader calls it through {@link ContentPackRuntime#setControlPlane} at
 * startup/hot reload and whenever the control plane changes. An empty (or
 * absent) {@code disabled_packs} entry restores the all-active default. No
 * player-facing command, network message or {@code com.chemical.api} entry
 * reaches it; the per-filter test setters remain as the internal test seam.</p>
 *
 * <p>Application is all-or-nothing. The previous on/off state of every filter
 * is captured first; if installing any filter throws, every filter is restored
 * before returning {@code false}, so a failed switch can never leave a
 * half-filtered active view. The caller keeps the previous control plane in
 * that case.</p>
 *
 * <p>P3b-5b adds the recipe, loot-table and world-generation entry gates in
 * {@link OfficialEntryGate}, reading the same control plane; this class remains
 * the all-or-nothing switch for the three active-view filters. P3 is still not
 * claimed complete until the real dedicated-server/client verification (P5).</p>
 */
final class OfficialContentGate
{
    /** Test-only fault injection: fail the next switch after the first filter. */
    private static volatile boolean failNextApplyForTests;
    /** Bounded text of the most recent failed switch; empty after success. */
    private static volatile String lastApplyError = "";

    private OfficialContentGate()
    {
    }

    /**
     * Applies the official-pack switch from {@code plane} to every active-view
     * filter. {@code null} and an empty {@code disabled_packs} mean "all
     * active". Never throws; returns {@code false} after restoring the previous
     * filter states when an application step fails.
     */
    static synchronized boolean apply(ContentControlPlane plane)
    {
        boolean hideOfficial = plane != null
                && plane.isPackDisabled(PackIdentity.BASE_OFFICIAL_ID);
        boolean failAfterFirst = failNextApplyForTests;
        failNextApplyForTests = false;
        boolean wasApparatus = ApparatusActiveFilter.isOfficialFilterEnabledForTests();
        boolean wasReaction = ReactionActiveFilter.isOfficialFilterEnabledForTests();
        boolean wasSubstance = SubstanceActiveFilter.isOfficialFilterEnabledForTests();
        try
        {
            ApparatusActiveFilter.applyControlPlane(hideOfficial);
            if (failAfterFirst)
                throw new IllegalStateException("simulated official-content switch failure");
            ReactionActiveFilter.applyControlPlane(hideOfficial);
            SubstanceActiveFilter.applyControlPlane(hideOfficial);
            lastApplyError = "";
            return true;
        }
        catch (RuntimeException | LinkageError e)
        {
            String message = e.getMessage();
            String detail = message == null || message.isBlank()
                    ? e.getClass().getSimpleName()
                    : e.getClass().getSimpleName() + ": " + message;
            lastApplyError = detail.length() <= 200 ? detail : detail.substring(0, 200);
            restore(wasApparatus, wasReaction, wasSubstance);
            return false;
        }
    }

    /** Test-only: arms one failed application after the apparatus filter step. */
    static synchronized void failNextApplyForTests()
    {
        failNextApplyForTests = true;
    }

    /** Bounded text of the last failed switch; empty after a successful apply. */
    static String lastApplyError()
    {
        return lastApplyError;
    }

    private static void restore(boolean apparatus, boolean reaction, boolean substance)
    {
        try
        {
            ApparatusActiveFilter.applyControlPlane(apparatus);
        }
        catch (RuntimeException | LinkageError ignored)
        {
            // best effort: continue restoring the other filters
        }
        try
        {
            ReactionActiveFilter.applyControlPlane(reaction);
        }
        catch (RuntimeException | LinkageError ignored)
        {
            // best effort
        }
        try
        {
            SubstanceActiveFilter.applyControlPlane(substance);
        }
        catch (RuntimeException | LinkageError ignored)
        {
            // best effort
        }
    }
}
