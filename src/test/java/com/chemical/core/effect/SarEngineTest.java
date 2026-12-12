package com.chemical.core.effect;

import com.chemical.core.sandbox.Atom;
import com.chemical.core.sandbox.Bond;
import com.chemical.core.sandbox.MolecularGraph;
import com.chemical.core.species.SpeciesApi;
import com.chemical.core.species.impl.SpeciesExtras;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V1.4 acceptance: the shipped SAR rule table infers the right dimensions for
 * the four named drugs from synthetic graphs/extras, refuses to guess on an
 * unmatched molecule, never overrides a hand-written {@code drugs.json} entry,
 * and an injected data-pack rule takes effect immediately.
 *
 * <p>All graphs here are synthetic (implicit or explicit hydrogen authoring);
 * they are small enough to keep the expectations readable. Every assertion is
 * pure JUnit: the engine reads classpath resources only.</p>
 */
class SarEngineTest
{
    private static final String EXTRA_RULE_RESOURCE = "sar/v14_extra_rule.json";

    @BeforeEach
    void reloadTables()
    {
        SarEngine.reload();
        EffectRegistry.reload();
    }

    // ------------------------------------------------------------- shipped ----

    @Test
    void shippedRuleTableIsDataDrivenAndCoversTheAcceptanceAnchors()
    {
        int rules = SarEngine.ruleCount();
        assertTrue(rules >= SarEngine.MIN_SHIPPED_RULES,
                "the shipped table must keep at least " + SarEngine.MIN_SHIPPED_RULES + " rules, got " + rules);
        assertTrue(rules <= SarEngine.MAX_SHIPPED_RULES,
                "the shipped table must stay at most " + SarEngine.MAX_SHIPPED_RULES + " rules, got " + rules);

        List<String> ids = SarEngine.ruleIds();
        assertEquals(ids.size(), new HashSet<>(ids).size(), "rule ids must be unique: " + ids);
        assertTrue(ids.contains("salicylate_ester"), "missing salicylate/aspirin rule: " + ids);
        assertTrue(ids.contains("paracetamol_skeleton"), "missing paracetamol rule: " + ids);
        assertTrue(ids.contains("benzocaine_ester_amine"), "missing benzocaine rule: " + ids);
        assertTrue(ids.contains("xanthine_purine"), "missing xanthine/caffeine rule: " + ids);
        assertTrue(ids.contains("antihistamine_skeleton"), "missing antihistamine rule: " + ids);

        List<String> patterns = SarEngine.patternIds();
        assertTrue(patterns.contains("ester"), "ester pattern must be reusable by pack rules: " + patterns);
        assertTrue(patterns.contains("xanthine"), "xanthine pattern is referenced by the caffeine rule: " + patterns);
    }

    // --------------------------------------------------------------- aspirin ----

