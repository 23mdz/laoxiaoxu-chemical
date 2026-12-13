package com.chemical.chemistry.hazard;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.HazardRegistry;
import com.chemical.core.species.impl.SpeciesExtras;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V1.1/V7.3 acceptance: the 20 original textbook hazard anchors, the 10 V7.3
 * expanded anchors (F, S, CN, NOx, halogen, peroxide, azide, nitro, NCl3),
 * the four-field assessment for all 208 shipped substances, handwritten
 * precedence, UNKNOWN discipline and the data-driven rule loading.
 * Pure JUnit: the classifier and the hazard table read classpath resources
 * only.
 */
class HazardClassifierTest
{
    private static final String TEST_WHERE = "hazard-classifier-test";

    @BeforeEach
    void reloadTables()
    {
        HazardClassifier.reload();
        HazardRegistry.reload();
    }

    // ------------------------------------------- 20 textbook anchors ----

    @Test
    void anchorChlorine()
    {
        assertAnchor(HazardRegistry.assessment("chlorine"),
                3, 0, 5, 1, ToxicClass.CORROSIVE_GAS, Route.INHALE, Confidence.LITERATURE, 9);
    }

    @Test
    void anchorHydrogenChloride()
    {
        assertAnchor(HazardRegistry.assessment("hydrogen_chloride"),
                4, 0, 4, 0, ToxicClass.CORROSIVE_GAS, Route.INHALE, Confidence.LITERATURE, 8);
    }

    @Test
    void anchorSodiumHydroxide()
    {
        // The six toxic classes do not contain "caustic": the corrosion level
        // carries NaOH's hazard and the class stays UNKNOWN instead of guessed.
        assertAnchor(HazardRegistry.assessment("sodium_hydroxide"),
                4, 0, 1, 0, ToxicClass.UNKNOWN, Route.CONTACT, Confidence.LITERATURE, 5);
    }

    @Test
    void anchorSulfuricAcid()
    {
        assertAnchor(HazardRegistry.assessment("sulfuric_acid"),
                5, 0, 2, 1, ToxicClass.UNKNOWN, Route.CONTACT, Confidence.LITERATURE, 8);
    }

    @Test
    void anchorNitricAcid()
    {
        assertAnchor(HazardRegistry.assessment("nitric_acid"),
                4, 0, 2, 4, ToxicClass.UNKNOWN, Route.CONTACT, Confidence.LITERATURE, 10);
    }

    @Test
    void anchorHydrofluoricAcid()
    {
        // HF is not in the 208 shipped substances; the anchor runs through the
        // public classifier API exactly as a data pack entry would.
        assertAnchor(HazardClassifier.classify(substance("hydrofluoric_acid", "HF",
                        SubstanceState.GAS, "toxic", "corrosive")),
                5, 0, 5, 0, ToxicClass.FLUORIDE, Route.INHALE, Confidence.LITERATURE, 10);
    }

    @Test
    void anchorHydrogenCyanide()
    {
        assertAnchor(HazardRegistry.assessment("hydrogen_cyanide"),
                0, 4, 5, 0, ToxicClass.ASPHYXIANT, Route.INHALE, Confidence.LITERATURE, 9);
    }

    @Test
    void anchorCarbonMonoxide()
    {
        assertAnchor(HazardRegistry.assessment("carbon_monoxide"),
                0, 4, 5, 0, ToxicClass.ASPHYXIANT, Route.INHALE, Confidence.LITERATURE, 9);
    }

    @Test
    void anchorSulfurDioxide()
    {
        assertAnchor(HazardRegistry.assessment("sulfur_dioxide"),
                2, 0, 4, 0, ToxicClass.PULMONARY_IRRITANT, Route.INHALE, Confidence.LITERATURE, 6);
    }

    @Test
    void anchorAmmonia()
    {
        assertAnchor(HazardRegistry.assessment("ammonia"),
                2, 1, 4, 0, ToxicClass.PULMONARY_IRRITANT, Route.INHALE, Confidence.LITERATURE, 7);
    }

