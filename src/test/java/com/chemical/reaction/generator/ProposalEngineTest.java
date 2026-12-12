package com.chemical.reaction.generator;

import com.chemical.reaction.Reaction;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P6b.6/P6b.8: the shipped generator rules, the strict parser behind them and
 * the two-provenance report.
 *
 * <p>The bundled {@code data/chemical/generator/rules.json} is loaded through
 * the production {@link ProposalEngine#load()} path, so the assertions describe
 * exactly the five rules the game ships. Nothing is hard-coded in the engine:
 * the tests use the same document a data pack would.</p>
 */
class ProposalEngineTest
{
    private static Reaction reaction(String id, String[] inputs, String[] outputs)
    {
        return new Reaction(id, id, id, "none", amounts(inputs), List.of(), List.of("REACTOR"),
                20.0, 200.0, false, false, false, 100, -10.0,
                new Reaction.Kinetics(1.0e-3, 50.0, false, 4.0, Map.of(), Reaction.Solver.ODE),
                null, amounts(outputs), 0, List.of(), List.of());
    }

    private static List<Reaction.Amount> amounts(String[] ids)
    {
        List<Reaction.Amount> out = new ArrayList<>();
        for (String id : ids) out.add(new Reaction.Amount(id, 10.0, 0.0, 1.0, "container"));
        return out;
    }

    @Test
    void bundledRulesAreTheFiveAuthoredTemplates()
    {
        ProposalEngine engine = ProposalEngine.load();
        assertEquals(5, engine.rules().size(), "P6b.6 ships exactly five proposal rules");
        assertEquals(List.of(
                        "gen_acid_base_salt",
                        "gen_aldehyde_oxidizer_carboxyl",
                        "gen_alkene_halogen_dihalide",
                        "gen_amine_acyl_chloride_amide",
                        "gen_hydroxyl_carboxyl_ester"),
                engine.rules().stream().map(ProposalRule::id).sorted().toList());
        for (ProposalRule rule : engine.rules())
        {
            assertEquals("TEMPLATE", rule.source(), "every generator rule must be a TEMPLATE");
            assertFalse(rule.target().isBlank(), "target required: " + rule.id());
            assertFalse(rule.requiredCapabilities().isEmpty(),
                    "required capabilities must be declared: " + rule.id());
        }
    }

    @Test
    void ruleCapabilitiesMatchTheFiveDocumentedTransformations()
    {
        ProposalEngine engine = ProposalEngine.load();
        assertEquals(List.of("ACID", "BASE"), engine.candidates("salt").get(0).requiredCapabilities());
        assertEquals(List.of("HYDROXYL", "CARBOXYL"), engine.candidates("ester").get(0).requiredCapabilities());
        assertEquals(List.of("ALDEHYDE", "OXIDIZER"),
                engine.candidates("carboxyl").get(0).requiredCapabilities());
        assertEquals(List.of("ALKENE", "HALOGEN"),
                engine.candidates("dihalide").get(0).requiredCapabilities());
        assertEquals(List.of("AMINE", "ACYL_CHLORIDE"),
                engine.candidates("amide").get(0).requiredCapabilities());
    }

    @Test
    void candidatesMatchTargetTokensCaseInsensitively()
    {
        ProposalEngine engine = ProposalEngine.load();
        assertEquals(1, engine.candidates("SALT").size());
        assertEquals(1, engine.candidates(" Carboxyl ").size());
        assertEquals(1, engine.candidates("dihalide").size());
        assertEquals(1, engine.candidates("ester").size());
        assertTrue(engine.candidates("DI-HALIDE").isEmpty(),
                "a token that is not authored must not be normalised into an existing rule");
    }

    @Test
    void candidatesAlsoMatchResolvedTargetTags()
    {
        ProposalEngine engine = ProposalEngine.load();
        List<ProposalRule> ester = engine.candidates("ethyl_acetate", List.of("ester", "methyl"));
        assertEquals(1, ester.size());
        assertEquals("gen_hydroxyl_carboxyl_ester", ester.get(0).id());

        List<ProposalRule> salt = engine.candidates("sodium_chloride", List.of("SALT"));
        assertEquals(1, salt.size());
        assertEquals("gen_acid_base_salt", salt.get(0).id());

        // a rule target is a product category: only tags that equal it match, so
        // a substance is never proposed as the product of an unrelated template
        List<ProposalRule> aspirin = engine.candidates("acetylsalicylic_acid",
                List.of("aromatic", "carboxyl", "ester"));
        assertEquals(2, aspirin.size());
        assertTrue(aspirin.stream().anyMatch(rule -> rule.id().equals("gen_hydroxyl_carboxyl_ester")));
        assertTrue(aspirin.stream().anyMatch(rule -> rule.id().equals("gen_aldehyde_oxidizer_carboxyl")));

        assertTrue(engine.candidates("glucose", List.of("aldehyde", "hydroxyl")).isEmpty(),
                "an aldehyde/hydroxyl target is not itself a salt/ester/carboxyl/dihalide/amide product");
    }

    @Test
    void noMatchIsAnEmptyListNotAFabricatedRule()
    {
        ProposalEngine engine = ProposalEngine.load();
        assertTrue(engine.candidates("polyethylene", List.of("polymer")).isEmpty());
        assertTrue(engine.candidates("not_a_category").isEmpty());
        assertTrue(engine.candidates(null).isEmpty());
    }

    @Test
    void rulesRequiringCapabilityFiltersOnTheDeclaredTag()
    {
        ProposalEngine engine = ProposalEngine.load();
        assertEquals(1, engine.rulesRequiring("OXIDIZER").size());
        assertEquals("gen_aldehyde_oxidizer_carboxyl", engine.rulesRequiring("oxidizer").get(0).id());
        assertTrue(engine.rulesRequiring("NOT_A_TAG").isEmpty());
    }

    @Test
    void parserRejectsUnknownKeysAndBadSources()
    {
        String unknownKey = "{\"rules\":[{\"id\":\"r1\",\"target\":\"salt\","
                + "\"required_capabilities\":[\"ACID\"],\"source\":\"TEMPLATE\",\"extra\":1}]}";
        assertThrows(IllegalArgumentException.class, () -> ProposalEngine.parse(unknownKey));

        String badSource = "{\"rules\":[{\"id\":\"r1\",\"target\":\"salt\","
                + "\"required_capabilities\":[\"ACID\"],\"source\":\"HANDWRITTEN\"}]}";
        assertThrows(IllegalArgumentException.class, () -> ProposalEngine.parse(badSource));

        String duplicateId = "{\"rules\":["
                + "{\"id\":\"r1\",\"target\":\"salt\",\"required_capabilities\":[\"ACID\"],\"source\":\"TEMPLATE\"},"
                + "{\"id\":\"r1\",\"target\":\"ester\",\"required_capabilities\":[\"HYDROXYL\"],\"source\":\"TEMPLATE\"}]}";
        assertThrows(IllegalArgumentException.class, () -> ProposalEngine.parse(duplicateId));

        String emptyCapabilities = "{\"rules\":[{\"id\":\"r1\",\"target\":\"salt\","
                + "\"required_capabilities\":[],\"source\":\"TEMPLATE\"}]}";
        assertThrows(IllegalArgumentException.class, () -> ProposalEngine.parse(emptyCapabilities));

        String unsupportedSchema = "{\"schema\":2,\"rules\":[{\"id\":\"r1\",\"target\":\"salt\","
                + "\"required_capabilities\":[\"ACID\"],\"source\":\"TEMPLATE\"}]}";
        assertThrows(IllegalArgumentException.class, () -> ProposalEngine.parse(unsupportedSchema));

        assertThrows(IllegalArgumentException.class, () -> ProposalEngine.parse("{}"));
        assertThrows(IllegalArgumentException.class, () -> ProposalEngine.parse("not json"));
    }

    @Test
    void parserAcceptsAValidDocument()
    {
        ProposalEngine engine = ProposalEngine.parse("{\"schema\":1,\"rules\":["
                + "{\"id\":\"r_b\",\"target\":\"Ester\",\"required_capabilities\":[\"hydroxyl\","
                + "\"carboxyl\"],\"source\":\"TEMPLATE\"},"
                + "{\"id\":\"r_a\",\"target\":\"salt\",\"required_capabilities\":[\"ACID\"],"
                + "\"source\":\"template\"}]}");
        assertEquals(List.of("r_a", "r_b"), engine.rules().stream().map(ProposalRule::id).toList());
        assertEquals("ester", engine.rules().get(1).target());
        assertEquals(List.of("HYDROXYL", "CARBOXYL"), engine.rules().get(1).requiredCapabilities());
        assertEquals("TEMPLATE", engine.rules().get(1).source());
    }

    @Test
    void reportKeepsTemplateAndAuthoredProvenanceApart()
    {
        ProposalEngine engine = ProposalEngine.load();
        List<ProposalRule> candidates = engine.candidates("carboxyl");
        List<Reaction> authored = List.of(reaction("rt_prop_oxidize",
                new String[]{"rt_prop_a"}, new String[]{"carboxyl"}));
        List<String> lines = ProposalReport.lines("carboxyl", candidates, authored);
        String all = String.join("\n", lines);
        assertTrue(all.contains("candidate template rules: 1"), all);
        assertTrue(all.contains("source=TEMPLATE verified=false feasibility=UNKNOWN"), all);
        assertTrue(all.contains("authored data reactions producing carboxyl: 1"), all);
        assertTrue(all.contains("source=DATA verified=true"), all);
        assertTrue(all.contains("UNKNOWN is not 'infeasible'"), all);
        assertFalse(all.contains("feasible=true"), "the report must never claim feasibility: " + all);

        List<String> candidateLines = lines.stream().filter(l -> l.contains("feasibility=")).toList();
        assertEquals(1, candidateLines.size());
        assertTrue(candidateLines.get(0).contains("verified=false"), candidateLines.get(0));
        List<String> authoredLines = lines.stream().filter(l -> l.contains("source=DATA")).toList();
        assertEquals(1, authoredLines.size());
        assertTrue(authoredLines.get(0).contains("verified=true"), authoredLines.get(0));
        assertFalse(authoredLines.get(0).contains("UNKNOWN"), authoredLines.get(0));
    }

    @Test
    void reportRendersEmptySectionsExplicitly()
    {
        List<String> lines = ProposalReport.lines("polyethylene", List.of(), List.of());
        String all = String.join("\n", lines);
        assertTrue(all.contains("0 candidate template rule(s)"), all);
        assertTrue(all.contains("none: no TEMPLATE rule declares the target category polyethylene"), all);
        assertTrue(all.contains("authored data reactions producing polyethylene: 0"), all);
        assertTrue(all.contains("none: no hand-authored reaction declares polyethylene as a product"), all);
    }

    @Test
    void estimateLineLabelsValuesAndNeverFabricatesUnknown()
    {
        GroupContribution.Estimate estimated = GroupContribution.estimate(List.of("hydroxyl", "carboxyl"));
        String line = ProposalReport.estimateLine("ethanol", estimated);
        assertTrue(line.contains("ESTIMATED"), line);
        assertTrue(line.contains("not measured"), line);
        assertTrue(line.contains("Ea=73.0"), line);

        String unknown = ProposalReport.estimateLine("polyethylene",
                GroupContribution.estimate(List.of("polymer")));
        assertTrue(unknown.contains("UNKNOWN"), unknown);
        assertTrue(unknown.contains("values not fabricated"), unknown);
        assertFalse(unknown.contains("Ea="), unknown);
    }
}
