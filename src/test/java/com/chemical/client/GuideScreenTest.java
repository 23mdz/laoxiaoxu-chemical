package com.chemical.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * P3.8-2 Ponder lesson 3: the guide must grow by exactly one chapter, three
 * pages and the two new controls (chapter button, Details toggle) while the
 * first two chapters keep their pages.
 *
 * <p>The same numbers are asserted by {@code ClientRenderSelfTest} inside the
 * real client; this headless test keeps the contract checked by
 * {@code gradlew test}, because the client self-test only runs with
 * {@code CHEMICAL_SELFTEST=1}.</p>
 */
class GuideScreenTest
{
    @Test
    void lessonThreeAddsOneChapterThreePagesAndTwoControls()
    {
        GuideScreen guide = new GuideScreen();
        int controls = guide.buildControlsForTest();
        assertEquals(9, controls, "7 original controls + chapter 3 + Details toggle");
        assertEquals(3, guide.chapterCount());
        assertEquals(10, guide.totalPages(), "4 + 3 + 3 pages");
    }
}
