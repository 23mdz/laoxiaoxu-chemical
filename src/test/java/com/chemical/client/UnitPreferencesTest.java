package com.chemical.client;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V3.2: pure JUnit coverage of the client unit preference.
 *
 * <p>No Minecraft bootstrap: the conversions, the display formats, the parser
 * and the options-file round trip are plain Java. Screen integration reads the
 * same functions and is covered by {@code GaugeFormatTest} and
 * {@code StreamTableScreenTest}.</p>
 */
class UnitPreferencesTest
{
    @AfterEach
    void restoreDefaults()
    {
        UnitPreferences.reset();
    }

    @Test
    void defaultsAreCelsiusAndKpa()
    {
        assertEquals(TemperatureUnit.CELSIUS, UnitPreferences.temperatureUnit());
        assertEquals(PressureUnit.KPA, UnitPreferences.pressureUnit());
        assertEquals("\u00b0C", UnitPreferences.temperatureLabel());
        assertEquals("kPa", UnitPreferences.pressureLabel());
        assertEquals("25.0 \u00b0C", UnitPreferences.formatTemperature(298.15));
        assertEquals("101 kPa", UnitPreferences.formatPressure(101.325));
    }

    @Test
    void zeroCelsiusIs273Point15KelvinAnd32Fahrenheit()
    {
        double kelvin = UnitPreferences.kelvinFromCelsius(0.0);
        assertEquals(273.15, kelvin, 1e-9);
        assertEquals(273.15, TemperatureUnit.CELSIUS.toKelvin(0.0), 1e-9);
        assertEquals(0.0, TemperatureUnit.CELSIUS.fromKelvin(273.15), 1e-9);
        assertEquals(273.15, TemperatureUnit.KELVIN.fromKelvin(273.15), 1e-9);
        assertEquals(32.0, TemperatureUnit.FAHRENHEIT.fromKelvin(273.15), 1e-9);
        assertEquals(273.15, TemperatureUnit.FAHRENHEIT.toKelvin(32.0), 1e-9);
        assertEquals(-273.15, TemperatureUnit.CELSIUS.fromKelvin(0.0), 1e-9);
    }

    @Test
    void oneAtmosphereIsKpaBarAndAtm()
    {
        assertEquals(101.325, PressureUnit.ATM.toKpa(1.0), 1e-9);
        assertEquals(1.0, PressureUnit.ATM.fromKpa(101.325), 1e-9);
        assertEquals(1.01325, PressureUnit.BAR.fromKpa(101.325), 1e-9);
        assertEquals(101.325, PressureUnit.BAR.toKpa(1.01325), 1e-9);
        assertEquals(100.0, PressureUnit.BAR.toKpa(1.0), 1e-9);
        assertEquals(1.0, PressureUnit.KPA.fromKpa(1.0), 1e-9);
    }

    @Test
    void formatTemperatureFollowsTheSelectedUnit()
    {
        UnitPreferences.setTemperatureUnit(TemperatureUnit.KELVIN);
        assertEquals("298.15 K", UnitPreferences.formatTemperature(298.15));
        assertEquals("0.00 K", UnitPreferences.formatTemperature(0.0));
        assertEquals("-- K", UnitPreferences.formatTemperature(Double.NaN));

        UnitPreferences.setTemperatureUnit(TemperatureUnit.CELSIUS);
        assertEquals("25.0 \u00b0C", UnitPreferences.formatTemperature(298.15));
        assertEquals("0.0 \u00b0C", UnitPreferences.formatTemperature(273.15));

        UnitPreferences.setTemperatureUnit(TemperatureUnit.FAHRENHEIT);
        assertEquals("77.0 \u00b0F", UnitPreferences.formatTemperature(298.15));
        assertEquals("32.0 \u00b0F", UnitPreferences.formatTemperature(273.15));
        assertEquals("-- \u00b0F", UnitPreferences.formatTemperature(Double.POSITIVE_INFINITY));
    }

