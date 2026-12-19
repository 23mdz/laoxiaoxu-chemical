package com.chemical.client;

import java.util.List;
import java.util.function.ToIntFunction;

/**
 * V21.1: pure-Java layout of the manual's left chapter column.
 *
 * <p>The vanilla {@code Button} draws a label centered and starts scrolling it
 * once it is wider than the button minus 4 px (2 px padding each side). The
 * legacy 84 px buttons fit the short Chinese labels, but English labels such
 * as {@code "Lesson 4: Apparatus Families"} (and the active {@code "> "}
 * prefix) were wider and got clipped. The column now grows to the longest
 * translated label of the current language; the 206 px page panel and the
 * panel height stay unchanged, only the panel gets wider.</p>
 *
 * <p>Label widths are supplied by the caller (the real {@code Font} in the
 * client, a fixed model in JUnit), so this class stays Minecraft-free and the
 * layout can be asserted headless.</p>
 */
public final class GuideChapterLayout
{
    /** Legacy (pre-V21.1) chapter column width; short labels still use it. */
    public static final int COLUMN_MIN_WIDTH = 92;
    /** Panel margin before the chapter column. */
    public static final int COLUMN_LEFT = 8;
    /** Buttons start 2 px inside the column and leave 6 px on its right side. */
    public static final int BUTTON_WIDTH_INSET = 8;
    /** {@code AbstractButton} reserves 2 px of text padding on each side. */
    public static final int TEXT_PADDING = 2;
    /** Extra room so a measured label never touches the scroll threshold. */
    public static final int LABEL_SLACK = 2;
    /** Gap between the chapter column and the page panel. */
    public static final int COLUMN_PAGE_GAP = 6;
    /** Page panel width; V21.1 keeps it at 206 so the page diagrams keep their geometry. */
    public static final int PAGE_WIDTH = 206;
    /** Panel margin after the page panel. */
    public static final int PANEL_RIGHT = 8;

    private GuideChapterLayout()
    {
    }

    /**
     * Resolved geometry of one manual panel.
     *
     * @param columnWidth  width of the left chapter column background
     * @param buttonWidth  width of every chapter/Ponder button
     * @param pagePanelX   page panel x relative to the panel left edge
     * @param pageWidth    page panel width (kept at {@link #PAGE_WIDTH})
     * @param panelWidth   total panel width
     */
    public record Layout(int columnWidth, int buttonWidth, int pagePanelX, int pageWidth,
                         int panelWidth)
    {
    }

    /**
     * Layout for the given button labels. {@code labels} must include the
     * active-chapter {@code "> "} prefix for every chapter that can be
     * selected, so the column reserves room for the widest state.
     */
    public static Layout layout(List<String> labels, ToIntFunction<String> widthOf)
    {
        int widest = 0;
        for (String label : labels)
            widest = Math.max(widest, widthOf.applyAsInt(label));
        int columnWidth = Math.max(COLUMN_MIN_WIDTH,
                widest + BUTTON_WIDTH_INSET + 2 * TEXT_PADDING + LABEL_SLACK);
        int buttonWidth = columnWidth - BUTTON_WIDTH_INSET;
        int pagePanelX = COLUMN_LEFT + columnWidth + COLUMN_PAGE_GAP;
        int panelWidth = pagePanelX + PAGE_WIDTH + PANEL_RIGHT;
        return new Layout(columnWidth, buttonWidth, pagePanelX, PAGE_WIDTH, panelWidth);
    }

    /** Width available to a button label before the vanilla text starts to scroll. */
    public static int labelWidth(int buttonWidth)
    {
        return buttonWidth - 2 * TEXT_PADDING;
    }

    /** The pre-V21.1 fixed layout (92 px column, 320 px panel), kept for headless construction. */
    public static Layout legacyLayout()
    {
        return layout(List.of(), label -> 0);
    }
}
