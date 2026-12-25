package com.chemical.core.guide;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2b client intent planning (ADR-001 D6): page turns, reaching the last page,
 * closing before/after completion and monotonic flags translate into exactly
 * one validated action, with no packet for a no-op. The same planner is used by
 * {@code ContentGuideScreen.sendServerProgress}.
 */
class GuideIntentTest
{
    private static final GuideProgressEntry EMPTY = GuideProgressEntry.EMPTY;

    private static GuideProgressEntry entry(int revision, int page, boolean completed,
                                            boolean skipped)
    {
        return new GuideProgressEntry(revision, page, completed, skipped, "op-old");
    }

    @Test
    void pageTurnSendsPage()
    {
        GuideIntent.Plan plan = GuideIntent.plan(EMPTY, 1, 3, false);
        assertEquals(GuideAction.PAGE, plan.action());
        assertEquals(1, plan.lastPage());
        assertFalse(plan.completed());
        assertFalse(plan.skipped());
        assertTrue(plan.changed());
    }

    @Test
    void reachingTheLastPageCompletes()
    {
        GuideIntent.Plan plan = GuideIntent.plan(EMPTY, 2, 3, false);
        assertEquals(GuideAction.COMPLETE, plan.action());
        assertEquals(2, plan.lastPage());
        assertTrue(plan.completed());
        assertFalse(plan.skipped());
    }

    @Test
    void closingBeforeTheLastPageSkips()
    {
        GuideIntent.Plan plan = GuideIntent.plan(EMPTY, 1, 3, true);
        assertEquals(GuideAction.SKIP, plan.action());
        assertEquals(1, plan.lastPage());
        assertFalse(plan.completed());
        assertTrue(plan.skipped());
    }

    @Test
    void closingAtTheLastPageCompletesInsteadOfSkipping()
    {
        GuideIntent.Plan plan = GuideIntent.plan(EMPTY, 2, 3, true);
        assertEquals(GuideAction.COMPLETE, plan.action());
        assertTrue(plan.completed());
        assertFalse(plan.skipped());
    }

    @Test
    void unchangedClosingIsANoOp()
    {
        GuideIntent.Plan completed = GuideIntent.plan(
                entry(2, 2, true, false), 2, 3, true);
        assertNull(completed.action());
        assertFalse(completed.changed());

        GuideIntent.Plan skipped = GuideIntent.plan(
                entry(1, 1, false, true), 1, 3, true);
        assertNull(skipped.action());
        assertFalse(skipped.changed());

        GuideIntent.Plan completedAndSkipped = GuideIntent.plan(
                entry(3, 2, true, true), 2, 3, true);
        assertNull(completedAndSkipped.action(),
                "monotonic server flags keep a completed+skipped guide unchanged");
    }

    @Test
    void pageChangesKeepMonotonicFlagsOnTheServer()
    {
        GuideIntent.Plan skippedTurn = GuideIntent.plan(
                entry(1, 1, false, true), 0, 3, false);
        assertEquals(GuideAction.PAGE, skippedTurn.action());
        assertEquals(0, skippedTurn.lastPage());
        assertFalse(skippedTurn.skipped(),
                "PAGE never clears the server's skipped flag");

        GuideIntent.Plan closingWithNewPage = GuideIntent.plan(
                entry(1, 0, false, false), 1, 3, true);
        assertEquals(GuideAction.SKIP, closingWithNewPage.action());
        assertEquals(1, closingWithNewPage.lastPage());
        assertTrue(closingWithNewPage.skipped());

        GuideIntent.Plan completedTurnBack = GuideIntent.plan(
                entry(2, 2, true, false), 1, 3, false);
        assertEquals(GuideAction.PAGE, completedTurnBack.action());
        assertEquals(1, completedTurnBack.lastPage());
    }

    @Test
    void skippedGuideReachingTheLastPageCompletes()
    {
        GuideIntent.Plan plan = GuideIntent.plan(entry(1, 1, false, true), 2, 3, true);
        assertEquals(GuideAction.COMPLETE, plan.action());
        assertTrue(plan.completed());
        assertFalse(plan.skipped(),
                "COMPLETE action must carry skipped=false; the server keeps the old skip");
    }

    @Test
    void onePageGuideCompletesAndInvalidPagesAreIgnored()
    {
        GuideIntent.Plan onePage = GuideIntent.plan(EMPTY, 0, 1, false);
        assertEquals(GuideAction.COMPLETE, onePage.action());
        assertTrue(onePage.completed());

        assertFalse(GuideIntent.plan(EMPTY, -1, 3, false).changed());
        assertFalse(GuideIntent.plan(EMPTY, 3, 3, false).changed());
        assertFalse(GuideIntent.plan(EMPTY, 0, 0, false).changed());
    }
}
