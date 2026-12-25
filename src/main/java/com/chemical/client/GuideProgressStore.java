package com.chemical.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Client-local guide progress, keyed by guide id and guide version.
 *
 * <p>One entry per guide version stores the last flat page, whether the last
 * page was reached ({@code completed}), and whether the player closed the guide
 * before reaching it ({@code skipped}).</p>
 *
 * <p>P2b (ADR-001 D6): this file is the <em>local</em> authority only when no
 * guide channel is present (old server, legacy environment) or the server
 * explicitly says the legacy guide system is active. When a current server
 * sends the hello/snapshot protocol, {@link GuideClientSync} keeps the server
 * mirror in memory and sends actions; this file is then never written from
 * server data and remains untouched as a read-only backup. A one-time import
 * of these entries may be uploaded only when the server hello allows it; the
 * server refuses to overwrite existing entries and this file is never deleted
 * or modified by that import. Gameplay is never gated by either store.</p>
 *
 * <p>On disk the layout is versioned and additive:</p>
 * <pre>{@code
 * {
 *   "schema": 1,
 *   "guides": {
 *     "chemical_lab_manual": {
 *       "1": {
 *         "lastPage": 3,
 *         "completed": false,
 *         "skipped": true
 *       }
 *     }
 *   }
 * }
 * }</pre>
 *
 * <p>Unknown fields are ignored and entries for guides/versions the current
 * runtime does not know are preserved when the file is rewritten. The file is
 * replaced atomically (temporary file in the same directory, then move) so a
 * failed write can never truncate the previous file. A missing file yields
 * defaults; a damaged or unsupported file is ignored in read-only mode and is
 * never overwritten, so the player's existing file stays intact. No failure
 * here ever throws into the guide screen.</p>
 */
public final class GuideProgressStore
{
    /** File name under {@code config/chemical}. */
    public static final String FILE_NAME = "guide-progress.json";
    /** Schema number of the on-disk layout; additive fields keep this number. */
    public static final int SCHEMA_VERSION = 1;

    /** Per-guide state: last flat page and its terminal flags. */
    public record Entry(int lastPage, boolean completed, boolean skipped)
    {
        public Entry
        {
            lastPage = Math.max(0, lastPage);
        }
    }

    /** State of a guide without a saved entry. */
    public static final Entry DEFAULT = new Entry(0, false, false);

    private static final String SCHEMA_FIELD = "schema";
    private static final String GUIDES_FIELD = "guides";
    private static final String LAST_PAGE_FIELD = "lastPage";
    private static final String COMPLETED_FIELD = "completed";
    private static final String SKIPPED_FIELD = "skipped";
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private final Path file;
    private final Map<String, Map<Integer, Entry>> guides = new TreeMap<>();
    private boolean readOnly;
    private boolean dirty;

    private GuideProgressStore(Path file, boolean readOnly)
    {
        this.file = file;
        this.readOnly = readOnly;
    }

    /** The default progress file under the client config directory. */
    public static Path defaultFile()
    {
        return FMLPaths.CONFIGDIR.get().resolve("chemical").resolve(FILE_NAME);
    }

    /**
     * Loads the progress file, degrading to an empty store on any problem.
     * A damaged, unsupported or unreadable file makes the store read-only so
     * the existing file is left untouched.
     */
    public static GuideProgressStore load(Path file)
    {
        GuideProgressStore store = new GuideProgressStore(file, false);
        if (file == null)
        {
            store.readOnly = true;
            return store;
        }
        try
        {
            if (!Files.isRegularFile(file)) return store;
            String text = Files.readString(file, StandardCharsets.UTF_8);
            store.loadText(text);
        }
        catch (IOException | RuntimeException e)
        {
            store.guides.clear();
            store.readOnly = true;
            store.dirty = false;
        }
        return store;
    }

    /** Loads {@link #defaultFile()}; an unavailable config directory degrades to defaults. */
    public static GuideProgressStore loadDefault()
    {
        try
        {
            return load(defaultFile());
        }
        catch (RuntimeException e)
        {
            return new GuideProgressStore(null, true);
        }
    }

