package com.chemical.core.search;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Persistence for review-gated knowledge ({@code config/chemical/knowledge.json}).
 *
 * <p>The store is the only component allowed to write knowledge entries; it is
 * called by {@link SearchService#adopt(int, String)} after a player explicitly
 * adopts a search hit. File format is a JSON array of
 * {@link KnowledgeEntry} objects. Malformed files are treated as empty (and
 * reported through {@link #lastError()}) instead of crashing the server.</p>
 */
public final class KnowledgeStore
{
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path file;
    private List<KnowledgeEntry> entries;
    private boolean loaded;
    private String lastError = "";

    public KnowledgeStore(Path file)
    {
        this.file = file;
    }

    public Path file()
    {
        return file;
    }

    /** Loads the store on first use and returns an immutable snapshot. */
    public synchronized List<KnowledgeEntry> entries()
    {
        ensureLoaded();
        return List.copyOf(entries);
    }

    public synchronized int size()
    {
        return entries().size();
    }

    /** Appends one adopted entry and persists immediately. */
    public synchronized boolean add(KnowledgeEntry entry)
    {
        Objects.requireNonNull(entry, "entry");
        ensureLoaded();
        entries.add(entry);
        if (save()) return true;
        entries.remove(entries.size() - 1);
        return false;
    }

    /** Removes every entry and persists an empty array. */
    public synchronized boolean clear()
    {
        ensureLoaded();
        entries.clear();
        return save();
    }

    /** Drops the in-memory copy; the next access re-reads the file. */
    public synchronized void reload()
    {
        entries = null;
        loaded = false;
        lastError = "";
    }

    /** Last read/write problem, empty when the store is healthy. */
    public synchronized String lastError()
    {
        return lastError;
    }

    private void ensureLoaded()
    {
        if (loaded && entries != null) return;
        entries = read();
        loaded = true;
    }

    private List<KnowledgeEntry> read()
    {
        List<KnowledgeEntry> out = new ArrayList<>();
        if (file == null || !Files.isRegularFile(file)) return out;
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            JsonArray array;
            if (root.isJsonArray())
            {
                array = root.getAsJsonArray();
            }
            else if (root.isJsonObject() && root.getAsJsonObject().get("entries") != null
                    && root.getAsJsonObject().get("entries").isJsonArray())
            {
                array = root.getAsJsonObject().getAsJsonArray("entries");
            }
            else
            {
                throw new IOException("root must be a JSON array of knowledge entries");
            }
            for (JsonElement element : array)
            {
                if (element == null || !element.isJsonObject()) continue;
                KnowledgeEntry entry = KnowledgeEntry.fromJson(element.getAsJsonObject());
                if (entry != null) out.add(entry);
            }
            lastError = "";
        }
        catch (Exception e)
        {
            lastError = e.getMessage() == null ? e.toString() : e.getMessage();
            SearchLog.warn("Ignoring malformed knowledge file {}: {}", file, lastError);
            out.clear();
        }
        return out;
    }

    private boolean save()
    {
        if (file == null)
        {
            lastError = "no knowledge file configured";
            return false;
        }
        try
        {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            JsonArray array = new JsonArray();
            for (KnowledgeEntry entry : entries) array.add(entry.toJson());
            Files.writeString(file, GSON.toJson(array) + "\n", StandardCharsets.UTF_8);
            lastError = "";
            return true;
        }
        catch (IOException e)
        {
            lastError = e.getMessage() == null ? e.toString() : e.getMessage();
            return false;
        }
    }
}
