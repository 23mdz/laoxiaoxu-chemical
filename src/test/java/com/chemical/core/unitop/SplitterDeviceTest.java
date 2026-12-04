package com.chemical.core.unitop;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.SplitterDevice;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import org.junit.jupiter.api.Test;

import static com.chemical.core.unitop.UnitOpTestFixtures.ATM_PA;
import static com.chemical.core.unitop.UnitOpTestFixtures.ETHANOL;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertFlowsEqual;
import static com.chemical.core.unitop.UnitOpTestFixtures.flows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SplitterDeviceTest
{
    @Test
    void splitsIntoTwoEqualPartsConservingMass() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 320.0, 120_000.0,
                flows(WATER, 1.5, ETHANOL, 0.5)));
        rig.output("out0", "out1");

        rig.evaluate(new SplitterDevice("splitter", 2), 1.0);

        ArrayMaterialStream first = rig.out("out0");
        ArrayMaterialStream second = rig.out("out1");
        assertFlowsEqual(flows(WATER, 0.75, ETHANOL, 0.25), first, 1.0e-15, "first half");
        assertFlowsEqual(flows(WATER, 0.75, ETHANOL, 0.25), second, 1.0e-15, "second half");
        assertEquals(320.0, first.temperatureK(), 1.0e-15);
        assertEquals(120_000.0, first.pressurePa(), 1.0e-15);
        assertEquals(Phase.LIQUID, second.phase());
    }

    @Test
    void supportsThreeConfiguredFractions() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(WATER, 2.0)));
        rig.output("out0", "out1", "out2");

        rig.evaluate(new SplitterDevice("splitter", 0.2, 0.3, 0.5), 1.0);

        assertEquals(0.4, rig.out("out0").molarFlow(WATER), 1.0e-15);
        assertEquals(0.6, rig.out("out1").molarFlow(WATER), 1.0e-15);
        assertEquals(1.0, rig.out("out2").molarFlow(WATER), 1.0e-15);
        double total = rig.out("out0").molarFlow(WATER) + rig.out("out1").molarFlow(WATER)
                + rig.out("out2").molarFlow(WATER);
        assertEquals(2.0, total, 1.0e-15, "overall mass conservation");
    }

    @Test
    void runtimeValvePositionOverridesDefaultFractions() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("out0", "out1");
        rig.param("fraction_0", 0.25);
        rig.param("fraction_1", 0.75);

        rig.evaluate(new SplitterDevice("splitter"), 1.0);

        assertEquals(0.25, rig.out("out0").molarFlow(WATER), 1.0e-15);
        assertEquals(0.75, rig.out("out1").molarFlow(WATER), 1.0e-15);
    }

    @Test
    void nonConservingRuntimeFractionsAreReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("out0", "out1");
        rig.param("fraction_0", 0.8);

        assertDiagnostic(UnitOpDiagnostics.SPLIT_NOT_CONSERVED,
                () -> rig.evaluate(new SplitterDevice("splitter"), 1.0));
    }

    @Test
    void outOfRangeRuntimeFractionIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("out0", "out1");
        rig.param("fraction_0", 1.5);
        rig.param("fraction_1", -0.5);

        assertDiagnostic(UnitOpDiagnostics.INVALID_SPLIT_FRACTION,
                () -> rig.evaluate(new SplitterDevice("splitter"), 1.0));
    }

    @Test
    void constructorRejectsNonConservingFractions()
    {
        assertThrows(IllegalArgumentException.class, () -> new SplitterDevice("splitter", 0.4, 0.4));
        assertThrows(IllegalArgumentException.class, () -> new SplitterDevice("splitter", 0.5, -0.5));
        assertThrows(IllegalArgumentException.class, () -> new SplitterDevice("splitter", 1.2, -0.2));
    }

    @Test
    void missingInletIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.output("out0", "out1");

        assertDiagnostic(UnitOpDiagnostics.MISSING_INPUT,
                () -> rig.evaluate(new SplitterDevice("splitter"), 1.0));
    }
}
