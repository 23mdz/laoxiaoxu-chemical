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
import static com.chemical.core.unitop.separation.SeparationTestFixtures.REFERENCE_TEMPERATURE_K;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.Rig;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.SALT;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.WATER;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.assertRelative;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.enthalpyService;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.flows;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.heatCapacityModel;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.stream;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behavioural tests for the dryer device: moisture removal, energy conservation,
 * outlet temperature/moisture reporting, and the explicit diagnostics for
 * missing data and inconsistent model results.
 */
class DryerDeviceTest
{
    private static final double DT_SECONDS = 10.0;
    private static final double LATENT_HEAT_J_PER_MOL = 44_000.0;
    private static final double SALT_CP_J_PER_MOL_K = 100.0;

    private static SimpleDryerModel model()
    {
        SeparationTestFixtures.StubEnthalpy enthalpy = new SeparationTestFixtures.StubEnthalpy()
                .liquid(WATER, 0.0, 75.3)
                .gas(WATER, LATENT_HEAT_J_PER_MOL, 33.0)
                .solid(SALT, 0.0, SALT_CP_J_PER_MOL_K);
        SeparationTestFixtures.StubHeatCapacity cp =
                new SeparationTestFixtures.StubHeatCapacity().species(SALT, SALT_CP_J_PER_MOL_K);
        return new SimpleDryerModel(WATER, enthalpy, cp);
    }

    private static Rig rig(double waterFlow, double saltFlow)
    {
        Rig rig = new Rig();
        rig.input("wet", stream(Phase.LIQUID, REFERENCE_TEMPERATURE_K, ATM_PA,
                flows(WATER, waterFlow, SALT, saltFlow)));
        rig.output("dried", "vapour");
        return rig;
    }

    private static DryerDevice device()
    {
        return new DryerDevice("dryer", model());
    }

    @Test
    void partialEvaporationConservesMassAndEnergy() throws Exception
    {
        Rig rig = rig(1.0, 1.0);
        rig.param(DryerDevice.PARAMETER_HEAT_DUTY, 8800.0);
        DryerDevice device = device();
        rig.evaluate(device, DT_SECONDS);

        // 88000 J / 44000 J/mol = 2 mol of the 10 mol batch water evaporate.
        assertEquals(0.8, rig.out("dried").molarFlow(WATER), 1.0e-12);
        assertEquals(1.0, rig.out("dried").molarFlow(SALT), 1.0e-12);
        assertEquals(0.2, rig.out("vapour").molarFlow(WATER), 1.0e-12);
        assertEquals(Phase.SOLID, rig.out("dried").phase());
        assertEquals(Phase.GAS, rig.out("vapour").phase());
        assertEquals(REFERENCE_TEMPERATURE_K, rig.out("dried").temperatureK(), 1.0e-12);

        assertEquals(0.2, device.lastEvaporatedFlow(), 1.0e-12);
        assertEquals(88_000.0, device.lastEnergyUsedJ(), 1.0e-9);
        assertEquals(88_000.0, device.lastSuppliedEnergyJ(), 1.0e-9);
        assertEquals(0.5, device.lastInletMoistureFraction(), 1.0e-12);
        assertRelative(8.0 / 18.0, device.lastOutletMoistureFraction(), 1.0e-12, "outlet moisture fraction");
        assertEquals(WATER, device.lastMoistureSpecies());
        assertEquals(REFERENCE_TEMPERATURE_K, device.lastOutletTemperatureK(), 1.0e-12);
    }

    @Test
    void moreDutyRemovesMoreMoistureAndLowersTheMoistureFraction() throws Exception
    {
        double previousMoisture = Double.POSITIVE_INFINITY;
        double previousEvaporated = -1.0;
        for (double dutyW : new double[] {4400.0, 8800.0, 17_600.0})
        {
            Rig rig = rig(1.0, 1.0);
            rig.param(DryerDevice.PARAMETER_HEAT_DUTY, dutyW);
            DryerDevice device = device();
            rig.evaluate(device, DT_SECONDS);
            assertTrue(device.lastEvaporatedFlow() > previousEvaporated,
                    "more duty must evaporate more moisture");
            assertTrue(device.lastOutletMoistureFraction() < previousMoisture,
                    "more evaporation must lower the product moisture fraction");
            assertEquals(0.0, device.lastSuppliedEnergyJ() - device.lastEnergyUsedJ(), 1.0e-9,
                    "the supplied energy is fully used while moisture remains");
            previousMoisture = device.lastOutletMoistureFraction();
            previousEvaporated = device.lastEvaporatedFlow();
        }
    }

