package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.thermo.ThermoApi;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.chemical.core.unitop.separation.SeparationTestFixtures.ATM_PA;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.CARRIER;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.SOLUTE;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.SOLVENT;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.assertFlowsEqual;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.assertRelative;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.flows;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.stream;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.Rig;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behavioural tests for the simplified cross-current extractor.
 *
 * <p>Reference stage: the solute distributes with {@code K = 3} between a
 * solute-free carrier and a fresh solvent stream. For {@code N} equal
 * cross-current stages the extracted fraction is
 * {@code 1 - (C/(C + K*S/N))^N} with carrier {@code C} and total solvent
 * {@code S}, which the device must reproduce exactly and whose trends
 * (more stages, more solvent, lower temperature for an exothermic K) it must
 * follow.</p>
 */
class ExtractorDeviceTest
{
    private static final double FEED_SOLUTE = 1.0;
    private static final double FEED_CARRIER = 9.0;
    private static final double SOLVENT_FLOW = 10.0;
    private static final double TEMPERATURE_K = 298.15;

    private static Rig rig(double feedSolute, double feedCarrier, double solventFlow, double temperatureK)
    {
        Rig rig = new Rig();
        rig.input("feed", stream(Phase.LIQUID, temperatureK, ATM_PA,
                flows(SOLUTE, feedSolute, CARRIER, feedCarrier)));
        rig.input("solvent", stream(Phase.LIQUID, temperatureK, ATM_PA, flows(SOLVENT, solventFlow)));
        rig.output("extract", "raffinate");
        return rig;
    }

    private static Rig standardRig()
    {
        return rig(FEED_SOLUTE, FEED_CARRIER, SOLVENT_FLOW, TEMPERATURE_K);
    }

    private static ExtractorDevice device(double k)
    {
        return new ExtractorDevice("extractor", SOLUTE, k);
    }

    private static double expectedExtractionFraction(double carrier, double solvent, double k, int stages)
    {
        return 1.0 - Math.pow(carrier / (carrier + k * solvent / stages), stages);
    }

    @Test
    void singleStageClosesTheMaterialBalanceAndMatchesTheAnalyticFraction() throws Exception
    {
        Rig rig = standardRig();
        ExtractorDevice device = device(3.0);
        rig.evaluate(device, 1.0);

        double expectedExtract = FEED_SOLUTE * 3.0 * SOLVENT_FLOW
                / (FEED_CARRIER + 3.0 * SOLVENT_FLOW);
        double expectedRaffinate = FEED_SOLUTE - expectedExtract;

        ArrayMaterialStream extract = rig.out("extract");
        ArrayMaterialStream raffinate = rig.out("raffinate");
        assertFlowsEqual(flows(SOLUTE, expectedExtract, SOLVENT, SOLVENT_FLOW), extract, 1.0e-12,
                "extract outlet");
        assertFlowsEqual(flows(SOLUTE, expectedRaffinate, CARRIER, FEED_CARRIER), raffinate, 1.0e-12,
                "raffinate outlet");
        assertEquals(FEED_SOLUTE + FEED_CARRIER + SOLVENT_FLOW,
                extract.totalMolarFlow() + raffinate.totalMolarFlow(), 1.0e-12,
                "overall material balance");

        ExtractorDevice.ExtractorResult result = device.lastResult();
        assertEquals(1, result.stages());
        assertEquals(3.0, result.distributionCoefficient(), 1.0e-15);
        assertRelative(expectedExtract, result.soluteInExtract(), 1.0e-12, "extracted solute");
        assertRelative(expectedRaffinate, result.soluteInRaffinate(), 1.0e-12, "raffinate solute");
        assertRelative(expectedExtractionFraction(FEED_CARRIER, SOLVENT_FLOW, 3.0, 1), result.extractionFraction(),
                1.0e-12, "extraction fraction");
    }

    @Test
    void moreCrossCurrentStagesExtractMoreSolute() throws Exception
    {
        double previous = -1.0;
        for (int stages : new int[] {1, 2, 4, 8})
        {
            Rig rig = standardRig();
            rig.param(ExtractorDevice.PARAMETER_STAGES, stages);
            ExtractorDevice device = device(3.0);
            rig.evaluate(device, 1.0);
            double expected = expectedExtractionFraction(FEED_CARRIER, SOLVENT_FLOW, 3.0, stages);
            assertRelative(expected, device.lastResult().extractionFraction(), 1.0e-12,
                    "extraction fraction with " + stages + " stages");
            assertTrue(device.lastResult().extractionFraction() > previous,
                    "each extra cross-current stage must extract more solute");
            previous = device.lastResult().extractionFraction();
            // The mass balance still closes.
            assertEquals(FEED_SOLUTE + FEED_CARRIER + SOLVENT_FLOW,
                    rig.out("extract").totalMolarFlow() + rig.out("raffinate").totalMolarFlow(), 1.0e-12);
        }
    }

