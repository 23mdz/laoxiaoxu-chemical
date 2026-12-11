package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TemplateJsonLoaderTest
{
    private static final SpeciesId ACID = new SpeciesId("test_acid");
    private static final SpeciesId BASE = new SpeciesId("test_base");
    private static final SpeciesId SALT = new SpeciesId("demo_salt");
    private static final SpeciesId WATER = new SpeciesId("demo_water");

    private static final String VALID_TEMPLATE = """
            {
              "schema": 1,
              "templates": [
                {
                  "id": "acid_base_demo",
                  "family": "ACID_BASE",
                  "slots": [
                    {"key": "acid", "role": "REACTANT", "capabilities": ["ACID"], "stoichiometry": 1.0},
                    {"key": "base", "role": "REACTANT", "capabilities": ["BASE"], "stoichiometry": 1.0}
                  ],
                  "products": [
                    {"species": "demo_salt", "stoichiometry": 1.0},
                    {"species": "demo_water", "stoichiometry": 1.0}
                  ]
                }
              ]
            }
            """;

    @Test
    void validTemplateGeneratesInstance()
    {
        List<ReactionTemplate> templates = TemplateJsonLoader.parse(VALID_TEMPLATE);

        assertEquals(1, templates.size());
        ReactionTemplate template = templates.get(0);
        assertEquals("acid_base_demo", template.id());
        assertEquals(TemplateFamily.ACID_BASE, template.family());
        assertEquals(2, template.slots().size());

        CapabilityCatalog catalog = CapabilityCatalog.of(Map.of(
                ACID, List.of(SpeciesCapability.ACID),
                BASE, List.of(SpeciesCapability.BASE)));
        TemplateContext context = TemplateContext.of(
                InventorySnapshot.of(Map.of(ACID, 1.0, BASE, 1.0)), catalog);

        SandboxReactionNetwork.Result result =
                new SandboxReactionNetwork(TemplateRegistry.of(template)).enumerate(context);

        assertEquals(1, result.instances().size(), result.diagnostics().toString());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
        ReactionInstance instance = result.instances().get(0);
        assertEquals("acid_base_demo", instance.templateId());
        assertEquals(TemplateFamily.ACID_BASE, instance.family());
        assertEquals(Map.of(ACID, 1.0, BASE, 1.0), instance.reactants());
        assertEquals(Map.of(SALT, 1.0, WATER, 1.0), instance.products());
    }

    @Test
    void rejectsDuplicateTemplateIds()
    {
        String json = """
                {
                  "schema": 1,
                  "templates": [
                    {
                      "id": "duplicate_demo", "family": "ACID_BASE",
                      "slots": [{"key": "acid", "role": "REACTANT", "capabilities": ["ACID"], "stoichiometry": 1.0}],
                      "products": [{"species": "demo_salt", "stoichiometry": 1.0}]
                    },
                    {
                      "id": "duplicate_demo", "family": "ACID_BASE",
                      "slots": [{"key": "acid", "role": "REACTANT", "capabilities": ["ACID"], "stoichiometry": 1.0}],
                      "products": [{"species": "demo_salt", "stoichiometry": 1.0}]
                    }
                  ]
                }
                """;

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> TemplateJsonLoader.parse(json));
        assertTrue(error.getMessage().contains("duplicate"), error.getMessage());
    }

    @Test
    void rejectsUnknownFamily()
    {
        String json = """
                {
                  "schema": 1,
                  "templates": [
                    {
                      "id": "bad_family_demo", "family": "NOT_A_FAMILY",
                      "slots": [{"key": "acid", "role": "REACTANT", "capabilities": ["ACID"], "stoichiometry": 1.0}],
                      "products": [{"species": "demo_salt", "stoichiometry": 1.0}]
                    }
                  ]
                }
                """;

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> TemplateJsonLoader.parse(json));
        assertTrue(error.getMessage().contains("family"), error.getMessage());
        assertTrue(error.getMessage().contains("NOT_A_FAMILY"), error.getMessage());
    }

    @Test
    void rejectsEmptySlots()
    {
        String json = """
                {
                  "schema": 1,
                  "templates": [
                    {
                      "id": "empty_slots_demo", "family": "ACID_BASE",
                      "slots": [],
                      "products": [{"species": "demo_salt", "stoichiometry": 1.0}]
                    }
                  ]
                }
                """;

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> TemplateJsonLoader.parse(json));
        assertTrue(error.getMessage().contains("slots"), error.getMessage());
    }

    @Test
    void rejectsNegativeStoichiometry()
    {
        String json = """
                {
                  "schema": 1,
                  "templates": [
                    {
                      "id": "negative_demo", "family": "ACID_BASE",
                      "slots": [{"key": "acid", "role": "REACTANT", "capabilities": ["ACID"], "stoichiometry": -1.0}],
                      "products": [{"species": "demo_salt", "stoichiometry": 1.0}]
                    }
                  ]
                }
                """;

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> TemplateJsonLoader.parse(json));
        assertTrue(error.getMessage().contains("stoichiometry"), error.getMessage());
    }
}
