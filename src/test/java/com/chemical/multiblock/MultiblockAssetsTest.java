package com.chemical.multiblock;

import com.chemical.blockentity.BlockEntitySave;
import com.chemical.core.multiblock.LocalPos;
import com.chemical.core.multiblock.MultiblockPattern;
import com.chemical.core.multiblock.MultiblockPatternJson;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.core.save.SaveCategory;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** V9-a shipped data/assets: the complete large-reactor example and its resources. */
class MultiblockAssetsTest
{
    private static JsonObject json(String relative) throws IOException
    {
        return JsonParser.parseString(Files.readString(MultiblockTestSupport.resource(relative)))
                .getAsJsonObject();
    }

    @Test
    void shippedLargeReactorPatternIsComplete()
    {
        String text = MultiblockTestSupport.shippedPatternJson();
        MultiblockPatternJson.ParseResult result =
                MultiblockPatternJson.parse(text, "chemical:large_reactor");
        assertTrue(result.ok(), result.diagnostics().toString());
        MultiblockPattern pattern = result.pattern();
        assertEquals("chemical:large_reactor", pattern.id());
        assertEquals("chemical:multiblock_controller", pattern.controller());
        assertEquals("cstr_reactor", pattern.baseKind());
        assertEquals(MultiblockPattern.Maturity.EXPERIMENTAL, pattern.maturity());
        assertEquals(-2, pattern.min().x());
        assertEquals(-5, pattern.min().z());
        assertEquals(2, pattern.max().x());
        assertEquals(4, pattern.max().y());
        assertEquals(0, pattern.max().z());
        assertEquals(27, pattern.interiorCount());
        assertEquals(2, pattern.ports().size());
        assertEquals("feed", pattern.portNamed("feed").name());
        assertEquals(com.chemical.core.flowsheet.FlowsheetApi.PortDirection.IN, pattern.portNamed("feed").direction());
        assertEquals("product", pattern.portNamed("product").name());
        assertEquals(com.chemical.core.flowsheet.FlowsheetApi.PortDirection.OUT, pattern.portNamed("product").direction());
        // V9-b: 4000 + 27 * 500 = 17,500 mL, same effective value as the V9-a fixed sample
        assertTrue(pattern.scaling().isPerInterior());
        assertEquals(null, pattern.scaling().capacityMl());
        assertEquals(17500, pattern.scaling().capacityFor(4000, pattern.interiorCount()));
        assertEquals(5, pattern.shellLayerCount(), "y=0..4 each carry shell blocks");
        assertTrue(pattern.cellAt(LocalPos.ZERO) != null);
        assertEquals(MultiblockPattern.CellKind.CONTROLLER,
                pattern.cellAt(LocalPos.ZERO).kind());
        assertTrue(MultiblockPatternJson.unknownBlocks(pattern, id -> true).isEmpty());
    }

    @Test
    void shippedLayerTableCountsAreConsistent()
    {
        MultiblockPattern pattern = MultiblockTestSupport.pattern(MultiblockTestSupport.shippedPatternJson(),
                "chemical:large_reactor");
        int shellBlocks = 0;
        int air = 0;
        int interior = 0;
        int controller = 0;
        for (MultiblockPattern.Cell cell : pattern.cells().values())
        {
            switch (cell.kind())
            {
                case BLOCKS, OPTIONAL_BLOCKS -> shellBlocks++;
                case AIR -> air++;
                case INTERIOR -> interior++;
                case CONTROLLER -> controller++;
            }
        }
        assertEquals(150, pattern.cellCount(), "5x5x6 bounds");
        assertEquals(98, shellBlocks, "5x5x5 shell minus 3x3x3 interior");
        assertEquals(27, interior);
        assertEquals(24, air, "the z=0 controller plane is air except the controller");
        assertEquals(1, controller);
        assertEquals(150, shellBlocks + air + interior + controller);
    }

    @Test
    void controllerAssetsAndRecipeResolve() throws IOException
    {
        JsonObject blockstate = json("assets/chemical/blockstates/multiblock_controller.json");
        JsonObject variants = blockstate.getAsJsonObject("variants");
        assertEquals(8, variants.size(), "four facings x formed=false/true");
        for (String facing : new String[]{"north", "east", "south", "west"})
        {
            assertTrue(variants.has("facing=" + facing + ",formed=false"), "variant false " + facing);
            assertTrue(variants.has("facing=" + facing + ",formed=true"), "variant true " + facing);
            for (String formed : new String[]{"false", "true"})
            {
                String model = variants.getAsJsonObject("facing=" + facing + ",formed=" + formed)
                        .get("model").getAsString();
                String path = model.replace("chemical:", "assets/chemical/models/") + ".json";
                assertTrue(Files.isRegularFile(MultiblockTestSupport.resource(path)), "missing model " + path);
            }
        }
        JsonObject itemModel = json("assets/chemical/models/item/multiblock_controller.json");
        assertEquals("chemical:block/controller", itemModel.get("parent").getAsString());
        assertTrue(Files.isRegularFile(MultiblockTestSupport.resource("schema/multiblock_pattern.schema.json")));
        assertTrue(Files.isRegularFile(MultiblockTestSupport.resource("data/chemical/multiblocks/large_reactor.json")));
        assertTrue(Files.isRegularFile(MultiblockTestSupport.resource("data/chemical/multiblocks/distillation_tower.json")));
    }

