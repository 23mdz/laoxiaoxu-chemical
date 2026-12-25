package com.chemical.client;

import com.chemical.chemistry.diagnostics.DeviceKind;
import com.chemical.chemistry.diagnostics.DeviceStatus;
import com.chemical.chemistry.diagnostics.FaultKind;
import com.chemical.chemistry.diagnostics.Severity;
import com.chemical.container.SimpleChemicalContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V10.2/17.2: the disclosure layers and the always-visible safety rows of the
 * world gauge.
 *
 * <p>Pure JUnit: the human/nerd formats and the safety-line ordering are plain
 * string logic; the overlay's bottom-left placement is covered by
 * {@link GaugeOverlayTest}.</p>
 */
class GaugeFormatV10Test
{
    @AfterEach
    void restoreDefaults()
    {
        UnitPreferences.reset();
    }

    private static DeviceStatus status(DeviceKind kind, FaultKind fault, Severity severity)
    {
        return DeviceStatus.of(kind, fault, severity);
    }

    @Test
    void humanModeKeepsTheHistoricalFormat()
    {
        assertEquals("T  85.0 \u00b0C", GaugeFormat.temperatureLine(85.0, DisplayMode.HUMAN));
        assertEquals("P  150 kPa", GaugeFormat.pressureLine(150.0, DisplayMode.HUMAN));
    }

    @Test
    void nerdModeShowsTheSameReadingInSiUnits()
    {
        // 85 °C and 150 kPa are the canonical readings; only the rendering changes.
        assertEquals("T  358.15 K", GaugeFormat.temperatureLine(85.0, DisplayMode.NERD));
        assertEquals("P  150.00 kPa", GaugeFormat.pressureLine(150.0, DisplayMode.NERD));
        assertEquals("358.15 K", GaugeFormat.siTemperature(358.15));
        assertEquals("150.00 kPa", GaugeFormat.siPressure(150.0));
    }

    @Test
    void nerdModeIgnoresTheSelectedDisplayUnits()
    {
        UnitPreferences.setTemperatureUnit(TemperatureUnit.FAHRENHEIT);
        UnitPreferences.setPressureUnit(PressureUnit.ATM);
        assertEquals("T  358.15 K", GaugeFormat.temperatureLine(85.0, DisplayMode.NERD));
        assertEquals("P  150.00 kPa", GaugeFormat.pressureLine(150.0, DisplayMode.NERD));
        assertEquals("T  185.0 \u00b0F", GaugeFormat.temperatureLine(85.0, DisplayMode.HUMAN));
    }

    @Test
    void defaultFormatsFollowThePersistedDisplayMode()
    {
        UnitPreferences.setDisplayMode("nerd");
        assertEquals("T  358.15 K", GaugeFormat.temperatureLine(85.0));
        assertEquals("P  150.00 kPa", GaugeFormat.pressureLine(150.0));
        UnitPreferences.setDisplayMode("human");
        assertEquals("T  85.0 \u00b0C", GaugeFormat.temperatureLine(85.0));
        assertEquals("P  150 kPa", GaugeFormat.pressureLine(150.0));
    }

    @Test
    void nonFiniteReadingsStayPlaceholdersInBothModes()
    {
        assertEquals("T  -- \u00b0C", GaugeFormat.temperatureLine(Double.NaN, DisplayMode.HUMAN));
        assertEquals("T  -- K", GaugeFormat.temperatureLine(Double.NaN, DisplayMode.NERD));
        assertEquals("P  -- kPa", GaugeFormat.pressureLine(Double.NaN, DisplayMode.NERD));
        assertEquals("P  0.00 kPa", GaugeFormat.pressureLine(-3.0, DisplayMode.NERD));
    }

    @Test
    void safetyLinesKeepOnlyAlwaysVisibleRowsAndTheirOrder()
    {
        List<DeviceStatus> statuses = List.of(
                status(DeviceKind.REACTOR, FaultKind.OVERPRESSURE, Severity.CRITICAL),
                status(DeviceKind.PUMP, FaultKind.BLOCKED, Severity.WARNING),
                status(DeviceKind.ABSORBER, FaultKind.POISONED, Severity.CRITICAL),
                status(DeviceKind.REACTOR, FaultKind.STARVED, Severity.WARNING));
        assertEquals(List.of("! reactor OVERPRESSURE", "! absorber POISONED"),
                GaugeFormat.safetyLines(statuses));
        assertEquals(List.of("chemical.diagnostic.reactor.overpressure",
                        "chemical.diagnostic.absorber.poisoned"),
                GaugeFormat.safetyLines(statuses, DeviceStatus::messageKey));
    }