    /** Path this store reads and writes, or null for an unbound store. */
    public Path file()
    {
        return file;
    }

    /** True when the store will not write (damaged, unsupported or unbound file). */
    public synchronized boolean isReadOnly()
    {
        return readOnly;
    }

    /** Saved entry for one guide version, or {@link #DEFAULT} when absent. */
    public synchronized Entry entry(String guideId, int guideVersion)
    {
        if (guideId == null || guideId.isBlank() || guideVersion < 1) return DEFAULT;
        Map<Integer, Entry> versions = guides.get(guideId.trim());
        if (versions == null) return DEFAULT;
        Entry entry = versions.get(guideVersion);
        return entry == null ? DEFAULT : entry;
    }

    /** One stored guide version, used by the conservative legacy import path. */
    public record Stored(String guideId, int guideVersion, Entry entry)
    {
    }

    /**
     * Immutable list of every stored entry in guide-id/version order. The
     * legacy import reads this view but never writes the file.
     */
    public synchronized List<Stored> storedEntries()
    {
        List<Stored> result = new ArrayList<>();
        for (Map.Entry<String, Map<Integer, Entry>> guide : guides.entrySet())
            for (Map.Entry<Integer, Entry> version : guide.getValue().entrySet())
                result.add(new Stored(guide.getKey(), version.getKey(), version.getValue()));
        return List.copyOf(result);
    }

    /**
     * Records one guide version and saves immediately. Returns false when the
     * arguments are invalid, the store is read-only, or the write failed; the
     * in-memory state is still updated when only the write failed.
     */
    public synchronized boolean put(String guideId, int guideVersion, Entry entry)
    {
        if (readOnly || file == null || entry == null
                || guideId == null || guideId.isBlank() || guideVersion < 1)
            return false;
        Map<Integer, Entry> versions = guides.computeIfAbsent(guideId.trim(), id -> new TreeMap<>());
        Entry normalized = new Entry(entry.lastPage(), entry.completed(), entry.skipped());
        Entry previous = versions.put(guideVersion, normalized);
        if (!normalized.equals(previous)) dirty = true;
        if (!dirty) return true;
        return write();
    }

    /** Writes the current state when it is safe to do so; returns false on failure. */
    public synchronized boolean save()
    {
        if (readOnly || file == null) return false;
        return write();
    }

    // ------------------------------------------------------------- disk format

    private void loadText(String text)
    {
        JsonElement parsed = JsonParser.parseString(text);
        if (!parsed.isJsonObject())
            throw new IllegalArgumentException("guide progress root must be an object");
        JsonObject root = parsed.getAsJsonObject();
        int schema = requiredInt(root, SCHEMA_FIELD);
        if (schema != SCHEMA_VERSION)
            throw new IllegalArgumentException("unsupported guide progress schema " + schema);
        Map<String, Map<Integer, Entry>> loaded = new TreeMap<>();
        JsonElement guidesElement = root.get(GUIDES_FIELD);
        if (guidesElement != null && !guidesElement.isJsonNull())
        {
            if (!guidesElement.isJsonObject())
                throw new IllegalArgumentException("guides must be an object");
            for (Map.Entry<String, JsonElement> guideEntry : guidesElement.getAsJsonObject().entrySet())
            {
                String guideId = guideEntry.getKey();
                if (guideId == null || guideId.isBlank())
                    throw new IllegalArgumentException("guide id must not be blank");
                if (!guideEntry.getValue().isJsonObject())
                    throw new IllegalArgumentException("guide '" + guideId + "' must be an object");
                Map<Integer, Entry> versions = new TreeMap<>();
                for (Map.Entry<String, JsonElement> versionEntry : guideEntry.getValue().getAsJsonObject().entrySet())
                {
                    int version = parseVersionKey(versionEntry.getKey());
                    versions.put(version, parseEntry(versionEntry.getValue(), guideId, version));
                }
                loaded.put(guideId.trim(), versions);
            }
        }
        guides.clear();
        guides.putAll(loaded);
        readOnly = false;
        dirty = false;
    }

