package com.chemical.apparatus.flowsheet;

import com.chemical.ChemicalMod;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * P2.11 defaults for the flowsheet commit mode of a newly generated level.
 *
 * <p>JSON (data/chemical/flowsheet/defaults.json):
 * {@code {"commit_new_worlds":true,"observe_old_worlds":true}}</p>
 *
 * <ul>
 *   <li>{@code commit_new_worlds}: a level first seen inside its first
 *       {@value #NEW_WORLD_TICKS} game ticks (a freshly generated world) starts
 *       with commit mode on.</li>
 *   <li>{@code observe_old_worlds}: policy flag that an existing save keeps
 *       observing. P2.11 always starts an old save in OBSERVE, so the flag is
 *       parsed and exposed but does not flip the default; commands and the
 *       P2.11 follow-ups use it.</li>
 * </ul>
 *
 * <p>The file is read lazily from the classpath. A missing or corrupt file
 * falls back to both defaults being {@code true}; a single missing or
 * mistyped key falls back to its own default, so a broken data pack can never
 * crash the server.</p>
 */
public final class FlowsheetDefaults
{
    /** Classpath location of the shipped defaults. */
    public static final String RESOURCE = "/data/chemical/flowsheet/defaults.json";
    /** Game ticks a level must be younger than to count as newly generated. */
    public static final long NEW_WORLD_TICKS = 100;
    /** Default for {@code commit_new_worlds}. */
    public static final boolean DEFAULT_COMMIT_NEW_WORLDS = true;
    /** Default for {@code observe_old_worlds}. */
    public static final boolean DEFAULT_OBSERVE_OLD_WORLDS = true;

    /** Parsed policy of the defaults file. */
    public record Settings(boolean commitNewWorlds, boolean observeOldWorlds)
    {
        public static final Settings DEFAULT =
                new Settings(DEFAULT_COMMIT_NEW_WORLDS, DEFAULT_OBSERVE_OLD_WORLDS);
    }

    private static volatile Settings settings;

    private FlowsheetDefaults()
    {
    }

    /** True when a freshly generated level starts in commit mode. */
    public static boolean commitNewWorlds()
    {
        return settings().commitNewWorlds();
    }

    /** Parsed {@code observe_old_worlds} policy flag (see the class comment). */
    public static boolean observeOldWorlds()
    {
        return settings().observeOldWorlds();
    }

    /**
     * P2.11 new-world heuristic: commit mode is enabled only for a level seen
     * inside its first {@value #NEW_WORLD_TICKS} game ticks. Older levels
     * (existing saves) keep the observation default.
     */
    public static boolean commitDefaultForNewWorld(long gameTime)
    {
        return commitDefaultForNewWorld(gameTime, commitNewWorlds());
    }

    /** Pure form of {@link #commitDefaultForNewWorld(long)} (config supplied by the caller). */
    public static boolean commitDefaultForNewWorld(long gameTime, boolean commitNewWorlds)
    {
        return commitNewWorlds && gameTime >= 0 && gameTime < NEW_WORLD_TICKS;
    }

    /** The loaded policy; the first call reads the classpath resource. */
    public static Settings settings()
    {
        Settings current = settings;
        if (current == null) current = load();
        return current;
    }

    /** Drops the cached policy; the next access re-reads the resource. */
    public static synchronized void invalidate()
    {
        settings = null;
    }

    private static synchronized Settings load()
    {
        Settings current = settings;
        if (current != null) return current;

        try (InputStream in = FlowsheetDefaults.class.getResourceAsStream(RESOURCE))
        {
            if (in == null)
            {
                ChemicalMod.LOGGER.warn(
                        "Flowsheet defaults resource {} is missing; using commit_new_worlds={}, observe_old_worlds={}",
                        RESOURCE, DEFAULT_COMMIT_NEW_WORLDS, DEFAULT_OBSERVE_OLD_WORLDS);
                current = Settings.DEFAULT;
            }
            else
            {
                current = parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        catch (Exception e)
        {
            ChemicalMod.LOGGER.warn(
                    "Flowsheet defaults could not be read; using commit_new_worlds={}, observe_old_worlds={}",
                    DEFAULT_COMMIT_NEW_WORLDS, DEFAULT_OBSERVE_OLD_WORLDS, e);
            current = Settings.DEFAULT;
        }
        settings = current;
        return current;
    }

    /**
     * Parses a defaults JSON object. A missing or non-boolean key keeps its
     * default ({@code true}); malformed JSON is rejected, the shipped loader
     * catches it and falls back to {@link Settings#DEFAULT}.
     */
    public static Settings parse(String json)
    {
        if (json == null || json.isBlank())
            throw new IllegalArgumentException("empty flowsheet defaults JSON");
        JsonElement root;
        try
        {
            root = JsonParser.parseString(json);
        }
        catch (JsonParseException e)
        {
            throw new IllegalArgumentException("malformed flowsheet defaults JSON", e);
        }
        if (!root.isJsonObject())
            throw new IllegalArgumentException("flowsheet defaults must be a JSON object");
        JsonObject object = root.getAsJsonObject();
        return new Settings(
                booleanValue(object, "commit_new_worlds", DEFAULT_COMMIT_NEW_WORLDS),
                booleanValue(object, "observe_old_worlds", DEFAULT_OBSERVE_OLD_WORLDS));
    }

    private static boolean booleanValue(JsonObject object, String key, boolean fallback)
    {
        JsonElement value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isBoolean())
            return fallback;
        return value.getAsBoolean();
    }
}
