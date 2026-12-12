package com.chemical.core.search;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchReviewGateTest
{
    private static final String URL_A = "https://en.wikipedia.org/wiki/Sulfuric_acid";
    private static final String URL_B = "https://example.org/sulfuric-acid-properties";

    @TempDir
    Path tempDir;

    private Path knowledgeFile()
    {
        return tempDir.resolve("chemical").resolve("knowledge.json");
    }

    private SearchService service(SearchConfig config, SearchProvider provider)
    {
        return new SearchService(config, provider, new KnowledgeStore(knowledgeFile()));
    }

    @Test
    void disabledByDefaultNeverCallsTheProvider()
    {
        FakeProvider fake = new FakeProvider(result("Sulfuric acid", URL_A, "acid"));
        SearchService search = service(SearchConfig.defaults(), fake);

        SearchResponse response = search.search("sulfuric acid");
        assertEquals(SearchStatus.DISABLED, response.status());
        assertEquals(0, fake.calls);
        assertTrue(search.pending().isEmpty());
        assertEquals(0, search.knowledge().size());
        assertFalse(Files.exists(knowledgeFile()), "disabled search must not create the knowledge file");
    }

    @Test
    void networkGateNeedsBothFlags()
    {
        SearchConfig enabledOnly = new SearchConfig(true, "ddg_ia", "", 5, 10_000, false);
        FakeProvider fake = new FakeProvider(result("Sulfuric acid", URL_A, "acid"));
        SearchService search = service(enabledOnly, fake);

        assertEquals(SearchStatus.DISABLED, search.search("sulfuric acid").status());
        assertEquals(0, fake.calls);
        assertFalse(enabledOnly.networkAllowed());
    }

    @Test
    void resultsStayInMemoryUntilAdopted()
    {
        FakeProvider fake = new FakeProvider(
                result("Sulfuric acid", URL_A, "mineral acid"),
                result("Properties", URL_B, "density 1.84 g/cm3"));
        SearchService search = service(onlineConfig(), fake);

        SearchResponse response = search.search("  sulfuric   acid  ");
        assertEquals(SearchStatus.OK, response.status());
        assertEquals(2, response.results().size());
        assertEquals("sulfuric acid", search.pendingQuery());
        assertEquals(2, search.pending().size());
        assertFalse(search.pending().get(0).adopted());
        assertFalse(search.pending().get(0).rejected());
        assertEquals(0, search.knowledge().size(), "un-adopted results must not enter the knowledge base");
        assertFalse(Files.exists(knowledgeFile()), "un-adopted results must not be persisted");
    }

    @Test
    void adoptPersistsProvenanceWithOptionalTextOverride()
    {
        FakeProvider fake = new FakeProvider(result("Sulfuric acid", URL_A, "mineral acid"));
        SearchService search = service(onlineConfig(), fake);
        search.search("sulfuric acid");

        ReviewResult adopt = search.adopt(1, "molar mass 98.079 g/mol");
        assertTrue(adopt.ok(), adopt.message());
        KnowledgeEntry entry = adopt.entry();
        assertNotNull(entry);
        assertEquals("sulfuric acid", entry.query());
        assertEquals("Sulfuric acid", entry.title());
        assertEquals(URL_A, entry.url());
        assertEquals("user-adopted", entry.source());
        assertEquals("estimated", entry.confidence());
        assertEquals("molar mass 98.079 g/mol", entry.text());
        assertNotNull(java.time.Instant.parse(entry.adoptedAt()));
        assertEquals(1, search.knowledge().size());
        assertTrue(search.pending().get(0).adopted());

        KnowledgeStore reloaded = new KnowledgeStore(knowledgeFile());
        assertEquals(1, reloaded.size(), "adopted entry must survive a reload");
        assertEquals(URL_A, reloaded.entries().get(0).url());
        assertEquals("user-adopted", reloaded.entries().get(0).source());
        assertEquals("estimated", reloaded.entries().get(0).confidence());
    }

    @Test
    void adoptWithoutTextUsesTheSnippet()
    {
        FakeProvider fake = new FakeProvider(result("Sulfuric acid", URL_A, "  mineral acid  "));
        SearchService search = service(onlineConfig(), fake);
        search.search("sulfuric acid");

        ReviewResult adopt = search.adopt(1, "");
        assertTrue(adopt.ok(), adopt.message());
        assertEquals("mineral acid", adopt.entry().text());
    }

    @Test
    void rejectNeverPersistsAnything()
    {
        FakeProvider fake = new FakeProvider(
                result("Sulfuric acid", URL_A, "mineral acid"),
                result("Properties", URL_B, "density"));
        SearchService search = service(onlineConfig(), fake);
        search.search("sulfuric acid");

        ReviewResult reject = search.reject(2);
        assertTrue(reject.ok(), reject.message());
        assertTrue(search.pending().get(1).rejected());
        assertFalse(search.pending().get(1).adopted());
        assertEquals(0, search.knowledge().size());
        assertFalse(Files.exists(knowledgeFile()));

        ReviewResult adoptRejected = search.adopt(2, null);
        assertFalse(adoptRejected.ok());
        assertTrue(adoptRejected.message().contains("rejected"));
    }

    @Test
    void adoptRejectsBadIndexesAndDuplicates()
    {
        SearchService empty = service(onlineConfig(), new FakeProvider());
        assertFalse(empty.adopt(1, "").ok(), "no pending results");
        assertFalse(empty.reject(1).ok(), "no pending results");

        FakeProvider fake = new FakeProvider(
                result("A", URL_A, "a"), result("B", URL_B, "b"));
        SearchService search = service(onlineConfig(), fake);
        search.search("query");
        assertFalse(search.adopt(0, "").ok());
        assertFalse(search.adopt(3, "").ok());
        assertTrue(search.adopt(1, "").ok());
        assertFalse(search.adopt(1, "").ok(), "already adopted");
        assertEquals(1, search.knowledge().size());
    }

    @Test
    void anotherSearchReplacesThePendingList()
    {
        FakeProvider fake = new FakeProvider(result("A", URL_A, "a"));
        SearchService search = service(onlineConfig(), fake);
        search.search("first");
        assertEquals(1, search.pending().size());

        fake.results = List.of(result("B", URL_B, "b"));
        search.search("second");
        assertEquals(1, search.pending().size());
        assertEquals("second", search.pendingQuery());
        assertEquals(URL_B, search.pending().get(0).result().url());
        assertEquals(0, search.knowledge().size());
    }

    @Test
    void invalidQueriesAreRejectedBeforeTheProvider()
    {
        FakeProvider fake = new FakeProvider(result("A", URL_A, "a"));
        SearchService search = service(onlineConfig(), fake);

        assertEquals(SearchStatus.ERROR, search.search("   ").status());
        assertEquals(SearchStatus.ERROR, search.search(null).status());
        assertEquals(SearchStatus.ERROR, search.search("x".repeat(SearchService.MAX_QUERY_CHARS + 1)).status());
        assertEquals(0, fake.calls);
        assertTrue(search.pending().isEmpty());
    }

    @Test
    void resultsAreCappedAndDeduplicated()
    {
        SearchConfig small = new SearchConfig(true, "ddg_ia", "", 2, 10_000, true);

        FakeProvider capped = new FakeProvider(
                result("A", URL_A, "a"),
                result("B", URL_B, "b"),
                result("C", "https://example.net/c", "c"));
        SearchResponse response = service(small, capped).search("query");
        assertEquals(SearchStatus.OK, response.status());
        assertEquals(2, response.results().size(), "provider limit is honoured");

        FakeProvider duplicated = new FakeProvider(
                result("A", URL_A, "a"),
                result("A", URL_A, "a duplicate"));
        SearchService deduped = service(small, duplicated);
        SearchResponse dedupedResponse = deduped.search("query");
        assertEquals(SearchStatus.OK, dedupedResponse.status());
        assertEquals(1, dedupedResponse.results().size(), "duplicate title+URL is dropped");
        assertEquals(URL_A, dedupedResponse.results().get(0).url());
    }

    @Test
    void emptyProviderReportIncludesTheRecordedReason()
    {
        DdgProvider ddg = new DdgProvider(onlineConfig(),
                (url, timeout) -> new DdgProvider.HttpResponse(500, "down"));
        SearchService search = new SearchService(onlineConfig(),
                ddg, new KnowledgeStore(knowledgeFile()));

        SearchResponse response = search.search("water");
        assertEquals(SearchStatus.EMPTY, response.status());
        assertTrue(response.message().contains("500"), response.message());
        assertEquals(0, search.knowledge().size());
        assertFalse(Files.exists(knowledgeFile()));
    }

    @Test
    void clearPersistsAnEmptyKnowledgeFile() throws IOException
    {
        FakeProvider fake = new FakeProvider(result("A", URL_A, "a"));
        SearchService search = service(onlineConfig(), fake);
        search.search("query");
        assertTrue(search.adopt(1, "stored").ok());
        assertEquals(1, search.knowledge().size());

        assertTrue(search.knowledge().clear());
        assertEquals(0, search.knowledge().size());
        assertTrue(Files.exists(knowledgeFile()));
        assertEquals(0, new KnowledgeStore(knowledgeFile()).size());
        String json = Files.readString(knowledgeFile(), StandardCharsets.UTF_8).trim();
        assertEquals("[]", json);
    }

    @Test
    void malformedKnowledgeFileLoadsEmptyAndIsReported()
    {
        try
        {
            Files.createDirectories(knowledgeFile().getParent());
            Files.writeString(knowledgeFile(), "{ broken", StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError(e);
        }
        KnowledgeStore store = new KnowledgeStore(knowledgeFile());
        assertTrue(store.entries().isEmpty());
        assertFalse(store.lastError().isBlank(), "a broken file must be reported");
        assertEquals(0, store.size());

        KnowledgeEntry entry = KnowledgeEntry.userAdopted("q", "t", URL_A,
                java.time.Instant.parse("2026-12-13T00:00:00Z"), "text");
        assertTrue(store.add(entry));
        assertEquals(1, new KnowledgeStore(knowledgeFile()).size());
    }

    @Test
    void knowledgeEntryRejectsUnsafeUrlOnLoad()
    {
        assertNull(KnowledgeEntry.fromJson(jsonEntry("javascript:alert(1)")));
        KnowledgeEntry safe = KnowledgeEntry.fromJson(jsonEntry(URL_A));
        assertNotNull(safe);
        assertEquals("estimated", safe.confidence());
        assertEquals("user-adopted", safe.source());
        assertNotEquals("javascript:alert(1)", safe.url());
    }

    private static com.google.gson.JsonObject jsonEntry(String url)
    {
        com.google.gson.JsonObject object = new com.google.gson.JsonObject();
        object.addProperty("query", "q");
        object.addProperty("title", "t");
        object.addProperty("url", url);
        object.addProperty("adopted_at", "2026-12-13T00:00:00Z");
        object.addProperty("confidence", "estimated");
        object.addProperty("source", "user-adopted");
        object.addProperty("text", "text");
        return object;
    }

    private static SearchConfig onlineConfig()
    {
        return new SearchConfig(true, "ddg_ia", SearchConfig.DEFAULT_ENDPOINT, 5, 10_000, true);
    }

    private static SearchResult result(String title, String url, String snippet)
    {
        return new SearchResult(title, snippet, url, "fake", "estimated");
    }

    private static final class FakeProvider implements SearchProvider
    {
        private List<SearchResult> results;
        private int calls;

        FakeProvider(SearchResult... results)
        {
            this.results = List.of(results);
        }

        @Override
        public String id()
        {
            return "fake";
        }

        @Override
        public String displayName()
        {
            return "Fake Provider";
        }

        @Override
        public List<SearchResult> search(String query, int limit)
        {
            calls++;
            List<SearchResult> out = new ArrayList<>();
            for (SearchResult result : results)
            {
                if (out.size() >= Math.max(1, limit)) break;
                out.add(result);
            }
            return out;
        }
    }
}
