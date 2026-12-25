package com.chemical.content;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * One read-only player guide declared by a schema 4 content pack.
 *
 * <p>JSON format ({@code {"schema":1,"guides":[...]}}):</p>
 * <pre>{@code
 * {
 *   "id": "chemical_lab_manual",
 *   "version": 1,
 *   "title_key": "chemical.lab_manual.title",
 *   "chapters": [
 *     {
 *       "title_key": "chemical.guide.chapter.1",
 *       "pages": [
 *         {
 *           "title_key": "chemical.guide.page.1.1.title",
 *           "line_keys": ["chemical.guide.page.1.1.line.1"]
 *         }
 *       ]
 *     }
 *   ]
 * }
 * }</pre>
 *
 * <p>Every text field is a translation key, never literal text: the guide
 * carries the existing {@code chemical.guide.*} / {@code chemical.lab_manual.*}
 * keys and the client renders them with the player's language. Guides are
 * data only: there is no progress, read state, trigger or network sync.</p>
 *
 * <p>Limits are deliberately small so a malformed pack cannot create an
 * unbounded screen model: at most {@link #MAX_CHAPTERS} chapters, at most
 * {@link #MAX_PAGES_PER_CHAPTER} pages per chapter, at most {@link #MAX_PAGES}
 * pages per guide and at most {@link #MAX_LINES_PER_PAGE} line keys per page.
 * A guide needs at least one chapter, every chapter at least one page and every
 * page at least one line key; ids and page/line text keys must not be blank.</p>
 *
 * @param id       declaration id, unique inside the pack and across applied packs
 * @param version  guide format version, at least {@link #MIN_VERSION}
 * @param titleKey translation key of the guide title
 * @param chapters ordered chapters, each with ordered pages
 */
public record ContentPackGuide(String id, int version, String titleKey, List<Chapter> chapters)
{
    /** Lowest accepted guide format version. */
    public static final int MIN_VERSION = 1;
    /** Maximum chapters in one guide. */
    public static final int MAX_CHAPTERS = 8;
    /** Maximum pages in one chapter. */
    public static final int MAX_PAGES_PER_CHAPTER = 32;
    /** Maximum pages in one guide. */
    public static final int MAX_PAGES = 128;
    /** Maximum text lines on one page. */
    public static final int MAX_LINES_PER_PAGE = 8;

    private static final Set<String> FIELDS = Set.of("id", "version", "title_key", "chapters");
    private static final Set<String> CHAPTER_FIELDS = Set.of("title_key", "pages");
    private static final Set<String> PAGE_FIELDS = Set.of("title_key", "line_keys");

    public ContentPackGuide
    {
        if (id == null || id.isBlank())
            throw new IllegalArgumentException("guide id must not be blank");
        id = id.trim();
        if (version < MIN_VERSION)
            throw new IllegalArgumentException("guide '" + id + "' version must be >= "
                    + MIN_VERSION + " (got " + version + ")");
        if (titleKey == null || titleKey.isBlank())
            throw new IllegalArgumentException("guide '" + id + "' title_key must not be blank");
        titleKey = titleKey.trim();
        if (chapters == null || chapters.isEmpty())
            throw new IllegalArgumentException("guide '" + id + "' needs at least one chapter");
        chapters = List.copyOf(chapters);
        if (chapters.size() > MAX_CHAPTERS)
            throw new IllegalArgumentException("guide '" + id + "' has " + chapters.size()
                    + " chapters, limit is " + MAX_CHAPTERS);
        int pages = 0;
        for (Chapter chapter : chapters)
        {
            if (chapter == null)
                throw new IllegalArgumentException("guide '" + id + "' has a null chapter");
            pages += chapter.pages().size();
        }
        if (pages > MAX_PAGES)
            throw new IllegalArgumentException("guide '" + id + "' has " + pages
                    + " pages, limit is " + MAX_PAGES);
    }

    /** One chapter: a translated title and at least one page. */
    public record Chapter(String titleKey, List<Page> pages)
    {
        public Chapter
        {
            if (titleKey == null || titleKey.isBlank())
                throw new IllegalArgumentException("chapter title_key must not be blank");
            titleKey = titleKey.trim();
            if (pages == null || pages.isEmpty())
                throw new IllegalArgumentException("chapter '" + titleKey + "' needs at least one page");
            pages = List.copyOf(pages);
            if (pages.size() > MAX_PAGES_PER_CHAPTER)
                throw new IllegalArgumentException("chapter '" + titleKey + "' has " + pages.size()
                        + " pages, limit is " + MAX_PAGES_PER_CHAPTER);
            for (Page page : pages)
                if (page == null)
                    throw new IllegalArgumentException("chapter '" + titleKey + "' has a null page");
        }
    }

    /** Total pages across all chapters (the server's progress page bound). */
    public int totalPages()
    {
        int total = 0;
        for (Chapter chapter : chapters)
            total += chapter.pages().size();
        return total;
    }

    /**
     * Stable content digest used by the P2b guide hello/sync (ADR-001 §8.3,
     * NV-6). It covers the id, version, title and every chapter/page/line text
     * key, never the pack identity: two sides that install the same guide
     * content compute the same value, and any content or page-count change
     * produces a different one. The first 8 bytes of SHA-256 form the long
     * carried on the wire (collisions are theoretically possible but this is
     * only a mismatch detector for non-gameplay progress, not an integrity
     * boundary).
     */
    public long contentDigest()
    {
        try
        {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            feedString(digest, "chemical-guide-v1");
            feedString(digest, id);
            feedInt(digest, version);
            feedString(digest, titleKey);
            feedInt(digest, chapters.size());
            for (Chapter chapter : chapters)
            {
                feedString(digest, chapter.titleKey());
                feedInt(digest, chapter.pages().size());
                for (Page page : chapter.pages())
                {
                    feedString(digest, page.titleKey());
                    feedInt(digest, page.lineKeys().size());
                    for (String line : page.lineKeys()) feedString(digest, line);
                }
            }
            byte[] hash = digest.digest();
            long value = 0L;
            for (int index = 0; index < 8; index++)
                value = (value << 8) | (hash[index] & 0xFFL);
            return value;
        }
        catch (NoSuchAlgorithmException e)
        {
            throw new IllegalStateException("SHA-256 is unavailable", e);
        }
    }

    private static void feedString(MessageDigest digest, String value)
    {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        feedInt(digest, bytes.length);
        digest.update(bytes);
    }

    private static void feedInt(MessageDigest digest, int value)
    {
        digest.update((byte) (value >>> 24));
        digest.update((byte) (value >>> 16));
        digest.update((byte) (value >>> 8));
        digest.update((byte) value);
    }

    /** One page: a translated title and at least one translated text line. */
    public record Page(String titleKey, List<String> lineKeys)
    {
        public Page
        {
            if (titleKey == null || titleKey.isBlank())
                throw new IllegalArgumentException("page title_key must not be blank");
            titleKey = titleKey.trim();
            if (lineKeys == null || lineKeys.isEmpty())
                throw new IllegalArgumentException("page '" + titleKey + "' needs at least one line key");
            if (lineKeys.size() > MAX_LINES_PER_PAGE)
                throw new IllegalArgumentException("page '" + titleKey + "' has " + lineKeys.size()
                        + " lines, limit is " + MAX_LINES_PER_PAGE);
            List<String> cleaned = new ArrayList<>(lineKeys.size());
            for (String line : lineKeys)
            {
                if (line == null || line.isBlank())
                    throw new IllegalArgumentException("page '" + titleKey + "' has a blank line key");
                cleaned.add(line.trim());
            }
            lineKeys = List.copyOf(cleaned);
        }
    }

    /**
     * Parses and validates one guide entry.
     *
     * @throws IllegalArgumentException on a missing/wrong field, blank text key
     *         or exceeded chapter/page/line limit
     */
    static ContentPackGuide parse(JsonObject object, String where)
    {
        ContentPackJson.rejectUnknown(object, FIELDS, where);
        String id = ContentPackJson.requiredString(object, "id", where);
        int version = integer(object, "version", where);
        String titleKey = ContentPackJson.requiredString(object, "title_key", where);
        JsonArray chapterArray = ContentPackJson.requiredArray(object, "chapters", where);
        if (chapterArray.isEmpty())
            throw new IllegalArgumentException(where + " guide '" + id
                    + "' needs at least one chapter");
        if (chapterArray.size() > MAX_CHAPTERS)
            throw new IllegalArgumentException(where + " guide '" + id + "' has "
                    + chapterArray.size() + " chapters, limit is " + MAX_CHAPTERS);

        List<Chapter> chapters = new ArrayList<>(chapterArray.size());
        int totalPages = 0;
        for (int i = 0; i < chapterArray.size(); i++)
        {
            String chapterWhere = where + ".chapters[" + i + "]";
            JsonElement chapterElement = chapterArray.get(i);
            if (chapterElement == null || !chapterElement.isJsonObject())
                throw new IllegalArgumentException(chapterWhere + " must be a JSON object");
            JsonObject chapterObject = chapterElement.getAsJsonObject();
            ContentPackJson.rejectUnknown(chapterObject, CHAPTER_FIELDS, chapterWhere);
            String chapterTitle = ContentPackJson.requiredString(chapterObject, "title_key", chapterWhere);
            JsonArray pageArray = ContentPackJson.requiredArray(chapterObject, "pages", chapterWhere);
            if (pageArray.isEmpty())
                throw new IllegalArgumentException(chapterWhere + " needs at least one page");
            if (pageArray.size() > MAX_PAGES_PER_CHAPTER)
                throw new IllegalArgumentException(chapterWhere + " has " + pageArray.size()
                        + " pages, limit is " + MAX_PAGES_PER_CHAPTER);
            totalPages += pageArray.size();
            if (totalPages > MAX_PAGES)
                throw new IllegalArgumentException(where + " guide '" + id + "' has more than "
                        + MAX_PAGES + " pages");

            List<Page> pages = new ArrayList<>(pageArray.size());
            for (int j = 0; j < pageArray.size(); j++)
            {
                String pageWhere = chapterWhere + ".pages[" + j + "]";
                JsonElement pageElement = pageArray.get(j);
                if (pageElement == null || !pageElement.isJsonObject())
                    throw new IllegalArgumentException(pageWhere + " must be a JSON object");
                JsonObject pageObject = pageElement.getAsJsonObject();
                ContentPackJson.rejectUnknown(pageObject, PAGE_FIELDS, pageWhere);
                String pageTitle = ContentPackJson.requiredString(pageObject, "title_key", pageWhere);
                JsonArray lineArray = ContentPackJson.requiredArray(pageObject, "line_keys", pageWhere);
                if (lineArray.isEmpty())
                    throw new IllegalArgumentException(pageWhere + " needs at least one line key");
                if (lineArray.size() > MAX_LINES_PER_PAGE)
                    throw new IllegalArgumentException(pageWhere + " has " + lineArray.size()
                            + " lines, limit is " + MAX_LINES_PER_PAGE);
                List<String> lines = new ArrayList<>(lineArray.size());
                for (int k = 0; k < lineArray.size(); k++)
                {
                    JsonElement lineElement = lineArray.get(k);
                    if (lineElement == null || !lineElement.isJsonPrimitive()
                            || !lineElement.getAsJsonPrimitive().isString())
                        throw new IllegalArgumentException(pageWhere + ".line_keys[" + k
                                + "] must be a string");
                    String line = lineElement.getAsString().trim();
                    if (line.isEmpty())
                        throw new IllegalArgumentException(pageWhere + ".line_keys[" + k
                                + "] must not be blank");
                    lines.add(line);
                }
                pages.add(new Page(pageTitle, lines));
            }
            chapters.add(new Chapter(chapterTitle, pages));
        }
        return new ContentPackGuide(id, version, titleKey, chapters);
    }

    private static int integer(JsonObject object, String field, String where)
    {
        JsonElement element = object.get(field);
        if (element == null || element.isJsonNull() || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(where + "." + field + " must be an integer");
        try
        {
            return element.getAsBigDecimal().intValueExact();
        }
        catch (ArithmeticException | NumberFormatException e)
        {
            throw new IllegalArgumentException(where + "." + field + " must be an integer");
        }
    }
}
