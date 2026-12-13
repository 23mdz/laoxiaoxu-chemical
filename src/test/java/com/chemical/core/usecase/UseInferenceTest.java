package com.chemical.core.usecase;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.hazard.Confidence;
import com.chemical.core.usecase.UseInference.ExplosiveEligibility;
import com.chemical.core.usecase.UseInference.InferredUse;
import com.chemical.core.usecase.UseInference.OxygenBalance;
import com.chemical.core.usecase.UseInference.Uses;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V7.2b use inference: the four acceptance points of the read-only use layer.
 *
 * <ul>
 *   <li>ammonium nitrate is inferred as fertiliser <em>and</em> explosive
 *       (oxidiser-component path) at the same time;</li>
 *   <li>arbitrary nitrogen-bearing formulas are inferred as a fertiliser;</li>
 *   <li>explosive eligibility is the oxygen-balance + heat-of-combustion gate
 *       (or the oxidiser-component gate), never a name lookup;</li>
 *   <li>a substance that matches no rule stays UNKNOWN instead of being
 *       guessed.</li>
 * </ul>
 *
 * <p>The fixtures are built from a formula and flags only, so the assertions
 * are arithmetic on the derived properties, not on the shipped catalog. No
 * test asserts synthesis / acquisition guidance: the layer only reports
 * ESTIMATED uses.</p>
 */
class UseInferenceTest
{
    private static final double OB_EPS = 0.01;
    private static final double DHC_EPS = 0.1;

    // ------------------------------------------------------------ rule table ----

    @Test
    void shippedRulesCoverTheEightDomainsAndAreEstimateOnly()
    {
        UseInference.loadBuiltin();
        List<UseRule> rules = UseInference.rules();
        assertTrue(rules.size() >= 10, "expected the shipped rule table, got " + rules.size());

        List<String> ids = UseInference.ruleIds();
        assertEquals(ids.size(), new HashSet<>(ids).size(), "rule ids must be unique: " + ids);
        assertEquals(Set.copyOf(UseDomain.ids()), Set.copyOf(UseInference.domains()),
                "the shipped rules must cover all eight domains");
        for (UseRule rule : rules)
        {
            assertEquals(Confidence.ESTIMATED, rule.confidence(),
                    rule.id() + " must be ESTIMATED (the layer never claims a measured use)");
            assertTrue(rule.match().conditionCount() > 0,
                    rule.id() + " must not be a catch-all rule");
        }
    }

    // -------------------------------------------------- ammonium nitrate anchor ----

    @Test
    void ammoniumNitrateIsBothFertilizerAndExplosive()
    {
        Uses uses = UseInference.infer(ammoniumNitrate());
        assertTrue(uses.known());
        assertEquals(Confidence.ESTIMATED, uses.confidence());
        assertEquals(List.of("fertilizer", "explosive"), uses.useIds(),
                "a substance can be fertiliser + explosive at once");
        assertEquals("fertilizer (estimated), explosive (estimated)", uses.summaryLine());

        InferredUse fertilizer = uses.use("fertilizer").orElseThrow();
        assertEquals("fertilizer_npk", fertilizer.ruleId());
        assertEquals("N_DOMINANT", fertilizer.params().get("grade"));
        assertEquals("4/5", fertilizer.params().get("strength"));
        assertEquals("35.00", fertilizer.params().get("total_wt_percent"));
        assertTrue(fertilizer.evidence().contains("N+P+K="),
                "the evidence must show the N/P/K total: " + fertilizer.evidence());

        InferredUse explosive = uses.use("explosive").orElseThrow();
        assertEquals("explosive_oxidizer_component", explosive.ruleId());
        assertEquals("oxidizer_component", explosive.params().get("role"));
        assertEquals("+19.99", explosive.params().get("ob_percent"),
                "the oxygen balance is still computable for the oxidiser component");
        assertFalse(explosive.params().containsKey("delta_hc_kj_per_mol"));

        ExplosiveEligibility eligibility = uses.explosive();
        assertTrue(eligibility.eligible());
        assertFalse(eligibility.energyEligible(),
                "ammonium nitrate takes the component path, not the energy gate");
        assertTrue(eligibility.oxidizerComponent());
        assertEquals("oxidizer_component", eligibility.role());
    }

    // --------------------------------------------------- random nitrogen fertiliser ----

