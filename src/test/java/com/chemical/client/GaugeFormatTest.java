package com.chemical.client;

import com.chemical.container.SimpleChemicalContainer;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2.9: pure JUnit coverage of the world gauge text layout
 * ({@link GaugeFormat}). No Minecraft bootstrap: the formatter takes plain
 * values / a container interface, and this test builds the container contents
 * directly so no substance registry or NBT path is touched.
 */
class GaugeFormatTest
{
    @AfterEach
    void restoreDefaultUnits()
    {
        UnitPreferences.reset();
    }

    @Test
    void temperatureLineShowsOneDecimalAndUnit()
    {
        assertEquals("T  85.0 \u00b0C", GaugeFormat.temperatureLine(85.0));
        assertEquals("T  85.2 \u00b0C", GaugeFormat.temperatureLine(85.24));
        assertEquals("T  -12.3 \u00b0C", GaugeFormat.temperatureLine(-12.34));
    }

    @Test
    void nonFiniteTemperatureFallsBackToPlaceholder()
    {
        assertEquals("T  -- \u00b0C", GaugeFormat.temperatureLine(Double.NaN));
        assertEquals("T  -- \u00b0C", GaugeFormat.temperatureLine(Double.POSITIVE_INFINITY));
    }

    @Test
    void pressureLineRoundsToIntegerKpa()
    {
        assertEquals("P  101 kPa", GaugeFormat.pressureLine(101.4));
        assertEquals("P  101 kPa", GaugeFormat.pressureLine(100.6));
        assertEquals("P  0 kPa", GaugeFormat.pressureLine(-3.0));
        assertEquals("P  -- kPa", GaugeFormat.pressureLine(Double.NaN));
    }

    @Test
    void purityIsMassWeightedAcrossContents()
    {
        Map<String, Double> contents = new LinkedHashMap<>();
        contents.put("water", 100.0);
        contents.put("salt", 300.0);
        Map<String, Double> purities = new LinkedHashMap<>();
        purities.put("water", 1.0);
        purities.put("salt", 0.5);
        // (100 * 1.0 + 300 * 0.5) / 400 = 0.625
        assertEquals(0.625, GaugeFormat.averagePurity(contents, purities::get), 1e-12);
        assertEquals("\u7eaf\u5ea6 63%", GaugeFormat.purityLine(0.625));
    }

    @Test
    void purityClampsToPercentRange()
    {
        assertEquals("\u7eaf\u5ea6 100%", GaugeFormat.purityLine(1.4));
        assertEquals("\u7eaf\u5ea6 0%", GaugeFormat.purityLine(-0.2));
        assertEquals("\u7eaf\u5ea6 0%", GaugeFormat.purityLine(0.0));
    }

    @Test
    void emptyContainerShowsDashForPurity()
    {
        SimpleChemicalContainer empty = new SimpleChemicalContainer(1_000);
        assertTrue(Double.isNaN(GaugeFormat.averagePurity(empty)));
        assertEquals("\u7eaf\u5ea6 --", GaugeFormat.purityLine(empty));
        assertEquals("\u7eaf\u5ea6 --", GaugeFormat.purityLine(Double.NaN));
    }

