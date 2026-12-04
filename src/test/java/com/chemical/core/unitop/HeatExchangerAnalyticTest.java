package com.chemical.core.unitop;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.unitop.impl.HeatExchangerDevice;
import org.junit.jupiter.api.Test;

import static com.chemical.core.unitop.UnitOpTestFixtures.ATM_PA;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER;
import static com.chemical.core.unitop.UnitOpTestFixtures.WATER_CP_J_PER_MOL_K;
import static com.chemical.core.unitop.UnitOpTestFixtures.enthalpyService;
import static com.chemical.core.unitop.UnitOpTestFixtures.flows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Additional heat-exchanger equilibrium checks: the solved duty must match the
 * analytic counter-flow result for equal heat-capacity rates, and the energy
 * balance must hold for a range of UA values.
 */
class HeatExchangerAnalyticTest
{
    @Test
    void dutyMatchesTheAnalyticCounterFlowSolutionForSeveralUaValues() throws Exception
    {
        double capacityRate = WATER_CP_J_PER_MOL_K; // 1 mol/s water
        double deltaTIn = 60.0;
        for (double ua : new double[] {75.3, 300.0, 1000.0})
        {
            UnitOpTestFixtures.Rig rig = new UnitOpTestFixtures.Rig();
            rig.input("hot_in", UnitOpTestFixtures.stream(Phase.LIQUID, 353.15, ATM_PA,
                    flows(WATER, 1.0)));
            rig.input("cold_in", UnitOpTestFixtures.stream(Phase.LIQUID, 293.15, ATM_PA,
                    flows(WATER, 1.0)));
            rig.output("hot_out", "cold_out");

            rig.evaluate(new HeatExchangerDevice("hx", enthalpyService(), ua), 1.0);

            ArrayMaterialStream hotOut = rig.out("hot_out");
            ArrayMaterialStream coldOut = rig.out("cold_out");
            double duty = enthalpyService().enthalpyFlowW(rig.inputs.get("hot_in"))
                    - enthalpyService().enthalpyFlowW(hotOut);
            // Equal capacity rates, counter-flow: Q = UA*dT/(1 + UA/C).
            double expected = ua * deltaTIn / (1.0 + ua / capacityRate);
            assertEquals(expected, duty, 1.0e-4 * expected, "Q(UA=" + ua + ")");
            double hotDrop = 353.15 - hotOut.temperatureK();
            double coldRise = coldOut.temperatureK() - 293.15;
            assertEquals(hotDrop, coldRise, 1.0e-6 * hotDrop, "equal capacity rates give equal temperature changes");
            assertTrue(duty > 0.0);
        }
    }
}