    @Test
    void anchorHydrogenPeroxide()
    {
        assertAnchor(HazardRegistry.assessment("hydrogen_peroxide"),
                3, 0, 2, 4, ToxicClass.UNKNOWN, Route.CONTACT, Confidence.LITERATURE, 9);
    }

    @Test
    void anchorMethane()
    {
        assertAnchor(HazardRegistry.assessment("methane"),
                0, 5, 0, 1, ToxicClass.UNKNOWN, Route.INHALE, Confidence.LITERATURE, 6);
    }

    @Test
    void anchorHydrogen()
    {
        assertAnchor(HazardRegistry.assessment("hydrogen"),
                0, 5, 0, 2, ToxicClass.UNKNOWN, Route.INHALE, Confidence.LITERATURE, 7);
    }

    @Test
    void anchorEthanol()
    {
        assertAnchor(HazardRegistry.assessment("ethanol"),
                0, 3, 1, 0, ToxicClass.UNKNOWN, Route.CONTACT, Confidence.LITERATURE, 4);
    }

    @Test
    void anchorAcetone()
    {
        assertAnchor(HazardRegistry.assessment("acetone"),
                0, 3, 1, 0, ToxicClass.UNKNOWN, Route.CONTACT, Confidence.LITERATURE, 4);
    }

    @Test
    void anchorBenzene()
    {
        assertAnchor(HazardRegistry.assessment("benzene"),
                0, 3, 4, 0, ToxicClass.SYSTEMIC_POISON, Route.INHALE, Confidence.LITERATURE, 7);
    }

    @Test
    void anchorToluene()
    {
        assertAnchor(HazardRegistry.assessment("toluene"),
                0, 3, 2, 0, ToxicClass.SYSTEMIC_POISON, Route.INHALE, Confidence.LITERATURE, 5);
    }

    @Test
    void anchorMethanol()
    {
        assertAnchor(HazardRegistry.assessment("methanol"),
                0, 3, 3, 0, ToxicClass.SYSTEMIC_POISON, Route.INGEST, Confidence.LITERATURE, 6);
    }

    @Test
    void anchorSodiumHypochlorite()
    {
        assertAnchor(HazardRegistry.assessment("sodium_hypochlorite"),
                3, 0, 3, 3, ToxicClass.UNKNOWN, Route.CONTACT, Confidence.LITERATURE, 9);
    }

    @Test
    void anchorPhosgene()
    {
        assertAnchor(HazardClassifier.classify(substance("phosgene", "COCl2",
                        SubstanceState.GAS, "toxic")),
                0, 0, 5, 0, ToxicClass.PULMONARY_IRRITANT, Route.INHALE, Confidence.LITERATURE, 5);
    }

    // ------------------------------------------- V7.3 expanded anchors ----

    @Test
    void anchorHydrogenSulfide()
    {
        assertAnchor(HazardRegistry.assessment("hydrogen_sulfide"),
                0, 4, 5, 0, ToxicClass.ASPHYXIANT, Route.INHALE, Confidence.LITERATURE, 9);
    }

    @Test
    void anchorNitrogenDioxide()
    {
        // Handwritten GHS03/GHS05/GHS06 levels blend with the irritant_gas class.
        assertAnchor(HazardRegistry.assessment("nitrogen_dioxide"),
                3, 0, 4, 2, ToxicClass.PULMONARY_IRRITANT, Route.INHALE, Confidence.LITERATURE, 9);
    }

    @Test
    void anchorSulfurTrioxide()
    {
        // SO3 (shipped, liquid) previously fell through to the generic corrosive
        // rule; V7.3 adds the dehydrating sulfur-oxide reading.
        assertAnchor(HazardRegistry.assessment("sulfur_trioxide"),
                4, 0, 4, 2, ToxicClass.PULMONARY_IRRITANT, Route.INHALE, Confidence.LITERATURE, 10);
    }

