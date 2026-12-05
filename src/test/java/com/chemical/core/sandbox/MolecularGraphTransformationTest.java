package com.chemical.core.sandbox;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MolecularGraphTransformationTest
{
    private final MolecularGraphTransformation transformation =
            new MolecularGraphTransformation(SandboxTestData.catalogWithProducts());

    @Test
    void sameTemplateProducesDifferentProductsForBenzeneToluenePhenol()
    {
        TransformationRun benzene = chlorinate(SandboxTestData.benzene());
        TransformationRun toluene = chlorinate(SandboxTestData.toluene());
        TransformationRun phenol = chlorinate(SandboxTestData.phenol());

        assertTrue(benzene.applied(), () -> benzene.violations().toString());
        assertTrue(toluene.applied(), () -> toluene.violations().toString());
        assertTrue(phenol.applied(), () -> phenol.violations().toString());

        assertEquals(1, benzene.mainProducts().size());
        assertEquals(Set.of("chlorobenzene"), idsOf(benzene.mainProducts()));
        assertEquals("C6H5Cl", benzene.mainProducts().get(0).formula().hillFormula());

        assertEquals(3, toluene.mainProducts().size());
        assertEquals(Set.of("chlorotoluene_ortho", "chlorotoluene_meta", "chlorotoluene_para"),
                idsOf(toluene.mainProducts()));
        for (Product product : toluene.mainProducts())
            assertEquals("C7H7Cl", product.formula().hillFormula());

        assertEquals(3, phenol.mainProducts().size());
        assertEquals(Set.of("chlorophenol_ortho", "chlorophenol_meta", "chlorophenol_para"),
                idsOf(phenol.mainProducts()));
        for (Product product : phenol.mainProducts())
            assertEquals("C6H5ClO", product.formula().hillFormula());

        Set<String> benzeneKeys = keysOf(benzene.mainProducts());
        Set<String> tolueneKeys = keysOf(toluene.mainProducts());
        Set<String> phenolKeys = keysOf(phenol.mainProducts());
        assertTrue(Collections.disjoint(benzeneKeys, tolueneKeys));
        assertTrue(Collections.disjoint(benzeneKeys, phenolKeys));
        assertTrue(Collections.disjoint(tolueneKeys, phenolKeys));

        for (TransformationRun run : List.of(benzene, toluene, phenol))
        {
            assertEquals(1, run.byproducts().size());
            assertEquals(Set.of("hydrogen_chloride"), idsOf(run.byproducts()));
            assertEquals("ClH", run.byproducts().get(0).formula().hillFormula());
            assertTrue(run.unregisteredProducts().isEmpty(), () -> run.products().toString());
        }
    }

    @Test
    void symmetryEquivalentSitesDeduplicateDeterministically()
    {
        TransformationRun first = chlorinate(SandboxTestData.benzene());
        TransformationRun second = chlorinate(SandboxTestData.benzene());
        assertTrue(first.sites().size() >= 6, "each aromatic C-H and each Cl orientation yields a site");
        assertTrue(first.sites().stream().allMatch(SiteOutcome::accepted));
        assertEquals(1, first.mainProducts().size());
        assertEquals(keysOf(first.mainProducts()), keysOf(second.mainProducts()));
        assertEquals(first.sites().size(), second.sites().size());
    }

    @Test
    void explicitHydrogenBenzeneYieldsSameProduct()
    {
        TransformationRun implicit = chlorinate(SandboxTestData.benzene());
        TransformationRun explicit = chlorinate(SandboxTestData.benzeneExplicitHydrogens());
        assertEquals(keysOf(implicit.mainProducts()), keysOf(explicit.mainProducts()));
        assertEquals(idsOf(implicit.mainProducts()), idsOf(explicit.mainProducts()));
    }

    @Test
    void permutedSubstrateYieldsSameProduct()
    {
        TransformationRun normal = chlorinate(SandboxTestData.benzene());
        MolecularGraph permuted = SandboxTestData.permute(SandboxTestData.benzene(), new int[]{3, 0, 5, 1, 4, 2});
        TransformationRun shuffled = chlorinate(permuted);
        assertEquals(keysOf(normal.mainProducts()), keysOf(shuffled.mainProducts()));
        assertEquals(idsOf(normal.mainProducts()), idsOf(shuffled.mainProducts()));
    }

    @Test
    void unregisteredProductHasNoFabricatedProperties()
    {
        TransformationRun run = MolecularGraphTransformation.withoutCatalog().apply(
                SandboxTemplates.aromaticChlorination(),
                List.of(Reactant.of(SandboxTestData.benzene()), Reactant.of(SandboxTestData.chlorine())));
        assertTrue(run.applied(), () -> run.violations().toString());
        assertEquals(1, run.mainProducts().size());
        Product product = run.mainProducts().get(0);
        assertFalse(product.registered());
        assertTrue(product.speciesId().isEmpty());
        assertTrue(product.descriptor().isEmpty());
        assertTrue(product.properties().isEmpty());
        assertTrue(product.property("boiling_point").isEmpty());
        assertEquals(Product.RegistrationStatus.UNREGISTERED, product.registrationStatus());
        assertEquals("C6H5Cl", product.formula().hillFormula());
        assertFalse(product.canonicalKey().isBlank());
    }

    @Test
    void partialCatalogMapsMainProductAndLeavesByproductWithoutProperties()
    {
        MolecularGraphTransformation partial =
                new MolecularGraphTransformation(SandboxTestData.catalogWithoutHydrogenChloride());
        TransformationRun run = partial.apply(SandboxTemplates.aromaticChlorination(),
                List.of(Reactant.of(SandboxTestData.benzene()), Reactant.of(SandboxTestData.chlorine())));
        assertTrue(run.applied());
        Product main = run.mainProducts().get(0);
        assertTrue(main.registered());
        assertEquals("chlorobenzene", main.speciesId().orElseThrow().value());
        assertEquals(405.0, main.property("boiling_point").orElseThrow().value(), 1e-9);
        Product byproduct = run.byproducts().get(0);
        assertFalse(byproduct.registered());
        assertTrue(byproduct.properties().isEmpty());
    }

    @Test
    void unrelatedExtraReactantIsNotMergedIntoProducts()
    {
        TransformationRun run = transformation.apply(SandboxTemplates.aromaticChlorination(),
                List.of(Reactant.of(SandboxTestData.benzene()),
                        Reactant.of(SandboxTestData.chlorine()),
                        Reactant.of(SandboxTestData.water())));
        assertTrue(run.applied(), () -> run.violations().toString());
        assertEquals(1, run.mainProducts().size());
        assertEquals("C6H5Cl", run.mainProducts().get(0).formula().hillFormula());
        assertEquals(2, run.products().size(), "main product + HCl only; water stays unreacted outside the site");
        for (Product product : run.products())
            assertNotEquals("H2O", product.formula().hillFormula());
    }

    @Test
    void hydrogenationAddsAndRemovesBondsAndChangesOrder()
    {
        TransformationRun run = transformation.apply(SandboxTemplates.alkeneHydrogenation(),
                List.of(Reactant.of(SandboxTestData.ethene()), Reactant.of(SandboxTestData.hydrogen())));
        assertTrue(run.applied(), () -> run.violations().toString());
        assertEquals(1, run.mainProducts().size());
        assertEquals(Set.of("ethane"), idsOf(run.mainProducts()));
        assertTrue(run.byproducts().isEmpty());

        MolecularGraph graph = run.mainProducts().get(0).graph();
        assertEquals("C2H6", run.mainProducts().get(0).formula().hillFormula());
        assertEquals(2, graph.atomCount());
        assertEquals(1, graph.bondCount());
        assertEquals(1, graph.bonds().get(0).order());
        for (Atom atom : graph.atoms())
        {
            assertEquals("C", atom.element());
            assertEquals(3, atom.implicitHydrogens());
        }
        assertTrue(run.sites().stream().allMatch(SiteOutcome::accepted), () -> run.violations().toString());
    }

    @Test
    void dehydrationConsumesHydroxylAndFormsDoubleBondWithWaterByproduct()
    {
        TransformationRun run = transformation.apply(SandboxTemplates.alcoholDehydration(),
                List.of(Reactant.of(SandboxTestData.ethanol())));
        assertTrue(run.applied(), () -> run.violations().toString());
        assertEquals(1, run.mainProducts().size());
        assertEquals(Set.of("ethene"), idsOf(run.mainProducts()));
        assertEquals("C2H4", run.mainProducts().get(0).formula().hillFormula());
        MolecularGraph ethene = run.mainProducts().get(0).graph();
        assertEquals(2, ethene.atomCount());
        assertEquals(1, ethene.bondCount());
        assertEquals(2, ethene.bonds().get(0).order());
        for (Atom atom : ethene.atoms()) assertEquals(2, atom.implicitHydrogens());

        assertEquals(1, run.byproducts().size());
        assertEquals(Set.of("water"), idsOf(run.byproducts()));
        assertEquals("H2O", run.byproducts().get(0).formula().hillFormula());
        MolecularGraph water = run.byproducts().get(0).graph();
        assertEquals(1, water.atomCount());
        assertEquals("O", water.atom(0).element());
        assertEquals(2, water.atom(0).implicitHydrogens());
    }

    @Test
    void dehydrationDoesNotMatchMethanolWithoutBetaCarbon()
    {
        TransformationRun run = transformation.apply(SandboxTemplates.alcoholDehydration(),
                List.of(Reactant.of(SandboxTestData.methanol())));
        assertFalse(run.matched());
        assertFalse(run.applied());
        assertTrue(run.sites().isEmpty());
        assertTrue(run.products().isEmpty());
        assertTrue(run.violations().isEmpty());
    }

    @Test
    void noReactantsProducesEmptyRun()
    {
        TransformationRun run = transformation.apply(SandboxTemplates.aromaticChlorination(), List.of());
        assertFalse(run.matched());
        assertFalse(run.applied());
        assertTrue(run.products().isEmpty());
        assertTrue(run.violations().isEmpty());
    }

    @Test
    void valenceViolationRejectsEverySiteWithoutProducts()
    {
        ReactionTemplate badValence = ReactionTemplate.builder("bad_valence", "Bad valence")
                .substrate("ring", SandboxTemplates.aromaticRingCH(), 0)
                .map("c", "p_c")
                .map("c1", "p_c1")
                .map("c2", "p_c2")
                .changeImplicitHydrogens("p_c", 2)
                .build();
        TransformationRun run = transformation.apply(badValence, List.of(Reactant.of(SandboxTestData.benzene())));
        assertTrue(run.matched());
        assertFalse(run.applied());
        assertTrue(run.mainProducts().isEmpty());
        assertTrue(run.sites().stream().noneMatch(SiteOutcome::accepted));
        assertTrue(run.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.VALENCE),
                () -> run.violations().toString());
    }

    @Test
    void unbalancedTemplateIsRejectedByConservation()
    {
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
        TransformationRun run = transformation.apply(unbalanced,
                List.of(Reactant.of(SandboxTestData.benzene()), Reactant.of(SandboxTestData.chlorine())));
        assertFalse(run.applied());
        assertTrue(run.products().isEmpty());
        assertTrue(run.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.ELEMENT_IMBALANCE),
                () -> run.violations().toString());
    }

    @Test
    void impossibleBondEditIsRejectedWithoutProducts()
    {
        ReactionTemplate badEdit = ReactionTemplate.builder("bad_edit", "Bad bond edit")
                .substrate("ring", SandboxTemplates.aromaticRingCH(), 0)
                .map("c", "p_c")
                .map("c1", "p_c1")
                .map("c2", "p_c2")
                .newAtom("p_cl", "Cl")
                .removeBond("p_c", "p_cl")
                .build();
        TransformationRun run = transformation.apply(badEdit, List.of(Reactant.of(SandboxTestData.benzene())));
        assertFalse(run.applied());
        assertTrue(run.products().isEmpty());
        assertTrue(run.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.BOND_EDIT),
                () -> run.violations().toString());
    }

    @Test
    void siteMappingReportsOriginalSubstrateIndices()
    {
        TransformationRun run = transformation.apply(SandboxTemplates.aromaticChlorination(),
                List.of(Reactant.of(SandboxTestData.benzeneExplicitHydrogens()),
                        Reactant.of(SandboxTestData.chlorine())));
        assertTrue(run.applied());
        ReactionSite site = run.sites().get(0).site();
        SubstrateMatch ring = site.require("ring");
        assertEquals(3, ring.atoms().size());
        for (String label : List.of("c", "c1", "c2"))
        {
            assertTrue(ring.originalAtom(label) < 6,
                    "carbon atoms are indices 0..5 in the explicit-H authoring");
            assertEquals(ring.atom(label), ring.originalAtom(label),
                    "hydrogen folding preserves the relative order of heavy atoms");
        }
        assertEquals("ring", site.matches().get(0).slotKey());
        assertEquals(0, site.matches().get(0).reactantIndex());
    }

    @Test
    void applyAtRejectsOutsideConditionWindow()
    {
        List<Reactant> reactants = List.of(Reactant.of(SandboxTestData.benzene()),
                Reactant.of(SandboxTestData.chlorine()));
        TransformationRun outside = transformation.applyAt(
                SandboxTemplates.aromaticChlorination(), reactants, 500.0, 101_325.0);
        assertFalse(outside.matched());
        assertFalse(outside.applied());
        assertTrue(outside.products().isEmpty());
        assertTrue(outside.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.CONDITION),
                () -> outside.violations().toString());

        TransformationRun inside = transformation.applyAt(
                SandboxTemplates.aromaticChlorination(), reactants, 350.0, 101_325.0);
        assertTrue(inside.applied(), () -> inside.violations().toString());
        assertEquals(1, inside.mainProducts().size());
        assertEquals(Set.of("chlorobenzene"), idsOf(inside.mainProducts()));
    }

    @Test
    void newAtomsCanReplaceConsumedAtomsWhenByproductsBalance()
    {
        FunctionalGroupPattern chlorine = SandboxTemplates.chlorineMolecule();
        ReactionTemplate newAtomTemplate = ReactionTemplate.builder("new_atom_chlorination", "New-atom chlorination")
                .substrate("ring", SandboxTemplates.aromaticRingCH(), 0)
                .substrate("halogen", chlorine, 1)
                .map("c", "p_c")
                .map("c1", "p_c1")
                .map("c2", "p_c2")
                .newAtom("p_cl", "Cl")
                .addBond("p_c", "p_cl", 1)
                .changeImplicitHydrogens("p_c", -1)
                .byproduct("hydrogen_chloride", SandboxTemplates.hydrogenChloride())
                .build();
        TransformationRun run = transformation.apply(newAtomTemplate,
                List.of(Reactant.of(SandboxTestData.benzene()), Reactant.of(SandboxTestData.chlorine())));
        assertTrue(run.applied(), () -> run.violations().toString());
        assertEquals(1, run.mainProducts().size());
        assertEquals(Set.of("chlorobenzene"), idsOf(run.mainProducts()));
        assertEquals(1, run.byproducts().size());
    }

    @Test
    void formalChargeEditsAllowBalancedProtonTransfer()
    {
        FunctionalGroupPattern ammoniaPattern = FunctionalGroupPattern.builder("ammonia", "Ammonia")
                .atom(PatternAtom.builder("n").element("N").charge(0).implicitHydrogens(3).degree(0).build())
                .build();
        FunctionalGroupPattern protonPattern = FunctionalGroupPattern.builder("proton", "Proton")
                .atom(PatternAtom.builder("h").element("H").charge(1).implicitHydrogens(0).degree(0).build())
                .build();
        ReactionTemplate protonation = ReactionTemplate.builder("ammonia_protonation", "Ammonia protonation")
                .substrate("base", ammoniaPattern, 0)
                .substrate("proton", protonPattern, 1)
                .map("n", "p_n")
                .map("h", "p_h")
                .addBond("p_n", "p_h", 1)
                .changeFormalCharge("p_n", 1)
                .changeFormalCharge("p_h", -1)
                .build();
        java.util.Map<String, com.chemical.core.species.SpeciesApi.SpeciesDescriptor> entries =
                new java.util.LinkedHashMap<>();
        entries.put("ammonium", SandboxTestData.descriptor("ammonium", "H4N",
                SandboxTestData.ammonium(), com.chemical.core.species.SpeciesApi.Phase.AQUEOUS));
        MolecularGraphTransformation local = new MolecularGraphTransformation(
                new SandboxTestData.MapCatalog(entries));
        TransformationRun run = local.apply(protonation,
                List.of(Reactant.of(SandboxTestData.ammonia()), Reactant.of(SandboxTestData.proton())));
        assertTrue(run.applied(), () -> run.violations().toString());
        assertEquals(1, run.mainProducts().size());
        Product product = run.mainProducts().get(0);
        assertEquals(Set.of("ammonium"), idsOf(run.mainProducts()));
        assertEquals("H4N+", product.formula().formulaWithCharge());
        assertEquals(1, product.formula().charge());
        assertEquals(1, product.graph().atomCount());
        assertEquals("N", product.graph().atom(0).element());
        assertEquals(4, product.graph().atom(0).implicitHydrogens());
        assertEquals(1, product.graph().atom(0).formalCharge());
        assertTrue(product.registered());
    }

    @Test
    void reactantSpeciesIdsStayAvailableForReporting()
    {
        TransformationRun run = transformation.apply(SandboxTemplates.aromaticChlorination(),
                List.of(Reactant.of(new SpeciesId("benzene"), SandboxTestData.benzene()),
                        Reactant.of(new SpeciesId("chlorine"), SandboxTestData.chlorine())));
        assertEquals("benzene", run.reactants().get(0).speciesId().orElseThrow().value());
        assertEquals("chlorine", run.reactants().get(1).speciesId().orElseThrow().value());
    }

    @Test
    void productsAreHydrogenNormalized()
    {
        TransformationRun hydrogenation = transformation.apply(SandboxTemplates.alkeneHydrogenation(),
                List.of(Reactant.of(SandboxTestData.ethene()), Reactant.of(SandboxTestData.hydrogen())));
        for (Atom atom : hydrogenation.mainProducts().get(0).graph().atoms())
            assertNotEquals("H", atom.element());
        TransformationRun dehydration = transformation.apply(SandboxTemplates.alcoholDehydration(),
                List.of(Reactant.of(SandboxTestData.ethanol())));
        MolecularGraph water = dehydration.byproducts().get(0).graph();
        assertEquals(1, water.atomCount());
        assertEquals(2, water.atom(0).implicitHydrogens());
    }

    private TransformationRun chlorinate(MolecularGraph substrate)
    {
        return transformation.apply(SandboxTemplates.aromaticChlorination(),
                List.of(Reactant.of(substrate), Reactant.of(SandboxTestData.chlorine())));
    }

    private static Set<String> idsOf(List<Product> products)
    {
        Set<String> ids = new HashSet<>();
        for (Product product : products)
            ids.add(product.speciesId().map(SpeciesId::value).orElse("<unregistered>"));
        return ids;
    }

    private static Set<String> keysOf(List<Product> products)
    {
        Set<String> keys = new HashSet<>();
        for (Product product : products) keys.add(product.canonicalKey());
        return keys;
    }
}
