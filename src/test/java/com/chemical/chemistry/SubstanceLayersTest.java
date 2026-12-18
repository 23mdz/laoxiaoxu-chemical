package com.chemical.chemistry;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V14-03 value-object invariants. These checks are independent of the bundled
 * data: each layer validates its own records and can be constructed in a
 * headless JVM without the registry.
 */
class SubstanceLayersTest
{
    private static final SubstanceLayers.Evidence LITERATURE =
            new SubstanceLayers.Evidence(SubstanceLayers.EstimationStatus.LITERATURE, "test");

    @Test
    void evidenceRequiresASourceUnlessTheStatusIsUnknown()
    {
        assertEquals("test", LITERATURE.source());
        assertEquals(SubstanceLayers.EstimationStatus.UNKNOWN,
                SubstanceLayers.Evidence.unknown("default").status());
        assertThrows(IllegalArgumentException.class,
                () -> new SubstanceLayers.Evidence(SubstanceLayers.EstimationStatus.LITERATURE, " "));
        assertThrows(IllegalArgumentException.class,
                () -> new SubstanceLayers.Evidence(SubstanceLayers.EstimationStatus.ESTIMATED, ""));
        assertThrows(IllegalArgumentException.class,
                () -> new SubstanceLayers.Evidence(null, "test"));
    }

    @Test
    void structureLayersValidateMolecularGraphsAndCrystals()
    {
        SubstanceLayers.Structure molecular = new SubstanceLayers.Structure(
                SubstanceLayers.StructureKind.MOLECULAR,
                List.of("O", "O"),
                List.of(new SubstanceLayers.Bond(0, 1, 2)),
                "", "O2", LITERATURE);
        assertEquals(2, molecular.atomCount());
        assertEquals(1, molecular.bondCount());
        assertTrue(molecular.isKnown());

        assertThrows(IllegalArgumentException.class, () -> new SubstanceLayers.Bond(0, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new SubstanceLayers.Bond(0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new SubstanceLayers.Structure(
                SubstanceLayers.StructureKind.MOLECULAR,
                List.of("O"),
                List.of(new SubstanceLayers.Bond(0, 1, 2)),
                "", "", LITERATURE));
        assertThrows(IllegalArgumentException.class, () -> new SubstanceLayers.Structure(
                SubstanceLayers.StructureKind.CRYSTAL,
                List.of("C"), List.of(), "", "", LITERATURE));
        assertThrows(IllegalArgumentException.class, () -> new SubstanceLayers.Structure(
                SubstanceLayers.StructureKind.MOLECULAR,
                List.of("carbon"), List.of(), "", "", LITERATURE));
    }

    @Test
    void unknownStructureIsAnExplicitLayerValue()
    {
        SubstanceLayers.Structure unknown = SubstanceLayers.Structure.unknown("generated");
        assertEquals(SubstanceLayers.StructureKind.UNKNOWN, unknown.kind());
        assertEquals(SubstanceLayers.EstimationStatus.UNKNOWN, unknown.evidence().status());
        assertFalse(unknown.isKnown());
        assertTrue(unknown.atoms().isEmpty());
        assertTrue(unknown.bonds().isEmpty());
    }

    @Test
    void physicalPropertiesNormalizeNamesAndRejectDuplicates()
    {
        SubstanceLayers.PhysicalProperties properties = new SubstanceLayers.PhysicalProperties(List.of(
                new SubstanceLayers.Property("Density", 2.267, "g/cm3", LITERATURE),
                new SubstanceLayers.Property("Melting_Point", 3652.0, "C", LITERATURE)));
        assertEquals(2, properties.all().size());
        assertEquals(2.267, properties.density().orElseThrow().value(), 1e-9);
        assertEquals(3652.0, properties.value("melting_point").orElseThrow(), 1e-9);
        assertEquals("melting_point", properties.find("MELTING_POINT").orElseThrow().name());
        assertTrue(properties.boilingPoint().isEmpty());
        assertTrue(SubstanceLayers.PhysicalProperties.none().isEmpty());

        assertThrows(IllegalArgumentException.class, () -> new SubstanceLayers.PhysicalProperties(List.of(
                new SubstanceLayers.Property("density", 2.0, "g/cm3", LITERATURE),
                new SubstanceLayers.Property("density", 3.0, "g/cm3", LITERATURE))));
        assertThrows(IllegalArgumentException.class,
                () -> new SubstanceLayers.Property("density", Double.NaN, "g/cm3", LITERATURE));
        assertThrows(IllegalArgumentException.class,
                () -> new SubstanceLayers.Property("density", 2.0, " ", LITERATURE));
    }

    @Test
    void elementalSubstanceKeepsOriginAndAllLayers()
    {
        SubstanceLayers.ElementalSubstance generated = new SubstanceLayers.ElementalSubstance(
                "element_fe", "Fe", "Fe", "Iron", "铁", "",
                SubstanceLayers.Structure.unknown("generated"),
                SubstanceLayers.PhysicalProperties.none(),
                SubstanceLayers.Evidence.unknown("generated"),
                SubstanceLayers.Origin.GENERATED);
        assertTrue(generated.generated());
        assertFalse(generated.dataBacked());
        assertEquals("Fe", generated.elementSymbol());
        assertFalse(generated.structure().isKnown());

        SubstanceLayers.ElementalSubstance explicit = new SubstanceLayers.ElementalSubstance(
                "oxygen_dioxygen", "O", "O2", "Dioxygen", "氧气", "dioxygen",
                new SubstanceLayers.Structure(SubstanceLayers.StructureKind.MOLECULAR,
                        List.of("O", "O"), List.of(new SubstanceLayers.Bond(0, 1, 2)),
                        "", "", LITERATURE),
                SubstanceLayers.PhysicalProperties.none(), LITERATURE,
                SubstanceLayers.Origin.DATA);
        assertTrue(explicit.dataBacked());
        assertFalse(explicit.generated());
        assertEquals("dioxygen", explicit.allotrope());

        assertThrows(IllegalArgumentException.class, () -> new SubstanceLayers.ElementalSubstance(
                "Bad-ID", "O", "O2", "Dioxygen", "氧气", "",
                SubstanceLayers.Structure.unknown("x"), SubstanceLayers.PhysicalProperties.none(),
                LITERATURE, SubstanceLayers.Origin.DATA));
    }
}
