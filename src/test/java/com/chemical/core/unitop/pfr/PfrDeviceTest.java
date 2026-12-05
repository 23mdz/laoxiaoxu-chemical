package com.chemical.core.unitop.pfr;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.thermo.impl.IdealEnergyBalanceModel;
import com.chemical.core.thermo.impl.IdealEnthalpyService;
import com.chemical.core.thermo.impl.ThermoProperties;
import com.chemical.core.unitop.impl.CstrReactionModel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.Locale;

import static com.chemical.core.unitop.pfr.PfrTestFixtures.A;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.ATM_PA;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.B;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.GAS_CONSTANT;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.Rig;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.StubThermo;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.WATER;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.analyticPfrConversion;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.arrhenius;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.conversionOf;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.firstOrder;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.firstOrderToTwoB;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.flows;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.inventory;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.noReaction;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.seriesCstrConversion;
import static com.chemical.core.unitop.pfr.PfrTestFixtures.stream;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behavioural tests for the series-of-CSTR PFR model.
 *
 * <p>Reference case: first-order {@code A -> B}, feed 1 mol/s of A, holdup 5 mol
 * so the residence time is 5 s, rate constant 0.2 s^-1 ({@code k*tau = 1}).
 * The N-segment steady conversion is
 * {@code X_N = 1 - (1 + k*tau/N)^(-N)} and the ideal PFR limit is
 * {@code X_inf = 1 - exp(-k*tau)}; the device must reproduce the former exactly
 * and converge to the latter as N grows.</p>
 */
class PfrDeviceTest
{
    private static final double HOLDUP_MOL = 5.0;
    private static final double FEED_A = 1.0;
    private static final double RATE = 0.2;
    private static final double TEMPERATURE_K = 300.0;
    private static final double RESIDENCE_TIME_S = HOLDUP_MOL / FEED_A;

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
    void firstOrderConversionMatchesTheAnalyticSeriesOfCstr() throws Exception
    {
        Rig rig = rig(20);
        rig.evaluate(device(firstOrder(RATE)), 0.5);

        double expected = seriesCstrConversion(RATE, RESIDENCE_TIME_S, 20);
        assertEquals(expected, conversionOf(rig.out("out"), FEED_A), 1.0e-7,
                "steady conversion of 20 equal CSTRs in series");
        assertEquals(FEED_A, rig.out("out").totalMolarFlow(), 1.0e-9,
                "an equimolar reaction keeps the total molar flow");
    }

    @Test
    void singleSegmentIsExactlyOneAnalyticCstr() throws Exception
    {
        PfrDevice device = new PfrDevice("pfr", 1, thermo, thermo, firstOrder(RATE));
        Rig rig = rig(1);
        rig.evaluate(device, 0.5);

        double expected = RATE * RESIDENCE_TIME_S / (1.0 + RATE * RESIDENCE_TIME_S);
        assertEquals(expected, conversionOf(rig.out("out"), FEED_A), 1.0e-9,
                "N = 1 is the single-CSTR limit k*tau/(1+k*tau)");
        assertEquals(expected, seriesCstrConversion(RATE, RESIDENCE_TIME_S, 1), 1.0e-15);
    }

    @ParameterizedTest(name = "segments = {0}")
    @ValueSource(ints = {1, 2, 5, 10, 20, 50, 100})
    void everySegmentCountMatchesTheSeriesFormula(int segments) throws Exception
    {
        PfrDevice device = new PfrDevice("pfr", segments, thermo, thermo, firstOrder(RATE));
        Rig rig = rig(segments);
        rig.evaluate(device, 0.5);

        assertEquals(seriesCstrConversion(RATE, RESIDENCE_TIME_S, segments),
                conversionOf(rig.out("out"), FEED_A), 1.0e-7,
                "steady conversion for " + segments + " segments");
        assertEquals(segments, device.segmentCount(), "reported segment count");
    }

