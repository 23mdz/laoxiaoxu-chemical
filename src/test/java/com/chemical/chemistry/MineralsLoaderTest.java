package com.chemical.chemistry;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V14-01: the mineral JSON loader validates unique ids and required fields,
 * turns unknown references into warnings, and never throws on bad data. Pure
 * data + pure Java, so the whole contract is asserted in a plain JUnit JVM.
 */
class MineralsLoaderTest
{
    private static final List<String> BUNDLED_IDS = List.of(
            "salt_ore", "rock_salt", "salt", "limestone",
            "sulfur_ore", "sulfur", "peat_block", "peat");

    private static final String VALID_ORE = """
            {
              "id": "test_ore",
              "display_key": "block.chemical.salt_ore",
              "ore_block": "chemical:salt_ore",
              "raw_item": "chemical:rock_salt",
              "product": "chemical:salt",
              "drop": { "item": "chemical:rock_salt", "count": 2 },
              "rarity": "common",
              "density": 8
            }
            """;

    private static final String VALID_MATERIAL = """
            {
              "id": "test_material",
              "display_key": "item.chemical.rock_salt",
              "raw_item": "chemical:rock_salt",
              "product": "chemical:salt",
              "rarity": "common"
            }
            """;

    // ------------------------------------------------------------ bundled ----

    @Test
    void bundledIndexLoadsAllEightMineralsInOrder()
    {
        Minerals.LoadResult result = MineralsLoader.loadBundled();
        assertTrue(result.errors().isEmpty(), result.errors().toString());
        assertTrue(result.warnings().isEmpty(), result.warnings().toString());
        assertEquals(BUNDLED_IDS, List.copyOf(result.minerals().keySet()));
    }

    @Test
    void bundledRowsKeepTheExistingDropsDensitiesAndChains()
    {
        Map<String, Minerals.Mineral> minerals = MineralsLoader.loadBundled().minerals();
        assertOre(minerals.get("salt_ore"), "chemical:salt_ore", "chemical:rock_salt",
                "chemical:salt", "chemical:rock_salt", 2, Minerals.Rarity.COMMON, 8);
        assertOre(minerals.get("limestone"), "chemical:limestone", "chemical:limestone",
                "chemical:limestone", "chemical:limestone", 1, Minerals.Rarity.COMMON, 5);
        assertOre(minerals.get("sulfur_ore"), "chemical:sulfur_ore", "chemical:sulfur",
                "chemical:sulfur", "chemical:sulfur", 2, Minerals.Rarity.UNCOMMON, 4);
        assertOre(minerals.get("peat_block"), "chemical:peat_block", "chemical:peat",
                "chemical:biomass", "chemical:peat", 2, Minerals.Rarity.UNCOMMON, 4);

        assertMaterial(minerals.get("rock_salt"), "chemical:rock_salt", "chemical:salt",
                Minerals.Rarity.COMMON);
        assertMaterial(minerals.get("salt"), "chemical:salt", "chemical:salt",
                Minerals.Rarity.COMMON);
        assertMaterial(minerals.get("sulfur"), "chemical:sulfur", "chemical:sulfur",
                Minerals.Rarity.UNCOMMON);
        assertMaterial(minerals.get("peat"), "chemical:peat", "chemical:biomass",
                Minerals.Rarity.UNCOMMON);
    }

    @Test
    void bundledRowsReuseTheExistingBlockAndItemDisplayKeys()
    {
        Map<String, Minerals.Mineral> minerals = MineralsLoader.loadBundled().minerals();
        assertEquals("block.chemical.salt_ore", minerals.get("salt_ore").displayKey());
        assertEquals("item.chemical.rock_salt", minerals.get("rock_salt").displayKey());
        assertEquals("item.chemical.salt", minerals.get("salt").displayKey());
        assertEquals("block.chemical.limestone", minerals.get("limestone").displayKey());
        assertEquals("block.chemical.sulfur_ore", minerals.get("sulfur_ore").displayKey());
        assertEquals("item.chemical.sulfur", minerals.get("sulfur").displayKey());
        assertEquals("block.chemical.peat_block", minerals.get("peat_block").displayKey());
        assertEquals("item.chemical.peat", minerals.get("peat").displayKey());
    }

