package com.chemical.blockentity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2.10 unit test of the pipe flow emission cadence. {@link
 * PipeBlockEntity#shouldEmit(boolean, long)} is the whole scheduling rule and
 * takes only a buffer-empty flag plus the game time, so no level, block entity
 * or registry has to be bootstrapped here.
 */
class PipeFlowParticleTest
{
    @Test
    void emptyBufferNeverEmits()
    {
        for (long gameTime = 0; gameTime < 100; gameTime++)
            assertFalse(PipeBlockEntity.shouldEmit(true, gameTime),
                    "empty buffer must not emit at game time " + gameTime);
    }

    @Test
    void nonEmptyBufferEmitsOnEveryFifthTick()
    {
        for (long gameTime = 0; gameTime < 100; gameTime += PipeBlockEntity.FLOW_INTERVAL_TICKS)
            assertTrue(PipeBlockEntity.shouldEmit(false, gameTime),
                    "buffer content must emit at game time " + gameTime);
    }

    @Test
    void nonEmptyBufferStaysQuietBetweenBursts()
    {
        for (long gameTime = 0; gameTime < 100; gameTime++)
        {
            if (gameTime % PipeBlockEntity.FLOW_INTERVAL_TICKS == 0) continue;
            assertFalse(PipeBlockEntity.shouldEmit(false, gameTime),
                    "buffer content must stay quiet at game time " + gameTime);
        }
    }

    @Test
    void burstCountOverOneHundredTicks()
    {
        int bursts = 0;
        for (long gameTime = 1; gameTime <= 100; gameTime++)
            if (PipeBlockEntity.shouldEmit(false, gameTime)) bursts++;
        assertEquals(20, bursts, "one burst per 5 ticks over 100 ticks");
    }

    @Test
    void cadenceAndFallbackColourAreStable()
    {
        assertEquals(5, PipeBlockEntity.FLOW_INTERVAL_TICKS);
        assertEquals(0x66CCFF, PipeBlockEntity.FLOW_FALLBACK_COLOR);
    }
}
