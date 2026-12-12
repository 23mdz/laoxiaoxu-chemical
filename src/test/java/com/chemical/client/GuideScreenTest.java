package com.chemical.client;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    /**
     * V5.2c: client testing found the glossary strip drawn over the chapter 5
     * button (only its bottom few pixels stayed clickable). The strip must sit
     * below the footer row and every chapter button keeps its full hit box.
     */
    @Test
    void chapterFiveButtonIsNotCoveredByTheGlossaryHint()
    {
        GuideScreen guide = new GuideScreen();
        assertEquals(11, guide.buildControlsForTest());

        GuideScreen.Rect panel = guide.panelRectForTest();
        GuideScreen.Rect hint = guide.glossaryHintRectForTest();
        GuideScreen.Rect footer = guide.footerButtonRectForTest();
        GuideScreen.Rect chapterFive = guide.chapterButtonRectForTest(4);

        assertEquals(18, chapterFive.height(), "the chapter 5 row keeps its 18 px height");
        assertTrue(chapterFive.bottom() <= hint.y(),
                "chapter 5 button must end above the glossary strip");
        assertTrue(hint.y() >= footer.bottom(),
                "the glossary strip must sit below the footer buttons");
        assertTrue(hint.y() >= panel.y() && hint.bottom() <= panel.bottom(),
                "the glossary strip must stay inside the panel");
        assertTrue(hint.x() >= panel.x() && hint.right() <= panel.right(),
                "the glossary strip must stay inside the panel width");
        assertTrue(chapterFive.y() >= panel.y() && chapterFive.bottom() <= panel.bottom(),
                "chapter 5 button must stay inside the panel");

        for (int i = 0; i < guide.chapterCount(); i++)
        {
            GuideScreen.Rect button = guide.chapterButtonRectForTest(i);
            assertTrue(button.bottom() <= hint.y(),
                    "chapter button " + (i + 1) + " must not reach the glossary strip");
        }

        int centerX = chapterFive.x() + chapterFive.width() / 2;
        int centerY = chapterFive.y() + chapterFive.height() / 2;
        assertFalse(guide.isGlossaryHintForTest(centerX, centerY),
                "the middle of the chapter 5 button must not be the glossary hint");
        assertTrue(guide.chapterButtonForTest(4).isMouseOver(centerX, centerY),
                "the middle of the chapter 5 button must hit the chapter 5 button");

        // the strip keeps its own clickable rows below the button
        assertTrue(guide.isGlossaryHintForTest(hint.x() + 2, hint.y() + 2),
                "the glossary strip must still be its own click target");
        assertFalse(guide.chapterButtonForTest(4).isMouseOver(hint.x() + 2, hint.y() + 2),
                "the glossary strip must not overlap the chapter 5 button");
    }
}
