package com.chemical.compat.jei;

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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V21.1: the Chemical Substances category has no slots, so JEI 15 only lists it
 * for an item registered as its catalyst. Before V21.1 the category had none
 * and the whole page (including the V16 routes row) was unreachable in-game.
 */
class SubstancePageAccessTest
{
    private static final List<String> LANGUAGES = List.of(
            "de_de", "en_us", "es_es", "fr_fr", "ja_jp", "ko_kr", "pt_br", "ru_ru", "zh_cn", "zh_tw");

    private static Path langDirectory()
    {
        Path direct = Path.of("src", "main", "resources", "assets", "chemical", "lang");
        if (Files.isDirectory(direct)) return direct;
        Path current = Path.of("").toAbsolutePath();
        while (current != null)
        {
            Path nested = current.resolve("src/main/resources/assets/chemical/lang");
            if (Files.isDirectory(nested)) return nested;
            current = current.getParent();
        }
        throw new IllegalStateException("cannot locate assets/chemical/lang from "
                + Path.of("").toAbsolutePath());
    }

    private static Path resourcesDirectory()
    {
        return langDirectory().getParent().getParent().getParent();
    }

    @Test
    void substanceCategoryIsReachableFromTheReagentBottleCatalyst()
    {
        assertEquals("chemical:substance", SubstancePageAccess.categoryTypeId());
        assertEquals("chemical:reagent_bottle", SubstancePageAccess.catalystItemId());
        assertEquals("reagent_bottle", SubstancePageAccess.CATALYST_APPARATUS_ID);
        assertTrue(SubstancePageAccess.entryPointDescription().contains("chemical:reagent_bottle"));
        assertTrue(SubstancePageAccess.entryPointDescription().contains("chemical:substance"));
        assertFalse(SubstancePageAccess.catalystItemId().equals(SubstancePageAccess.categoryTypeId()),
                "catalyst item and category id must stay distinct");
    }

    @Test
    void catalystItemHasADisplayNameInEveryShippedLanguage() throws IOException
    {
        String itemKey = "item." + SubstancePageAccess.catalystItemId().replace(':', '.');
        assertEquals("item.chemical.reagent_bottle", itemKey);
        for (String language : LANGUAGES)
        {
            JsonObject json = JsonParser.parseString(Files.readString(
                    langDirectory().resolve(language + ".json"), StandardCharsets.UTF_8)).getAsJsonObject();
            assertTrue(json.has(itemKey), language + " is missing the catalyst item name " + itemKey);
            assertFalse(json.get(itemKey).getAsString().isBlank(),
                    language + " has a blank catalyst item name");
        }
    }

    @Test
    void registersEveryRealContainerFamilyAsCatalyst()
    {
        List<String> apparatusIds = SubstancePageAccess.catalystApparatusIds();
        for (String expected : List.of("beaker", "flask", "test_tube", "bottle", "gas_bottle",
                "reagent_bottle"))
            assertTrue(apparatusIds.contains(expected),
                    "substance catalyst list must contain the real container " + expected);
        assertEquals(new HashSet<>(apparatusIds).size(), apparatusIds.size(),
                "catalyst apparatus ids must be unique");
        assertTrue(apparatusIds.contains(SubstancePageAccess.CATALYST_APPARATUS_ID),
                "the legacy reagent bottle stays a catalyst for old saves and commands");
        List<String> itemIds = SubstancePageAccess.catalystItemIds();
        assertEquals(apparatusIds.size(), itemIds.size());
        for (int i = 0; i < apparatusIds.size(); i++)
            assertEquals("chemical:" + apparatusIds.get(i), itemIds.get(i));
    }

    @Test
    void everyCatalystApparatusIsShippedInBuiltinOrFamilyData() throws IOException
    {
        Path apparatus = resourcesDirectory().resolve("assets").resolve("chemical").resolve("apparatus");
        JsonObject families = JsonParser.parseString(Files.readString(
                apparatus.resolve("families.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        Set<String> known = new HashSet<>();
        for (var family : families.getAsJsonArray("families"))
            known.add(family.getAsJsonObject().get("id").getAsString());
        for (var item : JsonParser.parseString(Files.readString(
                apparatus.resolve("builtin.json"), StandardCharsets.UTF_8)).getAsJsonArray())
            known.add(item.getAsJsonObject().get("id").getAsString());
        for (String apparatusId : SubstancePageAccess.catalystApparatusIds())
            assertTrue(known.contains(apparatusId),
                    "catalyst apparatus id is not shipped by builtin.json or families.json: " + apparatusId);
    }

    @Test
    void everyCatalystItemHasADisplayNameInEveryShippedLanguage() throws IOException
    {
        for (String apparatusId : SubstancePageAccess.catalystApparatusIds())
        {
            String itemKey = "item." + SubstancePageAccess.catalystItemId(apparatusId).replace(':', '.');
            for (String language : LANGUAGES)
            {
                JsonObject json = JsonParser.parseString(Files.readString(
                        langDirectory().resolve(language + ".json"), StandardCharsets.UTF_8)).getAsJsonObject();
                assertTrue(json.has(itemKey), language + " is missing the catalyst item name " + itemKey);
                assertFalse(json.get(itemKey).getAsString().isBlank(),
                        language + " has a blank catalyst item name for " + itemKey);
            }
        }
    }
}
