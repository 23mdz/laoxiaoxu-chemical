package com.chemical.client;

import com.chemical.content.ContentPackGuide;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless tests for the schema 4 guide screen model: the guide-to-screen data
 * mapping, page navigation across chapter boundaries, the launcher selection
 * and fallback to the legacy {@link GuideScreen}, and the new screen's control
 * count. No running Minecraft client or level is required.
 */
class GuideBookViewTest
{
    private static ContentPackGuide.Page page(String title, String... lines)
    {
        return new ContentPackGuide.Page(title, List.of(lines));
    }

    private static ContentPackGuide.Chapter chapter(String title, ContentPackGuide.Page... pages)
    {
        return new ContentPackGuide.Chapter(title, List.of(pages));
    }

    private static ContentPackGuide guide(String id, ContentPackGuide.Chapter... chapters)
    {
        return new ContentPackGuide(id, 1, "chemical.guide.test.title", List.of(chapters));
    }

    private static ContentPackGuide twoChapterGuide()
    {
        return guide("guide_a",
                chapter("chemical.guide.test.c1",
                        page("chemical.guide.test.p1", "chemical.guide.test.l1",
                                "chemical.guide.test.l2"),
                        page("chemical.guide.test.p2", "chemical.guide.test.l3")),
                chapter("chemical.guide.test.c2",
                        page("chemical.guide.test.p3", "chemical.guide.test.l4")));
    }

    @Test
    void mapsGuideStructureAndTextKeys()
    {
        GuideBookView view = new GuideBookView(twoChapterGuide());

        assertEquals("guide_a", view.guideId());
        assertEquals(1, view.guideVersion());
        assertEquals("chemical.guide.test.title", view.titleKey());
        assertEquals(2, view.chapterCount());
        assertEquals(3, view.totalPages());
        assertEquals(2, view.pageCount(0));
        assertEquals(1, view.pageCount(1));
        assertEquals("chemical.guide.test.c1", view.chapterTitleKey(0));
        assertEquals("chemical.guide.test.c2", view.chapterTitleKey(1));
        assertEquals("chemical.guide.test.c1", view.currentChapterTitleKey());
        assertEquals("chemical.guide.test.p1", view.pageTitleKey(0, 0));
        assertEquals("chemical.guide.test.p1", view.currentPageTitleKey());
        assertEquals(List.of("chemical.guide.test.l1", "chemical.guide.test.l2"),
                view.currentLineKeys());
        assertEquals(0, view.chapterIndex());
        assertEquals(0, view.pageIndex());
    }

    @Test
    void pageNavigationCrossesChapterBoundariesAndStopsAtTheEnds()
    {
        GuideBookView view = new GuideBookView(twoChapterGuide());
        assertFalse(view.hasPreviousPage());
        assertTrue(view.hasNextPage());

        view.nextPage();
        assertEquals(0, view.chapterIndex());
        assertEquals(1, view.pageIndex());
        assertEquals("chemical.guide.test.p2", view.currentPageTitleKey());

        view.nextPage();
        assertEquals(1, view.chapterIndex());
        assertEquals(0, view.pageIndex());
        assertEquals("chemical.guide.test.p3", view.currentPageTitleKey());
        assertFalse(view.hasNextPage());
        assertTrue(view.hasPreviousPage());

        view.nextPage();
        assertEquals(1, view.chapterIndex(), "next at the last page is a no-op");
        assertEquals(0, view.pageIndex());

        view.previousPage();
        assertEquals(0, view.chapterIndex());
        assertEquals(1, view.pageIndex());
        assertEquals("chemical.guide.test.p2", view.currentPageTitleKey());

        view.previousPage();
        assertEquals(0, view.pageIndex());
        view.previousPage();
        assertEquals(0, view.pageIndex(), "previous at the first page is a no-op");
    }