    @Test
    void formatTemperatureDeltaScalesWithoutOffset()
    {
        assertEquals("2.0 \u00b0C", UnitPreferences.formatTemperatureDelta(2.0, 1));
        UnitPreferences.setTemperatureUnit(TemperatureUnit.FAHRENHEIT);
        assertEquals("3.6 \u00b0F", UnitPreferences.formatTemperatureDelta(2.0, 1));
        UnitPreferences.setTemperatureUnit(TemperatureUnit.KELVIN);
        assertEquals("2.0 K", UnitPreferences.formatTemperatureDelta(2.0, 1));
        assertEquals("--", UnitPreferences.formatTemperatureDelta(Double.NaN, 1));
    }

    @Test
    void formatPressureFollowsTheSelectedUnit()
    {
        UnitPreferences.setPressureUnit(PressureUnit.KPA);
        assertEquals("101 kPa", UnitPreferences.formatPressure(101.325));
        assertEquals("0 kPa", UnitPreferences.formatPressure(-3.0));
        assertEquals("-- kPa", UnitPreferences.formatPressure(Double.NaN));

        UnitPreferences.setPressureUnit(PressureUnit.BAR);
        assertEquals("1.013 bar", UnitPreferences.formatPressure(101.325));
        assertEquals("-- bar", UnitPreferences.formatPressure(Double.NaN));

        UnitPreferences.setPressureUnit(PressureUnit.ATM);
        assertEquals("1.000 atm", UnitPreferences.formatPressure(101.325));
        assertEquals("0.000 atm", UnitPreferences.formatPressure(-3.0));
    }

    @Test
    void parsesTheValidTemperatureUnits()
    {
        assertEquals(Optional.of(TemperatureUnit.KELVIN), TemperatureUnit.parse("k"));
        assertEquals(Optional.of(TemperatureUnit.CELSIUS), TemperatureUnit.parse(" C "));
        assertEquals(Optional.of(TemperatureUnit.FAHRENHEIT), TemperatureUnit.parse("\u00b0F"));
        assertTrue(UnitPreferences.setTemperature("f"));
        assertEquals(TemperatureUnit.FAHRENHEIT, UnitPreferences.temperatureUnit());
        assertTrue(UnitPreferences.setTemperature("celsius"));
        assertEquals(TemperatureUnit.CELSIUS, UnitPreferences.temperatureUnit());
    }

    @Test
    void parsesTheValidPressureUnits()
    {
        assertEquals(Optional.of(PressureUnit.KPA), PressureUnit.parse("kPa"));
        assertEquals(Optional.of(PressureUnit.BAR), PressureUnit.parse(" bar "));
        assertEquals(Optional.of(PressureUnit.ATM), PressureUnit.parse("atm"));
        assertTrue(UnitPreferences.setPressure("atm"));
        assertEquals(PressureUnit.ATM, UnitPreferences.pressureUnit());
        assertTrue(UnitPreferences.setPressure("bar"));
        assertEquals(PressureUnit.BAR, UnitPreferences.pressureUnit());
    }

    @Test
    void rejectsInvalidTemperatureUnitsAndKeepsTheCurrentOne()
    {
        assertTrue(UnitPreferences.setTemperature("k"));
        String[] invalid = {"", "   ", "x", "kelvins", "25", "-", null};
        for (String value : invalid)
        {
            assertTrue(TemperatureUnit.parse(value).isEmpty(), "must reject [" + value + "]");
            assertFalse(UnitPreferences.setTemperature(value), "must reject [" + value + "]");
            assertEquals(TemperatureUnit.KELVIN, UnitPreferences.temperatureUnit(),
                    "rejected value must not change the unit");
        }
        assertFalse(UnitPreferences.setTemperatureUnit(null));
    }

    @Test
    void rejectsInvalidPressureUnitsAndKeepsTheCurrentOne()
    {
        assertTrue(UnitPreferences.setPressure("bar"));
        String[] invalid = {"", "   ", "x", "kpas", "1", null};
        for (String value : invalid)
        {
            assertTrue(PressureUnit.parse(value).isEmpty(), "must reject [" + value + "]");
            assertFalse(UnitPreferences.setPressure(value), "must reject [" + value + "]");
            assertEquals(PressureUnit.BAR, UnitPreferences.pressureUnit(),
                    "rejected value must not change the unit");
        }
        assertFalse(UnitPreferences.setPressureUnit(null));
    }

