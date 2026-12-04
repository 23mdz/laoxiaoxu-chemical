package com.chemical.core.unitop;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.unitop.impl.TankDevice;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import org.junit.jupiter.api.Test;

import static com.chemical.core.unitop.UnitOpTestFixtures.ATM_PA;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.UnitOpTestFixtures.flows;
import static com.chemical.core.unitop.UnitOpTestFixtures.inventory;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TankDeviceTest
{
    @Test
    void fillsAtInletFlowAndAccumulatesHoldup() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 300.0, ATM_PA, flows()));
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 320.0, ATM_PA,
                flows(WATER, 0.5)));
        rig.output("out");
        TankDevice tank = new TankDevice("tank", 5.0);

        for (int step = 0; step < 10; step++) rig.evaluate(tank, 0.1);

        assertEquals(0.5, rig.holdup(WATER), 1.0e-12, "0.5 mol/s * 1 s");
        assertEquals(0.0, rig.out("out").totalMolarFlow(), 1.0e-15, "no outlet draw configured");
    }

    @Test
    void capacityAllowsAnExactFill() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 300.0, ATM_PA, flows()));
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 320.0, ATM_PA,
                flows(WATER, 1.0)));

        rig.evaluate(new TankDevice("tank", 1.0), 1.0);

        assertEquals(1.0, rig.holdup(WATER), 1.0e-12);
    }

    @Test
    void overflowIsReportedAndLeavesHoldupUnchanged()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 300.0, ATM_PA, flows(WATER, 0.25)));
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 320.0, ATM_PA,
                flows(WATER, 1.0)));
        TankDevice tank = new TankDevice("tank", 0.5);

        assertDiagnostic(UnitOpDiagnostics.TANK_OVERFLOW, () -> rig.evaluate(tank, 1.0));
        assertEquals(0.25, rig.holdup(WATER), 1.0e-15, "failed step must not commit a partial balance");
    }

    @Test
    void drainsAtRequestedOutletFlow() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 300.0, ATM_PA, flows(WATER, 1.0)));
        rig.output("out");
        rig.param("outlet_flow_mol_per_s", 2.0);

        rig.evaluate(new TankDevice("tank", 5.0), 0.1);

        assertEquals(0.8, rig.holdup(WATER), 1.0e-12, "1 mol - 2 mol/s * 0.1 s");
        assertEquals(2.0, rig.out("out").molarFlow(WATER), 1.0e-12);
    }

    @Test
    void neverDrainsBelowZero() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 300.0, ATM_PA, flows(WATER, 0.5)));
        rig.output("out");
        rig.param("outlet_flow_mol_per_s", 5.0);
        TankDevice tank = new TankDevice("tank", 5.0);

        for (int step = 0; step < 20; step++)
        {
            rig.evaluate(tank, 0.1);
            assertTrue(rig.holdup(WATER) >= 0.0, "holdup must never become negative");
        }
        assertEquals(0.0, rig.holdup(WATER), 1.0e-15);
    }

    @Test
    void strictOutletReportsInsufficientHoldupInsteadOfLimiting() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 300.0, ATM_PA, flows(WATER, 0.5)));
        rig.output("out");
        rig.param("outlet_flow_mol_per_s", 10.0);
        rig.param("strict_outlet", 1.0);
        TankDevice tank = new TankDevice("tank", 5.0);

        assertDiagnostic(UnitOpDiagnostics.TANK_INSUFFICIENT_HOLDUP, () -> rig.evaluate(tank, 0.1));
        assertEquals(0.5, rig.holdup(WATER), 1.0e-15, "failed step must not modify the holdup");
    }

    @Test
    void mixesInletTemperatureByMoles() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 300.0, ATM_PA, flows(WATER, 1.0)));
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 350.0, ATM_PA,
                flows(WATER, 1.0)));

        rig.evaluate(new TankDevice("tank", 5.0), 1.0);

        assertEquals(2.0, rig.holdup(WATER), 1.0e-12);
        assertEquals(325.0, rig.inventory.temperatureK(), 1.0e-12, "(1*300 + 1*350)/2");
    }

    @Test
    void emptyTankAdoptsInletState() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig(
                inventory(Phase.LIQUID, 300.0, ATM_PA, flows()));
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 360.0, 150_000.0,
                flows(WATER, 0.1)));

        rig.evaluate(new TankDevice("tank", 5.0), 1.0);

        assertEquals(360.0, rig.inventory.temperatureK(), 1.0e-12);
        assertEquals(150_000.0, rig.inventory.pressurePa(), 1.0e-12);
    }
}