    @Test
    void moreSolventExtractsMoreSolute() throws Exception
    {
        double previous = -1.0;
        for (double solventFlow : new double[] {5.0, 10.0, 20.0})
        {
            Rig rig = rig(FEED_SOLUTE, FEED_CARRIER, solventFlow, TEMPERATURE_K);
            rig.param(ExtractorDevice.PARAMETER_STAGES, 2);
            ExtractorDevice device = device(3.0);
            rig.evaluate(device, 1.0);
            double expected = expectedExtractionFraction(FEED_CARRIER, solventFlow, 3.0, 2);
            assertRelative(expected, device.lastResult().extractionFraction(), 1.0e-12,
                    "extraction fraction with S = " + solventFlow);
            assertTrue(device.lastResult().extractionFraction() > previous,
                    "more solvent must extract more solute");
            previous = device.lastResult().extractionFraction();
        }
    }

    @Test
    void temperatureDependenceComesFromTheInjectedLleModel() throws Exception
    {
        ThermoApi.LleModel model = DistributionCoefficientLleModel.vanTHoff(SOLUTE, 2.0, 298.15, -20_000.0,
                273.15, 373.15, "test exothermic distribution", 0.9);
        ExtractorDevice cold = new ExtractorDevice("extractor", model, SOLUTE);
        ExtractorDevice hot = new ExtractorDevice("extractor", model, SOLUTE);

        Rig coldRig = standardRig();
        coldRig.param(ExtractorDevice.PARAMETER_TEMPERATURE, 278.15);
        coldRig.evaluate(cold, 1.0);
        Rig hotRig = standardRig();
        hotRig.param(ExtractorDevice.PARAMETER_TEMPERATURE, 318.15);
        hotRig.evaluate(hot, 1.0);

        assertTrue(cold.lastResult().distributionCoefficient() > 2.0,
                "exothermic distribution is favoured at 278.15 K");
        assertTrue(hot.lastResult().distributionCoefficient() < 2.0,
                "the coefficient drops at 318.15 K");
        assertTrue(cold.lastResult().extractionFraction() > hot.lastResult().extractionFraction(),
                "a larger K extracts more solute at the same flows");
        double expectedCold = expectedExtractionFraction(FEED_CARRIER, SOLVENT_FLOW,
                cold.lastResult().distributionCoefficient(), 1);
        assertRelative(expectedCold, cold.lastResult().extractionFraction(), 1.0e-12,
                "cold extraction fraction");
    }

