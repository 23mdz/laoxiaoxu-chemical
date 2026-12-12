package com.chemical.core.search;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * DuckDuckGo Instant Answer adapter ({@code ddg_ia}): free, no API key, but it
 * only offers abstracts and related topics rather than a full result list.
 *
 * <p>The provider never contacts the network unless the config has both
 * {@code enabled=true} and {@code allow_network=true}. Failures (timeout,
 * non-2xx status, oversized body, malformed JSON) yield an empty list and set
 * {@link #lastFailureReason()}; results are returned to the caller and never
 * written to game data or downloaded from the cited URLs.</p>
 */
public final class DdgProvider implements SearchProvider
{
    public static final String ID = "ddg_ia";
    /** Hard cap on the response body: anything larger is treated as a bad response. */
    public static final int MAX_BODY_BYTES = 262_144;
    /** User agent sent to the API; contains no player or server identity. */
    private static final String USER_AGENT = "ChemicalMod-knowledge-search/1.49";

    /** Transport seam for tests: performs the GET and returns status + body. */
    @FunctionalInterface
    public interface HttpTransport
    {
        HttpResponse get(String url, int timeoutMs) throws Exception;
    }

    /** Raw HTTP response used by {@link HttpTransport}. */
    public record HttpResponse(int status, String body)
    {
    }

    private final SearchConfig config;
    private final HttpTransport transport;
    private volatile String lastFailure = "";

    public DdgProvider(SearchConfig config)
    {
        this(config, DdgProvider::fetch);
    }

    public DdgProvider(SearchConfig config, HttpTransport transport)
    {
        if (config == null) throw new IllegalArgumentException("config");
        if (transport == null) throw new IllegalArgumentException("transport");
        this.config = config;
        this.transport = transport;
    }

    @Override
    public String id()
    {
        return ID;
    }

    @Override
    public String displayName()
    {
        return "DuckDuckGo Instant Answer";
    }

    @Override
    public String lastFailureReason()
    {
        return lastFailure;
    }

    @Override
    public List<SearchResult> search(String query, int limit)
    {
        lastFailure = "";
        String normalized = SearchTexts.normalizeQuery(query);
        if (normalized == null)
        {
            fail("query is blank or longer than " + SearchService.MAX_QUERY_CHARS + " characters");
            return List.of();
        }
        if (!config.networkAllowed())
        {
            fail("network search is disabled (enabled=" + config.enabled()
                    + ", allow_network=" + config.allowNetwork() + ")");
            return List.of();
        }
        String endpoint = SearchUrls.sanitize(config.endpoint());
        if (endpoint == null)
        {
            fail("endpoint is not an absolute http(s) URL");
            return List.of();
        }
        int max = Math.max(1, Math.min(limit, SearchConfig.MAX_RESULTS_LIMIT));
        String url = requestUrl(endpoint, normalized);
        HttpResponse response;
        try
        {
            response = transport.get(url, config.timeoutMs());
        }
        catch (SocketTimeoutException e)
        {
            fail("request timed out after " + config.timeoutMs() + " ms");
            return List.of();
        }
        catch (Exception e)
        {
            fail("request failed: " + e);
            return List.of();
        }
        if (response == null)
        {
            fail("empty HTTP response");
            return List.of();
        }
        if (response.status() < 200 || response.status() >= 300)
        {
            fail("HTTP status " + response.status());
            return List.of();
        }
        if (response.body() == null || response.body().isBlank())
        {
            fail("empty response body");
            return List.of();
        }
        try
        {
            List<SearchResult> results = parse(response.body(), max);
            if (results.isEmpty()) fail("no Instant Answer fields in the response");
            return results;
        }
        catch (RuntimeException e)
        {
            fail("malformed JSON: " + e.getMessage());
            return List.of();
        }
    }

    /** Builds the Instant Answer GET URL for {@code query}. */
    public static String requestUrl(String endpoint, String query)
    {
        String separator = endpoint.contains("?") ? "&" : "?";
        return endpoint + separator
                + "q=" + URLEncoder.encode(query, StandardCharsets.UTF_8)
                + "&format=json&no_html=1&no_redirect=1";
    }

    private List<SearchResult> parse(String body, int limit)
    {
        JsonElement parsed = JsonParser.parseString(body);
        if (!parsed.isJsonObject()) throw new IllegalArgumentException("root is not an object");
        JsonObject root = parsed.getAsJsonObject();
        List<SearchResult> results = new ArrayList<>();

        String heading = string(root, "Heading");
        String abstractText = string(root, "AbstractText");
        String abstractUrl = string(root, "AbstractURL");
        if (!abstractText.isEmpty() && SearchUrls.isHttpUrl(abstractUrl))
        {
            String title = heading.isEmpty() ? titleOf(abstractText) : heading;
            results.add(new SearchResult(title, abstractText, abstractUrl, ID,
                    SearchResult.CONFIDENCE_ESTIMATED));
        }

        JsonElement related = root.get("RelatedTopics");
        if (related != null && related.isJsonArray() && results.size() < limit)
        {
            collectRelated(related.getAsJsonArray(), results, limit);
        }
        if (results.size() > limit) return List.copyOf(results.subList(0, limit));
        return List.copyOf(results);
    }

    private void collectRelated(JsonArray topics, List<SearchResult> results, int limit)
    {
        for (JsonElement element : topics)
        {
            if (results.size() >= limit) return;
            if (element == null || !element.isJsonObject()) continue;
            JsonObject topic = element.getAsJsonObject();
            JsonElement nested = topic.get("Topics");
            if (nested != null && nested.isJsonArray())
            {
                collectRelated(nested.getAsJsonArray(), results, limit);
                continue;
            }
            String text = string(topic, "Text");
            String firstUrl = string(topic, "FirstURL");
            if (text.isEmpty() || !SearchUrls.isHttpUrl(firstUrl)) continue;
            results.add(new SearchResult(titleOf(text), text, firstUrl, ID,
                    SearchResult.CONFIDENCE_ESTIMATED));
        }
    }

    private static String titleOf(String text)
    {
        String title = text;
        int dash = title.indexOf(" - ");
        if (dash > 0) title = title.substring(0, dash);
        return SearchTexts.clip(title, 120);
    }

    private static String string(JsonObject object, String key)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive()) return "";
        return SearchTexts.clip(value.getAsString(), 8192);
    }

    private void fail(String reason)
    {
        lastFailure = SearchTexts.clip(reason, 300);
        SearchLog.warn("DuckDuckGo Instant Answer search failed: {}", lastFailure);
    }

    /** Default transport: one bounded GET, no download of the cited pages. */
    static HttpResponse fetch(String url, int timeoutMs) throws IOException
    {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try
        {
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(timeoutMs);
            connection.setReadTimeout(timeoutMs);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", USER_AGENT);
            int status = connection.getResponseCode();
            InputStream stream = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            String body = "";
            if (stream != null)
            {
                try (InputStream in = stream)
                {
                    byte[] data = in.readNBytes(MAX_BODY_BYTES + 1);
                    if (data.length > MAX_BODY_BYTES)
                    {
                        throw new IOException("response body exceeds " + MAX_BODY_BYTES + " bytes");
                    }
                    body = new String(data, StandardCharsets.UTF_8);
                }
            }
            return new HttpResponse(status, body);
        }
        finally
        {
            connection.disconnect();
        }
    }
}