    @Test
    void allMoistureEvaporatedHeatsTheResidue() throws Exception
    {
        Rig rig = rig(0.1, 1.0);
        rig.param(DryerDevice.PARAMETER_HEAT_DUTY, 8800.0);
        DryerDevice device = device();
        rig.evaluate(device, DT_SECONDS);

        // 1 mol water evaporates for 44000 J; the other 44000 J heat 10 mol salt.
        double expectedTemperature = REFERENCE_TEMPERATURE_K + 44_000.0 / (10.0 * SALT_CP_J_PER_MOL_K);
        assertEquals(expectedTemperature, device.lastOutletTemperatureK(), 1.0e-12);
        assertEquals(expectedTemperature, rig.out("dried").temperatureK(), 1.0e-12);
        assertEquals(REFERENCE_TEMPERATURE_K, rig.out("vapour").temperatureK(), 1.0e-12,
                "the vapour leaves at the isothermal evaporation temperature");
        assertEquals(88_000.0, device.lastEnergyUsedJ(), 1.0e-9);
        assertEquals(0.0, rig.out("dried").molarFlow(WATER), 1.0e-12);
    }

    @Test
    void outletTemperatureIsCappedAndTheUnusedEnergyIsReported() throws Exception
    {
        SeparationTestFixtures.StubEnthalpy enthalpy = new SeparationTestFixtures.StubEnthalpy()
                .liquid(WATER, 0.0, 75.3)
                .gas(WATER, LATENT_HEAT_J_PER_MOL, 33.0)
                .solid(SALT, 0.0, SALT_CP_J_PER_MOL_K);
        SeparationTestFixtures.StubHeatCapacity cp =
                new SeparationTestFixtures.StubHeatCapacity().species(SALT, SALT_CP_J_PER_MOL_K);
        DryerDevice device = new DryerDevice("dryer",
                new SimpleDryerModel(WATER, enthalpy, cp, 320.0));
        Rig rig = rig(0.1, 1.0);
        rig.param(DryerDevice.PARAMETER_HEAT_DUTY, 8800.0);
        rig.evaluate(device, DT_SECONDS);

        double expectedEnergy = LATENT_HEAT_J_PER_MOL + 10.0 * SALT_CP_J_PER_MOL_K
                * (320.0 - REFERENCE_TEMPERATURE_K);
        assertEquals(320.0, device.lastOutletTemperatureK(), 1.0e-12);
        assertEquals(expectedEnergy, device.lastEnergyUsedJ(), 1.0e-9);
        assertTrue(device.lastEnergyUsedJ() < device.lastSuppliedEnergyJ(),
                "capped outlet leaves part of the supplied energy unused");
    }

    @Test
    void missingSolidHeatCapacityLeavesTheSurplusEnergyUnused() throws Exception
    {
        SeparationTestFixtures.StubEnthalpy enthalpy = new SeparationTestFixtures.StubEnthalpy()
                .liquid(WATER, 0.0, 75.3)
                .gas(WATER, LATENT_HEAT_J_PER_MOL, 33.0);
        DryerDevice device = new DryerDevice("dryer", new SimpleDryerModel(WATER, enthalpy,
                new SeparationTestFixtures.StubHeatCapacity()));
        Rig rig = rig(0.1, 1.0);
        rig.param(DryerDevice.PARAMETER_HEAT_DUTY, 8800.0);
        rig.evaluate(device, DT_SECONDS);

        assertEquals(REFERENCE_TEMPERATURE_K, device.lastOutletTemperatureK(), 1.0e-12);
        assertEquals(LATENT_HEAT_J_PER_MOL, device.lastEnergyUsedJ(), 1.0e-9);
        assertTrue(device.lastEnergyUsedJ() < device.lastSuppliedEnergyJ());
    }

