package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.debug.StubHost;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.5 weighing deviation: a 0.1 g feed difference must change the product
 * mass by the declared stoichiometric ratio, and must change nothing once
 * another reagent is limiting.
 *
 * <p>Pure headless engine API: {@link ReactionRegistry#parse} +
 * {@link ReactionEngine} on {@link StubHost}, exactly the path used by
 * {@code ReactionChannelTest}; no level is needed. The reaction is a
 * mass-balanced 1:1:1 hydration
 * {@code C2H4O2 (60.05 g) + H2O (18.02 g) -> C2H6O3 (78.07 g)} per extent, so
 * one extra 0.1 g of the limiting co-feed must add
 * {@code 0.1 * 78.07 / 18.02 = 0.43324 g} of product.</p>
 */
class WeighingDeviationTest
{
    private static final Set<String> FLAGS = Set.of("REACTOR", "MIXES");
    private static final String FEED = "p45_acid";
    private static final String COFEED = "p45_water";
    private static final String PRODUCT = "p45_ester";
    private static final String REACTION_ID = "p45_esterification";
    private static final double FEED_MOLAR = 60.05;
    private static final double COFEED_MOLAR = 18.02;
    private static final double PRODUCT_MOLAR = 78.07;
    /** One extent consumes one mole of each input and produces one mole of product. */
    private static final double PRODUCT_GRAMS_PER_COFEED_GRAM = PRODUCT_MOLAR / COFEED_MOLAR;

    private static final String REACTION_JSON = """
            {
              "id": "p45_esterification",
              "name_en": "P45 esterification",
              "name_zh": "P45 esterification",
              "vessel_flags": ["REACTOR"],
              "min_temperature": 10,
              "max_temperature": 200,
              "inputs": [
                {"id": "p45_acid", "grams": 60.05},
                {"id": "p45_water", "grams": 18.02}
              ],
              "outputs": [{"id": "p45_ester", "grams": 78.07}],
              "kinetics": {"rate_constant_per_s": 2.0,
                "activation_energy_kj_per_mol": 0,
                "orders": {"p45_acid": 1, "p45_water": 1},
                "solver": "ode"}
            }
            """;

    @BeforeAll
    static void fixtures()
    {
        register(FEED, "C2H4O2", FEED_MOLAR, 1.05);
        register(COFEED, "H2O", COFEED_MOLAR, 1.0);
        register(PRODUCT, "C2H6O3", PRODUCT_MOLAR, 1.1);
    }

    @BeforeEach
    void registerReaction()
    {
        Reaction reaction = ReactionRegistry.parse(
                JsonParser.parseString(REACTION_JSON).getAsJsonObject());
        assertNotNull(reaction, "the P4.5 fixture reaction must parse");
        ReactionRegistry.register(reaction);
    }

    @AfterEach
    void cleanup()
    {
        ReactionRegistry.remove(REACTION_ID);
    }

    private static void register(String id, String formula, double molarMass, double density)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.LIQUID,
                0xFFFFFFFF, density, molarMass, -100.0, 200.0, Set.of()));
    }

    /**
     * Runs the reaction to completion with the co-feed as the limiting reagent
     * and returns the product mass in grams.
     */
    private static SimpleChemicalContainer run(double feedGrams, double cofeedGrams)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(500);
        assertEquals(0.0, container.insert(FEED, feedGrams), 1e-12);
        assertEquals(0.0, container.insert(COFEED, cofeedGrams), 1e-12);
        container.setTemperature(25.0);
        StubHost host = new StubHost(container, FLAGS).withHeaterPower(0.0);
        ReactionEngine engine = host.engine();
        for (int tick = 0; tick < 600; tick++) engine.tick();
        return container;
    }

    @Test
    void aTenthGramFeedDifferenceMovesTheProductMassByTheStoichiometricRatio()
    {
        // acid in excess, water limiting: +0.1 g water -> +0.1 * 78.07/18.02 g product
        SimpleChemicalContainer light = run(20.0, 1.0);
        SimpleChemicalContainer heavy = run(20.0, 1.1);

        assertTrue(light.getMass(COFEED) < 1e-6,
                "limiting co-feed must be consumed, left=" + light.getMass(COFEED));
        assertTrue(heavy.getMass(COFEED) < 1e-6,
                "limiting co-feed must be consumed, left=" + heavy.getMass(COFEED));
        assertTrue(light.getMass(FEED) > 10.0,
                "the feed stays in excess, left=" + light.getMass(FEED));

        double lightProduct = light.getMass(PRODUCT);
        double heavyProduct = heavy.getMass(PRODUCT);
        assertEquals(1.0 * PRODUCT_GRAMS_PER_COFEED_GRAM, lightProduct, 1e-4,
                "1.0 g limiting co-feed must give its stoichiometric product mass");
        assertEquals(0.1 * PRODUCT_GRAMS_PER_COFEED_GRAM, heavyProduct - lightProduct, 1e-4,
                "the 0.1 g feed difference must move the product by the same ratio");
        // mass is conserved across the two feeds
        assertEquals(totalMass(light), totalMass(heavy) - 0.1, 1e-6);
    }

    @Test
    void aTenthGramDifferenceIsAbsorbedWhenAnotherReagentIsLimiting()
    {
        // acid limiting: the extra 0.1 g co-feed cannot create product
        SimpleChemicalContainer light = run(1.0, 1.0);
        SimpleChemicalContainer heavy = run(1.0, 1.1);

        assertTrue(light.getMass(FEED) < 1e-6,
                "limiting feed must be consumed, left=" + light.getMass(FEED));
        assertTrue(heavy.getMass(COFEED) > 0.09,
                "the extra co-feed stays unreacted, left=" + heavy.getMass(COFEED));
        assertEquals(light.getMass(PRODUCT), heavy.getMass(PRODUCT), 1e-4,
                "with the acid limiting, +0.1 g of water must not change the yield");
        assertEquals(PRODUCT_MOLAR / FEED_MOLAR, light.getMass(PRODUCT), 1e-4,
                "the yield is set by the limiting reagent");
    }

    private static double totalMass(SimpleChemicalContainer container)
    {
        double total = 0;
        for (double mass : container.getContents().values()) total += mass;
        return total;
    }
}
