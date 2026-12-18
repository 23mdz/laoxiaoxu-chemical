package com.chemical.neoforge;

import com.chemical.sim.RateModel;
import com.chemical.sim.ReactionNetwork;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P3: verifies that the ported simulation kernel is compiled from the
 * migrated data and actually drives the esterification ODE (forward, reverse,
 * Arrhenius temperature dependence, mass conservation and equilibrium).
 */
class NeoSimPortTest
{
    private static NeoReactorEngine engine()
    {
        return NeoReactorEngine.create(NeoTestData.reactions(), NeoTestData.substances());
    }

    private static double totalMoles(NeoReactorEngine engine)
    {
        double sum = 0.0;
        for (String id : NeoReactorEngine.SPECIES_IDS) sum += engine.moles(id);
        return sum;
    }

    @Test
    void compilesRealNetworkFromMigratedReaction()
    {
        NeoReactorEngine engine = engine();
        ReactionNetwork network = engine.network();
        assertEquals(4, network.speciesCount());
        assertEquals(2, network.reactionCount());
        assertEquals(List.of("esterification", "esterification_reverse"), engine.reactionSpecIds());
        assertEquals(List.of("ethanol", "acetic_acid", "ethyl_acetate", "water"), network.ids());
        assertFalse(network.hasGas(), "all four esterification species are liquids");
    }

    @Test
    void arrheniusAnchorsDataRateAtReferenceTemperature()
    {
        ReactionNetwork network = engine().network();
        double kForward = RateModel.rateConstant(network.preExponential()[0],
                network.activationEnergy()[0], 298.15);
        double kReverse = RateModel.rateConstant(network.preExponential()[1],
                network.activationEnergy()[1], 298.15);
        assertEquals(0.002, kForward, 1e-12, "data rate_constant_per_s is defined at 298.15 K");
        assertEquals(4.0, kForward / kReverse, 1e-9, "forward/reverse must reproduce keq=4.0");
        assertEquals(50000.0, network.activationEnergy()[0], 1e-9);
        assertEquals(55000.0, network.activationEnergy()[1], 1e-9);
        assertEquals(-5000.0, network.enthalpy()[0], 1e-9);
        assertEquals(5000.0, network.enthalpy()[1], 1e-9);
        assertEquals(1.0, network.orderExponent(0, network.indexOf("ethanol")), 0.0);
        assertEquals(1.0, network.orderExponent(0, network.indexOf("acetic_acid")), 0.0);
    }

    @Test
    void arrheniusPreFactorRaisesRateWithTemperature()
    {
        double pre = NeoReactorEngine.preExponential(0.002, 50000.0);
        double cold = RateModel.rateConstant(pre, 50000.0, 298.15);
        double hot = RateModel.rateConstant(pre, 50000.0, 400.0);
        assertEquals(0.002, cold, 1e-12);
        assertTrue(hot > cold * 100.0, "50 kJ/mol must strongly accelerate at 400 K, got " + hot);
    }

    @Test
    void oneBatchMatchesDataGramsAndMolarMasses()
    {
        NeoReactorEngine engine = engine();
        double added = engine.chargeFeed(1.0);
        assertEquals(46.0 / 46.07, engine.moles("ethanol"), 1e-12);
        assertEquals(60.0 / 60.05, engine.moles("acetic_acid"), 1e-12);
        assertEquals(0.0, engine.moles("ethyl_acetate"), 0.0);
        assertEquals(0.0, engine.moles("water"), 0.0);
        assertEquals(46.0 / 46.07 + 60.0 / 60.05, added, 1e-12);
        assertEquals(0.0, engine.chargeFeed(-1.0));
        assertEquals(0.0, engine.chargeFeed(Double.NaN));
    }

    @Test
    void noFeedMeansNoReaction()
    {
        NeoReactorEngine engine = engine();
        double temperature = engine.temperatureK();
        for (int tick = 0; tick < 200; tick++) engine.tick(0.05);
        assertEquals(0.0, totalMoles(engine), 0.0);
        assertEquals(temperature, engine.temperatureK(), 1e-12);
    }

