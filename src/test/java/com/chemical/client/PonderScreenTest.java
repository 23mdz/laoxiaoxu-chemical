package com.chemical.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P7-ANIM: the Ponder screen builds its eight widgets (three chapter tabs,
 * previous, play/pause, next, replay, close) headless and drives the pure
 * {@link PonderScript} through {@code tick()}. The real window rendering is not
 * covered here.
 */
class PonderScreenTest
{
    @Test
    void buildsEightControlsWithoutAWorld()
    {
        PonderScreen screen = new PonderScreen();
        assertEquals(8, screen.buildControlsForTest());
        assertEquals(3, PonderScript.chapterCount());
        assertEquals(17, screen.totalStepsForTest());
    }

    @Test
    void screenStartsPlayingTheFirstStep()
    {
        PonderScreen screen = new PonderScreen();
        screen.buildControlsForTest();
        PonderScript script = screen.scriptForTest();
        assertTrue(script.playing());
        assertFalse(script.finished());
        assertEquals(0, script.chapterIndex());
        assertEquals(0, script.stepIndex());
    }

    @Test
    void screenTickAdvancesTheScript()
    {
        PonderScreen screen = new PonderScreen();
        screen.buildControlsForTest();
        PonderScript script = screen.scriptForTest();
        int ticks = script.stepTicks();
        for (int i = 0; i < ticks; i++) screen.tick();
        assertEquals(1, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
    }
}
