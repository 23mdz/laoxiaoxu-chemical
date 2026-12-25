package com.chemical.client;

import com.chemical.core.unitop.distillation.DistillationDiagnostics;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import com.chemical.core.unitop.pfr.PfrDiagnostics;
import com.chemical.core.unitop.separation.SeparationDiagnostics;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * UX-017 process diagnostics: the code -> category mapping, the unknown-code
 * fallback and the basic (reason + next step) / advanced (raw line) tiers.
 * The text is pure client logic, so it runs in {@code gradlew test} without a
 * game instance; the language files are checked for every new key.
 */
class ProcessDiagnosticTextTest
{
    private static final List<String> CATEGORIES = List.of(
            "no_feed", "pump_limit", "outlet_full", "holdup", "connection",
            "invalid_setting", "model_data", "separator_setup", "load", "local");
    private static final List<String> LANGUAGES = List.of(
            "en_us", "zh_cn", "zh_tw", "de_de", "es_es",
            "fr_fr", "ja_jp", "ko_kr", "pt_br", "ru_ru");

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

    private static String reasonKey(String line)
    {
        return ProcessDiagnosticText.reasonKey(line);
    }

    private static String nextKey(String line)
    {
        return ProcessDiagnosticText.nextKey(line);
    }

    private static void assertKey(Component component, String expectedKey)
    {
        TranslatableContents contents = assertInstanceOf(TranslatableContents.class,
                component.getContents());
        assertEquals(expectedKey, contents.getKey());
    }

    @Test
    void knownLocalCodesMapToTheirCategoryKeys()
    {
        assertEquals("no_feed", ProcessDiagnosticText.categoryOf("NO_FLOW: feed is off"));
        assertEquals("pump_limit", ProcessDiagnosticText.categoryOf("INSUFFICIENT_HEAD: pump too weak"));
        assertEquals("pump_limit", ProcessDiagnosticText.categoryOf("FLOW_THROTTLED: 200.0 -> 120.0 mL/s"));
        assertEquals("outlet_full", ProcessDiagnosticText.categoryOf("OUTLET_CAPACITY_FULL: tank full"));
        assertEquals("holdup", ProcessDiagnosticText.categoryOf("PFR_NO_HOLDUP: pre-charge the reactor"));
        assertEquals("connection", ProcessDiagnosticText.categoryOf("MISSING_OUTPUT_STREAM: no outlet"));
        assertEquals("invalid_setting", ProcessDiagnosticText.categoryOf("DIST_UNSUPPORTED_MODE: partial condenser"));
        assertEquals("model_data", ProcessDiagnosticText.categoryOf("FLASH_SINGLE_PHASE: feed is liquid only"));
        assertEquals("separator_setup", ProcessDiagnosticText.categoryOf("SEP_EXTRACTOR_NO_SOLUTE: set the solute"));

        assertEquals("chemical.process.diagnostic.no_feed.reason", reasonKey("NO_FLOW: feed is off"));
        assertEquals("chemical.process.diagnostic.no_feed.next", nextKey("NO_FLOW: feed is off"));
        assertEquals("chemical.process.diagnostic.outlet_full.reason",
                reasonKey("OUTLET_CAPACITY_FULL: tank full"));
        assertEquals("chemical.process.diagnostic.load.next",
                nextKey("nbt_clamped:setting:target_temperature_c"));
    }

    @Test
    void nbtLoadDiagnosticsMapToLoadKeys()
    {
        assertEquals("load", ProcessDiagnosticText.categoryOf("nbt_invalid:setting:target_temperature_c"));
        assertEquals("load", ProcessDiagnosticText.categoryOf("nbt_clamped:setting:pressure_pa"));
        assertEquals("nbt_invalid", ProcessDiagnosticText.codeOf("nbt_invalid:setting:target_temperature_c"));
        assertEquals("nbt_clamped", ProcessDiagnosticText.codeOf("nbt_clamped:setting:pressure_pa"));
        assertEquals("chemical.process.diagnostic.load.reason",
                reasonKey("nbt_invalid:setting:target_temperature_c"));
    }