    @Test
    void missingLatentHeatDataIsAnExplicitFailure()
    {
        SimpleDryerModel model = new SimpleDryerModel(SALT,
                new SeparationTestFixtures.StubEnthalpy(), new SeparationTestFixtures.StubHeatCapacity());
        DryerDevice device = new DryerDevice("dryer", model);
        Rig rig = rig(1.0, 1.0);
        rig.param(DryerDevice.PARAMETER_HEAT_DUTY, 1000.0);
        assertDiagnostic(SeparationDiagnostics.SEP_DRYER_DATA_UNAVAILABLE,
                () -> rig.evaluate(device, DT_SECONDS));
    }

    @Test
    void modelCreatingMaterialIsDetected()
    {
        ThermoApi.DryerModel faulty = new SeparationTestFixtures.StubDryer(
                (wetMoles, inletTemperatureK, pressurePa, heatDutyW, residenceSeconds) ->
                {
                    LinkedHashMap<SpeciesId, Double> dried = new LinkedHashMap<>(wetMoles);
                    dried.merge(SALT, 1.0, Double::sum);
                    return new ThermoApi.DryerModel.DryerResult(dried, 0.0, inletTemperatureK, 0.0);
                });
        Rig rig = rig(1.0, 1.0);
        assertDiagnostic(SeparationDiagnostics.SEP_DRYER_MATERIAL_BALANCE_FAILED,
                () -> rig.evaluate(new DryerDevice("dryer", faulty), DT_SECONDS));
    }

    @Test
    void modelCreatingEnergyIsDetected()
    {
        ThermoApi.DryerModel faulty = new SeparationTestFixtures.StubDryer(
                (wetMoles, inletTemperatureK, pressurePa, heatDutyW, residenceSeconds) ->
                {
                    LinkedHashMap<SpeciesId, Double> dried = new LinkedHashMap<>(wetMoles);
                    dried.put(WATER, 0.0);
                    return new ThermoApi.DryerModel.DryerResult(dried, 1.0, inletTemperatureK, 1.0e12);
                });
        Rig rig = rig(1.0, 1.0);
        rig.param(DryerDevice.PARAMETER_HEAT_DUTY, 1.0);
        assertDiagnostic(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                () -> rig.evaluate(new DryerDevice("dryer", faulty), DT_SECONDS));
    }

    @Test
    void modelCoolingTheProductIsDetected()
    {
        ThermoApi.DryerModel faulty = new SeparationTestFixtures.StubDryer(
                (wetMoles, inletTemperatureK, pressurePa, heatDutyW, residenceSeconds) ->
                        new ThermoApi.DryerModel.DryerResult(wetMoles, 0.0, inletTemperatureK - 10.0, 0.0));
        Rig rig = rig(1.0, 1.0);
        assertDiagnostic(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                () -> rig.evaluate(new DryerDevice("dryer", faulty), DT_SECONDS));
    }

    @Test
    void modelRemovingTwoComponentsIsDetected()
    {
        ThermoApi.DryerModel faulty = new SeparationTestFixtures.StubDryer(
                (wetMoles, inletTemperatureK, pressurePa, heatDutyW, residenceSeconds) ->
                {
                    LinkedHashMap<SpeciesId, Double> dried = new LinkedHashMap<>(wetMoles);
                    dried.put(WATER, wetMoles.get(WATER) - 1.0);
                    dried.put(SALT, wetMoles.get(SALT) - 1.0);
                    return new ThermoApi.DryerModel.DryerResult(dried, 2.0, inletTemperatureK, 0.0);
                });
        Rig rig = rig(1.0, 1.0);
        assertDiagnostic(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                () -> rig.evaluate(new DryerDevice("dryer", faulty), DT_SECONDS));
    }

    @Test
    void zeroDutyLeavesTheFeedUntouched() throws Exception
    {
        Rig rig = rig(1.0, 1.0);
        DryerDevice device = device();
        rig.evaluate(device, DT_SECONDS);

        assertEquals(1.0, rig.out("dried").molarFlow(WATER), 1.0e-12);
        assertEquals(1.0, rig.out("dried").molarFlow(SALT), 1.0e-12);
        assertEquals(0.0, rig.out("vapour").totalMolarFlow(), 0.0);
        assertEquals(0.0, device.lastEnergyUsedJ(), 1.0e-12);
        assertTrue(Double.isNaN(device.lastInletMoistureFraction()),
                "no moisture species is identified when nothing evaporates");
        assertTrue(Double.isNaN(device.lastOutletMoistureFraction()));
        assertNull(device.lastMoistureSpecies());
    }

