package com.chemical.core.save;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.9: numeric/string guards used by save migrations and content validation.
 * NaN/Infinity must never leak back into a world; lists and strings are bounded.
 */
class SaveGuardsTest
{
    @Test
    void doubleClampKeepsFiniteValuesAndReplacesNonFiniteWithTheMinimum()
    {
        assertEquals(0.5, SaveGuards.clamp(0.5, 0.0, 1.0), 0.0);
        assertEquals(0.0, SaveGuards.clamp(-2.0, 0.0, 1.0), 0.0);
        assertEquals(1.0, SaveGuards.clamp(3.0, 0.0, 1.0), 0.0);
        assertEquals(0.0, SaveGuards.clamp(Double.NaN, 0.0, 1.0), 0.0);
        assertEquals(0.0, SaveGuards.clamp(Double.POSITIVE_INFINITY, 0.0, 1.0), 0.0);
        assertEquals(-5.0, SaveGuards.clamp(Double.NEGATIVE_INFINITY, -5.0, 5.0), 0.0);
        assertThrows(IllegalArgumentException.class, () -> SaveGuards.clamp(0.0, 2.0, 1.0));
    }

    @Test
    void integerAndLongClampAreExact()
    {
        assertEquals(4096, SaveGuards.clamp(9999, 1, 4096));
        assertEquals(1, SaveGuards.clamp(-9999, 1, 4096));
        assertEquals(123L, SaveGuards.clamp(123L, 0L, 200L));
        assertEquals(200L, SaveGuards.clamp(Long.MAX_VALUE, 0L, 200L));
    }

    @Test
    void finiteFallbackOnlyForNonFinite()
    {
        assertEquals(42.5, SaveGuards.finite(42.5, 7.0), 0.0);
        assertEquals(7.0, SaveGuards.finite(Double.NaN, 7.0), 0.0);
        assertEquals(7.0, SaveGuards.finite(Double.NEGATIVE_INFINITY, 7.0), 0.0);
    }

    @Test
    void stringsAreBoundedByCharacters()
    {
        assertEquals("fallback", SaveGuards.bounded(null, 8, "fallback"));
        assertEquals("abc", SaveGuards.bounded("abc", 8, "fallback"));
        assertEquals("abcde", SaveGuards.bounded("abcdefgh", 5, "fallback"));
        assertThrows(IllegalArgumentException.class, () -> SaveGuards.bounded("x", -1, ""));
    }

    @Test
    void listsAreBoundedByItemsAndEntryLength()
    {
        List<String> input = new ArrayList<>();
        for (int index = 0; index < 10; index++) input.add("item" + index);
        List<String> bounded = SaveGuards.boundedStrings(input, 3, 5);
        assertEquals(List.of("item0", "item1", "item2"), bounded);

        List<String> longEntry = List.of("abcdefghij");
        assertEquals(List.of("abc"), SaveGuards.boundedStrings(longEntry, 2, 3));
        assertTrue(SaveGuards.boundedStrings(null, 3, 3).isEmpty());
        assertFalse(SaveGuards.boundedStrings(List.of(), 3, 3).iterator().hasNext());
    }

    @Test
    void mapTreeCopiesAreDeep()
    {
        MapSaveData root = new MapSaveData();
        MapSaveData child = new MapSaveData();
        child.putInt("value", 1);
        root.putCompound("child", child);
        root.putStringList("names", List.of("a", "b"));

        MapSaveData copy = root.copy();
        child.putInt("value", 2);
        root.putStringList("names", List.of("changed"));

        assertEquals(1, ((MapSaveData) copy.getCompound("child")).getInt("value", -1));
        assertEquals(List.of("a", "b"), copy.getStringList("names"));
        assertEquals(2, child.getInt("value", -1));
    }
}