    @Test
    void multiStageBalanceAlsoAccountsForSoluteEnteringWithTheSolvent() throws Exception
    {
        Rig rig = new Rig();
        rig.input("feed", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA,
                flows(SOLUTE, FEED_SOLUTE, CARRIER, FEED_CARRIER)));
        rig.input("solvent", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA,
                flows(SOLUTE, 0.5, SOLVENT, SOLVENT_FLOW)));
        rig.output("extract", "raffinate");
        rig.param(ExtractorDevice.PARAMETER_STAGES, 3);
        ExtractorDevice device = device(3.0);
        rig.evaluate(device, 1.0);

        double totalSolute = FEED_SOLUTE + 0.5;
        assertRelative(totalSolute, device.lastResult().soluteInExtract()
                + device.lastResult().soluteInRaffinate(), 1.0e-12, "solute balance");
        assertEquals(FEED_SOLUTE + FEED_CARRIER + SOLVENT_FLOW + 0.5,
                rig.out("extract").totalMolarFlow() + rig.out("raffinate").totalMolarFlow(), 1.0e-12,
                "total material balance");
        assertRelative(device.lastResult().soluteInExtract() / totalSolute,
                device.lastResult().extractionFraction(), 1.0e-12, "extraction fraction basis");
    }

    @Test
    void stageCountMustBeAnIntegerWithinTheModelLimit() throws Exception
    {
        for (double stages : new double[] {0.0, 2.5, -1.0, ExtractorDevice.MAX_STAGES + 1.0})
        {
            Rig rig = standardRig();
            rig.param(ExtractorDevice.PARAMETER_STAGES, stages);
            assertDiagnostic(SeparationDiagnostics.SEP_EXTRACTOR_INVALID_STAGE_COUNT,
                    () -> rig.evaluate(device(3.0), 1.0));
        }
        Rig rig = standardRig();
        rig.param(ExtractorDevice.PARAMETER_STAGES, ExtractorDevice.MAX_STAGES);
        ExtractorDevice device = device(3.0);
        rig.evaluate(device, 1.0);
        assertEquals(ExtractorDevice.MAX_STAGES, device.lastResult().stages(),
                "the maximum supported stage count must be usable");
    }

    @Test
    void missingDistributionCoefficientIsAnExplicitFailure()
    {
        ThermoApi.LleModel limited = DistributionCoefficientLleModel.vanTHoff(SOLUTE, 2.0, 298.15, 0.0,
                290.0, 310.0, "test correlation", 0.9);
        ExtractorDevice device = new ExtractorDevice("extractor", limited, SOLUTE);
        Rig rig = standardRig();
        rig.param(ExtractorDevice.PARAMETER_TEMPERATURE, 350.0);
        assertDiagnostic(SeparationDiagnostics.SEP_EXTRACTOR_LLE_UNAVAILABLE,
                () -> rig.evaluate(device, 1.0));
    }

    @Test
    void zeroSolventFlowIsReportedAsSinglePhase()
    {
        Rig rig = new Rig();
        rig.input("feed", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA,
                flows(SOLUTE, FEED_SOLUTE, CARRIER, FEED_CARRIER)));
        rig.input("solvent", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, Map.of()));
        rig.output("extract", "raffinate");
        assertDiagnostic(SeparationDiagnostics.SEP_EXTRACTOR_NO_SOLVENT,
                () -> rig.evaluate(device(3.0), 1.0));
    }

    @Test
    void zeroFeedFlowIsReported()
    {
        Rig rig = new Rig();
        rig.input("feed", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, Map.of()));
        rig.input("solvent", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(SOLVENT, SOLVENT_FLOW)));
        rig.output("extract", "raffinate");
        assertDiagnostic(SeparationDiagnostics.SEP_EXTRACTOR_NO_FEED,
                () -> rig.evaluate(device(3.0), 1.0));
    }

    @Test
    void feedWithoutCarrierIsReported()
    {
        Rig rig = new Rig();
        rig.input("feed", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(SOLUTE, FEED_SOLUTE)));
        rig.input("solvent", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(SOLVENT, SOLVENT_FLOW)));
        rig.output("extract", "raffinate");
        assertDiagnostic(SeparationDiagnostics.SEP_EXTRACTOR_NO_CARRIER,
                () -> rig.evaluate(device(3.0), 1.0));
    }

    @Test
    void solventStreamWithoutSolventComponentIsReported()
    {
        Rig rig = new Rig();
        rig.input("feed", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA,
                flows(SOLUTE, FEED_SOLUTE, CARRIER, FEED_CARRIER)));
        rig.input("solvent", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(SOLUTE, 1.0)));
        rig.output("extract", "raffinate");
        assertDiagnostic(SeparationDiagnostics.SEP_EXTRACTOR_NO_SOLVENT,
                () -> rig.evaluate(device(3.0), 1.0));
    }

    @Test
    void soluteFreeFeedPassesThroughWithoutExtraction() throws Exception
    {
        Rig rig = rig(0.0, FEED_CARRIER, SOLVENT_FLOW, TEMPERATURE_K);
        ExtractorDevice device = device(3.0);
        rig.evaluate(device, 1.0);
        assertFlowsEqual(flows(SOLVENT, SOLVENT_FLOW), rig.out("extract"), 1.0e-12,
                "a solute-free feed leaves the solvent untouched");
        assertFlowsEqual(flows(CARRIER, FEED_CARRIER), rig.out("raffinate"), 1.0e-12,
                "the carrier passes through the raffinate");
        assertEquals(0.0, device.lastResult().extractionFraction(), 0.0);
    }

    @Test
    void missingInputPortIsReported()
    {
        Rig rig = new Rig();
        rig.input("feed", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA,
                flows(SOLUTE, FEED_SOLUTE, CARRIER, FEED_CARRIER)));
        rig.output("extract", "raffinate");
        assertDiagnostic(com.chemical.core.unitop.impl.UnitOpDiagnostics.MISSING_INPUT,
                () -> rig.evaluate(device(3.0), 1.0));
    }

    @Test
    void invalidTemperatureParameterIsReported()
    {
        for (double temperature : new double[] {0.0, Double.NaN})
        {
            Rig rig = standardRig();
            rig.param(ExtractorDevice.PARAMETER_TEMPERATURE, temperature);
            assertDiagnostic(com.chemical.core.unitop.impl.UnitOpDiagnostics.INVALID_PARAMETER,
                    () -> rig.evaluate(device(3.0), 1.0));
        }
    }

    @Test
    void outletsAreLiquidAtTheStageTemperatureAndPressure() throws Exception
    {
        Rig rig = standardRig();
        rig.param(ExtractorDevice.PARAMETER_TEMPERATURE, 313.15);
        rig.param(ExtractorDevice.PARAMETER_PRESSURE, 5.0e5);
        rig.evaluate(device(3.0), 1.0);
        for (String port : new String[] {"extract", "raffinate"})
        {
            ArrayMaterialStream outlet = rig.out(port);
            assertEquals(Phase.LIQUID, outlet.phase(), port + " phase");
            assertEquals(313.15, outlet.temperatureK(), 1.0e-12, port + " temperature");
            assertEquals(5.0e5, outlet.pressurePa(), 1.0e-12, port + " pressure");
        }
    }
}
