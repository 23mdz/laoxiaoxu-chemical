package com.chemical.core.guide;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2b server progress semantics (ADR-001 D6): authorization, page/action
 * validation, revision conflicts, idempotent op ids, bounded entries and the
 * one-time legacy import. Pure JUnit, no Minecraft classes.
 */
class GuideProgressModelTest
{
    private static final String PACK = "chemical_official";
    private static final String GUIDE = "chemical_lab_manual";

    private static GuideProgressKey key(String id, int version)
    {
        return new GuideProgressKey(PACK, id, version);
    }

    private static GuideCatalog catalog(int pageCount)
    {
        return GuideCatalog.of(
                List.of(new GuideCatalog.Guide(key(GUIDE, 1), pageCount, 42L)),
                List.of(GUIDE), List.of(), true, false, false);
    }

    @Test
    void catalogAuthorizesOnlyTheExactInstalledKey()
    {
        GuideCatalog catalog = catalog(3);
        assertEquals(GuideAckStatus.OK, catalog.authorize(key(GUIDE, 1)).status());
        assertEquals(3, catalog.authorize(key(GUIDE, 1)).pageCount());
        assertEquals(GuideAckStatus.UNKNOWN_GUIDE, catalog.authorize(key(GUIDE, 2)).status());
        assertEquals(GuideAckStatus.UNKNOWN_GUIDE,
                catalog.authorize(new GuideProgressKey("other_pack", GUIDE, 1)).status());
        assertEquals(GuideAckStatus.UNKNOWN_GUIDE, catalog.authorize(key("unknown", 1)).status());
        assertEquals(GuideState.AVAILABLE, catalog.state());

        GuideCatalog disabled = GuideCatalog.of(List.of(), List.of(GUIDE), List.of(GUIDE),
                true, false, true);
        assertEquals(GuideAckStatus.GUIDE_DISABLED, disabled.authorize(key(GUIDE, 1)).status());
        assertEquals(GuideState.DISABLED, disabled.state());
    }

    @Test
    void catalogStateResolverMatchesTheP2aOrder()
    {
        assertEquals(GuideState.AVAILABLE,
                GuideState.resolve(true, true, true, true));
        assertEquals(GuideState.DISABLED,
                GuideState.resolve(false, true, true, true));
        assertEquals(GuideState.ERROR,
                GuideState.resolve(false, true, false, true));
        assertEquals(GuideState.EMPTY,
                GuideState.resolve(false, true, false, false));
        assertEquals(GuideState.LEGACY_FALLBACK,
                GuideState.resolve(false, false, false, false));
    }

