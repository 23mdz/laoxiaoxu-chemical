package com.chemical.compat.jei;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * V21.1: pure-Java layout and wrapping of the 176 px-wide substance information
 * page.
 *
 * <p>V16 appended the candidate-route line after the uses line on a 132 px
 * page, where the line was cut at the page width. V21.1 front-loads the route
 * count/score/evidence ({@link SubstanceRouteLink#pageLine}) and wraps the
 * route row, so the row never collides with the page bottom and its numbers
 * are always visible. The page grows 132 -> 162 px to hold up to
 * {@link #ROUTE_MAX_LINES} wrapped route lines. Kept Minecraft-free so JUnit
 * can assert the geometry and the wrap without a font.</p>
 */
public final class SubstancePageLayout
{
    /** Standard JEI page width (unchanged). */
    public static final int WIDTH = 176;
    /** V21.1: 132 -> 162 so the wrapped candidate-route row (up to four lines) fits. */
    public static final int HEIGHT = 162;
    /** Vertical step between text rows. */
    public static final int LINE = 10;
    /** Height of one 9 px font glyph. */
    public static final int TEXT_HEIGHT = 9;
    /** Page side margin. */
    public static final int LEFT = 4;
    /** Top of the first text row. */
    public static final int TEXT_TOP = 4;
    /** Usable text width (the page clips single lines to this width). */
    public static final int INNER_WIDTH = WIDTH - 2 * LEFT;
    /** Effects wrap as before, at most three lines. */
    public static final int EFFECT_MAX_LINES = 3;
    /** V21.1: the wrapped route row shows at most four lines. */
    public static final int ROUTE_MAX_LINES = 4;
    /** The state row never sits above this y (keeps the effects block compact). */
    public static final int MIN_STATE_Y = 58;
    /** Empty pixels kept between the last text row and the page bottom. */
    public static final int BOTTOM_MARGIN = 2;

    private SubstancePageLayout()
    {
    }

    /**
     * Vertical positions of every row for the given wrap outcome.
     *
     * @param effectLines number of wrapped effects lines (0..{@link #EFFECT_MAX_LINES})
     * @param hasFlags    whether the substance has a flags row
     * @param routeLines  number of wrapped route lines (0..{@link #ROUTE_MAX_LINES})
     */
    public record Rows(int titleY, int commonY, int hazardClassY, int levelsY, int effectsY,
                       int stateY, int physicalY, int flagsY, int usesY, int routesY,
                       int routeLines, int textBottom)
    {
        /** True when the last text row stays inside the page with the bottom margin. */
        public boolean fits()
        {
            return textBottom <= HEIGHT - BOTTOM_MARGIN;
        }
    }

    /** Rows of the page; {@code flagsY == -1} when there is no flags row. */
    public static Rows plan(int effectLines, boolean hasFlags, int routeLines)
    {
        int effects = Math.max(0, Math.min(EFFECT_MAX_LINES, effectLines));
        int routes = Math.max(0, Math.min(ROUTE_MAX_LINES, routeLines));
        int y = TEXT_TOP;
        int titleY = y;
        y += LINE + 1;
        int commonY = y;
        y += LINE + 1;
        int hazardClassY = y;
        y += LINE + 1;
        int levelsY = y;
        y += LINE + 1;
        int effectsY = y;
        y += effects * LINE;
        y = Math.max(y, MIN_STATE_Y);
        int stateY = y;
        y += LINE;
        int physicalY = y;
        y += LINE;
        int flagsY = hasFlags ? y : -1;
        if (hasFlags) y += LINE;
        int usesY = y;
        y += LINE;
        int routesY = y;
        y += routes * LINE;
        int lastTextTop = routes > 0 ? routesY + (routes - 1) * LINE : usesY;
        return new Rows(titleY, commonY, hazardClassY, levelsY, effectsY, stateY, physicalY,
                flagsY, usesY, routesY, routes, lastTextTop + TEXT_HEIGHT);
    }

    /**
     * Greedy character wrap using the caller's width measure (the real
     * {@code Font} in the client, a fixed model in JUnit): each line is the
     * longest prefix whose measured width is at most {@code maxWidth}, then the
     * next line starts after leading whitespace, up to {@code maxLines} lines.
     */
    public static List<String> wrap(String text, int maxWidth,
                                    ToIntFunction<String> widthOf, int maxLines)
    {
        List<String> lines = new ArrayList<>();
        String rest = text == null ? "" : text;
        while (lines.size() < maxLines && !rest.isEmpty())
        {
            int end = 0;
            while (end < rest.length())
            {
                int next = end + Character.charCount(rest.codePointAt(end));
                if (widthOf.applyAsInt(rest.substring(0, next)) > maxWidth) break;
                end = next;
            }
            if (end == 0) break; // even the first glyph is wider than the page
            lines.add(rest.substring(0, end));
            rest = rest.substring(end).stripLeading();
        }
        return lines;
    }
}