    @Test
    void aspirinSyntheticGraphInfersAnalgesicAndAntipyretic()
    {
        SarEngine.Assessment assessment = SarEngine.infer(aspirinGraph());
        assertEquals(3, assessment.level("analgesic"), "aspirin is an analgesic");
        assertEquals(3, assessment.level("antipyretic"), "aspirin is an antipyretic/anti-inflammatory");
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("analgesic"));
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("antipyretic"));
        assertEquals(0, assessment.level("anesthetic"), "aspirin is not an anaesthetic");
        assertEquals(SarEngine.Confidence.UNKNOWN, assessment.confidence("anesthetic"));
        assertFalse(assessment.isUnknown());
        assertFalse(assessment.handwritten());
    }

    @Test
    void aspirinFunctionalGroupTagsInferWhenTheGraphIsMissing()
    {
        SpeciesExtras extras = new SpeciesExtras(List.of("aromatic", "ester", "carboxyl"),
                List.of(), List.of(), List.of());
        SarEngine.Assessment assessment = SarEngine.infer(extras);
        assertEquals(3, assessment.level("analgesic"));
        assertEquals(3, assessment.level("antipyretic"));
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("antipyretic"));

        // Tag matching is case-insensitive.
        SpeciesExtras shouted = new SpeciesExtras(List.of("AROMATIC", "Ester", "CARBOXYL"),
                List.of(), List.of(), List.of());
        assertEquals(3, SarEngine.infer(shouted).level("analgesic"));
    }

    @Test
    void aspirinSpeciesExtrasStructureInfersThroughTheSandboxAdapter()
    {
        // The authored species convention materializes hydrogens; folding them
        // back must give the same match as the implicit-hydrogen graph above.
        SarEngine.Assessment assessment = SarEngine.infer(explicitHydrogenAspirin());
        assertEquals(3, assessment.level("analgesic"));
        assertEquals(3, assessment.level("antipyretic"));
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("antipyretic"));
    }

    // ----------------------------------------------------------- paracetamol ----

    @Test
    void paracetamolSyntheticGraphInfersAntipyreticAndWeakerAnalgesic()
    {
        SarEngine.Assessment assessment = SarEngine.infer(paracetamolGraph());
        assertEquals(3, assessment.level("antipyretic"), "paracetamol is the design's antipyretic anchor");
        assertEquals(2, assessment.level("analgesic"), "paracetamol's analgesic level is the weaker one");
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("antipyretic"));
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("analgesic"));
        assertEquals(0, assessment.level("anesthetic"));
        assertEquals(0, assessment.level("stimulant"));
    }

    // ------------------------------------------------------------- benzocaine ----

    @Test
    void benzocaineSyntheticGraphInfersAnesthetic()
    {
        SarEngine.Assessment assessment = SarEngine.infer(benzocaineGraph());
        assertEquals(3, assessment.level("anesthetic"), "benzocaine is the design's local-anaesthetic anchor");
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("anesthetic"));
        assertEquals(0, assessment.level("analgesic"));
        assertEquals(0, assessment.level("antipyretic"));
        assertFalse(assessment.isUnknown());
    }

    // --------------------------------------------------------------- caffeine ----

    @Test
    void caffeineSyntheticGraphInfersStimulantThroughTheXanthineScaffold()
    {
        SarEngine.Assessment assessment = SarEngine.infer(caffeineGraph());
        assertEquals(2, assessment.level("stimulant"), "caffeine is the design's stimulant anchor");
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("stimulant"));
        assertEquals(0, assessment.level("analgesic"));
        assertEquals(0, assessment.level("anesthetic"));
        assertEquals(0, assessment.level("antihistamine"));
        assertFalse(assessment.isUnknown());
    }

    // ----------------------------------------------------------------- unknown ----

    @Test
    void unknownMoleculeStaysUnknownAndIsNeverGuessed()
    {
        SarEngine.Assessment assessment = SarEngine.infer(ethanolGraph());
        assertTrue(assessment.isUnknown(), "ethanol matches no rule and must stay UNKNOWN");
        assertTrue(assessment.effects().isEmpty());
        for (Map.Entry<String, Integer> entry : assessment.levels().entrySet())
        {
            assertEquals(0, entry.getValue(), "UNKNOWN molecule must not invent a level for " + entry.getKey());
            assertEquals(SarEngine.Confidence.UNKNOWN, assessment.confidence(entry.getKey()));
        }
        assertTrue(SarEngine.infer(SpeciesExtras.EMPTY).isUnknown());
        assertTrue(SarEngine.infer(List.of("unheard_of_group")).isUnknown());
    }

    // ------------------------------------------------- hand-written precedence ----

    @Test
    void handwrittenDrugEntriesWinOverStructureInference()
    {
        SpeciesExtras aspirin = new SpeciesExtras(List.of("aromatic", "ester", "carboxyl"),
                List.of(), List.of(), List.of());

        // Structure-only inference fires ...
        assertEquals(3, SarEngine.infer(aspirin).level("analgesic"));

        // ... but a hand-written drugs.json entry stands SAR down entirely.
        SarEngine.Assessment written = SarEngine.infer("aspirin", aspirin);
        assertTrue(written.handwritten(), "aspirin is hand-written in drugs.json");
        assertEquals("aspirin", written.handwrittenDrugId());
        assertTrue(written.effects().isEmpty(), "SAR must not add levels on top of a hand-written entry");
        assertEquals(0, written.level("analgesic"), "the handwritten table owns the numbers");
        assertFalse(written.isUnknown(), "hand-written coverage is not UNKNOWN");

        // The alias table maps the real substance id to the drug id.
        SarEngine.Assessment aliased = SarEngine.infer("acetylsalicylic_acid", aspirin);
        assertTrue(aliased.handwritten());
        assertEquals("aspirin", aliased.handwrittenDrugId());

        // An id without a hand-written entry still uses the rules.
        assertEquals(3, SarEngine.infer("not_a_drug", aspirin).level("antipyretic"));

        assertTrue(SarEngine.isHandwrittenDrug("aspirin"));
        assertTrue(SarEngine.isHandwrittenDrug("acetylsalicylic_acid"));
        assertFalse(SarEngine.isHandwrittenDrug("ethanol"));
    }

    // ------------------------------------------------- data pack / tolerance ----

    @Test
    void aDataPackRuleLoadsAndTakesEffectImmediately()
    {
        int before = SarEngine.ruleCount();
        assertTrue(SarEngine.infer(aspirinGraph()).level("sedative") == 0, "the shipped table has no ester-sedative rule");

        SarEngine.addRulesJson(resource(EXTRA_RULE_RESOURCE), "test-pack:v14");
        try
        {
            assertEquals(before + 1, SarEngine.ruleCount());
            assertTrue(SarEngine.ruleIds().contains("test_ester_probe"));

            // Graph path: the pack rule references the built-in 'ester' pattern.
            SarEngine.Assessment graphMatch = SarEngine.infer(aspirinGraph());
            assertEquals(1, graphMatch.level("sedative"));
            assertEquals(SarEngine.Confidence.ESTIMATED, graphMatch.confidence("sedative"));

            // Tag fallback path: a species without a graph but with the test tag.
            SarEngine.Assessment tagMatch = SarEngine.infer(List.of("test_scaffold"));
            assertEquals(1, tagMatch.level("sedative"));
            assertEquals(SarEngine.Confidence.ESTIMATED, tagMatch.confidence("sedative"));
        }
        finally
        {
            SarEngine.reload();
        }
        assertEquals(before, SarEngine.ruleCount(), "reload must restore the shipped table");
        assertEquals(0, SarEngine.infer(aspirinGraph()).level("sedative"));
    }

    @Test
    void malformedRulesAreSkippedInsteadOfThrowing()
    {
        String json = """
                {
                  "rules": [
                    {"id": "catch_all", "confidence": "ESTIMATED", "match": {}, "effects": {"sedative": 1}},
                    {"id": "unknown_dimension", "confidence": "ESTIMATED",
                     "tags": {"all": ["probe"]}, "effects": {"vibes": 2}},
                    {"id": "bad_level", "confidence": "ESTIMATED",
                     "tags": {"all": ["probe"]}, "effects": {"sedative": 9}},
                    {"id": "missing_confidence", "tags": {"all": ["probe"]}, "effects": {"sedative": 1}},
                    {"id": "valid_probe", "confidence": "ESTIMATED",
                     "tags": {"all": ["probe_group"]}, "effects": {"sedative": 1}}
                  ]
                }
                """;
        SarEngine.applyRulesJson(json, "sar-test:malformed");
        try
        {
            assertEquals(1, SarEngine.ruleCount(), "only the well-formed rule may survive");
            assertEquals(1, SarEngine.infer(List.of("probe_group")).level("sedative"));
            assertTrue(SarEngine.infer(List.of("probe")).isUnknown(),
                    "rejected probe rules must not leak into the table");
        }
        finally
        {
            SarEngine.reload();
        }
        assertTrue(SarEngine.ruleCount() >= SarEngine.MIN_SHIPPED_RULES);
    }

    @Test
    void inferredLevelsStayWithinTheDesignBoundsForAllEightDimensions()
    {
        for (MolecularGraph graph : List.of(aspirinGraph(), paracetamolGraph(), benzocaineGraph(), caffeineGraph()))
        {
            SarEngine.Assessment assessment = SarEngine.infer(graph);
            Map<String, Integer> levels = assessment.levels();
            assertEquals(EffectRegistry.BUILTIN_DIMENSIONS, List.copyOf(levels.keySet()),
                    "levels() must report all eight dimensions in registry order");
            for (Map.Entry<String, Integer> entry : levels.entrySet())
            {
                int level = entry.getValue();
                assertTrue(level >= 0 && level <= SarEngine.MAX_LEVEL,
                        graph + " level out of range: " + entry);
                if (level == 0)
                    assertEquals(SarEngine.Confidence.UNKNOWN, assessment.confidence(entry.getKey()),
                            "a level-0 dimension must read UNKNOWN: " + entry);
                else
                    assertTrue(assessment.confidence(entry.getKey()) != SarEngine.Confidence.UNKNOWN,
                            "a known level must carry provenance: " + entry);
            }
        }
    }

    // ---------------------------------------------------------- test graphs ----

    /**
     * Aspirin / acetylsalicylic acid C9H8O4 with implicit hydrogens:
     * benzene ring (atoms 0..5, alternating orders) + carboxyl at 0 + acetate
     * ester at 1 (ring-O-C(=O)-CH3).
     */
    private static MolecularGraph aspirinGraph()
    {
        return MolecularGraph.builder()
                .atom(Atom.of("C", 0, 0))  // 0  ring C, carboxyl substituent
                .atom(Atom.of("C", 0, 0))  // 1  ring C, ester O substituent
                .atom(Atom.of("C", 0, 1))  // 2
                .atom(Atom.of("C", 0, 1))  // 3
                .atom(Atom.of("C", 0, 1))  // 4
                .atom(Atom.of("C", 0, 1))  // 5
                .atom(Atom.of("C", 0, 0))  // 6  carboxyl carbon
                .atom(Atom.of("O", 0, 0))  // 7  carboxyl =O
                .atom(Atom.of("O", 0, 1))  // 8  carboxyl -OH
                .atom(Atom.of("O", 0, 0))  // 9  ester bridging oxygen
                .atom(Atom.of("C", 0, 0))  // 10 acetyl carbon
                .atom(Atom.of("O", 0, 0))  // 11 acetyl =O
                .atom(Atom.of("C", 0, 3))  // 12 methyl
                .bond(0, 1, 2).bond(1, 2, 1).bond(2, 3, 2)
                .bond(3, 4, 1).bond(4, 5, 2).bond(5, 0, 1)
                .bond(0, 6, 1).bond(6, 7, 2).bond(6, 8, 1)
                .bond(1, 9, 1).bond(9, 10, 1).bond(10, 11, 2).bond(10, 12, 1)
                .build();
    }

    /** The same aspirin molecule in the authored species convention (explicit H atoms). */
    private static SpeciesExtras explicitHydrogenAspirin()
    {
        List<String> heavy = List.of("C", "C", "C", "C", "C", "C", "C", "O", "O", "O", "C", "O", "C");
        List<SpeciesApi.Atom> atoms = new ArrayList<>();
        for (String element : heavy) atoms.add(new SpeciesApi.Atom(element, 0));
        for (int hydrogen = 0; hydrogen < 8; hydrogen++) atoms.add(new SpeciesApi.Atom("H", 0));

        List<SpeciesApi.Bond> bonds = new ArrayList<>(List.of(
                new SpeciesApi.Bond(0, 1, 2), new SpeciesApi.Bond(1, 2, 1), new SpeciesApi.Bond(2, 3, 2),
                new SpeciesApi.Bond(3, 4, 1), new SpeciesApi.Bond(4, 5, 2), new SpeciesApi.Bond(5, 0, 1),
                new SpeciesApi.Bond(0, 6, 1), new SpeciesApi.Bond(6, 7, 2), new SpeciesApi.Bond(6, 8, 1),
                new SpeciesApi.Bond(1, 9, 1), new SpeciesApi.Bond(9, 10, 1), new SpeciesApi.Bond(10, 11, 2),
                new SpeciesApi.Bond(10, 12, 1)));
        // 13..16 ring C-H, 17 carboxyl O-H, 18..20 methyl C-H.
        bonds.add(new SpeciesApi.Bond(2, 13, 1));
        bonds.add(new SpeciesApi.Bond(3, 14, 1));
        bonds.add(new SpeciesApi.Bond(4, 15, 1));
        bonds.add(new SpeciesApi.Bond(5, 16, 1));
        bonds.add(new SpeciesApi.Bond(8, 17, 1));
        bonds.add(new SpeciesApi.Bond(12, 18, 1));
        bonds.add(new SpeciesApi.Bond(12, 19, 1));
        bonds.add(new SpeciesApi.Bond(12, 20, 1));
        return new SpeciesExtras(List.of(), atoms, bonds, List.of());
    }

    /**
     * Paracetamol / acetaminophen C8H9NO2: benzene ring + phenol -OH at 3 +
     * acetamide -NH-C(=O)-CH3 at 0.
     */
    private static MolecularGraph paracetamolGraph()
    {
        return MolecularGraph.builder()
                .atom(Atom.of("C", 0, 0))  // 0  ring C, amide N
                .atom(Atom.of("C", 0, 1))  // 1
                .atom(Atom.of("C", 0, 1))  // 2
                .atom(Atom.of("C", 0, 0))  // 3  ring C, phenol O
                .atom(Atom.of("C", 0, 1))  // 4
                .atom(Atom.of("C", 0, 1))  // 5
                .atom(Atom.of("N", 0, 1))  // 6  amide N-H
                .atom(Atom.of("C", 0, 0))  // 7  carbonyl carbon
                .atom(Atom.of("O", 0, 0))  // 8  carbonyl =O
                .atom(Atom.of("O", 0, 1))  // 9  phenol -OH
                .atom(Atom.of("C", 0, 3))  // 10 methyl
                .bond(0, 1, 2).bond(1, 2, 1).bond(2, 3, 2)
                .bond(3, 4, 1).bond(4, 5, 2).bond(5, 0, 1)
                .bond(0, 6, 1).bond(6, 7, 1).bond(7, 8, 2).bond(7, 10, 1)
                .bond(3, 9, 1)
                .build();
    }

    /**
     * Benzocaine C9H11NO2: benzene ring + ethyl ester at 0
     * (ring-C(=O)-O-CH2-CH3) + primary amine -NH2 at 3.
     */
    private static MolecularGraph benzocaineGraph()
    {
        return MolecularGraph.builder()
                .atom(Atom.of("C", 0, 0))  // 0  ring C, ester carbonyl
                .atom(Atom.of("C", 0, 1))  // 1
                .atom(Atom.of("C", 0, 1))  // 2
                .atom(Atom.of("C", 0, 0))  // 3  ring C, amine N
                .atom(Atom.of("C", 0, 1))  // 4
                .atom(Atom.of("C", 0, 1))  // 5
                .atom(Atom.of("C", 0, 0))  // 6  ester carbonyl carbon
                .atom(Atom.of("O", 0, 0))  // 7  ester bridging oxygen
                .atom(Atom.of("C", 0, 2))  // 8  CH2
                .atom(Atom.of("C", 0, 3))  // 9  CH3
                .atom(Atom.of("O", 0, 0))  // 10 carbonyl =O
                .atom(Atom.of("N", 0, 2))  // 11 primary amine -NH2
                .bond(0, 1, 2).bond(1, 2, 1).bond(2, 3, 2)
                .bond(3, 4, 1).bond(4, 5, 2).bond(5, 0, 1)
                .bond(0, 6, 1).bond(6, 10, 2).bond(6, 7, 1).bond(7, 8, 1).bond(8, 9, 1)
                .bond(3, 11, 1)
                .build();
    }

    /**
     * Caffeine C8H10N4O2: 1,3,7-trimethylxanthine. Pyrimidine-2,6-dione ring
     * (atoms 0..6) fused to the imidazole ring (4-8-9-10-5); three N-methyls.
     */
    private static MolecularGraph caffeineGraph()
    {
        return MolecularGraph.builder()
                .atom(Atom.of("N", 0, 0))  // 0  N1 (methyl)
                .atom(Atom.of("C", 0, 0))  // 1  C2 (=O)
                .atom(Atom.of("O", 0, 0))  // 2  O2
                .atom(Atom.of("N", 0, 0))  // 3  N3 (methyl)
                .atom(Atom.of("C", 0, 0))  // 4  C4, ring fusion
                .atom(Atom.of("C", 0, 0))  // 5  C5, ring fusion
                .atom(Atom.of("C", 0, 0))  // 6  C6 (=O)
                .atom(Atom.of("O", 0, 0))  // 7  O6
                .atom(Atom.of("N", 0, 0))  // 8  N9
                .atom(Atom.of("C", 0, 1))  // 9  C8-H
                .atom(Atom.of("N", 0, 0))  // 10 N7 (methyl)
                .atom(Atom.of("C", 0, 3))  // 11 N1-methyl
                .atom(Atom.of("C", 0, 3))  // 12 N3-methyl
                .atom(Atom.of("C", 0, 3))  // 13 N7-methyl
                .bond(0, 1, 1).bond(1, 2, 2).bond(1, 3, 1)
                .bond(3, 4, 1).bond(4, 5, 2).bond(5, 6, 1)
                .bond(6, 7, 2).bond(6, 0, 1)
                .bond(4, 8, 1).bond(8, 9, 2).bond(9, 10, 1).bond(10, 5, 1)
                .bond(0, 11, 1).bond(3, 12, 1).bond(10, 13, 1)
                .build();
    }

    /** Ethanol C2H6O: a small molecule with no rule coverage. */
    private static MolecularGraph ethanolGraph()
    {
        return MolecularGraph.builder()
                .atom(Atom.of("C", 0, 3))  // 0 CH3
                .atom(Atom.of("C", 0, 2))  // 1 CH2
                .atom(Atom.of("O", 0, 1))  // 2 OH
                .bond(0, 1, 1).bond(1, 2, 1)
                .build();
    }

    private static String resource(String path)
    {
        try (InputStream stream = SarEngineTest.class.getClassLoader().getResourceAsStream(path))
        {
            assertNotNull(stream, "missing test resource " + path);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
        catch (IOException e)
        {
            throw new IllegalStateException("cannot read test resource " + path, e);
        }
    }
}