    @Test
    void warningsWithAKnownCodeUseThatCode()
    {
        assertEquals("model_data", ProcessDiagnosticText.categoryOf(
                "warning: DIST_ENTHALPY_UNAVAILABLE Qc/Qr are not available for this feed"));
        assertEquals("DIST_ENTHALPY_UNAVAILABLE", ProcessDiagnosticText.codeOf(
                "warning: DIST_ENTHALPY_UNAVAILABLE Qc/Qr are not available for this feed"));
        // a free-text warning has no code: it falls back safely and still names "warning"
        assertEquals("local", ProcessDiagnosticText.categoryOf(
                "warning: feed pressure differs from the column pressure"));
        assertEquals("warning", ProcessDiagnosticText.codeOf(
                "warning: feed pressure differs from the column pressure"));
    }

    @Test
    void unknownCodesFallBackToLocalDiagnosticWithTheOriginalCode()
    {
        String line = "FUTURE_UNMAPPED_CODE: something happened";
        assertEquals("local", ProcessDiagnosticText.categoryOf(line));
        assertEquals("chemical.process.diagnostic.local.reason", reasonKey(line));
        assertEquals("chemical.process.diagnostic.local.next", nextKey(line));

        Component reason = ProcessDiagnosticText.reason(line);
        TranslatableContents contents = assertInstanceOf(TranslatableContents.class,
                reason.getContents());
        assertEquals("chemical.process.diagnostic.local.reason", contents.getKey());
        assertNotNull(contents.getArgs());
        assertEquals(1, contents.getArgs().length);
        assertEquals("FUTURE_UNMAPPED_CODE", contents.getArgs()[0]);

        Component next = ProcessDiagnosticText.next(line);
        assertKey(next, "chemical.process.diagnostic.local.next");
        // advanced keeps the complete original line
        List<Component> advanced = ProcessDiagnosticText.advancedLines(List.of(line), 2);
        assertEquals(1, advanced.size());
        assertEquals(line, advanced.get(0).getString());
    }

    @Test
    void malformedAndBlankInputIsSafe()
    {
        assertEquals("", ProcessDiagnosticText.codeOf(null));
        assertEquals("", ProcessDiagnosticText.codeOf("   "));
        assertEquals("local", ProcessDiagnosticText.categoryOf(null));
        assertEquals("local", ProcessDiagnosticText.categoryOf("   "));
        assertKey(ProcessDiagnosticText.reason(null), "chemical.process.diagnostic.local.reason");
        assertKey(ProcessDiagnosticText.next(null), "chemical.process.diagnostic.local.next");
        assertEquals(List.of(), ProcessDiagnosticText.basicLines(null, 2));
        assertEquals(List.of(), ProcessDiagnosticText.basicLines(List.of("  ", ""), 2));
        assertEquals(List.of(), ProcessDiagnosticText.advancedLines(null, 2));
        assertEquals(List.of(), ProcessDiagnosticText.advancedLines(List.of("  ", ""), 2));
    }

    @Test
    void basicTierReturnsReasonAndNextPairsUpToTheCap()
    {
        List<String> diagnostics = List.of(
                "NO_FLOW: feed pump is off",
                "nbt_clamped:setting:target_temperature_c",
                "FLOW_THROTTLED: 200.0 -> 120.0 mL/s");
        List<Component> lines = ProcessDiagnosticText.basicLines(diagnostics, 2);
        assertEquals(4, lines.size());
        assertKey(lines.get(0), "chemical.process.diagnostic.no_feed.reason");
        assertKey(lines.get(1), "chemical.process.diagnostic.no_feed.next");
        assertKey(lines.get(2), "chemical.process.diagnostic.load.reason");
        assertKey(lines.get(3), "chemical.process.diagnostic.load.next");
        // a trailing entry beyond the cap is not rendered
        assertFalse(lines.stream().anyMatch(line -> line.getString().contains("FLOW_THROTTLED")));
    }

