package com.chemical.neoforge;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NeoReactionTest
{
    @Test
    void convertsFirstOrder()
    {
        double converted = NeoReaction.advance(100.0, 0.02, 5.0);
        assertEquals(100.0 * (1.0 - Math.exp(-0.1)), converted, 1e-9);
    }

    @Test
    void neverConvertsMoreThanPresent()
    {
        assertTrue(NeoReaction.advance(1.0, 1000.0, 10.0) <= 1.0);
    }

    @Test
    void zeroOrNegativeInputsDoNothing()
    {
        assertEquals(0.0, NeoReaction.advance(0.0, 0.02, 5.0));
        assertEquals(0.0, NeoReaction.advance(100.0, 0.0, 5.0));
        assertEquals(0.0, NeoReaction.advance(100.0, 0.02, 0.0));
        assertEquals(0.0, NeoReaction.advance(-1.0, 0.02, 5.0));
    }

    @Test
    void rejectsNonFinite()
    {
        assertEquals(0.0, NeoReaction.advance(Double.NaN, 0.02, 5.0));
        assertEquals(0.0, NeoReaction.advance(100.0, Double.POSITIVE_INFINITY, 5.0));
        assertEquals(0.0, NeoReaction.advance(100.0, 0.02, Double.NaN));
    }

    @Test
    void decayIsMonotonic()
    {
        double small = NeoReaction.advance(100.0, 0.02, 1.0);
        double large = NeoReaction.advance(100.0, 0.02, 10.0);
        assertTrue(large > small);
    }
}
