package com.chemical.core.unitop.separation;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static com.chemical.core.unitop.separation.SeparationTestFixtures.ATM_PA;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.KNO3;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.NACL;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.Rig;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.SUCROSE;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.TEMPERATURE_0C_K;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.TEMPERATURE_20C_K;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.TEMPERATURE_60C_K;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.WATER;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.assertFlowsEqual;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.assertRelative;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.enthalpyService;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.flows;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.solubilityModel;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.stream;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behavioural tests for the balance-driven crystalliser: the solid amount must
 * follow the solubility table and the overall balance (never a fixed split
 * fraction), the yield must rise with deeper cooling, the mother liquor must be
 * saturated, and the optional energy account must close the enthalpy balance or
 * fail explicitly.
 */
class CrystallizerDeviceTest
{
    private static final double FEED_FLOW = 10.0;

    private static SolubilityDataset.Entry entry(SpeciesId solute)
    {
        return solubilityModel().dataset().find(solute, WATER).orElseThrow();
    }

    private static ArrayMaterialStream saturatedFeed(SpeciesId solute, double temperatureK, double totalFlow)
    {
        double saturated = entry(solute).saturatedMoleFraction(temperatureK).orElseThrow();
        return stream(Phase.LIQUID, temperatureK, ATM_PA,
                flows(solute, saturated * totalFlow, WATER, (1.0 - saturated) * totalFlow));
    }

    private static double expectedCrystallised(SpeciesId solute, double feedTemperatureK,
                                               double operatingTemperatureK, double feedFlow)
    {
        double feedFraction = entry(solute).saturatedMoleFraction(feedTemperatureK).orElseThrow();
        double saturatedFraction = entry(solute).saturatedMoleFraction(operatingTemperatureK).orElseThrow();
        if (feedFraction <= saturatedFraction) return 0.0;
        return feedFlow * (feedFraction - saturatedFraction) / (1.0 - saturatedFraction);
    }

    private static Rig rig(ArrayMaterialStream feed)
    {
        Rig rig = new Rig();
        rig.input("feed", feed);
        rig.output("solid", "mother_liquor", "vapour");
        return rig;
    }

    private static CrystallizerDevice cooling(SpeciesId solute)
    {
        return CrystallizerDevice.fromSolubility("crystalliser", solubilityModel(), solute);
    }

    @Test
    void coolingPrecipitatesTheSupersaturatedSolute() throws Exception
    {
        Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        CrystallizerDevice device = cooling(KNO3);
        rig.evaluate(device, 1.0);

        double expected = expectedCrystallised(KNO3, TEMPERATURE_60C_K, TEMPERATURE_20C_K, FEED_FLOW);
        assertTrue(expected > 1.0, "the reference feed must supersaturate noticeably");
        assertEquals(expected, rig.out("solid").molarFlow(KNO3), 1.0e-12, "crystal flow");
        assertEquals(expected, device.lastSolidFlow(), 1.0e-12);

        double feedSalt = entry(KNO3).saturatedMoleFraction(TEMPERATURE_60C_K).orElseThrow() * FEED_FLOW;
        double feedWater = FEED_FLOW - feedSalt;
        double motherSalt = feedSalt - expected;
        double motherWater = feedWater;
        assertFlowsEqual(flows(KNO3, motherSalt, WATER, motherWater), rig.out("mother_liquor"), 1.0e-12,
                "mother liquor");
        assertEquals(FEED_FLOW, rig.out("solid").totalMolarFlow()
                + rig.out("mother_liquor").totalMolarFlow(), 1.0e-12, "material balance");
        assertEquals(0.0, rig.out("vapour").totalMolarFlow(), 0.0, "cooling mode has no vapour");

        double motherPrimary = entry(KNO3).saturatedMoleFraction(TEMPERATURE_20C_K).orElseThrow();
        assertEquals(motherPrimary, rig.out("mother_liquor").molarFlow(KNO3)
                / rig.out("mother_liquor").totalMolarFlow(), 1.0e-12,
                "the mother liquor is saturated at the operating temperature");
        assertEquals(1, rig.out("solid").componentCount(), "the solid is pure solute");
        assertEquals(Phase.SOLID, rig.out("solid").phase());
        assertEquals(Phase.LIQUID, rig.out("mother_liquor").phase());
        assertEquals(Phase.GAS, rig.out("vapour").phase());
    }

