package com.chemical.client;

import java.util.List;

/**
 * P7-ANIM: the minimal Ponder storyboard (three chapters) and its playback
 * state.
 *
 * <p>This is pure client logic: the class imports no Minecraft type, so JUnit
 * can advance the clock without a game bootstrap. {@link PonderScreen} owns the
 * 2D GUI and calls {@link #tick()} once per client tick; the script only decides
 * which step is current and when the next one starts.</p>
 *
 * <p>Deliberately not Create's Ponder: no scene world, no block placement, no
 * server packet. A step carries a caption key, its duration in client ticks and
 * a 2D focus marker for the renderer. Steps avoid crafting/acquisition actions
 * and only describe how the apparatus is connected and what to observe.</p>
 */
public final class PonderScript
{
    /** A step lasts 3-4 seconds at 20 client ticks per second. */
    public static final int MIN_TICKS = 60;
    public static final int MAX_TICKS = 80;
    public static final int MIN_STEPS = 4;
    public static final int MAX_STEPS = 6;

    /** 2D focus marker for {@link PonderScreen}; no block or world data. */
    public enum Focus
    {
        MANTLE, VESSEL, THERMOMETER, TEMPERATURE, HEAT_LIMIT,
        BOILING_FLASK, COLUMN, STILL_HEAD, CONDENSER, RECEIVER, BALANCE,
        TOXIC_CLASSES, CORROSIVE_GAS, ASPHYXIANT, NERVE_FLUORIDE,
        LUNG_SYSTEMIC, PROTECTION
    }

    public record Step(String captionKey, int ticks, Focus focus)
    {
        public Step
        {
            if (captionKey == null || captionKey.isBlank())
                throw new IllegalArgumentException("step caption key is blank");
            if (ticks < MIN_TICKS || ticks > MAX_TICKS)
                throw new IllegalArgumentException("step ticks out of range: " + ticks);
            if (focus == null)
                throw new IllegalArgumentException("step focus is null");
        }
    }

    public record Chapter(String titleKey, List<Step> steps)
    {
        public Chapter
        {
            if (titleKey == null || titleKey.isBlank())
                throw new IllegalArgumentException("chapter title key is blank");
            steps = List.copyOf(steps);
            if (steps.size() < MIN_STEPS || steps.size() > MAX_STEPS)
                throw new IllegalArgumentException("chapter step count out of range: " + steps.size());
        }
    }

    private static final List<Chapter> CHAPTERS = List.of(
            new Chapter("chemical.guide.ponder.chapter.1", List.of(
                    new Step("chemical.guide.ponder.1.1", 60, Focus.MANTLE),
                    new Step("chemical.guide.ponder.1.2", 70, Focus.VESSEL),
                    new Step("chemical.guide.ponder.1.3", 70, Focus.THERMOMETER),
                    new Step("chemical.guide.ponder.1.4", 80, Focus.TEMPERATURE),
                    new Step("chemical.guide.ponder.1.5", 70, Focus.HEAT_LIMIT))),
            new Chapter("chemical.guide.ponder.chapter.2", List.of(
                    new Step("chemical.guide.ponder.2.1", 60, Focus.BOILING_FLASK),
                    new Step("chemical.guide.ponder.2.2", 70, Focus.COLUMN),
                    new Step("chemical.guide.ponder.2.3", 70, Focus.STILL_HEAD),
                    new Step("chemical.guide.ponder.2.4", 80, Focus.CONDENSER),
                    new Step("chemical.guide.ponder.2.5", 70, Focus.RECEIVER),
                    new Step("chemical.guide.ponder.2.6", 80, Focus.BALANCE))),
            new Chapter("chemical.guide.ponder.chapter.3", List.of(
                    new Step("chemical.guide.ponder.3.1", 70, Focus.TOXIC_CLASSES),
                    new Step("chemical.guide.ponder.3.2", 70, Focus.CORROSIVE_GAS),
                    new Step("chemical.guide.ponder.3.3", 70, Focus.ASPHYXIANT),
                    new Step("chemical.guide.ponder.3.4", 80, Focus.NERVE_FLUORIDE),
                    new Step("chemical.guide.ponder.3.5", 80, Focus.LUNG_SYSTEMIC),
                    new Step("chemical.guide.ponder.3.6", 70, Focus.PROTECTION))));

    private int chapterIndex;
    private int stepIndex;
    private int elapsedTicks;
    private boolean playing = true;
    private boolean finished;

    public static int chapterCount()
    {
        return CHAPTERS.size();
    }

    public static int stepCount(int chapter)
    {
        return chapter(chapter).steps().size();
    }

    public static String titleKey(int chapter)
    {
        return chapter(chapter).titleKey();
    }