    @Test
    void anchorIodine()
    {
        // Solid halogen: the halogen_agent rule only covers gas/liquid.
        assertAnchor(HazardRegistry.assessment("iodine"),
                3, 0, 5, 0, ToxicClass.CORROSIVE_GAS, Route.INGEST, Confidence.LITERATURE, 8);
    }

    @Test
    void anchorNitrobenzene()
    {
        // Structure + element match: the authored "nitro" tag on C6H5NO2.
        assertAnchor(HazardRegistry.assessment("nitrobenzene"),
                0, 2, 4, 1, ToxicClass.SYSTEMIC_POISON, Route.INHALE, Confidence.ESTIMATED, 7);
    }

    @Test
    void anchorNitrogenTrichloride()
    {
        assertAnchor(HazardClassifier.classify(substance("nitrogen_trichloride", "NCl3",
                        SubstanceState.GAS, "toxic")),
                3, 0, 4, 5, ToxicClass.PULMONARY_IRRITANT, Route.INHALE, Confidence.ESTIMATED, 12);
    }

    @Test
    void anchorSodiumFluoride()
    {
        assertAnchor(HazardClassifier.classify(substance("sodium_fluoride", "NaF",
                        SubstanceState.SOLID, "toxic")),
                2, 0, 4, 0, ToxicClass.FLUORIDE, Route.INGEST, Confidence.ESTIMATED, 6);
    }

    @Test
    void anchorPotassiumCyanide()
    {
        assertAnchor(HazardClassifier.classify(substance("potassium_cyanide", "KCN",
                        SubstanceState.SOLID, "toxic")),
                0, 0, 5, 0, ToxicClass.ASPHYXIANT, Route.INGEST, Confidence.LITERATURE, 5);
    }

    @Test
    void anchorSodiumAzide()
    {
        assertAnchor(HazardClassifier.classify(substance("sodium_azide", "NaN3",
                        SubstanceState.SOLID, "toxic")),
                0, 0, 4, 5, ToxicClass.ASPHYXIANT, Route.INGEST, Confidence.ESTIMATED, 9);
    }

    @Test
    void anchorBenzoylPeroxide()
    {
        // C14H10O4 has no useful formula regex: the peroxide tag is the
        // structure signal, so the anchor passes an explicit extras snapshot.
        SpeciesExtras extras = new SpeciesExtras(List.of("peroxide"),
                List.of(), List.of(), List.of());
        assertAnchor(HazardClassifier.classify(substance("benzoyl_peroxide", "C14H10O4",
                        SubstanceState.SOLID, "oxidizer"), null, extras),
                2, 0, 2, 4, ToxicClass.UNKNOWN, Route.CONTACT, Confidence.ESTIMATED, 8);
    }

    // ------------------------------------ 208-substance contract ----

