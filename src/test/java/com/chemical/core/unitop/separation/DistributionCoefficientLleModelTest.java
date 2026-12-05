package com.chemical.core.unitop.separation;

import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.chemical.core.unitop.separation.SeparationTestFixtures.ATM_PA;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.CARRIER;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.SOLUTE;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.SOLVENT;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.assertRelative;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.flows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for the simplified distribution-coefficient LLE model: the van 't Hoff
 * form, the validity range, the equal-molar {@code split} convention and the
 * explicit rejection of unsupported compositions.
 */
class DistributionCoefficientLleModelTest
{
    private static final double R = DistributionCoefficientLleModel.GAS_CONSTANT_J_PER_MOL_K;

    @Test
    void constantKIsTemperatureIndependent()
    {
        DistributionCoefficientLleModel model = DistributionCoefficientLleModel.constantK(SOLUTE, 3.0);
        assertEquals(3.0, model.distributionCoefficient(SOLUTE, 278.15).orElseThrow(), 1.0e-15);
        assertEquals(3.0, model.distributionCoefficient(SOLUTE, 298.15).orElseThrow(), 1.0e-15);
        assertEquals(3.0, model.distributionCoefficient(SOLUTE, 5000.0).orElseThrow(), 1.0e-15);
    }

    @Test
    void vanTHoffCoefficientMatchesTheFormula()
    {
        DistributionCoefficientLleModel model = DistributionCoefficientLleModel.vanTHoff(SOLUTE, 2.0, 298.15,
                -20_000.0, 273.15, 373.15, "test correlation", 0.9);
        double expected = 2.0 * Math.exp(-(-20_000.0 / R) * (1.0 / 278.15 - 1.0 / 298.15));
        assertEquals(2.0, model.distributionCoefficient(SOLUTE, 298.15).orElseThrow(), 1.0e-15,
                "K at the reference temperature is K_ref");
        assertRelative(expected, model.distributionCoefficient(SOLUTE, 278.15).orElseThrow(), 1.0e-12,
                "K at 278.15 K follows the van 't Hoff form");
        assertTrue(model.distributionCoefficient(SOLUTE, 318.15).orElseThrow() < 2.0,
                "an exothermic distribution is less favourable at higher temperature");
    }

    @Test
    void coefficientIsEmptyOutsideTheDeclaredRange()
    {
        DistributionCoefficientLleModel model = DistributionCoefficientLleModel.vanTHoff(SOLUTE, 2.0, 298.15,
                0.0, 290.0, 310.0, "test correlation", 0.9);
        assertTrue(model.distributionCoefficient(SOLUTE, 289.0).isEmpty());
        assertTrue(model.distributionCoefficient(SOLUTE, 311.0).isEmpty());
        assertTrue(model.distributionCoefficient(SOLUTE, 300.0).isPresent());
    }

    @Test
    void coefficientIsEmptyForAnotherSolute()
    {
        DistributionCoefficientLleModel model = DistributionCoefficientLleModel.constantK(SOLUTE, 3.0);
        assertTrue(model.distributionCoefficient(CARRIER, 298.15).isEmpty());
    }

    @Test
    void equalMolarSplitMatchesTheAnalyticStage()
    {
        DistributionCoefficientLleModel model = DistributionCoefficientLleModel.constantK(SOLUTE, 3.0);
        ThermoApi.LleModel.LleSplit split = model.split(flows(SOLUTE, 0.1, CARRIER, 0.9),
                flows(SOLVENT, 1.0), 298.15, ATM_PA);

        double raffinateSolute = split.raffinate().get(SOLUTE);
        double extractSolute = split.extract().get(SOLUTE);
        double raffinateCarrier = split.raffinate().get(CARRIER);
        double extractSolvent = split.extract().get(SOLVENT);
        assertRelative(0.025, raffinateSolute, 1.0e-12, "raffinate solute mole fraction");
        assertRelative(1.0 / 14.0, extractSolute, 1.0e-12, "extract solute mole fraction");
        assertRelative(0.975, raffinateCarrier, 1.0e-12, "raffinate carrier mole fraction");
        assertRelative(13.0 / 14.0, extractSolvent, 1.0e-12, "extract solvent mole fraction");

        double y = extractSolute / extractSolvent;
        double x = raffinateSolute / raffinateCarrier;
        assertRelative(3.0, y / x, 1.0e-12, "split reproduces K on the solute-free basis");
    }

