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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * V20 P4h1: pure-Java registration plan for the remaining 1.20.1 apparatus
 * families and the legacy content required by the migrated recipes,
 * advancements and loot tables.
 *
 * <p>The catalog itself stays in {@code assets/chemical/apparatus/*.json}.
 * This class only resolves how each family is represented in 1.21.1: 32
 * families get their own block/item id, while the four already ported
 * families ({@code beaker}, {@code flask} -> {@code round_flask},
 * {@code pump}, {@code heating_mantle}) reuse the existing content. The legacy
 * block/item lists and migration counters come from the copied resource plan
 * so tests, the command output and the game registration cannot drift apart.</p>
 *
 * <p>No Minecraft classes are referenced; {@link NeoContent} consumes this
 * plan at registration time and JUnit reads the same tables.</p>
 */
public final class NeoContentPlan
{
    /** One catalog family and the block/item/apparatus that represent it. */
    public record Family(String family, String block, String item, String apparatus, boolean existing)
    {
    }

    /** Counters of the P4h1 legacy resource migration. */
    public record Migration(int recipes, int p4eExisting, int shaped, int shapeless, int smelting,
                            int nbtToComponents, int apparatusVariantResults, int containerResults,
                            int customSubstanceDowngraded, int forgeNbtMigrated,
                            int advancements, int lootTables, List<String> degradedRecipes)
    {
    }

    private record State(Map<String, Family> families, List<String> legacyBlocks, List<String> legacyItems,
                         List<String> baseBlocks, List<String> baseItems, Set<String> registeredItemIds,
                         Set<String> registeredBlockIds, Migration migration)
    {
    }

    private static final String CONTENT_PLAN = "/assets/chemical/neo/content_plan.json";
    private static final String MIGRATION_PLAN = "/assets/chemical/neo/p4h1_migration.json";
    private static final String FAMILIES = "/assets/chemical/apparatus/families.json";

    private static volatile State state;

    private NeoContentPlan()
    {
    }

    public static synchronized void ensureLoaded()
    {
        if (state == null)
            state = load();
    }

    private static State load()
    {
        JsonObject plan = object(read(CONTENT_PLAN));
        JsonObject existingRoot = objectOrNull(plan, "existing_families");

        Map<String, Family> families = new LinkedHashMap<>();
        JsonObject familiesRoot = object(read(FAMILIES));
        for (JsonElement element : familiesRoot.getAsJsonArray("families"))
        {
            if (!element.isJsonObject()) continue;
            JsonObject row = element.getAsJsonObject();
            String id = string(row, "id");
            if (id == null || id.isEmpty()) continue;
            List<String> variants = strings(row.getAsJsonArray("variants"));
            Family family;
            if (existingRoot != null && existingRoot.has(id) && existingRoot.get(id).isJsonObject())
            {
                JsonObject override = existingRoot.getAsJsonObject(id);
                family = new Family(id, requireString(override, "block", id),
                        requireString(override, "item", id), requireString(override, "apparatus", id), true);
            }
            else
            {
                String apparatus = variants.isEmpty() ? id : variants.get(0);
                family = new Family(id, id, id, apparatus, false);
            }
            if (families.put(id, family) != null)
                throw new IllegalStateException("duplicate apparatus family " + id);
        }
        if (existingRoot != null)
        {
            for (String id : existingRoot.keySet())
                if (!families.containsKey(id))
                    throw new IllegalStateException("content plan lists unknown apparatus family " + id);
        }

        List<String> legacyBlocks = stringList(plan, "legacy_blocks");
        List<String> legacyItems = stringList(plan, "legacy_items");
        List<String> baseBlocks = stringList(plan, "base_blocks");
        List<String> baseItems = stringList(plan, "base_items");

        Set<String> itemIds = new LinkedHashSet<>();
        Set<String> blockIds = new LinkedHashSet<>();
        for (Family family : families.values())
        {
            addUnique(itemIds, family.item(), "item");
            addUnique(blockIds, family.block(), "block");
        }
        for (String id : legacyBlocks)
        {
            addUnique(itemIds, id, "item");
            addUnique(blockIds, id, "block");
        }
        for (String id : legacyItems) addUnique(itemIds, id, "item");
        for (String id : baseBlocks) addUnique(blockIds, id, "block");
        for (String id : baseItems) addUnique(itemIds, id, "item");

        JsonObject migrationRoot = object(read(MIGRATION_PLAN));
        JsonObject recipes = objectOrNull(migrationRoot, "recipes");
        JsonObject advancements = objectOrNull(migrationRoot, "advancements");
        JsonObject lootTables = objectOrNull(migrationRoot, "lootTables");
        JsonArray degraded = migrationRoot.has("degraded") && migrationRoot.get("degraded").isJsonArray()
                ? migrationRoot.getAsJsonArray("degraded") : new JsonArray();
        Set<String> degradedRecipes = new LinkedHashSet<>();
        for (JsonElement element : degraded)
        {
            if (!element.isJsonObject()) continue;
            String recipe = string(element.getAsJsonObject(), "recipe");
            if (recipe != null) degradedRecipes.add(recipe);
        }
        Migration migration = new Migration(
                intOr(recipes, "migrated", 0), intOr(recipes, "p4eExisting", 0),
                intOr(recipes, "shaped", 0), intOr(recipes, "shapeless", 0), intOr(recipes, "smelting", 0),
                intOr(recipes, "nbtToComponents", 0), intOr(recipes, "apparatusVariantResults", 0),
                intOr(recipes, "containerResults", 0), intOr(recipes, "customSubstanceDowngraded", 0),
                intOr(recipes, "forgeNbtMigrated", 0),
                intOr(advancements, "migrated", 0), intOr(lootTables, "migrated", 0),
                List.copyOf(degradedRecipes));

        return new State(Collections.unmodifiableMap(families), List.copyOf(legacyBlocks),
                List.copyOf(legacyItems), List.copyOf(baseBlocks), List.copyOf(baseItems),
                Collections.unmodifiableSet(itemIds), Collections.unmodifiableSet(blockIds), migration);
    }

    private static void addUnique(Set<String> ids, String id, String kind)
    {
        if (id == null || id.isEmpty()) throw new IllegalStateException("empty " + kind + " id in content plan");
        if (!ids.add(id)) throw new IllegalStateException("duplicate " + kind + " id " + id);
    }

    /** All 36 catalog families in catalog order. */
    public static Map<String, Family> families()
    {
        ensureLoaded();
        return state.families();
    }

    /** Families that still need a block/item in P4h1. */
    public static List<Family> newFamilies()
    {
        ensureLoaded();
        List<Family> out = new ArrayList<>();
        for (Family family : state.families().values())
            if (!family.existing()) out.add(family);
        return List.copyOf(out);
    }

    /** Families already represented by earlier phases. */
    public static List<Family> existingFamilies()
    {
        ensureLoaded();
        List<Family> out = new ArrayList<>();
        for (Family family : state.families().values())
            if (family.existing()) out.add(family);
        return List.copyOf(out);
    }

    public static Family family(String id)
    {
        ensureLoaded();
        return state.families().get(id);
    }

    public static List<String> legacyBlocks()
    {
        ensureLoaded();
        return state.legacyBlocks();
    }

    public static List<String> legacyItems()
    {
        ensureLoaded();
        return state.legacyItems();
    }

    public static List<String> baseBlocks()
    {
        ensureLoaded();
        return state.baseBlocks();
    }

    public static List<String> baseItems()
    {
        ensureLoaded();
        return state.baseItems();
    }

    /** Every item id (without namespace) that P4h1 expects to be registered. */
    public static Set<String> registeredItemIds()
    {
        ensureLoaded();
        return state.registeredItemIds();
    }

    /** Every block id (without namespace) that P4h1 expects to be registered. */
    public static Set<String> registeredBlockIds()
    {
        ensureLoaded();
        return state.registeredBlockIds();
    }

    public static Migration migration()
    {
        ensureLoaded();
        return state.migration();
    }

    private static JsonElement read(String path)
    {
        var stream = NeoContentPlan.class.getResourceAsStream(path);
        if (stream == null)
            throw new IllegalStateException("missing content plan resource " + path);
        try (InputStreamReader reader = new InputStreamReader(stream, StandardCharsets.UTF_8))
        {
            return JsonParser.parseReader(reader);
        }
        catch (java.io.IOException e)
        {
            throw new IllegalStateException("cannot read content plan resource " + path, e);
        }
    }

    private static JsonObject object(JsonElement element)
    {
        if (element == null || !element.isJsonObject())
            throw new IllegalStateException("content plan resource is not a JSON object");
        return element.getAsJsonObject();
    }

    private static JsonObject objectOrNull(JsonObject parent, String key)
    {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonObject()) return null;
        return parent.getAsJsonObject(key);
    }

    private static List<String> strings(JsonArray array)
    {
        List<String> out = new ArrayList<>();
        if (array == null) return List.copyOf(out);
        for (JsonElement element : array)
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString())
                out.add(element.getAsString());
        return List.copyOf(out);
    }

    private static List<String> stringList(JsonObject parent, String key)
    {
        if (parent == null || !parent.has(key) || !parent.get(key).isJsonArray())
            throw new IllegalStateException("content plan missing array " + key);
        return strings(parent.getAsJsonArray(key));
    }

    private static String string(JsonObject object, String key)
    {
        if (object == null || !object.has(key)) return null;
        JsonElement value = object.get(key);
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isString() ? value.getAsString() : null;
    }

    private static String requireString(JsonObject object, String key, String fallback)
    {
        String value = string(object, key);
        return value == null || value.isEmpty() ? fallback : value;
    }

    private static int intOr(JsonObject object, String key, int fallback)
    {
        if (object == null || !object.has(key)) return fallback;
        JsonElement value = object.get(key);
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsInt() : fallback;
    }
}
