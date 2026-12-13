package com.chemical.client;

import com.chemical.chemistry.DataErrorNotice;
import com.chemical.chemistry.diagnostics.DeviceKind;
import com.chemical.chemistry.diagnostics.FaultKind;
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
 * V10.1/17.2/17.3/17.8 language coverage: every key the new diagnostics, the
 * disclosure layer, the kinetics summary and the data-error notice reference
 * must exist in both shipped languages.
 */
class V10LangTest
{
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

    private static JsonObject lang(String language) throws IOException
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
    void everyDeviceAndFaultHasAMessageAndAnActionKeyInBothLanguages() throws Exception
    {
        for (String language : List.of("en_us", "zh_cn"))
        {
            JsonObject lang = lang(language);
            for (DeviceKind kind : DeviceKind.values())
            {
                for (FaultKind fault : FaultKind.values())
                {
                    String key = "chemical.diagnostic." + kind.id() + "."
                            + fault.name().toLowerCase(java.util.Locale.ROOT);
                    assertFalse(value(lang, key).isBlank(), language + ":" + key);
                    assertFalse(value(lang, key + ".action").isBlank(), language + ":" + key);
                }
            }
        }
    }

    @Test
    void disclosureKineticsAndDataErrorKeysExistInBothLanguages() throws Exception
    {
        JsonObject zh = lang("zh_cn");
        JsonObject en = lang("en_us");
        for (JsonObject language : List.of(zh, en))
        {
            assertTrue(value(language, "chemical.units.display").contains("%s"));
            assertFalse(value(language, "chemical.units.human").isBlank());
            assertFalse(value(language, "chemical.units.nerd").isBlank());
            assertTrue(value(language, "chemical.reactor.kinetics").contains("%s"));
            assertTrue(value(language, "chemical.data_error.player").contains("%s"));
            assertFalse(value(language, "chemical.data_error.please_report").isBlank());
        }
        assertEquals(String.format(zh.get("chemical.data_error.player").getAsString(),
                        "reactions/broken.json", "missing 'reactions' array"),
                DataErrorNotice.playerText("reactions/broken.json",
                        "missing 'reactions' array"));
        assertEquals(DisplayMode.NERD.labelKey(), "chemical.units.nerd");
    }
}
