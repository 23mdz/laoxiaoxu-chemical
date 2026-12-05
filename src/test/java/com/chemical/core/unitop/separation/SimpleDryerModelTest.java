package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;

import static com.chemical.core.unitop.separation.SeparationTestFixtures.ATM_PA;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.REFERENCE_TEMPERATURE_K;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.SALT;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.WATER;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.assertRelative;
import static com.chemical.core.unitop.separation.SeparationTestFixtures.flows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Model-level tests for {@link SimpleDryerModel}: the energy closure
 * {@code energyUsed = n_evap*dH_vap + C_res*dT}, the moisture cap, the
 * outlet-temperature cap and the explicit missing-data failures.
 */
class SimpleDryerModelTest
{
    private static final double LATENT_HEAT_J_PER_MOL = 44_000.0;
    private static final double SALT_CP_J_PER_MOL_K = 100.0;

    private static SeparationTestFixtures.StubHeatCapacity cpStub()
    {
        return new SeparationTestFixtures.StubHeatCapacity().species(SALT, SALT_CP_J_PER_MOL_K);
    }

    private static SeparationTestFixtures.StubEnthalpy enthalpyStub()
    {
        return new SeparationTestFixtures.StubEnthalpy()
                .liquid(WATER, 0.0, 75.3)
                .gas(WATER, LATENT_HEAT_J_PER_MOL, 33.0)
                .solid(SALT, 0.0, SALT_CP_J_PER_MOL_K);
    }

    private static SimpleDryerModel model()
    {
        return new SimpleDryerModel(WATER, enthalpyStub(), cpStub());
    }

    private static LinkedHashMap<SpeciesId, Double> wet(double waterMoles, double saltMoles)
    {
        return flows(WATER, waterMoles, SALT, saltMoles);
    }

    @Test
    void partialEvaporationUsesExactlyTheSuppliedEnergy()
    {
        double dutyW = 4400.0;
        double residenceSeconds = 10.0;
        ThermoApi.DryerModel.DryerResult result = model().dry(wet(10.0, 10.0), REFERENCE_TEMPERATURE_K,
                ATM_PA, dutyW, residenceSeconds);

        assertEquals(1.0, result.evaporatedWaterMoles(), 1.0e-12, "44000 J evaporates one mole");
        assertEquals(9.0, result.driedMoles().get(WATER), 1.0e-12);
        assertEquals(10.0, result.driedMoles().get(SALT), 1.0e-12);
        assertEquals(44_000.0, result.energyUsedJ(), 1.0e-9, "all supplied energy is used");
        assertEquals(REFERENCE_TEMPERATURE_K, result.outletTemperatureK(), 1.0e-12,
                "no surplus energy means the outlet stays at the inlet temperature");
    }

    @Test
    void evaporationIsCappedByTheAvailableMoisture()
    {
        ThermoApi.DryerModel.DryerResult result = model().dry(wet(1.0, 10.0), REFERENCE_TEMPERATURE_K,
                ATM_PA, 1.0e6, 10.0);

        assertEquals(1.0, result.evaporatedWaterMoles(), 1.0e-12, "only the present moisture can evaporate");
        assertEquals(0.0, result.driedMoles().getOrDefault(WATER, 0.0), 1.0e-12);
        assertEquals(SimpleDryerModel.DEFAULT_MAX_OUTLET_TEMPERATURE_K, result.outletTemperatureK(), 1.0e-12,
                "the surplus energy heats the residue up to the configured cap");
        double expectedEnergy = LATENT_HEAT_J_PER_MOL + 10.0 * SALT_CP_J_PER_MOL_K
                * (SimpleDryerModel.DEFAULT_MAX_OUTLET_TEMPERATURE_K - REFERENCE_TEMPERATURE_K);
        assertEquals(expectedEnergy, result.energyUsedJ(), 1.0e-9,
                "energy used = latent heat + sensible heating of the dry residue");
    }

    @Test
    void surplusEnergyHeatsTheResidueWithoutACap()
    {
        ThermoApi.DryerModel.DryerResult result = model().dry(wet(1.0, 10.0), REFERENCE_TEMPERATURE_K,
                ATM_PA, 8800.0, 10.0);

        double expectedTemperature = REFERENCE_TEMPERATURE_K + (88_000.0 - LATENT_HEAT_J_PER_MOL)
                / (10.0 * SALT_CP_J_PER_MOL_K);
        assertEquals(expectedTemperature, result.outletTemperatureK(), 1.0e-12);
        assertEquals(88_000.0, result.energyUsedJ(), 1.0e-9,
                "without a cap every supplied joule is absorbed by the residue");
    }