    @Test
    void controllerRecipeUsesOnlyVanillaItemsAndThePidController()
    {
        try
        {
            JsonObject recipe = json("data/chemical/recipes/multiblock_controller.json");
            assertEquals("minecraft:crafting_shaped", recipe.get("type").getAsString());
            JsonArray pattern = recipe.getAsJsonArray("pattern");
            assertEquals(3, pattern.size());
            assertEquals("ICI", pattern.get(0).getAsString());
            assertEquals("GTG", pattern.get(1).getAsString());
            assertEquals("ICI", pattern.get(2).getAsString());
            JsonObject key = recipe.getAsJsonObject("key");
            Set<String> ingredients = new LinkedHashSet<>();
            for (String symbol : key.keySet())
                ingredients.add(key.getAsJsonObject(symbol).get("item").getAsString());
            assertEquals(Set.of("minecraft:iron_ingot", "minecraft:copper_ingot", "minecraft:glass",
                    "chemical:controller"), ingredients);
            for (String ingredient : ingredients)
                assertTrue(!ingredient.startsWith("chemical:polymer_"),
                        "V18 product consumers must not change: " + ingredient);
            JsonObject result = recipe.getAsJsonObject("result");
            assertEquals("chemical:multiblock_controller", result.get("item").getAsString());
            assertEquals(1, result.get("count").getAsInt());
        }
        catch (IOException exception)
        {
            throw new AssertionError(exception);
        }
    }

    @Test
    void schemaDocumentDeclaresTheV9aFields() throws IOException
    {
        JsonObject schema = json("schema/multiblock_pattern.schema.json");
        assertEquals("object", schema.get("type").getAsString());
        JsonObject properties = schema.getAsJsonObject("properties");
        for (String field : new String[]{"schema", "id", "controller", "base_kind", "maturity", "bounds",
                "layers", "legend", "ports", "scaling"})
            assertTrue(properties.has(field), "schema field " + field);
        JsonArray required = schema.getAsJsonArray("required");
        assertEquals(9, required.size(), "scaling is optional in 9-a");
    }

    @Test
    void langKeysAreCompleteInEnglishAndChinese() throws IOException
    {
        JsonObject en = json("assets/chemical/lang/en_us.json");
        JsonObject zh = json("assets/chemical/lang/zh_cn.json");
        String[] keys = {
                "block.chemical.multiblock_controller",
                "chemical.multiblock.title",
                "chemical.multiblock.msg.status",
                "chemical.multiblock.msg.assembled",
                "chemical.multiblock.msg.assemble_failed",
                "chemical.multiblock.msg.assemble_failed_reason",
                "chemical.multiblock.state.idle",
                "chemical.multiblock.state.formed",
                "chemical.multiblock.state.broken",
                "chemical.multiblock.state.unloaded",
                "chemical.multiblock.maturity.experimental",
                "chemical.multiblock.maturity.stable",
                "chemical.multiblock.pattern.chemical:large_reactor",
                "chemical.multiblock.pattern.chemical:distillation_tower",
                "chemical.multiblock.process_title",
                "chemical.multiblock.process_title_stages",
                "chemical.multiblock.diag.PATTERN_SCHEMA_UNSUPPORTED",
                "chemical.multiblock.diag.PATTERN_STALE",
                "chemical.multiblock.diag.UNKNOWN_BLOCK",
                "chemical.multiblock.diag.MEMBERS_UNLOADED",
                "chemical.multiblock.diag.MISSING_BLOCK",
                "chemical.multiblock.diag.WRONG_BLOCK",
                "chemical.multiblock.diag.UNEXPECTED_BLOCK",
                "chemical.multiblock.diag.PORT_BLOCKED",
                "chemical.multiblock.diag.SHELL_HAS_BLOCK_ENTITY",
                "chemical.multiblock.diag.STRUCTURE_BROKEN",
                "chemical.multiblock.diag.PORT_DIRECTION_MISMATCH",
                "chemical.multiblock.diag.CAPACITY_CLAMPED"
        };
        for (String key : keys)
        {
            assertTrue(en.has(key), "en_us missing " + key);
            assertTrue(zh.has(key), "zh_cn missing " + key);
        }
        assertEquals(countPlaceholders(en.get("chemical.multiblock.msg.status").getAsString()), 3);
        assertEquals(countPlaceholders(zh.get("chemical.multiblock.msg.status").getAsString()), 3);
        assertEquals(countPlaceholders(en.get("chemical.multiblock.msg.assemble_failed_reason").getAsString()), 2);
        assertEquals(countPlaceholders(zh.get("chemical.multiblock.msg.assemble_failed_reason").getAsString()), 2);
        assertEquals(countPlaceholders(en.get("chemical.multiblock.process_title").getAsString()), 2);
        assertEquals(countPlaceholders(zh.get("chemical.multiblock.process_title").getAsString()), 2);
        assertEquals(countPlaceholders(en.get("chemical.multiblock.process_title_stages").getAsString()), 3);
        assertEquals(countPlaceholders(zh.get("chemical.multiblock.process_title_stages").getAsString()), 3);
    }

    private static int countPlaceholders(String text)
    {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf("%s", index)) >= 0)
        {
            count++;
            index += 2;
        }
        return count;
    }

    @Test
    void saveCategoryContractStaysAdditive()
    {
        assertEquals("multiblock", SaveCategory.MULTIBLOCK.id());
        assertEquals(5, BlockEntitySave.registry().size());
        assertEquals(1, BlockEntitySave.multiblockRegistry().size());
        assertEquals(2, BlockEntitySave.currentVersion(SaveCategory.MULTIBLOCK));
        assertEquals(2, BlockEntitySave.currentVersion(SaveCategory.CONTINUOUS_PROCESS));
        assertEquals("formed", MultiblockState.FORMED.persistedName());
        assertEquals("unloaded", MultiblockState.UNLOADED.persistedName());
        assertTrue(!MultiblockState.UNLOADED.persistable());
    }
}
