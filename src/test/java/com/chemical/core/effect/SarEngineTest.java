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
        assertEquals(SarEngine.MIN_SHIPPED_RULES, rules, "V7.4 ships exactly eighteen SAR rules");
        assertEquals(18, rules, "the shipped table must declare one rule per effect category");
        assertTrue(rules >= SarEngine.MIN_SHIPPED_RULES,
                "the shipped table must keep at least " + SarEngine.MIN_SHIPPED_RULES + " rules, got " + rules);
        assertTrue(rules <= SarEngine.MAX_SHIPPED_RULES,
                "the shipped table must stay at most " + SarEngine.MAX_SHIPPED_RULES + " rules, got " + rules);

        List<String> ids = SarEngine.ruleIds();
        assertEquals(ids.size(), new HashSet<>(ids).size(), "rule ids must be unique: " + ids);
        for (String anchor : List.of("salicylate_ester", "paracetamol_skeleton", "benzocaine_ester_amine",
                "xanthine_purine", "amphetamine_skeleton", "antihistamine_skeleton", "beta_lactam_antibiotic",
                "benzodiazepine_sedative", "tryptamine_hallucinogen", "ergoline_hallucinogen",
                "morphinan_antitussive", "tropane_anticholinergic", "sulfonamide_diuretic",
                "aryloxypropanolamine_beta_blocker", "tricyclic_antidepressant", "barbiturate_anticonvulsant",
                "coumarin_anticoagulant", "sulfonylurea_hypoglycemic"))
            assertTrue(ids.contains(anchor), "missing V7.4 rule '" + anchor + "': " + ids);

        List<String> patterns = SarEngine.patternIds();
        assertTrue(patterns.contains("ester"), "ester pattern must be reusable by pack rules: " + patterns);
        assertTrue(patterns.contains("xanthine"), "xanthine pattern is referenced by the caffeine rule: " + patterns);
        for (String pattern : List.of("beta_lactam", "tertiary_amide", "aryl_ethylamine", "ether", "hydroxyl",
                "secondary_amine", "piperidine_ring", "sulfonamide_primary", "sulfonylurea", "barbiturate_ring"))
            assertTrue(patterns.contains(pattern), "missing V7.4 pattern '" + pattern + "': " + patterns);
    }

    @Test
    void shippedDimensionsCoverEightDoseDimensionsAndTenSarCategories()
    {
        List<String> dimensions = SarEngine.dimensionIds();
        assertEquals(18, dimensions.size(), "V7.4 declares eighteen effect dimensions: " + dimensions);
        assertEquals(18, new HashSet<>(dimensions).size(), "dimension ids must be unique: " + dimensions);
        assertEquals(EffectRegistry.BUILTIN_DIMENSIONS, dimensions.subList(0, 8),
                "the eight dose dimensions keep their design order at the front");
        for (String category : List.of("anti_inflammatory", "antitussive", "anticholinergic", "diuretic",
                "beta_blocker", "antidepressant", "anticonvulsant", "anticoagulant", "hypoglycemic",
                "local_anesthetic"))
            assertTrue(dimensions.contains(category), "missing V7.4 SAR category '" + category + "': " + dimensions);
    }

    // --------------------------------------------------------------- aspirin ----

    @Test
    void aspirinSyntheticGraphInfersAnalgesicAndAntipyretic()
    {
        SarEngine.Assessment assessment = SarEngine.infer(aspirinGraph());
        assertEquals(3, assessment.level("analgesic"), "aspirin is an analgesic");
        assertEquals(3, assessment.level("antipyretic"), "aspirin is an antipyretic/anti-inflammatory");
        assertEquals(3, assessment.level("anti_inflammatory"), "V7.4 reports aspirin's anti-inflammatory class");
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("analgesic"));
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("antipyretic"));
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("anti_inflammatory"));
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
        assertEquals(3, assessment.level("local_anesthetic"), "V7.4 also reports the local-anaesthetic class");
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("anesthetic"));
        assertEquals(SarEngine.Confidence.LITERATURE, assessment.confidence("local_anesthetic"));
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

    // ---------------------------------------------- V7.4 effect categories ----

    @Test
    void betaLactamScaffoldInfersAntibioticAndNeverClaimsLiterature()
    {
        SarEngine.Assessment assessment = SarEngine.infer(betaLactamGraph());
        assertEquals(3, assessment.level("antibiotic"), "beta-lactam + carboxyl is the antibacterial scaffold");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("antibiotic"),
                "V7.4 additions are ESTIMATED, never dressed up as literature");
        assertFalse(assessment.isUnknown());
    }

    @Test
    void benzodiazepineScaffoldInfersSedative()
    {
        SarEngine.Assessment assessment = SarEngine.infer(benzodiazepineGraph());
        assertEquals(3, assessment.level("sedative"), "two aromatic rings + tertiary lactam is the sedative scaffold");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("sedative"));
    }

    @Test
    void tryptamineScaffoldInfersHallucinogenWithoutSynthesisData()
    {
        SarEngine.Assessment assessment = SarEngine.infer(tryptamineGraph());
        assertEquals(2, assessment.level("hallucinogen"), "aryl-CH2-CH2-N is the tryptamine scaffold");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("hallucinogen"));
        assertEquals(0, assessment.level("stimulant"), "the no-alpha-methyl scaffold is not the amphetamine rule");
        assertFalse(assessment.isUnknown());
    }

    @Test
    void ergolineScaffoldInfersHallucinogen()
    {
        SarEngine.Assessment assessment = SarEngine.infer(ergolineGraph());
        assertEquals(3, assessment.level("hallucinogen"), "indole-like system + tertiary amine/amide is the ergoline class");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("hallucinogen"));
    }

    @Test
    void morphinanScaffoldInfersAntitussiveAndWeakSedative()
    {
        SarEngine.Assessment assessment = SarEngine.infer(morphinanGraph());
        assertEquals(3, assessment.level("antitussive"), "aromatic + ether + tertiary amine + hydroxyl is the morphinan class");
        assertEquals(1, assessment.level("sedative"), "the morphinan rule carries a weaker shared sedative component");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("antitussive"));
    }

    @Test
    void tropaneScaffoldInfersAnticholinergic()
    {
        SarEngine.Assessment assessment = SarEngine.infer(tropaneGraph());
        assertEquals(3, assessment.level("anticholinergic"), "piperidine + ester + aromatic is the tropane class");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("anticholinergic"));
        assertEquals(0, assessment.level("local_anesthetic"), "the ester without a ring amine is not the benzocaine rule");
    }

    @Test
    void primarySulfonamideInfersDiuretic()
    {
        SarEngine.Assessment assessment = SarEngine.infer(sulfanilamideGraph());
        assertEquals(2, assessment.level("diuretic"), "an aromatic primary sulfonamide is the diuretic scaffold");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("diuretic"));
        assertEquals(0, assessment.level("hypoglycemic"), "the primary sulfonamide is not the sulfonylurea rule");
    }

    @Test
    void aryloxypropanolamineScaffoldInfersBetaBlocker()
    {
        SarEngine.Assessment assessment = SarEngine.infer(betaBlockerGraph());
        assertEquals(2, assessment.level("beta_blocker"), "aryl ether + secondary amine + hydroxyl is the beta-blocker scaffold");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("beta_blocker"));
        assertEquals(0, assessment.level("antitussive"), "a secondary amine is not the tertiary-amine antitussive rule");
    }

    @Test
    void tricyclicScaffoldInfersAntidepressant()
    {
        SarEngine.Assessment assessment = SarEngine.infer(tricyclicGraph());
        assertEquals(2, assessment.level("antidepressant"), "two aromatic rings bridged by an amine ring is the tricyclic scaffold");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("antidepressant"));
    }

    @Test
    void barbiturateScaffoldInfersAnticonvulsant()
    {
        SarEngine.Assessment assessment = SarEngine.infer(barbiturateGraph());
        assertEquals(3, assessment.level("anticonvulsant"), "the barbiturate ring is the anticonvulsant scaffold");
        assertEquals(1, assessment.level("sedative"), "the barbiturate rule carries a weaker sedative component");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("anticonvulsant"));
    }

    @Test
    void coumarinScaffoldInfersAnticoagulant()
    {
        SarEngine.Assessment assessment = SarEngine.infer(coumarinGraph());
        assertEquals(2, assessment.level("anticoagulant"), "lactone + phenolic hydroxyl is the coumarin scaffold");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("anticoagulant"));
    }

    @Test
    void sulfonylureaScaffoldInfersHypoglycemic()
    {
        SarEngine.Assessment assessment = SarEngine.infer(sulfonylureaGraph());
        assertEquals(2, assessment.level("hypoglycemic"), "S(=O)2-NH-C(=O)-NH is the sulfonylurea scaffold");
        assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("hypoglycemic"));
        assertEquals(0, assessment.level("diuretic"), "a substituted sulfonylurea is not the primary sulfonamide rule");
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
    void aDataPackCanAppendADimensionAndItsRule()
    {
        int rulesBefore = SarEngine.ruleCount();
        int dimensionsBefore = SarEngine.dimensionCount();
        String json = """
                {
                  "dimensions": [{"id": "radiation", "label": "Radiation"}],
                  "rules": [
                    {"id": "test_radiation_probe", "confidence": "ESTIMATED",
                     "tags": {"all": ["probe_radiation"]}, "effects": {"radiation": 2}}
                  ]
                }
                """;
        SarEngine.addRulesJson(json, "test-pack:v74");
        try
        {
            assertEquals(dimensionsBefore + 1, SarEngine.dimensionCount(),
                    "a pack can append one inference dimension");
            assertTrue(SarEngine.dimensionIds().contains("radiation"));
            assertEquals(rulesBefore + 1, SarEngine.ruleCount());
            SarEngine.Assessment assessment = SarEngine.infer(List.of("probe_radiation"));
            assertEquals(2, assessment.level("radiation"));
            assertEquals(SarEngine.Confidence.ESTIMATED, assessment.confidence("radiation"));
            assertEquals(dimensionsBefore + 1, assessment.levels().size(),
                    "the appended dimension participates in the level map");
        }
        finally
        {
            SarEngine.reload();
        }
        assertEquals(dimensionsBefore, SarEngine.dimensionCount(), "reload restores the shipped dimensions");
        assertEquals(rulesBefore, SarEngine.ruleCount(), "reload restores the shipped rules");
    }

    @Test
    void replacingRuleDocumentCanDeclareOnlyItsOwnDimensions()
    {
        SarEngine.applyRulesJson("""
                {
                  "dimensions": [{"id": "probe_dimension", "label": "Probe"}],
                  "rules": [
                    {"id": "test_probe_dimension", "confidence": "ESTIMATED",
                     "tags": {"all": ["probe_group"]}, "effects": {"probe_dimension": 3}}
                  ]
                }
                """, "sar-test:v74-replace");
        try
        {
            assertEquals(List.of("probe_dimension"), SarEngine.dimensionIds());
            assertEquals(1, SarEngine.ruleCount());
            assertEquals(3, SarEngine.infer(List.of("probe_group")).level("probe_dimension"));
            assertEquals(1, SarEngine.infer(List.of("probe_group")).levels().size());
        }
        finally
        {
            SarEngine.reload();
        }
        assertEquals(18, SarEngine.ruleCount());
        assertEquals(18, SarEngine.dimensionCount());
    }

    @Test
    void inferredLevelsStayWithinTheDesignBoundsForAllDimensions()
    {
        for (MolecularGraph graph : List.of(aspirinGraph(), paracetamolGraph(), benzocaineGraph(), caffeineGraph(),
                betaLactamGraph(), benzodiazepineGraph(), tryptamineGraph(), ergolineGraph(),
                morphinanGraph(), tropaneGraph(), sulfanilamideGraph(), betaBlockerGraph(),
                tricyclicGraph(), barbiturateGraph(), coumarinGraph(), sulfonylureaGraph()))
        {
            SarEngine.Assessment assessment = SarEngine.infer(graph);
            Map<String, Integer> levels = assessment.levels();
            assertEquals(SarEngine.dimensionIds(), List.copyOf(levels.keySet()),
                    "levels() must report all declared dimensions in design order");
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

    // ------------------------------------------------- V7.4 synthetic graphs ----

    /**
     * Builds a compact test fixture from element symbols, implicit-hydrogen
     * counts and {@code {first, second, order}} bonds. These are synthetic
     * scaffolds (not dose data): each one exercises exactly the functional
     * groups of one V7.4 rule.
     */
    private static MolecularGraph fixture(String symbols, int[] hydrogens, int[][] bonds)
    {
        String[] elements = symbols.trim().split("\\s+");
        assertEquals(elements.length, hydrogens.length, "fixture symbol/hydrogen count mismatch");
        MolecularGraph.Builder builder = MolecularGraph.builder();
        for (int i = 0; i < elements.length; i++) builder.atom(Atom.of(elements[i], 0, hydrogens[i]));
        for (int[] bond : bonds) builder.bond(bond[0], bond[1], bond[2]);
        return builder.build();
    }

    /** 2-azetidinone with a carboxyl and a methylthio substituent (beta-lactam antibacterial scaffold). */
    private static MolecularGraph betaLactamGraph()
    {
        return fixture("C O N C C C C O O S C",
                new int[]{0, 0, 0, 0, 2, 3, 0, 0, 1, 0, 3},
                new int[][]{{0, 1, 2}, {0, 2, 1}, {2, 4, 1}, {4, 3, 1}, {3, 0, 1},
                        {2, 5, 1}, {3, 6, 1}, {6, 7, 2}, {6, 8, 1}, {3, 9, 1}, {9, 10, 1}});
    }

    /** Two benzene rings bridged by CH2-N(CH3)-C(=O)-CH2 with a ring chlorine (benzodiazepine scaffold). */
    private static MolecularGraph benzodiazepineGraph()
    {
        return fixture("C C C C C C C C C C C C C N C C O C Cl",
                new int[]{0, 1, 0, 1, 1, 1, 0, 1, 1, 1, 1, 1, 2, 0, 0, 3, 0, 2, 0},
                new int[][]{{0, 1, 2}, {1, 2, 1}, {2, 3, 2}, {3, 4, 1}, {4, 5, 2}, {5, 0, 1},
                        {6, 7, 2}, {7, 8, 1}, {8, 9, 2}, {9, 10, 1}, {10, 11, 2}, {11, 6, 1},
                        {0, 12, 1}, {2, 18, 1}, {6, 17, 1}, {12, 13, 1}, {13, 14, 1}, {13, 15, 1},
                        {14, 16, 2}, {14, 17, 1}});
    }

    /** Indole with an aryl-CH2-CH2-NH2 side chain (tryptamine hallucinogen scaffold). */
    private static MolecularGraph tryptamineGraph()
    {
        return fixture("C C C C C C N C C C C N",
                new int[]{1, 1, 1, 1, 0, 0, 1, 0, 1, 2, 2, 2},
                new int[][]{{0, 1, 2}, {1, 2, 1}, {2, 3, 2}, {3, 4, 1}, {4, 5, 2}, {5, 0, 1},
                        {4, 7, 1}, {7, 8, 2}, {8, 6, 1}, {6, 5, 1}, {7, 9, 1}, {9, 10, 1}, {10, 11, 1}});
    }

    /** Indole-like system plus a tertiary amine / tertiary amide side chain (ergoline hallucinogen scaffold). */
    private static MolecularGraph ergolineGraph()
    {
        return fixture("C C C C C C N C C C C N C C C O N C C",
                new int[]{1, 1, 1, 1, 0, 0, 1, 0, 1, 2, 2, 0, 3, 2, 0, 0, 0, 3, 3},
                new int[][]{{0, 1, 2}, {1, 2, 1}, {2, 3, 2}, {3, 4, 1}, {4, 5, 2}, {5, 0, 1},
                        {4, 7, 1}, {7, 8, 2}, {8, 6, 1}, {6, 5, 1}, {7, 9, 1}, {9, 10, 1}, {10, 11, 1},
                        {11, 12, 1}, {11, 13, 1}, {13, 14, 1}, {14, 15, 2}, {14, 16, 1}, {16, 17, 1},
                        {16, 18, 1}});
    }

    /** Anisole/phenol ring with a dimethylaminoethyl side chain (morphinan antitussive scaffold). */
    private static MolecularGraph morphinanGraph()
    {
        return fixture("C C C C C C O C O C C N C C",
                new int[]{0, 0, 0, 1, 1, 1, 0, 3, 1, 2, 2, 0, 3, 3},
                new int[][]{{0, 1, 2}, {1, 2, 1}, {2, 3, 2}, {3, 4, 1}, {4, 5, 2}, {5, 0, 1},
                        {0, 6, 1}, {6, 7, 1}, {1, 8, 1}, {2, 9, 1}, {9, 10, 1}, {10, 11, 1},
                        {11, 12, 1}, {11, 13, 1}});
    }

    /** N-methylpiperidin-4-yl benzoate (tropane anticholinergic scaffold). */
    private static MolecularGraph tropaneGraph()
    {
        return fixture("N C C C C C C O C O C C C C C C",
                new int[]{0, 2, 2, 1, 2, 2, 3, 0, 0, 0, 0, 1, 1, 1, 1, 1},
                new int[][]{{0, 1, 1}, {1, 2, 1}, {2, 3, 1}, {3, 4, 1}, {4, 5, 1}, {5, 0, 1},
                        {0, 6, 1}, {3, 7, 1}, {7, 8, 1}, {8, 9, 2}, {8, 10, 1},
                        {10, 11, 2}, {11, 12, 1}, {12, 13, 2}, {13, 14, 1}, {14, 15, 2}, {15, 10, 1}});
    }

    /** Sulfanilamide (primary aromatic sulfonamide diuretic scaffold). */
    private static MolecularGraph sulfanilamideGraph()
    {
        return fixture("C C C C C C N S O O N",
                new int[]{0, 1, 1, 0, 1, 1, 2, 0, 0, 0, 2},
                new int[][]{{0, 1, 2}, {1, 2, 1}, {2, 3, 2}, {3, 4, 1}, {4, 5, 2}, {5, 0, 1},
                        {0, 6, 1}, {3, 7, 1}, {7, 8, 2}, {7, 9, 2}, {7, 10, 1}});
    }

    /** p-Tolyl-SO2-NH-C(=O)-NH-butyl (sulfonylurea hypoglycemic scaffold). */
    private static MolecularGraph sulfonylureaGraph()
    {
        return fixture("C C C C C C C S O O N C O N C C C C",
                new int[]{0, 1, 1, 0, 1, 1, 3, 0, 0, 0, 1, 0, 0, 1, 2, 2, 2, 3},
                new int[][]{{0, 1, 2}, {1, 2, 1}, {2, 3, 2}, {3, 4, 1}, {4, 5, 2}, {5, 0, 1},
                        {3, 6, 1}, {0, 7, 1}, {7, 8, 2}, {7, 9, 2}, {7, 10, 1}, {10, 11, 1},
                        {11, 12, 2}, {11, 13, 1}, {13, 14, 1}, {14, 15, 1}, {15, 16, 1}, {16, 17, 1}});
    }

    /** 5-Ethyl-5-phenylbarbituric acid (barbiturate anticonvulsant scaffold). */
    private static MolecularGraph barbiturateGraph()
    {
        return fixture("N C O N C O C C O C C C C C C C C",
                new int[]{1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 1, 2, 3},
                new int[][]{{0, 1, 1}, {1, 2, 2}, {1, 3, 1}, {3, 4, 1}, {4, 5, 2}, {4, 6, 1},
                        {6, 7, 1}, {7, 8, 2}, {7, 0, 1}, {6, 9, 1}, {6, 15, 1},
                        {9, 10, 2}, {10, 11, 1}, {11, 12, 2}, {12, 13, 1}, {13, 14, 2}, {14, 9, 1},
                        {15, 16, 1}});
    }

    /** 4-Hydroxycoumarin (lactone + phenolic hydroxyl anticoagulant scaffold). */
    private static MolecularGraph coumarinGraph()
    {
        return fixture("C C C C C C O C O C C O",
                new int[]{0, 1, 1, 1, 1, 0, 0, 0, 0, 1, 0, 1},
                new int[][]{{0, 1, 2}, {1, 2, 1}, {2, 3, 2}, {3, 4, 1}, {4, 5, 2}, {5, 0, 1},
                        {5, 6, 1}, {6, 7, 1}, {7, 8, 2}, {7, 9, 1}, {9, 10, 2}, {10, 0, 1}, {10, 11, 1}});
    }

    /** 1-(4-Methylphenoxy)-3-(isopropylamino)propan-2-ol (aryloxypropanolamine beta-blocker scaffold). */
    private static MolecularGraph betaBlockerGraph()
    {
        return fixture("C C C C C C O C C C O C N C C C",
                new int[]{0, 1, 1, 0, 1, 1, 0, 3, 2, 1, 1, 2, 1, 1, 3, 3},
                new int[][]{{0, 1, 2}, {1, 2, 1}, {2, 3, 2}, {3, 4, 1}, {4, 5, 2}, {5, 0, 1},
                        {0, 6, 1}, {3, 7, 1}, {6, 8, 1}, {8, 9, 1}, {9, 10, 1}, {9, 11, 1},
                        {11, 12, 1}, {12, 13, 1}, {13, 14, 1}, {13, 15, 1}});
    }

    /** Two benzene rings bridged by a CH2-N(CH3)-CH2 seven-membered ring (tricyclic antidepressant scaffold). */
    private static MolecularGraph tricyclicGraph()
    {
        return fixture("C C C C C C C C C C C C C N C C",
                new int[]{1, 1, 1, 1, 0, 0, 1, 0, 0, 1, 1, 1, 2, 0, 2, 3},
                new int[][]{{0, 1, 2}, {1, 2, 1}, {2, 3, 2}, {3, 4, 1}, {4, 5, 2}, {5, 0, 1},
                        {6, 7, 2}, {7, 8, 1}, {8, 9, 2}, {9, 10, 1}, {10, 11, 2}, {11, 6, 1},
                        {4, 12, 1}, {12, 13, 1}, {13, 14, 1}, {14, 8, 1}, {5, 7, 1}, {13, 15, 1}});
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
