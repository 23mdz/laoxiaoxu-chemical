package com.chemical.core.reaction.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SandboxReactionNetworkTest
{
    private static final SpeciesId ACID_SPECIES = new SpeciesId("test_acid");
    private static final SpeciesId BASE_SPECIES = new SpeciesId("test_base");
    private static final SpeciesId SALT = new SpeciesId("test_salt");
    private static final SpeciesId WATER = new SpeciesId("test_water");
    private static final SpeciesId HALIDE_A = new SpeciesId("test_halide_a");
    private static final SpeciesId HALIDE_B = new SpeciesId("test_halide_b");
    private static final SpeciesId ACID_SPECIES_2 = new SpeciesId("test_acid_2");

    private static final CapabilityCatalog CATALOG = CapabilityCatalog.of(Map.of(
            ACID_SPECIES, List.of(SpeciesCapability.ACID),
            BASE_SPECIES, List.of(SpeciesCapability.BASE),
            HALIDE_A, List.of(SpeciesCapability.HALIDE),
            HALIDE_B, List.of(SpeciesCapability.HALIDE)));

    private static ReactionTemplate.Slot reactant(String key, SpeciesCapability capability, double amount)
    {
        return new ReactionTemplate.Slot(key, SpeciesRole.REACTANT, Set.of(capability), amount);
    }

    @Test
    void fakeTemplateWithTwoSpeciesCreatesInstance()
    {
        ReactionTemplate template = new FakeTemplate("neutralization_demo", TemplateFamily.ACID_BASE,
                List.of(reactant("acid", SpeciesCapability.ACID, 1.0),
                        reactant("base", SpeciesCapability.BASE, 1.0)),
                Map.of(SALT, 1.0, WATER, 1.0), false);
        SandboxReactionNetwork network = new SandboxReactionNetwork(TemplateRegistry.of(template));
        TemplateContext context = TemplateContext.of(
                InventorySnapshot.of(Map.of(ACID_SPECIES, 2.0, BASE_SPECIES, 2.0)), CATALOG);

        SandboxReactionNetwork.Result result = network.enumerate(context);

        assertEquals(1, result.instances().size());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
        ReactionInstance instance = result.instances().get(0);
        assertEquals("neutralization_demo", instance.templateId());
        assertEquals(TemplateFamily.ACID_BASE, instance.family());
        assertEquals(Map.of(ACID_SPECIES, 1.0, BASE_SPECIES, 1.0), instance.reactants());
        assertEquals(Map.of(SALT, 1.0, WATER, 1.0), instance.products());
        assertEquals(Map.of("acid", ACID_SPECIES, "base", BASE_SPECIES), instance.bindings());
    }

    @Test
    void sameInputDedupesSymmetricalBindings()
    {
        ReactionTemplate template = new FakeTemplate("halide_pair", TemplateFamily.METATHESIS,
                List.of(reactant("left", SpeciesCapability.HALIDE, 1.0),
                        reactant("right", SpeciesCapability.HALIDE, 1.0)),
                Map.of(SALT, 1.0), false);
        SandboxReactionNetwork network = new SandboxReactionNetwork(TemplateRegistry.of(template));
        TemplateContext context = TemplateContext.of(
                InventorySnapshot.of(Map.of(HALIDE_A, 1.0, HALIDE_B, 1.0)), CATALOG);

        SandboxReactionNetwork.Result result = network.enumerate(context);

        assertEquals(1, result.instances().size(), "slot permutations must dedupe to one input");
        assertEquals(Map.of(HALIDE_A, 1.0, HALIDE_B, 1.0), result.instances().get(0).reactants());
    }

    @Test
    void candidateLimitEmitsDiagnostic()
    {
        ReactionTemplate template = new FakeTemplate("acid_only", TemplateFamily.ACID_BASE,
                List.of(reactant("acid", SpeciesCapability.ACID, 1.0)), Map.of(SALT, 1.0), false);
        CapabilityCatalog catalog = CapabilityCatalog.of(Map.of(
                ACID_SPECIES, List.of(SpeciesCapability.ACID),
                ACID_SPECIES_2, List.of(SpeciesCapability.ACID)));
        TemplateContext context = TemplateContext.of(
                InventorySnapshot.of(Map.of(ACID_SPECIES, 1.0, ACID_SPECIES_2, 1.0)), catalog,
                new NetworkLimits(1));

        SandboxReactionNetwork.Result result =
                new SandboxReactionNetwork(TemplateRegistry.of(template)).enumerate(context);

        assertEquals(1, result.instances().size());
        assertEquals(1, result.diagnostics().size(), result.diagnostics().toString());
        assertEquals(SandboxReactionNetwork.DiagnosticCode.CANDIDATE_LIMIT,
                result.diagnostics().get(0).code());
    }

    @Test
    void missingCapabilityReturnsEmptyResult()
    {
        ReactionTemplate template = new FakeTemplate("acid_only", TemplateFamily.ACID_BASE,
                List.of(reactant("acid", SpeciesCapability.ACID, 1.0)), Map.of(SALT, 1.0), false);
        // The species exists but is not capable of taking part in this family.
        CapabilityCatalog catalog = CapabilityCatalog.of(Map.of(
                ACID_SPECIES, List.of(SpeciesCapability.ELECTROLYTE)));
        TemplateContext context = TemplateContext.of(
                InventorySnapshot.of(Map.of(ACID_SPECIES, 1.0)), catalog);

        SandboxReactionNetwork.Result result =
                new SandboxReactionNetwork(TemplateRegistry.of(template)).enumerate(context);

        assertTrue(result.instances().isEmpty());
        assertTrue(result.diagnostics().isEmpty(), result.diagnostics().toString());
    }

    @Test
    void missingThermoEmitsDiagnostic()
    {
        ReactionTemplate template = new FakeTemplate("thermo_demo", TemplateFamily.REDOX,
                List.of(reactant("acid", SpeciesCapability.ACID, 1.0)), Map.of(SALT, 1.0), true);
        TemplateContext context = TemplateContext.of(
                InventorySnapshot.of(Map.of(ACID_SPECIES, 1.0)), CATALOG);

        SandboxReactionNetwork.Result result =
                new SandboxReactionNetwork(TemplateRegistry.of(template)).enumerate(context);

        assertTrue(result.instances().isEmpty());
        assertEquals(1, result.diagnostics().size(), result.diagnostics().toString());
        assertEquals(SandboxReactionNetwork.DiagnosticCode.MISSING_THERMO,
                result.diagnostics().get(0).code());
    }

    /** Minimal template: slots + a fixed product map; optionally reports missing thermo data. */
    private static final class FakeTemplate implements ReactionTemplate
    {
        private final String id;
        private final TemplateFamily family;
        private final List<Slot> slots;
        private final Map<SpeciesId, Double> products;
        private final boolean missingThermo;

        FakeTemplate(String id, TemplateFamily family, List<Slot> slots,
                     Map<SpeciesId, Double> products, boolean missingThermo)
        {
            this.id = id;
            this.family = family;
            this.slots = List.copyOf(slots);
            this.products = Map.copyOf(products);
            this.missingThermo = missingThermo;
        }

        @Override
        public String id()
        {
            return id;
        }

        @Override
        public TemplateFamily family()
        {
            return family;
        }

        @Override
        public List<Slot> slots()
        {
            return slots;
        }

        @Override
        public Optional<ReactionInstance> instantiate(TemplateMatch match, TemplateContext context)
        {
            if (missingThermo) return Optional.empty();
            return Optional.of(ReactionInstance.of(match, products));
        }
    }
}
