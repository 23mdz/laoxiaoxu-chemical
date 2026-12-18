package com.chemical.reaction.route;

import com.chemical.chemistry.template.ReactionFamilyTemplate;
import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.chemical.chemistry.template.TemplateConditions;
import com.chemical.chemistry.template.TemplateTestData;
import com.chemical.reaction.route.RouteChainRegistry.Chain;
import com.chemical.reaction.route.RouteChainRegistry.Step;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V15: the authored reaction chains. The shipped table registers A&rarr;B&rarr;C&rarr;D
 * paths over existing substances and registered templates, and the registry
 * answers target/substance queries without inventing a chain.
 */
class RouteChainRegistryTest
{
    @Test
    void bundledChainsHaveAtLeastThreeStepsAndFourPathNodes()
    {
        assertEquals(3, RouteChainRegistry.ensureLoaded());
        assertEquals(3, RouteChainRegistry.all().size());
        for (Chain chain : RouteChainRegistry.all())
        {
            assertTrue(chain.steps().size() >= RouteChainRegistry.MIN_STEPS,
                    chain.id() + " has fewer than three steps");
            assertFalse(chain.nameEn().isBlank(), chain.id());
            assertFalse(chain.nameZh().isBlank(), chain.id());
            assertEquals(chain.steps().size() + 1, chain.path().size(), chain.id());
            assertTrue(chain.path().size() >= 4, chain.id() + " must contain A->B->C->D");
            assertEquals(chain.target(), chain.path().get(chain.path().size() - 1), chain.id());
            assertEquals(chain.target(), chain.steps().get(chain.steps().size() - 1).product(), chain.id());
            assertEquals(chain.steps().size(), chain.templates().size(), chain.id());
        }
    }

    @Test
    void targetAndSubstanceQueriesWorkCaseInsensitively()
    {
        assertEquals(List.of("chain_ethyl_acetate_to_ethane"),
                RouteChainRegistry.forTarget("ethane").stream().map(Chain::id).toList());
        assertEquals(List.of("chain_ethyl_acetate_to_ethane"),
                RouteChainRegistry.forTarget(" ETHANE ").stream().map(Chain::id).toList());
        assertEquals(List.of("chain_ethyl_acetate_to_polyethylene"),
                RouteChainRegistry.forTarget("polyethylene").stream().map(Chain::id).toList());
        assertTrue(RouteChainRegistry.forTarget("ethanol").isEmpty(), "ethanol is an intermediate, not a chain target");
        assertTrue(RouteChainRegistry.forTarget("no_such_substance").isEmpty());
        assertTrue(RouteChainRegistry.forTarget(null).isEmpty());

        assertEquals(Set.of("chain_ethyl_acetate_to_ethane", "chain_ethyl_acetate_to_polyethylene",
                        "chain_methane_to_ethene"),
                RouteChainRegistry.containing("ethanol").stream().map(Chain::id).collect(java.util.stream.Collectors.toSet()));
        assertEquals(List.of("chain_ethyl_acetate_to_ethane"),
                RouteChainRegistry.containing("hydrogen").stream().map(Chain::id).toList());
        assertEquals(List.of("chain_methane_to_ethene"),
                RouteChainRegistry.containing("methane").stream().map(Chain::id).toList());
        assertTrue(RouteChainRegistry.containing("no_such_substance").isEmpty());
        assertTrue(RouteChainRegistry.containing(null).isEmpty());

        assertEquals(Set.of("chain_ethyl_acetate_to_ethane", "chain_ethyl_acetate_to_polyethylene"),
                RouteChainRegistry.startingFrom("ethyl_acetate").stream().map(Chain::id)
                        .collect(java.util.stream.Collectors.toSet()));
        assertEquals(List.of("chain_methane_to_ethene"),
                RouteChainRegistry.startingFrom("methane").stream().map(Chain::id).toList());
        assertTrue(RouteChainRegistry.startingFrom("ethane").isEmpty());
    }