    @Test
    void splitFailsExplicitlyWhenTheCoefficientIsUnavailable()
    {
        DistributionCoefficientLleModel model = DistributionCoefficientLleModel.vanTHoff(SOLUTE, 2.0, 298.15,
                0.0, 290.0, 310.0, "test correlation", 0.9);
        assertThrows(MissingThermoDataException.class,
                () -> model.split(flows(SOLUTE, 0.1, CARRIER, 0.9), flows(SOLVENT, 1.0), 400.0, ATM_PA));
    }

    @Test
    void splitRequiresBothPhases()
    {
        DistributionCoefficientLleModel model = DistributionCoefficientLleModel.constantK(SOLUTE, 3.0);
        assertThrows(IllegalArgumentException.class,
                () -> model.split(flows(SOLUTE, 1.0), flows(SOLVENT, 1.0), 298.15, ATM_PA),
                "feed without a carrier has no raffinate phase");
        assertThrows(IllegalArgumentException.class,
                () -> model.split(flows(SOLUTE, 0.1, CARRIER, 0.9), flows(SOLUTE, 1.0), 298.15, ATM_PA),
                "solvent stream without a solvent has no extract phase");

        // A solute-free contact is a valid no-op: the phases pass through unchanged.
        ThermoApi.LleModel.LleSplit inert = model.split(flows(CARRIER, 1.0), flows(SOLVENT, 1.0),
                298.15, ATM_PA);
        assertRelative(1.0, inert.raffinate().get(CARRIER), 1.0e-12, "raffinate keeps the carrier");
        assertRelative(1.0, inert.extract().get(SOLVENT), 1.0e-12, "extract keeps the solvent");
        assertTrue(inert.extract().get(SOLUTE) == null, "nothing distributes without a solute");
    }

    @Test
    void splitRejectsInvalidCompositionsAndState()
    {
        DistributionCoefficientLleModel model = DistributionCoefficientLleModel.constantK(SOLUTE, 3.0);
        Map<com.chemical.core.species.SpeciesApi.SpeciesId, Double> negative = new LinkedHashMap<>();
        negative.put(SOLUTE, -0.1);
        negative.put(CARRIER, 1.1);
        assertThrows(IllegalArgumentException.class,
                () -> model.split(negative, flows(SOLVENT, 1.0), 298.15, ATM_PA));
        assertThrows(IllegalArgumentException.class,
                () -> model.split(flows(SOLUTE, 0.1, CARRIER, 0.9), flows(SOLVENT, 1.0), -1.0, ATM_PA));
        assertThrows(IllegalArgumentException.class,
                () -> model.split(flows(SOLUTE, 0.1, CARRIER, 0.9), flows(SOLVENT, 1.0), 298.15, 0.0));
    }

    @Test
    void constructorRejectsInvalidCorrelations()
    {
        assertThrows(IllegalArgumentException.class,
                () -> DistributionCoefficientLleModel.constantK(SOLUTE, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> DistributionCoefficientLleModel.constantK(SOLUTE, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> DistributionCoefficientLleModel.vanTHoff(SOLUTE, 2.0, 298.15, 0.0, 320.0, 300.0,
                        "inverted range", 0.9));
        assertThrows(IllegalArgumentException.class,
                () -> DistributionCoefficientLleModel.vanTHoff(SOLUTE, 2.0, 298.15, 0.0, 290.0, 310.0,
                        "bad confidence", 1.5));
        assertThrows(IllegalArgumentException.class,
                () -> DistributionCoefficientLleModel.vanTHoff(SOLUTE, 2.0, 298.15, 0.0, 290.0, 310.0,
                        " ", 0.9));
    }

    @Test
    void equalMolarSplitClosesTheSoluteBalance()
    {
        DistributionCoefficientLleModel model = DistributionCoefficientLleModel.constantK(SOLUTE, 2.0);
        double feedSolute = 0.3;
        double feedCarrier = 0.7;
        ThermoApi.LleModel.LleSplit split = model.split(flows(SOLUTE, feedSolute, CARRIER, feedCarrier),
                flows(SOLVENT, 1.0), 298.15, ATM_PA);

        // One mole of feed plus one mole of solvent; recover the phase amounts from
        // the reported mole fractions and check the solute balance and K.
        double extractSolute = split.extract().get(SOLUTE);
        double raffinateSolute = split.raffinate().get(SOLUTE);
        double extractSoluteMoles = extractSolute / (1.0 - extractSolute);
        double raffinateSoluteMoles = feedCarrier * raffinateSolute / (1.0 - raffinateSolute);
        assertRelative(feedSolute, extractSoluteMoles + raffinateSoluteMoles, 1.0e-12,
                "the equal-molar split conserves the solute");
        assertRelative(2.0, (extractSoluteMoles / 1.0) / (raffinateSoluteMoles / feedCarrier), 1.0e-12,
                "the phase compositions reproduce K");
    }
}