    // ---------------------------------------------------------- uniqueness ----

    @Test
    void duplicateIdIsRejectedAndTheFirstRowWins()
    {
        JsonObject index = JsonParser.parseString(
                "{\"schema\":1,\"files\":[\"a.json\",\"b.json\"]}").getAsJsonObject();
        JsonObject first = object(VALID_MATERIAL);
        first.addProperty("product", "chemical:salt");
        JsonObject second = object(VALID_MATERIAL);
        second.addProperty("product", "chemical:sulfur");
        Minerals.LoadResult result = MineralsLoader.load(index,
                name -> name.equals("a.json") ? first.toString() : second.toString(),
                Minerals.KnownReferences.NONE);
        assertEquals(1, result.minerals().size());
        assertEquals("chemical:salt", result.minerals().get("test_material").product());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("duplicate mineral id 'test_material'")),
                result.errors().toString());
    }

    // ------------------------------------------------------------ required ----

    @Test
    void missingRequiredFieldRejectsTheRow()
    {
        for (String field : List.of("id", "display_key", "raw_item", "product", "rarity"))
        {
            JsonObject row = object(VALID_ORE);
            row.remove(field);
            Minerals.LoadResult result = loadOne(row.toString());
            assertTrue(result.minerals().isEmpty(), field);
            assertTrue(result.errors().stream().anyMatch(e -> e.contains("'" + field + "'")),
                    () -> field + ": " + result.errors());
        }
    }

    @Test
    void malformedReferenceValuesAreRejected()
    {
        String[][] cases = {
                {"id", "Salt Ore"},
                {"display_key", "Block Chemical"},
                {"raw_item", "rock_salt"},
                {"product", "chemical:"},
                {"ore_block", "chemical:salt ore"}
        };
        for (String[] testCase : cases)
        {
            JsonObject row = object(VALID_ORE);
            row.addProperty(testCase[0], testCase[1]);
            Minerals.LoadResult result = loadOne(row.toString());
            assertTrue(result.minerals().isEmpty(), testCase[0]);
            assertTrue(result.errors().stream().anyMatch(e -> e.contains(testCase[0])),
                    () -> testCase[0] + ": " + result.errors());
        }
        JsonObject badDropItem = object(VALID_ORE);
        badDropItem.getAsJsonObject("drop").addProperty("item", "rock_salt");
        Minerals.LoadResult result = loadOne(badDropItem.toString());
        assertTrue(result.minerals().isEmpty());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("drop") && e.contains("item")),
                result.errors().toString());
    }

    @Test
    void oreBlockDropAndDensityRulesAreEnforced()
    {
        JsonObject noDrop = object(VALID_ORE);
        noDrop.remove("drop");
        Minerals.LoadResult result = loadOne(noDrop.toString());
        assertTrue(result.minerals().isEmpty());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("requires 'drop'")),
                result.errors().toString());

        JsonObject noOreBlock = object(VALID_ORE);
        noOreBlock.remove("ore_block");
        noOreBlock.remove("density");
        result = loadOne(noOreBlock.toString());
        assertTrue(result.minerals().isEmpty());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("'drop' requires 'ore_block'")),
                result.errors().toString());

        JsonObject densityWithoutOre = object(VALID_MATERIAL);
        densityWithoutOre.addProperty("density", 8);
        result = loadOne(densityWithoutOre.toString());
        assertTrue(result.minerals().isEmpty());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("'density' requires 'ore_block'")),
                result.errors().toString());
    }

    @Test
    void dropCountDefaultsToOneAndRejectsImpossibleValues()
    {
        JsonObject defaulted = object(VALID_ORE);
        defaulted.getAsJsonObject("drop").remove("count");
        Minerals.LoadResult result = loadOne(defaulted.toString());
        assertTrue(result.errors().isEmpty(), result.errors().toString());
        assertEquals(1, result.minerals().get("test_ore").drop().count());

        for (String count : List.of("0", "65", "1.5", "\"two\""))
        {
            JsonObject row = object(VALID_ORE);
            row.getAsJsonObject("drop").add("count", JsonParser.parseString(count));
            result = loadOne(row.toString());
            assertTrue(result.minerals().isEmpty(), count);
            assertTrue(result.errors().stream().anyMatch(e -> e.contains("drop") && e.contains("count")),
                    count + ": " + result.errors());
        }
    }

    @Test
    void densityIsOptionalBoundedAndIntegral()
    {
        JsonObject omitted = object(VALID_ORE);
        omitted.remove("density");
        Minerals.LoadResult result = loadOne(omitted.toString());
        assertEquals(0, result.minerals().get("test_ore").density());

        for (String density : List.of("-1", "65", "8.5", "\"high\""))
        {
            JsonObject row = object(VALID_ORE);
            row.add("density", JsonParser.parseString(density));
            result = loadOne(row.toString());
            assertTrue(result.minerals().isEmpty(), density);
            assertTrue(result.errors().stream().anyMatch(e -> e.contains("density")),
                    density + ": " + result.errors());
        }
    }

    @Test
    void rarityMustBeAKnownTierAndIsCaseInsensitive()
    {
        JsonObject unknown = object(VALID_ORE);
        unknown.addProperty("rarity", "legendary");
        Minerals.LoadResult result = loadOne(unknown.toString());
        assertTrue(result.minerals().isEmpty());
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("unknown rarity 'legendary'")),
                result.errors().toString());

        JsonObject mixedCase = object(VALID_ORE);
        mixedCase.addProperty("rarity", "Common");
        result = loadOne(mixedCase.toString());
        assertTrue(result.errors().isEmpty(), result.errors().toString());
        assertEquals(Minerals.Rarity.COMMON, result.minerals().get("test_ore").rarity());
    }

    @Test
    void unknownFieldsAreIgnoredForForwardCompatibility()
    {
        JsonObject row = object(VALID_ORE);
        row.addProperty("future_note", "added by a later data pack");
        Minerals.LoadResult result = loadOne(row.toString());
        assertTrue(result.errors().isEmpty(), result.errors().toString());
        assertNotNull(result.minerals().get("test_ore"));
    }

    // -------------------------------------------------------- references ----

    @Test
    void unknownReferencesWarnAndKeepTheRow()
    {
        JsonObject row = object(VALID_ORE);
        row.addProperty("display_key", "missing.lang.key");
        row.addProperty("ore_block", "chemical:missing_block");
        row.addProperty("raw_item", "chemical:missing_raw");
        row.addProperty("product", "chemical:missing_product");
        row.getAsJsonObject("drop").addProperty("item", "chemical:missing_drop");
        Minerals.KnownReferences known = new Minerals.KnownReferences(
                Set.of(), Set.of(), Set.of());
        Minerals.LoadResult result = loadOne(row.toString(), known);
        assertTrue(result.errors().isEmpty(), result.errors().toString());
        assertEquals(1, result.minerals().size());
        assertEquals(5, result.warnings().size(), result.warnings().toString());
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("unknown block reference 'chemical:missing_block'")));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("unknown item reference 'chemical:missing_raw'") && w.contains("raw_item")));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("unknown item reference 'chemical:missing_product'") && w.contains("product")));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("unknown item reference 'chemical:missing_drop'") && w.contains("drop.item")));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("unknown lang key reference 'missing.lang.key'")));
    }

    @Test
    void knownReferencesProduceNoWarnings()
    {
        Minerals.KnownReferences known = new Minerals.KnownReferences(
                Set.of("chemical:salt_ore"),
                Set.of("chemical:rock_salt", "chemical:salt"),
                Set.of("block.chemical.salt_ore"));
        Minerals.LoadResult result = loadOne(VALID_ORE, known);
        assertTrue(result.errors().isEmpty(), result.errors().toString());
        assertTrue(result.warnings().isEmpty(), result.warnings().toString());
        assertEquals(1, result.minerals().size());
    }

    // -------------------------------------------------------------- index ----

    @Test
    void malformedJsonMissingFileAndNonObjectRootBecomeDiagnostics()
    {
        JsonObject index = JsonParser.parseString(
                "{\"schema\":1,\"files\":[\"bad.json\",\"array.json\",\"missing.json\",\"ok.json\"]}")
                .getAsJsonObject();
        Minerals.LoadResult result = MineralsLoader.load(index, name -> switch (name)
        {
            case "bad.json" -> "{";
            case "array.json" -> "[]";
            case "missing.json" -> null;
            default -> VALID_ORE;
        }, Minerals.KnownReferences.NONE);
        assertEquals(1, result.minerals().size());
        assertEquals(3, result.errors().size(), result.errors().toString());
        assertTrue(result.errors().stream().anyMatch(e -> e.startsWith("bad.json") && e.contains("invalid JSON")));
        assertTrue(result.errors().stream().anyMatch(e -> e.startsWith("array.json") && e.contains("JSON object")));
        assertTrue(result.errors().stream().anyMatch(e -> e.startsWith("missing.json") && e.contains("missing")));
    }

    @Test
    void indexSchemaAndFileNamesAreValidated()
    {
        for (String indexJson : List.of(
                "{\"schema\":2,\"files\":[\"test_ore.json\"]}",
                "{\"schema\":1}",
                "{\"schema\":1,\"files\":[]}",
                "{\"schema\":1,\"files\":[\"../test_ore.json\"]}"))
        {
            JsonObject index = JsonParser.parseString(indexJson).getAsJsonObject();
            Minerals.LoadResult result = MineralsLoader.load(index, name -> VALID_ORE,
                    Minerals.KnownReferences.NONE);
            assertTrue(result.minerals().isEmpty(), indexJson);
            assertFalse(result.errors().isEmpty(), indexJson);
        }
        JsonObject duplicateFile = JsonParser.parseString(
                "{\"schema\":1,\"files\":[\"test_ore.json\",\"test_ore.json\"]}").getAsJsonObject();
        Minerals.LoadResult result = MineralsLoader.load(duplicateFile, name -> VALID_ORE,
                Minerals.KnownReferences.NONE);
        assertTrue(result.errors().stream().anyMatch(e -> e.contains("listed more than once")),
                result.errors().toString());
        assertEquals(1, result.minerals().size());
    }

    // ------------------------------------------------------------ helpers ----

    private static void assertOre(Minerals.Mineral mineral, String oreBlock, String rawItem,
                                  String product, String dropItem, int dropCount,
                                  Minerals.Rarity rarity, int density)
    {
        assertNotNull(mineral);
        assertTrue(mineral.isOre(), mineral.id());
        assertEquals(oreBlock, mineral.oreBlock(), mineral.id());
        assertEquals(rawItem, mineral.rawItem(), mineral.id());
        assertEquals(product, mineral.product(), mineral.id());
        assertEquals(new Minerals.Drop(dropItem, dropCount), mineral.drop(), mineral.id());
        assertEquals(rarity, mineral.rarity(), mineral.id());
        assertEquals(density, mineral.density(), mineral.id());
    }

    private static void assertMaterial(Minerals.Mineral mineral, String rawItem, String product,
                                       Minerals.Rarity rarity)
    {
        assertNotNull(mineral);
        assertFalse(mineral.isOre(), mineral.id());
        assertEquals(rawItem, mineral.rawItem(), mineral.id());
        assertEquals(product, mineral.product(), mineral.id());
        assertEquals(rarity, mineral.rarity(), mineral.id());
        assertEquals(0, mineral.density(), mineral.id());
        assertTrue(mineral.drop() == null, mineral.id());
    }

    private static JsonObject object(String json)
    {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static Minerals.LoadResult loadOne(String json)
    {
        return loadOne(json, Minerals.KnownReferences.NONE);
    }

    private static Minerals.LoadResult loadOne(String json, Minerals.KnownReferences known)
    {
        JsonObject index = JsonParser.parseString(
                "{\"schema\":1,\"files\":[\"test_ore.json\"]}").getAsJsonObject();
        return MineralsLoader.load(index,
                name -> name.equals("test_ore.json") ? json : null, known);
    }
}
