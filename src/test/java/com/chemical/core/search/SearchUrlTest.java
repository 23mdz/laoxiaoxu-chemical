package com.chemical.core.search;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchUrlTest
{
    @Test
    void acceptsAbsoluteHttpAndHttpsUrls()
    {
        assertEquals("https://en.wikipedia.org/wiki/Sulfuric_acid",
                SearchUrls.sanitize("https://en.wikipedia.org/wiki/Sulfuric_acid"));
        assertEquals("http://example.com/a?b=c",
                SearchUrls.sanitize("  http://example.com/a?b=c  "));
        assertTrue(SearchUrls.isHttpUrl("HTTPS://example.com/x"));
    }

    @Test
    void rejectsNonHttpSchemesAndRelativeUrls()
    {
        assertNull(SearchUrls.sanitize("javascript:alert(1)"));
        assertNull(SearchUrls.sanitize("file:///etc/passwd"));
        assertNull(SearchUrls.sanitize("ftp://example.com/file"));
        assertNull(SearchUrls.sanitize("data:text/html,<script>alert(1)</script>"));
        assertNull(SearchUrls.sanitize("//example.com/path"));
        assertNull(SearchUrls.sanitize("example.com/path"));
        assertNull(SearchUrls.sanitize(""));
        assertNull(SearchUrls.sanitize(null));
    }

    @Test
    void rejectsOverlongUrlsAndControlCharacters()
    {
        String longUrl = "https://example.com/" + "a".repeat(SearchUrls.MAX_URL_CHARS);
        assertNull(SearchUrls.sanitize(longUrl));
        assertNull(SearchUrls.sanitize("https://example.com/a\nb"));
        assertNull(SearchUrls.sanitize("https://example.com/a\tb"));
        assertNull(SearchUrls.sanitize("https://example.com/a b"));
    }

    @Test
    void rejectsCredentialsInUrl()
    {
        assertNull(SearchUrls.sanitize("https://user:secret@example.com/"));
        assertNull(SearchUrls.sanitize("https://user@example.com/"));
    }

    @Test
    void searchResultRequiresValidProvenanceUrl()
    {
        assertThrows(IllegalArgumentException.class,
                () -> new SearchResult("t", "s", "javascript:alert(1)", "fake", "estimated"));
        assertThrows(IllegalArgumentException.class,
                () -> new SearchResult("t", "s", "", "fake", "estimated"));

        SearchResult result = new SearchResult("  title  ", "  snippet  ",
                "https://example.com/x", "", "");
        assertEquals("title", result.title());
        assertEquals("snippet", result.snippet());
        assertEquals("custom", result.provider());
        assertEquals(SearchResult.CONFIDENCE_ESTIMATED, result.confidence());
        assertFalse(SearchUrls.isHttpUrl("javascript:alert(1)"));
    }
}
