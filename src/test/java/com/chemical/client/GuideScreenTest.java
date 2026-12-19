package com.chemical.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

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
        assertEquals(12, controls, "11 controls before P7-ANIM + the Ponder entry");
        assertEquals(5, guide.chapterCount());
        assertEquals(20, guide.totalPages(), "4 + 3 + 3 + 5 + 5 pages (V9-a.1 adds pages 5.4/5.5)");
    }

    /**
     * V9-a.1: the multiblock guide is two additional pages in the reference
     * chapter, so the page list (at most five rows before the lower chapter
     * buttons) keeps its layout and no control is added.
     */
    @Test
    void multiblockPagesExtendReferenceChapterWithoutNewControls()
    {
        GuideScreen guide = new GuideScreen();
        assertEquals(12, guide.buildControlsForTest());
        assertEquals(5, guide.chapterCount());
        assertEquals(5, guide.pagesInChapterForTest(4), "chapter 5 keeps five pages");
        assertEquals(20, guide.totalPages());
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
        assertEquals(12, guide.buildControlsForTest());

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

    /**
     * P7-ANIM: the Ponder entry is one new left-column row after chapter 5, so
     * the footer moves down by one row while the chapters and controls stay
     * unchanged. V9-a.1 adds two multiblock pages to chapter 5 (total 20).
     */
    @Test
    void ponderEntryFollowsChapterFiveWithoutChangingControls()
    {
        GuideScreen guide = new GuideScreen();
        assertEquals(12, guide.buildControlsForTest());
        assertEquals(5, guide.chapterCount());
        assertEquals(20, guide.totalPages(), "V9-a.1 adds multiblock pages 5.4/5.5");

        GuideScreen.Rect panel = guide.panelRectForTest();
        GuideScreen.Rect chapterFive = guide.chapterButtonRectForTest(4);
        GuideScreen.Rect ponder = guide.ponderButtonRectForTest();
        GuideScreen.Rect footer = guide.footerButtonRectForTest();
        GuideScreen.Rect hint = guide.glossaryHintRectForTest();

        assertTrue(ponder.y() >= chapterFive.bottom(),
                "the Ponder entry must start at or below the chapter 5 button");
        assertTrue(ponder.bottom() <= footer.y(),
                "the Ponder entry must sit above the footer buttons");
        assertTrue(ponder.bottom() <= hint.y(),
                "the Ponder entry must not reach the glossary strip");
        assertTrue(ponder.x() >= panel.x() && ponder.right() <= panel.right(),
                "the Ponder entry must stay inside the panel width");
        assertTrue(ponder.y() >= panel.y() && ponder.bottom() <= panel.bottom(),
                "the Ponder entry must stay inside the panel");
        assertTrue(hint.bottom() <= panel.bottom(),
                "the glossary strip must still fit after the added row");
    }

    // ------------------------------------------------------------ V21.1 layout

    private static final List<String> LANGUAGES = List.of(
            "de_de", "en_us", "es_es", "fr_fr", "ja_jp", "ko_kr", "pt_br", "ru_ru", "zh_cn", "zh_tw");

    private static Path langDirectory()
    {
        Path direct = Path.of("src", "main", "resources", "assets", "chemical", "lang");
        if (Files.isDirectory(direct)) return direct;
        Path current = Path.of("").toAbsolutePath();
        while (current != null)
        {
            Path nested = current.resolve("src/main/resources/assets/chemical/lang");
            if (Files.isDirectory(nested)) return nested;
            current = current.getParent();
        }
        throw new IllegalStateException("cannot locate assets/chemical/lang from "
                + Path.of("").toAbsolutePath());
    }

    private static JsonObject lang(String language) throws IOException
    {
        return JsonParser.parseString(Files.readString(
                langDirectory().resolve(language + ".json"), StandardCharsets.UTF_8)).getAsJsonObject();
    }

    /** Chapter labels (with the active "> " prefix) plus the Ponder button, in menu order. */
    private static List<String> buttonLabels(String language) throws IOException
    {
        JsonObject json = lang(language);
        List<String> labels = new ArrayList<>();
        for (int i = 1; i <= 5; i++)
        {
            String key = "chemical.guide.chapter." + i;
            assertTrue(json.has(key), language + " is missing " + key);
            labels.add("> " + json.get(key).getAsString());
        }
        String ponder = "chemical.guide.ponder";
        assertTrue(json.has(ponder), language + " is missing " + ponder);
        labels.add(json.get(ponder).getAsString());
        return labels;
    }

    /**
     * Conservative stand-in for the Minecraft font: CJK/Hangul/Kana 9 px,
     * spaces 4 px, everything else 6 px. The real client font is no wider for
     * these labels, so a label that fits this model fits the button; the V21.1
     * client walkthrough additionally checks the real font visually.
     */
    private static int modelWidth(String text)
    {
        int width = 0;
        for (int i = 0; i < text.length(); )
        {
            int cp = text.codePointAt(i);
            if (cp >= 0x2E80) width += 9;
            else if (cp == ' ') width += 4;
            else width += 6;
            i += Character.charCount(cp);
        }
        return width;
    }

    /**
     * V21.1: the legacy 84 px chapter buttons clipped the English labels
     * ("Lesson 2: Reading" -> "ssion 2: Reading" in v21-36-guide-screen.png).
     * The column now grows to the longest translated label (active prefix
     * included) while the page panel keeps its width.
     */
    @Test
    void englishChapterLabelsNoLongerClipInTheAdaptiveColumn() throws IOException
    {
        List<String> labels = buttonLabels("en_us");
        GuideChapterLayout.Layout layout = GuideChapterLayout.layout(labels, GuideScreenTest::modelWidth);
        GuideScreen guide = new GuideScreen();
        assertEquals(12, guide.buildControlsForTest(layout));

        GuideScreen.Rect panel = guide.panelRectForTest();
        GuideScreen.Rect column = guide.chapterColumnRectForTest();
        GuideScreen.Rect page = guide.pagePanelRectForTest();

        assertEquals(layout.panelWidth(), panel.width(), "the panel widens with the chapter column");
        assertTrue(panel.width() > 320, "English labels need more than the legacy 320 px panel");
        assertEquals(layout.columnWidth(), column.width());
        assertEquals(206, page.width(), "the page panel keeps its 206 px width");
        assertEquals(panel.right() - 8, page.right(), "the page panel keeps its 8 px right margin");
        assertTrue(column.right() < page.x(), "the chapter column must not overlap the page panel");

        for (int i = 0; i < 5; i++)
        {
            GuideScreen.Rect button = guide.chapterButtonRectForTest(i);
            assertTrue(button.x() >= column.x() && button.right() <= column.right(),
                    "chapter button " + (i + 1) + " must stay inside the chapter column");
            assertTrue(GuideChapterLayout.labelWidth(button.width()) >= modelWidth(labels.get(i)),
                    "chapter label " + (i + 1) + " must fit without the vanilla scroll/clip: "
                            + labels.get(i));
        }
        GuideScreen.Rect ponder = guide.ponderButtonRectForTest();
        assertTrue(GuideChapterLayout.labelWidth(ponder.width()) >= modelWidth(labels.get(5)),
                "the Ponder label must fit the widened button");
        assertTrue(guide.chapterButtonRectForTest(0).width() > 84,
                "the legacy 84 px buttons are what clipped the English labels");
    }

    @Test
    void everyShippedLanguageFitsItsChapterLabelsAndKeepsThePageWidth() throws IOException
    {
        for (String language : LANGUAGES)
        {
            List<String> labels = buttonLabels(language);
            GuideChapterLayout.Layout layout = GuideChapterLayout.layout(labels, GuideScreenTest::modelWidth);
            assertEquals(GuideChapterLayout.PAGE_WIDTH, layout.pageWidth(), language);
            assertEquals(layout.columnWidth() + 14, layout.pagePanelX(), language);
            assertEquals(layout.pagePanelX() + 206 + 8, layout.panelWidth(), language);
            for (String label : labels)
                assertTrue(GuideChapterLayout.labelWidth(layout.buttonWidth()) >= modelWidth(label),
                        language + " label does not fit: " + label);
            assertTrue(layout.panelWidth() <= 480,
                    language + " panel is too wide for the 1280x720 client: " + layout.panelWidth());
        }
    }

    @Test
    void widenedPanelKeepsTitleFooterAndGlossaryControlsInsideTheirAnchors() throws IOException
    {
        List<String> labels = buttonLabels("en_us");
        GuideChapterLayout.Layout layout = GuideChapterLayout.layout(labels, GuideScreenTest::modelWidth);
        GuideScreen guide = new GuideScreen();
        assertEquals(12, guide.buildControlsForTest(layout));
        String title = lang("en_us").get("chemical.lab_manual.title").getAsString();

        GuideScreen.Rect panel = guide.panelRectForTest();
        GuideScreen.Rect page = guide.pagePanelRectForTest();
        GuideScreen.Rect routes = guide.routesButtonRectForTest();
        GuideScreen.Rect advanced = guide.advancedButtonRectForTest();
        GuideScreen.Rect preview = guide.previewButtonRectForTest();
        GuideScreen.Rect close = guide.closeButtonRectForTest();
        GuideScreen.Rect next = guide.footerButtonRectForTest();
        GuideScreen.Rect hint = guide.glossaryHintRectForTest();

        assertEquals(panel.right() - 8, close.right(),
                "Close stays anchored 8 px from the panel's right edge");
        assertEquals(panel.right() - 8, routes.right(),
                "Routes stays anchored 8 px from the panel's right edge");
        assertTrue(advanced.right() < routes.x(), "Details must not overlap Routes");
        assertTrue(preview.right() < close.x(), "Preview must not overlap Close");
        assertTrue(routes.x() > panel.x() + 10 + modelWidth(title),
                "the title-row buttons must clear the title text");
        assertTrue(routes.x() >= page.x(), "title-row buttons move with the widened panel");
        assertTrue(advanced.x() >= page.x());
        assertTrue(next.right() < preview.x(), "Next must stay clear of Preview");
        assertTrue(preview.bottom() <= hint.y(), "the footer must stay above the glossary strip");
        assertTrue(hint.right() <= panel.right() - 8, "the glossary strip must stay inside the panel");
    }
}
