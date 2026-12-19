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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P4e: real 1.20.1 data bundle, apparatus catalog and worldgen checks.
 * Runs without a Minecraft runtime: files are read from the module resources
 * and parsed with the same pure-Java classes the server uses.
 */
class NeoP4eDataWorldTest
{
    private static final Path RESOURCES = Path.of("src/main/resources");
    private static final Path DATA = RESOURCES.resolve("data/chemical");
    private static final Path ASSETS = RESOURCES.resolve("assets/chemical");

    /**
     * Items registered by NeoContent after P4h1. The set is derived from the
     * same content plan NeoContent registers from, so active recipes are always
     * checked against what the game really registers.
     */
    private static final Set<String> REGISTERED_ITEMS = registeredItems();

    private static Set<String> registeredItems()
    {
        Set<String> out = new java.util.HashSet<>();
        for (String id : NeoContentPlan.registeredItemIds())
            out.add("chemical:" + id);
        return Set.copyOf(out);
    }

    private static final List<String> NEW_BLOCKS = List.of("beaker", "round_flask", "salt_ore", "sulfur_ore");

    // ---- helpers ----

    private static JsonElement readJson(Path file)
    {
        try
        {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read " + file.toAbsolutePath(), e);
        }
    }

    private static List<JsonElement> readDir(Path dir)
    {
        try (Stream<Path> paths = Files.walk(dir))
        {
            return paths.filter(p -> p.toString().endsWith(".json")).sorted()
                    .map(NeoP4eDataWorldTest::readJson).collect(Collectors.toList());
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot walk " + dir.toAbsolutePath(), e);
        }
    }

    private static Map<String, JsonElement> readNamed(Path dir)
    {
        Map<String, JsonElement> out = new LinkedHashMap<>();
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
        try (Stream<Path> paths = Files.walk(dir))
        {
            return paths.filter(p -> p.toString().endsWith(".json")).count();
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot walk " + dir.toAbsolutePath(), e);
        }
    }

    private static boolean isNonEmptyFile(Path file)
    {
        try
        {
            return Files.isRegularFile(file) && Files.size(file) > 8;
        }
        catch (IOException e)
        {
            return false;
        }
    }

    private static Set<String> flatSubstanceIds()
    {
        return new HashSet<>(NeoTestData.substances().keySet());
    }

    private static Set<String> flatReactionIds()
    {
        return NeoTestData.reactions().stream().map(NeoReactionData.Reaction::id)
                .collect(Collectors.toSet());
    }

    // ---- 1. real bundle substances ----

    @Test
    void realSubstancesMergeTo208()
    {
        NeoRealBundle.MergeResult merged = NeoRealBundle.mergeSubstances(readDir(DATA.resolve("substances")));
        assertEquals(208, merged.size(), "real substances/*.json must merge to 208 rows");
        assertEquals(4, merged.documents(), "four real substances documents");
        assertEquals(0, merged.skippedDocuments());
        assertEquals(208, merged.rows().size(), "ids must be unique");
        assertTrue(NeoRealBundle.sameIds(merged.rows().keySet(), flatSubstanceIds()),
                "real substances ids must equal the neo flat 208 ids");
    }

    @Test
    void realSubstancesParseTo208WithLegacyParsers()
    {
        NeoRealBundle.MergeResult merged = NeoRealBundle.mergeSubstances(readDir(DATA.resolve("substances")));
        assertEquals(208, NeoRealBundle.parseSubstances(merged).size());
        assertEquals(208, NeoRealBundle.parseSubstanceTable(merged).size());
        assertEquals(NeoTestData.substances().size(), NeoRealBundle.parseSubstances(merged).size());
        assertEquals(NeoSubstanceTable.parse(NeoTestData.resource("substances.json")).size(),
                NeoRealBundle.parseSubstanceTable(merged).size());
        // spot check a real row survived the merge untouched
        JsonObject water = merged.rows().get("water");
        assertNotNull(water, "water must exist in the real substances files");
        assertEquals("H2O", water.get("formula").getAsString());
        assertEquals(18.02, water.get("molar_mass").getAsDouble(), 1e-9);
    }