    @Test
    void runtimeSegmentCountOverridesTheConstructorDefault() throws Exception
    {
        PfrDevice device = new PfrDevice("pfr", 20, thermo, thermo, firstOrder(RATE));
        Rig rig = rig(5);
        rig.evaluate(device, 0.5);

        assertEquals(5, device.segmentCount(), "the runtime parameter wins over the constructor default");
        assertEquals(seriesCstrConversion(RATE, RESIDENCE_TIME_S, 5),
                conversionOf(rig.out("out"), FEED_A), 1.0e-7, "5-segment steady conversion");
        assertEquals(5, device.lastResult().orElseThrow().segmentCount());
    }

    @Test
    void conversionConvergesToTheAnalyticPfrWithMoreSegments() throws Exception
    {
        int[] counts = {5, 10, 20, 50, 100};
        double analytic = analyticPfrConversion(RATE, RESIDENCE_TIME_S);
        double[] errors = new double[counts.length];
        StringBuilder table = new StringBuilder("N-segment convergence (k*tau = 1):");
        for (int index = 0; index < counts.length; index++)
        {
            PfrDevice device = new PfrDevice("pfr", counts[index], thermo, thermo, firstOrder(RATE));
            Rig rig = rig(counts[index]);
            rig.evaluate(device, 0.5);
            double conversion = conversionOf(rig.out("out"), FEED_A);
            errors[index] = Math.abs(conversion - analytic);
            table.append(String.format(Locale.ROOT, "%n  N=%-3d X=%.8f  |X-X_pfr|=%.4e",
                    counts[index], conversion, errors[index]));
        }
        for (int index = 1; index < errors.length; index++)
        {
            assertTrue(errors[index] < errors[index - 1],
                    "error must fall monotonically with N: " + table);
        }
        assertTrue(errors[errors.length - 1] < 5.0e-3,
                "100 segments must be within 0.5% of the ideal PFR: " + table);
        assertTrue(errors[errors.length - 1] / analytic < 5.0e-3,
                "100 segments must be within 0.5% relative of the ideal PFR: " + table);
        double ratio = errors[3] / errors[4];
        assertTrue(ratio > 1.7 && ratio < 2.3,
                "the series model is first order in 1/N; err(50)/err(100) = " + ratio + table);
    }

    @ParameterizedTest(name = "k = {0} s^-1")
    @ValueSource(doubles = {0.02, 0.1, 0.5, 2.0})
    void parameterisedFirstOrderRateMatchesTheSeriesFormula(double rateConstant) throws Exception
    {
        Rig rig = rig(20);
        rig.evaluate(device(firstOrder(rateConstant)), 0.5);

        assertEquals(seriesCstrConversion(rateConstant, RESIDENCE_TIME_S, 20),
                conversionOf(rig.out("out"), FEED_A), 1.0e-6,
                "steady conversion for k = " + rateConstant + " s^-1");
    }

    @Test
    void arrheniusRateSeesThePerSegmentTemperature() throws Exception
    {
        StubThermo adiabaticThermo = new StubThermo().formationEnthalpy(B, -10_000.0);
        double preExponential = 2.0e5;
        double activation = 40_000.0;
        PfrDevice device = new PfrDevice("pfr", adiabaticThermo, adiabaticThermo,
                arrhenius(preExponential, activation));
        Rig rig = rig(20);
        rig.evaluate(device, 0.5);

        double conversion = conversionOf(rig.out("out"), FEED_A);
        double outletTemperature = device.outletTemperatureK();
        double rateAtInlet = preExponential * Math.exp(-activation / (GAS_CONSTANT * TEMPERATURE_K));
        double rateAtOutlet = preExponential * Math.exp(-activation / (GAS_CONSTANT * outletTemperature));
        double conversionAtInlet = seriesCstrConversion(rateAtInlet, RESIDENCE_TIME_S, 20);
        double conversionAtOutlet = seriesCstrConversion(rateAtOutlet, RESIDENCE_TIME_S, 20);

        assertTrue(outletTemperature > TEMPERATURE_K,
                "exothermic reaction heat must raise the outlet temperature, got " + outletTemperature + " K");
        assertTrue(conversion > conversionAtInlet + 1.0e-3,
                "the reactor must be faster than an isothermal reactor at the inlet temperature: device "
                        + conversion + " vs " + conversionAtInlet);
        assertTrue(conversion < conversionAtOutlet,
                "the reactor cannot be faster than an isothermal reactor at the outlet temperature: device "
                        + conversion + " vs " + conversionAtOutlet);

        PfrResult result = device.lastResult().orElseThrow();
        assertFalse(result.isothermal());
        for (int segment = 1; segment < result.segmentCount(); segment++)
        {
            assertTrue(result.segment(segment).temperatureK()
                            >= result.segment(segment - 1).temperatureK() - 1.0e-9,
                    "adiabatic segment temperatures must not fall: segment " + segment);
        }
        assertEquals(result.inletEnthalpyW(), result.outletEnthalpyW(), 1.0e-4,
                "adiabatic steady energy balance closes");
    }

