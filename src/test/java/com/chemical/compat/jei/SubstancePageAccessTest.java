package com.chemical.compat.jei;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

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
}