    @Test
    void savesAndLoadsTheOptionsFile(@TempDir Path directory) throws Exception
    {
        UnitPreferences.setTemperature("f");
        UnitPreferences.setPressure("atm");
        UnitPreferences.setDisplayMode("nerd");
        Path file = directory.resolve("config").resolve(UnitPreferences.FILE_NAME);
        assertTrue(UnitPreferences.save(file));
        String text = Files.readString(file, StandardCharsets.UTF_8);
        assertTrue(text.contains("temperature=f"), text);
        assertTrue(text.contains("pressure=atm"), text);
        assertTrue(text.contains("display=nerd"), text);

        UnitPreferences.reset();
        assertEquals(3, UnitPreferences.load(file));
        assertEquals(TemperatureUnit.FAHRENHEIT, UnitPreferences.temperatureUnit());
        assertEquals(PressureUnit.ATM, UnitPreferences.pressureUnit());
        assertEquals(DisplayMode.NERD, UnitPreferences.displayMode());
    }

    @Test
    void displayModeDefaultsToHumanAndParsesHumanNerd()
    {
        assertEquals(DisplayMode.HUMAN, UnitPreferences.displayMode());
        assertEquals(DisplayMode.HUMAN, DisplayMode.fromId(null));
        assertEquals(DisplayMode.HUMAN, DisplayMode.fromId("warp"));
        assertEquals(Optional.of(DisplayMode.NERD), DisplayMode.parse(" NERD "));
        assertEquals(Optional.of(DisplayMode.HUMAN), DisplayMode.parse("Human"));
        assertTrue(UnitPreferences.setDisplayMode("nerd"));
        assertEquals(DisplayMode.NERD, UnitPreferences.displayMode());
        assertEquals("chemical.units.nerd", DisplayMode.NERD.labelKey());
        assertTrue(UnitPreferences.setDisplayMode("human"));
        assertEquals(DisplayMode.HUMAN, UnitPreferences.displayMode());
    }

    @Test
    void rejectsInvalidDisplayModeAndKeepsTheCurrentOne()
    {
        assertTrue(UnitPreferences.setDisplayMode("nerd"));
        String[] invalid = {"", "   ", "x", "si", null};
        for (String value : invalid)
        {
            assertTrue(DisplayMode.parse(value).isEmpty(), "must reject [" + value + "]");
            assertFalse(UnitPreferences.setDisplayMode(value), "must reject [" + value + "]");
            assertEquals(DisplayMode.NERD, UnitPreferences.displayMode(),
                    "rejected value must not change the display mode");
        }
        assertFalse(UnitPreferences.setDisplayMode((DisplayMode) null));
    }

    @Test
    void malformedDisplayValueFallsBackToHuman(@TempDir Path directory) throws Exception
    {
        Path file = directory.resolve("malformed.properties");
        Files.writeString(file, "display=warp\n", StandardCharsets.UTF_8);
        assertEquals(0, UnitPreferences.load(file));
        assertEquals(DisplayMode.HUMAN, UnitPreferences.displayMode());
    }

    @Test
    void missingOrMalformedOptionsFileFallsBackToDefaults(@TempDir Path directory) throws Exception
    {
        assertEquals(0, UnitPreferences.load(null));
        assertEquals(0, UnitPreferences.load(directory.resolve("absent.properties")));
        assertFalse(UnitPreferences.save(null));

        Path file = directory.resolve(UnitPreferences.FILE_NAME);
        Files.writeString(file, "# comment\n"
                + "temperature=x\n"
                + "pressure=\n"
                + "unknown=bar\n"
                + "not-a-pair\n", StandardCharsets.UTF_8);
        assertEquals(0, UnitPreferences.load(file));
        assertEquals(TemperatureUnit.CELSIUS, UnitPreferences.temperatureUnit());
        assertEquals(PressureUnit.KPA, UnitPreferences.pressureUnit());
    }
}
