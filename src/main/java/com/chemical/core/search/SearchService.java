package com.chemical.core.search;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Search session and hard review gate.
 *
 * <p>Flow: {@link #search(String)} asks the configured provider (only when the
 * feature and the network gate are open) and keeps the hits in memory. Nothing
 * touches the knowledge store or any simulation data until a player calls
 * {@link #adopt(int, String)}; {@link #reject(int)} only discards the review
 * item. Both the feature flag and the network flag are checked here as well as
 * inside the provider, so a call with {@code enabled=false} can never reach the
 * network.</p>
 */
public final class SearchService
{
    /** Longest accepted query; longer input is rejected before any request. */
    public static final int MAX_QUERY_CHARS = 200;
    /** Hard cap of review items kept from one search. */
    public static final int MAX_PENDING = SearchConfig.MAX_RESULTS_LIMIT;

    private final SearchConfig config;
    private final SearchProvider provider;
    private final KnowledgeStore knowledge;
    private final List<PendingResult> pending = new ArrayList<>();
    private String pendingQuery = "";

    public SearchService(SearchConfig config, SearchProvider provider, KnowledgeStore knowledge)
    {
        this.config = Objects.requireNonNull(config, "config");
        this.provider = Objects.requireNonNull(provider, "provider");
        this.knowledge = Objects.requireNonNull(knowledge, "knowledge");
    }

    public SearchConfig config()
    {
        return config;
    }

    public SearchProvider provider()
    {
        return provider;
    }

    public KnowledgeStore knowledge()
    {
        return knowledge;
    }

    /** Query of the current review list, empty when there is none. */
    public synchronized String pendingQuery()
    {
        return pendingQuery;
    }

    /** Immutable snapshot of the current review list. */
    public synchronized List<PendingResult> pending()
    {
        return List.copyOf(pending);
    }

    /**
     * Runs one search. Returns {@link SearchStatus#DISABLED} without calling
     * the provider unless both {@code enabled} and {@code allow_network} are
     * true; a new search always replaces the review list.
     */
    public synchronized SearchResponse search(String rawQuery)
    {
        pending.clear();
        pendingQuery = "";
        String query = SearchTexts.normalizeQuery(rawQuery);
        if (query == null)
        {
            return SearchResponse.error("query must be 1.." + MAX_QUERY_CHARS
                    + " characters without control characters");
        }
        if (!config.enabled())
        {
            return SearchResponse.disabled("online knowledge search is disabled (enabled=false)");
        }
        if (!config.allowNetwork())
        {
            return SearchResponse.disabled("online knowledge search is blocked by allow_network=false");
        }

        List<SearchResult> raw;
        try
        {
            raw = provider.search(query, config.maxResults());
        }
        catch (RuntimeException e)
        {
            SearchLog.warn("Search provider {} failed: {}", provider.id(), e.toString());
            return SearchResponse.error("provider " + provider.id() + " failed: " + e.getMessage());
        }
        List<SearchResult> results = sanitize(raw, config.maxResults());
        if (results.isEmpty())
        {
            String reason = provider.lastFailureReason();
            String message = "no results from " + provider.id();
            if (reason != null && !reason.isBlank()) message += ": " + reason;
            return SearchResponse.empty(message);
        }
        pendingQuery = query;
        for (SearchResult result : results) pending.add(new PendingResult(result));
        return SearchResponse.ok(results);
    }

    /**
     * Adopts review item {@code index} (1-based) into the knowledge store.
     * The optional {@code text} overrides the stored value; otherwise the
     * result snippet (or title) is used.
     */
    public synchronized ReviewResult adopt(int index, String text)
    {
        if (pending.isEmpty())
        {
            return ReviewResult.failed("no pending results; run /chemical search <query> first");
        }
        if (index < 1 || index > pending.size())
        {
            return ReviewResult.failed("index must be 1.." + pending.size());
        }
        PendingResult review = pending.get(index - 1);
        if (review.adopted())
        {
            return ReviewResult.failed("result #" + index + " was already adopted");
        }
        if (review.rejected())
        {
            return ReviewResult.failed("result #" + index + " was rejected");
        }
        String body = text == null ? "" : SearchTexts.clip(text, KnowledgeEntry.MAX_TEXT_CHARS);
        if (body.isEmpty()) body = review.result().snippet();
        if (body.isEmpty()) body = review.result().title();
        KnowledgeEntry entry;
        try
        {
            entry = KnowledgeEntry.userAdopted(pendingQuery, review.result().title(),
                    review.result().url(), Instant.now(), body);
        }
        catch (IllegalArgumentException e)
        {
            return ReviewResult.failed(e.getMessage());
        }
        if (!knowledge.add(entry))
        {
            return ReviewResult.failed("could not persist knowledge entry: " + knowledge.lastError());
        }
        review.markAdopted();
        return ReviewResult.adopted(entry, review.result());
    }

    /** Rejects review item {@code index} (1-based); nothing is persisted. */
    public synchronized ReviewResult reject(int index)
    {
        if (pending.isEmpty())
        {
            return ReviewResult.failed("no pending results; run /chemical search <query> first");
        }
        if (index < 1 || index > pending.size())
        {
            return ReviewResult.failed("index must be 1.." + pending.size());
        }
        PendingResult review = pending.get(index - 1);
        if (review.adopted())
        {
            return ReviewResult.failed("result #" + index + " was adopted and cannot be rejected");
        }
        if (review.rejected())
        {
            return ReviewResult.failed("result #" + index + " was already rejected");
        }
        review.markRejected();
        return ReviewResult.rejected(review.result());
    }

    /**
     * Drops unsafe results: invalid provenance URLs, duplicates and anything
     * beyond the configured limit. Provider order is preserved.
     */
    private static List<SearchResult> sanitize(List<SearchResult> raw, int limit)
    {
        if (raw == null || raw.isEmpty()) return List.of();
        List<SearchResult> results = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (SearchResult result : raw)
        {
            if (results.size() >= Math.max(1, limit)) break;
            if (result == null) continue;
            String url = SearchUrls.sanitize(result.url());
            if (url == null) continue;
            String key = result.title().toLowerCase(Locale.ROOT) + "\n" + url.toLowerCase(Locale.ROOT);
            if (!seen.add(key)) continue;
            results.add(result);
        }
        return List.copyOf(results);
    }
}