    @Test
    void everyShippedSubstanceReturnsTheFourFieldAssessment()
    {
        Set<String> ids = HazardRegistry.assessmentIds();
        assertEquals(208, ids.size(), "the shipped catalog must resolve 208 substances, got " + ids.size());

        int known = 0;
        int unknown = 0;
        for (String id : ids)
        {
            HazardAssessment assessment = HazardRegistry.assessment(id);
            assertNotNull(assessment, id + " must never resolve to a null assessment");
            assertInRange(id, "corrosive", assessment.corrosiveLevel());
            assertInRange(id, "flammable", assessment.flammableLevel());
            assertInRange(id, "toxic", assessment.toxicLevel());
            assertInRange(id, "reactive", assessment.reactiveLevel());
            assertNotNull(assessment.toxicClass(), id + " class");
            assertNotNull(assessment.route(), id + " route");
            assertNotNull(assessment.confidence(), id + " confidence");
            assertEquals(assessment.isKnown(), assessment.confidence() != Confidence.UNKNOWN);
            if (assessment.isKnown()) known++;
            else unknown++;
        }
        assertEquals(ids.size(), known + unknown);
        assertTrue(known >= 100,
                "handwritten + rules must classify most of the catalog; got " + known + "/" + ids.size());
        assertTrue(unknown > 0,
                "the classifier must leave some ids UNKNOWN instead of guessing (got none)");
        // The six toxic classes and all three real routes are exercised by the
        // shipped data + rules; nerve_agent is covered by its own rule test.
        Set<ToxicClass> classes = new HashSet<>();
        Set<Route> routes = new HashSet<>();
        for (String id : ids)
        {
            HazardAssessment assessment = HazardRegistry.assessment(id);
            classes.add(assessment.toxicClass());
            routes.add(assessment.route());
        }
        // The shipped catalog reaches four of the six toxic classes; FLUORIDE
        // needs an HF entry and NERVE_AGENT an organophosphate, both covered by
        // the dedicated anchor / rule tests above because neither is shipped.
        assertTrue(classes.containsAll(Set.of(ToxicClass.CORROSIVE_GAS, ToxicClass.ASPHYXIANT,
                ToxicClass.PULMONARY_IRRITANT, ToxicClass.SYSTEMIC_POISON)),
                "shipped data must reach four of the six toxic classes: " + classes);
        assertTrue(routes.containsAll(Set.of(Route.INHALE, Route.CONTACT, Route.INGEST)),
                "all three exposure routes must be reachable: " + routes);
    }

    @Test
    void unknownSubstancesNeverGuess()
    {
        assertEquals(HazardAssessment.UNKNOWN, HazardRegistry.assessment("no_such_substance"));
        assertEquals(HazardAssessment.UNKNOWN, HazardRegistry.assessment((String) null));
        assertEquals(HazardAssessment.UNKNOWN, HazardRegistry.assessment((Substance) null));
        assertEquals(HazardAssessment.UNKNOWN, HazardClassifier.classify(null));
        HazardAssessment inert = HazardClassifier.classify(
                substance("unobtainium", "Zz9", SubstanceState.SOLID));
        assertEquals(HazardAssessment.UNKNOWN, inert);
        assertFalse(inert.isKnown());
        assertEquals(-1, inert.corrosiveLevel());
        assertEquals(ToxicClass.UNKNOWN, inert.toxicClass());
        assertEquals(Route.UNKNOWN, inert.route());
        assertEquals(Confidence.UNKNOWN, inert.confidence());
        // A shipped substance the rules do not cover is UNKNOWN too; its
        // legacy flag-derived level remains available through level().
        HazardAssessment water = HazardRegistry.assessment("water");
        assertEquals(Confidence.UNKNOWN, water.confidence());
        assertEquals(HazardAssessment.UNKNOWN_LEVEL, water.corrosiveLevel());
    }

    // ------------------------------------ precedence + data-driven ----

    @Test
    void handwrittenLevelsWinOverTheRules()
    {
        HazardAssessment shipped = HazardRegistry.assessment("ethanol");
        assertEquals(3, shipped.flammableLevel(), "the handwritten ethanol level 3 must win");
        assertEquals(Confidence.LITERATURE, shipped.confidence());

        // Same substance without handwritten data: the solvent rule estimates 4.
        HazardAssessment estimated = HazardClassifier.classify(
                substance("ethanol", "C2H5OH", SubstanceState.LIQUID, "flammable", "solvent"));
        assertEquals(4, estimated.flammableLevel());
        assertEquals(Confidence.ESTIMATED, estimated.confidence());
        assertNotEquals(shipped.flammableLevel(), estimated.flammableLevel());
    }

