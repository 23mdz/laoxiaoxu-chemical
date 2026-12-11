package com.chemical.chemistry.sandbox;

import com.chemical.core.reaction.sandbox.CapabilityCatalog;
import com.chemical.core.reaction.sandbox.SpeciesCapability;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Strict Gson loader for authored species capability documents.
 *
 * <p>A document is a JSON object {@code {"schema":1,"species":[{"id":...,
 * "capabilities":[...]}, ...]}}. Capability tags are data provenance for the
 * sandbox template matcher: they are never derived from a name or formula, so
 * an unknown tag, a duplicate species id or an empty capability is rejected
 * instead of being silently dropped. A guessed tag would let a template match a
 * species the data author did not declare.</p>
 *
 * <p>The loader is plain Java plus Gson (no Minecraft imports), so the headless
 * tests can parse the bundled data before the mod bootstrap exists.</p>
 */
public final class CapabilityJsonLoader
{
    /** Bundled capability dataset inside the mod jar and on the test classpath. */
    public static final String BUILTIN_RESOURCE = "/data/chemical/capabilities/ions.json";

    private static final int SCHEMA_VERSION = 1;

    private CapabilityJsonLoader()
    {
    }

    /** Parses one capability document; duplicate ids are rejected. */
    public static CapabilityCatalog parse(String json)
    {
        return parse(json, "capabilities");
    }

    /** Parses one UTF-8 JSON file; duplicate ids are rejected. */
    public static CapabilityCatalog parseFile(Path file) throws IOException
    {
        if (file == null) throw new IllegalArgumentException("capability JSON file is required");
        return parse(Files.readString(file, StandardCharsets.UTF_8), file.toString());
    }

    /** Parses one document and uses {@code sourceName} as the error location prefix. */
    static CapabilityCatalog parse(String json, String sourceName)
    {
        String where = sourceName == null || sourceName.isBlank() ? "capability data" : sourceName;
        if (json == null || json.isBlank())
            throw new IllegalArgumentException(where + ": capability JSON is empty");

        JsonElement root;
        try
        {
            root = JsonParser.parseString(json);
        }
        catch (JsonParseException e)
        {
            throw new IllegalArgumentException(where + ": invalid JSON: " + e.getMessage(), e);
        }
        if (root == null || !root.isJsonObject())
            throw new IllegalArgumentException(where + ": expected a JSON object with a 'species' array");
        JsonObject document = root.getAsJsonObject();
        if (document.has("schema"))
        {
            int schema = requireInt(document, "schema", where);
            if (schema != SCHEMA_VERSION)
                throw new IllegalArgumentException(where + ": unsupported schema " + schema);
        }

        JsonArray entries = requireArray(document, "species", where);
        if (entries.isEmpty())
            throw new IllegalArgumentException(where + ": 'species' must not be empty");
        Map<SpeciesId, EnumSet<SpeciesCapability>> bySpecies = new LinkedHashMap<>();
        for (int index = 0; index < entries.size(); index++)
        {
            String entryWhere = where + "[" + index + "]";
            Map.Entry<SpeciesId, EnumSet<SpeciesCapability>> entry = parseEntry(entries.get(index), entryWhere);
            if (bySpecies.putIfAbsent(entry.getKey(), entry.getValue()) != null)
                throw new IllegalArgumentException(entryWhere + ": duplicate species id '"
                        + entry.getKey().value() + "'");
        }
        return CapabilityCatalog.of(bySpecies);
    }

    /**
     * Loads the bundled {@link #BUILTIN_RESOURCE} capability document.
     *
     * @throws IllegalStateException when the resource is missing or unreadable
     * @throws IllegalArgumentException when the bundled data is malformed
     */
    public static CapabilityCatalog loadBuiltin()
    {
        try (InputStream stream = CapabilityJsonLoader.class.getResourceAsStream(BUILTIN_RESOURCE))
        {
            if (stream == null)
                throw new IllegalStateException("bundled capability resource not found: " + BUILTIN_RESOURCE);
            String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return parse(json, "bundled " + BUILTIN_RESOURCE);
        }
        catch (IOException e)
        {
            throw new IllegalStateException("failed to read bundled capability resource " + BUILTIN_RESOURCE, e);
        }
    }

    private static Map.Entry<SpeciesId, EnumSet<SpeciesCapability>> parseEntry(
            JsonElement element, String where)
    {
        if (element == null || !element.isJsonObject())
            throw new IllegalArgumentException(where + ": species entry must be a JSON object");
        JsonObject object = element.getAsJsonObject();
        SpeciesId id = new SpeciesId(requireString(object, "id", where));
        JsonArray tags = requireArray(object, "capabilities", where);
        if (tags.isEmpty())
            throw new IllegalArgumentException(where + ": 'capabilities' must not be empty for " + id.value());
        EnumSet<SpeciesCapability> capabilities = EnumSet.noneOf(SpeciesCapability.class);
        for (int index = 0; index < tags.size(); index++)
        {
            String tagWhere = where + ".capabilities[" + index + "]";
            SpeciesCapability capability = parseCapability(tags.get(index), tagWhere);
            if (!capabilities.add(capability))
                throw new IllegalArgumentException(tagWhere + ": duplicate capability '" + capability + "'");
        }
        return Map.entry(id, capabilities);
    }

    private static SpeciesCapability parseCapability(JsonElement element, String where)
    {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException(where + ": capability must be a JSON string");
        String text = element.getAsString().trim();
        if (text.isEmpty())
            throw new IllegalArgumentException(where + ": capability must not be blank");
        try
        {
            return SpeciesCapability.valueOf(text.toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException(where + ": unknown capability '" + text + "'", e);
        }
    }

    private static JsonArray requireArray(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || !parent.get(key).isJsonArray())
            throw new IllegalArgumentException(where + ": missing array '" + key + "'");
        return parent.getAsJsonArray(key);
    }

    private static String requireString(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || !parent.get(key).isJsonPrimitive()
                || !parent.getAsJsonPrimitive(key).isString())
            throw new IllegalArgumentException(where + ": missing string '" + key + "'");
        String value = parent.get(key).getAsString();
        if (value.isBlank())
            throw new IllegalArgumentException(where + ": string '" + key + "' must not be blank");
        return value;
    }

    private static int requireInt(JsonObject parent, String key, String where)
    {
        if (!parent.has(key) || !parent.get(key).isJsonPrimitive()
                || !parent.getAsJsonPrimitive(key).isNumber())
            throw new IllegalArgumentException(where + ": missing number '" + key + "'");
        double parsed = parent.get(key).getAsDouble();
        if (!Double.isFinite(parsed) || parsed != Math.rint(parsed))
            throw new IllegalArgumentException(where + ": '" + key + "' must be an integer");
        return (int) parsed;
    }
}