    @Test
    void dryResidueWithoutMoistureIsHeated() throws Exception
    {
        Rig rig = new Rig();
        rig.input("wet", stream(Phase.LIQUID, REFERENCE_TEMPERATURE_K, ATM_PA, flows(SALT, 1.0)));
        rig.output("dried", "vapour");
        rig.param(DryerDevice.PARAMETER_HEAT_DUTY, 4400.0);
        DryerDevice device = device();
        rig.evaluate(device, DT_SECONDS);

        assertEquals(0.0, rig.out("vapour").totalMolarFlow(), 0.0);
        assertEquals(REFERENCE_TEMPERATURE_K + 44.0, device.lastOutletTemperatureK(), 1.0e-12);
        assertEquals(44_000.0, device.lastEnergyUsedJ(), 1.0e-9);
        assertNull(device.lastMoistureSpecies());
    }

    @Test
    void realWaterLatentHeatDrivesTheEvaporation() throws Exception
    {
        DryerDevice device = new DryerDevice("dryer",
                new SimpleDryerModel(WATER, enthalpyService(), heatCapacityModel()));
        Rig rig = rig(1.0, 1.0);
        // The bundled water vaporisation anchor at 298.15 K is 43990 J/mol.
        rig.param(DryerDevice.PARAMETER_HEAT_DUTY, 4399.0);
        rig.evaluate(device, DT_SECONDS);

        assertEquals(0.1, device.lastEvaporatedFlow(), 1.0e-12,
                "43990 J evaporates exactly one mole of the 10 mol batch water");
        assertEquals(43_990.0, device.lastEnergyUsedJ(), 1.0e-6);
        assertEquals(43_990.0, device.lastSuppliedEnergyJ(), 1.0e-6);
        assertEquals(0.9, rig.out("dried").molarFlow(WATER), 1.0e-12);
    }

    @Test
    void zeroFeedIsReported()
    {
        Rig rig = new Rig();
        rig.input("wet", stream(Phase.LIQUID, REFERENCE_TEMPERATURE_K, ATM_PA, Map.of()));
        rig.output("dried", "vapour");
        assertDiagnostic(SeparationDiagnostics.SEP_DRYER_NO_FEED,
                () -> rig.evaluate(device(), DT_SECONDS));
    }

    @Test
    void negativeDutyParameterIsRejected()
    {
        Rig rig = rig(1.0, 1.0);
        rig.param(DryerDevice.PARAMETER_HEAT_DUTY, -1.0);
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> rig.evaluate(device(), DT_SECONDS));
    }

    @Test
    void missingInputIsReported()
    {
        Rig rig = new Rig();
        rig.output("dried", "vapour");
        assertDiagnostic(UnitOpDiagnostics.MISSING_INPUT,
                () -> rig.evaluate(device(), DT_SECONDS));
    }

    @Test
    void defaultDutyFromTheConstructorIsUsed() throws Exception
    {
        DryerDevice device = new DryerDevice("dryer", model(), 4400.0);
        Rig rig = rig(1.0, 1.0);
        rig.evaluate(device, DT_SECONDS);
        assertEquals(0.1, device.lastEvaporatedFlow(), 1.0e-12);
        assertEquals(44_000.0, device.lastSuppliedEnergyJ(), 1.0e-9);
    }

    @Test
    void invalidStubResultValuesAreRejected()
    {
        ThermoApi.DryerModel negative = new SeparationTestFixtures.StubDryer(
                (wetMoles, inletTemperatureK, pressurePa, heatDutyW, residenceSeconds) ->
                        new ThermoApi.DryerModel.DryerResult(wetMoles, -1.0, inletTemperatureK, 0.0));
        Rig rig = rig(1.0, 1.0);
        assertDiagnostic(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                () -> rig.evaluate(new DryerDevice("dryer", negative), DT_SECONDS));
    }
}
