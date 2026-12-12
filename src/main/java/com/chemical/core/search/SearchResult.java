package com.chemical.core.search;

/**
 * One reviewable search hit. The record is the only shape that leaves a
 * {@link SearchProvider}; providers must not write results to any game data.
 *
 * @param title      display title, clipped to 500 characters
 * @param snippet    plain-text excerpt, clipped to 8192 characters
 * @param url        provenance URL, absolute http(s) only
 * @param provider   provider id that produced the hit
 * @param confidence provenance confidence, {@code estimated} for online data
 */
public record SearchResult(String title, String snippet, String url, String provider, String confidence)
{
    /** Default provenance confidence of an online search hit. */
    public static final String CONFIDENCE_ESTIMATED = "estimated";

    public SearchResult
    {
        title = SearchTexts.clip(title, 500);
        snippet = SearchTexts.clip(snippet, 8192);
        url = SearchUrls.require(url);
        provider = SearchTexts.clip(provider, 32);
        if (provider.isEmpty()) provider = "custom";
        confidence = SearchTexts.clip(confidence, 32);
        if (confidence.isEmpty()) confidence = CONFIDENCE_ESTIMATED;
    }
}
