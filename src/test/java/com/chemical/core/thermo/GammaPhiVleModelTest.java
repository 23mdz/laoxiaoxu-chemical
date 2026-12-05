package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi.VleResult;
import com.chemical.core.thermo.impl.BinaryVleDataLoader;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import com.chemical.core.thermo.impl.GammaPhiVleModel;
import com.chemical.core.thermo.impl.RaoultVleModel;
import com.chemical.core.thermo.impl.VleConvergenceException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Gamma-phi VLE: phi = 1 is asserted explicitly, exact mode never fakes NRTL. */
class GammaPhiVleModelTest
{
    private static final SpeciesId ETHANOL = new SpeciesId("ethanol");
    private static final SpeciesId WATER = new SpeciesId("water");
    private static final SpeciesId ACETIC = new SpeciesId("acetic_acid");
    private static final SpeciesId BENZENE = new SpeciesId("benzene");
    private static final SpeciesId TOLUENE = new SpeciesId("toluene");
    private static final SpeciesId ETHYL_ACETATE = new SpeciesId("ethyl_acetate");
    private static final double ATM_PA = 101325.0;

    private final GammaPhiVleModel vle = GammaPhiVleModel.bundled();

    @Test
    void assumptionsAreExplicitAndIncludePhiEqualsOne()
    {
        assertTrue(vle.assumptions().contains("phi = 1"), vle.assumptions());
        assertTrue(vle.assumptions().contains("NRTL"), vle.assumptions());
        assertFalse(vle.assumptions().isBlank());
    }

    @Test
    void ethanolWaterBubblePointWithGammaMatchesTheValidationTable()
    {
        VleResult result = vle.bubblePoint(composition(ETHANOL, 0.3, WATER, 0.7), ATM_PA);
        assertEquals(354.8721, result.temperatureK(), 1.0e-3, "bubble temperature");
        assertEquals(0.57432, result.vapourMoleFractions().get(ETHANOL), 1.0e-5);
        assertEquals(0.42568, result.vapourMoleFractions().get(WATER), 1.0e-5);
        assertEquals(1.0, sum(result.vapourMoleFractions()), 1.0e-12);
        assertEquals(1.0, sum(result.liquidMoleFractions()), 1.0e-12);

        // Azeotropic composition: y = x and T ~ 78.2 degC.
        VleResult azeotropic = vle.bubblePoint(composition(ETHANOL, 0.8943, WATER, 0.1057), ATM_PA);
        assertEquals(351.3592, azeotropic.temperatureK(), 1.0e-3);
        assertEquals(0.00143, azeotropic.vapourMoleFractions().get(ETHANOL) - 0.8943, 1.0e-4,
                "near the azeotrope y must stay very close to x");
    }

    @Test
    void ethanolWaterAzeotropeDetectionReproducesTheReportedOne()
    {
        Optional<GammaPhiVleModel.Azeotrope> azeotrope = vle.azeotrope(ETHANOL, WATER, ATM_PA);
        assertTrue(azeotrope.isPresent(), "ethanol-water must have an interior azeotrope at 1 atm");
        GammaPhiVleModel.Azeotrope point = azeotrope.orElseThrow();
        assertEquals(351.32, point.temperatureK(), 0.5, "reported azeotrope temperature");
        assertEquals(0.8943, point.liquidMoleFractions().get(ETHANOL), 0.03, "reported azeotrope composition");
        assertEquals(point.liquidMoleFractions().get(ETHANOL),
                point.vapourMoleFractions().get(ETHANOL), 1.0e-4, "at an azeotrope y = x");
    }

    @Test
    void ethylAcetateEthanolAzeotropeReproducesTheCalibrationAnchor()
    {
        Optional<GammaPhiVleModel.Azeotrope> azeotrope = vle.azeotrope(ETHYL_ACETATE, ETHANOL, ATM_PA);
        assertTrue(azeotrope.isPresent(), "ethyl acetate/ethanol has a minimum-boiling azeotrope at 1 atm");
        GammaPhiVleModel.Azeotrope point = azeotrope.orElseThrow();
        assertEquals(344.95, point.temperatureK(), 0.05, "anchor temperature");
        assertEquals(0.54, point.liquidMoleFractions().get(ETHYL_ACETATE), 2.0e-3, "anchor composition");
    }

