package com.chemical.content;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P3a core set: only the runtime water id is protected for now (P3b pending). */
class CoreContentTest
{
    @Test
    void coreSetContainsWaterOnly()
    {
        assertTrue(CoreContent.isCore("water"));
        assertTrue(CoreContent.isCore(" water "));
        assertFalse(CoreContent.isCore("ethanol"));
        assertFalse(CoreContent.isCore(null));
        assertEquals(List.of("water"), List.copyOf(CoreContent.CORE_IDS));
    }

    @Test
    void filterSeparatesProtectedIdsAndKeepsOrderWithoutDuplicates()
    {
        CoreContent.Filtered filtered = CoreContent.filter(
                List.of("water", "reaction_a", "water", "reaction_b"));
        assertEquals(List.of("reaction_a", "reaction_b"), filtered.ids());
        assertEquals(List.of("water"), filtered.protectedIds());
        assertTrue(CoreContent.diagnostic("test", filtered.protectedIds())
                .contains("water"));
    }
}
