package com.chemical.core.search;

/**
 * Outcome of a review action ({@code adopt} / {@code reject}). A successful
 * adoption carries the persisted {@link KnowledgeEntry}.
 */
public record ReviewResult(boolean ok, String message, KnowledgeEntry entry, SearchResult result)
{
    public static ReviewResult adopted(KnowledgeEntry entry, SearchResult result)
    {
        return new ReviewResult(true, "adopted", entry, result);
    }

    public static ReviewResult rejected(SearchResult result)
    {
        return new ReviewResult(true, "rejected", null, result);
    }

    public static ReviewResult failed(String message)
    {
        return new ReviewResult(false, message, null, null);
    }
}