    @Test
    void selectingAChapterResetsThePageAndRejectsOutOfRangeIndexes()
    {
        GuideBookView view = new GuideBookView(twoChapterGuide());
        view.nextPage();
        view.selectChapter(1);
        assertEquals(1, view.chapterIndex());
        assertEquals(0, view.pageIndex());
        assertEquals("chemical.guide.test.p3", view.currentPageTitleKey());

        view.selectPage(0);
        assertThrows(IllegalArgumentException.class, () -> view.selectPage(1));
        assertThrows(IllegalArgumentException.class, () -> view.selectPage(-1));
        assertThrows(IllegalArgumentException.class, () -> view.selectChapter(-1));
        assertThrows(IllegalArgumentException.class, () -> view.selectChapter(2));
        assertThrows(IllegalArgumentException.class, () -> new GuideBookView(null));
    }

    @Test
    void launcherPrefersTheBuiltInManualGuideAndFallsBackToUsableGuides()
    {
        ContentPackGuide other = guide("other_guide",
                chapter("chemical.guide.other.c",
                        page("chemical.guide.other.p", "chemical.guide.other.l")));
        ContentPackGuide manual = guide(GuideLauncher.MANUAL_GUIDE_ID,
                chapter("chemical.guide.chapter.1",
                        page("chemical.guide.page.1.1.title",
                                "chemical.guide.page.1.1.line.1")));

        assertEquals(manual, GuideLauncher.chooseGuide(List.of(other, manual)));
        assertEquals(other, GuideLauncher.chooseGuide(List.of(other)));
        assertEquals(manual, GuideLauncher.chooseGuide(List.of(manual, other)));
        assertNull(GuideLauncher.chooseGuide(List.of()));
        assertNull(GuideLauncher.chooseGuide(null));
    }

    @Test
    void screenUsesOneButtonPerChapterPlusPreviousNextClose()
    {
        ContentGuideScreen screen = new ContentGuideScreen(twoChapterGuide());
        assertEquals(2, screen.chapterCountForTest());
        assertEquals(2, screen.pageCountForTest(0));
        assertEquals(1, screen.pageCountForTest(1));
        assertEquals("chemical.guide.test.p1", screen.currentPageTitleKeyForTest());
        assertEquals(List.of("chemical.guide.test.l1", "chemical.guide.test.l2"),
                screen.currentLineKeysForTest());
        assertEquals(2 + 3, screen.buildControlsForTest(),
                "two chapter buttons + previous/next/close");
    }

    @Test
    void flatPageIndexMapsChaptersAndSelectFlatPageClamps()
    {
        GuideBookView view = new GuideBookView(twoChapterGuide());
        assertEquals(0, view.flatPageIndex());
        view.nextPage();
        assertEquals(1, view.flatPageIndex());
        view.nextPage();
        assertEquals(2, view.flatPageIndex());
        assertEquals(1, view.chapterIndex());
        assertEquals(0, view.pageIndex());

        view.selectFlatPage(1);
        assertEquals(0, view.chapterIndex());
        assertEquals(1, view.pageIndex());
        assertEquals(1, view.flatPageIndex());

        view.selectFlatPage(99);
        assertEquals(2, view.flatPageIndex(), "too large clamps to the last page");
        assertFalse(view.hasNextPage());
        view.selectFlatPage(-5);
        assertEquals(0, view.flatPageIndex(), "negative clamps to the first page");
    }

    @Test
    void screenRestoresTheSavedPageAndRecordsCompletion(@TempDir Path directory)
    {
        Path file = directory.resolve(GuideProgressStore.FILE_NAME);
        GuideProgressStore store = GuideProgressStore.load(file);
        assertTrue(store.put("guide_a", 1, new GuideProgressStore.Entry(1, false, false)));

        ContentGuideScreen screen = new ContentGuideScreen(twoChapterGuide(), store);
        screen.restoreProgress();
        assertEquals("chemical.guide.test.p2", screen.currentPageTitleKeyForTest());
        assertFalse(store.entry("guide_a", 1).completed());
        assertFalse(store.entry("guide_a", 1).skipped());

        screen.turnPage(1);
        GuideProgressStore.Entry reached = store.entry("guide_a", 1);
        assertEquals(2, reached.lastPage());
        assertTrue(reached.completed(), "reaching the last page marks the guide completed");
        assertFalse(reached.skipped());

        screen.closeProgress();
        GuideProgressStore.Entry closed = GuideProgressStore.load(file).entry("guide_a", 1);
        assertEquals(2, closed.lastPage());
        assertTrue(closed.completed());
        assertFalse(closed.skipped());

        ContentGuideScreen reopened = new ContentGuideScreen(twoChapterGuide(), store);
        reopened.restoreProgress();
        assertEquals("chemical.guide.test.p3", reopened.currentPageTitleKeyForTest());
    }