    @Test
    void benzeneTolueneIdealBaselineReducesExactlyToRaoultsLaw()
    {
        RaoultVleModel raoult = new RaoultVleModel(ThermoTestFixtures.properties());
        Map<SpeciesId, Double> liquid = composition(BENZENE, 0.5, TOLUENE, 0.5);
        VleResult gammaPhi = vle.bubblePoint(liquid, 40_000.0);
        VleResult ideal = raoult.bubblePoint(liquid, 40_000.0);
        assertEquals(336.5722, gammaPhi.temperatureK(), 1.0e-3);
        assertEquals(ideal.temperatureK(), gammaPhi.temperatureK(), 1.0e-9,
                "the ideal NRTL pair must not change the tier-1 bubble point");
        for (SpeciesId species : liquid.keySet())
            assertEquals(ideal.vapourMoleFractions().get(species),
                    gammaPhi.vapourMoleFractions().get(species), 1.0e-12);
        assertEquals(0.73521, gammaPhi.vapourMoleFractions().get(BENZENE), 1.0e-5);
    }

    @Test
    void benzeneTolueneHasNoInteriorAzeotrope()
    {
        assertTrue(vle.azeotrope(BENZENE, TOLUENE, 40_000.0).isEmpty(),
                "benzene-toluene is zeotropic: benzene stays the more volatile component");
    }

    @Test
    void dewPointIsConsistentWithBubblePointIncludingGamma()
    {
        VleResult bubble = vle.bubblePoint(composition(ETHANOL, 0.3, WATER, 0.7), ATM_PA);
        VleResult dew = vle.dewPoint(bubble.vapourMoleFractions(), ATM_PA);
        assertEquals(bubble.temperatureK(), dew.temperatureK(), 1.0e-3, "bubble/dew round trip temperature");
        assertEquals(0.3, dew.liquidMoleFractions().get(ETHANOL), 1.0e-4, "bubble/dew round trip composition");
        assertEquals(0.57432, dew.vapourMoleFractions().get(ETHANOL), 1.0e-5);
    }

    @Test
    void isothermalFlashClosesTheMaterialBalance()
    {
        Map<SpeciesId, Double> feed = composition(ETHANOL, 0.5, WATER, 0.5);
        GammaPhiVleModel.Flash flash = vle.flashWithFraction(feed, 355.0, ATM_PA);
        assertEquals(0.75057, flash.vaporFraction(), 1.0e-4, "vapour fraction");
        VleResult result = flash.result();
        assertEquals(0.28884, result.liquidMoleFractions().get(ETHANOL), 1.0e-4);
        assertEquals(0.57017, result.vapourMoleFractions().get(ETHANOL), 1.0e-4);

        double beta = flash.vaporFraction();
        for (SpeciesId species : feed.keySet())
        {
            double blended = beta * result.vapourMoleFractions().get(species)
                    + (1.0 - beta) * result.liquidMoleFractions().get(species);
            assertEquals(0.5, blended, 1.0e-8, "material balance for " + species);
        }
        assertEquals(1.0, sum(result.liquidMoleFractions()), 1.0e-12);
        assertEquals(1.0, sum(result.vapourMoleFractions()), 1.0e-12);

        VleResult plain = vle.flash(feed, 355.0, ATM_PA);
        assertEquals(result.vapourMoleFractions(), plain.vapourMoleFractions());
        assertEquals(result.liquidMoleFractions(), plain.liquidMoleFractions());
    }

    @Test
    void singlePhaseFlashIsNamedInsteadOfInventingASplit()
    {
        VleConvergenceException subcooled = assertThrows(VleConvergenceException.class,
                () -> vle.flashWithFraction(composition(ETHANOL, 0.5, WATER, 0.5), 352.0, ATM_PA));
        assertTrue(subcooled.getMessage().contains("single-phase"), subcooled.getMessage());
        assertTrue(subcooled.getMessage().contains("subcooled"), subcooled.getMessage());

        VleConvergenceException superheated = assertThrows(VleConvergenceException.class,
                () -> vle.flashWithFraction(composition(ETHANOL, 0.5, WATER, 0.5), 365.0, ATM_PA));
        assertTrue(superheated.getMessage().contains("superheated"), superheated.getMessage());
    }

    @Test
    void flashOutsideTheDeclaredTemperatureWindowIsRejected()
    {
        MissingThermoDataException error = assertThrows(MissingThermoDataException.class,
                () -> vle.flashWithFraction(composition(ETHANOL, 0.5, WATER, 0.5), 370.0, ATM_PA));
        assertTrue(error.getMessage().contains("outside the declared window"), error.getMessage());
    }

