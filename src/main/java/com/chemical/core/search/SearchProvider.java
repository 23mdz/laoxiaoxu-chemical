package com.chemical.core.search;

import java.util.List;

/**
 * Service provider interface for online knowledge sources. A provider adapts
 * one search API (DuckDuckGo Instant Answer, a custom JSON endpoint, ...) and
 * returns reviewable {@link SearchResult}s; it never writes to game data and
 * never interprets the returned pages (URLs are citations, not downloads).
 *
 * <h2>Contract</h2>
 * <ul>
 *   <li>{@link #search(String, int)} returns an empty list on every failure
 *       (disabled, timeout, non-2xx status, malformed JSON) and records the
 *       reason for {@link #lastFailureReason()}; it must not throw.</li>
 *   <li>Returned URLs must be absolute http(s) URLs; the review gate rejects
 *       anything else.</li>
 *   <li>Implementations must be stateless apart from the last failure reason
 *       and must be safe to call from a background thread.</li>
 * </ul>
 *
 * <h2>Problem</h2>
 * <p>One adapter per online source, so the review gate and the configuration
 * stay source-agnostic and a fake provider can drive the JUnit suite offline.</p>
 *
 * <h2>Invariants</h2>
 * <p>Summarised by the contract above: no exception on any failure, empty list
 * plus a recorded reason, absolute URLs only, and no side effects on game data
 * or the knowledge store (adoption is {@link SearchService}'s job).</p>
 *
 * <h2>Callers</h2>
 * <p>{@link SearchService} calls {@link #search(String, int)} and reads
 * {@link #lastFailureReason()}; {@link DdgProvider} and custom-endpoint
 * implementations are the shipped providers; tests substitute a fake provider.
 * Never called directly by the command layer.</p>
 */
public interface SearchProvider
{
    /** Stable provider id, e.g. {@code ddg_ia} or {@code custom}. */
    String id();

    /** Human-readable provider name shown by the review commands. */
    String displayName();

    /**
     * Searches for {@code query} and returns at most {@code limit} hits.
     * Never throws: network and JSON failures yield an empty list.
     */
    List<SearchResult> search(String query, int limit);

    /**
     * Diagnostic reason of the last failed search, or an empty string when the
     * last search succeeded. Not part of the wire contract; used for logs and
     * the chat review gate.
     */
    default String lastFailureReason()
    {
        return "";
    }
}
