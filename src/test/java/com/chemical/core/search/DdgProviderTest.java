package com.chemical.core.search;

import org.junit.jupiter.api.Test;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DdgProviderTest
{
    @Test
    void parsesAbstractAndNestedRelatedTopics()
    {
        String json = "{\n"
                + "  \"Heading\": \"Sulfuric acid\",\n"
                + "  \"AbstractText\": \"Sulfuric acid is a mineral acid.\",\n"
                + "  \"AbstractURL\": \"https://en.wikipedia.org/wiki/Sulfuric_acid\",\n"
                + "  \"RelatedTopics\": [\n"
                + "    {\"Text\": \"Sulfuric acid - Wikipedia\", "
                + "\"FirstURL\": \"https://en.wikipedia.org/wiki/Sulfuric_acid\"},\n"
                + "    {\"Name\": \"See also\", \"Topics\": [\n"
                + "      {\"Text\": \"Battery acid - topic\", "
                + "\"FirstURL\": \"https://example.org/battery\"}\n"
                + "    ]}\n"
                + "  ]\n"
                + "}";
        DdgProvider provider = new DdgProvider(onlineConfig("https://api.duckduckgo.com/"),
                (url, timeout) -> new DdgProvider.HttpResponse(200, json));

        List<SearchResult> results = provider.search("sulfuric acid", 10);
        assertEquals(3, results.size());
        assertEquals("Sulfuric acid", results.get(0).title());
        assertEquals("https://en.wikipedia.org/wiki/Sulfuric_acid", results.get(0).url());
        assertEquals("ddg_ia", results.get(0).provider());
        assertEquals("estimated", results.get(0).confidence());
        assertEquals("Sulfuric acid", results.get(1).title());
        assertEquals("Battery acid", results.get(2).title());
        assertEquals("", provider.lastFailureReason());
    }

    @Test
    void respectsResultLimit()
    {
        String json = "{\"AbstractText\": \"A\", \"AbstractURL\": \"https://example.com/a\","
                + "\"RelatedTopics\": ["
                + "{\"Text\": \"B\", \"FirstURL\": \"https://example.com/b\"},"
                + "{\"Text\": \"C\", \"FirstURL\": \"https://example.com/c\"}]}";
        DdgProvider provider = new DdgProvider(onlineConfig("https://api.duckduckgo.com/"),
                (url, timeout) -> new DdgProvider.HttpResponse(200, json));
        assertEquals(2, provider.search("x", 2).size());
    }

    @Test
    void disabledConfigNeverCallsTheTransport()
    {
        SearchConfig disabled = new SearchConfig(false, "ddg_ia", "", 5, 10_000, true);
        AtomicInteger calls = new AtomicInteger();
        DdgProvider provider = new DdgProvider(disabled, (url, timeout) ->
        {
            calls.incrementAndGet();
            return new DdgProvider.HttpResponse(200, "{}");
        });
        assertTrue(provider.search("water", 5).isEmpty());
        assertEquals(0, calls.get());
        assertTrue(provider.lastFailureReason().contains("disabled"));
    }

    @Test
    void allowNetworkFalseNeverCallsTheTransport()
    {
        SearchConfig blocked = new SearchConfig(true, "ddg_ia", "", 5, 10_000, false);
        AtomicInteger calls = new AtomicInteger();
        DdgProvider provider = new DdgProvider(blocked, (url, timeout) ->
        {
            calls.incrementAndGet();
            return new DdgProvider.HttpResponse(200, "{}");
        });
        assertTrue(provider.search("water", 5).isEmpty());
        assertEquals(0, calls.get());
        assertTrue(provider.lastFailureReason().contains("disabled"));
    }

    @Test
    void malformedJsonReturnsEmptyAndRecordsReason()
    {
        DdgProvider provider = new DdgProvider(onlineConfig("https://api.duckduckgo.com/"),
                (url, timeout) -> new DdgProvider.HttpResponse(200, "{not json"));
        assertTrue(provider.search("water", 5).isEmpty());
        assertTrue(provider.lastFailureReason().contains("malformed JSON"),
                provider.lastFailureReason());
    }

    @Test
    void non2xxStatusReturnsEmptyAndRecordsReason()
    {
        DdgProvider provider = new DdgProvider(onlineConfig("https://api.duckduckgo.com/"),
                (url, timeout) -> new DdgProvider.HttpResponse(503, "busy"));
        assertTrue(provider.search("water", 5).isEmpty());
        assertTrue(provider.lastFailureReason().contains("503"), provider.lastFailureReason());
    }

    @Test
    void timeoutReturnsEmptyAndRecordsReason()
    {
        DdgProvider provider = new DdgProvider(onlineConfig("https://api.duckduckgo.com/"),
                (url, timeout) ->
                {
                    throw new SocketTimeoutException("Read timed out");
                });
        assertTrue(provider.search("water", 5).isEmpty());
        assertTrue(provider.lastFailureReason().contains("timed out"), provider.lastFailureReason());
    }

    @Test
    void invalidEndpointIsRejectedBeforeAnyRequest()
    {
        AtomicInteger calls = new AtomicInteger();
        DdgProvider provider = new DdgProvider(
                onlineConfig("file:///etc/passwd"), (url, timeout) ->
                {
                    calls.incrementAndGet();
                    return new DdgProvider.HttpResponse(200, "{}");
                });
        assertTrue(provider.search("water", 5).isEmpty());
        assertEquals(0, calls.get());
        assertTrue(provider.lastFailureReason().contains("endpoint"), provider.lastFailureReason());
    }

    @Test
    void invalidAbstractUrlIsIgnored()
    {
        String json = "{\"AbstractText\": \"A\", \"AbstractURL\": \"javascript:alert(1)\","
                + "\"RelatedTopics\": []}";
        DdgProvider provider = new DdgProvider(onlineConfig("https://api.duckduckgo.com/"),
                (url, timeout) -> new DdgProvider.HttpResponse(200, json));
        assertTrue(provider.search("x", 5).isEmpty());
    }

    @Test
    void requestUrlIsWellFormedAndCarriesOnlyTheQuery()
    {
        String url = DdgProvider.requestUrl("https://api.duckduckgo.com/", "sulfuric acid");
        assertTrue(url.startsWith("https://api.duckduckgo.com/?q=sulfuric+acid"), url);
        assertTrue(url.contains("format=json"), url);
        assertTrue(url.contains("no_html=1"), url);
        assertFalse(url.contains("player"), url);

        String withQuery = DdgProvider.requestUrl("https://example.test/search?lang=en", "water");
        assertTrue(withQuery.startsWith("https://example.test/search?lang=en&q=water"), withQuery);
    }

    private static SearchConfig onlineConfig(String endpoint)
    {
        return new SearchConfig(true, "ddg_ia", endpoint, 5, 10_000, true);
    }
}
