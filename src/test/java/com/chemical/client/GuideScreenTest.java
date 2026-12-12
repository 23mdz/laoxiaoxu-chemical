package com.chemical.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * P3.8-2 Ponder lesson 3 and P1.10 apparatus appendix: the guide grows by one
 * chapter and five pages for the 36 family names while the first three
 * chapters keep their pages. The fourth chapter adds one more chapter button.
 *
 * <p>The same numbers are asserted by {@code ClientRenderSelfTest} inside the
 * real client; this headless test keeps the contract checked by
 * {@code gradlew test}, because the client self-test only runs with
 * {@code CHEMICAL_SELFTEST=1}.</p>
 */
class GuideScreenTest
{
    @Test
    void apparatusChapterAddsOneChapterFivePagesAndOneControl()
    {
        GuideScreen guide = new GuideScreen();
        int controls = guide.buildControlsForTest();
        assertEquals(11, controls, "10 controls before V1-V6 reference chapter + chapter button");
        assertEquals(5, guide.chapterCount());
        assertEquals(18, guide.totalPages(), "4 + 3 + 3 + 5 + 3 pages");
    }
}