    @Test
    void crystalAmountIsExtensiveInTheFeed()
    {
        double single = expectedCrystallised(KNO3, TEMPERATURE_60C_K, TEMPERATURE_20C_K, FEED_FLOW);
        Rig doubled = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, 2.0 * FEED_FLOW));
        doubled.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        assertDoesNotThrow(() -> doubled.evaluate(cooling(KNO3), 1.0));
        assertEquals(2.0 * single, doubled.out("solid").molarFlow(KNO3), 1.0e-12,
                "the balance-driven crystal amount scales with the feed, not a fixed ratio");
    }

    @Test
    void deeperCoolingIncreasesTheYield() throws Exception
    {
        double previous = -1.0;
        for (double operatingTemperatureK : new double[] {303.15, 293.15, 283.15, 273.15})
        {
            Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
            rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, operatingTemperatureK);
            CrystallizerDevice device = cooling(KNO3);
            rig.evaluate(device, 1.0);
            double expected = expectedCrystallised(KNO3, TEMPERATURE_60C_K, operatingTemperatureK, FEED_FLOW);
            assertEquals(expected, device.lastSolidFlow(), 1.0e-12,
                    "crystal flow at " + operatingTemperatureK + " K");
            double yield = device.lastSolidFlow() / (entry(KNO3)
                    .saturatedMoleFraction(TEMPERATURE_60C_K).orElseThrow() * FEED_FLOW);
            assertTrue(yield > previous, "deeper cooling must increase the yield");
            previous = yield;
        }
    }

    @Test
    void flatSolubilityCurveGivesAlmostNoYield() throws Exception
    {
        Rig rig = rig(saturatedFeed(NACL, TEMPERATURE_20C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_0C_K);
        CrystallizerDevice device = cooling(NACL);
        rig.evaluate(device, 1.0);

        double expected = expectedCrystallised(NACL, TEMPERATURE_20C_K, TEMPERATURE_0C_K, FEED_FLOW);
        assertEquals(expected, device.lastSolidFlow(), 1.0e-12, "NaCl crystal flow");
        double feedSalt = entry(NACL).saturatedMoleFraction(TEMPERATURE_20C_K).orElseThrow() * FEED_FLOW;
        assertTrue(device.lastSolidFlow() / feedSalt < 0.02,
                "NaCl solubility is almost flat, so cooling crystallisation gives under 2 % yield");
    }

    @Test
    void sucroseCoolingGivesTheTableDrivenYield() throws Exception
    {
        Rig rig = rig(saturatedFeed(SUCROSE, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        CrystallizerDevice device = cooling(SUCROSE);
        rig.evaluate(device, 1.0);
        double expected = expectedCrystallised(SUCROSE, TEMPERATURE_60C_K, TEMPERATURE_20C_K, FEED_FLOW);
        assertEquals(expected, device.lastSolidFlow(), 1.0e-12);
        double feedSugar = entry(SUCROSE).saturatedMoleFraction(TEMPERATURE_60C_K).orElseThrow()
                * FEED_FLOW;
        double yield = device.lastSolidFlow() / feedSugar;
        assertTrue(yield > 0.2 && yield < 0.35,
                "sucrose 60 -> 20 degC yield is about 29 %, got " + yield);
    }

    @Test
    void undersaturatedFeedProducesNoSolid() throws Exception
    {
        Rig rig = rig(stream(Phase.LIQUID, TEMPERATURE_20C_K, ATM_PA, flows(KNO3, 0.1, WATER, 9.9)));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        CrystallizerDevice device = cooling(KNO3);
        rig.evaluate(device, 1.0);
        assertEquals(0.0, rig.out("solid").totalMolarFlow(), 0.0, "no crystals below saturation");
        assertEquals(10.0, rig.out("mother_liquor").totalMolarFlow(), 1.0e-12,
                "the whole feed leaves as mother liquor");
        assertEquals(0.0, device.lastSolidFlow(), 0.0);
        assertTrue(Double.isNaN(device.lastDutyW()), "no energy service means no duty");
    }

    @Test
    void missingSolubilityDataIsAnExplicitFailure()
    {
        Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, 250.0);
        assertDiagnostic(SeparationDiagnostics.SEP_CRYSTALLIZER_NOT_AVAILABLE,
                () -> rig.evaluate(cooling(KNO3), 1.0));
    }

    @Test
    void solventWithoutATableIsAnExplicitFailure()
    {
        Rig rig = rig(stream(Phase.LIQUID, TEMPERATURE_20C_K, ATM_PA,
                flows(KNO3, 1.0, SeparationTestFixtures.ETHANOL, 9.0)));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        assertDiagnostic(SeparationDiagnostics.SEP_CRYSTALLIZER_NOT_AVAILABLE,
                () -> rig.evaluate(cooling(KNO3), 1.0));
    }

    @Test
    void aSolubilityModelWithoutDataFailsExplicitly()
    {
        CrystallizerDevice device = CrystallizerDevice.fromSolubility("crystalliser",
                new SeparationTestFixtures.NoSolubilityData(), KNO3);
        Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        assertDiagnostic(SeparationDiagnostics.SEP_CRYSTALLIZER_NOT_AVAILABLE,
                () -> rig.evaluate(device, 1.0));
    }

    @Test
    void energyAccountMatchesTheEnthalpyBalance() throws Exception
    {
        SeparationTestFixtures.StubEnthalpy enthalpy = new SeparationTestFixtures.StubEnthalpy();
        enthalpy.liquid(WATER, 0.0, 75.3);
        enthalpy.liquid(KNO3, 0.0, 100.0);
        enthalpy.solid(KNO3, -20_000.0, 90.0);
        CrystallizerDevice device = new CrystallizerDevice("crystalliser",
                new SolubilityCrystallizationModel(solubilityModel(), KNO3), null, enthalpy);

        ArrayMaterialStream feed = saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW);
        Rig rig = rig(feed);
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        rig.evaluate(device, 1.0);

        double expected = enthalpy.enthalpyFlowW(rig.out("solid"))
                + enthalpy.enthalpyFlowW(rig.out("mother_liquor"))
                - enthalpy.enthalpyFlowW(feed);
        assertRelative(expected, device.lastDutyW(), 1.0e-12, "duty = H(out) - H(feed)");
        assertTrue(device.lastDutyW() < 0.0, "cooling crystallisation removes heat");

        // The release of the heat of crystallisation makes the duty more negative
        // than pure sensible cooling of the same feed to the same temperature.
        ArrayMaterialStream feedAtOperatingTemperature = stream(Phase.LIQUID, TEMPERATURE_20C_K, ATM_PA,
                flows(KNO3, feed.molarFlow(KNO3), WATER, feed.molarFlow(WATER)));
        double sensibleOnly = enthalpy.enthalpyFlowW(feedAtOperatingTemperature)
                - enthalpy.enthalpyFlowW(feed);
        assertTrue(device.lastDutyW() < sensibleOnly,
                "the crystallisation heat must be part of the duty (duty " + device.lastDutyW()
                        + " W, sensible only " + sensibleOnly + " W)");
    }

    @Test
    void energyAccountFailsExplicitlyWithoutSolidData()
    {
        CrystallizerDevice device = CrystallizerDevice.fromSolubility("crystalliser", solubilityModel(),
                KNO3, null, enthalpyService());
        Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        assertDiagnostic(SeparationDiagnostics.SEP_CRYSTALLIZER_ENERGY_UNAVAILABLE,
                () -> rig.evaluate(device, 1.0));
    }

    @Test
    void faultyModelBalanceIsDetected()
    {
        ThermoApi.CrystallizationModel faulty = new SeparationTestFixtures.StubCrystallization(
                (composition, temperatureK, pressurePa, feedMoles) ->
                {
                    LinkedHashMap<SpeciesId, Double> solid = new LinkedHashMap<>();
                    solid.put(KNO3, feedMoles * 0.5);
                    LinkedHashMap<SpeciesId, Double> mother = new LinkedHashMap<>();
                    mother.put(WATER, feedMoles * 0.5);
                    return new ThermoApi.CrystallizationModel.CrystallizationResult(solid, mother);
                });
        Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        assertDiagnostic(SeparationDiagnostics.SEP_CRYSTALLIZER_MATERIAL_BALANCE_FAILED,
                () -> rig.evaluate(new CrystallizerDevice("crystalliser", faulty), 1.0));
    }

    @Test
    void allSolidResultIsInfeasible()
    {
        ThermoApi.CrystallizationModel allSolid = new SeparationTestFixtures.StubCrystallization(
                (composition, temperatureK, pressurePa, feedMoles) ->
                {
                    LinkedHashMap<SpeciesId, Double> solid = new LinkedHashMap<>();
                    solid.put(KNO3, feedMoles);
                    return new ThermoApi.CrystallizationModel.CrystallizationResult(solid, Map.of());
                });
        Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        assertDiagnostic(SeparationDiagnostics.SEP_CRYSTALLIZER_INFEASIBLE,
                () -> rig.evaluate(new CrystallizerDevice("crystalliser", allSolid), 1.0));
    }

    @Test
    void evaporationConcentratesTheFeedAndProducesCrystals() throws Exception
    {
        double evaporatedFlow = 1.0;
        CrystallizerDevice device = new CrystallizerDevice("crystalliser",
                new SolubilityCrystallizationModel(solubilityModel(), KNO3), WATER, null);
        Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_60C_K);
        rig.param(CrystallizerDevice.PARAMETER_EVAPORATIVE, 1.0);
        rig.param(CrystallizerDevice.PARAMETER_EVAPORATED_SOLVENT, evaporatedFlow);
        rig.evaluate(device, 1.0);

        double feedSalt = entry(KNO3).saturatedMoleFraction(TEMPERATURE_60C_K).orElseThrow() * FEED_FLOW;
        double feedWater = FEED_FLOW - feedSalt;
        double remainingWater = feedWater - evaporatedFlow;
        double remainingMoles = FEED_FLOW - evaporatedFlow;
        double concentratedFraction = feedSalt / remainingMoles;
        double saturated = entry(KNO3).saturatedMoleFraction(TEMPERATURE_60C_K).orElseThrow();
        double expected = remainingMoles * (concentratedFraction - saturated) / (1.0 - saturated);

        assertRelative(expected, device.lastSolidFlow(), 1.0e-12, "evaporative crystal flow");
        assertEquals(evaporatedFlow, rig.out("vapour").molarFlow(WATER), 1.0e-12, "vapour flow");
        assertEquals(evaporatedFlow, device.lastEvaporatedSolventFlow(), 1.0e-12);
        assertEquals(Phase.GAS, rig.out("vapour").phase());
        assertEquals(FEED_FLOW, rig.out("solid").totalMolarFlow()
                + rig.out("mother_liquor").totalMolarFlow() + rig.out("vapour").totalMolarFlow(), 1.0e-12,
                "material balance with the vapour outlet");
        assertEquals(remainingWater - rig.out("mother_liquor").molarFlow(WATER), 0.0, 1.0e-12,
                "the remaining water stays in the mother liquor");
        assertTrue(device.lastSolidFlow() > 0.0,
                "cooling a saturated feed does nothing; evaporation must crystallise");
    }

    @Test
    void evaporatingMoreThanTheFeedContainsIsInfeasible()
    {
        CrystallizerDevice device = new CrystallizerDevice("crystalliser",
                new SolubilityCrystallizationModel(solubilityModel(), KNO3), WATER, null);
        Rig rig = rig(stream(Phase.LIQUID, TEMPERATURE_20C_K, ATM_PA, flows(KNO3, 0.1, WATER, 1.0)));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, 293.15);
        rig.param(CrystallizerDevice.PARAMETER_EVAPORATIVE, 1.0);
        rig.param(CrystallizerDevice.PARAMETER_EVAPORATED_SOLVENT, 2.0);
        assertDiagnostic(SeparationDiagnostics.SEP_CRYSTALLIZER_INFEASIBLE,
                () -> rig.evaluate(device, 1.0));
    }

    @Test
    void evaporativeModeRequiresAConfiguredSolvent()
    {
        Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_60C_K);
        rig.param(CrystallizerDevice.PARAMETER_EVAPORATIVE, 1.0);
        rig.param(CrystallizerDevice.PARAMETER_EVAPORATED_SOLVENT, 1.0);
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> rig.evaluate(cooling(KNO3), 1.0));
    }

    @Test
    void evaporationRateWithoutTheFlagIsInvalid()
    {
        Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_EVAPORATED_SOLVENT, 1.0);
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> rig.evaluate(cooling(KNO3), 1.0));
    }

    @Test
    void invalidTemperatureIsRejected()
    {
        Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, 0.0);
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> rig.evaluate(cooling(KNO3), 1.0));
    }

    @Test
    void zeroFeedIsReported()
    {
        Rig rig = rig(stream(Phase.LIQUID, TEMPERATURE_60C_K, ATM_PA, Map.of()));
        assertDiagnostic(SeparationDiagnostics.SEP_CRYSTALLIZER_NO_FEED,
                () -> rig.evaluate(cooling(KNO3), 1.0));
    }

    @Test
    void missingInputIsReported()
    {
        Rig rig = new Rig();
        rig.output("solid", "mother_liquor", "vapour");
        assertDiagnostic(UnitOpDiagnostics.MISSING_INPUT,
                () -> rig.evaluate(cooling(KNO3), 1.0));
    }

    @Test
    void materialBalanceClosesForAnyStepSize() throws Exception
    {
        double expected = expectedCrystallised(KNO3, TEMPERATURE_60C_K, TEMPERATURE_20C_K, FEED_FLOW);
        for (double dtSeconds : new double[] {0.1, 0.5, 1.0, 2.0})
        {
            Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
            rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
            CrystallizerDevice device = cooling(KNO3);
            // Regression: a non-unit step size must not trip
            // SEP_CRYSTALLIZER_MATERIAL_BALANCE_FAILED.
            rig.evaluate(device, dtSeconds);

            double solidFlow = rig.out("solid").molarFlow(KNO3);
            double motherFlow = rig.out("mother_liquor").totalMolarFlow();
            assertEquals(expected, solidFlow, 1.0e-12, "crystal rate at dt = " + dtSeconds + " s");
            assertEquals(FEED_FLOW - expected, motherFlow, 1.0e-12,
                    "mother-liquor rate at dt = " + dtSeconds + " s");
            assertEquals(FEED_FLOW, solidFlow + motherFlow, 1.0e-12,
                    "the per-second material balance closes at dt = " + dtSeconds + " s");
            assertEquals(FEED_FLOW * dtSeconds, (solidFlow + motherFlow) * dtSeconds, 1.0e-12,
                    "the per-step material balance closes at dt = " + dtSeconds + " s");
            assertEquals(expected, device.lastSolidFlow(), 1.0e-12,
                    "the reported solid rate is step-size independent");
        }
    }

    @Test
    void stepSizeDoesNotChangeThePhysicalResult() throws Exception
    {
        Rig atHalfSecond = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        atHalfSecond.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        CrystallizerDevice halfDevice = cooling(KNO3);
        atHalfSecond.evaluate(halfDevice, 0.5);

        Rig atOneSecond = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        atOneSecond.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        CrystallizerDevice oneDevice = cooling(KNO3);
        atOneSecond.evaluate(oneDevice, 1.0);

        assertRelative(oneDevice.lastSolidFlow(), halfDevice.lastSolidFlow(), 1.0e-12,
                "solid rate is the same at dt = 0.5 s and dt = 1.0 s");
        assertRelative(oneDevice.lastMotherLiquorFlow(), halfDevice.lastMotherLiquorFlow(), 1.0e-12,
                "mother-liquor rate is the same at dt = 0.5 s and dt = 1.0 s");
        assertEquals(oneDevice.lastTemperatureK(), halfDevice.lastTemperatureK(), 1.0e-12);
        assertEquals(moleFractionOf(atOneSecond.out("mother_liquor"), KNO3),
                moleFractionOf(atHalfSecond.out("mother_liquor"), KNO3), 1.0e-12,
                "mother-liquor composition is step-size independent");

        double expected = expectedCrystallised(KNO3, TEMPERATURE_60C_K, TEMPERATURE_20C_K, FEED_FLOW);
        assertEquals(expected, halfDevice.lastSolidFlow(), 1.0e-12,
                "the balance-driven yield is unchanged by dt");
        double feedSalt = entry(KNO3).saturatedMoleFraction(TEMPERATURE_60C_K).orElseThrow() * FEED_FLOW;
        assertFlowsEqual(flows(KNO3, feedSalt - expected, WATER, FEED_FLOW - feedSalt),
                atHalfSecond.out("mother_liquor"), 1.0e-12,
                "the mother-liquor rate is identical at half a step size");
    }

    @Test
    void evaporativeBalanceClosesForNonUnitStepSizes() throws Exception
    {
        double evaporatedFlow = 1.0;
        double feedSalt = entry(KNO3).saturatedMoleFraction(TEMPERATURE_60C_K).orElseThrow() * FEED_FLOW;
        double remainingMoles = FEED_FLOW - evaporatedFlow;
        double saturated = entry(KNO3).saturatedMoleFraction(TEMPERATURE_60C_K).orElseThrow();
        double expected = remainingMoles * (feedSalt / remainingMoles - saturated) / (1.0 - saturated);

        for (double dtSeconds : new double[] {0.5, 2.0})
        {
            CrystallizerDevice device = new CrystallizerDevice("crystalliser",
                    new SolubilityCrystallizationModel(solubilityModel(), KNO3), WATER, null);
            Rig rig = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
            rig.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_60C_K);
            rig.param(CrystallizerDevice.PARAMETER_EVAPORATIVE, 1.0);
            rig.param(CrystallizerDevice.PARAMETER_EVAPORATED_SOLVENT, evaporatedFlow);
            rig.evaluate(device, dtSeconds);

            assertEquals(expected, device.lastSolidFlow(), 1.0e-12,
                    "evaporative crystal rate at dt = " + dtSeconds + " s");
            assertEquals(evaporatedFlow, rig.out("vapour").molarFlow(WATER), 1.0e-12,
                    "vapour rate at dt = " + dtSeconds + " s");
            assertEquals(FEED_FLOW, rig.out("solid").totalMolarFlow()
                    + rig.out("mother_liquor").totalMolarFlow() + rig.out("vapour").totalMolarFlow(), 1.0e-12,
                    "material balance with vapour at dt = " + dtSeconds + " s");
        }
    }

    @Test
    void energyAccountIsStepSizeInvariant() throws Exception
    {
        SeparationTestFixtures.StubEnthalpy enthalpy = new SeparationTestFixtures.StubEnthalpy();
        enthalpy.liquid(WATER, 0.0, 75.3);
        enthalpy.liquid(KNO3, 0.0, 100.0);
        enthalpy.solid(KNO3, -20_000.0, 90.0);

        Rig atHalfSecond = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        atHalfSecond.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        CrystallizerDevice halfDevice = new CrystallizerDevice("crystalliser",
                new SolubilityCrystallizationModel(solubilityModel(), KNO3), null, enthalpy);
        atHalfSecond.evaluate(halfDevice, 0.5);

        Rig atOneSecond = rig(saturatedFeed(KNO3, TEMPERATURE_60C_K, FEED_FLOW));
        atOneSecond.param(CrystallizerDevice.PARAMETER_TEMPERATURE, TEMPERATURE_20C_K);
        CrystallizerDevice oneDevice = new CrystallizerDevice("crystalliser",
                new SolubilityCrystallizationModel(solubilityModel(), KNO3), null, enthalpy);
        atOneSecond.evaluate(oneDevice, 1.0);

        assertRelative(oneDevice.lastDutyW(), halfDevice.lastDutyW(), 1.0e-12,
                "the duty is a rate and must not depend on the solve step");
        assertTrue(halfDevice.lastDutyW() < 0.0, "cooling duty is negative");
    }

    private static double moleFractionOf(ArrayMaterialStream stream, SpeciesId species)
    {
        double total = stream.totalMolarFlow();
        return total > 0.0 ? stream.molarFlow(species) / total : 0.0;
    }

    /** Convenience: JUnit's assertDoesNotThrow needs a throwing lambda and the checked exception type. */
    private static void assertDoesNotThrow(ThrowingRunnable body)
    {
        try
        {
            body.run();
        }
        catch (DeviceException exception)
        {
            throw new AssertionError("unexpected device failure: " + exception.getMessage(), exception);
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable
    {
        void run() throws DeviceException;
    }
}
