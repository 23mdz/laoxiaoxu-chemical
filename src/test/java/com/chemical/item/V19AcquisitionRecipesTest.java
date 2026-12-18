package com.chemical.item;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V19 final acceptance: the machines and the tablet that were previously
 * creative-only now have real survival recipes. The tests pin the result, the
 * medication NBT and the fact that every chemical ingredient is itself a
 * recipe result or a world-sourced raw item; the audit script additionally
 * proves the full reachability closure.
 */
class V19AcquisitionRecipesTest
{
    /** recipe id -> expected result item. */
    private static final Map<String, String> SHAPED = Map.of(
            "cooling_jacket", "chemical:cooling_jacket",
            "gas_tank", "chemical:gas_tank",
            "compactor", "chemical:compactor",
            "process_absorber", "chemical:process_absorber",
            "process_compressor", "chemical:process_compressor",
            "process_electrolyzer", "chemical:process_electrolyzer",
            "process_gas_separation", "chemical:process_gas_separation",
            "process_roaster", "chemical:process_roaster");

    private static final Set<String> WORLD_ITEMS = Set.of(
            "chemical:rock_salt", "chemical:sulfur", "chemical:limestone",
            "chemical:peat", "chemical:straw");

    @Test
    void shapedRecipesProduceTheirItems()
    {
        for (var entry : SHAPED.entrySet())
        {
            JsonObject recipe = recipe(entry.getKey());
            assertEquals("minecraft:crafting_shaped", recipe.get("type").getAsString(),
                    entry.getKey() + " must be a shaped recipe");
            JsonObject result = recipe.getAsJsonObject("result");
            assertEquals(entry.getValue(), result.get("item").getAsString(), entry.getKey());
            assertEquals(1, result.get("count").getAsInt(), entry.getKey());
        }
    }

    @Test
    void shapedChemicalIngredientsAreObtainable()
    {
        Set<String> produced = recipeResultItems();
        for (String id : SHAPED.keySet())
        {
            JsonObject key = recipe(id).getAsJsonObject("key");
            for (var entry : key.entrySet())
            {
                JsonElement value = entry.getValue();
                String item = value.isJsonObject()
                        ? value.getAsJsonObject().get("item").getAsString()
                        : value.getAsJsonArray().get(0).getAsJsonObject().get("item").getAsString();
                assertTrue(reachableIngredient(item, produced),
                        id + " ingredient " + item + " has no survival source");
            }
        }
    }

    @Test
    void medicationRecipeMakesOneCaffeineTablet()
    {
        JsonObject recipe = recipe("medication");
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
        JsonArray ingredients = recipe.getAsJsonArray("ingredients");
        assertEquals(3, ingredients.size());
        Set<String> items = new HashSet<>();
        for (JsonElement element : ingredients)
            items.add(element.getAsJsonObject().get("item").getAsString());
        assertEquals(Set.of("minecraft:cocoa_beans", "minecraft:sugar", "minecraft:paper"), items);
        JsonObject result = recipe.getAsJsonObject("result");
        assertEquals("chemical:medication", result.get("item").getAsString());
        assertEquals(1, result.get("count").getAsInt());
        String nbt = result.get("nbt").getAsString();
        assertTrue(nbt.contains("drug_id:\"caffeine\""), "medication must name the drug: " + nbt);
        assertTrue(nbt.contains("mass_g:0.2"), "medication must carry its 0.2 g tablet mass: " + nbt);
    }

    @Test
    void configWandStaysCreativeOnly()
    {
        // V19 decision: the config wand is a convenience tool (empty-hand
        // right-click opens the same screens); it has no survival recipe and
        // is excluded from the acquisition-path gate.
        assertFalse(Files.exists(recipeFile("config_wand")),
                "config_wand is documented as creative-only and must not gain a recipe silently");
        JsonObject lang = lang("en_us");
        assertTrue(lang.has("item.chemical.config_wand"));
    }

    @Test
    void powderRecipesUseFamilyBottleVariantNotLegacyItem()
    {
        // V19: the legacy variant item chemical:reagent_bottle is hidden from
        // JEI/creative and has no recipe producer, so a fresh survival world
        // could never craft the ore powders. The three powder recipes consume
        // the family bottle with the reagent_bottle variant instead.
        for (String id : new String[] {"salt_powder", "limestone_powder", "sulfur_powder"})
        {
            JsonObject recipe = recipe(id);
            boolean familyBottle = false;
            for (JsonElement element : recipe.getAsJsonArray("ingredients"))
            {
                JsonObject ingredient = element.getAsJsonObject();
                assertFalse("chemical:reagent_bottle".equals(ingredient.get("item").getAsString()),
                        id + " must not consume the legacy variant item");
                if ("chemical:bottle".equals(ingredient.get("item").getAsString()))
                {
                    assertEquals("forge:nbt", ingredient.get("type").getAsString(), id);
                    assertTrue(ingredient.get("nbt").getAsString()
                                    .contains("apparatus_variant:\"reagent_bottle\""),
                            id + " must require the reagent_bottle variant");
                    familyBottle = true;
                }
            }
            assertTrue(familyBottle, id + " must consume the chemical:bottle family item");
        }
    }

    private static boolean reachableIngredient(String item, Set<String> produced)
    {
        return !item.startsWith("chemical:")
                || WORLD_ITEMS.contains(item)
                || produced.contains(item);
    }

    private static Set<String> recipeResultItems()
    {
        Set<String> results = new HashSet<>();
        Path dir = dataDir().resolve("recipes");
        try (var stream = Files.list(dir))
        {
            for (Path file : stream.sorted().toList())
            {
                if (!file.getFileName().toString().endsWith(".json")) continue;
                JsonObject recipe = JsonParser.parseString(
                        Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
                JsonElement result = recipe.get("result");
                if (result == null) continue;
                for (JsonElement element : result.isJsonArray() ? result.getAsJsonArray() : single(result))
                {
                    if (element.isJsonObject() && element.getAsJsonObject().has("item"))
                        results.add(element.getAsJsonObject().get("item").getAsString());
                }
            }
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot list recipes", e);
        }
        return results;
    }

    private static JsonArray single(JsonElement element)
    {
        JsonArray array = new JsonArray();
        array.add(element);
        return array;
    }

    private static JsonObject recipe(String id)
    {
        Path file = recipeFile(id);
        assertTrue(Files.isRegularFile(file), "missing recipe " + file);
        try
        {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                    .getAsJsonObject();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    private static Path recipeFile(String id)
    {
        return dataDir().resolve("recipes").resolve(id + ".json");
    }

    private static JsonObject lang(String code)
    {
        Path file = Path.of("src", "main", "resources", "assets", "chemical", "lang", code + ".json");
        assertTrue(Files.isRegularFile(file), "missing lang " + file);
        try
        {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                    .getAsJsonObject();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    private static Path dataDir()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate data/chemical from "
                + Path.of("").toAbsolutePath());
    }
}
