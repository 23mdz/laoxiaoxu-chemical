package com.chemical.item;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P5.3/P5.3b dye world effect: the three indicator + white wool shapeless
 * recipes are 1:1 and each consumes the {@code chemical:indicator} family item
 * with its variant NBT (phenolphthalein, methyl orange, litmus paper), not the
 * legacy variant item ids.
 */
class IndicatorDyeRecipeTest
{
    @Test
    void phenolphthaleinDyesWhiteWoolPink()
    {
        assertDyeRecipe("pink_wool_from_phenolphthalein", "phenolphthalein",
                "minecraft:pink_wool");
    }

    @Test
    void methylOrangeDyesWhiteWoolOrange()
    {
        assertDyeRecipe("orange_wool_from_methyl_orange", "methyl_orange",
                "minecraft:orange_wool");
    }

    @Test
    void litmusPaperDyesWhiteWoolBlue()
    {
        assertDyeRecipe("blue_wool_from_litmus_paper", "litmus_paper",
                "minecraft:blue_wool");
    }

    private static void assertDyeRecipe(String id, String variant, String wool)
    {
        JsonObject recipe = recipe(id);
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());

        JsonArray ingredients = recipe.getAsJsonArray("ingredients");
        assertEquals(2, ingredients.size(), id + " must stay a 1:1 recipe");
        JsonObject indicator = findItem(ingredients, "chemical:indicator");
        assertNotNull(indicator, id + " consumes the chemical:indicator family item");
        assertEquals("forge:nbt", indicator.get("type").getAsString(),
                id + " must use the forge:nbt ingredient type");
        String nbt = indicator.get("nbt").getAsString();
        assertTrue(nbt.contains("apparatus_variant:\"" + variant + "\""),
                id + " must require apparatus_variant " + variant + " in " + nbt);
        assertTrue(hasItem(ingredients, "minecraft:white_wool"), id + " consumes white wool");

        JsonObject result = recipe.getAsJsonObject("result");
        assertEquals(wool, result.get("item").getAsString());
        assertEquals(1, result.get("count").getAsInt(), id + " returns one wool");
    }

    private static boolean hasItem(JsonArray ingredients, String item)
    {
        return findItem(ingredients, item) != null;
    }

    private static JsonObject findItem(JsonArray ingredients, String item)
    {
        for (JsonElement element : ingredients)
        {
            JsonObject ingredient = element.getAsJsonObject();
            if (ingredient.has("item") && item.equals(ingredient.get("item").getAsString()))
                return ingredient;
        }
        return null;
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
