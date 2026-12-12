/**
 * Offline-first, review-gated knowledge search (V3.4): an SPI for online
 * sources, a read-only configuration object, an in-memory review queue and the
 * persistent knowledge store.
 *
 * <h2>Problem it solves</h2>
 * <p>Players may want an external reference for a substance, but the mod must
 * not turn gameplay into downloaded facts. This package fetches candidate
 * citations through {@link com.chemical.core.search.SearchProvider}, keeps them
 * as {@link com.chemical.core.search.PendingResult}s, and only writes a
 * {@link com.chemical.core.search.KnowledgeEntry} after an explicit player
 * {@code adopt}; a rejected hit is discarded. Nothing here touches simulation
 * data or Minecraft classes, so the whole gate can be tested headless.</p>
 *
 * <h2>Invariants</h2>
 * <ul>
 *   <li>The feature is <strong>off by default</strong>
 *       ({@code enabled=false}, {@code allow_network=false}); the network is
 *       reached only when both flags are open, and both are checked here as
 *       well as inside the provider.</li>
 *   <li>{@link com.chemical.core.search.SearchProvider#search(String, int)}
 *       never throws: a disabled/timeout/non-2xx/malformed result yields an
 *       empty list and records the reason in
 *       {@link com.chemical.core.search.SearchProvider#lastFailureReason()}.</li>
 *   <li>Only absolute {@code http(s)} URLs survive the review gate; queries
 *       longer than {@value com.chemical.core.search.SearchService#MAX_QUERY_CHARS}
 *       characters and limits outside the configured bounds are rejected or
 *       clamped, never trusted.</li>
 *   <li>A missing or malformed config/store file falls back to the offline
 *       defaults / an empty store and reports the error; it never crashes the
 *       server.</li>
 *   <li>Search results are citations, never page contents; the mod does not
 *       download or interpret third-party text.</li>
 * </ul>
 *
 * <h2>Dependency direction</h2>
 * <p><strong>This is a {@code core} package: it imports no Minecraft classes
 * (verified by {@code CoreNoMinecraftTest}) and no game-layer package.</strong>
 * Its only non-JDK dependency is Gson. The command layer
 * ({@code com.chemical.command}) owns the user-facing review gate and depends
 * on this package; this package never imports the command layer.</p>
 *
 * <h2>Callers</h2>
 * <ul>
 *   <li>{@code com.chemical.command} — {@code /chemical search},
 *       {@code /chemical knowledge adopt|reject|list}.</li>
 *   <li>{@link com.chemical.core.search.DdgProvider} — the shipped
 *       DuckDuckGo Instant Answer implementation of the SPI.</li>
 *   <li>JUnit suites — disabled-by-default, URL validation, persistence and
 *       malformed-input behaviour with a fake provider/transport.</li>
 * </ul>
 */
package com.chemical.core.search;