    @Test
    void chainsCanBeFoundByIdAndUnknownIdsReturnEmpty()
    {
        assertTrue(RouteChainRegistry.find("chain_ethyl_acetate_to_polyethylene").isPresent());
        assertTrue(RouteChainRegistry.find(" CHAIN-ETHYL_ACETATE_TO_ETHANE ").isPresent());
        assertTrue(RouteChainRegistry.find("chain_missing").isEmpty());
        assertTrue(RouteChainRegistry.find(null).isEmpty());
        assertTrue(RouteChainRegistry.find("").isEmpty());
    }

    @Test
    void everyPathIsContinuousFromFirstSubstrateToTarget()
    {
        for (Chain chain : RouteChainRegistry.all())
        {
            List<String> path = chain.path();
            assertEquals(chain.steps().get(0).substrate(), path.get(0), chain.id());
            assertEquals(path.size() - 1, chain.steps().size(), chain.id());
            for (int index = 0; index < chain.steps().size(); index++)
            {
                Step step = chain.steps().get(index);
                assertEquals(step.product(), path.get(index + 1), chain.id() + " " + step.id());
                if (index > 0)
                    assertEquals(step.substrate(), chain.steps().get(index - 1).product(),
                            chain.id() + " " + step.id() + " does not continue the previous step");
            }
        }
    }

    @Test
    void everyStepMatchesItsRegisteredTemplateSides()
    {
        for (Chain chain : RouteChainRegistry.all())
        {
            for (Step step : chain.steps())
            {
                ReactionFamilyTemplate template = ReactionTemplateRegistry.find(step.template())
                        .orElseThrow(() -> new AssertionError(chain.id() + " references unknown template "
                                + step.template()));
                assertEquals(template.reactants().stream().map(ReactionFamilyTemplate.Amount::id)
                                .collect(java.util.stream.Collectors.toCollection(TreeSet::new)),
                        new TreeSet<>(step.inputs()),
                        chain.id() + " " + step.id() + " inputs differ from " + template.id());
                assertEquals(template.products().stream().map(ReactionFamilyTemplate.Amount::id)
                                .collect(java.util.stream.Collectors.toCollection(TreeSet::new)),
                        new TreeSet<>(step.outputs()),
                        chain.id() + " " + step.id() + " outputs differ from " + template.id());
                assertTrue(template.id().equals(step.template()));
            }
        }
    }

    @Test
    void everyChainSubstanceIsShippedData()
    {
        ReactionTemplateRegistry.SpeciesLookup species = TemplateTestData.speciesLookup();
        for (Chain chain : RouteChainRegistry.all())
            for (String substance : chain.substances())
                assertTrue(species.find(substance).isPresent(),
                        chain.id() + " mentions unknown substance " + substance);
    }

    @Test
    void startingMaterialsAreExactlyTheExternalStepInputs()
    {
        for (Chain chain : RouteChainRegistry.all())
        {
            Set<String> produced = new LinkedHashSet<>();
            Set<String> external = new LinkedHashSet<>();
            for (Step step : chain.steps())
            {
                for (String input : step.inputs())
                    if (!produced.contains(input)) external.add(input);
                produced.addAll(step.outputs());
            }
            assertEquals(external, new LinkedHashSet<>(chain.startingMaterials()), chain.id());
            assertFalse(chain.startingMaterials().contains(chain.target()),
                    chain.id() + " must not require its own target as a feed");
            for (String starting : chain.startingMaterials())
                assertTrue(chain.substances().contains(starting), chain.id() + " " + starting);
        }
    }

    @Test
    void everyChainTemplateHasAuthoredConditions()
    {
        for (Chain chain : RouteChainRegistry.all())
            for (String template : chain.templates())
                assertTrue(TemplateConditions.find(template).isPresent(),
                        chain.id() + " uses template without authored conditions: " + template);
    }

    @Test
    void parserAcceptsAValidChainDocument()
    {
        List<Chain> parsed = RouteChainRegistry.parse(validDocument());
        assertEquals(1, parsed.size());
        Chain chain = parsed.get(0);
        assertEquals("chain_probe", chain.id());
        assertEquals(List.of("a", "b", "c", "d"), chain.path());
        assertEquals(List.of("a"), chain.startingMaterials());
        assertEquals(List.of("tpl_a", "tpl_b", "tpl_c"), chain.templates());
        assertEquals(3, chain.steps().size());
    }

