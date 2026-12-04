package com.chemical.core.unitop;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.HeatExchangerDevice;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import org.junit.jupiter.api.Test;

import static com.chemical.core.unitop.UnitOpTestFixtures.ATM_PA;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER_CP_J_PER_MOL_K;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertRelative;
import static com.chemical.core.unitop.UnitOpTestFixtures.enthalpyService;
import static com.chemical.core.unitop.UnitOpTestFixtures.flows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HeatExchangerDeviceTest
{
    private UnitOpTestFixtures.Rig buildRig(double hotTemperatureK, double coldTemperatureK)
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("hot_in", UnitOpTestFixtures.stream(Phase.LIQUID, hotTemperatureK, ATM_PA,
                flows(WATER, 1.0)));
        rig.input("cold_in", UnitOpTestFixtures.stream(Phase.LIQUID, coldTemperatureK, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("hot_out", "cold_out");
        return rig;
    }

    @Test
    void lmtdDutyClosesBothEnergyBalances() throws Exception
    {
        UnitOpTestFixtures.Rig rig = buildRig(353.15, 293.15);
        HeatExchangerDevice exchanger = new HeatExchangerDevice("hx", enthalpyService(), 300.0);

        rig.evaluate(exchanger, 1.0);

        ArrayMaterialStream hotOut = rig.out("hot_out");
        ArrayMaterialStream coldOut = rig.out("cold_out");
        double hotDuty = enthalpyService().enthalpyFlowW(hotOut)
                - enthalpyService().enthalpyFlowW(rig.inputs.get("hot_in"));
        double coldDuty = enthalpyService().enthalpyFlowW(coldOut)
                - enthalpyService().enthalpyFlowW(rig.inputs.get("cold_in"));

        // Counter-flow, equal heat-capacity rates: Q = UA*dT_in / (1 + UA/C) with C = 75.3 W/K.
        double expectedDuty = 300.0 * 60.0 / (1.0 + 300.0 / WATER_CP_J_PER_MOL_K);
        assertRelative(-expectedDuty, hotDuty, 1.0e-3, "hot-side duty");
        assertRelative(expectedDuty, coldDuty, 1.0e-3, "cold-side duty");
        assertEquals(0.0, hotDuty + coldDuty, 1.0e-6 * Math.abs(expectedDuty),
                "the exchanger must not create or destroy energy");
        assertTrue(hotOut.temperatureK() < 353.15, "hot stream cools down");
        assertTrue(coldOut.temperatureK() > 293.15, "cold stream heats up");
        assertTrue(hotOut.temperatureK() >= 293.15 - 1.0e-6, "hot outlet cannot cross the cold inlet");
        assertTrue(coldOut.temperatureK() <= 353.15 + 1.0e-6, "cold outlet cannot cross the hot inlet");
        assertEquals(1.0, hotOut.molarFlow(WATER), 1.0e-15);
    }

    @Test
    void fixedDutyOverridesUaAndBothOutletsFollowTheEnthalpyBalance() throws Exception
    {
        UnitOpTestFixtures.Rig rig = buildRig(353.15, 293.15);
        rig.param("duty_w", 1000.0);
        HeatExchangerDevice exchanger = new HeatExchangerDevice("hx", enthalpyService(), 300.0);

        rig.evaluate(exchanger, 1.0);

        ArrayMaterialStream hotOut = rig.out("hot_out");
        ArrayMaterialStream coldOut = rig.out("cold_out");
        assertEquals(353.15 - 1000.0 / WATER_CP_J_PER_MOL_K, hotOut.temperatureK(), 1.0e-4);
        assertEquals(293.15 + 1000.0 / WATER_CP_J_PER_MOL_K, coldOut.temperatureK(), 1.0e-4);
        double hotDuty = enthalpyService().enthalpyFlowW(hotOut)
                - enthalpyService().enthalpyFlowW(rig.inputs.get("hot_in"));
        double coldDuty = enthalpyService().enthalpyFlowW(coldOut)
                - enthalpyService().enthalpyFlowW(rig.inputs.get("cold_in"));
        assertRelative(-1000.0, hotDuty, 1.0e-9, "fixed hot duty");
        assertRelative(1000.0, coldDuty, 1.0e-9, "fixed cold duty");
    }

    @Test
    void zeroUaTransfersNoHeat() throws Exception
    {
        UnitOpTestFixtures.Rig rig = buildRig(353.15, 293.15);

        rig.evaluate(new HeatExchangerDevice("hx", enthalpyService(), 0.0), 1.0);

        assertEquals(353.15, rig.out("hot_out").temperatureK(), 1.0e-9);
        assertEquals(293.15, rig.out("cold_out").temperatureK(), 1.0e-9);
    }

    @Test
    void crossedInletTemperaturesAreReported()
    {
        UnitOpTestFixtures.Rig rig = buildRig(293.15, 353.15);

        assertDiagnostic(UnitOpDiagnostics.HX_TEMPERATURE_CROSS,
                () -> rig.evaluate(new HeatExchangerDevice("hx", enthalpyService(), 300.0), 1.0));
    }

    @Test
    void zeroFlowSideIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("hot_in", UnitOpTestFixtures.stream(Phase.LIQUID, 353.15, ATM_PA, flows()));
        rig.input("cold_in", UnitOpTestFixtures.stream(Phase.LIQUID, 293.15, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("hot_out", "cold_out");

        assertDiagnostic(UnitOpDiagnostics.HX_NO_FLOW,
                () -> rig.evaluate(new HeatExchangerDevice("hx", enthalpyService(), 300.0), 1.0));
    }

    @Test
    void missingColdInletIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("hot_in", UnitOpTestFixtures.stream(Phase.LIQUID, 353.15, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("hot_out", "cold_out");

        assertDiagnostic(UnitOpDiagnostics.MISSING_INPUT,
                () -> rig.evaluate(new HeatExchangerDevice("hx", enthalpyService(), 300.0), 1.0));
    }
}
