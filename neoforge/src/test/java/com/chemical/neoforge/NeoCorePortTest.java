package com.chemical.neoforge;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.reaction.Reaction;
import com.chemical.sim.RateModel;
import com.chemical.sim.ReactionNetwork;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V20 P4a: the ported pure-Java 1.20.1 core (Substance/SubstanceState/Reaction)
 * plus the multi-reaction and channel networks compiled from the real 147-row
 * table. Asserts the data counts, Arrhenius anchoring, reversible K, mass
 * conservation and that independent reactions/channels advance in parallel.
 */
class NeoCorePortTest
{
    private static NeoSubstanceTable substances()
    {
        return NeoSubstanceTable.parse(NeoTestData.resource("substances.json"));
    }

    private static NeoReactionLoader.LoadResult loaded()
    {
        return NeoReactionLoader.parseAll(NeoTestData.resource("reactions.json"));
    }

    private static List<Reaction> reactions()
    {
        return loaded().reactions();
    }

    private static NeoReactorEngine multi()
    {
        return NeoReactorEngine.createMulti(reactions(), substances());
    }

    private static NeoReactorEngine channels()
    {
        return NeoReactorEngine.createChannels(reactions(), substances());
    }

    private static double totalMoles(NeoReactorEngine engine)
    {
        double sum = 0.0;
        for (String id : engine.speciesIds()) sum += engine.moles(id);
        return sum;
    }

    @Test
    void portedSubstanceModelKeeps208AndProperties()
    {
        NeoSubstanceTable table = substances();
        assertEquals(208, table.size());
        Substance ethanol = table.substance("ethanol");
        assertNotNull(ethanol);
        assertEquals("C2H5OH", ethanol.formula());
        assertEquals(SubstanceState.LIQUID, ethanol.state());
        assertEquals(46.07, ethanol.molarMass(), 0.0);
        assertTrue(ethanol.hasFlag("solvent"));
        assertEquals(112.1, table.heatCapacity("ethanol"), 0.0);
        assertEquals(75.3, table.heatCapacity("water"), 0.0);
        assertTrue(table.gas("ethene"));
        assertTrue(table.gas("ammonia"));
        assertFalse(table.gas("ethanol"));
        assertEquals(100.0, table.heatCapacity("sulfuric_acid"), 0.0,
                "substances without a heat_capacity property use the 100 J/(mol K) fallback");
    }

    @Test
    void portedReactionModelKeeps147And28Channels()
    {
        NeoReactionLoader.LoadResult result = loaded();
        assertEquals(147, result.reactions().size());
        assertTrue(result.rejected().isEmpty(), "no real row may be rejected: " + result.rejected());
        int primaryKinetics = 0;
        int channels = 0;
        Set<String> ids = new HashSet<>();
        for (Reaction reaction : result.reactions())
        {
            ids.add(reaction.id());
            if (reaction.kinetics() != null) primaryKinetics++;
            channels += reaction.channels().size();
        }
        assertEquals(147, ids.size(), "reaction ids must be unique");
        assertEquals(127, primaryKinetics);
        assertEquals(28, channels);
        assertEquals(155, primaryKinetics + channels,
                "127 primary kinetic steps + 28 channels (same 155 as route/uses)");

        Reaction esterification = find(result.reactions(), "esterification");
        assertNotNull(esterification);
        assertEquals("none", esterification.op());
        assertEquals(2, esterification.inputs().size());
        Reaction.Amount ethanol = esterification.inputs().get(0);
        assertEquals("ethanol", ethanol.id());
        assertEquals(46.0, ethanol.grams(), 0.0);
        assertEquals(0.9, ethanol.purity(), 0.0);
        assertEquals("container", ethanol.route());
        assertEquals(2, esterification.outputs().size());
        assertEquals(0.9, esterification.outputs().get(0).purity(), 0.0);

        assertEquals(1, esterification.catalysts().size());
        assertEquals("sulfuric_acid", esterification.catalysts().get(0).id());
        assertEquals(1, esterification.catalystSpecs().size());
        Reaction.Catalyst catalyst = esterification.catalystSpecs().get(0);
        assertEquals(1, catalyst.rateOrder());
        assertEquals(2e-6, catalyst.deactivationRatePerS(), 0.0);
        assertEquals(80.0, catalyst.deactivationEaKj(), 0.0);
        assertNotNull(esterification.kinetics());
        assertEquals(0.002, esterification.kinetics().k0(), 0.0);
        assertEquals(50.0, esterification.kinetics().eaKj(), 0.0);
        assertTrue(esterification.kinetics().reversible());
        assertEquals(4.0, esterification.kinetics().keq(), 0.0);
        assertEquals(Integer.valueOf(1), esterification.kinetics().orders().get("ethanol"));
        assertEquals(Integer.valueOf(1), esterification.kinetics().orders().get("acetic_acid"));
        assertEquals(Reaction.Solver.ODE, esterification.kinetics().solver());

        Reaction side = find(result.reactions(), "p36_esterification_side_reactions");
        assertNotNull(side);
        assertTrue(side.hasChannels());
        assertEquals(3, side.channels().size());
        assertEquals(0, side.inputs().size(), "channel reactions keep the top-level step empty");
        Reaction.Channel first = side.channels().get(0);
        assertEquals("esterification", first.id());
        assertEquals(4.58e-5, first.kinetics().k0(), 0.0);
        assertEquals(60.0, first.kinetics().eaKj(), 0.0);
        assertTrue(first.kinetics().reversible());
        assertEquals(4.0, first.kinetics().keq(), 0.0);
        assertEquals(100.0, first.conditions().minTemperature(), 0.0);
        assertEquals(150.0, first.conditions().maxTemperature(), 0.0);
        assertEquals(0.2, first.conditions().minCatalystActivity(), 0.0);
        assertEquals(1, first.catalysts().size());
        assertEquals("sulfuric_acid", first.catalysts().get(0).id());
    }

