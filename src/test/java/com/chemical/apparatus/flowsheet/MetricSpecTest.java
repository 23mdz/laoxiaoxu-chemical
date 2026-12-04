package com.chemical.apparatus.flowsheet;

import com.chemical.reaction.Reaction;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests of the generic plant-target API (P3.4-G): a {@link MetricSpec} is
 * derived from any {@link Reaction} (or configured by hand) and
 * {@link PlantIndicators} computes the four indicators from it.
 *
 * <p>No game registry is touched: reactions and molar masses are constructed
 * here, so the test proves the layer is independent of the ethyl-acetate case.
 * The same code path runs in the game on the shipped reactions.</p>
 */
class MetricSpecTest
{
    /** Synthetic molar masses (g/mol) of the test species. */
    private static final Map<String, Double> MOLAR_MASS = Map.of(
            "a", 10.0, "b", 20.0, "p", 50.0, "q", 40.0);
    private static final ToDoubleFunction<String> MASS =
            id -> MOLAR_MASS.getOrDefault(id, 1.0);

    private static Reaction.Amount amount(String id, double grams)
    {
        return new Reaction.Amount(id, grams, 1.0, 1.0, "container");
    }

    private static Reaction reaction(String id, List<Reaction.Amount> inputs,
                                     List<Reaction.Amount> outputs)
    {
        return new Reaction(id, id, id, "none", inputs, List.of(), List.of("REACTOR"),
                20.0, 200.0, true, false, true, 200, -5.0,
                new Reaction.Kinetics(0.01, 50.0, false, 1.0, Map.of(), Reaction.Solver.ODE),
                null, outputs, 1, List.of());
    }

    /** {@code A + B -> P} with one mole of each participant. */
    private static Reaction abToP()
    {
        return reaction("ab_to_p", List.of(amount("a", 10.0), amount("b", 20.0)),
                List.of(amount("p", 50.0)));
    }

    /** {@code A + B -> P + Q} (a principal product plus a by-product). */
    private static Reaction abToPAndQ()
    {
        return reaction("ab_to_p_q", List.of(amount("a", 10.0), amount("b", 20.0)),
                List.of(amount("p", 50.0), amount("q", 40.0)));
    }

    @Test
    void derivesTheTargetFromTheFirstOutputAndTheReactantsFromTheInputs()
    {
        MetricSpec spec = MetricSpec.fromReaction(abToP(), null, MASS);
        assertEquals("p", spec.targetProduct());
        assertEquals(List.of("a", "b"), spec.limitingReactants());
        assertEquals("ab_to_p", spec.sourceReactionId());
        assertEquals(1.0, spec.targetCoefficient(), 1.0e-12);
        assertEquals(-1.0, spec.coefficient("a"), 1.0e-12);
        assertEquals(-1.0, spec.coefficient("b"), 1.0e-12);
        assertEquals(1.0, spec.reactantCoefficient("a"), 1.0e-12);
        assertEquals(0.0, spec.coefficient("missing"), 0.0);
    }

    @Test
    void explicitTargetKeepsTheSameReactionNormalization()
    {
        MetricSpec spec = MetricSpec.fromReaction(abToPAndQ(), "q", MASS);
        assertEquals("q", spec.targetProduct());
        assertEquals(1.0, spec.targetCoefficient(), 1.0e-12);
        assertEquals(1.0, spec.coefficient("p"), 1.0e-12);
        assertEquals(-1.0, spec.coefficient("a"), 1.0e-12);
        assertEquals("ab_to_p_q", spec.sourceReactionId());
    }

    @Test
    void rejectsATargetTheReactionDoesNotProduce()
    {
        assertThrows(IllegalArgumentException.class,
                () -> MetricSpec.fromReaction(abToP(), "q", MASS));
        assertThrows(IllegalArgumentException.class,
                () -> MetricSpec.of("p", List.of("a"), Map.of("a", -1.0), "custom"));
    }

