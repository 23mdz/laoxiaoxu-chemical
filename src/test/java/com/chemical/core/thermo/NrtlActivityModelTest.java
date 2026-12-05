package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.impl.BinaryPairData;
import com.chemical.core.thermo.impl.BinaryVleDataLoader;
import com.chemical.core.thermo.impl.BinaryVleDataset;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import com.chemical.core.thermo.impl.NrtlActivityModel;
import com.chemical.core.thermo.impl.VleConvergenceException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Binary + multicomponent NRTL gamma checks against independent closed-form formulas. */
class NrtlActivityModelTest
{
    private static final SpeciesId ETHANOL = new SpeciesId("ethanol");
    private static final SpeciesId WATER = new SpeciesId("water");
    private static final SpeciesId ACETIC = new SpeciesId("acetic_acid");
    private static final SpeciesId BENZENE = new SpeciesId("benzene");
    private static final SpeciesId TOLUENE = new SpeciesId("toluene");
    private static final SpeciesId ETHYL_ACETATE = new SpeciesId("ethyl_acetate");

    private final NrtlActivityModel model = new NrtlActivityModel();

    @Test
    void binaryClosedFormMatchesTheMulticomponentFormula()
    {
        // Synthetic asymmetric pair; the binary closed form and the general
        // multicomponent formula must agree to round-off.
        SpeciesId a = new SpeciesId("a");
        SpeciesId b = new SpeciesId("b");
        BinaryVleDataset data = ThermoTier2Fixtures.dataset(
                ThermoTier2Fixtures.nrtlPair(a, b, 0.3, 250.0, 500.0, 0.8, 200.0, 1.5, -100.0));
        NrtlActivityModel synthetic = new NrtlActivityModel(data);
        double temperatureK = 350.0;
        double[] x = {0.3, 0.7};
        double[] general = synthetic.gammaAll(List.of(a, b), x, temperatureK);
        double[] closed = NrtlActivityModel.gammaBinary(0.3, 0.3,
                0.8 + 200.0 / temperatureK, 1.5 - 100.0 / temperatureK);
        assertEquals(closed[0], general[0], 1.0e-12, "gamma_a");
        assertEquals(closed[1], general[1], 1.0e-12, "gamma_b");

        // Composition normalisation does not change the result.
        double[] generalNormalised = synthetic.gammaAll(List.of(a, b), new double[] {3.0, 7.0}, temperatureK);
        assertEquals(general[0], generalNormalised[0], 1.0e-12);
        assertEquals(general[1], generalNormalised[1], 1.0e-12);
    }

    @Test
    void binaryClosedFormIsConsistentUnderComponentSwap()
    {
        double x1 = 0.25;
        double alpha = 0.42;
        double tau12 = 0.7;
        double tau21 = 1.9;
        double[] forward = NrtlActivityModel.gammaBinary(x1, alpha, tau12, tau21);
        double[] swapped = NrtlActivityModel.gammaBinary(1.0 - x1, alpha, tau21, tau12);
        assertEquals(forward[0], swapped[1], 1.0e-12, "gamma of component 1 under the swapped description");
        assertEquals(forward[1], swapped[0], 1.0e-12);
        double gammaInfinity = Math.exp(tau21 + tau12 * Math.exp(-alpha * tau12));
        assertEquals(gammaInfinity, NrtlActivityModel.gammaBinary(0.0, alpha, tau12, tau21)[0], 1.0e-12,
                "infinite-dilution form gamma_1(x1 -> 0) = exp(tau21 + tau12 G12)");
    }

    @Test
    void idealPairReturnsExactUnitActivity()
    {
        Map<SpeciesId, Double> mixture = new LinkedHashMap<>();
        mixture.put(BENZENE, 0.35);
        mixture.put(TOLUENE, 0.65);
        assertEquals(1.0, model.gamma(BENZENE, mixture, 340.0), 0.0, "ideal NRTL pair must be exactly 1");
        assertEquals(1.0, model.gamma(TOLUENE, mixture, 340.0), 0.0);

        double activity = model.activity(BENZENE, Phase.LIQUID, 340.0, 101325.0, mixture);
        assertEquals(0.35, activity, 1.0e-15);
    }

