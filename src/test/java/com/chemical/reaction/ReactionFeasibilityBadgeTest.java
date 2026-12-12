package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.thermo.impl.GibbsFeasibility;
import com.chemical.core.thermo.impl.GibbsFeasibility.Feasibility;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P6b.5b: the JEI reaction badge text/colour and the "unknown is not
 * infeasible" invariant. The screen is derived from the same bundled formation
 * table the command uses, so these assertions run without Minecraft bootstrap.
 *
 * <p>H2 + 1/2 O2 ⇌ H2O at 298.15 K: formation ΔG°f(H2O) = -237.13 kJ/mol, so
 * the formation direction is FEASIBLE, the decomposition is INFEASIBLE, and a
 * reaction that declares the ELECTROLYSES vessel flag may run on external
 * electric work. Benzene is UNKNOWN in the bundled table, and a substance that
 * is not in the table at all is UNKNOWN as well.</p>
 */
class ReactionFeasibilityBadgeTest
{
    private static final double WATER_MOLAR = 18.015;
    private static final double HYDROGEN_MOLAR = 2.016;
    private static final double OXYGEN_MOLAR = 32.0;
    private static final double BENZENE_MOLAR = 78.11;

    private static final Map<String, Boolean> OWNED_SUBSTANCES = new LinkedHashMap<>();

    @BeforeAll
    static void registerSubstances()
    {
        ensureSubstance("water", "H2O", WATER_MOLAR);
        ensureSubstance("hydrogen", "H2", HYDROGEN_MOLAR);
        ensureSubstance("oxygen", "O2", OXYGEN_MOLAR);
        ensureSubstance("benzene", "C6H6", BENZENE_MOLAR);
        ensureSubstance("badge_zero_a", "ZA", 10.0);
        ensureSubstance("badge_zero_b", "ZB", 10.0);
        ensureSubstance("badge_missing", "XX", 10.0);
    }

    @AfterAll
    static void cleanup()
    {
        for (Map.Entry<String, Boolean> entry : OWNED_SUBSTANCES.entrySet())
            if (Boolean.TRUE.equals(entry.getValue())) SubstanceManager.remove(entry.getKey());
        OWNED_SUBSTANCES.clear();
    }

    @Test
    void waterFormationIsAFeasibleGreenBadge()
    {
        ReactionFeasibility.Badge badge = ReactionFeasibility.badge(
                reaction("badge_water_formation",
                        List.of(amount("hydrogen", HYDROGEN_MOLAR), amount("oxygen", OXYGEN_MOLAR)),
                        List.of(amount("water", WATER_MOLAR))),
                GibbsFeasibility.loadBundled());
        assertEquals(Feasibility.FEASIBLE, badge.feasibility());
        assertEquals("FEASIBLE", badge.text());
        assertEquals(ReactionFeasibility.FEASIBLE_COLOR, badge.color());
        assertTrue(badge.known(), "a computed FEASIBLE badge is known data");
    }

    @Test
    void waterDecompositionIsAInfeasibleRedBadge()
    {
        ReactionFeasibility.Badge badge = ReactionFeasibility.badge(
                reaction("badge_water_decomposition",
                        List.of(amount("water", WATER_MOLAR)),
                        List.of(amount("hydrogen", HYDROGEN_MOLAR),
                                amount("oxygen", OXYGEN_MOLAR / 2.0))),
                GibbsFeasibility.loadBundled());
        assertEquals(Feasibility.INFEASIBLE, badge.feasibility());
        assertEquals("INFEASIBLE", badge.text());
        assertEquals(ReactionFeasibility.INFEASIBLE_COLOR, badge.color());
    }

    @Test
    void reactionDeclaringElectrolysisIsFeasibleNotInfeasible()
    {
        ReactionFeasibility.Badge badge = ReactionFeasibility.badge(
                reaction("badge_water_electrolysis",
                        List.of(amount("water", WATER_MOLAR)),
                        List.of(amount("hydrogen", HYDROGEN_MOLAR),
                                amount("oxygen", OXYGEN_MOLAR / 2.0)),
                        "ELECTROLYSES"),
                GibbsFeasibility.loadBundled());
        assertEquals(Feasibility.FEASIBLE, badge.feasibility());
        assertEquals("FEASIBLE", badge.text());
        assertNotEquals("INFEASIBLE", badge.text());
    }

    @Test
    void nearZeroDeltaGIsAnEquilibriumYellowBadge()
    {
        GibbsFeasibility table = new GibbsFeasibility(List.of(
                new GibbsFeasibility.FormationData("badge_zero_a", 0.0, "unit test",
                        GibbsFeasibility.Confidence.LITERATURE),
                new GibbsFeasibility.FormationData("badge_zero_b", 0.0, "unit test",
                        GibbsFeasibility.Confidence.LITERATURE)));
        ReactionFeasibility.Badge badge = ReactionFeasibility.badge(
                reaction("badge_equilibrium",
                        List.of(amount("badge_zero_a", 10.0)),
                        List.of(amount("badge_zero_b", 10.0))),
                table);
        assertEquals(Feasibility.EQUILIBRIUM, badge.feasibility());
        assertEquals("EQUILIBRIUM", badge.text());
        assertEquals(ReactionFeasibility.EQUILIBRIUM_COLOR, badge.color());
    }

