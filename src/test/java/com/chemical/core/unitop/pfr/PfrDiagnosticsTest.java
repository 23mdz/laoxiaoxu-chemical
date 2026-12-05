package com.chemical.core.unitop.pfr;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.unitop.impl.CstrReactionModel;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.chemical.core.unitop.pfr.PfrTestFixtures.A;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.ATM_PA;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.B;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.Rig;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.StubThermo;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.firstOrder;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.flows;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.inventory;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.stream;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Structured diagnostics: every failure mode of the PFR must be reported, never silent. */
class PfrDiagnosticsTest
{
    private static final double HOLDUP_MOL = 5.0;
    private static final double FEED_A = 1.0;
    private static final double TEMPERATURE_K = 300.0;

    private final StubThermo thermo = new StubThermo();

    private Rig rig(int segments)
    {
        Rig rig = new Rig(inventory(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, HOLDUP_MOL)));
        rig.input("in", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, FEED_A)));
        rig.output("out");
        rig.param(PfrDevice.PARAMETER_SEGMENT_COUNT, segments);
        return rig;
    }

    private PfrDevice device(CstrReactionModel model)
    {
        return new PfrDevice("pfr", thermo, thermo, model);
    }

    @Test
    void constructorRejectsSegmentCountsOutsideTheSupportedRange()
    {
        assertThrows(IllegalArgumentException.class,
                () -> new PfrDevice("pfr", 0, thermo, thermo, firstOrder(0.2)));
        assertThrows(IllegalArgumentException.class,
                () -> new PfrDevice("pfr", 101, thermo, thermo, firstOrder(0.2)));
    }

    @Test
    void segmentCountParameterMustBeAnIntegerWithinRange()
    {
        for (double value : new double[]{0.0, 101.0, 2.5})
        {
            Rig rig = rig(20);
            rig.param(PfrDevice.PARAMETER_SEGMENT_COUNT, value);
            assertDiagnostic(PfrDiagnostics.PFR_INVALID_SEGMENT_COUNT,
                    () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
        }
    }

    @Test
    void missingFeedIsReported()
    {
        Rig rig = new Rig(inventory(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, HOLDUP_MOL)));
        assertDiagnostic(PfrDiagnostics.PFR_NO_FLOW, () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void zeroFeedFlowIsReported()
    {
        Rig rig = new Rig(inventory(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, HOLDUP_MOL)));
        rig.input("in", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows()));
        assertDiagnostic(PfrDiagnostics.PFR_NO_FLOW, () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void minimumFlowThresholdIsReported()
    {
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_MINIMUM_FLOW, 2.0);
        assertDiagnostic(PfrDiagnostics.PFR_NO_FLOW, () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void emptyHoldupIsReported()
    {
        Rig rig = new Rig(inventory(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows()));
        rig.input("in", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, FEED_A)));
        assertDiagnostic(PfrDiagnostics.PFR_NO_HOLDUP, () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void gasPhaseHoldupIsReported()
    {
        Rig rig = new Rig(inventory(Phase.GAS, TEMPERATURE_K, ATM_PA, flows(A, HOLDUP_MOL)));
        rig.input("in", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, FEED_A)));
        assertDiagnostic(PfrDiagnostics.PFR_UNSUPPORTED_PHASE,
                () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void gasFeedIsReported()
    {
        Rig rig = new Rig(inventory(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, HOLDUP_MOL)));
        rig.input("in", stream(Phase.GAS, TEMPERATURE_K, ATM_PA, flows(A, FEED_A)));
        assertDiagnostic(PfrDiagnostics.PFR_UNSUPPORTED_PHASE,
                () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void nullRateMapIsReported()
    {
        CstrReactionModel broken = (temperatureK, holdup, dtSeconds) -> null;
        Rig rig = rig(20);
        assertDiagnostic(PfrDiagnostics.PFR_REACTION_FAILURE, () -> rig.evaluate(device(broken), 0.5));
    }

    @Test
    void nonFiniteRateIsReported()
    {
        CstrReactionModel broken = (temperatureK, holdup, dtSeconds) -> Map.of(A, Double.NaN);
        Rig rig = rig(20);
        assertDiagnostic(PfrDiagnostics.PFR_REACTION_FAILURE, () -> rig.evaluate(device(broken), 0.5));
    }

    @Test
    void throwingReactionModelIsReported()
    {
        CstrReactionModel broken = (temperatureK, holdup, dtSeconds) ->
        {
            throw new IllegalStateException("boom");
        };
        Rig rig = rig(20);
        assertDiagnostic(PfrDiagnostics.PFR_REACTION_FAILURE, () -> rig.evaluate(device(broken), 0.5));
    }

    @Test
    void nonConvergenceIsReported()
    {
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_MAX_ITERATIONS, 1.0);
        rig.param(PfrDevice.PARAMETER_TOLERANCE, 1.0e-12);
        assertDiagnostic(PfrDiagnostics.PFR_NOT_CONVERGED, () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void residenceTimeLimitIsReported()
    {
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_MAX_RESIDENCE_TIME, 1.0);
        assertDiagnostic(PfrDiagnostics.PFR_RESIDENCE_TIME_OUT_OF_RANGE,
                () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void adiabaticTemperatureBeyondTheConfiguredBoundIsReported()
    {
        StubThermo adiabaticThermo = new StubThermo().formationEnthalpy(B, -10_000.0);
        PfrDevice device = new PfrDevice("pfr", adiabaticThermo, adiabaticThermo, firstOrder(0.2));
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_MAXIMUM_TEMPERATURE, 340.0);
        assertDiagnostic(PfrDiagnostics.PFR_TEMPERATURE_OUT_OF_RANGE, () -> rig.evaluate(device, 0.5));
    }

    @Test
    void isothermalSetpointAndHeatDutyAreMutuallyExclusive()
    {
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_TEMPERATURE, TEMPERATURE_K);
        rig.param(PfrDevice.PARAMETER_HEAT_DUTY, 100.0);
        assertDiagnostic(PfrDiagnostics.PFR_INCONSISTENT_PARAMETERS,
                () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void isothermalSetpointOutsideTheConfiguredBoundsIsReported()
    {
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_TEMPERATURE, TEMPERATURE_K);
        rig.param(PfrDevice.PARAMETER_MINIMUM_TEMPERATURE, 350.0);
        assertDiagnostic(PfrDiagnostics.PFR_TEMPERATURE_OUT_OF_RANGE,
                () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void outletPressureAfterTheConfiguredDropMustStayPositive()
    {
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_PRESSURE_DROP, 200_000.0);
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void nonPositivePressureParameterIsRejected()
    {
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_PRESSURE, 0.0);
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void invertedTemperatureBoundsAreRejected()
    {
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_MINIMUM_TEMPERATURE, 400.0);
        rig.param(PfrDevice.PARAMETER_MAXIMUM_TEMPERATURE, 300.0);
        assertDiagnostic(UnitOpDiagnostics.INVALID_PARAMETER,
                () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }

    @Test
    void negativeFeedFlowIsReported()
    {
        Rig rig = new Rig(inventory(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, HOLDUP_MOL)));
        rig.output("out");
        rig.param(PfrDevice.PARAMETER_SEGMENT_COUNT, 20);
        rig.invalidInput("in", Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, -1.0));
        assertDiagnostic(UnitOpDiagnostics.NON_FINITE_INPUT,
                () -> rig.evaluate(device(firstOrder(0.2)), 0.5));
    }
}