    @Test
    void missingPairRefusesExactModeButExplicitIdealFallbackWarns()
    {
        Map<SpeciesId, Double> liquid = composition(WATER, 0.5, ETHYL_ACETATE, 0.5);
        MissingThermoDataException exact = assertThrows(MissingThermoDataException.class,
                () -> vle.bubblePoint(liquid, 50_000.0));
        assertTrue(exact.getMessage().contains("refuses to assume ideal"), exact.getMessage());

        GammaPhiVleModel.ApproximateVle fallback = vle.bubblePointIdealFallback(liquid, 50_000.0);
        assertTrue(fallback.idealApproximation());
        assertFalse(fallback.warnings().isEmpty(), "an ideal approximation must warn");
        assertTrue(fallback.warnings().get(0).contains("EXPLICIT IDEAL APPROXIMATION"),
                fallback.warnings().get(0));

        RaoultVleModel raoult = new RaoultVleModel(ThermoTestFixtures.properties());
        VleResult expected = raoult.bubblePoint(liquid, 50_000.0);
        assertEquals(expected.temperatureK(), fallback.result().temperatureK(), 1.0e-12);
        assertEquals(340.2891, fallback.result().temperatureK(), 1.0e-3);
        for (SpeciesId species : liquid.keySet())
            assertEquals(expected.vapourMoleFractions().get(species),
                    fallback.result().vapourMoleFractions().get(species), 1.0e-12);

        GammaPhiVleModel.ApproximateVle exactNoWarning = vle.bubblePointIdealFallback(
                composition(ETHANOL, 0.3, WATER, 0.7), ATM_PA);
        assertFalse(exactNoWarning.idealApproximation());
        assertTrue(exactNoWarning.warnings().isEmpty());
    }

    @Test
    void waterAceticAcidExactModeFailsOnTheMissingTierOneData()
    {
        Map<SpeciesId, Double> liquid = composition(WATER, 0.5, ACETIC, 0.5);
        MissingThermoDataException error = assertThrows(MissingThermoDataException.class,
                () -> vle.bubblePoint(liquid, ATM_PA));
        assertTrue(error.getMessage().contains("acetic_acid"), error.getMessage());

        MissingThermoDataException azeotrope = assertThrows(MissingThermoDataException.class,
                () -> vle.azeotrope(WATER, ACETIC, ATM_PA));
        assertTrue(azeotrope.getMessage().contains("acetic_acid"), azeotrope.getMessage());
    }

    @Test
    void unbracketedOperatingPointFailsInsteadOfClamping()
    {
        VleConvergenceException error = assertThrows(VleConvergenceException.class,
                () -> vle.bubblePoint(composition(ETHANOL, 0.5, WATER, 0.5), 200_000.0));
        assertTrue(error.getMessage().contains("not bracketed"), error.getMessage());
        assertTrue(error.getMessage().contains("refusing to extrapolate"), error.getMessage());

        VleConvergenceException unrelated = assertThrows(VleConvergenceException.class,
                () -> vle.azeotrope(ETHANOL, WATER, 2_000_000.0));
        assertTrue(unrelated.getMessage().contains("could not evaluate"), unrelated.getMessage());
    }

    @Test
    void invalidInputsAreRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> vle.bubblePoint(Map.of(), ATM_PA));
        assertThrows(IllegalArgumentException.class,
                () -> vle.bubblePoint(composition(ETHANOL, 1.0), Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> vle.bubblePoint(composition(ETHANOL, 1.0), -1.0));
        assertThrows(IllegalArgumentException.class,
                () -> vle.bubblePoint(composition(ETHANOL, -0.5, WATER, 1.5), ATM_PA));
        assertThrows(IllegalArgumentException.class,
                () -> vle.flashWithFraction(composition(ETHANOL, 1.0), -1.0, ATM_PA));
        assertThrows(IllegalArgumentException.class,
                () -> vle.azeotrope(ETHANOL, ETHANOL, ATM_PA));
    }

    private static Map<SpeciesId, Double> composition(SpeciesId first, double firstFraction,
                                                      SpeciesId second, double secondFraction)
    {
        Map<SpeciesId, Double> map = new LinkedHashMap<>();
        map.put(first, firstFraction);
        map.put(second, secondFraction);
        return map;
    }

    private static Map<SpeciesId, Double> composition(SpeciesId species, double fraction)
    {
        Map<SpeciesId, Double> map = new LinkedHashMap<>();
        map.put(species, fraction);
        return map;
    }

    private static double sum(Map<SpeciesId, Double> composition)
    {
        double total = 0.0;
        for (double value : composition.values()) total += value;
        return total;
    }
}