    @Test
    void handwrittenClassAndRouteWinOverTheRules()
    {
        HazardAnnotation written = new HazardAnnotation(2, 0, 5, 0,
                ToxicClass.SYSTEMIC_POISON, Route.INGEST);
        HazardAssessment blended = HazardClassifier.classify(
                substance("chlorine", "Cl2", SubstanceState.GAS, "toxic"), written);
        assertEquals(2, blended.corrosiveLevel());
        assertEquals(5, blended.toxicLevel());
        assertEquals(ToxicClass.SYSTEMIC_POISON, blended.toxicClass());
        assertEquals(Route.INGEST, blended.route());
        assertEquals(Confidence.LITERATURE, blended.confidence());

        // Rule-only classification of the same substance stays the literature
        // corrosive-gas reading, so the override above is real.
        HazardAssessment rulesOnly = HazardClassifier.classify(
                substance("chlorine", "Cl2", SubstanceState.GAS, "toxic"));
        assertEquals(ToxicClass.CORROSIVE_GAS, rulesOnly.toxicClass());
        assertEquals(Route.INHALE, rulesOnly.route());
        assertEquals(Confidence.LITERATURE, rulesOnly.confidence());
    }

    @Test
    void shippedRulesStayInTheDataDrivenRange()
    {
        int count = HazardClassifier.ruleCount();
        assertTrue(count >= HazardClassifier.MIN_SHIPPED_RULES && count <= HazardClassifier.MAX_SHIPPED_RULES,
                "shipped rules must stay in " + HazardClassifier.MIN_SHIPPED_RULES + ".."
                        + HazardClassifier.MAX_SHIPPED_RULES + ", got " + count);
        List<String> ids = HazardClassifier.ruleIds();
        assertEquals(count, ids.size());
        assertEquals(count, new HashSet<>(ids).size(), "rule ids must be unique: " + ids);
        assertTrue(HazardClassifier.ruleIds().contains("corrosive_generic"));
        assertTrue(HazardClassifier.ruleIds().contains("asphyxiant_gas"));
        // V7.3 coverage: at least 25 rules, including the new classes.
        assertTrue(count >= 25, "V7.3 requires >=25 shipped rules, got " + count);
        assertTrue(HazardClassifier.ruleIds().containsAll(List.of(
                "halogen_solid", "fluoride_salt", "cyanide_salt", "sulfur_oxide",
                "nitrous_oxide", "organic_peroxide", "azide", "nitrogen_trichloride",
                "nitro_compound")), "missing V7.3 rule ids: " + HazardClassifier.ruleIds());
    }

    @Test
    void aDataPackCanAppendRulesWithoutReplacingTheShippedOnes()
    {
        String json = """
                {"rules": [
                  {"id": "v73_data_pack_extra",
                   "match": {"formula_regex": "^Zz7$"},
                   "output": {"reactive": 3, "route": "contact", "confidence": "ESTIMATED"}}
                ]}
                """;
        try
        {
            int shipped = HazardClassifier.ruleCount();
            HazardClassifier.extendRulesJson(json, TEST_WHERE);
            assertEquals(shipped + 1, HazardClassifier.ruleCount(), "extension must append");
            HazardAssessment extra = HazardClassifier.classify(
                    substance("v73_extra_target", "Zz7", SubstanceState.SOLID));
            assertEquals(3, extra.reactiveLevel());
            assertEquals(Route.CONTACT, extra.route());
            assertEquals(Confidence.ESTIMATED, extra.confidence());
            assertTrue(HazardClassifier.ruleIds().contains("corrosive_generic"),
                    "built-in rules must survive an extension");

            // Re-appending the same id is rejected: the first copy wins.
            HazardClassifier.extendRulesJson(json, TEST_WHERE);
            assertEquals(shipped + 1, HazardClassifier.ruleCount());
        }
        finally
        {
            HazardClassifier.reload();
        }
        assertEquals(27, HazardClassifier.ruleCount(), "the shipped table must be restored");
    }

