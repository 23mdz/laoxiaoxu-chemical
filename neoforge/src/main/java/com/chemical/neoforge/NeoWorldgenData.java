package com.chemical.neoforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * V20 P4e: pure-Java view of the active 1.21.1 world generation data and of
 * the legacy 1.20.1 worldgen / biome-modifier files kept for reference.
 *
 * <p>The 1.20.1 placed features use a custom {@code chemical:resource_density}
 * placement type and the modifiers use {@code forge:add_features}. Neither is
 * registered on NeoForge 1.21.1, so the active files use
 * {@code minecraft:count} (with the mineral row density) and
 * {@code neoforge:add_features}. Parsing lives here so JUnit can verify both
 * the converted active configuration and the legacy inputs without a
 * Minecraft runtime.</p>
 */
public final class NeoWorldgenData
{
    /** Parsed {@code worldgen/configured_feature/<id>.json}. */
    public record Configured(String id, String type, int size, double discardChance,
                             List<String> targetTags, List<String> states)
    {
    }

    /** Parsed {@code worldgen/placed_feature/<id>.json}. */
    public record Placed(String id, String feature, List<String> placementTypes, int count,
                         int minY, int maxY)
    {
    }

    /** Parsed {@code neoforge/biome_modifier/<id>.json} (or the legacy 1.20.1 file). */
    public record Modifier(String id, String type, String biomes, List<String> features, String step)
    {
    }

    /** Parsed block loot table entry (one pool, one item entry). */
    public record Drop(String tableId, String type, String item, int count)
    {
    }

    private NeoWorldgenData()
    {
    }

    public static Configured parseConfigured(String id, JsonObject root)
    {
        String type = string(root, "type", "");
        JsonObject config = root.has("config") && root.get("config").isJsonObject()
                ? root.getAsJsonObject("config") : new JsonObject();
        int size = intOr(config, "size", 0);
        double discard = doubleOr(config, "discard_chance_on_air_exposure", 0.0);
        List<String> targetTags = new ArrayList<>();
        List<String> states = new ArrayList<>();
        if (config.has("targets") && config.get("targets").isJsonArray())
        {
            for (JsonElement element : config.getAsJsonArray("targets"))
            {
                if (!element.isJsonObject()) continue;
                JsonObject target = element.getAsJsonObject();
                if (target.has("state") && target.get("state").isJsonObject())
                {
                    String state = string(target.getAsJsonObject("state"), "Name", null);
                    if (state != null) states.add(state);
                }
                if (target.has("target") && target.get("target").isJsonObject())
                {
                    String tag = string(target.getAsJsonObject("target"), "tag", null);
                    if (tag != null) targetTags.add(tag);
                }
            }
        }
        return new Configured(id, type, size, discard, List.copyOf(targetTags), List.copyOf(states));
    }

    public static Placed parsePlaced(String id, JsonObject root)
    {
        String feature = string(root, "feature", "");
        List<String> placementTypes = new ArrayList<>();
        int count = -1;
        int minY = 0;
        int maxY = 0;
        if (root.has("placement") && root.get("placement").isJsonArray())
        {
            for (JsonElement element : root.getAsJsonArray("placement"))
            {
                if (!element.isJsonObject()) continue;
                JsonObject placement = element.getAsJsonObject();
                String type = string(placement, "type", "");
                placementTypes.add(type);
                if ("minecraft:count".equals(type) || "neoforge:count".equals(type))
                    count = countValue(placement.get("count"));
                else if ("chemical:resource_density".equals(type))
                {
                    // Legacy 1.20.1 placement: the count came from the mineral row's density.
                    count = 0;
                }
                if ("minecraft:height_range".equals(type) && placement.has("height")
                        && placement.get("height").isJsonObject())
                {
                    JsonObject height = placement.getAsJsonObject("height");
                    minY = absolute(height, "min_inclusive");
                    maxY = absolute(height, "max_inclusive");
                }
            }
        }
        return new Placed(id, feature, List.copyOf(placementTypes), count, minY, maxY);
    }

