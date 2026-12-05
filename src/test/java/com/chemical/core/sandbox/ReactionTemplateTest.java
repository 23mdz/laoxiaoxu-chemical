package com.chemical.core.sandbox;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReactionTemplateTest
{
    @Test
    void aromaticChlorinationExampleHasAllExpectedParts()
    {
        ReactionTemplate template = SandboxTemplates.aromaticChlorination();
        assertEquals("aromatic_chlorination", template.id());
        assertEquals(2, template.substrates().size());
        assertEquals(0, template.substrates().get(0).reactantIndex());
        assertEquals(1, template.substrates().get(1).reactantIndex());
        assertEquals(4, template.atomMappings().size());
        assertEquals("p_cl", template.substrateToProduct().get("cl1"));
        assertEquals(1, template.bondEdits().size());
        assertTrue(template.bondEdits().get(0) instanceof BondEdit.Add);
        assertEquals(1, template.atomEdits().size());
        assertTrue(template.atomEdits().get(0) instanceof AtomEdit.ChangeImplicitHydrogens);
        assertEquals(-1, ((AtomEdit.ChangeImplicitHydrogens) template.atomEdits().get(0)).delta());
        assertEquals(1, template.byproducts().size());
        assertEquals("hydrogen_chloride", template.byproducts().get(0).id());
        assertTrue(template.conditions().catalyst().contains("FeCl3"));
        assertTrue(template.conditions().permits(350.0, 101_325.0));
        assertFalse(template.conditions().permits(500.0, 101_325.0));
    }

    @Test
    void hydrogenationAndDehydrationExposeBondRemovalAdditionAndOrderChange()
    {
        ReactionTemplate hydrogenation = SandboxTemplates.alkeneHydrogenation();
        assertTrue(hydrogenation.bondEdits().stream().anyMatch(edit -> edit instanceof BondEdit.Remove));
        assertTrue(hydrogenation.bondEdits().stream().anyMatch(edit -> edit instanceof BondEdit.Add));
        assertTrue(hydrogenation.bondEdits().stream().anyMatch(edit -> edit instanceof BondEdit.SetOrder));
        assertTrue(hydrogenation.byproducts().isEmpty());
        assertEquals("Ni", hydrogenation.conditions().catalyst());

        ReactionTemplate dehydration = SandboxTemplates.alcoholDehydration();
        assertTrue(dehydration.bondEdits().stream()
                .anyMatch(edit -> edit instanceof BondEdit.SetOrder setOrder && setOrder.order() == 2));
        assertTrue(dehydration.atomEdits().stream()
                .anyMatch(edit -> edit instanceof AtomEdit.ChangeImplicitHydrogens change && change.delta() == -1));
        assertEquals("water", dehydration.byproducts().get(0).id());
        assertEquals("H2SO4", dehydration.conditions().catalyst());
    }

    @Test
    void conditionsPermitOnlyInsideWindowAndNameCatalyst()
    {
        ReactionConditions conditions = ReactionConditions.temperature(300.0, 400.0)
                .withCatalyst("FeCl3")
                .withPressure(100_000.0, 200_000.0)
                .withNote("dry");
        assertTrue(conditions.permits(350.0, 150_000.0));
        assertFalse(conditions.permits(299.0, 150_000.0));
        assertFalse(conditions.permits(401.0, 150_000.0));
        assertFalse(conditions.permits(350.0, 99_000.0));
        assertFalse(conditions.permits(Double.NaN, 150_000.0));
        assertFalse(conditions.permits(350.0, Double.NaN));
        assertTrue(conditions.describe().contains("FeCl3"));
        assertTrue(conditions.describe().contains("dry"));
        assertTrue(ReactionConditions.unbounded().permits(123.0, Double.NaN));
        assertThrows(SandboxException.class, () -> ReactionConditions.temperature(400.0, 300.0));
        assertThrows(SandboxException.class, () -> ReactionConditions.temperature(300.0, 400.0)
                .withPressure(200_000.0, 100_000.0));
    }

    @Test
    void builderRejectsMissingSubstratesAndBadIdentity()
    {
        assertThrows(SandboxException.class,
                () -> ReactionTemplate.builder("", "Blank id").build());
        assertThrows(SandboxException.class,
                () -> ReactionTemplate.builder("t", " ").build());
        assertThrows(SandboxException.class,
                () -> ReactionTemplate.builder("t", "T").build());
    }

    @Test
    void builderRejectsUnknownAtomLabels()
    {
        FunctionalGroupPattern pattern = SandboxTemplates.aromaticRingCH();
        assertThrows(SandboxException.class, () -> ReactionTemplate.builder("t", "T")
                .substrate("ring", pattern)
                .map("missing", "p_c")
                .build());
        assertThrows(SandboxException.class, () -> ReactionTemplate.builder("t", "T")
                .substrate("ring", pattern)
                .addBond("p_c", "p_missing", 1)
                .build());
        assertThrows(SandboxException.class, () -> ReactionTemplate.builder("t", "T")
                .substrate("ring", pattern)
                .changeImplicitHydrogens("p_missing", 1)
                .build());
    }

    @Test
    void builderRejectsDuplicateMappingsAndProductLabels()
    {
        FunctionalGroupPattern pattern = SandboxTemplates.aromaticRingCH();
        assertThrows(SandboxException.class, () -> ReactionTemplate.builder("t", "T")
                .substrate("ring", pattern)
                .map("c", "p_x")
                .map("c1", "p_x")
                .build());
        assertThrows(SandboxException.class, () -> ReactionTemplate.builder("t", "T")
                .substrate("ring", pattern)
                .map("c", "p_x")
                .newAtom("p_x", "Cl")
                .build());
        assertThrows(SandboxException.class, () -> ReactionTemplate.builder("t", "T")
                .substrate("ring", pattern)
                .map("c", "p_c")
                .map("c", "p_other")
                .build());
    }

    @Test
    void builderRejectsDuplicateSlotsAndPatternLabels()
    {
        assertThrows(SandboxException.class, () -> ReactionTemplate.builder("t", "T")
                .substrate("ring", SandboxTemplates.aromaticRingCH())
                .substrate("ring", SandboxTemplates.chlorineMolecule())
                .build());
        FunctionalGroupPattern first = FunctionalGroupPattern.builder("a", "A")
                .atom(PatternAtom.builder("shared").element("C").build())
                .build();
        FunctionalGroupPattern second = FunctionalGroupPattern.builder("b", "B")
                .atom(PatternAtom.builder("shared").element("O").build())
                .build();
        assertThrows(SandboxException.class, () -> ReactionTemplate.builder("t", "T")
                .substrate("first", first)
                .substrate("second", second)
                .build());
    }

    @Test
    void builderRejectsDuplicateByproductsAndInvalidPatterns()
    {
        FunctionalGroupPattern pattern = SandboxTemplates.aromaticRingCH();
        MolecularGraph hcl = SandboxTemplates.hydrogenChloride();
        assertThrows(SandboxException.class, () -> ReactionTemplate.builder("t", "T")
                .substrate("ring", pattern)
                .byproduct("same", hcl)
                .byproduct("same", hcl)
                .build());
        assertThrows(SandboxException.class, () -> FunctionalGroupPattern.builder("bad", "Bad")
                .atom(PatternAtom.builder("c").element("C").build())
                .atom(PatternAtom.builder("c").element("C").build())
                .build());
        assertThrows(SandboxException.class, () -> FunctionalGroupPattern.builder("bad", "Bad")
                .atom(PatternAtom.builder("c").element("C").build())
                .bond("c", "missing", 1)
                .build());
    }

    @Test
    void patternJsonAndCodeDefinitionsAreEquivalentForMatching()
    {
        FunctionalGroupMatcher matcher = new FunctionalGroupMatcher();
        FunctionalGroupPattern code = SandboxTemplates.aromaticRingCH();
        FunctionalGroupPattern json = PatternJson.parse("""
                {"id": "aromatic_code_equivalent", "name": "Aromatic",
                 "atoms": [
                   {"label": "c", "element": "C", "charge": 0, "implicit_h": {"min": 1, "max": 3}, "degree": 2},
                   {"label": "c1", "element": "C"}, {"label": "c2", "element": "C"}],
                 "bonds": [
                   {"first": "c", "second": "c1", "orders": [1, 2]},
                   {"first": "c", "second": "c2", "orders": [1, 2]}]}
                """);
        assertEquals(matcher.match(SandboxTestData.toluene(), code).size(),
                matcher.match(SandboxTestData.toluene(), json).size());
        List<PatternMatch> matches = matcher.match(SandboxTestData.toluene(), json);
        assertFalse(matches.isEmpty());
        assertTrue(matches.stream().allMatch(match -> match.atoms().keySet().equals(java.util.Set.of("c", "c1", "c2"))));
    }
}
