package com.chemical.neoforge;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P2c: static checks for the registration resources of the five blocks.
 * Runs without a Minecraft runtime (resources are read from the project).
 */
class NeoAssetsTest
{
    private static final Path RESOURCES = Path.of("src/main/resources");
    private static final Path ASSETS = RESOURCES.resolve("assets/chemical");
    private static final Path DATA = RESOURCES.resolve("data/chemical");
    private static final List<String> BLOCKS =
            List.of("test_block", "reactor", "storage_tank", "pump", "heating_mantle");
    private static final List<String> RECIPE_BLOCKS =
            List.of("reactor", "storage_tank", "pump", "heating_mantle");
    private static final List<String> TEXTURES = List.of(
            "test_block", "reactor", "gas_tank_top", "gas_tank_side", "gas_tank_bottom",
            "pump_body", "pump_nozzle_extract", "heating_mantle_top", "andesite_casing");

    private static JsonObject readJson(Path file)
    {
        assertTrue(Files.isRegularFile(file), "missing JSON file: " + file.toAbsolutePath());
        try
        {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        catch (IOException e)
        {
            throw new AssertionError("cannot read JSON file: " + file.toAbsolutePath(), e);
        }
    }

    @Test
    void allJsonResourcesAreParseable()
    {
        assertTrue(Files.isDirectory(ASSETS), "assets dir missing under " + RESOURCES.toAbsolutePath());
        assertTrue(Files.isDirectory(DATA), "data dir missing under " + RESOURCES.toAbsolutePath());
        int count = 0;
        for (Path root : List.of(ASSETS, DATA))
        {
            try (Stream<Path> paths = Files.walk(root))
            {
                for (Path file : paths.filter(p -> p.toString().endsWith(".json")).sorted().toList())
                {
                    // P4e copies the real 1.20.1 apparatus catalog, where builtin.json
                    // is a JSON array; the walk only checks that every resource parses.
                    try
                    {
                        JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
                    }
                    catch (IOException e)
                    {
                        throw new AssertionError("cannot read JSON file: " + file.toAbsolutePath(), e);
                    }
                    count++;
                }
            }
            catch (IOException e)
            {
                throw new AssertionError("cannot walk " + root.toAbsolutePath(), e);
            }
        }
        assertTrue(count >= 20, "expected at least 20 JSON resources, found " + count);
    }

    @Test
    void blockstatesPointAtExistingBlockModels()
    {
        for (String name : BLOCKS)
        {
            JsonObject state = readJson(ASSETS.resolve("blockstates/" + name + ".json"));
            JsonObject variants = state.getAsJsonObject("variants");
            assertNotNull(variants, name + " blockstate needs variants");
            assertFalse(variants.entrySet().isEmpty(), name + " blockstate has no variants");
            for (var entry : variants.entrySet())
            {
                String model = entry.getValue().getAsJsonObject().get("model").getAsString();
                assertEquals("chemical:block/" + name, model, name + " variant model");
                Path modelFile = ASSETS.resolve("models/" + model.substring("chemical:".length()) + ".json");
                assertTrue(Files.isRegularFile(modelFile),
                        name + " blockstate references missing model " + modelFile.toAbsolutePath());
            }
        }
    }

    @Test
    void blockModelsReferenceExistingOwnTextures()
    {
        for (String name : BLOCKS)
        {
            JsonObject model = readJson(ASSETS.resolve("models/block/" + name + ".json"));
            JsonObject textures = model.getAsJsonObject("textures");
            assertNotNull(textures, name + " block model needs textures");
            assertFalse(textures.entrySet().isEmpty(), name + " block model has no textures");
            int ownTextures = 0;
            for (var entry : textures.entrySet())
            {
                String ref = entry.getValue().getAsString();
                if (!ref.startsWith("chemical:")) continue;
                ownTextures++;
                Path png = ASSETS.resolve("textures/" + ref.substring("chemical:".length()) + ".png");
                assertTrue(Files.isRegularFile(png),
                        name + " texture " + ref + " missing at " + png.toAbsolutePath());
            }
            assertTrue(ownTextures > 0, name + " model must reference at least one chemical texture");
        }
    }

    @Test
    void itemModelsUseTheirBlockModels()
    {
        for (String name : BLOCKS)
        {
            JsonObject item = readJson(ASSETS.resolve("models/item/" + name + ".json"));
            assertEquals("chemical:block/" + name, item.get("parent").getAsString(), name + " item model parent");
            assertTrue(Files.isRegularFile(ASSETS.resolve("models/block/" + name + ".json")),
                    name + " item model parent block model is missing");
        }
    }

    @Test
    void blockTexturesExistAndArePng()
    {
        for (String texture : TEXTURES)
        {
            Path png = ASSETS.resolve("textures/block/" + texture + ".png");
            assertTrue(Files.isRegularFile(png), "missing texture " + png.toAbsolutePath());
            try
            {
                byte[] bytes = Files.readAllBytes(png);
                assertTrue(bytes.length > 8, "texture too small: " + png.toAbsolutePath());
                assertEquals((byte) 0x89, bytes[0], texture + " PNG signature");
                assertEquals((byte) 'P', bytes[1], texture + " PNG signature");
                assertEquals((byte) 'N', bytes[2], texture + " PNG signature");
                assertEquals((byte) 'G', bytes[3], texture + " PNG signature");
            }
            catch (IOException e)
            {
                throw new AssertionError("cannot read texture " + png.toAbsolutePath(), e);
            }
        }
    }

    @Test
    void languageFilesCoverEveryBlockAndMatchKeySets()
    {
        JsonObject en = readJson(ASSETS.resolve("lang/en_us.json"));
        JsonObject zh = readJson(ASSETS.resolve("lang/zh_cn.json"));
        assertEquals(en.keySet(), zh.keySet(), "en_us and zh_cn key sets must match");
        for (String name : BLOCKS)
        {
            for (String prefix : List.of("block", "item"))
            {
                String key = prefix + ".chemical." + name;
                assertTrue(en.has(key), "en_us missing " + key);
                assertFalse(en.get(key).getAsString().isBlank(), "en_us blank " + key);
                assertTrue(zh.has(key), "zh_cn missing " + key);
                assertFalse(zh.get(key).getAsString().isBlank(), "zh_cn blank " + key);
            }
        }
        // V20 P4e added the beaker/round_flask apparatus and the salt/sulfur ores plus
        // their mineral drop items. Keep the exact key-set assertion instead of a count so
        // a missing or extra translation is still caught.
        Set<String> expected = new HashSet<>();
        for (String name : BLOCKS)
        {
            expected.add("block.chemical." + name);
            expected.add("item.chemical." + name);
        }
        for (String name : List.of("beaker", "round_flask", "salt_ore", "sulfur_ore"))
        {
            expected.add("block.chemical." + name);
            expected.add("item.chemical." + name);
        }
        expected.add("item.chemical.rock_salt");
        expected.add("item.chemical.sulfur");
        // V20 P4g added the GUI label keys and apparatus tooltip keys declared by
        // the pure-Java client contract. Pull the list from NeoClientGui so the
        // exact key-set assertion stays in sync with the screens and the tooltip.
        expected.addAll(NeoClientGui.ALL_LANG_KEYS);
        assertEquals(expected, en.keySet(),
                "en_us should contain exactly the block/item names plus the P4g GUI/tooltip keys");
    }

    @Test
    void recipesForDevicesExistAndParse()
    {
        for (String name : RECIPE_BLOCKS)
        {
            JsonObject recipe = readJson(DATA.resolve("recipe/" + name + ".json"));
            assertEquals("minecraft:crafting_shaped", recipe.get("type").getAsString(), name + " recipe type");
            assertEquals("chemical:" + name,
                    recipe.getAsJsonObject("result").get("id").getAsString(), name + " recipe result");
            assertTrue(recipe.getAsJsonArray("pattern").size() > 0, name + " recipe pattern");
            assertFalse(recipe.getAsJsonObject("key").entrySet().isEmpty(), name + " recipe key");
        }
    }
}
