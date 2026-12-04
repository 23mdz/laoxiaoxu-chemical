package com.chemical.core.unitop;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.unitop.impl.CstrDevice;
import com.chemical.core.unitop.impl.CstrReactionModel;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.chemical.core.unitop.UnitOpTestFixtures.ATM_PA;
import static com.chemical.core.unitop.UnitOpTestFixtures.TEST_A;
import static com.chemical.core.unitop.UnitOpTestFixtures.TEST_B;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertRelative;
import static com.chemical.core.unitop.UnitOpTestFixtures.flows;
import static com.chemical.core.unitop.UnitOpTestFixtures.inventory;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CstrDeviceTest
{
    private static final double RATE_CONSTANT = 0.2;

    private final UnitOpTestFixtures.StubThermo thermo = new UnitOpTestFixtures.StubThermo();
    private final CstrReactionModel firstOrder = (temperatureK, holdup, dt) ->
    {
        double amountA = holdup.amount(TEST_A);
        return Map.of(TEST_A, -RATE_CONSTANT * amountA, TEST_B, RATE_CONSTANT * amountA);
    };

    private CstrDevice device()
    {
        return new CstrDevice("cstr", thermo, thermo, firstOrder);
    }

    @Test
    void firstOrderOverflowMatchesTheAnalyticDynamicResponse() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 298.15, ATM_PA, flows(TEST_A, 1.0)));
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 298.15, ATM_PA,
                flows(TEST_A, 0.5)));
        rig.output("out");
        CstrDevice reactor = device();

        double totalSeconds = 5.0;
        int steps = 500;
        for (int step = 0; step < steps; step++) rig.evaluate(reactor, totalSeconds / steps);

        // dN_A/dt = 0.5 - 0.7*N_A  =>  N_A(t) = 0.7142857 + 0.2857143*exp(-0.7*t)
        double expected = 0.5 / 0.7 + (1.0 - 0.5 / 0.7) * Math.exp(-0.7 * totalSeconds);
        assertEquals(expected, rig.holdup(TEST_A), 2.0e-4, "dynamic A holdup vs analytic solution");
        assertEquals(0.0, Math.abs(rig.holdup(TEST_A) + rig.holdup(TEST_B) - 1.0),
                1.0e-9, "constant molar holdup");
        assertEquals(0.5, rig.out("out").totalMolarFlow(), 1.0e-6, "overflow equals the feed rate");
        assertEquals(0.5 * expected, rig.out("out").molarFlow(TEST_A), 1.0e-6,
                "outlet composition equals the holdup composition");
    }

    @Test
    void firstOrderOverflowSteadyStateMatchesTheAnalyticValue() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 298.15, ATM_PA, flows(TEST_A, 1.0)));
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 298.15, ATM_PA,
                flows(TEST_A, 0.5)));
        CstrDevice reactor = device();

        for (int step = 0; step < 10_000; step++) rig.evaluate(reactor, 0.01);

        // C_A,ss = F*C_in/(F + k*V) with V = H = 1 mol -> 0.5/(0.5 + 0.2) mol
        double expected = 0.5 / 0.7;
        assertRelative(expected, rig.holdup(TEST_A), 1.0e-4, "steady-state A holdup");
        assertEquals(1.0e-9, Math.abs(rig.holdup(TEST_A) + rig.holdup(TEST_B) - 1.0), 1.0e-9);
    }

    @Test
    void overflowConservesOverAllMaterialWhenThereIsNoReaction() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 300.0, ATM_PA, flows(TEST_A, 1.0)));
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(TEST_A, 0.25)));
        rig.output("out");
        CstrReactionModel noReaction = (temperatureK, holdup, dt) -> Map.of();
        CstrDevice reactor = new CstrDevice("cstr", thermo, thermo, noReaction);

        for (int step = 0; step < 100; step++) rig.evaluate(reactor, 0.1);

        assertEquals(1.0, rig.holdup(TEST_A), 1.0e-9, "constant holdup overflow");
        assertEquals(0.25, rig.out("out").molarFlow(TEST_A), 1.0e-9);
    }

    @Test
    void adiabaticBatchReactionHeatRaisesTemperatureAndConservesEnergy() throws Exception
    {
        UnitOpTestFixtures.StubThermo exothermic = new UnitOpTestFixtures.StubThermo()
                .formationEnthalpy(TEST_B, -10_000.0);
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 298.15, ATM_PA, flows(TEST_A, 1.0)));
        rig.param("overflow", 0.0);
        CstrDevice reactor = new CstrDevice("cstr", exothermic, exothermic, firstOrder);

        double initialEnergy = exothermic.internalEnergyJ(rig.inventory);
        double totalSeconds = 1.0;
        int steps = 100;
        for (int step = 0; step < steps; step++) rig.evaluate(reactor, totalSeconds / steps);

        // Adiabatic batch: Cv*dT/dt = k*N_A*(h_A - h_B) with Cv = 100 J/K, 1 mol total.
        double expectedTemperature = 298.15 + 100.0 * (1.0 - Math.exp(-RATE_CONSTANT * totalSeconds));
        assertEquals(expectedTemperature, rig.inventory.temperatureK(), 0.02,
                "adiabatic reaction-heat temperature");
        double finalEnergy = exothermic.internalEnergyJ(rig.inventory);
        assertEquals(initialEnergy, finalEnergy, 1.0e-3, "adiabatic closed reactor conserves internal energy");
        assertTrue(rig.holdup(TEST_A) < 1.0);
        assertTrue(rig.holdup(TEST_B) > 0.0);
    }

    @Test
    void heatDutyRaisesHoldupTemperatureByQOverHeatCapacity() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 298.15, ATM_PA, flows(TEST_A, 1.0)));
        rig.param("overflow", 0.0);
        rig.param("heat_duty_w", 500.0);
        CstrReactionModel noReaction = (temperatureK, holdup, dt) -> Map.of();
        CstrDevice reactor = new CstrDevice("cstr", thermo, thermo, noReaction);

        for (int step = 0; step < 10; step++) rig.evaluate(reactor, 0.1);

        // Cv = 100 J/K, Q = 500 W for 1 s -> +5 K
        assertEquals(303.15, rig.inventory.temperatureK(), 1.0e-6);
    }

    @Test
    void emptyHoldupIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 298.15, ATM_PA, flows()));

        assertDiagnostic(UnitOpDiagnostics.CSTR_NO_HOLDUP, () -> rig.evaluate(device(), 1.0));
    }

    @Test
    void nullReactionMapIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 298.15, ATM_PA, flows(TEST_A, 1.0)));
        CstrReactionModel broken = (temperatureK, holdup, dt) -> null;
        CstrDevice reactor = new CstrDevice("cstr", thermo, thermo, broken);

        assertDiagnostic(UnitOpDiagnostics.CSTR_REACTION_FAILURE, () -> rig.evaluate(reactor, 1.0));
    }

    @Test
    void nonFiniteReactionRateIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 298.15, ATM_PA, flows(TEST_A, 1.0)));
        CstrReactionModel broken = (temperatureK, holdup, dt) ->
                Map.of(TEST_A, Double.NaN);
        CstrDevice reactor = new CstrDevice("cstr", thermo, thermo, broken);

        assertDiagnostic(UnitOpDiagnostics.CSTR_REACTION_FAILURE, () -> rig.evaluate(reactor, 1.0));
    }

    @Test
    void gasPhaseHoldupIsRejected() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.GAS, 298.15, ATM_PA, flows(TEST_A, 1.0)));

        assertDiagnostic(UnitOpDiagnostics.CSTR_UNSUPPORTED_PHASE, () -> rig.evaluate(device(), 1.0));
    }
}
