package com.chemical.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.5 GUI regression: the container title of a process device is built from
 * {@code chemical.process.title.<kind.label()>} (see ContinuousProcessBlock),
 * so the P4.2 gas-separation and electrolyser units render the raw translation
 * key across the whole header when the key is missing; it then paints over the
 * "流股" button. This pins the keys (and the agreed strings) in both languages.
 */
class ProcessScreenLangTest
{
    private static final String GAS_SEPARATION = "chemical.process.title.gas_separation";
    private static final String ELECTROLYZER = "chemical.process.title.electrolyzer";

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

    private static String title(JsonObject language, String key)
    {
        assertTrue(language.has(key), "missing language key " + key);
        String value = language.get(key).getAsString();
        assertFalse(value.isBlank(), "blank language key " + key);
        return value;
    }

    @Test
    void p4DeviceTitlesExistInBothLanguages() throws Exception
    {
        JsonObject zh = lang("zh_cn");
        assertEquals("工艺气体分离", title(zh, GAS_SEPARATION));
        assertEquals("工艺电解槽", title(zh, ELECTROLYZER));

        JsonObject en = lang("en_us");
        assertEquals("Gas Separation", title(en, GAS_SEPARATION));
        assertEquals("Electrolyzer", title(en, ELECTROLYZER));
    }
}
