package com.chemical.core.unitop;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.MixerDevice;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import org.junit.jupiter.api.Test;

import static com.chemical.core.unitop.UnitOpTestFixtures.ATM_PA;
import static com.chemical.core.unitop.UnitOpTestFixtures.ETHANOL;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertFlowsEqual;
import static com.chemical.core.unitop.UnitOpTestFixtures.flows;
import static org.junit.jupiter.api.Assertions.assertEquals;

class MixerDeviceTest
{
    @Test
    void combinesTwoInletsWithMolarWeightedTemperatureAndMinimumPressure() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in0", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(WATER, 1.0)));
        rig.input("in1", UnitOpTestFixtures.stream(Phase.LIQUID, 350.0, 150_000.0,
                flows(ETHANOL, 1.0)));
        rig.output("out");

        rig.evaluate(new MixerDevice("mixer", 2), 1.0);

        ArrayMaterialStream out = rig.out("out");
        assertFlowsEqual(flows(WATER, 1.0, ETHANOL, 1.0), out, 1.0e-12, "mixed composition");
        assertEquals(325.0, out.temperatureK(), 1.0e-12, "mole-weighted temperature");
        assertEquals(ATM_PA, out.pressurePa(), 1.0e-12, "minimum inlet pressure");
        assertEquals(Phase.LIQUID, out.phase());
    }

    @Test
    void conservesEveryComponentAcrossThreeInlets() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in0", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(WATER, 0.5)));
        rig.input("in1", UnitOpTestFixtures.stream(Phase.LIQUID, 310.0, ATM_PA,
                flows(WATER, 0.25, ETHANOL, 0.75)));
        rig.input("in2", UnitOpTestFixtures.stream(Phase.LIQUID, 320.0, ATM_PA,
                flows(ETHANOL, 0.5)));
        rig.output("out");

        rig.evaluate(new MixerDevice("mixer", 3), 2.0);

        assertFlowsEqual(flows(WATER, 0.75, ETHANOL, 1.25), rig.out("out"), 1.0e-12,
                "three-inlet conservation");
    }

    @Test
    void unconnectedInletCountsAsZeroFlow() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in1", UnitOpTestFixtures.stream(Phase.LIQUID, 305.0, ATM_PA,
                flows(WATER, 2.0)));
        rig.output("out");

        rig.evaluate(new MixerDevice("mixer", 3), 1.0);

        ArrayMaterialStream out = rig.out("out");
        assertFlowsEqual(flows(WATER, 2.0), out, 1.0e-12, "single connected inlet");
        assertEquals(305.0, out.temperatureK(), 1.0e-12);
    }

    @Test
    void zeroFlowFallsBackToParameters() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in0", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA, flows()));
        rig.output("out");
        rig.param("outlet_temperature_k", 310.0);
        rig.param("outlet_pressure_pa", 200_000.0);

        rig.evaluate(new MixerDevice("mixer", 1), 1.0);

        ArrayMaterialStream out = rig.out("out");
        assertEquals(0.0, out.totalMolarFlow(), 1.0e-15);
        assertEquals(310.0, out.temperatureK(), 1.0e-12);
        assertEquals(200_000.0, out.pressurePa(), 1.0e-12);
    }

    @Test
    void nonFiniteTemperatureParameterIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.output("out");
        rig.param("outlet_temperature_k", Double.NaN);

        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> rig.evaluate(new MixerDevice("mixer", 1), 1.0));
    }

    @Test
    void negativeInletFlowIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.invalidInput("in0", Phase.LIQUID, 300.0, ATM_PA, flows(WATER, -1.0));
        rig.output("out");

        assertDiagnostic(UnitOpDiagnostics.NON_FINITE_INPUT,
                () -> rig.evaluate(new MixerDevice("mixer", 1), 1.0));
    }
}