    public static String captionKey(int chapter, int step)
    {
        return step(chapter, step).captionKey();
    }

    public static List<Chapter> allChapters()
    {
        return CHAPTERS;
    }

    private static Chapter chapter(int index)
    {
        if (index < 0 || index >= CHAPTERS.size())
            throw new IllegalArgumentException("no chapter " + index);
        return CHAPTERS.get(index);
    }

    public static Step step(int chapter, int step)
    {
        List<Step> steps = chapter(chapter).steps();
        if (step < 0 || step >= steps.size())
            throw new IllegalArgumentException("no step " + step + " in chapter " + chapter);
        return steps.get(step);
    }

    // ------------------------------------------------------------ playback

    public Chapter chapter()
    {
        return CHAPTERS.get(chapterIndex);
    }

    public Step step()
    {
        return chapter().steps().get(stepIndex);
    }

    public int chapterIndex()
    {
        return chapterIndex;
    }

    public int stepIndex()
    {
        return stepIndex;
    }

    /** Steps in the current chapter. */
    public int stepCount()
    {
        return chapter().steps().size();
    }

    public int totalSteps()
    {
        int total = 0;
        for (Chapter chapter : CHAPTERS) total += chapter.steps().size();
        return total;
    }

    /** Ticks in the current chapter (sum of its steps). */
    public int chapterTicks()
    {
        int total = 0;
        for (Step step : chapter().steps()) total += step.ticks();
        return total;
    }

    /** Ticks in the whole animation (sum of every chapter). */
    public int totalTicks()
    {
        int total = 0;
        for (Chapter chapter : CHAPTERS)
        {
            for (Step step : chapter.steps()) total += step.ticks();
        }
        return total;
    }

    public int elapsedTicks()
    {
        return elapsedTicks;
    }

    public int stepTicks()
    {
        return step().ticks();
    }

    public boolean playing()
    {
        return playing;
    }

    public boolean finished()
    {
        return finished;
    }

    public boolean atStart()
    {
        return chapterIndex == 0 && stepIndex == 0;
    }

    public String chapterTitleKey()
    {
        return chapter().titleKey();
    }

    public String captionKey()
    {
        return step().captionKey();
    }

    /**
     * Advances the clock by one client tick.
     *
     * @return {@code true} when the visible step (or the finished flag) changed
     */
    public boolean tick()
    {
        if (!playing || finished) return false;
        elapsedTicks++;
        if (elapsedTicks < stepTicks()) return false;
        if (stepIndex + 1 < chapter().steps().size())
        {
            stepIndex++;
            elapsedTicks = 0;
            return true;
        }
        if (chapterIndex + 1 < CHAPTERS.size())
        {
            chapterIndex++;
            stepIndex = 0;
            elapsedTicks = 0;
            return true;
        }
        finished = true;
        playing = false;
        elapsedTicks = stepTicks();
        return true;
    }

    public void togglePause()
    {
        if (finished) return;
        playing = !playing;
    }

    /** Manual next step; at the very end the animation finishes in place. */
    public void nextStep()
    {
        if (finished) return;
        elapsedTicks = 0;
        if (stepIndex + 1 < chapter().steps().size())
        {
            stepIndex++;
            return;
        }
        if (chapterIndex + 1 < CHAPTERS.size())
        {
            chapterIndex++;
            stepIndex = 0;
            return;
        }
        finished = true;
        playing = false;
        elapsedTicks = stepTicks();
    }

    /** Manual previous step; from the finished state it reopens the last step. */
    public void previousStep()
    {
        if (finished)
        {
            finished = false;
            elapsedTicks = 0;
            return;
        }
        if (stepIndex > 0)
        {
            stepIndex--;
            elapsedTicks = 0;
            return;
        }
        if (chapterIndex > 0)
        {
            chapterIndex--;
            stepIndex = chapter().steps().size() - 1;
            elapsedTicks = 0;
        }
    }

    /** Switches chapter and rewinds to its first step. */
    public void selectChapter(int index)
    {
        if (index < 0 || index >= CHAPTERS.size()) return;
        boolean wasFinished = finished;
        chapterIndex = index;
        stepIndex = 0;
        elapsedTicks = 0;
        finished = false;
        if (wasFinished) playing = true;
    }

    /** Jumps to a step inside the current chapter. */
    public void seekStep(int index)
    {
        if (index < 0 || index >= chapter().steps().size()) return;
        stepIndex = index;
        elapsedTicks = 0;
        finished = false;
    }

    /** Restarts the whole animation and resumes playback. */
    public void replay()
    {
        chapterIndex = 0;
        stepIndex = 0;
        elapsedTicks = 0;
        playing = true;
        finished = false;
    }
}