    @Test
    void arbitraryNitrogenBearingFormulasInferFertilizer()
    {
        Random random = new Random(20261213L);
        for (int index = 0; index < 20; index++)
        {
            String formula = randomFormula(random, index);
            Uses uses = UseInference.infer(substance("v7use_n_" + index, formula,
                    SubstanceState.SOLID, Set.of()));
            assertTrue(uses.hasUse("fertilizer"),
                    "a formula with at least one N atom must infer fertiliser: " + formula);
            InferredUse fertilizer = uses.use("fertilizer").orElseThrow();
            assertEquals("fertilizer_npk", fertilizer.ruleId());
            assertEquals(Confidence.ESTIMATED, fertilizer.confidence());
            assertTrue(Double.parseDouble(fertilizer.params().get("n_wt_percent")) > 0.0,
                    "the inferred N content must be positive for " + formula);
        }
    }

    // ------------------------------------------------------ oxygen balance + heat ----

    @Test
    void oxygenBalanceIsTheChnoFormulaArithmetic()
    {
        OxygenBalance nitrate = UseInference.oxygenBalance("NH4NO3");
        assertTrue(nitrate.known());
        assertEquals(19.99, nitrate.percent(), OB_EPS);
        assertTrue(nitrate.label().startsWith("+"));

        OxygenBalance nitroglycerin = UseInference.oxygenBalance("C3H5N3O9");
        assertTrue(nitroglycerin.known());
        assertEquals(3.52, nitroglycerin.percent(), OB_EPS);

        OxygenBalance methane = UseInference.oxygenBalance("CH4");
        assertTrue(methane.known());
        assertEquals(-398.93, methane.percent(), OB_EPS);

        OxygenBalance carbonDioxide = UseInference.oxygenBalance("CO2");
        assertTrue(carbonDioxide.known());
        assertEquals(0.0, carbonDioxide.percent(), OB_EPS);
    }

    @Test
    void oxygenBalanceIsUnknownOutsideChno()
    {
        OxygenBalance chlorine = UseInference.oxygenBalance("CH3Cl");
        assertFalse(chlorine.known(), "Cl is outside the C/H/O/N oxygen-balance formula");
        assertTrue(chlorine.note().contains("Cl"), chlorine.note());

        OxygenBalance garbage = UseInference.oxygenBalance("Zz9");
        assertFalse(garbage.known());

        OxygenBalance missing = UseInference.oxygenBalance((String) null);
        assertFalse(missing.known());
        assertEquals("no formula", missing.note());
    }

    @Test
    void explosiveEligibilityUsesTheOxygenBalanceAndHeatGate()
    {
        // Nitroglycerin: |OB| is small, the estimated heat of combustion is
        // positive and the molecule has fuel elements -> energy-gate explosive.
        ExplosiveEligibility nitroglycerin = UseInference.explosionEligibility(
                substance("v7use_nitroglycerin", "C3H5N3O9", SubstanceState.LIQUID, Set.of()));
        assertTrue(nitroglycerin.eligible());
        assertTrue(nitroglycerin.energyEligible());
        assertFalse(nitroglycerin.oxidizerComponent());
        assertEquals("energy", nitroglycerin.role());
        assertTrue(nitroglycerin.deltaHcKnown());
        assertEquals(345.0, nitroglycerin.deltaHcKjPerMol(), DHC_EPS);
        assertEquals(3.52, nitroglycerin.oxygenBalance().percent(), OB_EPS);

        // Methane is combustible with a large heat of combustion, but its
        // oxygen balance is far outside the +/-80% window -> not an explosive.
        ExplosiveEligibility methane = UseInference.explosionEligibility(
                substance("v7use_methane", "CH4", SubstanceState.GAS, Set.of()));
        assertFalse(methane.eligible());
        assertFalse(methane.energyEligible());
        assertTrue(methane.reason().contains("window"), methane.reason());

        // Carbon dioxide has a known (zero) oxygen balance but no fuel element
        // and no heat of combustion -> not an explosive.
        ExplosiveEligibility carbonDioxide = UseInference.explosionEligibility(
                substance("v7use_co2", "CO2", SubstanceState.GAS, Set.of()));
        assertFalse(carbonDioxide.eligible());
        assertFalse(carbonDioxide.energyEligible());
        assertFalse(carbonDioxide.deltaHcKnown());

        // A formula outside C/H/O/N cannot even be oxygen-balanced.
        ExplosiveEligibility salt = UseInference.explosionEligibility(
                substance("v7use_nacl", "NaCl", SubstanceState.SOLID, Set.of()));
        assertFalse(salt.eligible());
        assertFalse(salt.oxygenBalance().known());
    }