    @Test
    void realReactionsMergeTo147AndSkipTemplates()
    {
        NeoRealBundle.MergeResult merged = NeoRealBundle.mergeReactions(readDir(DATA.resolve("reactions")));
        assertEquals(147, merged.size(), "real reactions/*.json must merge to 147 rows");
        assertEquals(20, merged.documents(), "twenty reaction files contribute rows");
        assertEquals(42, merged.skippedDocuments(), "templates/index/conditions documents are not reactions");
        long templates = merged.skippedReasons().stream().filter("template"::equals).count();
        long schemas = merged.skippedReasons().stream().filter("schema"::equals).count();
        long conditions = merged.skippedReasons().stream().filter("conditions"::equals).count();
        assertEquals(40, templates);
        assertEquals(1, schemas);
        assertEquals(1, conditions);
        assertTrue(NeoRealBundle.sameIds(merged.rows().keySet(), flatReactionIds()),
                "real reactions ids must equal the neo flat 147 ids");
    }

    @Test
    void realReactionsParseTo147WithLegacyParsers()
    {
        NeoRealBundle.MergeResult merged = NeoRealBundle.mergeReactions(readDir(DATA.resolve("reactions")));
        assertEquals(147, NeoRealBundle.parseReactions(merged).size());
        NeoReactionLoader.LoadResult ported = NeoRealBundle.parsePortedReactions(merged);
        NeoReactionLoader.LoadResult flat = NeoReactionLoader.parseAll(NeoTestData.resource("reactions.json"));
        assertEquals(147, ported.reactions().size());
        assertEquals(flat.reactions().size(), ported.reactions().size());
        assertEquals(flat.rejected().size(), ported.rejected().size());
        assertEquals(new HashSet<>(flat.reactions().stream().map(com.chemical.reaction.Reaction::id).toList()),
                new HashSet<>(ported.reactions().stream().map(com.chemical.reaction.Reaction::id).toList()));
    }

    @Test
    void realElementsMatchFlat60()
    {
        List<JsonElement> docs = readDir(DATA.resolve("elements"));
        assertEquals(62, docs.size(), "60 element files plus the two profile files");
        List<NeoRealBundle.ElementRow> rows = NeoRealBundle.parseElements(docs);
        assertEquals(60, rows.size(), "profile documents without a symbol are skipped");
        Set<String> realSymbols = rows.stream().map(NeoRealBundle.ElementRow::symbol).collect(Collectors.toSet());
        JsonArray flat = NeoTestData.resource("elements.json").getAsJsonArray("elements");
        Set<String> flatSymbols = new HashSet<>();
        for (JsonElement element : flat) flatSymbols.add(element.getAsJsonObject().get("symbol").getAsString());
        assertTrue(NeoRealBundle.sameIds(realSymbols, flatSymbols));
        assertTrue(rows.stream().anyMatch(r -> "Ag".equals(r.symbol()) && r.atomicNumber() == 47
                && "transition_metal".equals(r.category())), "Ag row must keep its atomic number and category");
    }

