package com.chemical.core.sandbox;

import com.chemical.core.species.AutoSpeciesRegistry;
import com.chemical.core.species.AutoSpeciesRegistry.Registration;
import com.chemical.core.species.AutoSpeciesRegistry.Status;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.PropertyValue;
import com.chemical.core.species.SpeciesApi.SpeciesCatalog;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutoSpeciesRegistryTest
{
    @Test
    void autoRegistersNewProductWithEstimatedProperties()
    {
        AutoSpeciesRegistry registry = new AutoSpeciesRegistry();
        Product product = unregisteredChlorinationProduct(SandboxTestData.benzene());
        assertFalse(product.registered());
        assertTrue(product.properties().isEmpty(), "the sandbox never fabricates properties before registration");

        Registration registration = registry.register(product);
        assertEquals(Status.CREATED, registration.status());
        assertTrue(registration.registered());
        assertTrue(registration.created());

        SpeciesId id = registration.speciesId().orElseThrow();
        assertTrue(id.value().startsWith("chem:auto:"), id.value());
        assertEquals(expectedAutoId(product.canonicalKey()), id.value());
        assertEquals(Optional.of("Unnamed C6H5Cl"), registration.name());

        SpeciesDescriptor descriptor = registration.descriptor().orElseThrow();
        assertEquals(id, descriptor.id());
        assertEquals("C6H5Cl", descriptor.formula());
        assertEquals(Phase.LIQUID, descriptor.phase());
        assertTrue(descriptor.graph().isPresent(), "auto species must keep their graph for chaining");
        assertEquals(product.canonicalKey(),
                CanonicalStructure.of(SpeciesGraphAdapter.fromSpecies(descriptor.graph().orElseThrow())).key());

        assertEquals(Set.of("molar_mass", "density"), descriptor.properties().keySet());
        PropertyValue molarMass = descriptor.property("molar_mass").orElseThrow();
        assertEquals(product.graph().molarMass(), molarMass.value(), 0.0);
        assertEquals("g/mol", molarMass.unit());
        assertFalse(molarMass.estimate(), "molar mass is computed from the graph, not a measured property");

        PropertyValue density = descriptor.property("density").orElseThrow();
        assertTrue(density.estimate(), "auto density must carry the ESTIMATED flag");
        assertTrue(density.confidence() < 0.5, "the coarse density heuristic must not claim confidence");
        assertEquals(product.graph().molarMass() * 10.0, density.value(), 1e-9);
        assertEquals("kg/m3", density.unit());

        for (String property : descriptor.properties().keySet())
            assertFalse(property.toLowerCase(Locale.ROOT).contains("gibbs"),
                    "auto registration must leave Gibbs energy UNKNOWN (absent), got " + property);

        assertEquals(1, registry.size());
        assertEquals(1, registry.ids().size());
        assertEquals(1, registry.canonicalKeys().size());
        assertTrue(registry.find(id).isPresent());
        assertTrue(registry.findByCanonicalKey(product.canonicalKey()).isPresent());
        assertEquals(Optional.of("Unnamed C6H5Cl"), registry.name(id));
    }

    @Test
    void sameStructureIsIdempotentAcrossOrdersAndAuthoringStyles()
    {
        AutoSpeciesRegistry registry = new AutoSpeciesRegistry();
        Product first = unregisteredChlorinationProduct(SandboxTestData.benzene());
        Product permuted = unregisteredChlorinationProduct(
                SandboxTestData.permute(SandboxTestData.benzene(), new int[]{3, 0, 5, 1, 4, 2}));

        Registration created = registry.register(first);
        Registration existing = registry.register(permuted);
        assertEquals(Status.CREATED, created.status());
        assertEquals(Status.EXISTING, existing.status());
        assertEquals(created.speciesId(), existing.speciesId());
        assertEquals(created.name(), existing.name());
        assertEquals(1, registry.size());

        Registration handwrittenGraph = registry.register(productOf(SandboxTestData.chlorobenzene()));
        assertEquals(Status.EXISTING, handwrittenGraph.status());
        assertEquals(created.speciesId(), handwrittenGraph.speciesId());
        assertEquals(1, registry.size());
    }

    @Test
    void explicitHydrogenAuthoringMapsToSameHydrogenNormalizedAutoSpecies()
    {
        AutoSpeciesRegistry registry = new AutoSpeciesRegistry();
        Product implicitProduct = productOf(SandboxTestData.benzene());
        Product explicitProduct = productOf(SandboxTestData.benzeneExplicitHydrogens());
        assertEquals(implicitProduct.canonicalKey(), explicitProduct.canonicalKey());
        assertNotEquals(implicitProduct.graph().atomCount(), explicitProduct.graph().atomCount());

        Registration first = registry.register(implicitProduct);
        Registration second = registry.register(explicitProduct);
        assertEquals(Status.CREATED, first.status());
        assertEquals(Status.EXISTING, second.status());
        assertEquals(first.speciesId(), second.speciesId());
        assertEquals(1, registry.size());
    }

    @Test
    void valenceViolationIsRejectedWithStructuredReason()
    {
        AutoSpeciesRegistry registry = new AutoSpeciesRegistry();
        MolecularGraph fourCoordinateNeutralNitrogen = MolecularGraph.builder().atom("N", 0, 4).build();

        Registration registration = registry.register(productOf(fourCoordinateNeutralNitrogen));

        assertEquals(Status.REJECTED, registration.status());
        assertFalse(registration.registered());
        assertTrue(registration.descriptor().isEmpty());
        assertTrue(registration.name().isEmpty());
        assertTrue(registration.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.VALENCE),
                () -> registration.violations().toString());
        assertEquals(0, registry.size());
        assertTrue(registry.canonicalKeys().isEmpty());
    }

    @Test
    void unknownElementIsRejectedWithoutRegistering()
    {
        AutoSpeciesRegistry registry = new AutoSpeciesRegistry();
        Registration registration = registry.register(
                productOf(MolecularGraph.builder().atom("Xx").build()));

        assertEquals(Status.REJECTED, registration.status());
        assertTrue(registration.violations().stream()
                        .anyMatch(v -> v.kind() == Violation.Kind.UNKNOWN_ELEMENT),
                () -> registration.violations().toString());
        assertEquals(0, registry.size());
    }

    @Test
    void canonicalKeyMismatchIsRejectedAsInvalidGraph()
    {
        AutoSpeciesRegistry registry = new AutoSpeciesRegistry();
        CanonicalStructure wrongCanonical = CanonicalStructure.of(SandboxTestData.benzene());
        Product tampered = new Product(Product.Role.MAIN, SandboxTestData.chlorobenzene(),
                wrongCanonical.formula(), wrongCanonical, Optional.empty(), Optional.empty());

        Registration registration = registry.register(tampered);

        assertEquals(Status.REJECTED, registration.status());
        assertTrue(registration.violations().stream()
                        .anyMatch(v -> v.kind() == Violation.Kind.INVALID_GRAPH),
                () -> registration.violations().toString());
        assertEquals(0, registry.size());
    }

    @Test
    void conservationFailureBlocksAutoRegistration()
    {
        AutoSpeciesRegistry registry = new AutoSpeciesRegistry();
        ReactionTemplate unbalanced = ReactionTemplate.builder("unbalanced", "Unbalanced chlorination")
                .substrate("ring", SandboxTemplates.aromaticRingCH(), 0)
                .substrate("halogen", SandboxTemplates.chlorineMolecule(), 1)
                .map("c", "p_c")
                .map("c1", "p_c1")
                .map("c2", "p_c2")
                .map("cl1", "p_cl")
                .addBond("p_c", "p_cl", 1)
                .changeImplicitHydrogens("p_c", -1)
                .build();

        TransformationRun run = MolecularGraphTransformation.withoutCatalog().applyAndRegister(
                unbalanced,
                List.of(Reactant.of(SandboxTestData.benzene()), Reactant.of(SandboxTestData.chlorine())),
                registry);

        assertFalse(run.applied());
        assertTrue(run.products().isEmpty());
        assertTrue(run.violations().stream()
                        .anyMatch(v -> v.kind() == Violation.Kind.ELEMENT_IMBALANCE),
                () -> run.violations().toString());
        assertEquals(0, registry.size(), "a conservation failure must not leave a registered species");
    }

    @Test
    void registrationFailureRollsBackTheWholeBatch()
    {
        AutoSpeciesRegistry registry = new AutoSpeciesRegistry();
        Product valid = productOf(SandboxTestData.chlorobenzene());
        Product invalid = productOf(MolecularGraph.builder().atom("N", 0, 4).build());
        TransformationRun synthetic = new TransformationRun(
                SandboxTemplates.aromaticChlorination(), List.of(), List.of(),
                List.of(valid, invalid), List.of());

        TransformationRun result = registry.registerProducts(synthetic);

        assertEquals(0, registry.size(), "the valid product must not be committed when the batch fails");
        assertEquals(List.of(valid, invalid), result.products(), "the run keeps its unregistered products");
        assertTrue(result.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.VALENCE),
                () -> result.violations().toString());
        assertTrue(registry.findByCanonicalKey(valid.canonicalKey()).isEmpty());
    }

    @Test
    void handWrittenStructureWinsOverAutoRegistration()
    {
        SpeciesCatalog base = SandboxTestData.catalogWithProducts();
        AutoSpeciesRegistry registry = new AutoSpeciesRegistry(base);
        Product product = unregisteredChlorinationProduct(SandboxTestData.benzene());

        Registration registration = registry.register(product);
        assertEquals(Status.BASE_CATALOG, registration.status());
        assertEquals("chlorobenzene", registration.speciesId().orElseThrow().value());
        assertTrue(registration.name().isEmpty(), "the core does not invent a name for a hand-written species");
        assertEquals(0, registry.size());

        TransformationRun run = MolecularGraphTransformation.withoutCatalog().applyAndRegister(
                SandboxTemplates.aromaticChlorination(),
                List.of(Reactant.of(SandboxTestData.benzene()), Reactant.of(SandboxTestData.chlorine())),
                registry);
        assertTrue(run.applied(), () -> run.violations().toString());
        assertEquals("chlorobenzene", run.mainProducts().get(0).speciesId().orElseThrow().value());
        assertEquals("hydrogen_chloride", run.byproducts().get(0).speciesId().orElseThrow().value());
        assertEquals(0, registry.size(), "hand-written structures must not be duplicated as auto species");

        TransformationRun mappedFromStart = new MolecularGraphTransformation(base).applyAndRegister(
                SandboxTemplates.aromaticChlorination(),
                List.of(Reactant.of(SandboxTestData.benzene()), Reactant.of(SandboxTestData.chlorine())),
                registry);
        assertEquals("chlorobenzene", mappedFromStart.mainProducts().get(0).speciesId().orElseThrow().value());
        assertEquals(0, registry.size());
    }

    @Test
    void autoSpeciesChainsIntoTheNextTransformation()
    {
        AutoSpeciesRegistry registry = new AutoSpeciesRegistry();
        MolecularGraphTransformation first = MolecularGraphTransformation.withoutCatalog();
        TransformationRun firstRun = first.applyAndRegister(SandboxTemplates.aromaticChlorination(),
                List.of(Reactant.of(SandboxTestData.benzene()), Reactant.of(SandboxTestData.chlorine())),
                registry);
        assertTrue(firstRun.applied(), () -> firstRun.violations().toString());
        Product firstMain = firstRun.mainProducts().get(0);
        assertTrue(firstMain.registered());
        String firstAutoId = firstMain.speciesId().orElseThrow().value();
        assertTrue(firstAutoId.startsWith("chem:auto:"));
        assertEquals(2, registry.size(), "chlorobenzene main product plus the HCl byproduct are auto species");

        SpeciesDescriptor autoDescriptor = registry.findByCanonicalKey(firstMain.canonicalKey()).orElseThrow();
        assertEquals(firstAutoId, autoDescriptor.id().value());
        Reactant autoReactant = Reactant.of(autoDescriptor);
        assertEquals(firstAutoId, autoReactant.speciesId().orElseThrow().value());

        MolecularGraphTransformation second = new MolecularGraphTransformation(registry.asCatalog());
        assertEquals(2, second.catalogIndex().size(),
                "the snapshot must make the auto species resolvable for the next run");
        TransformationRun secondRun = second.applyAndRegister(SandboxTemplates.aromaticChlorination(),
                List.of(autoReactant, Reactant.of(SandboxTestData.chlorine())), registry);

        assertTrue(secondRun.applied(), () -> secondRun.violations().toString());
        assertEquals(3, secondRun.mainProducts().size(), "ortho/meta/para dichlorobenzene");
        Set<String> productIds = new java.util.LinkedHashSet<>();
        for (Product product : secondRun.mainProducts())
        {
            assertEquals("C6H4Cl2", product.formula().hillFormula());
            assertTrue(product.registered());
            String productId = product.speciesId().orElseThrow().value();
            assertTrue(productId.startsWith("chem:auto:"));
            assertNotEquals(firstAutoId, productId, "the product of the second step is a new species");
            productIds.add(productId);
        }
        assertEquals(3, productIds.size(), "the three isomers keep distinct canonical identities");
        assertEquals(firstRun.byproducts().get(0).speciesId(), secondRun.byproducts().get(0).speciesId(),
                "the HCl byproduct resolves to the already-registered auto species");
        assertEquals(5, registry.size(), "chlorobenzene, HCl and the three dichlorobenzene isomers");

        assertEquals(5, new MolecularGraphTransformation(registry.catalogSnapshot()).catalogIndex().size(),
                "a later snapshot exposes every auto species to another transformation");
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static Product unregisteredChlorinationProduct(MolecularGraph substrate)
    {
        TransformationRun run = MolecularGraphTransformation.withoutCatalog().apply(
                SandboxTemplates.aromaticChlorination(),
                List.of(Reactant.of(substrate), Reactant.of(SandboxTestData.chlorine())));
        assertTrue(run.applied(), () -> run.violations().toString());
        assertEquals(1, run.mainProducts().size());
        return run.mainProducts().get(0);
    }

    private static Product productOf(MolecularGraph graph)
    {
        CanonicalStructure canonical = CanonicalStructure.of(graph);
        return new Product(Product.Role.MAIN, graph, canonical.formula(), canonical,
                Optional.empty(), Optional.empty());
    }

    private static String expectedAutoId(String canonicalKey)
    {
        try
        {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalKey.getBytes(StandardCharsets.UTF_8));
            StringBuilder id = new StringBuilder(AutoSpeciesRegistry.ID_PREFIX);
            for (int i = 0; i < 8; i++) id.append(String.format(Locale.ROOT, "%02x", hash[i]));
            return id.toString();
        }
        catch (NoSuchAlgorithmException exception)
        {
            throw new AssertionError("SHA-256 unavailable", exception);
        }
    }
}