    @Test
    void normalizesAStoichiometricReactionToAUnitTargetCoefficient()
    {
        // 2 A + B -> 2 P
        Reaction reaction = reaction("two_p",
                List.of(amount("a", 20.0), amount("b", 20.0)),
                List.of(amount("p", 100.0)));
        MetricSpec spec = MetricSpec.fromReaction(reaction, null, MASS);
        assertEquals(1.0, spec.targetCoefficient(), 1.0e-12);
        assertEquals(-1.0, spec.coefficient("a"), 1.0e-12);
        assertEquals(-0.5, spec.coefficient("b"), 1.0e-12);
        // A=10, B=3: A needs 10/1 = 10 equivalents, B 3/0.5 = 6 -> B limits
        assertEquals("b", spec.limitingReactant(Map.of("a", 10.0, "b", 3.0)));
    }

    @Test
    void snapsRoundedReferenceAmountsToUnitCoefficients()
    {
        // the shipped data lists "one mole of each participant" with rounded grams
        Reaction reaction = reaction("rounded",
                List.of(amount("a", 9.98), amount("b", 19.96)),
                List.of(amount("p", 49.9)));
        MetricSpec spec = MetricSpec.fromReaction(reaction, null, MASS);
        assertEquals(-1.0, spec.coefficient("a"), 1.0e-12);
        assertEquals(-1.0, spec.coefficient("b"), 1.0e-12);
        assertEquals(1.0, spec.targetCoefficient(), 1.0e-12);
    }

    @Test
    void handConfiguredSpecIsNormalized()
    {
        MetricSpec spec = MetricSpec.of("p", List.of("a", "b"),
                Map.of("a", -2.0, "b", -1.0, "p", 2.0), "custom");
        assertEquals(1.0, spec.targetCoefficient(), 1.0e-12);
        assertEquals(-1.0, spec.coefficient("a"), 1.0e-12);
        assertEquals(-0.5, spec.coefficient("b"), 1.0e-12);
        assertEquals("a", spec.limitingReactant(Map.of("a", 2.0, "b", 2.0)));
        assertTrue(spec.describe().contains("custom"));
    }

    @Test
    void indicatorsMatchTheHandCalculationForOneToOne()
    {
        MetricSpec spec = MetricSpec.fromReaction(abToP(), null, MASS);
        Map<String, Double> initial = Map.of("a", 10.0, "b", 4.0);
        Map<String, Double> current = Map.of("a", 6.0, "b", 0.0, "p", 4.0);
        Map<String, Double> feed = Map.of("a", 1.0, "b", 0.5);
        Map<String, Double> outlet = Map.of("a", 0.5, "b", 0.1);
        Map<String, Double> product = Map.of("p", 2.0, "q", 2.0);

        PlantIndicators indicators = PlantIndicators.compute(spec, initial, current, feed, outlet,
                product, MASS);
        assertEquals("p", indicators.targetProduct());
        assertEquals("b", indicators.limitingReactant());
        assertEquals(0.8, indicators.singlePassConversion(), 1.0e-12); // 1 - 0.1/0.5
        assertEquals(1.0, indicators.overallConversion(), 1.0e-12);    // (4-0)/4
        assertEquals(0.5, indicators.yieldMolar(), 1.0e-12);           // 2 product mol / 4
        assertEquals(100.0 / 80.0, indicators.yieldMass(), 1.0e-12);   // 100 g / (4 mol * 20 g/mol)
        assertEquals(1.0, indicators.selectivity(), 1.0e-12);
        assertEquals(100.0 / 180.0, indicators.purityByMass(), 1.0e-12);
        assertEquals(4.0, indicators.convertedLimitingMol(), 1.0e-12);
        assertEquals(4.0, indicators.targetFormedMol(), 1.0e-12);
        assertEquals(2.0, indicators.productTargetMol(), 1.0e-12);
        assertEquals(100.0, indicators.productTargetGrams(), 1.0e-9);
        assertEquals(180.0, indicators.productTotalGrams(), 1.0e-9);
    }

