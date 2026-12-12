package com.chemical.core.search;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;

/**
 * Provenance URL gate for search results and knowledge entries.
 *
 * <p>Only absolute {@code http} / {@code https} URLs with a host are accepted.
 * The gate also rejects credentials in the URL, control characters, whitespace
 * and anything longer than {@link #MAX_URL_CHARS}. Search results are never
 * fetched: the URL is only kept as a citation for the review gate.</p>
 */
public final class SearchUrls
{
    /** Longest URL accepted from a provider or stored in the knowledge base. */
    public static final int MAX_URL_CHARS = 2048;

    private SearchUrls()
    {
    }

    /**
     * Returns the trimmed URL when it is an absolute http(s) URL with a host,
     * otherwise {@code null}.
     */
    public static String sanitize(String raw)
    {
        if (raw == null) return null;
        String url = raw.trim();
        if (url.isEmpty() || url.length() > MAX_URL_CHARS) return null;
        for (int i = 0; i < url.length(); i++)
        {
            char c = url.charAt(i);
            if (c <= 0x20 || c == 0x7f) return null;
        }
        try
        {
            URI uri = new URI(url);
            if (!uri.isAbsolute() || uri.getScheme() == null) return null;
            String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
            if (!scheme.equals("http") && !scheme.equals("https")) return null;
            String host = uri.getHost();
            if (host == null || host.isBlank()) return null;
            if (uri.getUserInfo() != null) return null;
            return url;
        }
        catch (URISyntaxException e)
        {
            return null;
        }
    }

    /** {@code true} when {@link #sanitize(String)} accepts the URL. */
    public static boolean isHttpUrl(String raw)
    {
        return sanitize(raw) != null;
    }

    /**
     * Like {@link #sanitize(String)} but throws instead of returning
     * {@code null}; used where a result entry must carry a valid provenance URL.
     */
    public static String require(String raw)
    {
        String url = sanitize(raw);
        if (url == null)
        {
            throw new IllegalArgumentException("provenance URL must be an absolute http(s) URL");
        }
        return url;
    }
}
