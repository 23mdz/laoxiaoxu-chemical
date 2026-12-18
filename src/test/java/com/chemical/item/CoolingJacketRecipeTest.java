package com.chemical.item;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V19-01: the cooling jacket is a survival-craftable block. The original
 * MASTER-PLAN 19.a recipe sketch is 6 copper ingots + 3 iron ingots in a
 * shaped grid; this test pins the shipped JSON to that sketch and checks the
 * name keys that make the crafted item readable in the required languages.
 */
class CoolingJacketRecipeTest
{
    @Test
    void recipeIsSixCopperThreeIronShaped()
    {
        JsonObject recipe = recipe("cooling_jacket");
        assertEquals("minecraft:crafting_shaped", recipe.get("type").getAsString());

        JsonArray pattern = recipe.getAsJsonArray("pattern");
        assertEquals(3, pattern.size(), "cooling jacket must be a 3x3 shaped recipe");
        JsonObject key = recipe.getAsJsonObject("key");
        Map<String, Integer> counts = new HashMap<>();
        for (var element : pattern)
        {
            String row = element.getAsString();
            assertEquals(3, row.length(), "every pattern row must be 3 slots wide");
            for (int i = 0; i < row.length(); i++)
                counts.merge(String.valueOf(row.charAt(i)), 1, Integer::sum);
        }
        assertEquals(6, counts.getOrDefault("C", 0), "needs six copper ingots");
        assertEquals(3, counts.getOrDefault("I", 0), "needs three iron ingots");
        assertEquals(Map.of("C", "minecraft:copper_ingot", "I", "minecraft:iron_ingot"),
                Map.of("C", key.getAsJsonObject("C").get("item").getAsString(),
                        "I", key.getAsJsonObject("I").get("item").getAsString()));

        JsonObject result = recipe.getAsJsonObject("result");
        assertEquals("chemical:cooling_jacket", result.get("item").getAsString());
        assertEquals(1, result.get("count").getAsInt());
    }

    @Test
    void nameKeysExistInRequiredLanguages()
    {
        for (String lang : new String[] {"en_us", "zh_cn"})
        {
            Path file = Path.of("src", "main", "resources", "assets", "chemical", "lang", lang + ".json");
            assertTrue(Files.isRegularFile(file), "missing lang file " + file);
            try
            {
                JsonObject names = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                        .getAsJsonObject();
                assertTrue(names.has("item.chemical.cooling_jacket"), lang + " needs the item name");
                assertTrue(names.has("block.chemical.cooling_jacket"), lang + " needs the block name");
            }
            catch (Exception e)
            {
                throw new IllegalStateException("cannot read " + file, e);
            }
        }
    }

    private static JsonObject recipe(String id)
    {
        Path file = dataDir().resolve("recipes").resolve(id + ".json");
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