    @Test
    void malformedKineticsAreRejectedWithReason()
    {
        String json = "{\"reactions\":[{\"id\":\"bad\",\"inputs\":[{\"id\":\"water\",\"grams\":18.0}],"
                + "\"outputs\":[{\"id\":\"water\",\"grams\":18.0}],"
                + "\"kinetics\":{\"solver\":\"legacy\",\"rate_constant_per_s\":1.0}}]}";
        NeoReactionLoader.LoadResult result =
                NeoReactionLoader.parseAll(JsonParser.parseString(json).getAsJsonObject());
        assertTrue(result.reactions().isEmpty());
        assertEquals(1, result.rejected().size());
        assertTrue(result.rejected().get(0).startsWith("bad:"));
        assertTrue(result.rejected().get(0).contains("solver"));
    }

    @Test
    void multiNetworkCompilesFiveRealReactionsInOneKernel()
    {
        NeoReactorEngine engine = multi();
        assertEquals(NeoReactorEngine.NETWORK_MULTI, engine.networkId());
        assertEquals(5, engine.reactionIds().size(), "P4a compiles five real reactions");
        assertTrue(engine.reactionIds().containsAll(NeoReactorEngine.MULTI_REACTION_IDS));
        ReactionNetwork network = engine.network();
        assertEquals(11, network.speciesCount());
        assertEquals(6, network.reactionCount());
        assertEquals(List.of("acetic_acid", "acetic_anhydride", "ethanol", "ethyl_acetate",
                "hydrochloric_acid", "methanol", "methyl_acetate", "sodium_acetate",
                "sodium_chloride", "sodium_hydroxide", "water"), network.ids());
        assertEquals(List.of("esterification", "esterification_reverse",
                "acetylation_anhydride", "neutralization_hcl_naoh", "saponification",
                "methyl_esterification"), engine.reactionSpecIds());
        assertEquals(Set.of("esterification", "acetylation_anhydride", "neutralization_hcl_naoh",
                "saponification", "methyl_esterification"), engine.feedKeys());
        assertTrue(engine.hasFeed("esterification"));
        assertFalse(engine.hasFeed("esterification_reverse"));
        assertEquals(0.0, engine.chargeReaction("missing_reaction", 1.0));
        assertEquals(0.0, engine.chargeReaction("esterification", -1.0));

        // Every forward step is anchored at 298.15 K: k(298.15) equals the data k0.
        double[] expected = {0.002, 0.0005, 0.019971548, 0.5, 0.011982929, 0.011982929};
        for (int i = 0; i < expected.length; i++)
            assertEquals(expected[i],
                    RateModel.rateConstant(network.preExponential()[i],
                            network.activationEnergy()[i], 298.15),
                    expected[i] * 1e-9, "k(298.15) of " + engine.reactionSpecIds().get(i));
        assertEquals(50000.0, network.activationEnergy()[0], 1e-9);
        assertEquals(55000.0, network.activationEnergy()[1], 1e-9);
        assertEquals(-5000.0, network.enthalpy()[0], 1e-9);
        assertEquals(5000.0, network.enthalpy()[1], 1e-9);
        assertEquals(4.0, RateModel.rateConstant(network.preExponential()[0],
                network.activationEnergy()[0], 298.15)
                / RateModel.rateConstant(network.preExponential()[1],
                network.activationEnergy()[1], 298.15), 1e-9,
                "forward/reverse rate constants reproduce keq=4 at 298.15 K");

        assertFalse(engine.feedPerBatch().containsKey("sulfuric_acid"),
                "catalysts are ignored by default, like the P3 default network");
        assertEquals(2, engine.feedPerBatch().size());
    }