    public static Modifier parseBiomeModifier(String id, JsonObject root)
    {
        String type = string(root, "type", "");
        String biomes = joinValue(root.get("biomes"));
        List<String> features = listOf(root.get("features"));
        String step = string(root, "step", "");
        return new Modifier(id, type, biomes, features, step);
    }

    public static Drop parseLootDrop(String tableId, JsonObject root)
    {
        String type = string(root, "type", "");
        String item = null;
        int count = 1;
        if (root.has("pools") && root.get("pools").isJsonArray())
        {
            JsonArray pools = root.getAsJsonArray("pools");
            if (pools.size() > 0 && pools.get(0).isJsonObject())
            {
                JsonObject pool = pools.get(0).getAsJsonObject();
                if (pool.has("entries") && pool.get("entries").isJsonArray())
                {
                    JsonElement entry = findItemEntry(pool.getAsJsonArray("entries"));
                    if (entry != null)
                    {
                        JsonObject object = entry.getAsJsonObject();
                        item = string(object, "name", null);
                        if (object.has("functions") && object.get("functions").isJsonArray())
                        {
                            for (JsonElement function : object.getAsJsonArray("functions"))
                            {
                                if (!function.isJsonObject()) continue;
                                JsonObject f = function.getAsJsonObject();
                                if ("minecraft:set_count".equals(string(f, "function", "")) && f.has("count"))
                                    count = countValue(f.get("count"));
                            }
                        }
                    }
                }
            }
        }
        return new Drop(tableId, type, item, count);
    }

    private static JsonElement findItemEntry(JsonArray entries)
    {
        for (JsonElement entry : entries)
        {
            if (!entry.isJsonObject()) continue;
            JsonObject object = entry.getAsJsonObject();
            String entryType = string(object, "type", "");
            if ("minecraft:item".equals(entryType))
                return entry;
            if ("minecraft:alternatives".equals(entryType) && object.has("children")
                    && object.get("children").isJsonArray())
            {
                JsonElement child = findItemEntry(object.getAsJsonArray("children"));
                if (child != null)
                {
                    // Preserve the alternative wrapper so the set_count lookup still sees it.
                    return entry;
                }
            }
        }
        return null;
    }

    private static int countValue(JsonElement element)
    {
        if (element == null) return 0;
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber())
            return element.getAsInt();
        if (element.isJsonObject())
        {
            JsonObject object = element.getAsJsonObject();
            if (object.has("value") && object.get("value").isJsonPrimitive())
                return object.get("value").getAsInt();
        }
        return 0;
    }

    private static int absolute(JsonObject height, String key)
    {
        if (!height.has(key) || !height.get(key).isJsonObject()) return 0;
        JsonObject bound = height.getAsJsonObject(key);
        if (bound.has("absolute") && bound.get("absolute").isJsonPrimitive())
            return bound.get("absolute").getAsInt();
        return 0;
    }

    private static String joinValue(JsonElement element)
    {
        if (element == null) return "";
        if (element.isJsonPrimitive()) return element.getAsString();
        if (element.isJsonArray())
        {
            List<String> values = listOf(element);
            return String.join(",", values);
        }
        return "";
    }

    private static List<String> listOf(JsonElement element)
    {
        List<String> out = new ArrayList<>();
        if (element == null) return out;
        if (element.isJsonPrimitive()) out.add(element.getAsString());
        else if (element.isJsonArray())
        {
            for (JsonElement value : element.getAsJsonArray())
                if (value.isJsonPrimitive()) out.add(value.getAsString());
        }
        return List.copyOf(out);
    }

    private static String string(JsonObject object, String key, String fallback)
    {
        if (object == null || !object.has(key)) return fallback;
        JsonElement value = object.get(key);
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : fallback;
    }

    private static int intOr(JsonObject object, String key, int fallback)
    {
        if (object == null || !object.has(key)) return fallback;
        JsonElement value = object.get(key);
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsInt() : fallback;
    }

    private static double doubleOr(JsonObject object, String key, double fallback)
    {
        if (object == null || !object.has(key)) return fallback;
        JsonElement value = object.get(key);
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsDouble() : fallback;
    }
}
