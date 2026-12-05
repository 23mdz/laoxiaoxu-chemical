package com.chemical.core.unitop;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.FlashDrumDevice;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import org.junit.jupiter.api.Test;

import static com.chemical.core.unitop.UnitOpTestFixtures.ATM_PA;
import static com.chemical.core.unitop.UnitOpTestFixtures.ETHANOL;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.UnitOpTestFixtures.flows;
import static com.chemical.core.unitop.UnitOpTestFixtures.vleModel;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlashDrumDeviceTest
{
    @Test
    void twoPhaseEthanolWaterClosesTheMaterialBalance() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("feed", UnitOpTestFixtures.stream(Phase.LIQUID, 363.15, ATM_PA,
                flows(ETHANOL, 0.4, WATER, 0.6)));
        rig.output("vapour", "liquid");

        rig.evaluate(new FlashDrumDevice("flash", vleModel()), 1.0);

        ArrayMaterialStream vapour = rig.out("vapour");
        ArrayMaterialStream liquid = rig.out("liquid");
        double feedTotal = 1.0;
        double vapourTotal = vapour.totalMolarFlow();
        double liquidTotal = liquid.totalMolarFlow();
        assertTrue(vapourTotal > 0.0, "a two-phase flash must produce vapour");
        assertTrue(liquidTotal > 0.0, "a two-phase flash must produce liquid");
        assertEquals(feedTotal, vapourTotal + liquidTotal, 1.0e-9, "total molar balance");
        assertEquals(0.4, vapourTotal * moleFraction(vapour, ETHANOL)
                + liquidTotal * moleFraction(liquid, ETHANOL), 1.0e-9, "ethanol balance");
        assertEquals(0.6, vapourTotal * moleFraction(vapour, WATER)
                + liquidTotal * moleFraction(liquid, WATER), 1.0e-9, "water balance");
        assertEquals(Phase.GAS, vapour.phase());
        assertEquals(Phase.LIQUID, liquid.phase());
        assertEquals(363.15, vapour.temperatureK(), 1.0e-9);
        assertEquals(ATM_PA, vapour.pressurePa(), 1.0e-9);
        // Ethanol is the more volatile component: the vapour must be richer in it.
        assertTrue(moleFraction(vapour, ETHANOL) > moleFraction(liquid, ETHANOL));
    }

    @Test
    void subcooledLiquidFeedIsRoutedToTheLiquidOutlet() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("feed", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("vapour", "liquid");

        FlashDrumDevice flash = new FlashDrumDevice("flash", vleModel());
        rig.evaluate(flash, 1.0);

        ArrayMaterialStream vapour = rig.out("vapour");
        ArrayMaterialStream liquid = rig.out("liquid");
        assertEquals(com.chemical.core.thermo.impl.SinglePhaseFlashException.State.SUBCOOLED_LIQUID,
                flash.lastSinglePhaseState(), "single-phase state is reported, not thrown");
        assertEquals(1.0, liquid.totalMolarFlow(), 1.0e-9, "all feed leaves as liquid");
        assertEquals(0.0, vapour.totalMolarFlow(), 1.0e-9, "no fabricated vapour split");
        assertEquals(Phase.LIQUID, liquid.phase());
        assertEquals(Phase.GAS, vapour.phase());
    }

    @Test
    void superheatedVapourFeedIsRoutedToTheVapourOutlet() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("feed", UnitOpTestFixtures.stream(Phase.GAS, 370.0, 50_000.0,
                flows(WATER, 1.0)));
        rig.output("vapour", "liquid");

        FlashDrumDevice flash = new FlashDrumDevice("flash", vleModel());
        rig.evaluate(flash, 1.0);

        ArrayMaterialStream vapour = rig.out("vapour");
        ArrayMaterialStream liquid = rig.out("liquid");
        assertEquals(com.chemical.core.thermo.impl.SinglePhaseFlashException.State.SUPERHEATED_VAPOUR,
                flash.lastSinglePhaseState(), "single-phase state is reported, not thrown");
        assertEquals(1.0, vapour.totalMolarFlow(), 1.0e-9, "all feed leaves as vapour");
        assertEquals(0.0, liquid.totalMolarFlow(), 1.0e-9, "no fabricated liquid split");
        assertEquals(Phase.GAS, vapour.phase());
        assertEquals(Phase.LIQUID, liquid.phase());
    }

    @Test
    void missingThermoDataIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("feed", UnitOpTestFixtures.stream(Phase.LIQUID, 363.15, ATM_PA,
                flows(new com.chemical.core.species.SpeciesApi.SpeciesId("unobtainium"), 1.0)));
        rig.output("vapour", "liquid");

        assertDiagnostic(UnitOpDiagnostics.FLASH_NOT_AVAILABLE,
                () -> rig.evaluate(new FlashDrumDevice("flash", vleModel()), 1.0));
    }

    @Test
    void zeroFeedIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("feed", UnitOpTestFixtures.stream(Phase.LIQUID, 363.15, ATM_PA, flows()));
        rig.output("vapour", "liquid");

        assertDiagnostic(UnitOpDiagnostics.FLASH_NO_FEED,
                () -> rig.evaluate(new FlashDrumDevice("flash", vleModel()), 1.0));
    }

    @Test
    void missingFeedPortIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.output("vapour", "liquid");

        assertDiagnostic(UnitOpDiagnostics.MISSING_INPUT,
                () -> rig.evaluate(new FlashDrumDevice("flash", vleModel()), 1.0));
    }

    @Test
    void temperatureParameterMovesTheFeedOutOfTheTwoPhaseRegion()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("feed", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(ETHANOL, 0.4, WATER, 0.6)));
        rig.output("vapour", "liquid");
        rig.param("temperature_k", 363.15);
        rig.param("pressure_pa", ATM_PA);

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(
                () -> rig.evaluate(new FlashDrumDevice("flash", vleModel()), 1.0));
    }

    private static double moleFraction(ArrayMaterialStream stream, com.chemical.core.species.SpeciesApi.SpeciesId species)
    {
        return stream.molarFlow(species) / stream.totalMolarFlow();
    }
}
