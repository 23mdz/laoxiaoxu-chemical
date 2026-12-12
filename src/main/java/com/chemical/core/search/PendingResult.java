package com.chemical.core.search;

/**
 * One in-memory review item: the search hit plus its review state. Review
 * state is reset by the next search; only adopted items reach the knowledge
 * store. Rejected/adopted items stay in the list so the chat numbering does
 * not shift under the player.
 */
public final class PendingResult
{
    private final SearchResult result;
    private boolean adopted;
    private boolean rejected;

    PendingResult(SearchResult result)
    {
        this.result = result;
    }

    public SearchResult result()
    {
        return result;
    }

    public boolean adopted()
    {
        return adopted;
    }

    public boolean rejected()
    {
        return rejected;
    }

    void markAdopted()
    {
        adopted = true;
    }

    void markRejected()
    {
        rejected = true;
    }
}