    @Test
    void adiabaticReactionHeatClosesTheEnergyBalanceAndLiftsTheOutletTemperature() throws Exception
    {
        StubThermo adiabaticThermo = new StubThermo().formationEnthalpy(B, -10_000.0);
        PfrDevice device = new PfrDevice("pfr", adiabaticThermo, adiabaticThermo, firstOrder(RATE));
        Rig rig = rig(20);
        rig.evaluate(device, 0.5);

        double conversion = conversionOf(rig.out("out"), FEED_A);
        // Cv = 1 mol/s * 100 J/(mol*K) = 100 W/K; dH = 10 kJ/mol -> dT = 1000*conversion K/10
        double expectedTemperature = TEMPERATURE_K + 100.0 * conversion;
        assertEquals(expectedTemperature, device.outletTemperatureK(), 1.0e-4,
                "adiabatic heat-up from the reaction enthalpy");

        PfrResult result = device.lastResult().orElseThrow();
        assertFalse(result.isothermal());
        assertEquals(result.inletEnthalpyW(), result.outletEnthalpyW(), 1.0e-4,
                "adiabatic energy balance closes over the whole cascade");
        assertTrue(conversion > 0.5 && conversion < 0.7,
                "expected a first-order conversion near 1-e^-1, got " + conversion);
    }

    @Test
    void heatDutyRaisesTheOutletTemperatureByDutyOverTheHeatCapacityFlow() throws Exception
    {
        PfrDevice device = device(noReaction());
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_HEAT_DUTY, 500.0);
        rig.evaluate(device, 0.5);

