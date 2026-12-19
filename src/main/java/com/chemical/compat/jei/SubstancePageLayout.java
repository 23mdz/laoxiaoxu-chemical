package com.chemical.compat.jei;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;

/**
 * V21.1/V21.3: pure-Java layout and wrapping of the substance information
 * page.
 *
 * <p>V16 appended the candidate-route line after the uses line on a 132 px
 * page, where the line was cut at the page width. V21.1 front-loads the route
 * count/score/evidence ({@link SubstanceRouteLink#pageLine}) and wraps the
 * route row, so the row never collides with the page bottom and its numbers
 * are always visible. The page grew 132 -> 162 px for that row.</p>
 *
 * <p>V21.3 fixes the two V21.1 leftover defects. The page widens 176 -> 212 px
 * so {@code score=37.50, evidence=DATA_SUPPORTED} (202 px with the real
 * Minecraft font) fits one line instead of being split after {@code score=37.};
 * the route block is segmented (count / metrics / chain) and wrapped at token
 * boundaries. The fixed {@code ROUTE_MAX_LINES=4} silent cut is gone: the page
 * fits as many route lines as its rows allow ({@link #routeCapacity}) and a
 * chain that still does not fit is shortened with an explicit head/tail
 * ellipsis that keeps the end of the chain. Kept Minecraft-free so JUnit can
 * assert the geometry and the wrap without a font.</p>
 */
