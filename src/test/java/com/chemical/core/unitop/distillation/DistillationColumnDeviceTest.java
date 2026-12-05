package com.chemical.core.unitop.distillation;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import org.junit.jupiter.api.Test;

import static com.chemical.core.unitop.distillation.DistillationTestFixtures.ETHANOL;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.PRESSURE_PA;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.WATER;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.flows;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.stream;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.syntheticBubbleTemperature;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.syntheticEnthalpy;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.syntheticVle;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Device-adapter tests: ports, parameters, failure-without-product, determinism. */
class DistillationColumnDeviceTest
{
    private static DistillationColumnDevice device()
    {
        return new DistillationColumnDevice("column-1", syntheticVle(), syntheticEnthalpy());
    }

    private static DistillationTestFixtures.Rig feedRig()
    {
        return new DistillationTestFixtures.Rig()
                .feed(flows(ETHANOL, 0.3, WATER, 0.7))
                .outputs()
                .defaults();
    }

    @Test
    void portsAreFeedDistillateBottoms()
    {
        DistillationColumnDevice device = device();
        assertEquals(3, device.ports().size());
        assertEquals(DistillationColumnDevice.PORT_FEED, device.ports().get(0).name());
        assertEquals(DistillationColumnDevice.PORT_DISTILLATE, device.ports().get(1).name());
        assertEquals(DistillationColumnDevice.PORT_BOTTOMS, device.ports().get(2).name());
    }

    @Test
    void successfulSolveWritesBothLiquidProducts() throws DeviceException
    {
        DistillationColumnDevice device = device();
        DistillationTestFixtures.Rig rig = feedRig();
        rig.evaluate(device);
        assertNotNull(device.lastResult());
        assertEquals(0.35, rig.totalOutputFlow(DistillationColumnDevice.PORT_DISTILLATE), 1e-9);
        assertEquals(0.65, rig.totalOutputFlow(DistillationColumnDevice.PORT_BOTTOMS), 1e-9);
        assertEquals(ETHANOL, device.lastResult().lightComponent());
        assertEquals(device.lastResult().distillateTemperatureK(),
                rig.output(DistillationColumnDevice.PORT_DISTILLATE).temperatureK(), 0.0);
        assertEquals(Phase.LIQUID, rig.output(DistillationColumnDevice.PORT_DISTILLATE).phase());
    }

    @Test
    void repeatedEvaluationIsDeterministic() throws DeviceException
    {
        DistillationColumnDevice device = device();
        DistillationTestFixtures.Rig rig = feedRig();
        rig.evaluate(device);
        double firstTop = rig.output(DistillationColumnDevice.PORT_DISTILLATE).molarFlow(ETHANOL);
        double firstBottom = rig.output(DistillationColumnDevice.PORT_BOTTOMS).molarFlow(ETHANOL);
        rig.evaluate(device);
        // The second solve uses the deterministic warm start, so it is not
        // bit-identical to the first (cold) solve but must agree tightly; the
        // cold-start bitwise guarantee is covered by coldSolvesAreBitwiseDeterministic.
        assertEquals(firstTop, rig.output(DistillationColumnDevice.PORT_DISTILLATE).molarFlow(ETHANOL),
                1.0e-9, "warm repeated solve");
        assertEquals(firstBottom, rig.output(DistillationColumnDevice.PORT_BOTTOMS).molarFlow(ETHANOL),
                1.0e-9, "warm repeated solve");
    }

    @Test
    void coldSolvesAreBitwiseDeterministic() throws DeviceException
    {
        DistillationColumnDevice first = device();
        DistillationColumnDevice second = device();
        DistillationTestFixtures.Rig firstRig = feedRig();
        DistillationTestFixtures.Rig secondRig = feedRig();
        firstRig.evaluate(first);
        secondRig.evaluate(second);
        for (String port : new String[] {DistillationColumnDevice.PORT_DISTILLATE,
                DistillationColumnDevice.PORT_BOTTOMS})
        {
            assertEquals(firstRig.totalOutputFlow(port), secondRig.totalOutputFlow(port), 0.0, port);
            for (SpeciesId species : firstRig.output(port).components())
                assertEquals(firstRig.output(port).molarFlow(species),
                        secondRig.output(port).molarFlow(species), 0.0, port + " " + species);
            assertEquals(firstRig.output(port).temperatureK(), secondRig.output(port).temperatureK(), 0.0);
        }
    }

