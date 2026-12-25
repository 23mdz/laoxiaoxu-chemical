package com.chemical.core.guide;

/**
 * Pure translation from the guide screen's current view + stored server entry
 * into one P2b update action.
 *
 * <p>The screen never sends arbitrary flags; it derives the intent from the
 * player's page and close action, and the server derives the stored state from
 * the action. The planner mirrors the server's monotonic flags (a completed or
 * skipped flag is never cleared by a normal update; only an explicit RESET
 * clears it) and returns {@code action == null} when nothing changed, so an
 * idle close or a completed guide does not emit a no-op packet.</p>
 */
public final class GuideIntent
{
    /**
     * One planned update. {@code changed == false} means no packet is needed.
     * {@code lastPage} is the wire page and {@code completed}/{@code skipped}
     * are the action's validated flags (PAGE uses false/false, COMPLETE uses
     * completed=true, SKIP uses skipped=true).
     */
    public record Plan(GuideAction action, int lastPage, boolean completed, boolean skipped)
    {
        public boolean changed()
        {
            return action != null;
        }
    }

    private GuideIntent()
    {
    }

    /**
     * @param current    server mirror entry (revision/op id are ignored here)
     * @param page       current flat page index in {@code [0, totalPages)}
     * @param totalPages number of pages of the locally installed guide
     * @param closing    true when the player is closing the screen
     */
    public static Plan plan(GuideProgressEntry current, int page, int totalPages, boolean closing)
    {
        if (current == null) current = GuideProgressEntry.EMPTY;
        if (totalPages < 1 || page < 0 || page >= totalPages)
            return new Plan(null, 0, false, false);
        boolean atLastPage = page == totalPages - 1;
        boolean completed = current.completed() || atLastPage;
        boolean skipped = current.skipped() || (!completed && closing);
        boolean changed = page != current.lastPage() || completed != current.completed()
                || skipped != current.skipped();
        if (!changed) return new Plan(null, page, false, false);

        if (atLastPage && !current.completed())
            return new Plan(GuideAction.COMPLETE, page, true, false);
        if (!completed && closing)
            return new Plan(GuideAction.SKIP, page, false, true);
        return new Plan(GuideAction.PAGE, page, false, false);
    }
}
