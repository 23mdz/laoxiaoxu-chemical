package com.chemical.block;

import com.chemical.blockentity.VesselBlockEntity;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P5.4 insulation: the pure heat-loss factor the vessel thermal model applies
 * next to a polymer insulation block, the block's declared hardness, and the
 * shipped wool insulation recipe.
 *
 * <p>The recipe is checked as data here (the {@code tools/audit_data.py} data
 * audit and the headless server self-test load it through the real recipe
 * manager, which a plain JUnit test cannot bootstrap).</p>
 */
class InsulationTest
{
    private static final double EPS = 1e-9;

    @Test
    void insulationFactorWithoutAnInsulatedNeighbourIsOne()
    {
        assertEquals(1.0, VesselBlockEntity.insulationFactor(false), EPS,
                "a vessel without a touching insulation block keeps the full ambient loss");
    }

    @Test
    void insulationFactorNextToInsulationHalvesTheLoss()
    {
        assertEquals(0.5, VesselBlockEntity.insulationFactor(true), EPS,
                "an adjacent insulation block halves the environmental heat loss");
        assertEquals(0.5, VesselBlockEntity.INSULATION_LOSS_FACTOR, EPS);
    }

    @Test
    void insulationBlockIsAHardnessPointEightPlainBlock()
    {
        // constant variables: compiled in, so this does not need a Minecraft bootstrap
        assertEquals(0.8f, PolymerInsulationBlock.HARDNESS, 1e-6f);
        assertEquals(3.0f, PolymerInsulationBlock.BLAST_RESISTANCE, 1e-6f);
    }

    @Test
    void bundledWoolRecipeMatchesTheP54Specification()
    {
        JsonObject recipe = recipe("polymer_insulation_block_from_wool");
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());

        JsonArray ingredients = recipe.getAsJsonArray("ingredients");
        assertEquals(5, ingredients.size(), "four sheets plus one wool");
        int sheets = 0;
        boolean anyWool = false;
        for (JsonElement element : ingredients)
        {
            JsonObject ingredient = element.getAsJsonObject();
            if (ingredient.has("item")
                    && "chemical:polymer_sheet".equals(ingredient.get("item").getAsString()))
                sheets++;
            else if (ingredient.has("tag")
                    && "minecraft:wool".equals(ingredient.get("tag").getAsString()))
                anyWool = true;
        }
        assertEquals(4, sheets, "the recipe consumes exactly four polymer sheets");
        assertTrue(anyWool, "the recipe accepts the minecraft:wool item tag");

        JsonObject result = recipe.getAsJsonObject("result");
        assertEquals("chemical:polymer_insulation_block", result.get("item").getAsString());
        assertEquals(2, result.get("count").getAsInt());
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
