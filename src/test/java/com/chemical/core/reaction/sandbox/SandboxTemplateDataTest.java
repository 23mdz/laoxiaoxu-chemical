package com.chemical.core.reaction.sandbox;

import com.chemical.chemistry.sandbox.CapabilityJsonLoader;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end check of the authored sandbox data: the bundled capability
 * catalog, the bundled template document and the generic network/kinetics
 * classes working together.
 *
 * <p>Inventory note: the authored templates declare slots of 1.0 mol per
 * reaction unit and {@link SandboxReactionNetwork} requires a complete unit
 * ({@code available >= slot.stoichiometry()} before it binds), so enumeration
 * fixtures need at least 1 mol of each reactant. The prescribed 0.1 mol
 * (hydrogen/hydroxide) is kept for the mass-action state below.</p>
 */
class SandboxTemplateDataTest
{
    private static final SpeciesId H = new SpeciesId("hydrogen_ion");
    private static final SpeciesId OH = new SpeciesId("hydroxide");
    private static final SpeciesId WATER = new SpeciesId("water");
    private static final SpeciesId SILVER = new SpeciesId("silver_ion");
    private static final SpeciesId CHLORIDE = new SpeciesId("chloride");
    private static final SpeciesId SILVER_CHLORIDE = new SpeciesId("silver_chloride");

    private static final String TEMPLATE_RESOURCE = "/data/chemical/templates/sandbox.json";

    private static String readTemplateResource() throws IOException
    {
        try (InputStream stream = SandboxTemplateDataTest.class.getResourceAsStream(TEMPLATE_RESOURCE))
        {
            assertNotNull(stream, "missing bundled resource " + TEMPLATE_RESOURCE);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static CapabilityCatalog capabilities()
    {
        return CapabilityJsonLoader.loadBuiltin();
    }

    private static TemplateRegistry templateRegistry() throws IOException
    {
        List<ReactionTemplate> templates = TemplateJsonLoader.parse(readTemplateResource());
        return new TemplateRegistry(templates);
    }

    @Test
    void bundledCapabilitiesAndTemplatesLoad() throws IOException
    {
        CapabilityCatalog capabilities = capabilities();
        assertTrue(capabilities.capabilities(H).contains(SpeciesCapability.STRONG_ACID),
                "hydrogen_ion capabilities: " + capabilities.capabilities(H));
        assertTrue(capabilities.capabilities(OH).contains(SpeciesCapability.STRONG_BASE),
                "hydroxide capabilities: " + capabilities.capabilities(OH));
        assertTrue(capabilities.capabilities(SILVER).contains(SpeciesCapability.SILVER),
                "silver_ion capabilities: " + capabilities.capabilities(SILVER));
        assertTrue(capabilities.capabilities(CHLORIDE).contains(SpeciesCapability.HALIDE),
                "chloride capabilities: " + capabilities.capabilities(CHLORIDE));

        List<ReactionTemplate> templates = TemplateJsonLoader.parse(readTemplateResource());
        assertEquals(11, templates.size());
        TemplateRegistry registry = new TemplateRegistry(templates);
        assertEquals("p4_strong_acid_base_water",
                registry.find("p4_strong_acid_base_water").orElseThrow().id());
        assertEquals(TemplateFamily.ACID_BASE,
                registry.find("p4_strong_acid_base_water").orElseThrow().family());
        assertEquals("p4_silver_chloride_precipitation",
                registry.find("p4_silver_chloride_precipitation").orElseThrow().id());
        assertEquals(TemplateFamily.PRECIPITATION,
                registry.find("p4_silver_chloride_precipitation").orElseThrow().family());
        assertEquals(2, registry.byFamily(TemplateFamily.ACID_BASE).size());
        assertEquals(1, registry.byFamily(TemplateFamily.PRECIPITATION).size());
    }

    @Test
    void strongAcidBaseTemplateEnumeratesAndMassActionRuns() throws IOException
    {
        TemplateRegistry registry = templateRegistry();
        CapabilityCatalog capabilities = capabilities();

        InventorySnapshot inventory = InventorySnapshot.of(Map.of(H, 1.0, OH, 1.0));
        SandboxReactionNetwork.Result enumeration = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(inventory, capabilities));
        assertEquals(1, enumeration.instances().size(), enumeration.diagnostics().toString());
        ReactionInstance reaction = enumeration.instances().get(0);
        assertEquals("p4_strong_acid_base_water", reaction.templateId());
        assertEquals(TemplateFamily.ACID_BASE, reaction.family());
        assertEquals(Map.of(H, 1.0, OH, 1.0), reaction.reactants());
        assertEquals(Map.of(WATER, 1.0), reaction.products());
        assertEquals(H, reaction.bindings().get("acid"));
        assertEquals(OH, reaction.bindings().get("base"));

        MassActionKinetics.Parameters parameters = new MassActionKinetics.Parameters(
                1.0, 0.0, 1.0e14,
                Map.of(H, 1, OH, 1),
                Map.of(WATER, 1),
                0.0);
        SandboxState state = new SandboxState(Map.of(H, 0.1, OH, 0.1), 1.0, 298.15);
        SandboxReactionResult last = null;
        for (int step = 0; step < 100; step++)
        {
            last = MassActionKinetics.step(reaction, state, parameters, 0.01);
            assertEquals(SandboxReactionResult.Status.CONVERGED, last.status(),
                    "step " + step + ": " + last.note());
            assertTrue(last.extentMol() > 0.0, "step " + step + " extent");
            state = last.nextState();
        }
        assertNotNull(last);

        double hydrogen = state.moles().getOrDefault(H, 0.0);
        double hydroxide = state.moles().getOrDefault(OH, 0.0);
        double water = state.moles().getOrDefault(WATER, 0.0);

        assertTrue(hydrogen < 0.1, "H+ must decrease, got " + hydrogen);
        assertTrue(hydroxide < 0.1, "OH- must decrease, got " + hydroxide);
        assertTrue(water > 0.005, "water must be produced, got " + water);
        assertTrue(water < 0.02, "100 steps must not over-consume, got water " + water);
        assertEquals(0.0909, hydrogen, 0.005);
        assertEquals(hydrogen, hydroxide, 1e-12);
        assertEquals(0.0, hydrogen - hydroxide, 1e-12, "total charge must stay zero");
        assertEquals(0.1, hydrogen + water, 1e-9, "1 H+ consumed per water produced");
    }

    @Test
    void silverChlorideTemplateEnumerationFindsPrecipitation() throws IOException
    {
        TemplateRegistry registry = templateRegistry();
        CapabilityCatalog capabilities = capabilities();

        InventorySnapshot inventory = InventorySnapshot.of(Map.of(SILVER, 1.0, CHLORIDE, 1.0));
        SandboxReactionNetwork.Result enumeration = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(inventory, capabilities));
        assertEquals(1, enumeration.instances().size(), enumeration.diagnostics().toString());
        ReactionInstance precipitation = enumeration.instances().get(0);
        assertEquals("p4_silver_chloride_precipitation", precipitation.templateId());
        assertEquals(TemplateFamily.PRECIPITATION, precipitation.family());
        assertEquals(Map.of(SILVER, 1.0, CHLORIDE, 1.0), precipitation.reactants());
        assertEquals(Map.of(SILVER_CHLORIDE, 1.0), precipitation.products());
        assertEquals(SILVER, precipitation.bindings().get("metal"));
        assertEquals(CHLORIDE, precipitation.bindings().get("halide"));
    }
}