    @Test
    void catalystAwareCompilationMapsOrderDeactivationAndFeed()
    {
        NeoReactorEngine engine = NeoReactorEngine.createMulti("catalyst",
                reactions(), List.of("esterification"), substances(), true);
        ReactionNetwork network = engine.network();
        assertTrue(network.contains("sulfuric_acid"));
        int h2so4 = network.indexOf("sulfuric_acid");
        assertEquals(1.0, network.orderExponent(0, h2so4), 0.0);
        assertEquals(1.0, network.orderExponent(1, h2so4), 0.0,
                "the reverse elementary step keeps the catalyst exponent");
        assertEquals(2e-6, network.decayRatePerSecond()[h2so4], 0.0);
        assertEquals(80000.0, network.decayActivationEnergy()[h2so4], 0.0);
        assertTrue(engine.feedPerBatch().containsKey("sulfuric_acid"));
        assertEquals(5.0 / 98.08, engine.feedPerBatch().get("sulfuric_acid"), 1e-12);
        assertEquals(3, engine.feedPerBatch().size());
    }

    @Test
    void multiNetworkArrheniusMatchesData()
    {
        ReactionNetwork network = multi().network();
        int acetylation = 2;
        assertEquals(60000.0, network.activationEnergy()[acetylation], 1e-9);
        double k300 = RateModel.rateConstant(network.preExponential()[acetylation],
                network.activationEnergy()[acetylation], 300.0);
        double k350 = RateModel.rateConstant(network.preExponential()[acetylation],
                network.activationEnergy()[acetylation], 350.0);
        double expectedRatio = Math.exp(60000.0 / RateModel.GAS_CONSTANT * (1.0 / 300.0 - 1.0 / 350.0));
        assertEquals(expectedRatio, k350 / k300, expectedRatio * 1e-9,
                "Arrhenius temperature dependence must follow Ea=60 kJ/mol");

        NeoReactorEngine cold = multi();
        cold.chargeReaction("acetylation_anhydride", 1.0);
        for (int tick = 0; tick < 100; tick++)
        {
            cold.setTemperatureK(300.0);
            cold.tick(0.05);
        }
        NeoReactorEngine hot = multi();
        hot.chargeReaction("acetylation_anhydride", 1.0);
        for (int tick = 0; tick < 100; tick++)
        {
            hot.setTemperatureK(350.0);
            hot.tick(0.05);
        }
        assertTrue(cold.moles("ethyl_acetate") > 0.0);
        assertTrue(hot.moles("ethyl_acetate") > 2.0 * cold.moles("ethyl_acetate"),
                "hot=" + hot.moles("ethyl_acetate") + " cold=" + cold.moles("ethyl_acetate"));
    }

    @Test
    void multiNetworkRunsReactionsInParallelAndConservesMass()
    {
        NeoReactorEngine engine = multi();
        for (String feed : engine.feedKeys())
            assertTrue(engine.chargeReaction(feed, 1.0) > 0.0, "feed " + feed);
        double massBefore = engine.totalMassGrams();
        double molesBefore = totalMoles(engine);
        // Isothermal harness: reset the temperature each tick so the test
        // measures the reaction rates instead of an adiabatic heat runaway.
        for (int tick = 0; tick < 1200; tick++)
        {
            engine.setTemperatureK(360.0);
            engine.tick(0.05);
            if (tick % 200 == 0)
            {
                for (String id : engine.speciesIds())
                {
                    double moles = engine.moles(id);
                    assertTrue(Double.isFinite(moles), id + " finite");
                    assertTrue(moles >= 0.0, id + " non-negative, got " + moles);
                }
            }
        }
        assertTrue(engine.moles("sodium_chloride") > 0.1, "neutralization ran: " + engine.moles("sodium_chloride"));
        assertTrue(engine.moles("sodium_acetate") > 0.1, "saponification ran: " + engine.moles("sodium_acetate"));
        assertTrue(engine.moles("methyl_acetate") > 0.1,
                "methyl esterification ran: " + engine.moles("methyl_acetate"));
        assertTrue(engine.moles("ethyl_acetate") > 0.1,
                "esterification/acetylation ran: " + engine.moles("ethyl_acetate"));
        assertTrue(engine.moles("water") > 0.1, "water produced: " + engine.moles("water"));
        assertEquals(massBefore, engine.totalMassGrams(), 1e-6,
                "the five stepped reactions are mass-balanced");
        assertTrue(Math.abs(totalMoles(engine) - molesBefore) > 1e-6,
                "independent reactions must keep converting matter");
        double temperature = engine.temperatureK();
        assertTrue(Double.isFinite(temperature) && temperature > 0.0);
    }