    @Test
    void containerPurityUsesEachSubstancesAssay()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(1_000);
        container.getContents().put("water", 100.0);
        container.getContents().put("salt", 300.0);
        container.setPurity("water", 1.0);
        container.setPurity("salt", 0.5);
        assertEquals(0.625, GaugeFormat.averagePurity(container), 1e-12);
        assertEquals("\u7eaf\u5ea6 63%", GaugeFormat.purityLine(container));
    }

    @Test
    void linesKeepTemperaturePressurePurityOrder()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(1_000);
        container.setTemperature(85.0);
        container.getContents().put("water", 100.0);
        container.getContents().put("salt", 300.0);
        container.setPurity("water", 1.0);
        container.setPurity("salt", 0.5);
        assertEquals(List.of("T  85.0 \u00b0C", "P  150 kPa", "\u7eaf\u5ea6 63%"),
                GaugeFormat.lines(container, 150.0));
    }

    @Test
    void purityLabelCanBeLocalizedByTheHud()
    {
        assertEquals("Purity 63%", GaugeFormat.purityLine(0.625, "Purity"));
        assertEquals("\u7eaf\u5ea6 63%", GaugeFormat.purityLine(0.625, "\u7eaf\u5ea6"));

        SimpleChemicalContainer container = new SimpleChemicalContainer(1_000);
        container.setTemperature(85.0);
        container.getContents().put("water", 100.0);
        container.getContents().put("salt", 300.0);
        container.setPurity("water", 1.0);
        container.setPurity("salt", 0.5);
        assertEquals(List.of("T  85.0 \u00b0C", "P  150 kPa", "Purity 63%"),
                GaugeFormat.lines(container, 150.0, "Purity"));
    }

    @Test
    void everyLanguageDefinesTheHudPurityLabel() throws IOException
    {
        List<String> languages = List.of("en_us", "zh_cn", "zh_tw", "de_de", "es_es",
                "fr_fr", "ja_jp", "ko_kr", "pt_br", "ru_ru");
        for (String language : languages)
        {
            String value = languageValue(language, "chemical.hud.purity");
            assertNotNull(value, language);
            assertFalse(value.isBlank(), language);
        }
        assertEquals("Purity", languageValue("en_us", "chemical.hud.purity"));
        assertEquals("\u7eaf\u5ea6", languageValue("zh_cn", "chemical.hud.purity"));
    }

    private static String languageValue(String language, String key) throws IOException
    {
        String resource = "/assets/chemical/lang/" + language + ".json";
        try (InputStream in = GaugeFormatTest.class.getResourceAsStream(resource))
        {
            assertNotNull(in, resource);
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return JsonParser.parseString(json).getAsJsonObject()
                    .get(key).getAsString();
        }
    }

    @Test
    void emptyContainerStillShowsTemperatureAndPressure()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(1_000);
        container.setTemperature(20.0);
        assertEquals(List.of("T  20.0 \u00b0C", "P  0 kPa", "\u7eaf\u5ea6 --"),
                GaugeFormat.lines(container, 0.0));
    }

    @Test
    void gaugeLinesFollowTheSelectedUnits()
    {
        UnitPreferences.setTemperatureUnit(TemperatureUnit.FAHRENHEIT);
        UnitPreferences.setPressureUnit(PressureUnit.ATM);
        assertEquals("T  32.0 \u00b0F", GaugeFormat.temperatureLine(0.0));
        assertEquals("P  1.000 atm", GaugeFormat.pressureLine(101.325));

        UnitPreferences.setTemperatureUnit(TemperatureUnit.KELVIN);
        UnitPreferences.setPressureUnit(PressureUnit.BAR);
        assertEquals("T  273.15 K", GaugeFormat.temperatureLine(0.0));
        assertEquals("P  1.013 bar", GaugeFormat.pressureLine(101.325));
    }

    @Test
    void thermometerAndGaugeAttachmentsShowTheReadout()
    {
        assertTrue(GaugeFormat.hasTemperatureGauge(List.of("thermometer")));
        assertTrue(GaugeFormat.hasTemperatureGauge(List.of("gauge")));
        assertTrue(GaugeFormat.hasTemperatureGauge(List.of("valve", "thermometer")));
    }

    @Test
    void otherAttachmentsDoNotShowTheReadout()
    {
        assertFalse(GaugeFormat.hasTemperatureGauge(null));
        assertFalse(GaugeFormat.hasTemperatureGauge(List.of()));
        assertFalse(GaugeFormat.hasTemperatureGauge(List.of("hydrometer")));
        assertFalse(GaugeFormat.hasTemperatureGauge(List.of("saccharimeter")));
        assertFalse(GaugeFormat.hasTemperatureGauge(List.of("valve", "drop_funnel")));
        assertFalse(GaugeFormat.hasTemperatureGauge(Arrays.asList("valve", null)));
    }
}
