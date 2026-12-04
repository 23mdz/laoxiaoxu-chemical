package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.impl.IdealEnthalpyService;
import com.chemical.core.thermo.impl.MissingThermoDataException;
import com.chemical.core.thermo.impl.ThermoProperties;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdealEnthalpyServiceTest
{
    private final ThermoProperties properties = ThermoTestFixtures.properties();
    private final IdealEnthalpyService enthalpy = ThermoTestFixtures.enthalpyService();

    @Test
    void referenceTemperatureIs298Point15K()
    {
        assertEquals(298.15, enthalpy.referenceTemperatureK(), 0.0);
    }

    @Test
    void enthalpyAtReferenceTemperatureEqualsFormationEnthalpy()
    {
        for (SpeciesId species : properties.ids())
        {
            double expected = properties.require(species).formation().deltaHJPerMol();
            assertEquals(expected,
                    enthalpy.molarEnthalpyJPerMol(species, Phase.LIQUID, 298.15, ThermoTestFixtures.ATM_PA),
                    1.0e-9, species + " at reference T");
        }
    }

    @Test
    void sensibleEnthalpyIsTheCpIntegral()
    {
        double at350 = enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, 350.0, 101325.0);
        double atReference = enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, 298.15, 101325.0);
        assertEquals(75.3 * (350.0 - 298.15), at350 - atReference, 1.0e-9);

        // Cp is constant in this dataset, so a 50 K subcooled interval is exactly Cp*dT.
        double at280 = enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.ETHANOL, Phase.LIQUID, 280.0, 101325.0);
        double at330 = enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.ETHANOL, Phase.LIQUID, 330.0, 101325.0);
        assertEquals(112.3 * 50.0, at330 - at280, 1.0e-9);
    }

    @Test
    void latentHeatFollowsTheAnchorsAndInterpolatesLinearly()
    {
        assertEquals(43990.0,
                enthalpy.latentHeatJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, Phase.GAS, 298.15), 1.0e-9);
        assertEquals(40660.0,
                enthalpy.latentHeatJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, Phase.GAS, 373.15), 1.0e-9);
        assertEquals(42325.0,
                enthalpy.latentHeatJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, Phase.GAS, 335.65), 1.0e-9);
        assertEquals(42880.0,
                enthalpy.latentHeatJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, Phase.GAS, 323.15), 1.0e-9);
        assertEquals(-40660.0,
                enthalpy.latentHeatJPerMol(ThermoTestFixtures.WATER, Phase.GAS, Phase.LIQUID, 373.15), 1.0e-9);
        assertEquals(0.0,
                enthalpy.latentHeatJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, Phase.LIQUID, 350.0), 0.0);
        assertEquals(40660.0,
                enthalpy.latentHeatJPerMol(ThermoTestFixtures.WATER, Phase.AQUEOUS, Phase.GAS, 373.15), 1.0e-9);
    }

    @Test
    void gasEnthalpyIsLiquidEnthalpyPlusLatentHeat()
    {
        for (SpeciesId species : properties.ids())
        {
            double mid = 0.5 * (properties.require(species).vaporization().validMinK()
                    + properties.require(species).vaporization().validMaxK());
            double liquid = enthalpy.molarEnthalpyJPerMol(species, Phase.LIQUID, mid, 101325.0);
            double gas = enthalpy.molarEnthalpyJPerMol(species, Phase.GAS, mid, 101325.0);
            double latent = enthalpy.latentHeatJPerMol(species, Phase.LIQUID, Phase.GAS, mid);
            assertEquals(liquid + latent, gas, 1.0e-9, species + " gas enthalpy");
        }
    }

    @Test
    void gasFormationEnthalpyAtReferenceAgreesWithKnownValues()
    {
        // Hf(gas) = Hf(liquid) + dHvap(298.15) by construction; this is an independent sanity check.
        assertEquals(-241826.0,
                enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, Phase.GAS, 298.15, 101325.0), 500.0);
        assertEquals(-235100.0,
                enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.ETHANOL, Phase.GAS, 298.15, 101325.0), 1000.0);
        assertEquals(82900.0,
                enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.BENZENE, Phase.GAS, 298.15, 101325.0), 500.0);
        assertEquals(50000.0,
                enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.TOLUENE, Phase.GAS, 298.15, 101325.0), 500.0);
    }

    @Test
    void inventoryEnthalpySumsComponents()
    {
        double expected = 2.0 * enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, 350.0, 101325.0)
                + 1.0 * enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.ETHANOL, Phase.LIQUID, 350.0, 101325.0);
        ThermoTestFixtures.TestInventory inventory = ThermoTestFixtures.inventory(Phase.LIQUID, 350.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 2.0, ThermoTestFixtures.ETHANOL, 1.0));
        assertEquals(expected, enthalpy.enthalpyJ(inventory), 1.0e-9);
    }

    @Test
    void streamEnthalpyFlowIsSumOfMolarFlowsTimesMolarEnthalpy()
    {
        double expected = 0.5 * enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, 340.0, 101325.0)
                + 2.0 * enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.ETHANOL, Phase.LIQUID, 340.0, 101325.0);
        ThermoTestFixtures.TestStream stream = ThermoTestFixtures.stream(Phase.LIQUID, 340.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 0.5, ThermoTestFixtures.ETHANOL, 2.0));
        assertEquals(expected, enthalpy.enthalpyFlowW(stream), 1.0e-9);
    }

    @Test
    void emptyInventoryAndStreamContributeZero()
    {
        assertEquals(0.0, enthalpy.enthalpyJ(
                ThermoTestFixtures.inventory(Phase.LIQUID, 300.0, 101325.0, Map.of())), 0.0);
        assertEquals(0.0, enthalpy.enthalpyFlowW(
                ThermoTestFixtures.stream(Phase.LIQUID, 300.0, 101325.0, Map.of())), 0.0);
    }

    @Test
    void outOfRangeAndMissingDataFailExplicitly()
    {
        MissingThermoDataException hotLiquid = assertThrows(MissingThermoDataException.class,
                () -> enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, 400.0, 101325.0));
        assertTrue(hotLiquid.getMessage().contains("liquid heat capacity"), hotLiquid.getMessage());

        MissingThermoDataException coldGas = assertThrows(MissingThermoDataException.class,
                () -> enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, Phase.GAS, 290.0, 101325.0));
        assertTrue(coldGas.getMessage().contains("vaporisation enthalpy"), coldGas.getMessage());
        assertTrue(coldGas.getMessage().contains("refusing to extrapolate"), coldGas.getMessage());

        MissingThermoDataException unknown = assertThrows(MissingThermoDataException.class,
                () -> enthalpy.molarEnthalpyJPerMol(new SpeciesId("unobtainium"), Phase.LIQUID, 300.0, 101325.0));
        assertTrue(unknown.getMessage().contains("unobtainium"), unknown.getMessage());

        MissingThermoDataException solid = assertThrows(MissingThermoDataException.class,
                () -> enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, Phase.SOLID, 270.0, 101325.0));
        assertTrue(solid.getMessage().contains("solid"), solid.getMessage());

        MissingThermoDataException latentRange = assertThrows(MissingThermoDataException.class,
                () -> enthalpy.latentHeatJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, Phase.GAS, 290.0));
        assertTrue(latentRange.getMessage().contains("outside the declared validity range"),
                latentRange.getMessage());

        MissingThermoDataException solidTransition = assertThrows(MissingThermoDataException.class,
                () -> enthalpy.latentHeatJPerMol(ThermoTestFixtures.WATER, Phase.SOLID, Phase.LIQUID, 273.15));
        assertTrue(solidTransition.getMessage().contains("LIQUID<->GAS"), solidTransition.getMessage());
    }

    @Test
    void invalidInputIsRejected()
    {
        assertThrows(IllegalArgumentException.class,
                () -> enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, Double.NaN, 101325.0));
        assertThrows(IllegalArgumentException.class,
                () -> enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, Phase.LIQUID, 300.0, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> enthalpy.molarEnthalpyJPerMol(null, Phase.LIQUID, 300.0, 101325.0));
        assertThrows(IllegalArgumentException.class,
                () -> enthalpy.molarEnthalpyJPerMol(ThermoTestFixtures.WATER, null, 300.0, 101325.0));

        ThermoTestFixtures.TestInventory negative = ThermoTestFixtures.inventory(Phase.LIQUID, 300.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, 1.0));
        negative.setAmount(ThermoTestFixtures.WATER, -1.0);
        assertThrows(IllegalArgumentException.class, () -> enthalpy.enthalpyJ(negative));

        ThermoTestFixtures.TestStream reversed = ThermoTestFixtures.stream(Phase.LIQUID, 300.0, 101325.0,
                Map.of(ThermoTestFixtures.WATER, -1.0));
        assertThrows(IllegalArgumentException.class, () -> enthalpy.enthalpyFlowW(reversed));
    }
}
