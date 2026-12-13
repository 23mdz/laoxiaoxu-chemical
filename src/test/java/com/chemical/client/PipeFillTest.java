package com.chemical.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V11.1: pure JUnit coverage of the transparent pipe's fill arithmetic
 * ({@link PipeGlassFill}). No Minecraft bootstrap: 0 / half / full /
 * over-capacity and the empty = transparent rule are all pinned here instead of
 * in a client render check.
 */
class PipeFillTest
{
    private static final int COPPER = 0xFF2E9E8F;

    @Test
    void emptyOrInvalidVolumeHasNoFill()
    {
        assertEquals(0f, PipeGlassFill.fillFraction(0.0, 250));
        assertEquals(0f, PipeGlassFill.fillFraction(-25.0, 250));
        assertEquals(0f, PipeGlassFill.fillFraction(Double.NaN, 250));
        assertEquals(0f, PipeGlassFill.fillFraction(Double.POSITIVE_INFINITY, 250));
        assertEquals(0f, PipeGlassFill.fillFraction(125.0, 0));
    }

    @Test
    void halfFullIsHalfTheColumn()
    {
        assertEquals(0.5f, PipeGlassFill.fillFraction(125.0, 250), 1e-6);
        assertEquals(8.0f, PipeGlassFill.columnTopY(0.5f), 1e-6);
    }

    @Test
    void fullAndOverCapacityClampToTheTop()
    {
        assertEquals(1.0f, PipeGlassFill.fillFraction(250.0, 250), 1e-6);
        assertEquals(1.0f, PipeGlassFill.fillFraction(999.0, 250), 1e-6);
        assertEquals(9.0f, PipeGlassFill.columnTopY(1.0f), 1e-6);
        assertEquals(9.0f, PipeGlassFill.columnTopY(3.0f), 1e-6);
        assertEquals(7.0f, PipeGlassFill.columnTopY(0.0f), 1e-6);
        assertEquals(7.0f, PipeGlassFill.columnTopY(-1.0f), 1e-6);
    }

    @Test
    void emptyPipeDrawsNoColour()
    {
        assertEquals(0, PipeGlassFill.liquidArgb(0.0, 250, COPPER));
        assertEquals(0, PipeGlassFill.liquidArgb(0.0, 250, 0));
    }

    @Test
    void unestimableColourDrawsNothingEvenWithContents()
    {
        assertEquals(0, PipeGlassFill.liquidArgb(125.0, 250, 0));
        assertEquals(0, PipeGlassFill.liquidArgb(125.0, 250, 0x00FFFFFF));
    }

    @Test
    void visibleEstimateIsKept()
    {
        assertEquals(COPPER, PipeGlassFill.liquidArgb(125.0, 250, COPPER));
        assertEquals(COPPER, PipeGlassFill.liquidArgb(250.0, 250, COPPER));
        assertTrue(PipeGlassFill.visible(COPPER));
        assertFalse(PipeGlassFill.visible(0x00FFFFFF));
        assertFalse(PipeGlassFill.visible(0));
    }

    @Test
    void bubbleCountOnlyAboveTwentyPercent()
    {
        assertEquals(0, PipeGlassFill.bubbleCount(0f));
        assertEquals(0, PipeGlassFill.bubbleCount(PipeGlassFill.MIN_BUBBLE_FILL));
        assertEquals(1, PipeGlassFill.bubbleCount(0.21f));
        assertEquals(1, PipeGlassFill.bubbleCount(0.59f));
        assertEquals(2, PipeGlassFill.bubbleCount(PipeGlassFill.SECOND_BUBBLE_FILL));
        assertEquals(2, PipeGlassFill.bubbleCount(1f));
    }

    @Test
    void bubblesStayInsideTheColumnAndAnimateWithTime()
    {
        float fill = 0.5f;
        float top = PipeGlassFill.columnTopY(fill);
        float first = PipeGlassFill.bubbleCenterY(fill, 0.0, 0);
        boolean moved = false;
        for (int tick = 0; tick <= 200; tick++)
        {
            float y = PipeGlassFill.bubbleCenterY(fill, tick, 0);
            assertTrue(y >= PipeGlassFill.BOTTOM_Y - 1e-4 && y <= top + 1e-4,
                    "bubble y out of the column: " + y);
            if (Math.abs(y - first) > 0.05f) moved = true;
        }
        assertTrue(moved, "bubble must follow game time");
        // the second bubble shares the clock but not the exact phase
        assertNotEquals(PipeGlassFill.bubbleCenterY(fill, 7.0, 0),
                PipeGlassFill.bubbleCenterY(fill, 7.0, 1));
    }
}