    @Test
    void oxidizerComponentGateIsIndependentOfTheEnergyGate()
    {
        ExplosiveEligibility nitrate = UseInference.explosionEligibility(ammoniumNitrate());
        assertTrue(nitrate.eligible());
        assertFalse(nitrate.energyEligible(), "no heat-of-combustion value for NH4NO3");
        assertTrue(nitrate.oxidizerComponent());
        assertEquals("oxidizer_component", nitrate.role());

        // The formula-level oxidiser recogniser also catches a plain nitrate
        // salt: it is an oxygen carrier even without an authored flag.
        ExplosiveEligibility plainNitrate = UseInference.explosionEligibility(
                substance("v7use_plain_nitrate", "NaNO3", SubstanceState.SOLID, Set.of()));
        assertTrue(plainNitrate.oxidizerComponent());
        assertTrue(plainNitrate.eligible());
        assertFalse(plainNitrate.energyEligible());
    }

    // ----------------------------------------------------------------- UNKNOWN ----

    @Test
    void unmatchedSubstanceStaysUnknownInsteadOfBeingGuessed()
    {
        Uses uses = UseInference.infer(substance("v7use_liquid", "H2O",
                SubstanceState.LIQUID, Set.of()));
        assertFalse(uses.known());
        assertEquals(Confidence.UNKNOWN, uses.confidence());
        assertTrue(uses.uses().isEmpty(), "no rule may match an inert liquid");
        assertEquals("UNKNOWN", uses.summaryLine());
        assertTrue(uses.note().contains("UNKNOWN is not guessed"), uses.note());
        assertFalse(uses.explosive().eligible());
    }

    @Test
    void nullInputsAreHandledWithoutGuessing()
    {
        Uses uses = UseInference.infer(null);
        assertFalse(uses.known());
        assertEquals(Confidence.UNKNOWN, uses.confidence());
        assertEquals("", uses.substanceId());
        assertTrue(uses.uses().isEmpty());

        ExplosiveEligibility eligibility = UseInference.explosionEligibility(null);
        assertFalse(eligibility.eligible());
        assertFalse(eligibility.energyEligible());
    }

    @Test
    void nullFormulaIsUnknownForEveryDerivedProperty()
    {
        UseInference.clearCache();
        OxygenBalance balance = UseInference.oxygenBalance((Substance) null);
        assertFalse(balance.known());
        assertEquals(UseInference.UNKNOWN_OB, balance.percent());

        Uses uses = UseInference.infer(substance("v7use_no_formula", "", SubstanceState.LIQUID,
                Set.of()));
        assertFalse(uses.known());
        assertTrue(uses.uses().isEmpty());
        assertFalse(uses.oxygenBalance().known());
        assertFalse(uses.deltaHcKnown());
    }

    // ---------------------------------------------------------------- fixtures ----

    private static Substance ammoniumNitrate()
    {
        return substance("v7use_ammonium_nitrate", "NH4NO3", SubstanceState.SOLID,
                Set.of("oxidizer"));
    }

    private static String randomFormula(Random random, int index)
    {
        int carbon = random.nextInt(6);
        int hydrogen = random.nextInt(13);
        int nitrogen = 1 + random.nextInt(4);
        int oxygen = random.nextInt(6);
        StringBuilder formula = new StringBuilder();
        append(formula, "C", carbon);
        append(formula, "H", hydrogen);
        append(formula, "N", nitrogen);
        append(formula, "O", oxygen);
        return formula.toString();
    }

    private static void append(StringBuilder formula, String element, int count)
    {
        if (count <= 0) return;
        formula.append(element);
        if (count > 1) formula.append(count);
    }

    private static Substance substance(String id, String formula, SubstanceState state,
                                       Set<String> flags)
    {
        return new Substance(id, formula, id, id, state, 0xFFFFFFFF,
                1.0, 100.0, 0.0, 100.0, flags);
    }
}