    @Test
    void closingBeforeTheLastPageMarksTheGuideSkipped(@TempDir Path directory)
    {
        Path file = directory.resolve(GuideProgressStore.FILE_NAME);
        GuideProgressStore store = GuideProgressStore.load(file);
        ContentGuideScreen screen = new ContentGuideScreen(twoChapterGuide(), store);
        screen.restoreProgress();
        screen.turnPage(1);
        screen.closeProgress();

        GuideProgressStore.Entry entry = GuideProgressStore.load(file).entry("guide_a", 1);
        assertEquals(1, entry.lastPage());
        assertFalse(entry.completed());
        assertTrue(entry.skipped(), "closing early is the skip signal without a Skip button");

        ContentGuideScreen reopened = new ContentGuideScreen(twoChapterGuide(), store);
        reopened.restoreProgress();
        assertEquals("chemical.guide.test.p2", reopened.currentPageTitleKeyForTest());
        reopened.turnPage(1);
        GuideProgressStore.Entry done = GuideProgressStore.load(file).entry("guide_a", 1);
        assertEquals(2, done.lastPage());
        assertTrue(done.completed());
        assertFalse(done.skipped(), "finishing clears the earlier skip");

        reopened.turnPage(-1);
        reopened.closeProgress();
        GuideProgressStore.Entry afterBack = GuideProgressStore.load(file).entry("guide_a", 1);
        assertEquals(1, afterBack.lastPage());
        assertTrue(afterBack.completed(), "completed stays true after navigating back");
        assertFalse(afterBack.skipped());
    }

    @Test
    void unknownGuideVersionStartsAtTheFirstPage(@TempDir Path directory)
    {
        GuideProgressStore store = GuideProgressStore.load(
                directory.resolve(GuideProgressStore.FILE_NAME));
        assertTrue(store.put("guide_a", 2, new GuideProgressStore.Entry(2, true, false)));

        ContentGuideScreen screen = new ContentGuideScreen(twoChapterGuide(), store);
        screen.restoreProgress();
        assertEquals("chemical.guide.test.p1", screen.currentPageTitleKeyForTest());
        assertFalse(store.entry("guide_a", 1).completed(),
                "another version's state is not applied");
    }

    @Test
    void outOfRangeSavedPageClampsToTheLastPage(@TempDir Path directory)
    {
        GuideProgressStore store = GuideProgressStore.load(
                directory.resolve(GuideProgressStore.FILE_NAME));
        assertTrue(store.put("guide_a", 1, new GuideProgressStore.Entry(42, false, false)));

        ContentGuideScreen screen = new ContentGuideScreen(twoChapterGuide(), store);
        screen.restoreProgress();
        assertEquals("chemical.guide.test.p3", screen.currentPageTitleKeyForTest());
        assertTrue(store.entry("guide_a", 1).completed(),
                "the clamped page is the last page");
    }

    @Test
    void damagedProgressFileDoesNotStopTheGuideOrOverwriteTheFile(@TempDir Path directory) throws Exception
    {
        Path file = directory.resolve(GuideProgressStore.FILE_NAME);
        String broken = "{broken";
        Files.writeString(file, broken, StandardCharsets.UTF_8);
        GuideProgressStore store = GuideProgressStore.load(file);

        ContentGuideScreen screen = new ContentGuideScreen(twoChapterGuide(), store);
        screen.restoreProgress();
        assertEquals("chemical.guide.test.p1", screen.currentPageTitleKeyForTest());
        screen.turnPage(1);
        assertEquals("chemical.guide.test.p2", screen.currentPageTitleKeyForTest());
        screen.closeProgress();
        assertEquals(broken, Files.readString(file, StandardCharsets.UTF_8),
                "a damaged progress file is left untouched");
    }
}