    @Test
    void multiNetworkReversibleEsterificationStillReachesKeq()
    {
        NeoReactorEngine engine = multi();
        engine.chargeReaction("esterification", 1.0);
        for (int tick = 0; tick < 4000; tick++)
        {
            engine.setTemperatureK(400.0);
            engine.tick(0.05);
        }
        double temperature = 400.0;
        double expectedK = 4.0 * Math.exp(5000.0 / RateModel.GAS_CONSTANT
                * (1.0 / temperature - 1.0 / 298.15));
        double ratio = engine.moles("ethyl_acetate") * engine.moles("water")
                / (engine.moles("ethanol") * engine.moles("acetic_acid"));
        assertEquals(expectedK, ratio, expectedK * 0.01,
                "esterification inside the multi network settles on K(T); T=" + temperature);
        assertTrue(engine.moles("ethyl_acetate") > 0.3);
        // The other four reactions have none of their reactants and must stay inert.
        assertEquals(0.0, engine.moles("sodium_chloride"), 1e-12);
        assertEquals(0.0, engine.moles("sodium_acetate"), 1e-12);
        assertEquals(0.0, engine.moles("methyl_acetate"), 1e-12);
    }

    @Test
    void channelNetworkCompilesCompetingChannelsInParallel()
    {
        NeoReactorEngine engine = channels();
        assertEquals(NeoReactorEngine.NETWORK_CHANNELS, engine.networkId());
        assertEquals(6, engine.network().speciesCount());
        assertEquals(4, engine.network().reactionCount());
        assertEquals(List.of("p36_esterification_side_reactions#esterification",
                "p36_esterification_side_reactions#esterification~reverse",
                "p36_esterification_side_reactions#etherification",
                "p36_esterification_side_reactions#dehydration"), engine.reactionSpecIds());
        assertEquals(Set.of("p36_esterification_side_reactions#esterification",
                "p36_esterification_side_reactions#etherification",
                "p36_esterification_side_reactions#dehydration"), engine.feedKeys());
        ReactionNetwork network = engine.network();
        assertEquals(4.58e-5, RateModel.rateConstant(network.preExponential()[0],
                network.activationEnergy()[0], 298.15), 4.58e-5 * 1e-9);
        assertEquals(4.0, RateModel.rateConstant(network.preExponential()[0],
                network.activationEnergy()[0], 298.15)
                / RateModel.rateConstant(network.preExponential()[1],
                network.activationEnergy()[1], 298.15), 1e-9,
                "channel reverse step keeps keq=4 at 298.15 K");

        for (String feed : engine.feedKeys())
            assertTrue(engine.chargeReaction(feed, 1.0) > 0.0, "feed " + feed);
        double massBefore = engine.totalMassGrams();
        for (int tick = 0; tick < 1200; tick++)
        {
            engine.setTemperatureK(400.0);
            engine.tick(0.05);
        }
        assertTrue(engine.moles("ethyl_acetate") > 0.01,
                "esterification channel ran: " + engine.moles("ethyl_acetate"));
        assertTrue(engine.moles("diethyl_ether") > 0.001,
                "etherification channel ran: " + engine.moles("diethyl_ether"));
        assertTrue(engine.moles("ethene") > 1e-5,
                "dehydration channel ran: " + engine.moles("ethene"));
        assertTrue(engine.moles("water") > 0.01);
        assertTrue(engine.moles("ethanol") > 0.0);
        // The channel data rounds esterification grams by 0.01 g per batch; allow that.
        assertEquals(massBefore, engine.totalMassGrams(), 0.05,
                "channel stoichiometry is mass-balanced within its 0.01 g data rounding");
    }

    @Test
    void unknownSelectedReactionFailsLoudly()
    {
        assertThrows(IllegalStateException.class,
                () -> NeoReactorEngine.createMulti("bad", reactions(), List.of("not_a_reaction"),
                        substances()));
        assertThrows(IllegalStateException.class,
                () -> NeoReactorEngine.createMulti("bad", reactions(), List.of("distill_operation"),
                        substances()));
    }

    private static Reaction find(List<Reaction> reactions, String id)
    {
        for (Reaction reaction : reactions)
            if (id.equals(reaction.id())) return reaction;
        throw new AssertionError("missing reaction " + id);
    }
}
