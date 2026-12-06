package com.chemical.core.reaction.sandbox;

import com.chemical.chemistry.sandbox.CapabilityJsonLoader;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end check of the nine authored P4.1 seed families.
 *
 * <p>The bundled capability catalog and template document are read through the
 * production loaders (like {@link SandboxTemplateDataTest}) and enumerated with
 * one inventory holding every reactant of the nine seed templates. Each slot
 * needs only a positive amount to bind; the 2 mol sodium hydroxide inventory
 * covers the 2:1 absorption stoichiometry and 2 mol acid the gas evolution
 * stoichiometry.</p>
 */
class SandboxSeedTemplateFamiliesTest
{
    private static final String TEMPLATE_RESOURCE = "/data/chemical/templates/sandbox.json";

    private static final List<String> SEED_TEMPLATES = List.of(
            "p4_fe3_iodide_redox",
            "p4_limestone_calcination",
            "p4_co2_absorption",
            "p4_methane_combustion",
            "p4_zinc_copper_displacement",
            "p4_water_electrolysis",
            "p4_acid_carbonate_gas_evolution",
            "p4_co2_hydration",
            "p4_agcl_dissolution",
            "p4_brine_electrolysis",
            "p4_hcl_synthesis",
            "p4_bleach_formation",
            "p4_lime_slaking",
            "p4_lime_carbonation",
            "p4_sulfur_combustion",
            "p4_so2_oxidation",
            "p4_so3_hydration");

    private static SpeciesId id(String value)
    {
        return new SpeciesId(value);
    }

    private static TemplateRegistry registry() throws IOException
    {
        try (InputStream stream = SandboxSeedTemplateFamiliesTest.class.getResourceAsStream(TEMPLATE_RESOURCE))
        {
            assertNotNull(stream, "missing bundled resource " + TEMPLATE_RESOURCE);
            String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            return new TemplateRegistry(TemplateJsonLoader.parse(json));
        }
    }

    /** 1 mol of each slot reactant; 2 mol acid and 2 mol sodium hydroxide cover the 2:1 charges. */
    private static InventorySnapshot seedInventory()
    {
        Map<SpeciesId, Double> amounts = new LinkedHashMap<>();
        amounts.put(id("iron3"), 1.0);
        amounts.put(id("iodide"), 1.0);
        amounts.put(id("calcium_carbonate"), 1.0);
        amounts.put(id("carbon_dioxide"), 1.0);
        amounts.put(id("sodium_hydroxide"), 2.0);
        amounts.put(id("methane"), 1.0);
        amounts.put(id("oxygen"), 1.0);
        amounts.put(id("zinc"), 1.0);
        amounts.put(id("copper2"), 1.0);
        amounts.put(id("water"), 2.0);
        amounts.put(id("hydrochloric_acid"), 2.0);
        amounts.put(id("silver_chloride"), 1.0);
        amounts.put(id("sodium_chloride"), 2.0);
        amounts.put(id("chlorine"), 1.0);
        amounts.put(id("hydrogen"), 1.0);
        amounts.put(id("calcium_oxide"), 1.0);
        amounts.put(id("calcium_hydroxide"), 1.0);
        amounts.put(id("sulfur"), 1.0);
        amounts.put(id("sulfur_dioxide"), 2.0);
        amounts.put(id("sulfur_trioxide"), 1.0);
        return InventorySnapshot.of(amounts);
    }

    @Test
    void allNineSeedFamiliesEnumerateFromRealData() throws IOException
    {
        TemplateRegistry registry = registry();
        for (String templateId : SEED_TEMPLATES)
            assertTrue(registry.find(templateId).isPresent(), "missing seed template " + templateId);

        CapabilityCatalog capabilities = CapabilityJsonLoader.loadBuiltin();
        SandboxReactionNetwork.Result result = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(seedInventory(), capabilities));

        Set<String> found = result.instances().stream()
                .map(ReactionInstance::templateId)
                .collect(Collectors.toSet());
        for (String templateId : SEED_TEMPLATES)
            assertTrue(found.contains(templateId), templateId + " did not enumerate; found " + found
                    + ", diagnostics " + result.diagnostics());
    }

    @Test
    void fatSaponificationEnumeratesFromRealData() throws IOException
    {
        TemplateRegistry registry = registry();
        assertTrue(registry.find("p4_fat_saponification").isPresent(),
                "missing seed template p4_fat_saponification");

        CapabilityCatalog capabilities = CapabilityJsonLoader.loadBuiltin();
        Map<SpeciesId, Double> amounts = new LinkedHashMap<>();
        amounts.put(id("vegetable_oil"), 1.0);
        amounts.put(id("sodium_hydroxide"), 3.0);
        SandboxReactionNetwork.Result result = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(InventorySnapshot.of(amounts), capabilities));

        ReactionInstance saponification = result.instances().stream()
                .filter(instance -> instance.templateId().equals("p4_fat_saponification"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("p4_fat_saponification did not enumerate; found "
                        + result.instances().stream().map(ReactionInstance::templateId)
                                .collect(Collectors.toSet())
                        + ", diagnostics " + result.diagnostics()));
        assertEquals(TemplateFamily.SAPONIFICATION, saponification.family(),
                saponification.toString());
        assertEquals(3.0, saponification.products().getOrDefault(id("sodium_oleate"), 0.0), 1.0e-12);
        assertEquals(1.0, saponification.products().getOrDefault(id("glycerin"), 0.0), 1.0e-12);
    }
}
