package com.chemical.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P7-ANIM: the three chapter titles, every step caption and the Ponder screen
 * controls must exist in both shipped languages. The captions only describe how
 * the apparatus is connected and what to observe: crafting/acquisition steps
 * are explicitly out of scope.
 */
class PonderLangTest
{
    private static final String[] UI_KEYS = {
            "chemical.guide.ponder",
            "chemical.guide.ponder.title",
            "chemical.guide.ponder.tab.1",
            "chemical.guide.ponder.tab.2",
            "chemical.guide.ponder.tab.3",
            "chemical.guide.ponder.prev",
            "chemical.guide.ponder.play",
            "chemical.guide.ponder.pause",
            "chemical.guide.ponder.next",
            "chemical.guide.ponder.replay",
            "chemical.guide.ponder.step",
            "chemical.guide.ponder.paused",
            "chemical.guide.ponder.finished",
            "chemical.guide.ponder.class.corrosive_gas",
            "chemical.guide.ponder.class.asphyxiant",
            "chemical.guide.ponder.class.nerve_agent",
            "chemical.guide.ponder.class.fluoride",
            "chemical.guide.ponder.class.pulmonary_irritant",
            "chemical.guide.ponder.class.systemic_poison"
    };

    private static final String[] CRAFTING_TERMS = {
            "craft", "recipe", "synthes", "合成", "配方"
    };

    private static Path langDirectory()
    {
        Path direct = Path.of("src", "main", "resources", "assets", "chemical", "lang");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/assets/chemical/lang");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate assets/chemical/lang from "
                + Path.of("").toAbsolutePath());
    }

    private static JsonObject lang(String language) throws Exception
    {
        String json = Files.readString(langDirectory().resolve(language + ".json"),
                StandardCharsets.UTF_8);
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private static String value(JsonObject language, String key)
    {
        assertTrue(language.has(key), "missing language key " + key);
        String value = language.get(key).getAsString();
        assertFalse(value.isBlank(), "blank language key " + key);
        return value;
    }

    private static List<String> storyboardKeys()
    {
        List<String> keys = new ArrayList<>();
        for (int chapter = 0; chapter < PonderScript.chapterCount(); chapter++)
        {
            keys.add(PonderScript.titleKey(chapter));
            for (int step = 0; step < PonderScript.stepCount(chapter); step++)
                keys.add(PonderScript.captionKey(chapter, step));
        }
        return keys;
    }

    @Test
    void everyChapterTitleAndStepCaptionExistsInBothLanguages() throws Exception
    {
        JsonObject en = lang("en_us");
        JsonObject zh = lang("zh_cn");
        List<String> keys = storyboardKeys();
        assertEquals(3 + 17, keys.size());
        for (String key : keys)
        {
            value(en, key);
            value(zh, key);
        }
    }

    @Test
    void everyPonderControlAndClassLabelExistsInBothLanguages() throws Exception
    {
        JsonObject en = lang("en_us");
        JsonObject zh = lang("zh_cn");
        for (String key : UI_KEYS)
        {
            value(en, key);
            value(zh, key);
        }
    }

    @Test
    void captionsAvoidCraftingAndAcquisitionSteps() throws Exception
    {
        JsonObject en = lang("en_us");
        JsonObject zh = lang("zh_cn");
        for (int chapter = 0; chapter < PonderScript.chapterCount(); chapter++)
        {
            for (int step = 0; step < PonderScript.stepCount(chapter); step++)
            {
                String key = PonderScript.captionKey(chapter, step);
                String english = value(en, key).toLowerCase(java.util.Locale.ROOT);
                String chinese = value(zh, key);
                for (String term : CRAFTING_TERMS)
                {
                    assertFalse(english.contains(term),
                            "English caption " + key + " mentions a crafting/acquisition term: " + english);
                    assertFalse(chinese.contains(term),
                            "Chinese caption " + key + " mentions a crafting/acquisition term: " + chinese);
                }
            }
        }
    }
}
