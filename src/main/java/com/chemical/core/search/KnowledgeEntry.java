package com.chemical.core.search;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.time.Instant;

/**
 * One adopted knowledge value. Only the review gate creates these entries
 * (source {@code user-adopted}, confidence {@code estimated}) and only they
 * are written to {@code config/chemical/knowledge.json}.
 *
 * @param query     original search query
 * @param title     result title
 * @param url       provenance URL, absolute http(s) only
 * @param adoptedAt ISO-8601 adoption timestamp
 * @param confidence fixed provenance confidence, {@code estimated}
 * @param source    fixed provenance source, {@code user-adopted}
 * @param text      adopted text, clipped to {@link #MAX_TEXT_CHARS}
 */
public record KnowledgeEntry(String query, String title, String url, String adoptedAt,
                             String confidence, String source, String text)
{
    public static final String CONFIDENCE_ESTIMATED = "estimated";
    public static final String SOURCE_USER_ADOPTED = "user-adopted";
    public static final int MAX_TEXT_CHARS = 8192;

    public KnowledgeEntry
    {
        query = SearchTexts.clip(query, SearchService.MAX_QUERY_CHARS);
        title = SearchTexts.clip(title, 500);
        url = SearchUrls.require(url);
        adoptedAt = SearchTexts.clip(adoptedAt, 64);
        if (adoptedAt.isEmpty()) adoptedAt = Instant.now().toString();
        confidence = SearchTexts.clip(confidence, 32);
        if (confidence.isEmpty()) confidence = CONFIDENCE_ESTIMATED;
        source = SearchTexts.clip(source, 32);
        if (source.isEmpty()) source = SOURCE_USER_ADOPTED;
        text = SearchTexts.clip(text, MAX_TEXT_CHARS);
    }

    /** Builds an entry as the review gate stores it. */
    public static KnowledgeEntry userAdopted(String query, String title, String url,
                                             Instant adoptedAt, String text)
    {
        return new KnowledgeEntry(query, title, url,
                adoptedAt == null ? Instant.now().toString() : adoptedAt.toString(),
                CONFIDENCE_ESTIMATED, SOURCE_USER_ADOPTED, text);
    }

    /** Serializes to the exact {@code knowledge.json} field names. */
    public JsonObject toJson()
    {
        JsonObject object = new JsonObject();
        object.addProperty("query", query);
        object.addProperty("title", title);
        object.addProperty("url", url);
        object.addProperty("adopted_at", adoptedAt);
        object.addProperty("confidence", confidence);
        object.addProperty("source", source);
        object.addProperty("text", text);
        return object;
    }

    /**
     * Parses one stored entry; returns {@code null} when the required
     * provenance (a valid http(s) URL) is missing instead of importing unsafe
     * data into the knowledge base.
     */
    public static KnowledgeEntry fromJson(JsonObject object)
    {
        if (object == null) return null;
        String url = SearchUrls.sanitize(text(object, "url"));
        if (url == null) return null;
        return new KnowledgeEntry(
                text(object, "query"),
                text(object, "title"),
                url,
                text(object, "adopted_at"),
                text(object, "confidence"),
                text(object, "source"),
                text(object, "text"));
    }

    private static String text(JsonObject object, String key)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive()) return "";
        return value.getAsString();
    }
}
