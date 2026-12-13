package com.chemical.client;

import com.chemical.reaction.Reaction;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V10.3/17.3: pure JUnit coverage of the reactor kinetics summary.
 *
 * <p>The test builds {@link Reaction} records directly (no registry, no data
 * pack load) and pins the one-line contract: Ea in kJ/mol, the sorted explicit
 * orders, ΔH in kJ/mol and E° (or {@code n/a}).</p>
 */
class KineticsSummaryTest
{
    private static Reaction reaction(double enthalpyKj, Reaction.Kinetics kinetics)
    {
        return new Reaction("test_reaction", "Test", "测试", "none",
                List.of(), List.of(), List.of(), 0.0, 100.0,
                false, false, false, 0,
                enthalpyKj, kinetics, new Reaction.Condition(0.0, 14.0, 0.0, 10_000.0),
                List.of(), 0, List.of());
    }

    private static Reaction.Kinetics kinetics(double eaKj, Map<String, Integer> orders)
    {
        return new Reaction.Kinetics(0.002, eaKj, false, 1.0, orders, Reaction.Solver.ODE);
    }

    @Test
    void oneLineCarriesEaOrdersEnthalpyAndPotential()
    {
        Map<String, Integer> orders = new LinkedHashMap<>();
        orders.put("ethanol", 1);
        orders.put("acetic_acid", 1);
        Reaction reaction = reaction(-52.0, kinetics(50.0, orders));
        assertEquals("Ea 50.0 kJ/mol · orders: acetic_acid=1, ethanol=1"
                        + " · ΔH -52.0 kJ/mol · E° n/a",
                KineticsSummary.line(reaction));
    }

    @Test
    void explicitPotentialRendersThreeDecimals()
    {
        Reaction reaction = reaction(-52.0, kinetics(50.0, Map.of("ethanol", 1)));
        assertEquals("Ea 50.0 kJ/mol · orders: ethanol=1 · ΔH -52.0 kJ/mol · E° 1.230 V",
                KineticsSummary.line(reaction, 1.23));
    }

    @Test
    void missingKineticsAndEnthalpyFallBackToNotAvailable()
    {
        assertEquals("Ea n/a · orders: n/a · ΔH n/a · E° n/a",
                KineticsSummary.line(reaction(0.0, null)));
        assertEquals("Ea n/a · orders: n/a · ΔH n/a · E° n/a",
                KineticsSummary.line(reaction(Double.NaN, null)));
    }

    @Test
    void nullReactionIsAllNotAvailable()
    {
        assertEquals("Ea n/a · orders: n/a · ΔH n/a · E° n/a",
                KineticsSummary.line(null));
        assertEquals("Ea n/a · orders: n/a · ΔH n/a · E° n/a",
                KineticsSummary.line(null, 1.23));
    }

    @Test
    void emptyOrdersAndZeroActivationStayExplicit()
    {
        Reaction reaction = reaction(-10.0, kinetics(0.0, Map.of()));
        assertEquals("Ea 0.0 kJ/mol · orders: n/a · ΔH -10.0 kJ/mol · E° n/a",
                KineticsSummary.line(reaction));
    }

    @Test
    void ordersAreSortedSoTheLineIsStable()
    {
        Reaction.Kinetics kinetics = kinetics(12.5, Map.of("water", 2, "carbon_dioxide", 1));
        assertEquals("carbon_dioxide=1, water=2", KineticsSummary.orders(kinetics));
        Map<String, Integer> reversed = new LinkedHashMap<>();
        reversed.put("water", 2);
        reversed.put("carbon_dioxide", 1);
        assertEquals("carbon_dioxide=1, water=2",
                KineticsSummary.orders(kinetics(12.5, reversed)));
        assertTrue(KineticsSummary.line(reaction(0.0, kinetics)).contains("Ea 12.5 kJ/mol"));
    }

    @Test
    void nonFiniteFieldsRenderNotAvailable()
    {
        assertEquals("n/a", KineticsSummary.enthalpy(Double.NaN));
        assertEquals("n/a", KineticsSummary.enthalpy(0.0));
        assertEquals("n/a", KineticsSummary.potential(Double.POSITIVE_INFINITY));
        assertEquals("-12.3 kJ/mol", KineticsSummary.enthalpy(-12.3));
        assertEquals("0.000 V", KineticsSummary.potential(0.0));
        assertEquals("n/a", KineticsSummary.activationEnergy(null));
    }
}