    @Test
    void unknownFormationRendersQuestionMarkAndIsNeverInfeasible()
    {
        ReactionFeasibility.Badge badge = ReactionFeasibility.badge(
                reaction("badge_unknown_benzene",
                        List.of(amount("benzene", BENZENE_MOLAR)),
                        List.of(amount("hydrogen", HYDROGEN_MOLAR))),
                GibbsFeasibility.loadBundled());
        assertEquals(Feasibility.UNKNOWN, badge.feasibility(), "benzene is UNKNOWN in the table");
        assertEquals("?", badge.text());
        assertEquals(ReactionFeasibility.UNKNOWN_COLOR, badge.color());
        assertFalse(badge.known());
        assertNotEquals("INFEASIBLE", badge.text(),
                "missing formation data must not be displayed as infeasible");
    }

    @Test
    void substanceMissingFromTheFormationTableIsUnknownNotInfeasible()
    {
        ReactionFeasibility.Badge badge = ReactionFeasibility.badge(
                reaction("badge_missing_entry",
                        List.of(amount("badge_missing", 10.0)),
                        List.of(amount("badge_zero_a", 10.0))),
                GibbsFeasibility.loadBundled());
        assertNotNull(badge);
        assertEquals(Feasibility.UNKNOWN, badge.feasibility());
        assertEquals(ReactionFeasibility.UNKNOWN_BADGE, badge.text());
        assertNotEquals("INFEASIBLE", badge.text());
    }

    @Test
    void electrolysisDoesNotTurnUnknownIntoAValue()
    {
        ReactionFeasibility.Badge badge = ReactionFeasibility.badge(
                reaction("badge_unknown_electrolysis",
                        List.of(amount("benzene", BENZENE_MOLAR)),
                        List.of(amount("hydrogen", HYDROGEN_MOLAR)),
                        "ELECTROLYSES"),
                GibbsFeasibility.loadBundled());
        assertEquals(Feasibility.UNKNOWN, badge.feasibility());
        assertEquals("?", badge.text());
    }

    @Test
    void everyStateHasADistinctTextAndColourMapping()
    {
        assertEquals("FEASIBLE", ReactionFeasibility.badgeText(Feasibility.FEASIBLE));
        assertEquals("INFEASIBLE", ReactionFeasibility.badgeText(Feasibility.INFEASIBLE));
        assertEquals("EQUILIBRIUM", ReactionFeasibility.badgeText(Feasibility.EQUILIBRIUM));
        assertEquals("?", ReactionFeasibility.badgeText(Feasibility.UNKNOWN));

        assertEquals(ReactionFeasibility.FEASIBLE_COLOR,
                ReactionFeasibility.badgeColor(Feasibility.FEASIBLE));
        assertEquals(ReactionFeasibility.INFEASIBLE_COLOR,
                ReactionFeasibility.badgeColor(Feasibility.INFEASIBLE));
        assertEquals(ReactionFeasibility.EQUILIBRIUM_COLOR,
                ReactionFeasibility.badgeColor(Feasibility.EQUILIBRIUM));
        assertEquals(ReactionFeasibility.UNKNOWN_COLOR,
                ReactionFeasibility.badgeColor(Feasibility.UNKNOWN));
        assertEquals(4, Stream.of(
                        ReactionFeasibility.FEASIBLE_COLOR,
                        ReactionFeasibility.INFEASIBLE_COLOR,
                        ReactionFeasibility.EQUILIBRIUM_COLOR,
                        ReactionFeasibility.UNKNOWN_COLOR)
                .distinct().count(), "the four states need four distinct colours");
    }

    @Test
    void stoichiometryUsesDeclaredGramsAndMolarMass()
    {
        Map<String, Double> stoichiometry = ReactionFeasibility.stoichiometry(
                reaction("badge_stoichiometry",
                        List.of(amount("badge_zero_a", 10.0)),
                        List.of(amount("badge_zero_b", 10.0))));
        assertNotNull(stoichiometry);
        assertEquals(-1.0, stoichiometry.get("badge_zero_a"), 1.0e-9);
        assertEquals(1.0, stoichiometry.get("badge_zero_b"), 1.0e-9);

        Reaction empty = reaction("badge_empty", List.of(), List.of());
        assertNull(ReactionFeasibility.stoichiometry(empty),
                "no declared inputs/outputs means no Gibbs screen (UNKNOWN, not zero delta G)");
    }

    private static void ensureSubstance(String id, String formula, double molarMass)
    {
        if (SubstanceManager.get(id).isPresent())
        {
            OWNED_SUBSTANCES.put(id, false);
            return;
        }
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.LIQUID,
                0xFF88AACC, 1.0, molarMass, 0.0, 100.0, Set.of("test")));
        OWNED_SUBSTANCES.put(id, true);
    }

    private static Reaction.Amount amount(String id, double grams)
    {
        return new Reaction.Amount(id, grams, 0.0, 1.0, "container");
    }

    private static Reaction reaction(String id, List<Reaction.Amount> inputs,
                                     List<Reaction.Amount> outputs, String... flags)
    {
        return new Reaction(id, id, id, "none", inputs, List.of(), List.of(flags),
                20.0, 200.0, false, false, false, 100, 0.0, null, null, outputs, 0,
                List.of(), List.of());
    }
}
