package com.chemical.core.search;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Immutable network search configuration, read from
 * {@code config/chemical/search.json}.
 *
 * <p>Defaults are deliberately offline: {@code enabled=false},
 * {@code allow_network=false} and provider {@code ddg_ia} with the DuckDuckGo
 * Instant Answer endpoint. A missing or malformed file yields these defaults,
 * so the mod never starts calling the network because of a broken config.</p>
 */
public final class SearchConfig
{
    public static final String DEFAULT_PROVIDER = "ddg_ia";
    public static final String DEFAULT_ENDPOINT = "https://api.duckduckgo.com/";
    public static final int DEFAULT_MAX_RESULTS = 5;
    public static final int DEFAULT_TIMEOUT_MS = 10_000;
    public static final int MIN_MAX_RESULTS = 1;
    public static final int MAX_RESULTS_LIMIT = 20;
    public static final int MIN_TIMEOUT_MS = 1_000;
    public static final int MAX_TIMEOUT_MS = 30_000;

    private final boolean enabled;
    private final String provider;
    private final String endpoint;
    private final int maxResults;
    private final int timeoutMs;
    private final boolean allowNetwork;

    public SearchConfig(boolean enabled, String provider, String endpoint, int maxResults,
                        int timeoutMs, boolean allowNetwork)
    {
        this.enabled = enabled;
        String normalizedProvider = SearchTexts.clip(provider, 64).toLowerCase(Locale.ROOT);
        this.provider = normalizedProvider.isEmpty() ? DEFAULT_PROVIDER : normalizedProvider;
        String normalizedEndpoint = SearchTexts.clip(endpoint, SearchUrls.MAX_URL_CHARS);
        if (normalizedEndpoint.isEmpty() && this.provider.equals(DEFAULT_PROVIDER))
        {
            normalizedEndpoint = DEFAULT_ENDPOINT;
        }
        this.endpoint = normalizedEndpoint;
        this.maxResults = clamp(maxResults, MIN_MAX_RESULTS, MAX_RESULTS_LIMIT);
        this.timeoutMs = clamp(timeoutMs, MIN_TIMEOUT_MS, MAX_TIMEOUT_MS);
        this.allowNetwork = allowNetwork;
    }

    /** Offline defaults: enabled=false, allow_network=false, provider ddg_ia. */
    public static SearchConfig defaults()
    {
        return new SearchConfig(false, DEFAULT_PROVIDER, DEFAULT_ENDPOINT, DEFAULT_MAX_RESULTS,
                DEFAULT_TIMEOUT_MS, false);
    }

    /**
     * Reads the config file. Missing, unreadable or malformed files return
     * {@link #defaults()}; out-of-range limits are clamped, never trusted.
     */
    public static SearchConfig load(Path file)
    {
        if (file == null || !Files.isRegularFile(file)) return defaults();
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            if (!root.isJsonObject()) return defaults();
            JsonObject object = root.getAsJsonObject();
            return new SearchConfig(
                    bool(object, "enabled", false),
                    text(object, "provider", DEFAULT_PROVIDER),
                    text(object, "endpoint", ""),
                    integer(object, "max_results", DEFAULT_MAX_RESULTS),
                    integer(object, "timeout_ms", DEFAULT_TIMEOUT_MS),
                    bool(object, "allow_network", false));
        }
        catch (Exception e)
        {
            SearchLog.warn("Ignoring malformed search config {}: {}", file, e.toString());
            return defaults();
        }
    }

    /**
     * Writes the disabled default template when the file does not exist yet.
     * Existing files are never overwritten.
     *
     * @return {@code true} when a template was written
     */
    public static boolean writeTemplate(Path file)
    {
        if (file == null) return false;
        try
        {
            if (Files.exists(file)) return false;
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(file, defaultJson(), StandardCharsets.UTF_8);
            return true;
        }
        catch (IOException e)
        {
            SearchLog.warn("Could not write default search config {}: {}", file, e.toString());
            return false;
        }
    }

    /** Pretty JSON template matching {@link #defaults()}. */
    public static String defaultJson()
    {
        return "{\n"
                + "  \"enabled\": false,\n"
                + "  \"provider\": \"" + DEFAULT_PROVIDER + "\",\n"
                + "  \"endpoint\": \"" + DEFAULT_ENDPOINT + "\",\n"
                + "  \"max_results\": " + DEFAULT_MAX_RESULTS + ",\n"
                + "  \"timeout_ms\": " + DEFAULT_TIMEOUT_MS + ",\n"
                + "  \"allow_network\": false\n"
                + "}\n";
    }

    public boolean enabled()
    {
        return enabled;
    }

    public String provider()
    {
        return provider;
    }

    public String endpoint()
    {
        return endpoint;
    }

    public int maxResults()
    {
        return maxResults;
    }

    public int timeoutMs()
    {
        return timeoutMs;
    }

    public boolean allowNetwork()
    {
        return allowNetwork;
    }

    /** {@code true} only when both the feature and the network gate are open. */
    public boolean networkAllowed()
    {
        return enabled && allowNetwork;
    }

    private static int clamp(int value, int min, int max)
    {
        return Math.max(min, Math.min(max, value));
    }

    private static String text(JsonObject object, String key, String fallback)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive()) return fallback;
        return value.getAsString();
    }

    private static boolean bool(JsonObject object, String key, boolean fallback)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
        {
            return fallback;
        }
        return value.getAsBoolean();
    }

    private static int integer(JsonObject object, String key, int fallback)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber())
        {
            return fallback;
        }
        return value.getAsInt();
    }
}
