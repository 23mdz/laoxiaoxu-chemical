package com.chemical.core.unitop;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.HeaterDevice;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;
import org.junit.jupiter.api.Test;

import static com.chemical.core.unitop.UnitOpTestFixtures.ATM_PA;
import static com.chemical.core.unitop.UnitOpTestFixtures.ETHANOL;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER_CP_J_PER_MOL_K;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertDiagnostic;
import static com.chemical.core.unitop.UnitOpTestFixtures.assertRelative;
import static com.chemical.core.unitop.UnitOpTestFixtures.enthalpyService;
import static com.chemical.core.unitop.UnitOpTestFixtures.flows;
import static org.junit.jupiter.api.Assertions.assertEquals;

class HeaterDeviceTest
{
    @Test
    void waterDutyRaisesTemperatureAndClosesTheEnergyBalance() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 298.15, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("out");
        rig.param("duty_w", 1000.0);

        rig.evaluate(new HeaterDevice("heater", enthalpyService(), 0.0), 1.0);

        ArrayMaterialStream out = rig.out("out");
        double expectedDeltaT = 1000.0 / WATER_CP_J_PER_MOL_K;
        assertEquals(298.15 + expectedDeltaT, out.temperatureK(), 1.0e-4,
                "1000 W on 1 mol/s water with Cp = 75.3 J/mol/K");
        double enthalpyIn = enthalpyService().enthalpyFlowW(
                rig.inputs.get("in"));
        double enthalpyOut = enthalpyService().enthalpyFlowW(out);
        assertRelative(1000.0, enthalpyOut - enthalpyIn, 1.0e-9, "energy balance");
        assertEquals(1.0, out.molarFlow(WATER), 1.0e-15);
    }

    @Test
    void negativeDutyCoolsTheStream() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 320.0, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("out");

        rig.evaluate(new HeaterDevice("heater", enthalpyService(), -500.0), 1.0);

        assertEquals(320.0 - 500.0 / WATER_CP_J_PER_MOL_K, rig.out("out").temperatureK(), 1.0e-4);
    }

    @Test
    void ethanolUsesItsOwnHeatCapacity() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 300.0, ATM_PA,
                flows(ETHANOL, 0.5)));
        rig.output("out");
        rig.param("duty_w", 500.0);

        rig.evaluate(new HeaterDevice("heater", enthalpyService(), 0.0), 1.0);

        // 500 W / (0.5 mol/s * 112.3 J/mol/K) = 8.9056 K
        assertEquals(300.0 + 500.0 / (0.5 * 112.3), rig.out("out").temperatureK(), 1.0e-4);
    }

    @Test
    void zeroFlowPassesThroughWithoutDuty() throws Exception
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 305.0, 120_000.0, flows()));
        rig.output("out");

        rig.evaluate(new HeaterDevice("heater", enthalpyService(), 1000.0), 1.0);

        ArrayMaterialStream out = rig.out("out");
        assertEquals(0.0, out.totalMolarFlow(), 1.0e-15);
        assertEquals(305.0, out.temperatureK(), 1.0e-15);
        assertEquals(120_000.0, out.pressurePa(), 1.0e-15);
    }

    @Test
    void missingInletIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.output("out");

        assertDiagnostic(UnitOpDiagnostics.MISSING_INPUT,
                () -> rig.evaluate(new HeaterDevice("heater", enthalpyService(), 1000.0), 1.0));
    }

    @Test
    void dutyOutsideThePropertyRangeIsReported()
    {
        UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
        rig.input("in", UnitOpTestFixtures.stream(Phase.LIQUID, 298.15, ATM_PA,
                flows(WATER, 1.0)));
        rig.output("out");
        // Water liquid Cp is declared only up to 373.15 K; 200 kW cannot be represented.
        rig.param("duty_w", 200_000.0);

        assertDiagnostic(UnitOpDiagnostics.TEMPERATURE_NOT_BRACKETED,
                () -> rig.evaluate(new HeaterDevice("heater", enthalpyService(), 0.0), 1.0));
    }
}
