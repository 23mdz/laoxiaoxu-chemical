package com.chemical.core.reaction.sandbox;

import com.chemical.chemistry.sandbox.CapabilityJsonLoader;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    private static final SpeciesId CALCIUM_CARBONATE = new SpeciesId("calcium_carbonate");
    private static final SpeciesId CALCIUM_OXIDE = new SpeciesId("calcium_oxide");
    private static final SpeciesId CALCIUM_HYDROXIDE = new SpeciesId("calcium_hydroxide");
    private static final SpeciesId CARBON_DIOXIDE = new SpeciesId("carbon_dioxide");
    private static final SpeciesId SULFUR = new SpeciesId("sulfur");
    private static final SpeciesId SULFUR_DIOXIDE = new SpeciesId("sulfur_dioxide");
    private static final SpeciesId SULFUR_TRIOXIDE = new SpeciesId("sulfur_trioxide");
    private static final SpeciesId SULFURIC_ACID = new SpeciesId("sulfuric_acid");
    private static final SpeciesId OXYGEN = new SpeciesId("oxygen");
    private static final SpeciesId HYDROGEN = new SpeciesId("hydrogen");
    private static final SpeciesId SODIUM_HYDROXIDE = new SpeciesId("sodium_hydroxide");
    private static final SpeciesId HYDROCHLORIC_ACID = new SpeciesId("hydrochloric_acid");
    private static final SpeciesId CARBONIC_ACID = new SpeciesId("carbonic_acid");
    private static final SpeciesId CALCIUM_CHLORIDE = new SpeciesId("calcium_chloride");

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

    /** Template ids that matched one enumeration, for exact no-false-match assertions. */
    private static Set<String> matchedTemplates(SandboxReactionNetwork.Result result)
    {
        return result.instances().stream()
                .map(ReactionInstance::templateId)
                .collect(Collectors.toSet());
    }

    private static ReactionInstance instanceFor(SandboxReactionNetwork.Result result, String templateId)
    {
        for (ReactionInstance instance : result.instances())
            if (instance.templateId().equals(templateId)) return instance;
        throw new AssertionError(templateId + " did not enumerate; found " + matchedTemplates(result)
                + ", diagnostics " + result.diagnostics());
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
        assertTrue(capabilities.capabilities(CALCIUM_OXIDE).contains(SpeciesCapability.QUICKLIME),
                "calcium_oxide capabilities: " + capabilities.capabilities(CALCIUM_OXIDE));
        assertTrue(capabilities.capabilities(CALCIUM_HYDROXIDE).contains(SpeciesCapability.SLAKED_LIME),
                "calcium_hydroxide capabilities: " + capabilities.capabilities(CALCIUM_HYDROXIDE));
        assertTrue(capabilities.capabilities(SULFUR).contains(SpeciesCapability.SULFUR),
                "sulfur capabilities: " + capabilities.capabilities(SULFUR));
        assertTrue(capabilities.capabilities(SULFUR_DIOXIDE).contains(SpeciesCapability.SULFUR_DIOXIDE),
                "sulfur_dioxide capabilities: " + capabilities.capabilities(SULFUR_DIOXIDE));
        assertTrue(capabilities.capabilities(SULFUR_TRIOXIDE).contains(SpeciesCapability.SULFUR_TRIOXIDE),
                "sulfur_trioxide capabilities: " + capabilities.capabilities(SULFUR_TRIOXIDE));
        assertTrue(capabilities.capabilities(HYDROCHLORIC_ACID).contains(SpeciesCapability.HYDROCHLORIC_ACID),
                "hydrochloric_acid capabilities: " + capabilities.capabilities(HYDROCHLORIC_ACID));
        assertTrue(capabilities.capabilities(HYDROCHLORIC_ACID).contains(SpeciesCapability.ACID),
                "hydrochloric_acid stays ACID: " + capabilities.capabilities(HYDROCHLORIC_ACID));
        assertFalse(capabilities.capabilities(CARBONIC_ACID).contains(SpeciesCapability.HYDROCHLORIC_ACID),
                "carbonic_acid must not claim HYDROCHLORIC_ACID: "
                        + capabilities.capabilities(CARBONIC_ACID));
        assertTrue(capabilities.capabilities(CARBON_DIOXIDE).contains(SpeciesCapability.CARBON_DIOXIDE),
                "carbon_dioxide capabilities: " + capabilities.capabilities(CARBON_DIOXIDE));
        assertTrue(capabilities.capabilities(CARBON_DIOXIDE).contains(SpeciesCapability.GAS),
                "carbon_dioxide stays GAS: " + capabilities.capabilities(CARBON_DIOXIDE));
        assertFalse(capabilities.capabilities(OXYGEN).contains(SpeciesCapability.CARBON_DIOXIDE),
                "oxygen must not claim CARBON_DIOXIDE: " + capabilities.capabilities(OXYGEN));
        assertFalse(capabilities.capabilities(HYDROGEN).contains(SpeciesCapability.CARBON_DIOXIDE),
                "hydrogen must not claim CARBON_DIOXIDE: " + capabilities.capabilities(HYDROGEN));

        List<ReactionTemplate> templates = TemplateJsonLoader.parse(readTemplateResource());
        assertEquals(20, templates.size());
        TemplateRegistry registry = new TemplateRegistry(templates);
        assertEquals("p4_strong_acid_base_water",
                registry.find("p4_strong_acid_base_water").orElseThrow().id());
        assertEquals(TemplateFamily.ACID_BASE,
                registry.find("p4_strong_acid_base_water").orElseThrow().family());
        assertEquals("p4_silver_chloride_precipitation",
                registry.find("p4_silver_chloride_precipitation").orElseThrow().id());
        assertEquals(TemplateFamily.PRECIPITATION,
                registry.find("p4_silver_chloride_precipitation").orElseThrow().family());
        assertEquals(5, registry.byFamily(TemplateFamily.ACID_BASE).size());
        assertEquals(1, registry.byFamily(TemplateFamily.PRECIPITATION).size());
        assertEquals(2, registry.byFamily(TemplateFamily.REDOX).size());
        assertEquals(2, registry.byFamily(TemplateFamily.COMBUSTION).size());
        assertEquals(2, registry.byFamily(TemplateFamily.GAS_ABSORPTION).size());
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

    @Test
    void limeChainEnumeratesFromRealData() throws IOException
    {
        TemplateRegistry registry = templateRegistry();
        CapabilityCatalog capabilities = capabilities();

        SandboxReactionNetwork.Result calcination = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(CALCIUM_CARBONATE, 1.0)), capabilities));
        assertEquals(1, calcination.instances().size(), calcination.diagnostics().toString());
        ReactionInstance burn = instanceFor(calcination, "p4_limestone_calcination");
        assertEquals("p4_limestone_calcination", burn.templateId());
        assertEquals(Map.of(CALCIUM_OXIDE, 1.0, CARBON_DIOXIDE, 1.0), burn.products());

        SandboxReactionNetwork.Result slaking = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(CALCIUM_OXIDE, 1.0, WATER, 1.0)), capabilities));
        // water electrolysis also matches any inventory holding at least 1 mol water
        assertEquals(Set.of("p4_lime_slaking", "p4_water_electrolysis"), matchedTemplates(slaking),
                "diagnostics " + slaking.diagnostics());
        ReactionInstance slake = instanceFor(slaking, "p4_lime_slaking");
        assertEquals("p4_lime_slaking", slake.templateId());
        assertEquals(TemplateFamily.ACID_BASE, slake.family());
        assertEquals(Map.of(CALCIUM_OXIDE, 1.0, WATER, 1.0), slake.reactants());
        assertEquals(Map.of(CALCIUM_HYDROXIDE, 1.0), slake.products());

        SandboxReactionNetwork.Result carbonation = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(CALCIUM_HYDROXIDE, 1.0, CARBON_DIOXIDE, 1.0)),
                        capabilities));
        assertEquals(1, carbonation.instances().size(), carbonation.diagnostics().toString());
        ReactionInstance carbonate = instanceFor(carbonation, "p4_lime_carbonation");
        assertEquals("p4_lime_carbonation", carbonate.templateId());
        assertEquals(TemplateFamily.ACID_BASE, carbonate.family());
        assertEquals(Map.of(CALCIUM_HYDROXIDE, 1.0, CARBON_DIOXIDE, 1.0), carbonate.reactants());
        assertEquals(Map.of(CALCIUM_CARBONATE, 1.0, WATER, 1.0), carbonate.products());
    }

    @Test
    void acidCarbonateTemplateBindsOnlyHydrochloricAcid() throws IOException
    {
        TemplateRegistry registry = templateRegistry();
        CapabilityCatalog capabilities = capabilities();

        // 2 HCl + CaCO3 -> CaCl2 + CO2 + H2O: the authored 2:1 acid charge.
        SandboxReactionNetwork.Result hydrochloric = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(HYDROCHLORIC_ACID, 2.0, CALCIUM_CARBONATE, 1.0)),
                        capabilities));
        ReactionInstance gasEvolution = instanceFor(hydrochloric, "p4_acid_carbonate_gas_evolution");
        assertEquals(TemplateFamily.GAS_EVOLUTION, gasEvolution.family());
        assertEquals(Map.of(HYDROCHLORIC_ACID, 2.0, CALCIUM_CARBONATE, 1.0), gasEvolution.reactants());
        assertEquals(Map.of(CALCIUM_CHLORIDE, 1.0, CARBON_DIOXIDE, 1.0, WATER, 1.0),
                gasEvolution.products());
        assertEquals(HYDROCHLORIC_ACID, gasEvolution.bindings().get("acid"));
        assertEquals(CALCIUM_CARBONATE, gasEvolution.bindings().get("carbonate"));

        // Carbonic acid still carries ACID, but it is not hydrochloric acid:
        // binding it would invent chloride and leave carbon unbalanced, so the
        // gas evolution template must not enumerate. Only calcination consumes
        // the carbonate feed from this inventory.
        SandboxReactionNetwork.Result carbonic = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(CARBONIC_ACID, 2.0, CALCIUM_CARBONATE, 1.0)),
                        capabilities));
        assertEquals(Set.of("p4_limestone_calcination"), matchedTemplates(carbonic),
                "carbonic acid must not fill the acid slot; diagnostics " + carbonic.diagnostics());
    }

    @Test
    void carbonBearingGasSlotsBindOnlyCarbonDioxide() throws IOException
    {
        TemplateRegistry registry = templateRegistry();
        CapabilityCatalog capabilities = capabilities();

        // B2b regression: hydrogen/oxygen from water electrolysis must not fill
        // the gas slot of carbonation/hydration/absorption. Binding them would
        // create calcium carbonate or carbonic acid without a carbon source,
        // which was the +17.2 % mass / carbon 1.000 -> 1.635 consequence.
        SandboxReactionNetwork.Result carbonationWithOxygen = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(CALCIUM_HYDROXIDE, 1.0, OXYGEN, 1.0)),
                        capabilities));
        assertEquals(Set.of(), matchedTemplates(carbonationWithOxygen),
                "oxygen must not carbonate slaked lime; diagnostics "
                        + carbonationWithOxygen.diagnostics());

        SandboxReactionNetwork.Result hydrationWithOxygen = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(OXYGEN, 1.0, WATER, 1.0)), capabilities));
        assertEquals(Set.of("p4_water_electrolysis"), matchedTemplates(hydrationWithOxygen),
                "oxygen must not hydrate to carbonic acid; diagnostics "
                        + hydrationWithOxygen.diagnostics());

        SandboxReactionNetwork.Result hydrationWithHydrogen = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(HYDROGEN, 1.0, WATER, 1.0)), capabilities));
        assertEquals(Set.of("p4_water_electrolysis"), matchedTemplates(hydrationWithHydrogen),
                "hydrogen must not hydrate to carbonic acid; diagnostics "
                        + hydrationWithHydrogen.diagnostics());

        SandboxReactionNetwork.Result absorptionWithOxygen = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(OXYGEN, 1.0, SODIUM_HYDROXIDE, 2.0)),
                        capabilities));
        assertEquals(Set.of(), matchedTemplates(absorptionWithOxygen),
                "oxygen must not fill the CO2 absorption gas slot; diagnostics "
                        + absorptionWithOxygen.diagnostics());

        // Real CO2 still fills all three slots.
        SandboxReactionNetwork.Result hydration = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(CARBON_DIOXIDE, 1.0, WATER, 1.0)), capabilities));
        assertEquals(Set.of("p4_co2_hydration", "p4_water_electrolysis"),
                matchedTemplates(hydration), "diagnostics " + hydration.diagnostics());
        ReactionInstance hydrate = instanceFor(hydration, "p4_co2_hydration");
        assertEquals(Map.of(CARBON_DIOXIDE, 1.0, WATER, 1.0), hydrate.reactants());
        assertEquals(CARBON_DIOXIDE, hydrate.bindings().get("gas"));

        SandboxReactionNetwork.Result absorption = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(CARBON_DIOXIDE, 1.0, SODIUM_HYDROXIDE, 2.0)),
                        capabilities));
        assertEquals(Set.of("p4_co2_absorption"), matchedTemplates(absorption),
                "diagnostics " + absorption.diagnostics());
        ReactionInstance absorb = instanceFor(absorption, "p4_co2_absorption");
        assertEquals(CARBON_DIOXIDE, absorb.bindings().get("gas"));
    }

    @Test
    void sulfuricAcidChainEnumeratesFromRealData() throws IOException
    {
        TemplateRegistry registry = templateRegistry();
        CapabilityCatalog capabilities = capabilities();

        SandboxReactionNetwork.Result combustion = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(SULFUR, 1.0, OXYGEN, 1.0)), capabilities));
        assertEquals(1, combustion.instances().size(), combustion.diagnostics().toString());
        ReactionInstance burn = instanceFor(combustion, "p4_sulfur_combustion");
        assertEquals("p4_sulfur_combustion", burn.templateId());
        assertEquals(TemplateFamily.COMBUSTION, burn.family());
        assertEquals(Map.of(SULFUR, 1.0, OXYGEN, 1.0), burn.reactants());
        assertEquals(Map.of(SULFUR_DIOXIDE, 1.0), burn.products());

        SandboxReactionNetwork.Result oxidation = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(SULFUR_DIOXIDE, 2.0, OXYGEN, 1.0)), capabilities));
        assertEquals(1, oxidation.instances().size(), oxidation.diagnostics().toString());
        ReactionInstance oxidize = instanceFor(oxidation, "p4_so2_oxidation");
        assertEquals("p4_so2_oxidation", oxidize.templateId());
        assertEquals(TemplateFamily.REDOX, oxidize.family());
        assertEquals(Map.of(SULFUR_DIOXIDE, 2.0, OXYGEN, 1.0), oxidize.reactants());
        assertEquals(Map.of(SULFUR_TRIOXIDE, 2.0), oxidize.products());

        SandboxReactionNetwork.Result hydration = new SandboxReactionNetwork(registry)
                .enumerate(TemplateContext.of(
                        InventorySnapshot.of(Map.of(SULFUR_TRIOXIDE, 1.0, WATER, 1.0)), capabilities));
        // water electrolysis also matches any inventory holding at least 1 mol water
        assertEquals(Set.of("p4_so3_hydration", "p4_water_electrolysis"), matchedTemplates(hydration),
                "diagnostics " + hydration.diagnostics());
        ReactionInstance hydrate = instanceFor(hydration, "p4_so3_hydration");
        assertEquals("p4_so3_hydration", hydrate.templateId());
        assertEquals(TemplateFamily.GAS_ABSORPTION, hydrate.family());
        assertEquals(Map.of(SULFUR_TRIOXIDE, 1.0, WATER, 1.0), hydrate.reactants());
        assertEquals(Map.of(SULFURIC_ACID, 1.0), hydrate.products());
    }
}