    @Test
    void missingFeedFailsWithDistNoFeedAndWritesNothing()
    {
        DistillationColumnDevice device = device();
        DistillationTestFixtures.Rig rig = new DistillationTestFixtures.Rig().outputs().defaults();
        assertDiagnostic(DistillationDiagnostics.DIST_NO_FEED, () -> rig.evaluate(device));
        assertTrue(rig.outputsEmpty());
        assertNull(device.lastResult());
    }

    @Test
    void missingDistillateFlowIsRejectedBecauseThereIsNoHiddenSeparationRatio()
    {
        DistillationColumnDevice device = device();
        DistillationTestFixtures.Rig rig = new DistillationTestFixtures.Rig()
                .feed(flows(ETHANOL, 0.3, WATER, 0.7))
                .outputs()
                .parameter(DistillationColumnDevice.PARAMETER_STAGE_COUNT, 10)
                .parameter(DistillationColumnDevice.PARAMETER_FEED_STAGE, 5)
                .parameter(DistillationColumnDevice.PARAMETER_REFLUX_RATIO, 2.0)
                .parameter(DistillationColumnDevice.PARAMETER_PRESSURE, PRESSURE_PA);
        assertDiagnostic(DistillationDiagnostics.DIST_INVALID_INPUT, () -> rig.evaluate(device));
    }

    @Test
    void unsupportedModesFailExplicitly()
    {
        assertUnsupported(DistillationColumnDevice.PARAMETER_CMO, 0.0);
        assertUnsupported(DistillationColumnDevice.PARAMETER_CONDENSER_TOTAL, 0.0);
        assertUnsupported(DistillationColumnDevice.PARAMETER_REBOILER_PARTIAL, 0.0);
        assertUnsupported(DistillationColumnDevice.PARAMETER_ALLOW_IDEAL_FALLBACK, 1.0);
    }

    @Test
    void overSpecifiedProblemIsRejected()
    {
        DistillationColumnDevice device = device();
        DistillationTestFixtures.Rig rig = feedRig().parameter("bottoms_flow", 0.65);
        assertDiagnostic(DistillationDiagnostics.DIST_OVERSPECIFIED, () -> rig.evaluate(device));
    }

    @Test
    void dryRefluxFailsAndLeavesProductsEmpty()
    {
        DistillationColumnDevice device = device();
        DistillationTestFixtures.Rig rig = feedRig()
                .parameter(DistillationColumnDevice.PARAMETER_REFLUX_RATIO, 0.0);
        assertDiagnostic(DistillationDiagnostics.DIST_DRY_STAGE, () -> rig.evaluate(device));
        assertTrue(rig.outputsEmpty());
    }

    @Test
    void gaseousFeedIsRejected()
    {
        DistillationColumnDevice device = device();
        DistillationTestFixtures.Rig rig = new DistillationTestFixtures.Rig()
                .feed(stream(Phase.GAS, syntheticBubbleTemperature(0.3), PRESSURE_PA,
                        flows(ETHANOL, 0.3, WATER, 0.7)))
                .outputs()
                .defaults();
        assertDiagnostic(DistillationDiagnostics.DIST_INVALID_INPUT, () -> rig.evaluate(device));
    }

    @Test
    void nonIntegerStageCountIsRejected()
    {
        DistillationColumnDevice device = device();
        DistillationTestFixtures.Rig rig = feedRig()
                .parameter(DistillationColumnDevice.PARAMETER_STAGE_COUNT, 10.5);
        assertDiagnostic(DistillationDiagnostics.DIST_INVALID_INPUT, () -> rig.evaluate(device));
    }

    @Test
    void activityFitRangeProducesCompositionExtrapolationWarning() throws DeviceException
    {
        DistillationColumnDevice device = device();
        DistillationTestFixtures.Rig rig = feedRig()
                .parameter(DistillationColumnDevice.PARAMETER_ACTIVITY_FIT_MIN, 0.2)
                .parameter(DistillationColumnDevice.PARAMETER_ACTIVITY_FIT_MAX, 0.6);
        rig.evaluate(device);
        assertNotNull(device.lastResult());
        assertTrue(device.lastResult().compositionExtrapolation());
    }

    private static void assertUnsupported(String parameter, double value)
    {
        DistillationColumnDevice device = device();
        DistillationTestFixtures.Rig rig = feedRig().parameter(parameter, value);
        assertDiagnostic(DistillationDiagnostics.DIST_UNSUPPORTED_MODE, () -> rig.evaluate(device));

    }
}
