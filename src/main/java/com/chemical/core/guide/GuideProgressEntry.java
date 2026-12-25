package com.chemical.core.guide;

/**
 * One stored server-side progress entry (ADR-001 D6, §8.2).
 *
 * <p>{@code revision} is written only by the server and increases whenever
 * the persisted state actually changes. {@code lastOpId} is the last accepted
 * operation id for idempotent retries. An absent entry is equivalent to
 * {@link #EMPTY}: revision 0, page 0, no flags and no operation id.</p>
 */
public record GuideProgressEntry(int revision, int lastPage, boolean completed,
                                 boolean skipped, String lastOpId)
{
    /** Default entry used for a guide the player has never touched. */
    public static final GuideProgressEntry EMPTY =
            new GuideProgressEntry(0, 0, false, false, "");

    public GuideProgressEntry
    {
        if (revision < 0) throw new IllegalArgumentException("revision must be >= 0: " + revision);
        if (lastPage < 0) throw new IllegalArgumentException("last page must be >= 0: " + lastPage);
        if (lastOpId == null) lastOpId = "";
        if (!lastOpId.isEmpty() && !GuideProgressKey.isValidOpId(lastOpId))
            throw new IllegalArgumentException("invalid last operation id");
    }
}