    @Test
    void realMineralsMatchFlat8AndDrops()
    {
        List<JsonElement> docs = readDir(DATA.resolve("minerals"));
        assertEquals(9, docs.size(), "eight minerals plus index.json");
        List<NeoRealBundle.MineralRow> rows = NeoRealBundle.parseMinerals(docs);
        assertEquals(8, rows.size());
        Map<String, NeoRealBundle.MineralRow> byId = new LinkedHashMap<>();
        for (NeoRealBundle.MineralRow row : rows) byId.put(row.id(), row);
        JsonArray flat = NeoTestData.resource("minerals.json").getAsJsonArray("minerals");
        Set<String> flatIds = new HashSet<>();
        for (JsonElement element : flat) flatIds.add(element.getAsJsonObject().get("id").getAsString());
        assertTrue(NeoRealBundle.sameIds(byId.keySet(), flatIds));
        NeoRealBundle.MineralRow salt = byId.get("salt_ore");
        assertNotNull(salt);
        assertEquals("chemical:rock_salt", salt.dropItem());
        assertEquals(2, salt.dropCount());
        assertEquals(8, salt.density());
        NeoRealBundle.MineralRow sulfur = byId.get("sulfur_ore");
        assertNotNull(sulfur);
        assertEquals("chemical:sulfur", sulfur.dropItem());
        assertEquals(2, sulfur.dropCount());
        assertEquals(4, sulfur.density());
    }

    // ---- 2. recipes, archives, apparatus ----

    @Test
    void realRecipesKeep171AndTypeSplit()
    {
        Map<String, JsonElement> docs = readNamed(DATA.resolve("real/recipes"));
        assertEquals(171, docs.size());
        List<NeoRealBundle.RecipeRow> rows = NeoRealBundle.parseRecipes(docs);
        assertEquals(171, rows.size());
        assertEquals(40, rows.stream().filter(r -> "minecraft:crafting_shaped".equals(r.type())).count());
        assertEquals(130, rows.stream().filter(r -> "minecraft:crafting_shapeless".equals(r.type())).count());
        assertEquals(1, rows.stream().filter(r -> "minecraft:smelting".equals(r.type())).count());
        long withResult = rows.stream().filter(r -> r.resultItem() != null && !r.resultItem().isEmpty()).count();
        assertEquals(171, withResult, "including the 1.20.1 string-result smelting recipe");
        NeoRealBundle.RecipeRow beaker = rows.stream().filter(r -> "beaker".equals(r.id())).findFirst().orElseThrow();
        assertEquals("chemical:beaker", beaker.resultItem());
        assertEquals(1, beaker.resultCount());
        assertTrue(beaker.ingredients().contains("minecraft:glass"));
    }

    @Test
    void activeRecipesUseOnlyRegisteredItems()
    {
        Map<String, JsonElement> docs = readNamed(DATA.resolve("recipe"));
        assertEquals(173, docs.size(), "6 P4e recipes plus 167 P4h1 legacy recipes");
        for (Map.Entry<String, JsonElement> entry : docs.entrySet())
        {
            JsonObject recipe = entry.getValue().getAsJsonObject();
            String type = recipe.get("type").getAsString();
            assertTrue(Set.of("minecraft:crafting_shaped", "minecraft:crafting_shapeless", "minecraft:smelting")
                    .contains(type), entry.getKey() + " type " + type);
            assertTrue(recipe.has("result"), entry.getKey() + " result");
            JsonElement result = recipe.get("result");
            assertTrue(result.isJsonObject(), entry.getKey() + " result must use the 1.21.1 object form");
            JsonObject resultObject = result.getAsJsonObject();
            assertTrue(resultObject.has("id"), entry.getKey() + " result id");
            assertFalse(resultObject.has("item"), entry.getKey() + " still uses result.item");
            assertFalse(resultObject.has("nbt"), entry.getKey() + " still uses result.nbt");
            List<String> itemIds = new java.util.ArrayList<>();
            collectRecipeItemIds(recipe, itemIds);
            assertFalse(itemIds.isEmpty(), entry.getKey() + " has no chemical item");
            for (String id : itemIds)
            {
                assertTrue(REGISTERED_ITEMS.contains(id),
                        entry.getKey() + " uses unregistered item " + id);
            }
            String raw = recipe.toString();
            assertFalse(raw.contains("forge:nbt"), entry.getKey() + " still uses forge:nbt");
            assertFalse(raw.contains("chemical:substance"), entry.getKey() + " still uses chemical:substance");
        }
        JsonObject beaker = readJson(DATA.resolve("recipe/beaker.json")).getAsJsonObject();
        assertEquals("chemical:beaker", beaker.getAsJsonObject("result").get("id").getAsString());
        JsonObject roundFlask = readJson(DATA.resolve("recipe/round_flask.json")).getAsJsonObject();
        assertEquals("chemical:round_flask", roundFlask.getAsJsonObject("result").get("id").getAsString());
        // the 1.20.1 results used the old "item" key and an NBT variant payload; the
        // active 1.21.1 files must use the new "id" key (parseRecipes reads both).
        assertTrue(roundFlask.getAsJsonObject("result").has("id"));
        assertFalse(roundFlask.getAsJsonObject("result").has("nbt"));
    }