public final class SubstancePageLayout
{
    /** V21.3: 176 -> 212 so the score/evidence row (202 px) fits one line. */
    public static final int WIDTH = 212;
    /** V21.1: 132 -> 162 so the wrapped candidate-route row fits. */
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
     * @param routeLines  number of wrapped route lines; V21.3 no longer clamps
     *                    this, so {@link Rows#fits()} reports an overflow honestly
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
        int routes = Math.max(0, routeLines);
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
     * V21.3: how many route lines fit below the effects/flags/uses rows for
     * this substance. Replaces the fixed four-line constant: a page with one
     * effect line and a flags row has six route lines, the worst case (three
     * effect lines and a flags row) four.
     */
    public static int routeCapacity(int effectLines, boolean hasFlags)
    {
        int routesY = plan(effectLines, hasFlags, 0).routesY();
        int room = HEIGHT - BOTTOM_MARGIN - TEXT_HEIGHT - routesY;
        return room < 0 ? 0 : room / LINE + 1;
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

    /**
     * V21.3 token-aware wrap used for the route rows: lines break between
     * tokens, never inside them, and {@code ->} stays at the end of the
     * previous token so no line begins with an arrow. There is no line cap;
     * callers bound the result with {@link #routeLines}. A single token wider
     * than the page is hard-split only as a last resort.
     */
    public static List<String> wrapTokens(String text, int maxWidth,
                                          ToIntFunction<String> widthOf)
    {
        List<String> lines = new ArrayList<>();
        if (text == null || text.isBlank()) return lines;
        List<String> units = new ArrayList<>();
        for (String token : text.trim().split("\\s+"))
        {
            if (token.equals("->") && !units.isEmpty())
                units.set(units.size() - 1, units.get(units.size() - 1) + " ->");
            else
                units.add(token);
        }
        String current = "";
        for (String unit : units)
        {
            if (widthOf.applyAsInt(unit) > maxWidth)
            {
                if (!current.isEmpty())
                {
                    lines.add(current);
                    current = "";
                }
                List<String> pieces = splitToken(unit, maxWidth, widthOf);
                for (int index = 0; index < pieces.size() - 1; index++)
                    lines.add(pieces.get(index));
                if (!pieces.isEmpty()) current = pieces.get(pieces.size() - 1);
                continue;
            }
            if (current.isEmpty())
            {
                current = unit;
                continue;
            }
            String candidate = current + " " + unit;
            if (widthOf.applyAsInt(candidate) <= maxWidth)
            {
                current = candidate;
                continue;
            }
            lines.add(current);
            current = unit;
        }
        if (!current.isEmpty()) lines.add(current);
        return lines;
    }

    /** Last-resort split of one over-wide token so no line leaves the page. */
    private static List<String> splitToken(String token, int maxWidth,
                                           ToIntFunction<String> widthOf)
    {
        List<String> pieces = new ArrayList<>();
        String rest = token;
        while (!rest.isEmpty())
        {
            int end = 0;
            while (end < rest.length())
            {
                int next = end + Character.charCount(rest.codePointAt(end));
                if (widthOf.applyAsInt(rest.substring(0, next)) > maxWidth) break;
                end = next;
            }
            if (end == 0) break; // even the first glyph is wider than the page
            pieces.add(rest.substring(0, end));
            rest = rest.substring(end);
        }
        return pieces;
    }

    /**
     * V21.3 route block for one substance page.
     *
     * <p>{@code segments} is {@link SubstanceRouteLink#pageSegments}: either a
     * single {@link SubstanceRouteLink#NONE} row or the count, the
     * score/evidence metrics and the {@code best:} chain. The count and metrics
     * rows are always kept intact (they fit one line at the V21.3 width); the
     * chain gets the remaining lines. When the full chain does not fit, the
     * middle is elided explicitly, preferring
     * {@code head -> ... -> tail (N steps)} and falling back to
     * {@code ... -> tail} so the chain end is never lost. The result has at
     * most {@code capacity} lines, each no wider than {@link #INNER_WIDTH}.</p>
     */
    public static List<String> routeLines(List<String> segments, int capacity,
                                          ToIntFunction<String> widthOf)
    {
        List<String> lines = new ArrayList<>();
        if (segments == null || segments.isEmpty() || capacity <= 0) return lines;
        if (segments.size() < 3)
        {
            for (String line : wrapTokens(segments.get(0), INNER_WIDTH, widthOf))
                if (lines.size() < capacity) lines.add(line);
            return lines;
        }
        for (String line : wrapTokens(segments.get(0), INNER_WIDTH, widthOf))
            if (lines.size() < capacity) lines.add(line);
        for (String line : wrapTokens(segments.get(1), INNER_WIDTH, widthOf))
            if (lines.size() < capacity) lines.add(line);
        int remaining = capacity - lines.size();
        if (remaining <= 0) return lines;
        lines.addAll(fitChain(segments.get(2), remaining, widthOf));
        return lines;
    }

    /** Fits the chain rows into {@code maxLines}, keeping the chain end. */
    private static List<String> fitChain(String text, int maxLines,
                                         ToIntFunction<String> widthOf)
    {
        if (text == null || text.isBlank() || maxLines <= 0) return List.of();
        List<String> full = wrapTokens(text, INNER_WIDTH, widthOf);
        if (full.size() <= maxLines) return full;
        String chain = text.startsWith("best: ") ? text.substring("best: ".length()) : text;
        String[] parts = chain.split(" -> ");
        if (parts.length >= 2)
        {
            String head = parts[0];
            String tail = parts[parts.length - 1];
            int steps = Math.max(1, parts.length / 2);
            for (String candidate : List.of(
                    "best: " + head + " -> ... -> " + tail + " (" + steps + " steps)",
                    "best: ... -> " + tail + " (" + steps + " steps)",
                    "best: ... -> " + tail,
                    "... -> " + tail))
            {
                List<String> wrapped = wrapTokens(candidate, INNER_WIDTH, widthOf);
                if (wrapped.size() <= maxLines) return wrapped;
            }
            List<String> tailLines = wrapTokens("... " + tail, INNER_WIDTH, widthOf);
            if (tailLines.size() <= maxLines) return tailLines;
            return new ArrayList<>(tailLines.subList(tailLines.size() - maxLines, tailLines.size()));
        }
        return new ArrayList<>(full.subList(full.size() - maxLines, full.size()));
    }
}
