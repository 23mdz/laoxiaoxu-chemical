package com.chemical.content;

import com.chemical.api.Substance;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Test support for the content-pack tests: locates the project resources and
 * registers the built-in substances a test pack needs (the global registry is
 * not populated by the data loader in the plain JUnit JVM).
 */
final class ContentPackTestSupport
{
    private ContentPackTestSupport()
    {
    }

    static final Path DATA_CHEMICAL = locate("src/main/resources/data/chemical");

    private static Path locate(String relative)
    {
        Path direct = Path.of(relative);
        if (Files.isDirectory(direct)) return direct.toAbsolutePath().normalize();
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve(relative);
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate " + relative + " from "
                + Path.of("").toAbsolutePath());
    }

    static Path p39Pack()
    {
        return locate("src/test/resources/contentpacks/p39");
    }

    /**
     * Registers the named built-in substances that are not registered yet and
     * returns "was registered by this call" flags for the cleanup.
     */
    static Map<String, Boolean> ensureSubstances(String... ids)
    {
        Map<String, JsonObject> entries = builtinEntries();
        Map<String, Boolean> owned = new LinkedHashMap<>();
        for (String id : ids)
        {
            if (SubstanceManager.get(id).isPresent())
            {
                owned.put(id, false);
                continue;
            }
            JsonObject entry = entries.get(id);
            if (entry == null) throw new IllegalStateException("builtin substance '" + id + "' not found");
            Substance substance = SubstanceManager.parseSubstance(entry);
            SpeciesExtras extras = DataSpeciesCatalog.parseExtras(entry, substance.formula());
            SubstanceManager.register(substance, extras);
            owned.put(id, true);
        }
        return owned;
    }

    static void release(Map<String, Boolean> owned)
    {
        if (owned == null) return;
        for (Map.Entry<String, Boolean> entry : owned.entrySet())
            if (Boolean.TRUE.equals(entry.getValue()))
                SubstanceManager.remove(entry.getKey());
    }

    private static Map<String, JsonObject> builtinEntries()
    {
        Path file = DATA_CHEMICAL.resolve("substances").resolve("builtin.json");
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            JsonArray array = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("substances");
            Map<String, JsonObject> entries = new LinkedHashMap<>();
            for (JsonElement element : array)
            {
                if (!element.isJsonObject()) continue;
                JsonObject object = element.getAsJsonObject();
                if (object.has("id")) entries.put(object.get("id").getAsString(), object);
            }
            return entries;
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }
}