    private static int parseVersionKey(String key)
    {
        try
        {
            int version = Integer.parseInt(key);
            if (version >= 1) return version;
        }
        catch (NumberFormatException ignored)
        {
            // fall through to the rejection below
        }
        throw new IllegalArgumentException("guide version key must be a positive integer: " + key);
    }

    private static Entry parseEntry(JsonElement element, String guideId, int version)
    {
        if (element == null || !element.isJsonObject())
            throw new IllegalArgumentException("guide '" + guideId + "' version " + version
                    + " must be an object");
        JsonObject object = element.getAsJsonObject();
        int lastPage = optionalInt(object, LAST_PAGE_FIELD, 0);
        if (lastPage < 0)
            throw new IllegalArgumentException("guide '" + guideId + "' version " + version
                    + " lastPage must be >= 0");
        boolean completed = optionalBoolean(object, COMPLETED_FIELD, false);
        boolean skipped = optionalBoolean(object, SKIPPED_FIELD, false);
        return new Entry(lastPage, completed, skipped);
    }

    private static int requiredInt(JsonObject object, String field)
    {
        JsonElement element = object.get(field);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(field + " must be an integer");
        try
        {
            return element.getAsBigDecimal().intValueExact();
        }
        catch (ArithmeticException | NumberFormatException e)
        {
            throw new IllegalArgumentException(field + " must be an integer");
        }
    }

    private static int optionalInt(JsonObject object, String field, int fallback)
    {
        JsonElement element = object.get(field);
        if (element == null) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber())
            throw new IllegalArgumentException(field + " must be an integer");
        try
        {
            return element.getAsBigDecimal().intValueExact();
        }
        catch (ArithmeticException | NumberFormatException e)
        {
            throw new IllegalArgumentException(field + " must be an integer");
        }
    }

    private static boolean optionalBoolean(JsonObject object, String field, boolean fallback)
    {
        JsonElement element = object.get(field);
        if (element == null) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean())
            throw new IllegalArgumentException(field + " must be a boolean");
        return element.getAsBoolean();
    }

    private String render()
    {
        JsonObject root = new JsonObject();
        root.addProperty(SCHEMA_FIELD, SCHEMA_VERSION);
        JsonObject guidesObject = new JsonObject();
        for (Map.Entry<String, Map<Integer, Entry>> guide : guides.entrySet())
        {
            JsonObject versionsObject = new JsonObject();
            for (Map.Entry<Integer, Entry> version : guide.getValue().entrySet())
            {
                Entry entry = version.getValue();
                JsonObject entryObject = new JsonObject();
                entryObject.addProperty(LAST_PAGE_FIELD, entry.lastPage());
                entryObject.addProperty(COMPLETED_FIELD, entry.completed());
                entryObject.addProperty(SKIPPED_FIELD, entry.skipped());
                versionsObject.add(String.valueOf(version.getKey()), entryObject);
            }
            guidesObject.add(guide.getKey(), versionsObject);
        }
        root.add(GUIDES_FIELD, guidesObject);
        return GSON.toJson(root) + "\n";
    }

    // ------------------------------------------------------------- atomic write

    private boolean write()
    {
        if (readOnly || file == null) return false;
        Path temp = null;
        try
        {
            Path target = file.toAbsolutePath();
            Path directory = target.getParent();
            if (directory != null) Files.createDirectories(directory);
            temp = Files.createTempFile(directory, "guide-progress", ".tmp");
            Files.writeString(temp, render(), StandardCharsets.UTF_8);
            try
            {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            }
            catch (IOException atomicFailure)
            {
                // Some filesystems cannot replace atomically; a plain replace
                // still never exposes a half-written target file.
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            temp = null;
            dirty = false;
            return true;
        }
        catch (IOException | RuntimeException e)
        {
            dirty = true;
            return false;
        }
        finally
        {
            if (temp != null)
            {
                try
                {
                    Files.deleteIfExists(temp);
                }
                catch (IOException ignored)
                {
                    // a leftover temp file is harmless; the target is untouched
                }
            }
        }
    }
}