    @Test
    void ethanolWaterGammaMatchesTheFittedParameters()
    {
        Map<SpeciesId, Double> mixture = new LinkedHashMap<>();
        mixture.put(ETHANOL, 0.5);
        mixture.put(WATER, 0.5);
        double temperatureK = 351.32;
        double gammaEthanol = model.gamma(ETHANOL, mixture, temperatureK);
        double gammaWater = model.gamma(WATER, mixture, temperatureK);

        // Directional asymmetry: the fit gives gamma_water > gamma_ethanol at this composition.
        assertEquals(1.2253, gammaEthanol, 1.0e-3, "gamma ethanol at x = 0.5, 351.32 K");
        assertEquals(1.5107, gammaWater, 1.0e-3, "gamma water at x = 0.5, 351.32 K");
        assertTrue(gammaWater > gammaEthanol);

        // Infinite-dilution ethanol in water from the fitted tau pair.
        Map<SpeciesId, Double> dilute = new LinkedHashMap<>();
        dilute.put(ETHANOL, 1.0e-9);
        dilute.put(WATER, 1.0 - 1.0e-9);
        assertEquals(6.2282, model.gamma(ETHANOL, dilute, temperatureK), 1.0e-2,
                "gamma_inf ethanol in water");
    }

    @Test
    void gammaIsTemperatureDependentThroughTau()
    {
        Map<SpeciesId, Double> mixture = new LinkedHashMap<>();
        mixture.put(ETHANOL, 0.5);
        mixture.put(WATER, 0.5);
        double at351 = model.gamma(ETHANOL, mixture, 351.0);
        double at366 = model.gamma(ETHANOL, mixture, 366.0);
        assertTrue(Math.abs(at351 - at366) > 1.0e-3,
                "tau = a + b/T must produce temperature dependence: " + at351 + " vs " + at366);
    }

    @Test
    void waterAceticAcidIsProvisionalNegativeDeviation()
    {
        Map<SpeciesId, Double> mixture = new LinkedHashMap<>();
        mixture.put(WATER, 0.5);
        mixture.put(ACETIC, 0.5);
        double gammaWater = model.gamma(WATER, mixture, 350.0);
        double gammaAcid = model.gamma(ACETIC, mixture, 350.0);
        assertTrue(gammaWater < 1.0 && gammaWater > 0.2,
                "provisional estimate must be a moderate negative deviation, got " + gammaWater);
        assertTrue(gammaAcid < 1.0 && gammaAcid > 0.2,
                "provisional estimate must be a moderate negative deviation, got " + gammaAcid);

        Map<SpeciesId, Double> diluteWater = new LinkedHashMap<>();
        diluteWater.put(WATER, 1.0e-9);
        diluteWater.put(ACETIC, 1.0);
        assertTrue(model.gamma(WATER, diluteWater, 350.0) < 1.0,
                "infinite-dilution water in acetic acid also stays below one");
    }

    @Test
    void missingPairIsRejectedWithBothSpeciesNamed()
    {
        Map<SpeciesId, Double> mixture = new LinkedHashMap<>();
        mixture.put(WATER, 0.5);
        mixture.put(ETHYL_ACETATE, 0.5);
        MissingThermoDataException error = assertThrows(MissingThermoDataException.class,
                () -> model.gamma(WATER, mixture, 340.0));
        assertTrue(error.getMessage().contains("water"), error.getMessage());
        assertTrue(error.getMessage().contains("ethyl_acetate"), error.getMessage());
        assertTrue(error.getMessage().contains("refuses to assume ideal"), error.getMessage());
    }

    @Test
    void temperatureOutsideThePairWindowIsRejected()
    {
        Map<SpeciesId, Double> mixture = new LinkedHashMap<>();
        mixture.put(ETHANOL, 0.5);
        mixture.put(WATER, 0.5);
        MissingThermoDataException error = assertThrows(MissingThermoDataException.class,
                () -> model.gamma(ETHANOL, mixture, 340.0));
        assertTrue(error.getMessage().contains("outside the declared range"), error.getMessage());
        assertTrue(error.getMessage().contains("refusing to extrapolate"), error.getMessage());
    }

    @Test
    void invalidCompositionsAreRejectedInsteadOfClamped()
    {
        Map<SpeciesId, Double> negative = new LinkedHashMap<>();
        negative.put(ETHANOL, -0.1);
        negative.put(WATER, 1.1);
        assertThrows(IllegalArgumentException.class, () -> model.gamma(ETHANOL, negative, 355.0));

        Map<SpeciesId, Double> zeros = new LinkedHashMap<>();
        zeros.put(ETHANOL, 0.0);
        zeros.put(WATER, 0.0);
        assertThrows(IllegalArgumentException.class, () -> model.gamma(ETHANOL, zeros, 355.0));

        Map<SpeciesId, Double> absent = new LinkedHashMap<>();
        absent.put(ETHANOL, 1.0);
        assertThrows(IllegalArgumentException.class, () -> model.gamma(WATER, absent, 355.0));
    }