    @Test
    void aDataPackRuleLoadsAndClassifies()
    {
        String json = """
                {"rules": [
                  {"id": "unit_test_rule",
                   "match": {"formula_regex": "^Zz1$"},
                   "output": {"corrosive": 1, "toxic": 2, "toxic_class": "fluoride",
                              "route": "ingest", "confidence": "ESTIMATED"}}
                ]}
                """;
        try
        {
            HazardClassifier.applyRulesJson(json, TEST_WHERE);
            assertEquals(1, HazardClassifier.ruleCount());
            HazardAssessment assessment = HazardClassifier.classify(
                    substance("test_reagent", "Zz1", SubstanceState.SOLID));
            assertEquals(1, assessment.corrosiveLevel());
            assertEquals(0, assessment.flammableLevel());
            assertEquals(2, assessment.toxicLevel());
            assertEquals(ToxicClass.FLUORIDE, assessment.toxicClass());
            assertEquals(Route.INGEST, assessment.route());
            assertEquals(Confidence.ESTIMATED, assessment.confidence());
        }
        finally
        {
            HazardClassifier.reload();
        }
        assertTrue(HazardClassifier.ruleCount() >= HazardClassifier.MIN_SHIPPED_RULES,
                "reload must restore the shipped rule table");
    }

    @Test
    void organophosphateRuleCoversTheNerveAgentClass()
    {
        HazardAssessment assessment = HazardClassifier.classify(
                substance("test_organophosphate", "C4H10O4P", SubstanceState.LIQUID, "toxic"));
        assertEquals(ToxicClass.NERVE_AGENT, assessment.toxicClass());
        assertEquals(5, assessment.toxicLevel());
        assertEquals(Route.CONTACT, assessment.route());
        assertEquals(Confidence.ESTIMATED, assessment.confidence());
    }

    @Test
    void malformedRulesAreSkippedInsteadOfThrowing()
    {
        String json = """
                {"rules": [
                  {"id": "bad_range", "match": {"formula_regex": "^Zz2$"}, "output": {"toxic": 9}},
                  {"id": "bad_regex", "match": {"formula_regex": "["}, "output": {"toxic": 3}},
                  {"id": "no_match", "output": {"toxic": 3}},
                  {"id": "good", "match": {"formula_regex": "^Zz3$"}, "output": {"toxic": 1}}
                ]}
                """;
        try
        {
            HazardClassifier.applyRulesJson(json, TEST_WHERE);
            assertEquals(1, HazardClassifier.ruleCount(), "only the well-formed rule may survive");
            assertEquals(HazardAssessment.UNKNOWN, HazardClassifier.classify(
                    substance("bad_range_target", "Zz2", SubstanceState.SOLID)));
            assertEquals(1, HazardClassifier.classify(
                    substance("good_target", "Zz3", SubstanceState.SOLID)).toxicLevel());
        }
        finally
        {
            HazardClassifier.reload();
        }
        assertEquals(27, HazardClassifier.ruleCount(), "the shipped table must be restored");
    }

    // ------------------------------------------------------------ helpers ----

    private static void assertAnchor(HazardAssessment assessment,
                                     int corrosive, int flammable, int toxic, int reactive,
                                     ToxicClass toxicClass, Route route, Confidence confidence, int sum)
    {
        assertEquals(corrosive, assessment.corrosiveLevel(), "corrosive level: " + assessment);
        assertEquals(flammable, assessment.flammableLevel(), "flammable level: " + assessment);
        assertEquals(toxic, assessment.toxicLevel(), "toxic level: " + assessment);
        assertEquals(reactive, assessment.reactiveLevel(), "reactive level: " + assessment);
        assertEquals(sum, assessment.levelSum(), "level sum: " + assessment);
        assertEquals(toxicClass, assessment.toxicClass(), "toxic class: " + assessment);
        assertEquals(route, assessment.route(), "route: " + assessment);
        assertEquals(confidence, assessment.confidence(), "confidence: " + assessment);
    }

    private static void assertInRange(String id, String dimension, int level)
    {
        assertTrue(level >= HazardAssessment.UNKNOWN_LEVEL && level <= HazardAssessment.MAX_LEVEL,
                id + " " + dimension + " level out of range: " + level);
    }

    private static Substance substance(String id, String formula, SubstanceState state, String... flags)
    {
        return new Substance(id, formula, id, id, state, 0xFFFFFFFF, 1.0, 100.0,
                -100.0, 200.0, Set.of(flags));
    }
}