    /** Collects chemical item ids from item/id/items values (NBT payloads keep plain substance ids). */
    private static void collectRecipeItemIds(JsonElement element, List<String> out)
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
                    if (id.startsWith("chemical:")) out.add(id);
                }
                else if ("items".equals(key))
                {
                    if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString())
                    {
                        if (value.getAsString().startsWith("chemical:")) out.add(value.getAsString());
                    }
                    else
                    {
                        for (JsonElement child : value.isJsonArray() ? value.getAsJsonArray() : new JsonArray())
                            if (child.isJsonPrimitive() && child.getAsString().startsWith("chemical:"))
                                out.add(child.getAsString());
                    }
                }
                collectRecipeItemIds(value, out);
            }
        }
        else if (element.isJsonArray())
        {
            for (JsonElement child : element.getAsJsonArray()) collectRecipeItemIds(child, out);
        }
    }

    @Test
    void realArchivesAreInertAndLegacySchemasAreRecorded()
    {
        assertEquals(17, countFiles(DATA.resolve("real/advancements")));
        assertEquals(5, countFiles(DATA.resolve("real/loot_tables")));
        assertEquals(8, countFiles(DATA.resolve("real/worldgen")));
        assertEquals(4, countFiles(DATA.resolve("real/forge/biome_modifier")));
        assertEquals(2, countFiles(DATA.resolve("real/tags/items")));
        assertFalse(Files.exists(DATA.resolve("recipes")), "recipes must not sit at the 1.20.1 plural loader path");
        assertFalse(Files.exists(DATA.resolve("advancements")));
        assertFalse(Files.exists(DATA.resolve("loot_tables")));
        assertFalse(Files.exists(DATA.resolve("forge")));

        NeoWorldgenData.Placed legacyPlaced = NeoWorldgenData.parsePlaced("salt_ore",
                readJson(DATA.resolve("real/worldgen/placed_feature/salt_ore.json")).getAsJsonObject());
        assertTrue(legacyPlaced.placementTypes().contains("chemical:resource_density"),
                "legacy placement uses the unregistered custom placement type");
        assertFalse(legacyPlaced.placementTypes().contains("minecraft:count"));

        NeoWorldgenData.Modifier legacyModifier = NeoWorldgenData.parseBiomeModifier("salt_ore",
                readJson(DATA.resolve("real/forge/biome_modifier/salt_ore.json")).getAsJsonObject());
        assertEquals("forge:add_features", legacyModifier.type(),
                "legacy modifier uses the removed forge:add_features type");
    }

    @Test
    void apparatusCatalogMatchesRealData()
    {
        NeoApparatusData.ensureLoaded();
        assertEquals(99, NeoApparatusData.types().size());
        assertEquals(36, NeoApparatusData.families().size());
        assertEquals(99, NeoApparatusData.aliases().size());
        NeoApparatusData.Type beaker = NeoApparatusData.require("beaker");
        assertEquals("beaker", beaker.family());
        assertEquals("Beaker", beaker.nameEn());
        assertEquals(500, beaker.capacity());
        assertEquals(List.of(100, 250, 500, 1000, 5000), beaker.capacities());
        assertTrue(beaker.hasFlag("REACTOR"));
        assertTrue(beaker.hasFlag("PLACEABLE"));
        NeoApparatusData.Type flask = NeoApparatusData.require("round_flask");
        assertEquals("flask", flask.family());
        assertEquals("flask", NeoApparatusData.familyOf("round_flask"));
        assertEquals(250, flask.capacity());
        assertEquals(11, NeoApparatusData.variantsOf("flask").size());
        assertTrue(NeoApparatusData.variantsOf("flask").contains("round_flask"));
        assertEquals("beaker", NeoApparatusData.familyOf("beaker"));
        assertNull(NeoApparatusData.get("no_such_apparatus"));
    }

    @Test
    void apparatusAssetsAreModeledAndDataDriven()
    {
        JsonObject en = readJson(ASSETS.resolve("lang/en_us.json")).getAsJsonObject();
        JsonObject zh = readJson(ASSETS.resolve("lang/zh_cn.json")).getAsJsonObject();
        assertEquals(en.keySet(), zh.keySet(), "en_us and zh_cn key sets must match");
        for (String id : List.of("beaker", "round_flask"))
        {
            JsonObject state = readJson(ASSETS.resolve("blockstates/" + id + ".json")).getAsJsonObject();
            JsonObject variants = state.getAsJsonObject("variants");
            assertEquals(5, variants.size(), id + " has one model per size");
            for (int size = 1; size <= 5; size++)
            {
                String model = variants.getAsJsonObject("size=" + size).get("model").getAsString();
                assertEquals("chemical:block/" + id + "_s" + size, model);
                JsonObject modelJson = readJson(ASSETS.resolve("models/block/" + id + "_s" + size + ".json"))
                        .getAsJsonObject();
                for (var texture : modelJson.getAsJsonObject("textures").entrySet())
                {
                    String ref = texture.getValue().getAsString();
                    if (!ref.startsWith("chemical:")) continue;
                    Path png = ASSETS.resolve("textures/" + ref.substring("chemical:".length()) + ".png");
                    assertTrue(Files.isRegularFile(png), id + " missing texture " + ref);
                }
            }
            JsonObject item = readJson(ASSETS.resolve("models/item/" + id + ".json")).getAsJsonObject();
            assertEquals("chemical:block/" + id + "_s3", item.get("parent").getAsString());
            for (String key : List.of("block.chemical." + id, "item.chemical." + id))
            {
                assertTrue(en.has(key), "en_us missing " + key);
                assertTrue(zh.has(key), "zh_cn missing " + key);
            }
            assertTrue(Files.isRegularFile(DATA.resolve("recipe/" + id + ".json")), id + " recipe");
            NeoWorldgenData.Drop drop = NeoWorldgenData.parseLootDrop("chemical:blocks/" + id,
                    readJson(DATA.resolve("loot_table/blocks/" + id + ".json")).getAsJsonObject());
            assertEquals("minecraft:block", drop.type());
            assertEquals("chemical:" + id, drop.item(), id + " drops itself");
            assertEquals(1, drop.count());
        }
        // The block model feedback the item tooltip uses comes from the same catalog.
        assertNotNull(NeoApparatusData.get("beaker").flags());
        assertTrue(NeoApparatusData.describe("beaker").contains("capacity=500"));
    }

    // ---- 3. world generation ----

    @Test
    void resourcePathsAreLowercaseFor1211()
    {
        // 1.21.1 rejects uppercase resource paths ("Invalid path in pack" LOGGER.error
        // during listing). The 1.20.1 element files were named after their symbol, so
        // the P4e copy lowercases the file names and keeps the symbol in the JSON.
        for (Path root : List.of(ASSETS, DATA))
        {
            try (Stream<Path> paths = Files.walk(root))
            {
                List<String> bad = paths.filter(Files::isRegularFile)
                        .map(p -> RESOURCES.relativize(p).toString().replace('\\', '/'))
                        .filter(p -> !p.equals(p.toLowerCase(java.util.Locale.ROOT)))
                        .sorted().toList();
                assertTrue(bad.isEmpty(), "resource paths must be lowercase in 1.21.1: " + bad);
            }
            catch (IOException e)
            {
                throw new AssertionError("cannot walk " + root.toAbsolutePath(), e);
            }
        }
        // All 60 elements still load from the lowercase copies.
        List<NeoRealBundle.ElementRow> rows = NeoRealBundle.parseElements(readDir(DATA.resolve("elements")));
        assertEquals(60, rows.size());
        assertTrue(rows.stream().anyMatch(r -> "Ag".equals(r.symbol())));
    }

    @Test
    void oreBlocksAndDropItemsHaveAssets()
    {
        JsonObject en = readJson(ASSETS.resolve("lang/en_us.json")).getAsJsonObject();
        JsonObject zh = readJson(ASSETS.resolve("lang/zh_cn.json")).getAsJsonObject();
        for (String id : List.of("salt_ore", "sulfur_ore"))
        {
            JsonObject state = readJson(ASSETS.resolve("blockstates/" + id + ".json")).getAsJsonObject();
            String model = state.getAsJsonObject("variants").getAsJsonObject("")
                    .get("model").getAsString();
            assertEquals("chemical:block/" + id, model);
            JsonObject blockModel = readJson(ASSETS.resolve("models/block/" + id + ".json")).getAsJsonObject();
            for (var texture : blockModel.getAsJsonObject("textures").entrySet())
            {
                String ref = texture.getValue().getAsString();
                if (!ref.startsWith("chemical:")) continue;
                Path png = ASSETS.resolve("textures/" + ref.substring("chemical:".length()) + ".png");
                assertTrue(Files.isRegularFile(png), id + " missing texture " + ref);
            }
            assertEquals("chemical:block/" + id,
                    readJson(ASSETS.resolve("models/item/" + id + ".json")).getAsJsonObject()
                            .get("parent").getAsString());
            for (String key : List.of("block.chemical." + id, "item.chemical." + id))
            {
                assertTrue(en.has(key), "en_us missing " + key);
                assertTrue(zh.has(key), "zh_cn missing " + key);
            }
        }
        for (String item : List.of("rock_salt", "sulfur"))
        {
            JsonObject model = readJson(ASSETS.resolve("models/item/" + item + ".json")).getAsJsonObject();
            assertEquals("minecraft:item/generated", model.get("parent").getAsString());
            assertEquals("chemical:item/" + item,
                    model.getAsJsonObject("textures").get("layer0").getAsString());
            Path png = ASSETS.resolve("textures/item/" + item + ".png");
            assertTrue(isNonEmptyFile(png), item + " texture");
            assertTrue(en.has("item.chemical." + item), "en_us missing item.chemical." + item);
            assertTrue(zh.has("item.chemical." + item), "zh_cn missing item.chemical." + item);
        }
    }

    @Test
    void configuredFeaturesUseOreStateSizesAndTargets()
    {
        for (String id : List.of("salt_ore", "sulfur_ore"))
        {
            NeoWorldgenData.Configured configured = NeoWorldgenData.parseConfigured(id,
                    readJson(DATA.resolve("worldgen/configured_feature/" + id + ".json")).getAsJsonObject());
            assertEquals("minecraft:ore", configured.type());
            assertEquals("salt_ore".equals(id) ? 9 : 7, configured.size());
            assertEquals(0.0, configured.discardChance(), 1e-9);
            assertEquals(List.of("chemical:" + id, "chemical:" + id), configured.states());
            assertEquals(List.of("minecraft:stone_ore_replaceables", "minecraft:deepslate_ore_replaceables"),
                    configured.targetTags());
        }
    }

    @Test
    void placedFeaturesUseDensityCountAndRootHeightRange()
    {
        NeoWorldgenData.Placed salt = NeoWorldgenData.parsePlaced("salt_ore",
                readJson(DATA.resolve("worldgen/placed_feature/salt_ore.json")).getAsJsonObject());
        assertEquals("chemical:salt_ore", salt.feature());
        assertEquals(List.of("minecraft:count", "minecraft:in_square", "minecraft:height_range",
                "minecraft:biome"), salt.placementTypes());
        assertEquals(8, salt.count(), "salt ore density from minerals/salt_ore.json");
        assertEquals(-16, salt.minY());
        assertEquals(72, salt.maxY());

        NeoWorldgenData.Placed sulfur = NeoWorldgenData.parsePlaced("sulfur_ore",
                readJson(DATA.resolve("worldgen/placed_feature/sulfur_ore.json")).getAsJsonObject());
        assertEquals("chemical:sulfur_ore", sulfur.feature());
        assertEquals(4, sulfur.count(), "sulfur ore density from minerals/sulfur_ore.json");
        assertEquals(-56, sulfur.minY());
        assertEquals(24, sulfur.maxY());
        for (NeoWorldgenData.Placed placed : List.of(salt, sulfur))
            assertFalse(placed.placementTypes().contains("chemical:resource_density"),
                    "active placed feature must not use the unregistered 1.20.1 placement type");
    }

    @Test
    void biomeModifiersUseNeoForgeAddFeatures()
    {
        for (String id : List.of("salt_ore", "sulfur_ore"))
        {
            NeoWorldgenData.Modifier modifier = NeoWorldgenData.parseBiomeModifier(id,
                    readJson(DATA.resolve("neoforge/biome_modifier/" + id + ".json")).getAsJsonObject());
            assertEquals("neoforge:add_features", modifier.type());
            assertEquals("#minecraft:is_overworld", modifier.biomes());
            assertEquals(List.of("chemical:" + id), modifier.features());
            assertEquals("underground_ores", modifier.step());
        }
        assertEquals(2, countFiles(DATA.resolve("neoforge/biome_modifier")));
        assertEquals(2, countFiles(DATA.resolve("worldgen/configured_feature")));
        assertEquals(2, countFiles(DATA.resolve("worldgen/placed_feature")));
    }

    @Test
    void oreLootTablesMatchRealMineralDrops()
    {
        NeoRealBundle.MineralRow salt = null;
        NeoRealBundle.MineralRow sulfur = null;
        for (NeoRealBundle.MineralRow row : NeoRealBundle.parseMinerals(readDir(DATA.resolve("minerals"))))
        {
            if ("salt_ore".equals(row.id())) salt = row;
            if ("sulfur_ore".equals(row.id())) sulfur = row;
        }
        assertNotNull(salt);
        assertNotNull(sulfur);
        NeoWorldgenData.Drop saltDrop = NeoWorldgenData.parseLootDrop("chemical:blocks/salt_ore",
                readJson(DATA.resolve("loot_table/blocks/salt_ore.json")).getAsJsonObject());
        assertEquals("minecraft:block", saltDrop.type());
        assertEquals(salt.dropItem(), saltDrop.item());
        assertEquals(salt.dropCount(), saltDrop.count());
        NeoWorldgenData.Drop sulfurDrop = NeoWorldgenData.parseLootDrop("chemical:blocks/sulfur_ore",
                readJson(DATA.resolve("loot_table/blocks/sulfur_ore.json")).getAsJsonObject());
        assertEquals(sulfur.dropItem(), sulfurDrop.item());
        assertEquals(sulfur.dropCount(), sulfurDrop.count());
        long legacyCopied = 3;
        long expectedLootTables = 4 + NeoContentPlan.migration().lootTables()
                + NeoContentPlan.newFamilies().size()
                + NeoContentPlan.legacyBlocks().size() - legacyCopied;
        assertEquals(expectedLootTables, countFiles(DATA.resolve("loot_table/blocks")),
                "4 P4e tables, 3 migrated legacy tables and one self-drop table per new block");
    }

    @Test
    void realBundleCompilesSameLegacyNetworks()
    {
        NeoRealBundle.MergeResult realSubs = NeoRealBundle.mergeSubstances(readDir(DATA.resolve("substances")));
        NeoRealBundle.MergeResult realRxns = NeoRealBundle.mergeReactions(readDir(DATA.resolve("reactions")));
        List<com.chemical.reaction.Reaction> realPorted = NeoRealBundle.parsePortedReactions(realRxns).reactions();
        NeoSubstanceTable realTable = NeoRealBundle.parseSubstanceTable(realSubs);
        List<com.chemical.reaction.Reaction> flatPorted = NeoReactionLoader.parseAll(
                NeoTestData.resource("reactions.json")).reactions();
        NeoSubstanceTable flatTable = NeoSubstanceTable.parse(NeoTestData.resource("substances.json"));

        NeoReactorEngine realEngine = NeoReactorEngine.createAll(realPorted, realTable);
        NeoReactorEngine flatEngine = NeoReactorEngine.createAll(flatPorted, flatTable);
        assertEquals(flatEngine.reactionIds().size(), realEngine.reactionIds().size(),
                "the 'all' network must compile the same reaction count from the real bundle");
        assertEquals(new HashSet<>(flatEngine.reactionIds()), new HashSet<>(realEngine.reactionIds()));
        assertEquals(flatEngine.skippedReactions().size(), realEngine.skippedReactions().size());
        assertEquals(flatEngine.network().speciesCount(), realEngine.network().speciesCount());
        assertEquals(flatEngine.reactionSpecIds().size(), realEngine.reactionSpecIds().size());

        // The default esterification network still builds from the real 1.20.1 tables.
        NeoReactorEngine esterification = NeoReactorEngine.createMulti(NeoReactorEngine.NETWORK_ESTERIFICATION,
                realPorted, List.of("esterification"), realTable);
        assertEquals("esterification", esterification.reactionId());
        assertTrue(esterification.reactionIds().contains("esterification"));
    }

    @Test
    void legacyDevicesAndFlatTablesAreUnchanged()
    {
        for (String block : List.of("test_block", "reactor", "storage_tank", "pump", "heating_mantle"))
        {
            assertTrue(Files.isRegularFile(ASSETS.resolve("blockstates/" + block + ".json")),
                    "legacy blockstate " + block);
            assertTrue(Files.isRegularFile(ASSETS.resolve("models/block/" + block + ".json")),
                    "legacy block model " + block);
            assertTrue(Files.isRegularFile(ASSETS.resolve("models/item/" + block + ".json")),
                    "legacy item model " + block);
        }
        for (String recipe : List.of("reactor", "storage_tank", "pump", "heating_mantle"))
            assertTrue(Files.isRegularFile(DATA.resolve("recipe/" + recipe + ".json")), "legacy recipe " + recipe);
        // The flat P2a table stays as the documented 208/147 fallback.
        assertEquals(208, NeoTestData.substances().size());
        assertEquals(147, NeoTestData.reactions().size());
        assertEquals(60, NeoTestData.resource("elements.json").getAsJsonArray("elements").size());
        assertEquals(8, NeoTestData.resource("minerals.json").getAsJsonArray("minerals").size());
        // The legacy 1.20.1 reaction schema is unchanged in the archived copy.
        JsonObject organic = readJson(DATA.resolve("reactions/organic.json")).getAsJsonObject();
        assertEquals(35, organic.getAsJsonArray("reactions").size());
        assertEquals("esterification", organic.getAsJsonArray("reactions").get(0).getAsJsonObject()
                .get("id").getAsString());
        // real reaction rows carry the kinetics block directly, unlike the template files
        assertTrue(organic.getAsJsonArray("reactions").get(0).getAsJsonObject().has("kinetics"));
    }
}