    @Test
    void indicatorsNormalizeTheStoichiometryForTwoAToBToTwoP()
    {
        // 2 A + B -> 2 P
        Reaction reaction = reaction("two_p",
                List.of(amount("a", 20.0), amount("b", 20.0)),
                List.of(amount("p", 100.0)));
        MetricSpec spec = MetricSpec.fromReaction(reaction, null, MASS);
        Map<String, Double> initial = Map.of("a", 10.0, "b", 3.0);
        Map<String, Double> current = Map.of("a", 4.0, "b", 0.0, "p", 6.0);
        Map<String, Double> feed = Map.of("a", 1.0, "b", 0.5);
        Map<String, Double> outlet = Map.of("a", 0.75, "b", 0.25);
        Map<String, Double> product = Map.of("p", 2.0, "q", 2.0);

        PlantIndicators indicators = PlantIndicators.compute(spec, initial, current, feed, outlet,
                product, MASS);
        assertEquals("b", indicators.limitingReactant());
        assertEquals(0.5, indicators.singlePassConversion(), 1.0e-12); // 1 - 0.25/0.5
        assertEquals(1.0, indicators.overallConversion(), 1.0e-12);    // (3-0)/3
        assertEquals(1.0, indicators.selectivity(), 1.0e-12);          // (6/1)/(3/0.5)
        assertEquals((2.0 / 1.0) / (3.0 / 0.5), indicators.yieldMolar(), 1.0e-12);
    }

    @Test
    void anotherTargetKeepsTheConversionAndSwitchesYieldAndPurity()
    {
        Reaction reaction = abToPAndQ();
        MetricSpec base = MetricSpec.fromReaction(reaction, null, MASS);
        MetricSpec other = MetricSpec.fromReaction(reaction, "q", MASS);
        Map<String, Double> initial = Map.of("a", 10.0, "b", 4.0);
        Map<String, Double> current = Map.of("a", 6.0, "b", 0.0, "p", 2.0, "q", 2.0);
        Map<String, Double> feed = Map.of("a", 1.0, "b", 0.5);
        Map<String, Double> outlet = Map.of("a", 0.5, "b", 0.1);
        Map<String, Double> product = Map.of("p", 2.0, "q", 3.0);

        PlantIndicators p = PlantIndicators.compute(base, initial, current, feed, outlet, product, MASS);
        PlantIndicators q = PlantIndicators.compute(other, initial, current, feed, outlet, product, MASS);
        assertEquals(p.singlePassConversion(), q.singlePassConversion(), 1.0e-12);
        assertEquals(p.overallConversion(), q.overallConversion(), 1.0e-12);
        assertEquals(p.limitingReactant(), q.limitingReactant());
        assertEquals("p", p.targetProduct());
        assertEquals("q", q.targetProduct());
        assertEquals(2.0 / 4.0, p.yieldMolar(), 1.0e-12);
        assertEquals(3.0 / 4.0, q.yieldMolar(), 1.0e-12);
        assertEquals(100.0 / 220.0, p.purityByMass(), 1.0e-9);
        assertEquals(120.0 / 220.0, q.purityByMass(), 1.0e-9);
    }

    @Test
    void emptyStateReturnsFiniteZerosInsteadOfNaN()
    {
        MetricSpec spec = MetricSpec.fromReaction(abToP(), null, MASS);
        PlantIndicators indicators = PlantIndicators.compute(spec, Map.of(), Map.of(), Map.of(),
                Map.of(), Map.of(), MASS);
        assertEquals("p", indicators.targetProduct());
        assertTrue(Double.isFinite(indicators.singlePassConversion()));
        assertTrue(Double.isFinite(indicators.overallConversion()));
        assertTrue(Double.isFinite(indicators.selectivity()));
        assertTrue(Double.isFinite(indicators.yieldMolar()));
        assertTrue(Double.isFinite(indicators.purityByMass()));
        assertEquals(0.0, indicators.singlePassConversion(), 0.0);
        assertEquals(0.0, indicators.overallConversion(), 0.0);
    }
}
