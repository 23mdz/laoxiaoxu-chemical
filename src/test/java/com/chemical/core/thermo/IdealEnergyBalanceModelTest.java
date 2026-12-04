package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.impl.IdealEnergyBalanceModel;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdealEnergyBalanceModelTest
{
    private final IdealEnergyBalanceModel balance =
            new IdealEnergyBalanceModel(ThermoTestFixtures.properties());

    @Test
    void liquidInternalEnergyEqualsEnthalpyInTheIncompressibleLimit()
    {
        ThermoTestFixtures.TestInventory inventory = ThermoTestFixtures.inventory(Phase.LIQUID, 350.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 1.0));
        double enthalpy = balance.enthalpyService().enthalpyJ(inventory);
        assertEquals(enthalpy, balance.internalEnergyJ(inventory), 0.0);
    }

    @Test
    void gasInternalEnergyIsEnthalpyMinusNRT()
    {
        ThermoTestFixtures.TestInventory inventory = ThermoTestFixtures.inventory(Phase.GAS, 350.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 1.0));
        double enthalpy = balance.enthalpyService().enthalpyJ(inventory);
        double internal = balance.internalEnergyJ(inventory);
        assertEquals(IdealEnergyBalanceModel.GAS_CONSTANT_J_PER_MOL_K * 350.0, enthalpy - internal, 1.0e-9);
        assertTrue(internal < enthalpy);
    }

    @Test
    void liquidHoldupHeatCapacityIsCp()
    {
        ThermoTestFixtures.TestInventory inventory = ThermoTestFixtures.inventory(Phase.LIQUID, 300.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 2.0));
        assertEquals(2.0 * 75.3, balance.heatCapacityJPerK(inventory), 1.0e-9);
    }

    @Test
    void gasHoldupHeatCapacityIsCvAndMatchesTheNumericalDerivativeOfU()
    {
        ThermoTestFixtures.TestInventory inventory = ThermoTestFixtures.inventory(Phase.GAS, 350.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 1.0));
        double expectedCv = 75.3 - 3330.0 / 75.0 - IdealEnergyBalanceModel.GAS_CONSTANT_J_PER_MOL_K;
        double capacity = balance.heatCapacityJPerK(inventory);
        assertEquals(expectedCv, capacity, 1.0e-9);

        double step = 1.0e-4;
        inventory.setTemperatureK(350.0 + step);
        double upper = balance.internalEnergyJ(inventory);
        inventory.setTemperatureK(350.0 - step);
        double lower = balance.internalEnergyJ(inventory);
        inventory.setTemperatureK(350.0);
        assertEquals(capacity, (upper - lower) / (2.0 * step), 1.0e-6);
    }

    @Test
    void netInternalEnergyRateMatchesTheFrozenEnergyBalance()
    {
        ThermoTestFixtures.TestStream inlet = ThermoTestFixtures.stream(Phase.LIQUID, 320.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 0.5));
        ThermoTestFixtures.TestStream outlet = ThermoTestFixtures.stream(Phase.LIQUID, 350.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 0.5));
        double expected = balance.enthalpyService().enthalpyFlowW(inlet)
                - balance.enthalpyService().enthalpyFlowW(outlet) + 1000.0 - 250.0;
        double rate = balance.dInternalEnergyDt(List.of(inlet), List.of(outlet), 1000.0, 250.0);
        assertEquals(expected, rate, 1.0e-9);
        assertTrue(rate < 0.0);
    }

    @Test
    void balancedAdiabaticFlowHasZeroNetRate()
    {
        ThermoTestFixtures.TestStream inlet = ThermoTestFixtures.stream(Phase.LIQUID, 340.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 1.0));
        ThermoTestFixtures.TestStream outlet = ThermoTestFixtures.stream(Phase.LIQUID, 340.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 1.0));
        assertEquals(0.0, balance.dInternalEnergyDt(List.of(inlet), List.of(outlet), 0.0, 0.0), 0.0);
    }

    @Test
    void heatAndWorkEnterTheBalanceWithTheirSigns()
    {
        assertEquals(1234.0, balance.dInternalEnergyDt(List.of(), List.of(), 1234.0, 0.0), 0.0);
        assertEquals(-123.0, balance.dInternalEnergyDt(List.of(), List.of(), 0.0, 123.0), 0.0);
        assertEquals(1111.0, balance.dInternalEnergyDt(List.of(), List.of(), 1234.0, 123.0), 0.0);
    }

    @Test
    void invalidInputsAreRejected()
    {
        assertThrows(IllegalArgumentException.class,
                () -> balance.dInternalEnergyDt(List.of(), List.of(), Double.NaN, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> balance.dInternalEnergyDt(List.of(), List.of(), 0.0, Double.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> balance.dInternalEnergyDt(null, List.of(), 0.0, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> balance.dInternalEnergyDt(List.of(), null, 0.0, 0.0));
    }

    @Test
    void solidAndMissingDataFailExplicitly()
    {
        ThermoTestFixtures.TestInventory solid = ThermoTestFixtures.inventory(Phase.SOLID, 270.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 1.0));
        MissingThermoDataException solidError = assertThrows(MissingThermoDataException.class,
                () -> balance.heatCapacityJPerK(solid));
        assertTrue(solidError.getMessage().contains("solid"), solidError.getMessage());

        ThermoTestFixtures.TestInventory hotLiquid = ThermoTestFixtures.inventory(Phase.LIQUID, 400.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 1.0));
        MissingThermoDataException cpRange = assertThrows(MissingThermoDataException.class,
                () -> balance.heatCapacityJPerK(hotLiquid));
        assertTrue(cpRange.getMessage().contains("heat capacity"), cpRange.getMessage());

        ThermoTestFixtures.TestInventory coldGas = ThermoTestFixtures.inventory(Phase.GAS, 290.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 1.0));
        MissingThermoDataException latentRange = assertThrows(MissingThermoDataException.class,
                () -> balance.heatCapacityJPerK(coldGas));
        assertTrue(latentRange.getMessage().contains("vaporisation enthalpy"), latentRange.getMessage());

        ThermoTestFixtures.TestStream unknown = ThermoTestFixtures.stream(Phase.LIQUID, 300.0, 101325.0,
                Map.of(new SpeciesId("unobtainium"), 1.0));
        MissingThermoDataException streamError = assertThrows(MissingThermoDataException.class,
                () -> balance.dInternalEnergyDt(List.of(unknown), List.of(), 0.0, 0.0));
        assertTrue(streamError.getMessage().contains("unobtainium"), streamError.getMessage());
    }
}