    @Test
    void parserRejectsMalformedChainDocuments()
    {
        String good = validDocument();
        String s1 = step("s1", "tpl_a", "a", "[\"a\"]", "[\"b\"]", "b");
        String s2 = step("s2", "tpl_b", "b", "[\"b\"]", "[\"c\"]", "c");
        String s3 = step("s3", "tpl_c", "c", "[\"c\"]", "[\"d\"]", "d");
        List<String> documents = new ArrayList<>();
        documents.add("not json");
        documents.add("[]");
        documents.add("{}");
        documents.add(good.replace("\"schema\":1", "\"schema\":2"));
        documents.add(document(chain(s1 + "," + s2)));
        documents.add(good.replace("\"starting_materials\":[\"a\"]", "\"starting_materials\":[\"a\",\"b\"]"));
        documents.add(good.replace("\"target\":\"d\"", "\"target\":\"e\""));
        documents.add(good.replace("\"substrate\":\"b\"", "\"substrate\":\"c\""));
        documents.add(good.replace("\"id\":\"s2\"", "\"id\":\"s1\""));
        documents.add(good.replace("\"template\":\"tpl_a\"", "\"template\":\"Bad/Template\""));
        documents.add(good.replace("\"template\":\"tpl_a\"", "\"template\":\"\""));
        documents.add(good.replace("\"name_en\":\"Probe Chain\"", "\"name_en\":\"\""));
        documents.add(good.replace("\"outputs\":[\"d\"]", "\"outputs\":[\"e\"]"));
        documents.add(good.replace("\"outputs\":[\"b\"]", "\"outputs\":[\"b\",\"d\"]"));
        documents.add(good.replace("\"outputs\":[\"d\"]", "\"outputs\":[\"a\"]")
                .replace("\"product\":\"d\"", "\"product\":\"a\"")
                .replace("\"target\":\"d\"", "\"target\":\"a\""));
        documents.add(good.replace("\"inputs\":[\"b\"]", "\"inputs\":[\"c\"]"));
        documents.add(document(chain(s1 + "," + s2 + "," + s3) + "," + chain(s1 + "," + s2 + "," + s3)));
        documents.add("{\"schema\":1,\"chains\":[]}");
        documents.add(good.replace("\"schema\":1,", "\"extra\":1,\"schema\":1,"));
        documents.add(good.replace("\"id\":\"chain_probe\",", "\"id\":\"chain_probe\",\"extra\":1,"));
        documents.add(good.replace("\"id\":\"s1\",", "\"id\":\"s1\",\"extra\":1,"));
        documents.add(good.replace("\"starting_materials\":[\"a\"]", "\"starting_materials\":[]"));
        documents.add(good.replace("\"steps\":[", "\"steps\":[,"));

        for (String document : documents)
            assertThrows(IllegalArgumentException.class, () -> RouteChainRegistry.parse(document),
                    "document must be rejected: " + document);
    }

    private static String step(String id, String template, String substrate, String inputs, String outputs,
                               String product)
    {
        return "{\"id\":\"" + id + "\",\"template\":\"" + template + "\",\"substrate\":\"" + substrate
                + "\",\"inputs\":" + inputs + ",\"outputs\":" + outputs + ",\"product\":\"" + product + "\"}";
    }

    private static String chain(String steps)
    {
        return "{\"id\":\"chain_probe\",\"name_en\":\"Probe Chain\",\"name_zh\":\"探针链\","
                + "\"target\":\"d\",\"starting_materials\":[\"a\"],\"steps\":[" + steps + "]}";
    }

    private static String document(String chains)
    {
        return "{\"schema\":1,\"chains\":[" + chains + "]}";
    }

    private static String validDocument()
    {
        String steps = step("s1", "tpl_a", "a", "[\"a\"]", "[\"b\"]", "b") + ","
                + step("s2", "tpl_b", "b", "[\"b\"]", "[\"c\"]", "c") + ","
                + step("s3", "tpl_c", "c", "[\"c\"]", "[\"d\"]", "d");
        return document(chain(steps));
    }
}