        // F*Cp = 1 mol/s * 100 J/(mol*K) = 100 W/K -> +5 K for 500 W
        assertEquals(305.0, device.outletTemperatureK(), 1.0e-6, "duty / heat-capacity flow");
        PfrResult result = device.lastResult().orElseThrow();
        assertEquals(500.0, result.outletEnthalpyW() - result.inletEnthalpyW(), 1.0e-6,
                "steady energy balance: outlet - inlet = duty");
        assertEquals(FEED_A, rig.out("out").molarFlow(A), 1.0e-12, "no reaction consumes A");
    }

    @Test
    void isothermalSetpointHoldsTheTemperatureAndReportsTheImpliedUtilityDuty() throws Exception
    {
        StubThermo adiabaticThermo = new StubThermo().formationEnthalpy(B, -10_000.0);
        PfrDevice device = new PfrDevice("pfr", adiabaticThermo, adiabaticThermo, firstOrder(RATE));
        Rig rig = rig(20);
        rig.param(PfrDevice.PARAMETER_TEMPERATURE, 320.0);
        rig.evaluate(device, 0.5);

        assertEquals(320.0, device.outletTemperatureK(), 1.0e-12, "isothermal setpoint");
        PfrResult result = device.lastResult().orElseThrow();
        assertTrue(result.isothermal());
        assertEquals(0.0, result.externalDutyW(), 1.0e-15);
        assertEquals(seriesCstrConversion(RATE, RESIDENCE_TIME_S, 20),
                conversionOf(rig.out("out"), FEED_A), 1.0e-7,
                "a constant rate constant is independent of the holdup temperature");
        assertEquals(result.inletEnthalpyW() + result.impliedUtilityDutyW(), result.outletEnthalpyW(), 1.0e-9,
                "the implied utility duty closes the energy balance");
        assertTrue(result.impliedUtilityDutyW() < 0.0,
                "an exothermic reactor at 320 K must reject heat, implied duty "
                        + result.impliedUtilityDutyW() + " W");
    }

    @Test
    void bundledThermodynamicsClosesTheWaterHeatingEnergyBalance() throws Exception
    {
        ThermoProperties properties = ThermoProperties.loadBundled();
        IdealEnthalpyService enthalpy = new IdealEnthalpyService(properties);
        IdealEnergyBalanceModel energyBalance = new IdealEnergyBalanceModel(properties);
        PfrDevice device = new PfrDevice("pfr", enthalpy, energyBalance, noReaction());

        Rig rig = new Rig(inventory(Phase.LIQUID, 300.0, ATM_PA, flows(WATER, HOLDUP_MOL)));
        rig.input("in", stream(Phase.LIQUID, 300.0, ATM_PA, flows(WATER, 1.0)));
        rig.output("out");
        rig.param(PfrDevice.PARAMETER_SEGMENT_COUNT, 20);
        rig.param(PfrDevice.PARAMETER_HEAT_DUTY, 1_000.0);
        rig.evaluate(device, 0.5);

        double inlet = enthalpy.molarEnthalpyJPerMol(WATER, Phase.LIQUID, 300.0, ATM_PA);
        double outlet = enthalpy.molarEnthalpyJPerMol(WATER, Phase.LIQUID, device.outletTemperatureK(), ATM_PA);
        assertEquals(1_000.0, outlet - inlet, 1.0e-3, "1 mol/s of water absorbs 1000 W");
        // liquid water Cp is 75.3 J/(mol*K) in the bundled dataset
        assertEquals(300.0 + 1_000.0 / 75.3, device.outletTemperatureK(), 1.0e-2,
                "outlet temperature from the bundled water heat capacity");
        assertEquals(1.0, rig.out("out").molarFlow(WATER), 1.0e-12);
        assertTrue(device.outletTemperatureK() > 300.0 && device.outletTemperatureK() < 373.15,
                "the heating stays inside the declared liquid-water validity range");
    }

    @Test
    void residenceTimePressureAndSegmentProfileAreExposed() throws Exception
    {
        PfrDevice device = device(firstOrder(RATE));
        Rig rig = rig(20);
        rig.evaluate(device, 0.5);

        assertEquals(20, device.segmentCount());
        assertEquals(20, device.defaultSegmentCount());
        assertEquals(RESIDENCE_TIME_S, device.residenceTimeSeconds(), 1.0e-12);
        assertEquals(ATM_PA, device.pressurePa(), 1.0e-9);
        assertEquals(FEED_A, device.inletTotalMolarFlowPerSecond(), 1.0e-12);
        assertEquals(FEED_A, device.outletTotalMolarFlowPerSecond(), 1.0e-9);
        // adiabatic mode with zero reaction enthalpy holds the feed temperature
        assertEquals(TEMPERATURE_K, device.outletTemperatureK(), 1.0e-9);
        assertFalse(device.isothermal());

        PfrResult result = device.lastResult().orElseThrow();
        assertEquals(20, result.segmentCount());
        assertEquals(RESIDENCE_TIME_S, result.residenceTimeSeconds(), 1.0e-12);
        assertEquals(ATM_PA, result.pressurePa(), 1.0e-9);
        for (int segment = 0; segment < result.segmentCount(); segment++)
        {
            assertEquals(HOLDUP_MOL / 20.0, result.segment(segment).holdupMol(), 1.0e-12,
                    "equal segment holdup, segment " + segment);
            assertEquals(TEMPERATURE_K, result.segment(segment).temperatureK(), 1.0e-9);
            assertEquals(FEED_A, result.segment(segment).totalMolarFlowPerSecond(), 1.0e-9);
        }
        assertEquals(result.inletEnthalpyW(), result.outletEnthalpyW(), 1.0e-6,
                "adiabatic zero-enthalpy reaction balances energy");

        MaterialStream inlet = device.lastInlet().orElseThrow();
        MaterialStream outlet = device.lastOutlet().orElseThrow();
        assertEquals(FEED_A, inlet.molarFlow(A), 1.0e-12);
        assertEquals(TEMPERATURE_K, inlet.temperatureK(), 1.0e-12);
        assertEquals(FEED_A, outlet.totalMolarFlow(), 1.0e-9);
        assertEquals(rig.out("out").molarFlow(A), outlet.molarFlow(A), 1.0e-9,
                "the last segment flow is the device outlet");
    }

    @Test
    void holdupStaysConstantAndReflectsTheLumpedSegmentState() throws Exception
    {
        PfrDevice device = device(firstOrder(RATE));
        Rig rig = rig(20);
        double initialHoldup = rig.inventory.totalAmount();
        rig.evaluate(device, 0.5);

        assertEquals(initialHoldup, rig.inventory.totalAmount(), 1.0e-9,
                "the lumped segment holdup keeps the total amount constant");
        assertEquals(HOLDUP_MOL, rig.holdup(A) + rig.holdup(B), 1.0e-9,
                "the lumped holdup is the sum of the equal segment holdups");
        assertTrue(rig.holdup(B) > 0.0, "products must appear in the lumped reactor holdup");
        assertTrue(rig.holdup(A) < HOLDUP_MOL, "A must be partially converted");
    }

    @Test
    void repeatedEvaluationIsDeterministic() throws Exception
    {
        PfrDevice device = device(firstOrder(RATE));
        Rig rig = rig(20);
        rig.evaluate(device, 0.5);
        double firstA = rig.out("out").molarFlow(A);
        double firstB = rig.out("out").molarFlow(B);

        rig.evaluate(device, 0.5);
        assertEquals(firstA, rig.out("out").molarFlow(A), 1.0e-12, "same state, same result");
        assertEquals(firstB, rig.out("out").molarFlow(B), 1.0e-12, "same state, same result");

        Rig secondRig = rig(20);
        secondRig.evaluate(device(firstOrder(RATE)), 0.5);
        assertEquals(firstA, secondRig.out("out").molarFlow(A), 1.0e-12,
                "a second device instance on the same feed agrees");
        assertEquals(firstB, secondRig.out("out").molarFlow(B), 1.0e-12);
    }

    @Test
    void materialBalanceClosesForANonEquimolarReaction() throws Exception
    {
        PfrDevice device = device(firstOrderToTwoB(RATE));
        Rig rig = rig(10);
        rig.param(PfrDevice.PARAMETER_TEMPERATURE, TEMPERATURE_K);
        rig.evaluate(device, 0.5);

        double outletA = rig.out("out").molarFlow(A);
        double outletB = rig.out("out").molarFlow(B);
        assertEquals(2.0 * (FEED_A - outletA), outletB, 1.0e-8,
                "one mole of A makes two moles of B");
        assertEquals(FEED_A + (FEED_A - outletA), rig.out("out").totalMolarFlow(), 1.0e-8,
                "total flow grows with the reaction stoichiometry");
        // illustrative molar masses: 0.2 kg/mol for A, 0.1 kg/mol for B = mass-balanced
        double inletMassFlow = FEED_A * 0.2;
        double outletMassFlow = outletA * 0.2 + outletB * 0.1;
        assertEquals(inletMassFlow, outletMassFlow, 1.0e-9, "mass flow is conserved");
    }

    @Test
    void outletPortMayBeLeftOpen() throws Exception
    {
        PfrDevice device = device(firstOrder(RATE));
        Rig rig = new Rig(inventory(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, HOLDUP_MOL)));
        rig.input("in", stream(Phase.LIQUID, TEMPERATURE_K, ATM_PA, flows(A, FEED_A)));
        rig.evaluate(device, 0.5);

        assertTrue(device.lastResult().isPresent(), "diagnostics-only evaluation still produces a profile");
        assertEquals(FEED_A, device.outletTotalMolarFlowPerSecond(), 1.0e-9);
    }
}
