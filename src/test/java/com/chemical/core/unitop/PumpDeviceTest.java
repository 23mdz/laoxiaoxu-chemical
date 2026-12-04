package com.chemical.core.unitop;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.PumpDevice;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import org.junit.jupiter.api.Test;

import static com.chemical.core.unitop.UnitOpTestFixtures.ATM_PA;
import static com.chemical.core.unitop.UnitOpTestFixtures.ETHANOL;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertFlowsEqual;
import static com.chemical.core.unitop.UnitOpTestFixtures.flows;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PumpDeviceTest
{
    @Test
    void passesThroughCompositionAndAddsHeadPressure() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 305.0, ATM_PA,
                flows(WATER, 2.0, ETHANOL, 0.5)));
        rig.output("out");

        rig.evaluate(new PumpDevice("pump", 50_000.0), 1.0);

        ArrayMaterialStream out = rig.out("out");
        assertFlowsEqual(flows(WATER, 2.0, ETHANOL, 0.5), out, 1.0e-15, "pump pass-through");
        assertEquals(ATM_PA + 50_000.0, out.pressurePa(), 1.0e-9);
        assertEquals(305.0, out.temperatureK(), 1.0e-15);
    }

    @Test
    void explicitOutletPressureOverridesHead() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 305.0, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("out");
        rig.param("outlet_pressure_pa", 400_000.0);

        rig.evaluate(new PumpDevice("pump", 50_000.0), 1.0);

        assertEquals(400_000.0, rig.out("out").pressurePa(), 1.0e-9);
    }

    @Test
    void dryRunIsReportedForZeroSuctionFlow()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA, flows()));
        rig.output("out");

        assertDiagnostic(UnitOpDiagnostics.PUMP_DRY_RUN,
                () -> rig.evaluate(new PumpDevice("pump", 20_000.0), 1.0));
    }

    @Test
    void overpressureIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("out");
        rig.param("max_discharge_pressure_pa", 200_000.0);

        assertDiagnostic(UnitOpDiagnostics.PUMP_OVERPRESSURE,
                () -> rig.evaluate(new PumpDevice("pump", 150_000.0), 1.0));
    }

    @Test
    void missingSuctionIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.output("out");

        assertDiagnostic(UnitOpDiagnostics.MISSING_INPUT,
                () -> rig.evaluate(new PumpDevice("pump", 20_000.0), 1.0));
    }

    @Test
    void stoppedPumpProducesNoFlow() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("out");
        rig.param("running", 0.0);

        rig.evaluate(new PumpDevice("pump", 20_000.0), 1.0);

        assertEquals(0.0, rig.out("out").totalMolarFlow(), 1.0e-15);
    }
}