    @Test
    void basicTierSkipsBlankEntriesAndHonoursTheEntryCap()
    {
        List<String> diagnostics = List.of("", "NO_FLOW: feed pump is off", "   ",
                "PFR_NO_HOLDUP: pre-charge");
        List<Component> lines = ProcessDiagnosticText.basicLines(diagnostics, 1);
        assertEquals(2, lines.size());
        assertKey(lines.get(0), "chemical.process.diagnostic.no_feed.reason");
        assertKey(lines.get(1), "chemical.process.diagnostic.no_feed.next");
        assertEquals(List.of(), ProcessDiagnosticText.basicLines(diagnostics, 0));
    }

    @Test
    void advancedTierReturnsCompleteRawLinesUpToTheCap()
    {
        List<String> diagnostics = List.of(
                "NO_FLOW: feed pump is off",
                "warning: DIST_ENTHALPY_UNAVAILABLE Qc/Qr are not available for this feed",
                "nbt_invalid:setting:pressure_pa");
        List<Component> lines = ProcessDiagnosticText.advancedLines(diagnostics, 2);
        assertEquals(2, lines.size());
        assertEquals(diagnostics.get(0), lines.get(0).getString());
        assertEquals(diagnostics.get(1), lines.get(1).getString());
        assertFalse(lines.stream().anyMatch(line -> line.getString().contains("nbt_invalid")));
    }

    @Test
    void everyPublishedUnitOperationCodeHasALocalCategory() throws Exception
    {
        List<String> codes = new ArrayList<>();
        for (Class<?> owner : List.of(UnitOpDiagnostics.class, PfrDiagnostics.class,
                SeparationDiagnostics.class, DistillationDiagnostics.class))
        {
            for (Field field : owner.getDeclaredFields())
            {
                if (!Modifier.isStatic(field.getModifiers()) || field.getType() != String.class) continue;
                Object value = field.get(null);
                if (value instanceof String code && !code.isEmpty()) codes.add(code);
            }
        }
        // codes emitted outside the diagnostics constant classes
        codes.addAll(List.of(
                "INSUFFICIENT_HEAD", "FLOW_THROTTLED", "OUTLET_CAPACITY_FULL",
                "NO_CONTAINER", "BAD_DT", "MISSING_INPUT_STREAM", "MISSING_OUTPUT_STREAM",
                "CAPACITY_EXCEEDED", "COMMIT_OVERFLOW",
                "SEP_EXTRACTOR_NO_OUTLET", "SEP_EXTRACTOR_NO_SOLUTE",
                "SEP_EXTRACTOR_SOLUTE_ABSENT", "SEP_EXTRACTOR_NO_SOLUTE_DATA",
                "nbt_invalid", "nbt_clamped", "nbt_too_long"));
        assertTrue(codes.size() > 70, "diagnostic code inventory unexpectedly small: " + codes.size());
        for (String code : codes)
        {
            String line = code + ": detail";
            assertFalse(ProcessDiagnosticText.LOCAL.equals(ProcessDiagnosticText.categoryOf(line)),
                    "no reason/next category for " + code);
            assertTrue(reasonKey(line).startsWith(ProcessDiagnosticText.KEY_PREFIX), code);
            assertTrue(nextKey(line).startsWith(ProcessDiagnosticText.KEY_PREFIX), code);
        }
    }

    @Test
    void everyDiagnosticKeyExistsInEveryLanguage()
    {
        for (String language : LANGUAGES)
        {
            JsonObject lang;
            try
            {
                lang = lang(language);
            }
            catch (Exception exception)
            {
                throw new AssertionError("cannot read " + language + ".json", exception);
            }
            for (String category : CATEGORIES)
            {
                for (String suffix : List.of("reason", "next"))
                {
                    String key = ProcessDiagnosticText.KEY_PREFIX + category + "." + suffix;
                    assertTrue(lang.has(key), language + " is missing " + key);
                    String value = lang.get(key).getAsString();
                    assertFalse(value.isBlank(), language + " has a blank " + key);
                }
            }
            String fallback = lang.get("chemical.process.diagnostic.local.reason").getAsString();
            assertEquals(1, fallback.split("%s", -1).length - 1,
                    language + " local.reason must keep exactly one %s placeholder");
        }
    }
}