    @Test
    void pagesAndActionArgumentsAreValidated()
    {
        GuideProgressModel model = new GuideProgressModel();
        GuideProgressKey key = key(GUIDE, 1);
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "op-a", GuideAction.PAGE, 3, false, false).status());
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "op-a", GuideAction.PAGE, -1, false, false).status());
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 0, 0, "op-a", GuideAction.PAGE, 0, false, false).status());
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, -1, "op-a", GuideAction.PAGE, 0, false, false).status());
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "bad op!", GuideAction.PAGE, 0, false, false).status());
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "op-a", null, 0, false, false).status());

        // COMPLETE only at the last page, with completed=true and skipped=false
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "op-b", GuideAction.COMPLETE, 1, true, false).status());
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "op-c", GuideAction.COMPLETE, 2, false, false).status());
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "op-d", GuideAction.COMPLETE, 2, true, true).status());
        // SKIP requires skipped=true and not completed
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "op-e", GuideAction.SKIP, 1, false, false).status());
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "op-f", GuideAction.SKIP, 1, true, true).status());
        // RESET requires page 0 and no flags
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "op-g", GuideAction.RESET, 1, false, false).status());
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key, 3, 0, "op-h", GuideAction.RESET, 0, true, false).status());
        assertEquals(0, model.size(), "rejected input must not create entries");
    }

    @Test
    void acceptedActionsAdvanceRevisionOnlyWhenStateChangesAndRecordTheOpId()
    {
        GuideProgressModel model = new GuideProgressModel();
        GuideProgressKey key = key(GUIDE, 1);

        GuideProgressModel.ApplyResult page = model.apply(
                key, 3, 0, "op-1", GuideAction.PAGE, 1, false, false);
        assertEquals(GuideAckStatus.OK, page.status());
        assertEquals(1, page.entry().revision());
        assertEquals(1, page.entry().lastPage());
        assertTrue(page.changed());

        GuideProgressModel.ApplyResult samePage = model.apply(
                key, 3, 1, "op-2", GuideAction.PAGE, 1, false, false);
        assertEquals(GuideAckStatus.OK, samePage.status());
        assertEquals(1, samePage.entry().revision(),
                "a no-op page write keeps the revision but records last_op_id");
        assertEquals("op-2", samePage.entry().lastOpId());
        assertTrue(samePage.changed());

        GuideProgressModel.ApplyResult complete = model.apply(
                key, 3, 1, "op-3", GuideAction.COMPLETE, 2, true, false);
        assertEquals(GuideAckStatus.OK, complete.status());
        assertEquals(2, complete.entry().revision());
        assertTrue(complete.entry().completed());
        assertFalse(complete.entry().skipped());

        GuideProgressModel.ApplyResult skipAfterComplete = model.apply(
                key, 3, 2, "op-4", GuideAction.SKIP, 2, false, true);
        assertEquals(GuideAckStatus.OK, skipAfterComplete.status());
        assertEquals(3, skipAfterComplete.entry().revision());
        assertTrue(skipAfterComplete.entry().completed());
        assertTrue(skipAfterComplete.entry().skipped(),
                "server flags merge monotonically; completion is not lost");

        GuideProgressModel.ApplyResult reset = model.apply(
                key, 3, 3, "op-5", GuideAction.RESET, 0, false, false);
        assertEquals(GuideAckStatus.OK, reset.status());
        assertEquals(4, reset.entry().revision());
        assertFalse(reset.entry().completed());
        assertFalse(reset.entry().skipped());
        assertEquals(0, reset.entry().lastPage());
    }

    @Test
    void duplicateOpIdIsIdempotent()
    {
        GuideProgressModel model = new GuideProgressModel();
        GuideProgressKey key = key(GUIDE, 1);
        GuideProgressModel.ApplyResult first = model.apply(
                key, 3, 0, "op-once", GuideAction.PAGE, 1, false, false);
        GuideProgressModel.ApplyResult retry = model.apply(
                key, 3, 0, "op-once", GuideAction.PAGE, 2, false, false);
        assertEquals(GuideAckStatus.OK, retry.status());
        assertEquals(first.entry(), retry.entry(),
                "a retry with the same op id must not apply the new page");
        assertFalse(retry.changed());
    }

    @Test
    void staleBaseDropsThePageAndMergesFlagsMonotonically()
    {
        GuideProgressModel model = new GuideProgressModel();
        GuideProgressKey key = key(GUIDE, 1);
        model.apply(key, 3, 0, "op-a", GuideAction.PAGE, 1, false, false);

        GuideProgressModel.ApplyResult stalePage = model.apply(
                key, 3, 0, "op-b", GuideAction.PAGE, 2, false, false);
        assertEquals(GuideAckStatus.CONFLICT, stalePage.status());
        assertEquals(1, stalePage.entry().lastPage(), "stale last_page is not applied");
        assertEquals(1, stalePage.entry().revision());
        assertFalse(stalePage.changed());

        GuideProgressModel.ApplyResult staleComplete = model.apply(
                key, 3, 0, "op-c", GuideAction.COMPLETE, 2, true, false);
        assertEquals(GuideAckStatus.CONFLICT, staleComplete.status());
        assertTrue(staleComplete.entry().completed());
        assertEquals(1, staleComplete.entry().lastPage());
        assertEquals(2, staleComplete.entry().revision());
        assertEquals("op-a", staleComplete.entry().lastOpId(),
                "a conflict must not record its op id for idempotent replay");
        assertTrue(staleComplete.changed());

        GuideProgressModel.ApplyResult staleSkip = model.apply(
                key, 3, 0, "op-d", GuideAction.SKIP, 1, false, true);
        assertEquals(GuideAckStatus.CONFLICT, staleSkip.status());
        assertTrue(staleSkip.entry().completed());
        assertTrue(staleSkip.entry().skipped());
        assertEquals(3, staleSkip.entry().revision());

        GuideProgressModel.ApplyResult staleReset = model.apply(
                key, 3, 0, "op-e", GuideAction.RESET, 0, false, false);
        assertEquals(GuideAckStatus.CONFLICT, staleReset.status());
        assertTrue(staleReset.entry().completed(),
                "a reset on a stale base never clears newer state");
        assertTrue(staleReset.entry().skipped());
        assertEquals(3, staleReset.entry().revision());
        assertFalse(staleReset.changed());

        // Replaying the conflict op id is still a conflict, not a success.
        GuideProgressModel.ApplyResult replay = model.apply(
                key, 3, 0, "op-c", GuideAction.COMPLETE, 2, true, false);
        assertEquals(GuideAckStatus.CONFLICT, replay.status());
    }

    @Test
    void entriesAreBoundedAt256()
    {
        GuideProgressModel model = new GuideProgressModel();
        for (int index = 0; index < GuideProgressModel.MAX_ENTRIES; index++)
        {
            GuideProgressModel.ApplyResult result = model.apply(
                    key("guide_" + index, 1), 1, 0, "op-" + index,
                    GuideAction.PAGE, 0, false, false);
            assertEquals(GuideAckStatus.OK, result.status(), "entry " + index);
        }
        assertEquals(GuideProgressModel.MAX_ENTRIES, model.size());
        GuideProgressModel.ApplyResult overflow = model.apply(
                key("guide_overflow", 1), 1, 0, "op-overflow",
                GuideAction.PAGE, 0, false, false);
        assertEquals(GuideAckStatus.INVALID, overflow.status());
        assertEquals(GuideProgressModel.MAX_ENTRIES, model.size());
        // Existing entries remain writable at the limit.
        assertEquals(GuideAckStatus.OK, model.apply(
                key("guide_0", 1), 1, 0, "op-existing",
                GuideAction.PAGE, 0, false, false).status());
    }

    @Test
    void legacyImportNeverOverwritesAndRunsOnlyOnce()
    {
        GuideProgressModel model = new GuideProgressModel();
        GuideProgressKey existing = key(GUIDE, 1);
        GuideProgressKey imported = key("other_guide", 1);
        GuideProgressKey defaultEntry = key("default_guide", 1);
        GuideProgressKey later = key("later_guide", 1);
        model.apply(existing, 4, 0, "op-server", GuideAction.PAGE, 2, false, false);

        GuideProgressModel.ImportResult first = model.importLegacy(List.of(
                new GuideProgressModel.LegacyEntry(existing, 0, false, false),
                new GuideProgressModel.LegacyEntry(imported, 3, true, false),
                new GuideProgressModel.LegacyEntry(defaultEntry, 0, false, false)));
        assertEquals(1, first.imported());
        assertEquals(2, first.skipped());
        assertTrue(first.changed());
        assertFalse(first.alreadyDone());
        assertTrue(model.legacyImportDone());
        assertEquals(2, model.entry(existing).lastPage(),
                "the existing server entry wins");
        assertEquals("op-server", model.entry(existing).lastOpId());
        assertEquals(3, model.entry(imported).lastPage());
        assertTrue(model.entry(imported).completed());
        assertEquals(1, model.entry(imported).revision());

        GuideProgressModel.ImportResult second = model.importLegacy(List.of(
                new GuideProgressModel.LegacyEntry(later, 1, false, false)));
        assertEquals(0, second.imported());
        assertEquals(1, second.skipped());
        assertTrue(second.alreadyDone());
        assertFalse(second.changed());
        assertEquals(GuideProgressEntry.EMPTY, model.entry(later));
    }

    @Test
    void readOnlyModelsRefuseWritesAndImports()
    {
        GuideProgressModel model = new GuideProgressModel();
        model.markReadOnly();
        assertTrue(model.isReadOnly());
        assertEquals(GuideAckStatus.INVALID,
                model.apply(key(GUIDE, 1), 3, 0, "op-a",
                        GuideAction.PAGE, 0, false, false).status());
        GuideProgressModel.ImportResult imported = model.importLegacy(List.of(
                new GuideProgressModel.LegacyEntry(key(GUIDE, 1), 1, false, false)));
        assertEquals(0, imported.imported());
        assertFalse(imported.changed());
        assertEquals(0, model.size());
    }

    @Test
    void rateLimiterRefillsTokensAndForgetsPlayers()
    {
        GuideRateLimiter limiter = new GuideRateLimiter(2, 1.0);
        java.util.UUID player = java.util.UUID.randomUUID();
        long second = 1_000_000_000L;
        assertTrue(limiter.tryAcquire(player, 0L));
        assertTrue(limiter.tryAcquire(player, 0L));
        assertFalse(limiter.tryAcquire(player, 0L));
        assertFalse(limiter.tryAcquire(player, second / 2));
        assertTrue(limiter.tryAcquire(player, second),
                "one token refills after one second");
        assertFalse(limiter.tryAcquire(player, second));
        limiter.remove(player);
        assertEquals(0, limiter.trackedPlayers());
        assertTrue(limiter.tryAcquire(player, second),
                "a removed player starts with a fresh bucket");
    }
}