    @Test
    void activityPhaseSemanticsAreExplicit()
    {
        Map<SpeciesId, Double> mixture = new LinkedHashMap<>();
        mixture.put(ETHANOL, 0.4);
        mixture.put(WATER, 0.6);
        double activity = model.activity(ETHANOL, Phase.LIQUID, 355.0, 101325.0, mixture);
        assertEquals(model.gamma(ETHANOL, mixture, 355.0) * 0.4, activity, 1.0e-15);
        assertEquals(0.4, model.activity(ETHANOL, Phase.GAS, 355.0, 101325.0, mixture), 1.0e-15,
                "the ideal-gas reference state uses the mole fraction");
        assertThrows(UnsupportedOperationException.class,
                () -> model.activity(ETHANOL, Phase.SOLID, 355.0, 101325.0, mixture));
    }

    @Test
    void ternarySyntheticMixtureUsesTheFullMulticomponentFormula()
    {
        SpeciesId a = new SpeciesId("a");
        SpeciesId b = new SpeciesId("b");
        SpeciesId c = new SpeciesId("c");
        // Symmetric interactions: all six directions equal (a = 1.0, b = 0).
        BinaryVleDataset data = ThermoTier2Fixtures.dataset(
                ThermoTier2Fixtures.nrtlPair(a, b, 0.3, 250.0, 500.0, 1.0, 0.0, 1.0, 0.0),
                ThermoTier2Fixtures.nrtlPair(a, c, 0.3, 250.0, 500.0, 1.0, 0.0, 1.0, 0.0),
                ThermoTier2Fixtures.nrtlPair(b, c, 0.3, 250.0, 500.0, 1.0, 0.0, 1.0, 0.0));
        NrtlActivityModel synthetic = new NrtlActivityModel(data);
        double[] gamma = synthetic.gammaAll(List.of(a, b, c), new double[] {1.0 / 3.0, 1.0 / 3.0, 1.0 / 3.0},
                350.0);
        assertEquals(gamma[0], gamma[1], 1.0e-12, "symmetric mixture and interactions give equal gammas");
        assertEquals(gamma[1], gamma[2], 1.0e-12);
        assertTrue(gamma[0] > 1.0, "positive tau means positive deviation");

        // Zero shear: all tau zero means every gamma is exactly one.
        BinaryVleDataset ideal = ThermoTier2Fixtures.dataset(
                ThermoTier2Fixtures.idealPair(a, b, 250.0, 500.0),
                ThermoTier2Fixtures.idealPair(a, c, 250.0, 500.0),
                ThermoTier2Fixtures.idealPair(b, c, 250.0, 500.0));
        double[] unit = new NrtlActivityModel(ideal).gammaAll(List.of(a, b, c),
                new double[] {0.2, 0.3, 0.5}, 350.0);
        assertEquals(1.0, unit[0], 0.0);
        assertEquals(1.0, unit[1], 0.0);
        assertEquals(1.0, unit[2], 0.0);
    }

    @Test
    void pairCoverageCheckNamesTheMissingTernaryPair()
    {
        MissingThermoDataException error = assertThrows(MissingThermoDataException.class,
                () -> model.ensureCoverage(List.of(WATER, ETHANOL, ETHYL_ACETATE)));
        assertTrue(error.getMessage().contains("ethyl_acetate"), error.getMessage());
        assertTrue(error.getMessage().contains("water"), error.getMessage());
    }

    @Test
    void nonPositiveGasesAreReportedInsteadOfSilentlyClamped()
    {
        SpeciesId a = new SpeciesId("a");
        SpeciesId b = new SpeciesId("b");
        // Large tau values overflow G at low temperature -> explicit failure.
        BinaryVleDataset data = ThermoTier2Fixtures.dataset(
                ThermoTier2Fixtures.nrtlPair(a, b, 0.99, 250.0, 500.0, 5000.0, 0.0, 0.0, 0.0));
        VleConvergenceException error = assertThrows(VleConvergenceException.class,
                () -> new NrtlActivityModel(data).gammaAll(List.of(a, b), new double[] {0.5, 0.5}, 300.0));
        assertTrue(error.getMessage().contains("G_ij"), error.getMessage());
    }
}
