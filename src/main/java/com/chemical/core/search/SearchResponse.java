package com.chemical.core.search;

import java.util.List;

/**
 * Result of one {@link SearchService#search(String)} call. Results are kept
 * in memory for the review gate only; nothing is persisted here.
 *
 * @param status   outcome
 * @param results  immutable hit list (empty unless {@code status == OK})
 * @param message  human-readable diagnostic, never {@code null}
 */
public record SearchResponse(SearchStatus status, List<SearchResult> results, String message)
{
    public SearchResponse
    {
        status = status == null ? SearchStatus.ERROR : status;
        results = results == null ? List.of() : List.copyOf(results);
        message = message == null ? "" : message;
    }

    public static SearchResponse ok(List<SearchResult> results)
    {
        return new SearchResponse(SearchStatus.OK, results, "");
    }

    public static SearchResponse disabled(String message)
    {
        return new SearchResponse(SearchStatus.DISABLED, List.of(), message);
    }

    public static SearchResponse empty(String message)
    {
        return new SearchResponse(SearchStatus.EMPTY, List.of(), message);
    }

    public static SearchResponse error(String message)
    {
        return new SearchResponse(SearchStatus.ERROR, List.of(), message);
    }

    public boolean hasResults()
    {
        return status == SearchStatus.OK && !results.isEmpty();
    }
}
