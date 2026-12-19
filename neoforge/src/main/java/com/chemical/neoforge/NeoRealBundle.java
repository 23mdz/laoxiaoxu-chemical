package com.chemical.neoforge;

import com.chemical.reaction.Reaction;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * V20 P4e: pure-Java reader for the real 1.20.1 data bundle.
 *
 * <p>The 1.20.1 mod ships its data as directories: {@code substances/*.json}
 * (four files, mixed array and {@code {"substances": [...]}} documents),
 * {@code reactions/*.json} (twenty reaction files plus template documents),
 * {@code elements/*.json}, {@code minerals/*.json} and the 171 recipe files.
 * The P2a {@code neo/*.json} files are a flattened migration copy; this class
 * merges the real files into the same shapes so the same
 * {@link NeoReactionData}/{@link NeoReactionLoader}/{@link NeoSubstanceTable}
 * parsers can consume them.</p>
 *
 * <p>No Minecraft classes are referenced here so JUnit can exercise the exact
 * merge logic against the shipped resources.</p>
 */
public final class NeoRealBundle
{
    /** Merged table rows keyed by id, plus how many documents contributed or were skipped. */
    public record MergeResult(Map<String, JsonObject> rows, int documents, int skippedDocuments,
                              List<String> skippedReasons)
    {
        public int size()
        {
            return rows.size();
        }
    }

    /** One real {@code elements/*.json} row. */
    public record ElementRow(String symbol, String name, String nameZh, int atomicNumber, String category,
                             int period, int group)
    {
    }

    /** One real {@code minerals/*.json} row (index.json is skipped). */
    public record MineralRow(String id, String oreBlock, String rawItem, String product, String dropItem,
                             int dropCount, String rarity, int density)
    {
    }

    /** One real recipe file, reduced to what the port can query without a Minecraft registry. */
    public record RecipeRow(String id, String type, String resultItem, int resultCount,
                            List<String> ingredients)
    {
    }

    private static final String SUBSTANCES_KEY = "substances";
    private static final String REACTIONS_KEY = "reactions";

    private NeoRealBundle()
    {
    }

    /** Merges every real substances document into one id -> row table. */
    public static MergeResult mergeSubstances(Collection<JsonElement> documents)
    {
        return mergeRows(documents, SUBSTANCES_KEY);
    }

    /** Merges every real reactions document; template/non-reaction documents are skipped and counted. */
    public static MergeResult mergeReactions(Collection<JsonElement> documents)
    {
        return mergeRows(documents, REACTIONS_KEY);
    }

    private static MergeResult mergeRows(Collection<JsonElement> documents, String key)
    {
        Map<String, JsonObject> rows = new LinkedHashMap<>();
        int contributing = 0;
        int skipped = 0;
        List<String> reasons = new ArrayList<>();
        for (JsonElement document : documents)
        {
            List<JsonObject> found = rowsOf(document, key);
            if (found.isEmpty())
            {
                skipped++;
                reasons.add(skipReason(document));
                continue;
            }
            contributing++;
            for (JsonObject row : found)
            {
                String id = string(row, "id");
                if (id != null && !id.isEmpty())
                    rows.put(id, row);
            }
        }
        return new MergeResult(Collections.unmodifiableMap(rows), contributing, skipped, List.copyOf(reasons));
    }

    private static List<JsonObject> rowsOf(JsonElement document, String key)
    {
        List<JsonObject> out = new ArrayList<>();
        if (document == null) return out;
        if (document.isJsonArray())
        {
            for (JsonElement element : document.getAsJsonArray())
            {
                if (element.isJsonObject() && string(element.getAsJsonObject(), "id") != null)
                    out.add(element.getAsJsonObject());
            }
        }
        else if (document.isJsonObject())
        {
            JsonObject root = document.getAsJsonObject();
            if (root.has(key) && root.get(key).isJsonArray())
            {
                for (JsonElement element : root.getAsJsonArray(key))
                {
                    if (element.isJsonObject() && string(element.getAsJsonObject(), "id") != null)
                        out.add(element.getAsJsonObject());
                }
            }
        }
        return out;
    }

    private static String skipReason(JsonElement document)
    {
        if (document == null) return "null";
        if (!document.isJsonObject()) return document.isJsonArray() ? "array-without-rows" : "not-object";
        JsonObject root = document.getAsJsonObject();
        if (root.has("family")) return "template";
        if (root.has("conditions")) return "conditions";
        if (root.has("schema")) return "schema";
        return "no-rows";
    }

    /** Wraps merged rows back into the flat {@code {"substances": [...]}} shape the P4a parsers expect. */
    public static JsonObject syntheticRoot(String key, Map<String, JsonObject> rows)
    {
        JsonObject root = new JsonObject();
        JsonArray array = new JsonArray();
        for (JsonObject row : rows.values())
            array.add(row);
        root.add(key, array);
        return root;
    }

    /** Parses the real substances with the existing P3 parser; id set must match the flat 208. */
    public static Map<String, NeoReactionData.Substance> parseSubstances(MergeResult merged)
    {
        return NeoReactionData.parseSubstances(syntheticRoot(SUBSTANCES_KEY, merged.rows()));
    }

    /** Parses the real reactions with the existing P3 parser; id set must match the flat 147. */
    public static List<NeoReactionData.Reaction> parseReactions(MergeResult merged)
    {
        return NeoReactionData.parseReactions(syntheticRoot(REACTIONS_KEY, merged.rows()));
    }

    /** Parses the real reactions with the ported P4a Reaction model. */
    public static NeoReactionLoader.LoadResult parsePortedReactions(MergeResult merged)
    {
        return NeoReactionLoader.parseAll(syntheticRoot(REACTIONS_KEY, merged.rows()));
    }

    /** Parses the real substances into the P4c table (heat capacities etc.). */
    public static NeoSubstanceTable parseSubstanceTable(MergeResult merged)
    {
        return NeoSubstanceTable.parse(syntheticRoot(SUBSTANCES_KEY, merged.rows()));
    }

    /** Real element documents: each file is one element object; profile documents lack a symbol and are skipped. */
    public static List<ElementRow> parseElements(Collection<JsonElement> documents)
    {
        List<ElementRow> out = new ArrayList<>();
        for (JsonElement document : documents)
        {
            if (document == null || !document.isJsonObject()) continue;
            JsonObject row = document.getAsJsonObject();
            String symbol = string(row, "symbol");
            if (symbol == null || !row.has("atomic_number")) continue;
            out.add(new ElementRow(symbol, stringOr(row, "name", ""), stringOr(row, "name_zh", ""),
                    intOr(row, "atomic_number", 0), stringOr(row, "category", ""),
                    intOr(row, "period", 0), intOr(row, "group", 0)));
        }
        return List.copyOf(out);
    }

    /** Real mineral documents; {@code index.json} has no id and is skipped. */
    public static List<MineralRow> parseMinerals(Collection<JsonElement> documents)
    {
        List<MineralRow> out = new ArrayList<>();
        for (JsonElement document : documents)
        {
            if (document == null || !document.isJsonObject()) continue;
            JsonObject row = document.getAsJsonObject();
            String id = string(row, "id");
            if (id == null || id.isEmpty()) continue;
            String dropItem = null;
            int dropCount = 0;
            if (row.has("drop") && row.get("drop").isJsonObject())
            {
                JsonObject drop = row.getAsJsonObject("drop");
                dropItem = string(drop, "item");
                dropCount = intOr(drop, "count", 0);
            }
            out.add(new MineralRow(id, stringOr(row, "ore_block", ""), stringOr(row, "raw_item", ""),
                    stringOr(row, "product", ""), dropItem, dropCount, stringOr(row, "rarity", ""),
                    intOr(row, "density", 0)));
        }
        return List.copyOf(out);
    }

    /** Parses recipe documents keyed by file name without {@code .json}. */
    public static List<RecipeRow> parseRecipes(Map<String, JsonElement> documents)
    {
        List<RecipeRow> out = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : documents.entrySet())
        {
            if (entry.getValue() == null || !entry.getValue().isJsonObject()) continue;
            JsonObject root = entry.getValue().getAsJsonObject();
            String type = stringOr(root, "type", "");
            String resultItem = null;
            int resultCount = 1;
            if (root.has("result") && root.get("result").isJsonObject())
            {
                JsonObject result = root.getAsJsonObject("result");
                resultItem = string(result, "item");
                if (resultItem == null) resultItem = string(result, "id");
                resultCount = intOr(result, "count", 1);
            }
            else if (root.has("result") && root.get("result").isJsonPrimitive())
            {
                // The 1.20.1 smelting recipe uses the bare item id as result.
                resultItem = root.get("result").getAsString();
            }
            List<String> ingredients = new ArrayList<>();
            if (root.has("key") && root.get("key").isJsonObject())
            {
                for (Map.Entry<String, JsonElement> key : root.getAsJsonObject("key").entrySet())
                    collectIngredient(key.getValue(), ingredients);
            }
            if (root.has("ingredients"))
                collectIngredient(root.get("ingredients"), ingredients);
            out.add(new RecipeRow(entry.getKey(), type, resultItem, resultCount, List.copyOf(ingredients)));
        }
        return List.copyOf(out);
    }

    private static void collectIngredient(JsonElement element, List<String> out)
    {
        if (element == null) return;
        if (element.isJsonArray())
        {
            for (JsonElement child : element.getAsJsonArray())
                collectIngredient(child, out);
            return;
        }
        if (!element.isJsonObject()) return;
        JsonObject object = element.getAsJsonObject();
        String item = string(object, "item");
        if (item != null) out.add(item);
        String tag = string(object, "tag");
        if (tag != null) out.add("#" + tag);
        if (object.has("children"))
            collectIngredient(object.get("children"), out);
    }

    /** True when both collections contain exactly the same ids. */
    public static boolean sameIds(Collection<String> first, Collection<String> second)
    {
        return first.size() == second.size() && new java.util.HashSet<>(first).equals(new java.util.HashSet<>(second));
    }

    /** Extracts every reaction id in the merged table, preserving document order. */
    public static List<String> reactionIds(MergeResult merged)
    {
        return List.copyOf(merged.rows().keySet());
    }

    /** Extracts every substance id in the merged table, preserving document order. */
    public static List<String> substanceIds(MergeResult merged)
    {
        return List.copyOf(merged.rows().keySet());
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

    /** Helper used by the runtime loader and tests: parses one JSON string into an element. */
    public static JsonElement parse(String json)
    {
        return com.google.gson.JsonParser.parseString(json);
    }
}
