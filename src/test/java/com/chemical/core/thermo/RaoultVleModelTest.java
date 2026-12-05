package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi.VleResult;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import com.chemical.core.thermo.impl.RaoultVleModel;
import com.chemical.core.thermo.impl.SinglePhaseFlashException;
import com.chemical.core.thermo.impl.VleConvergenceException;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RaoultVleModelTest
{
    private final RaoultVleModel vle = ThermoTestFixtures.vleModel();

    @Test
    void pureComponentsBubbleAtTheirNormalBoilingPoints()
    {
        // Values are Stull/Ambrose/Williamham/Polak Antoine fits at 101325 Pa;
        // water is 0.45 K above 373.15 because the fit is 1.55% low near Tb.
        assertPureBubble(ThermoTestFixtures.WATER, 373.6009857);
        assertPureBubble(ThermoTestFixtures.ETHANOL, 351.4529478);
        assertPureBubble(ThermoTestFixtures.ETHYL_ACETATE, 350.2131217);
        assertPureBubble(ThermoTestFixtures.BENZENE, 353.2529123);
        assertPureBubble(ThermoTestFixtures.TOLUENE, 383.7730938);
    }

    @Test
    void pureWaterBubbleAtReducedPressureMatchesTheAntoineCurve()
    {
        VleResult result = vle.bubblePoint(ThermoTestFixtures.composition(ThermoTestFixtures.WATER, 1.0), 80_000.0);
        assertEquals(366.9318894, result.temperatureK(), 1.0e-3);
        assertEquals(80_000.0, result.pressurePa(), 0.0);
        assertEquals(1.0, result.liquidMoleFractions().get(ThermoTestFixtures.WATER), 0.0);
        assertEquals(1.0, result.vapourMoleFractions().get(ThermoTestFixtures.WATER), 1.0e-12);
        assertEquals(80_000.0,
                ThermoTestFixtures.properties().require(ThermoTestFixtures.WATER).antoine()
                        .saturationPressurePa(result.temperatureK()),
                1.0e-6);
    }

    @Test
    void ethanolWaterBubblePointAtOneAtmosphereIsQualitativelyCorrect()
    {
        double[] liquidEthanol = {0.3, 0.5, 0.7};
        double[] expectedTemperatureK = {364.5580669, 359.9982976, 356.1870911};
        double[] expectedVapourEthanol = {0.4931961, 0.6946983, 0.8417781};
        double previousTemperature = Double.POSITIVE_INFINITY;
        for (int i = 0; i < liquidEthanol.length; i++)
        {
            double xEthanol = liquidEthanol[i];
            VleResult result = vle.bubblePoint(ThermoTestFixtures.composition(
                    ThermoTestFixtures.ETHANOL, xEthanol, ThermoTestFixtures.WATER, 1.0 - xEthanol),
                    ThermoTestFixtures.ATM_PA);

            assertTrue(result.temperatureK() > ThermoTestFixtures.ETHANOL_BOILING_POINT_K
                    && result.temperatureK() < ThermoTestFixtures.WATER_BOILING_POINT_K,
                    "bubble point must lie between the pure boiling points: " + result.temperatureK());
            assertEquals(expectedTemperatureK[i], result.temperatureK(), 1.0e-3);
            assertEquals(xEthanol, result.liquidMoleFractions().get(ThermoTestFixtures.ETHANOL), 1.0e-12);

            double yEthanol = result.vapourMoleFractions().get(ThermoTestFixtures.ETHANOL);
            assertTrue(yEthanol > xEthanol, "ethanol must be enriched in the vapour at " + xEthanol);
            assertEquals(expectedVapourEthanol[i], yEthanol, 1.0e-6);
            assertEquals(1.0, sum(result.vapourMoleFractions()), 1.0e-12);
            assertEquals(1.0, sum(result.liquidMoleFractions()), 1.0e-12);

            // Reconstruct the bubble-point pressure from the returned composition and temperature.
            double reconstructed = 0.0;
            for (Map.Entry<SpeciesId, Double> entry : result.liquidMoleFractions().entrySet())
                reconstructed += entry.getValue() * ThermoTestFixtures.properties().require(entry.getKey())
                        .antoine().saturationPressurePa(result.temperatureK());
            assertEquals(ThermoTestFixtures.ATM_PA, reconstructed, 1.0e-6);

            assertTrue(result.temperatureK() < previousTemperature, "bubble temperature must fall with more ethanol");
            previousTemperature = result.temperatureK();
        }
    }

    @Test
    void bubbleAndDewAreConsistentRoundTrips()
    {
        VleResult bubble = vle.bubblePoint(ThermoTestFixtures.composition(
                ThermoTestFixtures.ETHANOL, 0.3, ThermoTestFixtures.WATER, 0.7), ThermoTestFixtures.ATM_PA);
        VleResult dew = vle.dewPoint(bubble.vapourMoleFractions(), ThermoTestFixtures.ATM_PA);
        assertEquals(bubble.temperatureK(), dew.temperatureK(), 1.0e-6);
        assertEquals(0.3, dew.liquidMoleFractions().get(ThermoTestFixtures.ETHANOL), 1.0e-6);
        assertEquals(0.7, dew.liquidMoleFractions().get(ThermoTestFixtures.WATER), 1.0e-6);

        VleResult binaryDew = vle.dewPoint(ThermoTestFixtures.composition(
                ThermoTestFixtures.ETHANOL, 0.5, ThermoTestFixtures.WATER, 0.5), ThermoTestFixtures.ATM_PA);
        assertEquals(364.4143158, binaryDew.temperatureK(), 1.0e-3);
        assertEquals(0.3057337, binaryDew.liquidMoleFractions().get(ThermoTestFixtures.ETHANOL), 1.0e-6);
    }

    @Test
    void twoPhaseFlashSatisfiesTheMaterialBalance()
    {
        RaoultVleModel.Flash flash = vle.flashWithFraction(ThermoTestFixtures.composition(
                ThermoTestFixtures.ETHANOL, 0.5, ThermoTestFixtures.WATER, 0.5), 362.0, ThermoTestFixtures.ATM_PA);
        assertEquals(0.4574371096, flash.vaporFraction(), 1.0e-6);
        VleResult result = flash.result();
        assertEquals(362.0, result.temperatureK(), 0.0);
        assertEquals(0.4074130738, result.liquidMoleFractions().get(ThermoTestFixtures.ETHANOL), 1.0e-6);
        assertEquals(0.6098166922, result.vapourMoleFractions().get(ThermoTestFixtures.ETHANOL), 1.0e-6);

        double beta = flash.vaporFraction();
        for (SpeciesId species : result.liquidMoleFractions().keySet())
        {
            double blended = beta * result.vapourMoleFractions().get(species)
                    + (1.0 - beta) * result.liquidMoleFractions().get(species);
            assertEquals(0.5, blended, 1.0e-9, "material balance for " + species);
        }
        assertEquals(1.0, sum(result.vapourMoleFractions()), 1.0e-12);
        assertEquals(1.0, sum(result.liquidMoleFractions()), 1.0e-12);

        VleResult plain = vle.flash(ThermoTestFixtures.composition(
                ThermoTestFixtures.ETHANOL, 0.5, ThermoTestFixtures.WATER, 0.5), 362.0, ThermoTestFixtures.ATM_PA);
        assertEquals(result.vapourMoleFractions(), plain.vapourMoleFractions());
        assertEquals(result.liquidMoleFractions(), plain.liquidMoleFractions());
    }

    @Test
    void singlePhaseFlashIsReportedInsteadOfInventingASplit()
    {
        SinglePhaseFlashException subcooled = assertThrows(SinglePhaseFlashException.class,
                () -> vle.flashWithFraction(ThermoTestFixtures.composition(
                        ThermoTestFixtures.ETHANOL, 0.5, ThermoTestFixtures.WATER, 0.5), 340.0,
                        ThermoTestFixtures.ATM_PA));
        assertEquals(SinglePhaseFlashException.State.SUBCOOLED_LIQUID, subcooled.state());
        assertTrue(subcooled.getMessage().contains("subcooled"), subcooled.getMessage());

        SinglePhaseFlashException superheated = assertThrows(SinglePhaseFlashException.class,
                () -> vle.flashWithFraction(ThermoTestFixtures.composition(
                        ThermoTestFixtures.ETHANOL, 0.5, ThermoTestFixtures.WATER, 0.5), 366.0,
                        ThermoTestFixtures.ATM_PA));
        assertEquals(SinglePhaseFlashException.State.SUPERHEATED_VAPOUR, superheated.state());
        assertTrue(superheated.getMessage().contains("superheated"), superheated.getMessage());
    }

    @Test
    void flashOutsideTheDeclaredDataRangeFailsWithoutExtrapolation()
    {
        MissingThermoDataException error = assertThrows(MissingThermoDataException.class,
                () -> vle.flashWithFraction(ThermoTestFixtures.composition(
                        ThermoTestFixtures.ETHANOL, 0.5, ThermoTestFixtures.WATER, 0.5), 375.0,
                        ThermoTestFixtures.ATM_PA));
        assertTrue(error.getMessage().contains("outside the declared validity range"), error.getMessage());
        assertTrue(error.getMessage().contains("ethanol"), error.getMessage());
        assertTrue(error.getMessage().contains("refusing to extrapolate"), error.getMessage());
    }

    @Test
    void missingSpeciesDataFailsExplicitly()
    {
        Map<SpeciesId, Double> unknown = new LinkedHashMap<>();
        unknown.put(new SpeciesId("unobtainium"), 1.0);
        MissingThermoDataException bubble = assertThrows(MissingThermoDataException.class,
                () -> vle.bubblePoint(unknown, ThermoTestFixtures.ATM_PA));
        assertTrue(bubble.getMessage().contains("unobtainium"), bubble.getMessage());

        MissingThermoDataException flash = assertThrows(MissingThermoDataException.class,
                () -> vle.flashWithFraction(unknown, 300.0, ThermoTestFixtures.ATM_PA));
        assertTrue(flash.getMessage().contains("unobtainium"), flash.getMessage());
    }

    @Test
    void compositionIsNormalisedByTheModel()
    {
        Map<SpeciesId, Double> raw = new LinkedHashMap<>();
        raw.put(ThermoTestFixtures.WATER, 3.0);
        raw.put(ThermoTestFixtures.ETHANOL, 1.0);
        VleResult result = vle.bubblePoint(raw, ThermoTestFixtures.ATM_PA);
        assertEquals(0.75, result.liquidMoleFractions().get(ThermoTestFixtures.WATER), 1.0e-12);
        assertEquals(0.25, result.liquidMoleFractions().get(ThermoTestFixtures.ETHANOL), 1.0e-12);

        VleResult normalised = vle.bubblePoint(ThermoTestFixtures.composition(
                ThermoTestFixtures.WATER, 0.75, ThermoTestFixtures.ETHANOL, 0.25), ThermoTestFixtures.ATM_PA);
        assertEquals(normalised.temperatureK(), result.temperatureK(), 1.0e-9);
    }

    @Test
    void invalidCompositionAndStatesAreRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> vle.bubblePoint(Map.of(), ThermoTestFixtures.ATM_PA));
        assertThrows(IllegalArgumentException.class, () -> vle.bubblePoint(null, ThermoTestFixtures.ATM_PA));
        assertThrows(IllegalArgumentException.class, () -> vle.bubblePoint(
                ThermoTestFixtures.composition(ThermoTestFixtures.WATER, -0.5, ThermoTestFixtures.ETHANOL, 1.5),
                ThermoTestFixtures.ATM_PA));
        assertThrows(IllegalArgumentException.class, () -> vle.bubblePoint(
                ThermoTestFixtures.composition(ThermoTestFixtures.WATER, 0.0, ThermoTestFixtures.ETHANOL, 0.0),
                ThermoTestFixtures.ATM_PA));
        assertThrows(IllegalArgumentException.class, () -> vle.bubblePoint(
                ThermoTestFixtures.composition(ThermoTestFixtures.WATER, 1.0), Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> vle.bubblePoint(
                ThermoTestFixtures.composition(ThermoTestFixtures.WATER, 1.0), -101325.0));

        Map<SpeciesId, Double> nullFraction = new HashMap<>();
        nullFraction.put(ThermoTestFixtures.WATER, null);
        assertThrows(IllegalArgumentException.class, () -> vle.bubblePoint(nullFraction, ThermoTestFixtures.ATM_PA));

        Map<SpeciesId, Double> nullSpecies = new HashMap<>();
        nullSpecies.put(null, 1.0);
        assertThrows(IllegalArgumentException.class, () -> vle.bubblePoint(nullSpecies, ThermoTestFixtures.ATM_PA));
    }

    @Test
    void unbracketedOperatingPointFailsInsteadOfClamping()
    {
        VleConvergenceException tooHigh = assertThrows(VleConvergenceException.class,
                () -> vle.bubblePoint(ThermoTestFixtures.composition(ThermoTestFixtures.ETHANOL, 1.0), 300_000.0));
        assertTrue(tooHigh.getMessage().contains("not bracketed"), tooHigh.getMessage());
        assertTrue(tooHigh.getMessage().contains("refusing to extrapolate"), tooHigh.getMessage());

        VleConvergenceException tooLow = assertThrows(VleConvergenceException.class,
                () -> vle.dewPoint(ThermoTestFixtures.composition(ThermoTestFixtures.TOLUENE, 1.0), 1_000.0));
        assertTrue(tooLow.getMessage().contains("not bracketed"), tooLow.getMessage());
    }

    private void assertPureBubble(SpeciesId species, double expectedTemperatureK)
    {
        VleResult bubble = vle.bubblePoint(ThermoTestFixtures.composition(species, 1.0), ThermoTestFixtures.ATM_PA);
        assertEquals(expectedTemperatureK, bubble.temperatureK(), 1.0e-3, species + " bubble point");
        assertEquals(ThermoTestFixtures.ATM_PA, bubble.pressurePa(), 0.0);
        assertEquals(1.0, bubble.liquidMoleFractions().get(species), 0.0);
        assertEquals(1.0, bubble.vapourMoleFractions().get(species), 1.0e-12);

        VleResult dew = vle.dewPoint(ThermoTestFixtures.composition(species, 1.0), ThermoTestFixtures.ATM_PA);
        assertEquals(bubble.temperatureK(), dew.temperatureK(), 1.0e-6, species + " dew point");
        assertEquals(1.0, dew.liquidMoleFractions().get(species), 1.0e-12);

        assertEquals(ThermoTestFixtures.ATM_PA,
                ThermoTestFixtures.properties().require(species).antoine().saturationPressurePa(bubble.temperatureK()),
                1.0e-6);
    }

    private static double sum(Map<SpeciesId, Double> composition)
    {
        double total = 0.0;
        for (double value : composition.values()) total += value;
        return total;
    }
}
