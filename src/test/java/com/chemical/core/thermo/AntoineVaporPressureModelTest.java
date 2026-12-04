package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.impl.AntoineVaporPressureModel;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import org.junit.jupiter.api.Test;

import java.util.OptionalDouble;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AntoineVaporPressureModelTest
{
    /** Antoine fits are correlations; the dataset declares a 3% design tolerance near 1 atm. */
    private static final double BOILING_POINT_PRESSURE_TOLERANCE = 0.03;

    private final AntoineVaporPressureModel model =
            new AntoineVaporPressureModel(ThermoTestFixtures.properties());

    @Test
    void saturationPressureAtTheNormalBoilingPointIsWithinOneAtmosphere()
    {
        assertRelative(ThermoTestFixtures.ATM_PA,
                model.saturationPressurePa(ThermoTestFixtures.WATER, 373.15).orElseThrow(),
                BOILING_POINT_PRESSURE_TOLERANCE, "water 373.15 K");
        assertRelative(ThermoTestFixtures.ATM_PA,
                model.saturationPressurePa(ThermoTestFixtures.ETHANOL, 351.5).orElseThrow(),
                BOILING_POINT_PRESSURE_TOLERANCE, "ethanol 351.5 K");
        assertRelative(ThermoTestFixtures.ATM_PA,
                model.saturationPressurePa(ThermoTestFixtures.BENZENE, 353.3).orElseThrow(),
                BOILING_POINT_PRESSURE_TOLERANCE, "benzene 353.3 K");
        assertRelative(ThermoTestFixtures.ATM_PA,
                model.saturationPressurePa(ThermoTestFixtures.TOLUENE, 383.8).orElseThrow(),
                BOILING_POINT_PRESSURE_TOLERANCE, "toluene 383.8 K");
    }

    @Test
    void resultsArePascalsNotBars()
    {
        double waterAt300K = model.saturationPressurePa(ThermoTestFixtures.WATER, 300.0).orElseThrow();
        // Water at 300 K is about 3.5 kPa. A bar-valued implementation would return ~0.035.
        assertTrue(waterAt300K > 2_000.0 && waterAt300K < 6_000.0, "water Psat(300 K) = " + waterAt300K);
    }

    @Test
    void ethylAcetateSaturationIsPlausibleInsideItsFittedRange()
    {
        double at330K = model.saturationPressurePa(ThermoTestFixtures.ETHYL_ACETATE, 330.0).orElseThrow();
        // NIST fit gives about 49.6 kPa; check the qualitative 45-55 kPa window.
        assertTrue(at330K > 45_000.0 && at330K < 55_000.0, "ethyl acetate Psat(330 K) = " + at330K);
    }

    @Test
    void saturationPressureIncreasesMonotonically()
    {
        double previous = 0.0;
        for (double temperatureK = 280.0; temperatureK <= 370.0; temperatureK += 10.0)
        {
            double current = model.saturationPressurePa(ThermoTestFixtures.WATER, temperatureK).orElseThrow();
            assertTrue(current > previous, "water Psat must increase at " + temperatureK);
            previous = current;
        }
    }

    @Test
    void outOfRangeTemperaturesReturnEmptyAndNeverClamp()
    {
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.WATER, 255.89).isEmpty());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.WATER, 255.9).isPresent());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.WATER, 373.15).isPresent());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.WATER, 373.65).isPresent());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.WATER, 373.6500001).isEmpty());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.ETHANOL, 292.76).isEmpty());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.ETHANOL, 292.77).isPresent());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.ETHYL_ACETATE, 350.3).isPresent());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.ETHYL_ACETATE, 350.3001).isEmpty());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.WATER, Double.NaN).isEmpty());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.WATER, 0.0).isEmpty());
        assertTrue(model.saturationPressurePa(ThermoTestFixtures.WATER, -10.0).isEmpty());
    }

    @Test
    void unknownSpeciesReturnsEmpty()
    {
        assertTrue(model.saturationPressurePa(new SpeciesId("unobtainium"), 300.0).isEmpty());
        assertTrue(model.saturationPressurePa(null, 300.0).isEmpty());
    }

    @Test
    void requireSaturationPressureNamesTheFailure()
    {
        MissingThermoDataException range = assertThrows(MissingThermoDataException.class,
                () -> model.requireSaturationPressurePa(ThermoTestFixtures.WATER, 400.0));
        assertTrue(range.getMessage().contains("water"), range.getMessage());
        assertTrue(range.getMessage().contains("outside the declared validity range"), range.getMessage());
        assertTrue(range.getMessage().contains("refusing to extrapolate"), range.getMessage());
        assertEquals(ThermoTestFixtures.WATER, range.species());

        MissingThermoDataException absent = assertThrows(MissingThermoDataException.class,
                () -> model.requireSaturationPressurePa(new SpeciesId("unobtainium"), 300.0));
        assertTrue(absent.getMessage().contains("unobtainium"), absent.getMessage());

        assertThrows(IllegalArgumentException.class,
                () -> model.requireSaturationPressurePa(ThermoTestFixtures.WATER, Double.NaN));
    }

    private static void assertRelative(double expected, double actual, double tolerance, String what)
    {
        ThermoTestFixtures.assertRelative(expected, actual, tolerance, what);
    }
}
