package com.chemical.client;

import com.chemical.content.ContentPackGuide;

import java.util.List;

/**
 * Pure-Java data mapping and navigation for {@link ContentGuideScreen}.
 *
 * <p>The class imports no Minecraft type, so JUnit can assert the guide to
 * screen mapping (chapter/page counts, title and line keys, page flips across
 * chapter boundaries) without booting a client. The screen only draws what
 * this view exposes; it never mutates the guide data.</p>
 */
public final class GuideBookView
{
    private final ContentPackGuide guide;
    private int chapterIndex;
    private int pageIndex;

    public GuideBookView(ContentPackGuide guide)
    {
        if (guide == null) throw new IllegalArgumentException("guide is required");
        this.guide = guide;
    }

    public ContentPackGuide guide()
    {
        return guide;
    }

    public String guideId()
    {
        return guide.id();
    }

    public int guideVersion()
    {
        return guide.version();
    }

    public String titleKey()
    {
        return guide.titleKey();
    }

    public int chapterCount()
    {
        return guide.chapters().size();
    }

    public int chapterIndex()
    {
        return chapterIndex;
    }

    public int pageIndex()
    {
        return pageIndex;
    }

    public String chapterTitleKey(int chapter)
    {
        return guide.chapters().get(chapter).titleKey();
    }

    public int pageCount(int chapter)
    {
        return guide.chapters().get(chapter).pages().size();
    }

    public int pageCount()
    {
        return pageCount(chapterIndex);
    }

    public int totalPages()
    {
        int total = 0;
        for (ContentPackGuide.Chapter chapter : guide.chapters())
            total += chapter.pages().size();
        return total;
    }

    /**
     * Flat 0-based index of the current page across all chapters
     * (chapter-major order); this is the value persisted as {@code lastPage}.
     */
    public int flatPageIndex()
    {
        int index = pageIndex;
        for (int chapter = 0; chapter < chapterIndex; chapter++)
            index += pageCount(chapter);
        return index;
    }

    /**
     * Selects a page by its flat index across chapters. Out-of-range values
     * are clamped to the first/last page so a stale saved page always lands
     * inside the guide instead of failing to open it.
     */
    public void selectFlatPage(int index)
    {
        int total = totalPages();
        if (total == 0) return;
        int remaining = Math.max(0, Math.min(index, total - 1));
        for (int chapter = 0; chapter < chapterCount(); chapter++)
        {
            int count = pageCount(chapter);
            if (remaining < count)
            {
                chapterIndex = chapter;
                pageIndex = remaining;
                return;
            }
            remaining -= count;
        }
    }

    public String pageTitleKey(int chapter, int page)
    {
        return guide.chapters().get(chapter).pages().get(page).titleKey();
    }

    public String currentChapterTitleKey()
    {
        return chapterTitleKey(chapterIndex);
    }

    public String currentPageTitleKey()
    {
        return pageTitleKey(chapterIndex, pageIndex);
    }

    public List<String> currentLineKeys()
    {
        return guide.chapters().get(chapterIndex).pages().get(pageIndex).lineKeys();
    }

    public void selectChapter(int index)
    {
        if (index < 0 || index >= chapterCount())
            throw new IllegalArgumentException("chapter index out of range: " + index);
        chapterIndex = index;
        pageIndex = 0;
    }

    public void selectPage(int index)
    {
        if (index < 0 || index >= pageCount())
            throw new IllegalArgumentException("page index out of range: " + index);
        pageIndex = index;
    }

    public void nextPage()
    {
        if (pageIndex + 1 < pageCount())
        {
            pageIndex++;
            return;
        }
        if (chapterIndex + 1 < chapterCount())
        {
            chapterIndex++;
            pageIndex = 0;
        }
    }

    public void previousPage()
    {
        if (pageIndex > 0)
        {
            pageIndex--;
            return;
        }
        if (chapterIndex > 0)
        {
            chapterIndex--;
            pageIndex = pageCount(chapterIndex) - 1;
        }
    }

    public boolean hasPreviousPage()
    {
        return chapterIndex > 0 || pageIndex > 0;
    }

    public boolean hasNextPage()
    {
        return chapterIndex + 1 < chapterCount() || pageIndex + 1 < pageCount();
    }
}
