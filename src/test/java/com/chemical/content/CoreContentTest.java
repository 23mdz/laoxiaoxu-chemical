package com.chemical.content;

import com.chemical.chemistry.ElementRegistry;
import com.chemical.chemistry.SubstanceLayersRegistry;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-1 core set: water, the 60 element symbols and the 62 element-derived
 * runtime substances are protected from manifest/control-plane deletion.
 */
class CoreContentTest
{
    @Test
    void coreSetContainsWaterElementsAndElementSubstances()
    {
        assertTrue(ElementRegistry.loadBuiltin().ok());
        assertTrue(SubstanceLayersRegistry.loadBuiltin().ok());
        assertTrue(CoreContent.isCore("water"));
        assertTrue(CoreContent.isCore(" water "));
        assertTrue(CoreContent.isCore("H"), "element symbols are core");
        assertTrue(CoreContent.isCore("Fe"));
        assertTrue(CoreContent.isCore("element_h"), "generated element substances are core");
        assertTrue(CoreContent.isCore("element_fe"));
        assertTrue(CoreContent.isCore("carbon_graphite"), "explicit element profiles are core");
        assertTrue(CoreContent.isCore("oxygen_ozone"));
        assertFalse(CoreContent.isCore("ethanol"));
        assertFalse(CoreContent.isCore("H2"));
        assertFalse(CoreContent.isCore(""));
        assertFalse(CoreContent.isCore(null));

        assertEquals(60, ElementRegistry.symbols().size());
        assertEquals(62, SubstanceLayersRegistry.substances().size());
        assertEquals(1 + 60 + 62, CoreContent.CORE_IDS.size(),
                "water plus 60 element symbols plus 62 element substances");
        assertTrue(CoreContent.CORE_IDS.containsAll(ElementRegistry.symbols()));
        assertTrue(CoreContent.CORE_IDS.containsAll(SubstanceLayersRegistry.substances().keySet()));
        assertTrue(CoreContent.CORE_IDS.contains("water"));
    }

    @Test
    void filterSeparatesProtectedIdsAndKeepsOrderWithoutDuplicates()
    {
        CoreContent.Filtered filtered = CoreContent.filter(
                List.of("water", "reaction_a", "H", "element_fe", "carbon_graphite",
                        "water", "reaction_b"));
        assertEquals(List.of("reaction_a", "reaction_b"), filtered.ids());
        assertEquals(List.of("water", "H", "element_fe", "carbon_graphite"),
                filtered.protectedIds());
        String diagnostic = CoreContent.diagnostic("test", filtered.protectedIds());
        assertTrue(diagnostic.contains("water"), diagnostic);
        assertTrue(diagnostic.contains("element_fe"), diagnostic);
        assertTrue(diagnostic.length() < 512, "the diagnostic is one bounded line");
    }

    @Test
    void elementCoreIdsCannotBeDisabledThroughTheControlPlane()
    {
        ContentControlPlane plane = ContentControlPlane.parse(
                "{\"schema_version\":1,\"disabled_guides\":[\"element_fe\",\"Fe\",\"normal_guide\"]}");
        assertEquals(List.of("normal_guide"), plane.disabledGuides());
        String diagnostics = String.join("\n", plane.diagnostics());
        assertTrue(diagnostics.contains("element_fe"), diagnostics);
        assertTrue(diagnostics.contains("Fe"), diagnostics);
        assertTrue(diagnostics.contains("core id"), diagnostics);
    }
}
