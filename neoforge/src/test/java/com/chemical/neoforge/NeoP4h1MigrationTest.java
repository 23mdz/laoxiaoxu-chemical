package com.chemical.neoforge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P4h1: static checks for the 36-family apparatus registration plan and
 * the migrated 1.20.1 recipes/advancements/loot tables. Every check reads the
 * real resource files or the pure-Java tables that the game registration uses;
 * nothing here starts a Minecraft runtime.
 */
class NeoP4h1MigrationTest
{
    private static final Path RESOURCES = Path.of("src/main/resources");
    private static final Path ASSETS = RESOURCES.resolve("assets/chemical");
    private static final Path DATA = RESOURCES.resolve("data/chemical");
    private static final Path SOURCE = Path.of("src/main/java/com/chemical/neoforge");
    private static final String NS = "chemical:";

    /** Recipes already active before P4h1, so the migrated 167 exclude them. */
    private static final Set<String> P4E_RECIPES = Set.of(
            "beaker", "heating_mantle", "pump", "round_flask", "reactor", "storage_tank");

    private static final List<String> LEGACY_COPIED_LOOT_TABLES =
            List.of("limestone", "peat_block", "polymer_insulation_block");

    // ---- helpers -----------------------------------------------------------

    private static JsonObject readJson(Path file)
    {
        assertTrue(Files.isRegularFile(file), "missing JSON file: " + file.toAbsolutePath());
        try
        {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + file.toAbsolutePath(), e);
        }
    }

    private static Map<String, JsonObject> readNamed(Path dir)
    {
        Map<String, JsonObject> out = new LinkedHashMap<>();
        try (Stream<Path> paths = Files.walk(dir))
        {
            for (Path file : paths.filter(p -> p.toString().endsWith(".json")).sorted().toList())
            {
                String name = file.getFileName().toString();
                out.put(name.substring(0, name.length() - ".json".length()), readJson(file));
            }
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot walk " + dir.toAbsolutePath(), e);
        }
        return out;
    }

    private static long countFiles(Path dir)
    {
        if (!Files.isDirectory(dir)) return 0;
        try (Stream<Path> paths = Files.walk(dir))
        {
            return paths.filter(p -> p.toString().endsWith(".json")).count();
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot walk " + dir.toAbsolutePath(), e);
        }
    }

    private static Set<String> registeredItems()
    {
        Set<String> out = new HashSet<>();
        for (String id : NeoContentPlan.registeredItemIds()) out.add(NS + id);
        return out;
    }

    private static boolean isRegisteredItem(String id)
    {
        return id.startsWith(NS) && NeoContentPlan.registeredItemIds().contains(id.substring(NS.length()));
    }

    private static void collectChemicalItemIds(JsonElement element, List<String> out)
    {
        if (element.isJsonObject())
        {
            for (Map.Entry<String, JsonElement> field : element.getAsJsonObject().entrySet())
            {
                String key = field.getKey();
                JsonElement value = field.getValue();
                if (("item".equals(key) || "id".equals(key)) && value.isJsonPrimitive()
                        && value.getAsJsonPrimitive().isString())
                {
                    String id = value.getAsString();
                    if (id.startsWith(NS)) out.add(id);
                }
                else if ("items".equals(key))
                {
                    if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString())
                    {
                        if (value.getAsString().startsWith(NS)) out.add(value.getAsString());
                    }
                    else if (value.isJsonArray())
                    {
                        for (JsonElement child : value.getAsJsonArray())
                            if (child.isJsonPrimitive() && child.getAsString().startsWith(NS))
                                out.add(child.getAsString());
                    }
                }
                collectChemicalItemIds(value, out);
            }
        }
        else if (element.isJsonArray())
        {
            for (JsonElement child : element.getAsJsonArray()) collectChemicalItemIds(child, out);
        }
    }

    private static void collectCustomIngredientTypes(JsonElement element, List<JsonObject> out)
    {
        if (element.isJsonObject())
        {
            JsonObject object = element.getAsJsonObject();
            if (object.has("type") && object.get("type").isJsonPrimitive()
                    && object.get("type").getAsString().contains(":"))
            {
                String type = object.get("type").getAsString();
                if (type.startsWith("neoforge:") || type.startsWith("chemical:") || type.startsWith("forge:"))
                    out.add(object);
            }
            for (JsonElement child : object.asMap().values()) collectCustomIngredientTypes(child, out);
        }
        else if (element.isJsonArray())
        {
            for (JsonElement child : element.getAsJsonArray()) collectCustomIngredientTypes(child, out);
        }
    }

    private static void assertPng(Path png, String label)
    {
        assertTrue(Files.isRegularFile(png), label + " missing texture " + png.toAbsolutePath());
        try
        {
            byte[] bytes = Files.readAllBytes(png);
            assertTrue(bytes.length > 8, label + " texture too small");
            assertEquals((byte) 0x89, bytes[0], label + " PNG signature");
            assertEquals((byte) 'P', bytes[1], label + " PNG signature");
            assertEquals((byte) 'N', bytes[2], label + " PNG signature");
            assertEquals((byte) 'G', bytes[3], label + " PNG signature");
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + png.toAbsolutePath(), e);
        }
    }

    private static String source(String name)
    {
        try
        {
            return Files.readString(SOURCE.resolve(name), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read source " + name, e);
        }
    }

    // ---- 1. apparatus families --------------------------------------------

    @Test
    void familyPlanCoversAll36CatalogFamilies()
    {
        NeoContentPlan.ensureLoaded();
        NeoApparatusData.ensureLoaded();
        assertEquals(36, NeoApparatusData.families().size(), "catalog family count");
        assertEquals(36, NeoContentPlan.families().size(), "plan family count");
        assertEquals(new HashSet<>(NeoApparatusData.families().keySet()),
                new HashSet<>(NeoContentPlan.families().keySet()), "plan must cover the catalog");
        assertEquals(32, NeoContentPlan.newFamilies().size(), "new families in P4h1");
        assertEquals(4, NeoContentPlan.existingFamilies().size(), "families already ported before P4h1");

        Set<String> familyBlocks = new LinkedHashSet<>();
        Set<String> familyItems = new LinkedHashSet<>();
        for (NeoContentPlan.Family family : NeoContentPlan.families().values())
        {
            assertTrue(familyBlocks.add(family.block()), "duplicate family block " + family.block());
            assertTrue(familyItems.add(family.item()), "duplicate family item " + family.item());
            NeoContentPlan.Family same = NeoContentPlan.family(family.family());
            assertEquals(family, same, "plan lookup " + family.family());
            assertTrue(NeoContentPlan.registeredBlockIds().contains(family.block()),
                    "block not in registration plan: " + family.block());
            assertTrue(NeoContentPlan.registeredItemIds().contains(family.item()),
                    "item not in registration plan: " + family.item());
            NeoApparatusData.Type apparatus = NeoApparatusData.get(family.apparatus());
            assertNotNull(apparatus, "representative apparatus missing: " + family.apparatus());
            assertEquals(family.family(), apparatus.family(), "representative apparatus family");
            if (!family.existing())
            {
                assertEquals(family.family(), family.block(), "new families use the family id as block");
                assertEquals(family.family(), family.item(), "new families use the family id as item");
                assertEquals(NeoApparatusData.variantsOf(family.family()).get(0), family.apparatus(),
                        "new family representative is the first catalog variant");
            }
        }
        assertEquals(36, familyBlocks.size());
        assertEquals(36, familyItems.size());
    }

    @Test
    void newFamilyBlocksHaveCompleteAssets()
    {
        for (NeoContentPlan.Family family : NeoContentPlan.newFamilies())
        {
            String id = family.block();
            JsonObject state = readJson(ASSETS.resolve("blockstates/" + id + ".json"));
            JsonObject variants = state.getAsJsonObject("variants");
            assertEquals(5, variants.size(), id + " must map all five size states");
            for (int size = 1; size <= 5; size++)
            {
                String variant = "size=" + size;
                assertTrue(variants.has(variant), id + " missing " + variant);
                String model = variants.getAsJsonObject(variant).get("model").getAsString();
                assertEquals("chemical:block/" + id, model, id + " " + variant);
            }
            assertBlockModelAndTextures(id);
            JsonObject item = readJson(ASSETS.resolve("models/item/" + id + ".json"));
            assertEquals("chemical:block/" + id, item.get("parent").getAsString(), id + " item model");
            JsonObject en = readJson(ASSETS.resolve("lang/en_us.json"));
            JsonObject zh = readJson(ASSETS.resolve("lang/zh_cn.json"));
            for (String key : List.of("block.chemical." + id, "item.chemical." + id))
            {
            assertTrue(en.has(key) && !en.get(key).getAsString().isBlank(), "en_us missing " + key);
            assertTrue(zh.has(key) && !zh.get(key).getAsString().isBlank(), "zh_cn missing " + key);
            }
            assertTrue(Files.isRegularFile(DATA.resolve("loot_table/blocks/" + id + ".json")),
                    id + " needs a self-drop loot table");
        }
    }

    @Test
    void newFamilyNamesComeFromTheCatalog()
    {
        JsonObject families = readJson(ASSETS.resolve("apparatus/families.json"));
        Map<String, String[]> names = new LinkedHashMap<>();
        for (JsonElement element : families.getAsJsonArray("families"))
        {
            JsonObject row = element.getAsJsonObject();
            names.put(row.get("id").getAsString(),
                    new String[]{row.get("name_en").getAsString(), row.get("name_zh").getAsString()});
        }
        JsonObject en = readJson(ASSETS.resolve("lang/en_us.json"));
        JsonObject zh = readJson(ASSETS.resolve("lang/zh_cn.json"));
        for (NeoContentPlan.Family family : NeoContentPlan.newFamilies())
        {
            String[] name = names.get(family.family());
            assertNotNull(name, "catalog names for " + family.family());
            for (String key : List.of("block.chemical." + family.family(), "item.chemical." + family.family()))
            {
                assertEquals(name[0], en.get(key).getAsString(), "en_us " + key);
                assertEquals(name[1], zh.get(key).getAsString(), "zh_cn " + key);
            }
        }
    }

    @Test
    void legacyBlocksHaveCompleteAssets()
    {
        assertEquals(23, NeoContentPlan.legacyBlocks().size(), "legacy block count");
        for (String id : NeoContentPlan.legacyBlocks())
        {
            JsonObject state = readJson(ASSETS.resolve("blockstates/" + id + ".json"));
            JsonObject variants = state.getAsJsonObject("variants");
            assertEquals(1, variants.size(), id + " blockstate variants");
            assertEquals("chemical:block/" + id,
                    variants.getAsJsonObject("").get("model").getAsString(), id + " block model");
            assertBlockModelAndTextures(id);
            JsonObject item = readJson(ASSETS.resolve("models/item/" + id + ".json"));
            assertEquals("chemical:block/" + id, item.get("parent").getAsString(), id + " item model");
            JsonObject en = readJson(ASSETS.resolve("lang/en_us.json"));
            JsonObject zh = readJson(ASSETS.resolve("lang/zh_cn.json"));
            for (String key : List.of("block.chemical." + id, "item.chemical." + id))
            {
                assertTrue(en.has(key) && !en.get(key).getAsString().isBlank(), "en_us missing " + key);
                assertTrue(zh.has(key) && !zh.get(key).getAsString().isBlank(), "zh_cn missing " + key);
            }
        }
    }

    private static void assertBlockModelAndTextures(String id)
    {
        JsonObject model = readJson(ASSETS.resolve("models/block/" + id + ".json"));
        JsonObject textures = model.getAsJsonObject("textures");
        assertNotNull(textures, id + " block model textures");
        int own = 0;
        for (JsonElement value : textures.asMap().values())
        {
            String ref = value.getAsString();
            if (!ref.startsWith(NS)) continue;
            own++;
            assertPng(ASSETS.resolve("textures/" + ref.substring(NS.length()) + ".png"), id);
        }
        assertTrue(own > 0, id + " model must reference at least one chemical texture");
    }

    @Test
    void legacyItemsHaveCompleteAssets()
    {
        assertEquals(19, NeoContentPlan.legacyItems().size(), "legacy item count");
        JsonObject en = readJson(ASSETS.resolve("lang/en_us.json"));
        JsonObject zh = readJson(ASSETS.resolve("lang/zh_cn.json"));
        for (String id : NeoContentPlan.legacyItems())
        {
            JsonObject model = readJson(ASSETS.resolve("models/item/" + id + ".json"));
            assertEquals("minecraft:item/generated", model.get("parent").getAsString(), id + " item model");
            String layer = model.getAsJsonObject("textures").get("layer0").getAsString();
            assertNotNull(layer, id + " layer0");
            if (layer.startsWith(NS))
                assertPng(ASSETS.resolve("textures/" + layer.substring(NS.length()) + ".png"), id);
            else
                assertTrue(layer.startsWith("minecraft:item/"), id + " vanilla texture fallback: " + layer);
            assertTrue(en.has("item.chemical." + id) && !en.get("item.chemical." + id).getAsString().isBlank(),
                    "en_us missing item.chemical." + id);
            assertTrue(zh.has("item.chemical." + id) && !zh.get("item.chemical." + id).getAsString().isBlank(),
                    "zh_cn missing item.chemical." + id);
        }
    }

    // ---- 2. migration counts and schemas ----------------------------------

    @Test
    void migrationManifestMatchesActualResources()
    {
        JsonObject manifest = readJson(ASSETS.resolve("neo/p4h1_migration.json"));
        JsonObject recipes = manifest.getAsJsonObject("recipes");
        assertEquals(167, recipes.get("migrated").getAsInt());
        assertEquals(6, recipes.get("p4eExisting").getAsInt());
        assertEquals(36, recipes.get("shaped").getAsInt());
        assertEquals(130, recipes.get("shapeless").getAsInt());
        assertEquals(1, recipes.get("smelting").getAsInt());
        assertEquals(84, recipes.get("nbtToComponents").getAsInt());
        assertEquals(82, recipes.get("apparatusVariantResults").getAsInt());
        assertEquals(13, recipes.get("containerResults").getAsInt());
        assertEquals(16, recipes.get("customSubstanceDowngraded").getAsInt());
        assertEquals(12, recipes.get("forgeNbtMigrated").getAsInt());
        assertEquals(17, manifest.getAsJsonObject("advancements").get("migrated").getAsInt());
        assertEquals(3, manifest.getAsJsonObject("lootTables").get("migrated").getAsInt());

        Map<String, JsonObject> active = readNamed(DATA.resolve("recipe"));
        assertEquals(173, active.size(), "6 P4e recipes + 167 migrated recipes");
        Set<String> migrated = new TreeSet<>(active.keySet());
        migrated.removeAll(P4E_RECIPES);
        assertEquals(167, migrated.size(), "migrated recipe names excluding P4e");
        assertEquals(17, countFiles(DATA.resolve("advancement")));
        for (String id : LEGACY_COPIED_LOOT_TABLES)
            assertTrue(Files.isRegularFile(DATA.resolve("loot_table/blocks/" + id + ".json")),
                    "legacy loot table " + id);
        assertEquals(59, countFiles(DATA.resolve("loot_table/blocks")),
                "4 P4e tables + 3 migrated + 52 self-drop tables");
        assertEquals(1, countFiles(DATA.resolve("tags/item")), "biomass_raw tag migrated");
        assertFalse(Files.exists(DATA.resolve("recipes")), "1.20.1 plural recipe path must stay unused");
        assertFalse(Files.exists(DATA.resolve("advancements")), "1.20.1 plural advancement path must stay unused");
        assertFalse(Files.exists(DATA.resolve("loot_tables")), "1.20.1 plural loot table path must stay unused");

        JsonArray degraded = manifest.getAsJsonArray("degraded");
        Set<String> degradedRecipes = new HashSet<>();
        for (JsonElement element : degraded)
            degradedRecipes.add(element.getAsJsonObject().get("recipe").getAsString());
        assertEquals(16, degraded.size(), "16 chemical:substance ingredients downgraded");
        assertEquals(14, degradedRecipes.size(), "14 distinct recipes affected");
        for (String recipe : degradedRecipes)
            assertTrue(active.containsKey(recipe), "degraded recipe must still be active: " + recipe);
    }

    @Test
    void migratedRecipesUseThe121Schema()
    {
        Map<String, JsonObject> active = readNamed(DATA.resolve("recipe"));
        int shaped = 0;
        int shapeless = 0;
        int smelting = 0;
        int resultsWithComponents = 0;
        int variantResults = 0;
        int containerResults = 0;
        for (Map.Entry<String, JsonObject> entry : active.entrySet())
        {
            JsonObject recipe = entry.getValue();
            String type = recipe.get("type").getAsString();
            switch (type)
            {
                case "minecraft:crafting_shaped" -> shaped++;
                case "minecraft:crafting_shapeless" -> shapeless++;
                case "minecraft:smelting" -> smelting++;
                default -> fail(entry.getKey() + " unexpected recipe type " + type);
            }
            assertTrue(recipe.has("result"), entry.getKey() + " result");
            JsonObject result = recipe.getAsJsonObject("result");
            assertTrue(result.has("id"), entry.getKey() + " result.id");
            assertFalse(result.has("item"), entry.getKey() + " result.item must be migrated");
            assertFalse(result.has("nbt"), entry.getKey() + " result.nbt must be migrated");
            assertTrue(result.get("id").getAsString().contains(":"), entry.getKey() + " result id namespace");
            String raw = recipe.toString();
            assertFalse(raw.contains("forge:nbt"), entry.getKey() + " forge:nbt ingredient");
            assertFalse(raw.contains("chemical:substance"), entry.getKey() + " chemical:substance ingredient");
            if (type.equals("minecraft:crafting_shaped"))
            {
                assertTrue(recipe.getAsJsonArray("pattern").size() > 0, entry.getKey() + " pattern");
                assertFalse(recipe.getAsJsonObject("key").entrySet().isEmpty(), entry.getKey() + " key");
            }
            else if (type.equals("minecraft:crafting_shapeless"))
            {
                assertTrue(recipe.getAsJsonArray("ingredients").size() > 0, entry.getKey() + " ingredients");
            }
            else
            {
                assertTrue(recipe.has("ingredient"), entry.getKey() + " smelting ingredient");
                assertTrue(recipe.has("cookingtime"), entry.getKey() + " cookingtime");
            }
            if (result.has("components"))
            {
                resultsWithComponents++;
                JsonObject custom = result.getAsJsonObject("components")
                        .getAsJsonObject("minecraft:custom_data");
                assertNotNull(custom, entry.getKey() + " custom_data component");
                if (custom.has("apparatus_variant")) variantResults++;
                if (custom.has("container")) containerResults++;
            }
        }
        assertEquals(42, shaped, "36 migrated + 6 P4e shaped recipes");
        assertEquals(130, shapeless);
        assertEquals(1, smelting);
        assertEquals(84, resultsWithComponents, "every 1.20.1 result NBT became a custom_data component");
        assertEquals(82, variantResults);
        assertEquals(13, containerResults);
        List<JsonObject> customIngredients = new ArrayList<>();
        for (JsonObject recipe : active.values()) collectCustomIngredientTypes(recipe, customIngredients);
        long neoforge = customIngredients.stream()
                .filter(o -> o.get("type").getAsString().startsWith("neoforge:")).count();
        assertEquals(12, neoforge, "12 forge:nbt ingredients became neoforge:components");
        assertEquals(neoforge, customIngredients.size(), "no unknown custom ingredient types remain");
    }

    @Test
    void migratedRecipeItemsResolveToRegisteredContent()
    {
        Set<String> registered = registeredItems();
        Map<String, JsonObject> active = readNamed(DATA.resolve("recipe"));
        Set<String> referenced = new TreeSet<>();
        boolean biomassTagUsed = false;
        for (Map.Entry<String, JsonObject> entry : active.entrySet())
        {
            List<String> ids = new ArrayList<>();
            collectChemicalItemIds(entry.getValue(), ids);
            assertFalse(ids.isEmpty(), entry.getKey() + " references no chemical item");
            for (String id : ids)
            {
                referenced.add(id);
                assertTrue(registered.contains(id),
                        entry.getKey() + " uses unregistered item " + id + " (registered=" + registered.size() + ")");
            }
            assertFalse(ids.contains("chemical:flask"), entry.getKey() + " still references the old family id");
            if (entry.getValue().toString().contains("chemical:biomass_raw")) biomassTagUsed = true;
        }
        assertTrue(biomassTagUsed, "the #chemical:biomass_raw ingredient must be migrated");
        assertTrue(registered.containsAll(referenced));
        assertEquals(85, registered.size(), "85 registered item ids: 36 family + 42 legacy + 7 base");
    }

    @Test
    void newFamilyBlocksAllHaveRecipeResultsAndLootTables()
    {
        Set<String> results = new HashSet<>();
        for (JsonObject recipe : readNamed(DATA.resolve("recipe")).values())
            results.add(recipe.getAsJsonObject("result").get("id").getAsString());
        for (NeoContentPlan.Family family : NeoContentPlan.families().values())
        {
            String item = "chemical:" + family.item();
            assertTrue(results.contains(item), "family " + family.family() + " has no recipe result item " + item);
            if (family.existing()) continue;
            String table = "loot_table/blocks/" + family.block() + ".json";
            assertTrue(Files.isRegularFile(DATA.resolve(table)), "family " + family.family() + " missing " + table);
            JsonObject loot = readJson(DATA.resolve(table));
            String dropped = loot.getAsJsonArray("pools").get(0).getAsJsonObject()
                    .getAsJsonArray("entries").get(0).getAsJsonObject().get("name").getAsString();
            assertEquals("chemical:" + family.block(), dropped, "family block must drop itself: " + family.family());
        }
        for (String id : NeoContentPlan.legacyBlocks())
            assertTrue(Files.isRegularFile(DATA.resolve("loot_table/blocks/" + id + ".json")),
                    "legacy block " + id + " missing a loot table");
    }

    @Test
    void legacyCompatibilityTagIsActiveAndArchivedTagsStayInert()
    {
        JsonObject tag = readJson(DATA.resolve("tags/item/biomass_raw.json"));
        List<String> values = new ArrayList<>();
        for (JsonElement element : tag.getAsJsonArray("values"))
        {
            values.add(element.getAsString());
            assertTrue(isRegisteredItem(element.getAsString()),
                    "biomass_raw tag value is not registered: " + element.getAsString());
        }
        assertEquals(List.of("chemical:peat", "chemical:straw"), values);
        assertFalse(Files.exists(DATA.resolve("tags/items")), "1.20.1 plural tag path must stay unused");
        assertEquals(2, countFiles(DATA.resolve("real/tags/items")), "old tags remain archived");
    }

    // ---- 3. advancements and loot tables ----------------------------------

    @Test
    void advancementsAreMigratedToThe121Schema()
    {
        Map<String, JsonObject> advancements = readNamed(DATA.resolve("advancement"));
        assertEquals(17, advancements.size());
        JsonObject en = readJson(ASSETS.resolve("lang/en_us.json"));
        JsonObject zh = readJson(ASSETS.resolve("lang/zh_cn.json"));
        Set<String> parents = new HashSet<>();
        int inventoryTriggers = 0;
        int tickTriggers = 0;
        for (Map.Entry<String, JsonObject> entry : advancements.entrySet())
        {
            JsonObject advancement = entry.getValue();
            if (advancement.has("parent")) parents.add(advancement.get("parent").getAsString());
            JsonObject display = advancement.getAsJsonObject("display");
            assertNotNull(display, entry.getKey() + " display");
            JsonObject icon = display.getAsJsonObject("icon");
            assertTrue(icon.has("id"), entry.getKey() + " icon.id");
            assertFalse(icon.has("item"), entry.getKey() + " icon.item must be migrated");
            assertTrue(isRegisteredItem(icon.get("id").getAsString()),
                    entry.getKey() + " icon item is not registered: " + icon.get("id").getAsString());
            for (String field : List.of("title", "description"))
            {
                String key = display.getAsJsonObject(field).get("translate").getAsString();
                assertTrue(en.has(key) && !en.get(key).getAsString().isBlank(), "en_us missing " + key);
                assertTrue(zh.has(key) && !zh.get(key).getAsString().isBlank(), "zh_cn missing " + key);
            }
            assertFalse(advancement.getAsJsonObject("criteria").entrySet().isEmpty(), entry.getKey() + " criteria");
            for (JsonElement criterion : advancement.getAsJsonObject("criteria").asMap().values())
            {
                String trigger = criterion.getAsJsonObject().get("trigger").getAsString();
                if ("minecraft:inventory_changed".equals(trigger))
                {
                    inventoryTriggers++;
                    JsonArray predicates = criterion.getAsJsonObject().getAsJsonObject("conditions")
                            .getAsJsonArray("items");
                    assertTrue(predicates.size() > 0, entry.getKey() + " item predicates");
                    for (JsonElement predicate : predicates)
                    {
                        JsonArray items = predicate.getAsJsonObject().getAsJsonArray("items");
                        assertTrue(items.size() > 0, entry.getKey() + " predicate items");
                        for (JsonElement item : items)
                            assertTrue(isRegisteredItem(item.getAsString()),
                                    entry.getKey() + " criterion item is not registered: " + item.getAsString());
                    }
                }
                else if ("minecraft:tick".equals(trigger)) tickTriggers++;
                else fail(entry.getKey() + " unexpected trigger " + trigger);
            }
        }
        assertEquals(16, inventoryTriggers, "16 inventory_changed criteria");
        assertEquals(1, tickTriggers, "root tick criterion");
        for (String parent : parents)
        {
            String path = parent.substring(parent.indexOf(':') + 1);
            assertTrue(advancements.containsKey(path), "parent must be one of the 17 advancements: " + parent);
        }
        long languageKeys = en.keySet().stream().filter(k -> k.startsWith("advancements.chemical.")).count();
        assertEquals(34, languageKeys, "17 advancements x title/description in en_us");
        assertEquals(languageKeys, zh.keySet().stream().filter(k -> k.startsWith("advancements.chemical.")).count());
    }

    @Test
    void advancementItemsAreRemappedAwayFromLegacyVariants()
    {
        Map<String, JsonObject> advancements = readNamed(DATA.resolve("advancement"));
        for (Map.Entry<String, JsonObject> entry : advancements.entrySet())
        {
            String raw = entry.getValue().toString();
            assertFalse(raw.contains("chemical:flask\""), entry.getKey() + " still references chemical:flask");
            assertFalse(raw.contains("chemical:reagent_bottle"), entry.getKey() + " still references a variant item");
            assertFalse(raw.contains("chemical:distillation_flask"), entry.getKey() + " variant item");
            assertFalse(raw.contains("chemical:erlenmeyer"), entry.getKey() + " variant item");
            List<String> ids = new ArrayList<>();
            collectChemicalItemIds(entry.getValue(), ids);
            for (String id : ids)
                assertTrue(isRegisteredItem(id), entry.getKey() + " unregistered item " + id);
        }
        JsonObject firstReaction = advancements.get("first_reaction");
        assertEquals("chemical:beaker", firstReaction.getAsJsonObject("display")
                .getAsJsonObject("icon").get("id").getAsString());
        JsonObject distillation = advancements.get("distillation");
        assertEquals("chemical:round_flask", distillation.getAsJsonObject("display")
                .getAsJsonObject("icon").get("id").getAsString());
        JsonObject firstBottle = advancements.get("first_bottle");
        assertEquals("chemical:bottle", firstBottle.getAsJsonObject("display")
                .getAsJsonObject("icon").get("id").getAsString());
    }

    @Test
    void lootTablesAreMigratedToTheSingular121Path()
    {
        assertEquals(3, LEGACY_COPIED_LOOT_TABLES.size());
        for (String id : LEGACY_COPIED_LOOT_TABLES)
        {
            JsonObject table = readJson(DATA.resolve("loot_table/blocks/" + id + ".json"));
            assertEquals("minecraft:block", table.get("type").getAsString(), id + " loot table type");
            JsonObject entry = table.getAsJsonArray("pools").get(0).getAsJsonObject()
                    .getAsJsonArray("entries").get(0).getAsJsonObject();
            assertEquals("minecraft:item", entry.get("type").getAsString(), id + " entry type");
            assertTrue(isRegisteredItem(entry.get("name").getAsString()),
                    id + " drops unregistered item " + entry.get("name").getAsString());
        }
        JsonObject peat = readJson(DATA.resolve("loot_table/blocks/peat_block.json"));
        JsonObject peatEntry = peat.getAsJsonArray("pools").get(0).getAsJsonObject()
                .getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals("chemical:peat", peatEntry.get("name").getAsString());
        assertEquals(2.0, peatEntry.getAsJsonArray("functions").get(0).getAsJsonObject()
                .get("count").getAsDouble(), 0.0);
        assertEquals("chemical:limestone", readJson(DATA.resolve("loot_table/blocks/limestone.json"))
                .getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries").get(0)
                .getAsJsonObject().get("name").getAsString());
        assertEquals("chemical:polymer_insulation_block",
                readJson(DATA.resolve("loot_table/blocks/polymer_insulation_block.json"))
                        .getAsJsonArray("pools").get(0).getAsJsonObject().getAsJsonArray("entries").get(0)
                        .getAsJsonObject().get("name").getAsString());
        assertEquals(59, countFiles(DATA.resolve("loot_table/blocks")));
    }

    @Test
    void degradationRecordsMatchTheMigratedRecipeFiles()
    {
        JsonObject manifest = readJson(ASSETS.resolve("neo/p4h1_migration.json"));
        Set<String> degraded = new LinkedHashSet<>();
        for (JsonElement element : manifest.getAsJsonArray("degraded"))
        {
            JsonObject row = element.getAsJsonObject();
            assertEquals("chemical:bottle", row.get("replacement").getAsString());
            degraded.add(row.get("recipe").getAsString());
        }
        assertEquals(14, degraded.size());
        for (String id : degraded)
        {
            JsonObject recipe = readJson(DATA.resolve("recipe/" + id + ".json"));
            assertFalse(recipe.toString().contains("chemical:substance"),
                    id + " still contains the custom substance ingredient");
            assertTrue(recipe.toString().contains("chemical:bottle"),
                    id + " should expose the documented chemical:bottle replacement");
        }
    }

    @Test
    void registrationIdsAreUniqueLowercaseAndComplete()
    {
        NeoContentPlan.ensureLoaded();
        Set<String> items = NeoContentPlan.registeredItemIds();
        Set<String> blocks = NeoContentPlan.registeredBlockIds();
        assertEquals(85, items.size());
        assertEquals(64, blocks.size());
        for (String id : items)
        {
            assertEquals(id.toLowerCase(java.util.Locale.ROOT), id, "item id must be lowercase: " + id);
        }
        for (String id : blocks)
            assertEquals(id.toLowerCase(java.util.Locale.ROOT), id, "block id must be lowercase: " + id);
        for (String id : NeoContentPlan.legacyBlocks())
            assertFalse(NeoContentPlan.legacyItems().contains(id), "legacy block and item lists overlap: " + id);
        assertEquals(23, NeoContentPlan.legacyBlocks().size());
        assertEquals(19, NeoContentPlan.legacyItems().size());
        assertEquals(7, NeoContentPlan.baseItems().size());
        assertEquals(5, NeoContentPlan.baseBlocks().size());
    }

    @Test
    void familyDescriptionsAndVariantsResolveForTooltipsAndCommands()
    {
        NeoApparatusData.ensureLoaded();
        for (String family : NeoApparatusData.families().keySet())
        {
            String description = NeoApparatusData.describe(family);
            assertTrue(description.contains("family=" + family),
                    "describe(" + family + ") must resolve the family: " + description);
            assertTrue(NeoApparatusData.familyOf(family) != null, "familyOf " + family);
            for (String variant : NeoApparatusData.variantsOf(family))
            {
                NeoApparatusData.Type type = NeoApparatusData.get(variant);
                assertNotNull(type, "missing type " + variant);
                assertEquals(family, NeoApparatusData.familyOf(variant), "alias family for " + variant);
            }
        }
    }

    @Test
    void registrationSourceUsesTheDataDrivenPlan()
    {
        String content = source("NeoContent.java");
        assertTrue(content.contains("NeoContentPlan.newFamilies()"), "families must be registered from the plan");
        assertTrue(content.contains("new NeoApparatusBlock(apparatusProperties(), family.apparatus())"),
                "new family blocks must be NeoApparatusBlock with the representative apparatus");
        assertTrue(content.contains("new NeoApparatusItem(block.get(), new Item.Properties(), family.apparatus())"),
                "new family items must be tooltip-bearing NeoApparatusItem");
        assertTrue(content.contains("NeoContentPlan.legacyBlocks()"), "legacy blocks come from the plan");
        assertTrue(content.contains("NeoContentPlan.legacyItems()"), "legacy items come from the plan");
        assertTrue(content.contains("registeredFamilyCount()"), "coverage helper for commands/logs");
        String block = source("NeoApparatusBlock.java");
        assertTrue(block.contains("private final String apparatusId"));
        assertTrue(block.contains("this(properties, null)"), "existing 1-arg block constructor must remain");
        String item = source("NeoApparatusItem.java");
        assertTrue(item.contains("DataComponents.CUSTOM_DATA"), "tooltip reads migrated custom data");
        assertTrue(item.contains("apparatus_variant"), "tooltip resolves the migrated variant");
        assertTrue(item.contains("NeoClientGui.KEY_TOOLTIP_APPARATUS_ID"));
        assertTrue(item.contains("NeoClientGui.KEY_TOOLTIP_APPARATUS_FAMILY"));
        assertTrue(item.contains("NeoClientGui.KEY_TOOLTIP_APPARATUS_CAPACITY"));
        assertTrue(item.contains("NeoClientGui.KEY_TOOLTIP_APPARATUS_FLAGS"));
        String commands = source("NeoCommands.java");
        assertTrue(commands.contains("NeoContent.coverageLine()"), "server log/command coverage");
        assertTrue(commands.contains("getRecipeManager().byKey("), "bundle recipe checks the live manager");
    }

    private static void fail(String message)
    {
        org.junit.jupiter.api.Assertions.fail(message);
    }
}
