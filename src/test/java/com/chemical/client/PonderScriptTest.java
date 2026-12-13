package com.chemical.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P7-ANIM: the pure Ponder playback contract, checked without a client boot.
 *
 * <p>{@link PonderScript} carries the three chapters, their 17 timed steps and
 * the whole tick/pause/step/replay state machine; {@code PonderScreen} only
 * renders it. This test pins the step budget (4-6 steps per chapter, 60-80
 * ticks per step), automatic advance, manual stepping, pause semantics,
 * chapter switching and replay.</p>
 */
class PonderScriptTest
{
    @Test
    void threeChaptersKeepTheStepAndTickBudget()
    {
        assertEquals(3, PonderScript.chapterCount());
        int totalSteps = 0;
        for (int chapter = 0; chapter < PonderScript.chapterCount(); chapter++)
        {
            int steps = PonderScript.stepCount(chapter);
            assertTrue(steps >= 4 && steps <= 6,
                    "chapter " + chapter + " has " + steps + " steps, expected 4-6");
            totalSteps += steps;
            for (int step = 0; step < steps; step++)
            {
                PonderScript.Step data = PonderScript.step(chapter, step);
                assertTrue(data.ticks() >= PonderScript.MIN_TICKS
                                && data.ticks() <= PonderScript.MAX_TICKS,
                        "step ticks out of range: " + data.ticks());
                assertNotNull(data.focus(), "step must carry a 2D focus marker");
                assertFalse(data.captionKey().isBlank(), "caption key must not be blank");
            }
        }
        assertEquals(17, totalSteps, "5 + 6 + 6 steps");
    }

    @Test
    void startsAtTheFirstStepAndPlays()
    {
        PonderScript script = new PonderScript();
        assertEquals(0, script.chapterIndex());
        assertEquals(0, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
        assertTrue(script.playing());
        assertFalse(script.finished());
        assertTrue(script.atStart());
        assertEquals(PonderScript.captionKey(0, 0), script.captionKey());
        assertEquals(PonderScript.titleKey(0), script.chapterTitleKey());
    }

    @Test
    void tickAdvancesAfterTheStepDuration()
    {
        PonderScript script = new PonderScript();
        int ticks = script.stepTicks();
        for (int i = 0; i < ticks - 1; i++) assertFalse(script.tick());
        assertEquals(0, script.stepIndex());
        assertEquals(ticks - 1, script.elapsedTicks());
        assertTrue(script.tick(), "the last tick of a step advances it");
        assertEquals(1, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
    }

    @Test
    void tickAutoAdvancesIntoTheNextChapter()
    {
        PonderScript script = new PonderScript();
        int ticks = script.chapterTicks();
        for (int i = 0; i < ticks; i++) script.tick();
        assertEquals(1, script.chapterIndex(), "chapter 1 must hand over to chapter 2");
        assertEquals(0, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
        assertFalse(script.finished());
    }

    @Test
    void pauseFreezesTheClockAndResumeContinues()
    {
        PonderScript script = new PonderScript();
        script.togglePause();
        assertFalse(script.playing());
        for (int i = 0; i < 500; i++) assertFalse(script.tick());
        assertEquals(0, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
        script.togglePause();
        assertTrue(script.playing());
        script.tick();
        assertEquals(1, script.elapsedTicks());
    }

    @Test
    void manualPreviousAndNextResetTheStepClock()
    {
        PonderScript script = new PonderScript();
        for (int i = 0; i < 10; i++) script.tick();
        script.nextStep();
        assertEquals(1, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
        script.previousStep();
        assertEquals(0, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
        script.previousStep();
        assertEquals(0, script.stepIndex(), "the first step has no previous step");
        assertEquals(0, script.chapterIndex());
    }

    @Test
    void chapterSelectionRewindsToTheFirstStep()
    {
        PonderScript script = new PonderScript();
        script.nextStep();
        script.selectChapter(2);
        assertEquals(2, script.chapterIndex());
        assertEquals(0, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
        assertEquals(PonderScript.titleKey(2), script.chapterTitleKey());
        assertEquals(PonderScript.stepCount(2), script.stepCount());
        script.selectChapter(99);
        assertEquals(2, script.chapterIndex(), "out-of-range chapters are ignored");
    }

    @Test
    void seekStepStaysInsideTheChapter()
    {
        PonderScript script = new PonderScript();
        script.selectChapter(1);
        script.seekStep(3);
        assertEquals(3, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
        script.seekStep(-1);
        assertEquals(3, script.stepIndex());
        script.seekStep(99);
        assertEquals(3, script.stepIndex());
        assertEquals(PonderScript.captionKey(1, 3), script.captionKey());
    }

    @Test
    void wholeAnimationFinishesAndReplayRestartsIt()
    {
        PonderScript script = new PonderScript();
        int totalTicks = script.totalTicks();
        assertEquals(350, script.chapterTicks(), "chapter 1: 60 + 70 + 70 + 80 + 70");
        for (int i = 0; i < totalTicks; i++) script.tick();
        assertTrue(script.finished());
        assertFalse(script.playing());
        assertEquals(script.stepTicks(), script.elapsedTicks(),
                "the finished bar stays full on the last step");

        script.replay();
        assertFalse(script.finished());
        assertTrue(script.playing());
        assertEquals(0, script.chapterIndex());
        assertEquals(0, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
    }

    @Test
    void manualNextAtTheEndFinishesAndPreviousReopensTheLastStep()
    {
        PonderScript script = new PonderScript();
        script.selectChapter(2);
        script.seekStep(script.stepCount() - 1);
        script.nextStep();
        assertTrue(script.finished());
        assertFalse(script.playing());
        assertEquals(script.stepTicks(), script.elapsedTicks());

        script.previousStep();
        assertFalse(script.finished());
        assertEquals(2, script.chapterIndex());
        assertEquals(script.stepCount() - 1, script.stepIndex());
        assertEquals(0, script.elapsedTicks());
    }

    @Test
    void tickBudgetIsTheSumOfChapterBudgets()
    {
        PonderScript script = new PonderScript();
        int total = 0;
        for (int chapter = 0; chapter < PonderScript.chapterCount(); chapter++)
        {
            int chapterTicks = 0;
            for (int step = 0; step < PonderScript.stepCount(chapter); step++)
                chapterTicks += PonderScript.step(chapter, step).ticks();
            total += chapterTicks;
        }
        assertEquals(total, script.totalTicks());
        assertEquals(1220, script.totalTicks(), "350 + 430 + 440 ticks at 20 t/s");
    }
}
