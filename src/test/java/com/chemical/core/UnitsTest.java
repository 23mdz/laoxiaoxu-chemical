package com.chemical.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class UnitsTest
{
    @Test
    void temperatureConversionRoundTrips()
    {
        assertEquals(373.15, Units.celsiusToKelvin(100.0), 1e-9);
        assertEquals(-273.15, Units.kelvinToCelsius(0.0), 1e-9);
    }

    @Test
    void volumeAndPressureConversionsMatchCoreUnits()
    {
        assertEquals(1.0, Units.litresToCubicMetres(1000.0), 1e-12);
        assertEquals(1.0e-6, Units.millilitresToCubicMetres(1.0), 1e-15);
        assertEquals(101325.0, Units.kpaToPa(101.325), 1e-9);
        assertEquals(1.0, Units.gramsToKilograms(1000.0), 1e-12);
        assertEquals(1.0, Units.kilojoulesToJoules(0.001), 1e-12);
    }

    @Test
    void nonFiniteAndNonPositiveKelvinAreRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> Units.requireFinite(Double.NaN, "x"));
        assertThrows(IllegalArgumentException.class, () -> Units.requireFinite(Double.POSITIVE_INFINITY, "x"));
        assertThrows(IllegalArgumentException.class, () -> Units.requireKelvin(0.0, "T"));
        assertThrows(IllegalArgumentException.class, () -> Units.requireKelvin(-1.0, "T"));
        assertEquals(300.0, Units.requireKelvin(300.0, "T"), 0.0);
    }
}