    @Test
    void surplusEnergyIsReportedAsUnusedWhenSolidCpDataAreMissing()
    {
        SimpleDryerModel model = new SimpleDryerModel(WATER, enthalpyStub(),
                new SeparationTestFixtures.StubHeatCapacity());
        ThermoApi.DryerModel.DryerResult result = model.dry(wet(1.0, 10.0), REFERENCE_TEMPERATURE_K,
                ATM_PA, 8800.0, 10.0);

        assertEquals(REFERENCE_TEMPERATURE_K, result.outletTemperatureK(), 1.0e-12,
                "without solid cp data no outlet temperature is invented");
        assertEquals(LATENT_HEAT_J_PER_MOL, result.energyUsedJ(), 1.0e-9);
        assertTrue(result.energyUsedJ() < 88_000.0, "the surplus is reported as unused, not hidden");
    }

    @Test
    void missingLatentHeatDataFailsExplicitly()
    {
        SimpleDryerModel model = new SimpleDryerModel(SALT, enthalpyStub(), cpStub());
        assertThrows(MissingThermoDataException.class,
                () -> model.dry(wet(10.0, 10.0), REFERENCE_TEMPERATURE_K, ATM_PA, 4400.0, 10.0));
    }

    @Test
    void dryResidueWithoutMoistureIsHeatedByTheSuppliedEnergy()
    {
        ThermoApi.DryerModel.DryerResult result = model().dry(wet(0.0, 10.0), REFERENCE_TEMPERATURE_K,
                ATM_PA, 4400.0, 10.0);

        assertEquals(0.0, result.evaporatedWaterMoles(), 0.0);
        assertEquals(REFERENCE_TEMPERATURE_K + 44.0, result.outletTemperatureK(), 1.0e-12);
        assertEquals(44_000.0, result.energyUsedJ(), 1.0e-9);
    }

    @Test
    void invalidDryerInputsAreRejected()
    {
        assertThrows(IllegalArgumentException.class,
                () -> model().dry(wet(1.0, 1.0), REFERENCE_TEMPERATURE_K, ATM_PA, -1.0, 10.0));
        assertThrows(IllegalArgumentException.class,
                () -> model().dry(wet(1.0, 1.0), REFERENCE_TEMPERATURE_K, ATM_PA, 100.0, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> model().dry(flows(WATER, -1.0), REFERENCE_TEMPERATURE_K, ATM_PA, 100.0, 10.0));
        assertThrows(IllegalArgumentException.class,
                () -> model().dry(wet(1.0, 1.0), 0.0, ATM_PA, 100.0, 10.0));
        assertThrows(IllegalArgumentException.class,
                () -> new SimpleDryerModel(WATER, enthalpyStub(), cpStub(), -1.0));
    }

    @Test
    void dryingIsExtensiveInTheBatchSize()
    {
        SimpleDryerModel model = model();
        double single = model.dry(wet(10.0, 10.0), REFERENCE_TEMPERATURE_K, ATM_PA, 4400.0, 10.0)
                .evaporatedWaterMoles();
        double doubled = model.dry(wet(20.0, 20.0), REFERENCE_TEMPERATURE_K, ATM_PA, 8800.0, 10.0)
                .evaporatedWaterMoles();
        assertRelative(2.0 * single, doubled, 1.0e-12, "doubling batch and energy doubles the evaporation");
    }

    @Test
    void surplusEnergyIsAbsorbedByTheResidueAcrossATemperatureJump()
    {
        SimpleDryerModel model = model();
        ThermoApi.DryerModel.DryerResult result = model.dry(wet(1.0, 4.0), 300.0, ATM_PA, 8800.0, 10.0);
        double latentAt300 = LATENT_HEAT_J_PER_MOL - 42.3 * (300.0 - REFERENCE_TEMPERATURE_K);
        double expectedTemperature = 300.0 + (88_000.0 - latentAt300) / (4.0 * SALT_CP_J_PER_MOL_K);
        assertEquals(expectedTemperature, result.outletTemperatureK(), 1.0e-12);
        assertEquals(88_000.0, result.energyUsedJ(), 1.0e-9,
                "energy used = latent heat at the inlet temperature + sensible heating of the residue");
        assertRelative(latentAt300 + 4.0 * SALT_CP_J_PER_MOL_K * (expectedTemperature - 300.0),
                result.energyUsedJ(), 1.0e-12, "explicit energy closure of the batch");
    }
}
