package com.chemical.neoforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * V20 P4e: data-driven apparatus catalog ported from the 1.20.1
 * {@code assets/chemical/apparatus/*.json} files (99 apparatus types, 36
 * families, 99 aliases). The model, capacity and tooltip of the NeoForge
 * apparatus come from these tables instead of being hard-coded.
 *
 * <p>Runtime reads the assets from the mod jar classpath; JUnit gets the same
 * files through the main resource set. No Minecraft classes are referenced.</p>
 */
public final class NeoApparatusData
{
    /** One legacy apparatus type with its family resolved through aliases.json. */
    public record Type(String id, String nameEn, String nameZh, String shape, int capacity,
                       List<Integer> capacities, List<String> flags, String family, List<String> variants)
    {
        public boolean hasFlag(String flag)
        {
            return flags.contains(flag);
        }
    }

    /** One alias row: the legacy id is {@code variant} of {@code family}. */
    public record Alias(String family, String variant)
    {
    }

    private record State(Map<String, Type> types, Map<String, List<String>> families,
                         Map<String, Alias> aliases)
    {
    }

    private static volatile State state;

    private NeoApparatusData()
    {
    }

    public static synchronized void ensureLoaded()
    {
        if (state == null)
            state = load();
    }

    private static State load()
    {
        JsonElement builtinRoot = readClasspath("/assets/chemical/apparatus/builtin.json");
        JsonElement familiesRoot = readClasspath("/assets/chemical/apparatus/families.json");
        JsonElement aliasesRoot = readClasspath("/assets/chemical/apparatus/aliases.json");

        Map<String, List<String>> families = new LinkedHashMap<>();
        if (familiesRoot != null && familiesRoot.isJsonObject()
                && familiesRoot.getAsJsonObject().has("families"))
        {
            for (JsonElement element : familiesRoot.getAsJsonObject().getAsJsonArray("families"))
            {
                if (!element.isJsonObject()) continue;
                JsonObject family = element.getAsJsonObject();
                String id = string(family, "id");
                if (id == null) continue;
                List<String> variants = new ArrayList<>();
                if (family.has("variants") && family.get("variants").isJsonArray())
                {
                    for (JsonElement variant : family.getAsJsonArray("variants"))
                        if (variant.isJsonPrimitive()) variants.add(variant.getAsString());
                }
                families.put(id, List.copyOf(variants));
            }
        }

        Map<String, Alias> aliases = new LinkedHashMap<>();
        if (aliasesRoot != null && aliasesRoot.isJsonObject()
                && aliasesRoot.getAsJsonObject().has("aliases")
                && aliasesRoot.getAsJsonObject().get("aliases").isJsonObject())
        {
            for (Map.Entry<String, JsonElement> entry
                    : aliasesRoot.getAsJsonObject().getAsJsonObject("aliases").entrySet())
            {
                if (!entry.getValue().isJsonObject()) continue;
                JsonObject alias = entry.getValue().getAsJsonObject();
                String family = string(alias, "family");
                String variant = string(alias, "variant");
                if (family != null && variant != null)
                    aliases.put(entry.getKey(), new Alias(family, variant));
            }
        }

        Map<String, Type> types = new LinkedHashMap<>();
        if (builtinRoot != null && builtinRoot.isJsonArray())
        {
            for (JsonElement element : builtinRoot.getAsJsonArray())
            {
                if (!element.isJsonObject()) continue;
                JsonObject row = element.getAsJsonObject();
                String id = string(row, "id");
                if (id == null || id.isEmpty()) continue;
                Alias alias = aliases.get(id);
                String family = alias != null ? alias.family() : (families.containsKey(id) ? id : null);
                List<String> variants = family == null ? List.of() : families.getOrDefault(family, List.of());
                types.put(id, new Type(id, stringOr(row, "name_en", id), stringOr(row, "name_zh", id),
                        stringOr(row, "shape", ""), intOr(row, "capacity", 0), capacities(row),
                        flags(row), family, variants));
            }
        }
        return new State(Collections.unmodifiableMap(types), Collections.unmodifiableMap(families),
                Collections.unmodifiableMap(aliases));
    }

    private static List<Integer> capacities(JsonObject row)
    {
        List<Integer> out = new ArrayList<>();
        if (row.has("capacities") && row.get("capacities").isJsonArray())
        {
            for (JsonElement value : row.getAsJsonArray("capacities"))
                if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber())
                    out.add(value.getAsInt());
        }
        return List.copyOf(out);
    }

    private static List<String> flags(JsonObject row)
    {
        List<String> out = new ArrayList<>();
        if (row.has("flags") && row.get("flags").isJsonArray())
        {
            JsonArray flags = row.getAsJsonArray("flags");
            for (JsonElement value : flags)
                if (value.isJsonPrimitive()) out.add(value.getAsString());
        }
        return List.copyOf(out);
    }

    private static JsonElement readClasspath(String path)
    {
        var stream = NeoApparatusData.class.getResourceAsStream(path);
        if (stream == null)
            throw new IllegalStateException("missing apparatus resource " + path);
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
        {
            return JsonParser.parseReader(reader);
        }
        catch (java.io.IOException e)
        {
            throw new IllegalStateException("cannot read apparatus resource " + path, e);
        }
    }

    /** One apparatus type, or {@code null}. */
    public static Type get(String id)
    {
        if (id == null) return null;
        ensureLoaded();
        return state.types().get(id);
    }

    /** One apparatus type; throws when the catalog is incomplete. */
    public static Type require(String id)
    {
        Type type = get(id);
        if (type == null)
            throw new IllegalStateException("unknown apparatus " + id);
        return type;
    }

    public static Map<String, Type> types()
    {
        ensureLoaded();
        return state.types();
    }

    public static Map<String, List<String>> families()
    {
        ensureLoaded();
        return state.families();
    }

    public static Map<String, Alias> aliases()
    {
        ensureLoaded();
        return state.aliases();
    }

    /** Family id owning {@code id}: a family id maps to itself, a variant through aliases.json. */
    public static String familyOf(String id)
    {
        if (id == null) return null;
        ensureLoaded();
        if (state.families().containsKey(id)) return id;
        Alias alias = state.aliases().get(id);
        return alias == null ? null : alias.family();
    }

    /** Legacy variants of a family in families.json order. */
    public static List<String> variantsOf(String family)
    {
        ensureLoaded();
        return state.families().getOrDefault(family, List.of());
    }

    /** One-line summary for the {@code /chemical neo bundle apparatus} command. */
    public static String describe(String id)
    {
        Type type = get(id);
        if (type == null)
        {
            List<String> variants = variantsOf(id);
            if (!variants.isEmpty()) type = get(variants.get(0));
        }
        if (type == null) return "unknown apparatus " + id;
        return "apparatus " + type.id() + " family=" + type.family()
                + " shape=" + type.shape() + " capacity=" + type.capacity() + "mL"
                + " capacities=" + type.capacities() + " flags=" + type.flags()
                + " variants=" + type.variants();
    }

    private static String string(JsonObject object, String key)
    {
        if (object == null || !object.has(key)) return null;
        JsonElement value = object.get(key);
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : null;
    }

    private static String stringOr(JsonObject object, String key, String fallback)
    {
        String value = string(object, key);
        return value == null ? fallback : value;
    }

    private static int intOr(JsonObject object, String key, int fallback)
    {
        if (object == null || !object.has(key)) return fallback;
        JsonElement value = object.get(key);
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsInt() : fallback;
    }
}