    @Test
    void hotReactorProducesEthylAcetateAndConservesMass()
    {
        NeoReactorEngine engine = engine();
        engine.chargeFeed(1.0);
        double massBefore = engine.totalMassGrams();
        engine.setTemperatureK(400.0);
        for (int tick = 0; tick < 200; tick++) engine.tick(0.05);
        double product = engine.moles("ethyl_acetate");
        assertTrue(product > 0.2, "10 s at 400 K should make a visible amount, got " + product);
        assertTrue(engine.moles("ethanol") < 0.8);
        assertTrue(engine.moles("water") > 0.2);
        assertEquals(massBefore, engine.totalMassGrams(), 1e-6, "stoichiometric steps must conserve mass");
        assertTrue(engine.temperatureK() >= 400.0, "exothermic esterification should heat the vessel");
        assertTrue(engine.temperatureK() < 500.0);
    }

    @Test
    void coldReactorIsFarSlowerThanHot()
    {
        NeoReactorEngine cold = engine();
        cold.chargeFeed(1.0);
        cold.setTemperatureK(298.15);
        for (int tick = 0; tick < 100; tick++) cold.tick(0.05);

        NeoReactorEngine hot = engine();
        hot.chargeFeed(1.0);
        hot.setTemperatureK(400.0);
        for (int tick = 0; tick < 100; tick++) hot.tick(0.05);

        assertTrue(cold.moles("ethyl_acetate") > 0.0, "cold reaction must still be active");
        assertTrue(hot.moles("ethyl_acetate") > 10.0 * cold.moles("ethyl_acetate"),
                "hot=" + hot.moles("ethyl_acetate") + " cold=" + cold.moles("ethyl_acetate"));
    }

    @Test
    void reverseStepRunsWhenOnlyProductsAreLoaded()
    {
        NeoReactorEngine engine = engine();
        engine.setMoles("ethyl_acetate", 1.0);
        engine.setMoles("water", 1.0);
        engine.setTemperatureK(400.0);
        for (int tick = 0; tick < 400; tick++) engine.tick(0.05);
        assertTrue(engine.moles("ethanol") > 0.05, "reverse reaction must regenerate ethanol");
        assertTrue(engine.moles("acetic_acid") > 0.05, "reverse reaction must regenerate acetic acid");
        assertTrue(engine.moles("ethyl_acetate") < 1.0);
        assertTrue(engine.moles("water") < 1.0);
    }

    @Test
    void longRunApproachesDataEquilibriumConstant()
    {
        NeoReactorEngine engine = engine();
        engine.chargeFeed(1.0);
        engine.setTemperatureK(400.0);
        for (int tick = 0; tick < 4000; tick++) engine.tick(0.05);
        double temperature = engine.temperatureK();
        double expectedK = 4.0 * Math.exp(5000.0 / RateModel.GAS_CONSTANT
                * (1.0 / temperature - 1.0 / 298.15));
        double ratio = engine.moles("ethyl_acetate") * engine.moles("water")
                / (engine.moles("ethanol") * engine.moles("acetic_acid"));
        assertTrue(temperature > 400.0 && temperature < 450.0, "T=" + temperature);
        assertEquals(expectedK, ratio, expectedK * 0.01,
                "mass-action ratio should settle near K(T) from keq=4 and dH=-5 kJ/mol");
        assertTrue(engine.moles("ethyl_acetate") > 0.4);
        assertTrue(engine.moles("ethanol") > 0.1, "reversible reaction must not go to completion");
    }

    @Test
    void solverNeverProducesNegativeOrNonFiniteAmounts()
    {
        NeoReactorEngine engine = engine();
        engine.chargeFeed(5.0);
        engine.setTemperatureK(430.0);
        for (int tick = 0; tick < 600; tick++)
        {
            engine.tick(0.05);
            for (String id : NeoReactorEngine.SPECIES_IDS)
            {
                double moles = engine.moles(id);
                assertTrue(Double.isFinite(moles), id + " must stay finite");
                assertTrue(moles >= 0.0, id + " must stay non-negative, got " + moles);
            }
            assertTrue(Double.isFinite(engine.temperatureK()));
        }
    }
}
