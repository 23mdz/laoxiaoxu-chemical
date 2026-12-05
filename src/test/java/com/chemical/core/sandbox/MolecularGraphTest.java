package com.chemical.core.sandbox;

import com.chemical.core.species.SpeciesApi;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MolecularGraphTest
{
    @Test
    void formulaAndMolarMassOfBenzene()
    {
        MolecularGraph benzene = SandboxTestData.benzene();
        assertEquals("C6H6", benzene.formula().hillFormula());
        assertEquals(6, benzene.formula().count("C"));
        assertEquals(6, benzene.formula().count("H"));
        assertEquals(78.114, benzene.molarMass(), 0.01);
        assertEquals(78.11, benzene.formula().molarMass(), 0.02);
        assertEquals(0, benzene.formula().charge());
    }

    @Test
    void hillFormulaOrderingAndChargeSuffix()
    {
        assertEquals("C2H4", SandboxTestData.ethene().formula().hillFormula());
        assertEquals("H2O", SandboxTestData.water().formula().hillFormula());
        assertEquals("ClH", SandboxTestData.hydrogenChloride().formula().hillFormula());
        assertEquals("H4N+", SandboxTestData.ammonium().formula().formulaWithCharge());
        assertEquals("HO-", SandboxTestData.hydroxide().formula().formulaWithCharge());
        assertEquals("Na+", SandboxTestData.sodiumIon().formula().formulaWithCharge());
    }

    @Test
    void atomAndGraphValidationRejectsMalformedData()
    {
        assertThrows(SandboxException.class, () -> Atom.of(" "));
        assertThrows(SandboxException.class, () -> Atom.of("C", 0, -1));
        assertThrows(SandboxException.class, () -> Atom.of("C", 0, 0, -2));
        assertThrows(SandboxException.class, () -> new Bond(0, 0, 1));
        assertThrows(SandboxException.class, () -> new Bond(0, 1, 4));
        assertThrows(SandboxException.class, () -> new Bond(-1, 1, 1));
        assertThrows(SandboxException.class,
                () -> new MolecularGraph(List.of(Atom.of("C")), List.of(new Bond(0, 1, 1))));
        assertThrows(SandboxException.class,
                () -> new MolecularGraph(List.of(Atom.of("C"), Atom.of("C")),
                        List.of(new Bond(0, 1, 1), new Bond(1, 0, 2))));
    }

    @Test
    void explicitTerminalHydrogensFoldIntoImplicitCounts()
    {
        MolecularGraph implicit = SandboxTestData.benzene();
        MolecularGraph explicit = SandboxTestData.benzeneExplicitHydrogens();
        assertEquals(12, explicit.atomCount());
        MolecularGraph folded = explicit.normalize().graph();
        assertEquals(6, folded.atomCount());
        for (int i = 0; i < 6; i++) assertEquals(1, folded.atom(i).implicitHydrogens());
        assertEquals(folded, folded.normalize().graph());
        assertEquals(explicit.formula(), implicit.formula());
    }

    @Test
    void normalizerKeepsHydrogenMoleculeAndIsotopesExplicit()
    {
        MolecularGraph hydrogen = SandboxTestData.hydrogen();
        HydrogenNormalizer.Normalization normalization = hydrogen.normalize();
        assertEquals(2, normalization.graph().atomCount());
        assertEquals(0, normalization.originalIndex(0));
        assertEquals(1, normalization.originalIndex(1));

        MolecularGraph deuterated = MolecularGraph.builder()
                .atom("O")
                .atom("H")
                .atom(Atom.of("H", 0, 0, 2))
                .bond(0, 1, 1)
                .bond(0, 2, 1)
                .build();
        MolecularGraph folded = deuterated.normalize().graph();
        assertEquals(2, folded.atomCount());
        assertEquals(1, folded.atom(0).implicitHydrogens());
        assertEquals(2, folded.atom(1).massNumber());
    }

    @Test
    void canonicalKeyIsIndependentOfAtomOrderAndHydrogenAuthoring()
    {
        MolecularGraph implicit = SandboxTestData.benzene();
        MolecularGraph explicit = SandboxTestData.benzeneExplicitHydrogens();
        MolecularGraph permuted = SandboxTestData.permute(implicit, new int[]{3, 0, 5, 1, 4, 2});
        assertEquals(implicit.canonical().key(), explicit.canonical().key());
        assertEquals(implicit.canonical().key(), permuted.canonical().key());
        assertEquals(implicit.canonical().formula(), explicit.canonical().formula());
        assertEquals(6, implicit.canonical().atomCount());
    }

    @Test
    void canonicalKeyDistinguishesIsomersAndBondOrders()
    {
        String benzeneKey = SandboxTestData.benzene().canonical().key();
        String cyclohexaneKey = SandboxTestData.cyclohexane().canonical().key();
        assertNotEquals(benzeneKey, cyclohexaneKey);
        assertNotEquals(SandboxTestData.chlorotoluene(1).canonical().key(),
                SandboxTestData.chlorotoluene(2).canonical().key());
        assertNotEquals(SandboxTestData.chlorotoluene(2).canonical().key(),
                SandboxTestData.chlorotoluene(3).canonical().key());
        assertNotEquals(SandboxTestData.chlorotoluene(1).canonical().key(),
                SandboxTestData.chlorotoluene(3).canonical().key());
    }

    @Test
    void canonicalKeyIncludesChargeAndIsotope()
    {
        MolecularGraph normal = SandboxTestData.ammonium();
        MolecularGraph uncharged = MolecularGraph.builder().atom("N", 0, 4).build();
        assertNotEquals(normal.canonical().key(), uncharged.canonical().key());

        MolecularGraph water = MolecularGraph.builder().atom("O").atom("H").atom("H")
                .bond(0, 1, 1).bond(0, 2, 1).build();
        MolecularGraph heavyWater = MolecularGraph.builder().atom("O").atom("H").atom(Atom.of("H", 0, 0, 2))
                .bond(0, 1, 1).bond(0, 2, 1).build();
        assertNotEquals(water.canonical().key(), heavyWater.canonical().key());
        assertTrue(heavyWater.molarMass() > water.molarMass());
    }

    @Test
    void componentsSplitDisconnectedGraphsDeterministically()
    {
        MolecularGraph combined = MolecularGraph.builder()
                .atom("C", 0, 4)
                .atom("O")
                .atom("H")
                .atom("H")
                .bond(1, 2, 1)
                .bond(1, 3, 1)
                .build();
        List<MolecularGraph> components = combined.components();
        assertEquals(2, components.size());
        assertEquals("CH4", components.get(0).formula().hillFormula());
        assertEquals("H2O", components.get(1).formula().hillFormula());
    }

    @Test
    void kekuleResonanceFormsShareCanonicalKey()
    {
        MolecularGraph alternating = SandboxTestData.benzene();
        MolecularGraph shifted = new MolecularGraph(
                List.of(Atom.of("C", 0, 1), Atom.of("C", 0, 1), Atom.of("C", 0, 1),
                        Atom.of("C", 0, 1), Atom.of("C", 0, 1), Atom.of("C", 0, 1)),
                List.of(new Bond(0, 1, 1),
                        new Bond(1, 2, 2),
                        new Bond(2, 3, 1),
                        new Bond(3, 4, 2),
                        new Bond(4, 5, 1),
                        new Bond(5, 0, 2)));
        assertEquals(alternating.canonical().key(), shifted.canonical().key());
        assertNotEquals(alternating.canonical().key(), SandboxTestData.cyclohexane().canonical().key());
    }

    @Test
    void valenceAcceptsCommonMoleculesAndIons()
    {
        assertValid(SandboxTestData.benzene());
        assertValid(SandboxTestData.benzeneExplicitHydrogens());
        assertValid(SandboxTestData.toluene());
        assertValid(SandboxTestData.phenol());
        assertValid(SandboxTestData.ethanol());
        assertValid(SandboxTestData.ethene());
        assertValid(SandboxTestData.ethane());
        assertValid(SandboxTestData.acetone());
        assertValid(SandboxTestData.water());
        assertValid(SandboxTestData.chlorine());
        assertValid(SandboxTestData.hydrogen());
        assertValid(SandboxTestData.ammonium());
        assertValid(SandboxTestData.hydroxide());
        assertValid(SandboxTestData.sodiumIon());
        assertValid(SandboxTestData.chlorophenol(2));
    }

    @Test
    void valenceRejectsOverValentCarbon()
    {
        MolecularGraph overValent = MolecularGraph.builder()
                .atom("C", 0, 3)
                .atom("Cl")
                .atom("Cl")
                .bond(0, 1, 1)
                .bond(0, 2, 1)
                .build();
        ValenceChecker.Report report = ValenceChecker.check(overValent);
        assertFalse(report.valid());
        assertTrue(report.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.VALENCE),
                () -> report.violations().toString());
    }

    @Test
    void valenceRejectsNeutralTetravalentNitrogen()
    {
        MolecularGraph bad = MolecularGraph.builder().atom("N", 0, 4).build();
        ValenceChecker.Report report = ValenceChecker.check(bad);
        assertFalse(report.valid());
        assertTrue(report.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.VALENCE));
    }

    @Test
    void valenceReportsUnknownElements()
    {
        MolecularGraph unknown = MolecularGraph.builder().atom("Xx").build();
        ValenceChecker.Report report = ValenceChecker.check(unknown);
        assertFalse(report.valid());
        assertEquals(Violation.Kind.UNKNOWN_ELEMENT, report.violations().get(0).kind());
    }

    @Test
    void conservationPassesChlorinationBookkeeping()
    {
        ConservationChecker.Report report = ConservationChecker.check(
                List.of(SandboxTestData.benzene(), SandboxTestData.chlorine()),
                List.of(SandboxTestData.chlorobenzene(), SandboxTestData.hydrogenChloride()));
        assertTrue(report.balanced(), () -> report.violations().toString());
    }

    @Test
    void conservationRejectsMissingByproduct()
    {
        ConservationChecker.Report report = ConservationChecker.check(
                List.of(SandboxTestData.benzene(), SandboxTestData.chlorine()),
                List.of(SandboxTestData.chlorobenzene()));
        assertFalse(report.balanced());
        assertTrue(report.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.ELEMENT_IMBALANCE));
        assertTrue(report.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.MASS_IMBALANCE));
    }

    @Test
    void conservationRejectsChargeImbalance()
    {
        MolecularGraph neutralSodium = MolecularGraph.builder().atom("Na").build();
        ConservationChecker.Report report = ConservationChecker.check(
                List.of(SandboxTestData.sodiumIon()),
                List.of(neutralSodium));
        assertFalse(report.balanced());
        assertTrue(report.violations().stream().anyMatch(v -> v.kind() == Violation.Kind.CHARGE_IMBALANCE),
                () -> report.violations().toString());
    }

    @Test
    void speciesAdapterExpandsImplicitHydrogensAndRoundTrips()
    {
        SpeciesApi.MolecularGraph speciesWater = SpeciesGraphAdapter.toSpecies(SandboxTestData.water());
        assertEquals(3, speciesWater.atoms().size());
        assertEquals(2, speciesWater.bonds().size());
        MolecularGraph roundTripped = SpeciesGraphAdapter.fromSpecies(speciesWater);
        assertEquals(SandboxTestData.water().canonical().key(), roundTripped.canonical().key());
        assertEquals(SandboxTestData.water().formula(), roundTripped.formula());
    }

    private static void assertValid(MolecularGraph graph)
    {
        ValenceChecker.Report report = ValenceChecker.check(graph);
        assertTrue(report.valid(), () -> graph + " -> " + report.violations());
    }
}
