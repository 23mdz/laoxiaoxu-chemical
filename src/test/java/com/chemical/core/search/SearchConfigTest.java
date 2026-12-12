package com.chemical.core.search;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchConfigTest
{
    @TempDir
    Path tempDir;

    @Test
    void missingFileYieldsOfflineDefaults()
    {
        SearchConfig config = SearchConfig.load(tempDir.resolve("search.json"));
        assertFalse(config.enabled());
        assertFalse(config.allowNetwork());
        assertEquals(SearchConfig.DEFAULT_PROVIDER, config.provider());
        assertEquals(SearchConfig.DEFAULT_ENDPOINT, config.endpoint());
        assertEquals(SearchConfig.DEFAULT_MAX_RESULTS, config.maxResults());
        assertEquals(SearchConfig.DEFAULT_TIMEOUT_MS, config.timeoutMs());
    }

    @Test
    void malformedFileYieldsOfflineDefaults() throws IOException
    {
        Path file = tempDir.resolve("search.json");
        Files.writeString(file, "{ this is not json", StandardCharsets.UTF_8);
        SearchConfig config = SearchConfig.load(file);
        assertFalse(config.enabled());
        assertFalse(config.allowNetwork());
        assertEquals(SearchConfig.DEFAULT_PROVIDER, config.provider());
    }

    @Test
    void validFileOverridesEveryValue() throws IOException
    {
        Path file = tempDir.resolve("search.json");
        Files.writeString(file, "{\n"
                + "  \"enabled\": true,\n"
                + "  \"provider\": \"ddg_ia\",\n"
                + "  \"endpoint\": \"https://example.test/instant-answer\",\n"
                + "  \"max_results\": 7,\n"
                + "  \"timeout_ms\": 2500,\n"
                + "  \"allow_network\": true\n"
                + "}", StandardCharsets.UTF_8);
        SearchConfig config = SearchConfig.load(file);
        assertTrue(config.enabled());
        assertTrue(config.allowNetwork());
        assertTrue(config.networkAllowed());
        assertEquals("ddg_ia", config.provider());
        assertEquals("https://example.test/instant-answer", config.endpoint());
        assertEquals(7, config.maxResults());
        assertEquals(2500, config.timeoutMs());
    }

    @Test
    void outOfRangeLimitsAreClamped() throws IOException
    {
        Path file = tempDir.resolve("search.json");
        Files.writeString(file, "{\"max_results\": 999, \"timeout_ms\": 1}", StandardCharsets.UTF_8);
        SearchConfig high = SearchConfig.load(file);
        assertEquals(SearchConfig.MAX_RESULTS_LIMIT, high.maxResults());
        assertEquals(SearchConfig.MIN_TIMEOUT_MS, high.timeoutMs());

        Files.writeString(file, "{\"max_results\": -3, \"timeout_ms\": 999999}", StandardCharsets.UTF_8);
        SearchConfig low = SearchConfig.load(file);
        assertEquals(SearchConfig.MIN_MAX_RESULTS, low.maxResults());
        assertEquals(SearchConfig.MAX_TIMEOUT_MS, low.timeoutMs());
    }

    @Test
    void blankEndpointFallsBackToDdgDefault() throws IOException
    {
        Path file = tempDir.resolve("search.json");
        Files.writeString(file, "{\"provider\": \"ddg_ia\", \"endpoint\": \"\"}", StandardCharsets.UTF_8);
        assertEquals(SearchConfig.DEFAULT_ENDPOINT, SearchConfig.load(file).endpoint());
    }

    @Test
    void templateIsWrittenOnceAndStaysDisabled() throws IOException
    {
        Path file = tempDir.resolve("chemical").resolve("search.json");
        assertTrue(SearchConfig.writeTemplate(file));
        assertTrue(Files.isRegularFile(file));
        SearchConfig created = SearchConfig.load(file);
        assertFalse(created.enabled());
        assertFalse(created.allowNetwork());

        Files.writeString(file, "{\"enabled\": true, \"allow_network\": true}", StandardCharsets.UTF_8);
        assertFalse(SearchConfig.writeTemplate(file), "existing config must never be overwritten");
        assertTrue(SearchConfig.load(file).enabled());
    }
}
