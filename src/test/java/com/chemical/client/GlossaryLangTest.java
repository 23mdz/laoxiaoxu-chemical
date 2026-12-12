package com.chemical.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V3.3 guide entry hint: the lab manual strip and the command it advertises
 * must exist in both shipped languages. The command itself is covered by
 * {@code GlossaryCommandTest}; this pins the guide-side keys.
 */
class GlossaryLangTest
{
    private static final String HINT_KEY = "chemical.guide.glossary.hint";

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

    @Test
    void guideGlossaryHintExistsInBothLanguages() throws Exception
    {
        String zh = value(lang("zh_cn"), HINT_KEY);
        String en = value(lang("en_us"), HINT_KEY);
        assertTrue(zh.contains("/chemical glossary"), "Chinese hint must advertise the command: " + zh);
        assertTrue(en.contains("/chemical glossary"), "English hint must advertise the command: " + en);
    }
}