    @Test
    void safetyLinesAreDeduplicatedAndNullSafe()
    {
        DeviceStatus overpressure = status(DeviceKind.REACTOR, FaultKind.OVERPRESSURE,
                Severity.CRITICAL);
        assertEquals(List.of("! reactor OVERPRESSURE"),
                GaugeFormat.safetyLines(List.of(overpressure, overpressure)));
        assertTrue(GaugeFormat.safetyLines(null).isEmpty());
        assertTrue(GaugeFormat.safetyLines(List.of()).isEmpty());
        assertTrue(GaugeFormat.safetyLines(List.of(
                status(DeviceKind.REACTOR, FaultKind.BLOCKED, Severity.WARNING))).isEmpty());
    }

    @Test
    void safetyLinesWithActionsShowWhatHappenedThenWhatToDo()
    {
        List<DeviceStatus> statuses = List.of(
                status(DeviceKind.REACTOR, FaultKind.OVERPRESSURE, Severity.CRITICAL),
                status(DeviceKind.PUMP, FaultKind.BLOCKED, Severity.WARNING),
                status(DeviceKind.ABSORBER, FaultKind.POISONED, Severity.CRITICAL),
                status(DeviceKind.REACTOR, FaultKind.STARVED, Severity.WARNING));
        assertEquals(List.of(
                        "chemical.diagnostic.reactor.overpressure",
                        "chemical.diagnostic.reactor.overpressure.action",
                        "chemical.diagnostic.absorber.poisoned",
                        "chemical.diagnostic.absorber.poisoned.action"),
                GaugeFormat.safetyLines(statuses,
                        DeviceStatus::messageKey, DeviceStatus::actionKey));
    }

    @Test
    void safetyLinesWithActionsAreDeduplicatedAndNullSafe()
    {
        DeviceStatus overpressure = status(DeviceKind.REACTOR, FaultKind.OVERPRESSURE,
                Severity.CRITICAL);
        assertEquals(List.of(
                        "chemical.diagnostic.reactor.overpressure",
                        "chemical.diagnostic.reactor.overpressure.action"),
                GaugeFormat.safetyLines(List.of(overpressure, overpressure),
                        DeviceStatus::messageKey, DeviceStatus::actionKey));
        assertTrue(GaugeFormat.safetyLines(null,
                DeviceStatus::messageKey, DeviceStatus::actionKey).isEmpty());
        assertTrue(GaugeFormat.safetyLines(List.of(),
                DeviceStatus::messageKey, DeviceStatus::actionKey).isEmpty());
        assertTrue(GaugeFormat.safetyLines(List.of(overpressure),
                null, DeviceStatus::actionKey).isEmpty());
        assertTrue(GaugeFormat.safetyLines(List.of(
                        status(DeviceKind.REACTOR, FaultKind.BLOCKED, Severity.WARNING)),
                DeviceStatus::messageKey, DeviceStatus::actionKey).isEmpty());
        // A missing action translator still renders the message rows.
        assertEquals(List.of("chemical.diagnostic.reactor.overpressure"),
                GaugeFormat.safetyLines(List.of(overpressure),
                        DeviceStatus::messageKey, null));
    }

    @Test
    void safetyRowsWithActionsAreRenderedBeforeTheThreeReadings()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(1_000);
        container.setTemperature(85.0);
        container.getContents().put("water", 100.0);
        container.setPurity("water", 1.0);
        List<String> lines = new ArrayList<>(GaugeFormat.safetyLines(
                List.of(status(DeviceKind.REACTOR, FaultKind.OVERPRESSURE,
                        Severity.CRITICAL)),
                DeviceStatus::messageKey, DeviceStatus::actionKey));
        lines.addAll(GaugeFormat.lines(container, 150.0));
        assertEquals(List.of(
                "chemical.diagnostic.reactor.overpressure",
                "chemical.diagnostic.reactor.overpressure.action",
                "T  85.0 \u00b0C", "P  150 kPa", "\u7eaf\u5ea6 100%"), lines);
    }

    @Test
    void safetyRowsAreRenderedBeforeTheThreeReadings()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(1_000);
        container.setTemperature(85.0);
        container.getContents().put("water", 100.0);
        container.setPurity("water", 1.0);
        List<String> lines = GaugeFormat.lines(container, 150.0,
                List.of(status(DeviceKind.REACTOR, FaultKind.OVERPRESSURE, Severity.CRITICAL)));
        assertEquals(List.of("! reactor OVERPRESSURE", "T  85.0 \u00b0C", "P  150 kPa",
                "\u7eaf\u5ea6 100%"), lines);
        assertEquals(3, GaugeFormat.lines(container, 150.0, List.of()).size());
    }
}
