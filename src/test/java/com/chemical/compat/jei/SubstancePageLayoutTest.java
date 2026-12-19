package com.chemical.compat.jei;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V21.1/V21.3: the substance page wraps the candidate-route row. V21.3 fixes
 * the greedy wrap that split {@code score=37.50} into {@code score=37.} /
 * {@code 50,} and replaces the four-line silent cut with a bounded,
 * tail-preserving route block. The page geometry must keep every row inside
 * the page.
 */
class SubstancePageLayoutTest
{
    /** Deterministic stand-in for the font: 6 px per ASCII character. */
    private static int sixPixelsPerChar(String text)
    {
        return text.length() * 6;
    }

    /**
     * V21.3: the real Minecraft ASCII advance widths (assets/minecraft/
     * textures/font/ascii.png), so the layout is checked at the width the
     * client font really uses. Every other ASCII character advances 6 px.
     */
    private static int mcAsciiWidth(String text)
    {
        int width = 0;
        for (int index = 0; index < text.length(); index++)
        {
            char c = text.charAt(index);
            if ("!',.:;i|".indexOf(c) >= 0) width += 2;
            else if (c == '`' || c == 'l') width += 3;
            else if (c == ' ' || "\"()*I[]t{}".indexOf(c) >= 0) width += 4;
            else if ("<>fk".indexOf(c) >= 0) width += 5;
            else if (c == '@' || c == '~') width += 7;
            else width += 6;
        }
        return width;
    }

    private static final String EFFECTS_LINE =
            "effects: narcotic (estimated), irritant (estimated), corrosive (estimated)";

    /** The Diethyl Ether chain visible in the V21.2 client screenshots. */
    private static final String CHAIN =
            "hydrogen_peroxide_decomposition -> water, oxygen -> sucrose_hydrolysis -> "
                    + "glucose, fructose -> fermentation -> ethanol, carbon_dioxide -> "
                    + "acetylation_anhydride -> ethyl_acetate, acetic_acid";

    private static List<String> longRouteSegments()
    {
        return List.of("routes: 3 candidate(s)",
                "score=37.50, evidence=DATA_SUPPORTED",
                "best: " + CHAIN);
    }

    @Test
    void everyWorstCaseRowFitsInsideThePage()
    {
        for (int effects = 0; effects <= SubstancePageLayout.EFFECT_MAX_LINES; effects++)
        {
            for (boolean flags : new boolean[] {false, true})
            {
                int capacity = SubstancePageLayout.routeCapacity(effects, flags);
                assertTrue(capacity >= 4, "the route block lost its minimum room: " + capacity);
                for (int routes = 0; routes <= capacity + 1; routes++)
                {
                    SubstancePageLayout.Rows rows =
                            SubstancePageLayout.plan(effects, flags, routes);
                    String label = "effects=" + effects + " flags=" + flags + " routes=" + routes;
                    assertEquals(routes <= capacity, rows.fits(),
                            "fits() must report an overflow honestly: " + label);
                    if (rows.fits())
                    {
                        assertTrue(rows.textBottom()
                                        <= SubstancePageLayout.HEIGHT - SubstancePageLayout.BOTTOM_MARGIN,
                                "missing bottom margin: " + label);
                    }
                    assertEquals(routes, rows.routeLines(), label);
                    assertTrue(rows.commonY() > rows.titleY(), label);
                    assertTrue(rows.hazardClassY() > rows.commonY(), label);
                    assertTrue(rows.levelsY() > rows.hazardClassY(), label);
                    assertTrue(rows.effectsY() > rows.levelsY(), label);
                    assertTrue(rows.stateY() >= rows.effectsY(), label);
                    assertTrue(rows.physicalY() > rows.stateY(), label);
                    assertEquals(flags ? rows.physicalY() + SubstancePageLayout.LINE : -1,
                            rows.flagsY(), label);
                    assertTrue(rows.usesY() > rows.physicalY(), label);
                    assertTrue(rows.routesY() > rows.usesY(), label);
                }
            }
        }
    }

    @Test
    void pageIsTallerThanTheLegacy132PageSoTheRouteRowIsNotCut()
    {
        assertEquals(212, SubstancePageLayout.WIDTH);
        assertEquals(204, SubstancePageLayout.INNER_WIDTH);
        assertTrue(SubstancePageLayout.HEIGHT >= 160,
                "the wrapped route row needs more than the old 132 px page");
        int capacity = SubstancePageLayout.routeCapacity(
                SubstancePageLayout.EFFECT_MAX_LINES, true);
        SubstancePageLayout.Rows worst = SubstancePageLayout.plan(
                SubstancePageLayout.EFFECT_MAX_LINES, true, capacity);
        assertTrue(worst.routesY() + (worst.routeLines() - 1) * SubstancePageLayout.LINE
                        + SubstancePageLayout.TEXT_HEIGHT > 132,
                "the legacy page height would cut the last route line");
        assertTrue(worst.fits());
    }

    @Test
    void pageWidthFitsTheMetricsRowWithoutSplittingIt()
    {
        assertEquals(212, SubstancePageLayout.WIDTH);
        assertEquals(204, SubstancePageLayout.INNER_WIDTH);
        String metrics = "score=37.50, evidence=DATA_SUPPORTED";
        assertEquals(202, mcAsciiWidth(metrics), "the measured Minecraft font width changed");
        assertTrue(mcAsciiWidth(metrics) <= SubstancePageLayout.INNER_WIDTH,
                "score and evidence need one row at the real font width");
        assertTrue(mcAsciiWidth("routes: 10 candidate(s)") <= SubstancePageLayout.INNER_WIDTH);
    }

    @Test
    void wrapTakesTheLongestFittingPrefixAndCapsTheLineCount()
    {
        // V21.3: the legacy greedy wrapper is only used for the effects row.
        List<String> lines = SubstancePageLayout.wrap(EFFECTS_LINE, SubstancePageLayout.INNER_WIDTH,
                SubstancePageLayoutTest::sixPixelsPerChar, 4);
        assertEquals(3, lines.size());
        assertTrue(lines.size() <= 4);
        for (String line : lines)
            assertTrue(sixPixelsPerChar(line) <= SubstancePageLayout.INNER_WIDTH,
                    "line exceeds the page: " + line);
        assertEquals(SubstancePageLayout.INNER_WIDTH / 6, lines.get(0).length(),
                "the first line must be the longest prefix that fits");
        assertTrue(lines.get(0).startsWith("effects: "), lines.get(0));
        assertEquals(1, SubstancePageLayout.wrap("short effects", SubstancePageLayout.INNER_WIDTH,
                SubstancePageLayoutTest::sixPixelsPerChar, 4).size());
    }

    @Test
    void shortTextStaysOnOneLineAndTheLineCapIsHonoured()
    {
        List<String> none = SubstancePageLayout.wrap(SubstanceRouteLink.NONE,
                SubstancePageLayout.INNER_WIDTH, SubstancePageLayoutTest::sixPixelsPerChar, 4);
        assertEquals(List.of(SubstanceRouteLink.NONE), none);

        List<String> capped = SubstancePageLayout.wrap(EFFECTS_LINE,
                SubstancePageLayout.INNER_WIDTH, SubstancePageLayoutTest::sixPixelsPerChar, 1);
        assertEquals(1, capped.size());
        assertTrue(capped.get(0).startsWith("effects: "), capped.get(0));
    }

    @Test
    void scoreAndEvidenceStayTogetherOnOneLine()
    {
        List<String> segments = List.of("routes: 3 candidate(s)",
                "score=37.50, evidence=DATA_SUPPORTED",
                "best: hydrogen_peroxide_decomposition -> water, oxygen");
        int capacity = SubstancePageLayout.routeCapacity(1, true);
        List<String> lines = SubstancePageLayout.routeLines(segments, capacity,
                SubstancePageLayoutTest::mcAsciiWidth);
        assertTrue(lines.size() <= capacity, lines.toString());
        assertTrue(lines.contains("score=37.50, evidence=DATA_SUPPORTED"),
                "score and evidence must share one intact row: " + lines);
        for (String line : lines)
        {
            assertTrue(mcAsciiWidth(line) <= SubstancePageLayout.INNER_WIDTH,
                    "line exceeds the page: " + line);
            assertFalse(line.equals("score=37."), "the score token was split: " + lines);
            assertFalse(line.startsWith("50,"), "the score token was split: " + lines);
            assertFalse(line.startsWith("->"), "an arrow must not start a line: " + line);
        }
        assertTrue(SubstancePageLayout.plan(1, true, lines.size()).fits());
    }

    @Test
    void longChainKeepsItsTailInsteadOfBeingCutSilently()
    {
        List<String> segments = longRouteSegments();
        for (int effects = 0; effects <= SubstancePageLayout.EFFECT_MAX_LINES; effects++)
        {
            for (boolean flags : new boolean[] {false, true})
            {
                int capacity = SubstancePageLayout.routeCapacity(effects, flags);
                List<String> lines = SubstancePageLayout.routeLines(segments, capacity,
                        SubstancePageLayoutTest::mcAsciiWidth);
                String label = "effects=" + effects + " flags=" + flags;
                assertTrue(lines.size() <= capacity, label + " lines=" + lines);
                assertTrue(SubstancePageLayout.plan(effects, flags, lines.size()).fits(), label);
                for (String line : lines)
                {
                    assertTrue(mcAsciiWidth(line) <= SubstancePageLayout.INNER_WIDTH,
                            label + " line exceeds the page: " + line);
                    assertFalse(line.startsWith("->"), label + " arrow starts a line: " + line);
                }
                String joined = String.join(" ", lines);
                assertTrue(joined.contains("score=37.50, evidence=DATA_SUPPORTED"),
                        label + " metrics split: " + lines);
                assertTrue(joined.contains("ethyl_acetate, acetic_acid"),
                        label + " chain tail lost: " + lines);
                assertTrue(joined.endsWith("acetic_acid") || joined.endsWith("steps)"),
                        label + " chain tail lost: " + lines);
                assertTrue(joined.contains("..."), label + " elision must be explicit: " + lines);
            }
        }
        // effects=1 + flags leaves six route lines: the head of the chain is kept too.
        List<String> roomy = SubstancePageLayout.routeLines(segments,
                SubstancePageLayout.routeCapacity(1, true),
                SubstancePageLayoutTest::mcAsciiWidth);
        String joined = String.join(" ", roomy);
        assertTrue(joined.contains("hydrogen_peroxide_decomposition"),
                "the roomy page should keep the chain head: " + roomy);
        assertTrue(joined.contains("(4 steps)"), "expected the step-count hint: " + roomy);
    }

    @Test
    void shortChainIsShownInFullWithoutEllipsis()
    {
        List<String> segments = List.of("routes: 1 candidate(s)",
                "score=90.00, evidence=ESTIMATED",
                "best: rs_sl_step -> rs_sl_t");
        List<String> lines = SubstancePageLayout.routeLines(segments,
                SubstancePageLayout.routeCapacity(0, false),
                SubstancePageLayoutTest::mcAsciiWidth);
        String joined = String.join(" ", lines);
        assertTrue(joined.contains("rs_sl_step -> rs_sl_t"), joined);
        assertTrue(joined.contains("score=90.00, evidence=ESTIMATED"), joined);
        assertFalse(joined.contains("..."), "a short chain must not be elided: " + joined);
    }

    @Test
    void noneEntryStaysOnOneLine()
    {
        List<String> lines = SubstancePageLayout.routeLines(
                List.of(SubstanceRouteLink.NONE), SubstancePageLayout.routeCapacity(0, false),
                SubstancePageLayoutTest::mcAsciiWidth);
        assertEquals(List.of(SubstanceRouteLink.NONE), lines);
    }

    @Test
    void planNeverSilentlyDropsRouteLinesBeyondThePage()
    {
        for (int effects = 0; effects <= SubstancePageLayout.EFFECT_MAX_LINES; effects++)
        {
            for (boolean flags : new boolean[] {false, true})
            {
                int capacity = SubstancePageLayout.routeCapacity(effects, flags);
                SubstancePageLayout.Rows overflow =
                        SubstancePageLayout.plan(effects, flags, capacity + 1);
                assertEquals(capacity + 1, overflow.routeLines(),
                        "plan must not clamp route lines any more");
                assertFalse(overflow.fits(), "overflow must be visible to the caller");
                assertTrue(SubstancePageLayout.plan(effects, flags, capacity).fits());
            }
        }
    }

    @Test
    void extremeChainStillFitsAndKeepsTheLastOutput()
    {
        StringBuilder chain = new StringBuilder("step_0 -> out_0");
        for (int step = 1; step < 40; step++)
            chain.append(" -> step_").append(step).append(" -> out_").append(step);
        List<String> segments = List.of("routes: 1 candidate(s)",
                "score=12.34, evidence=UNKNOWN", "best: " + chain);
        for (int effects = 0; effects <= SubstancePageLayout.EFFECT_MAX_LINES; effects++)
        {
            for (boolean flags : new boolean[] {false, true})
            {
                int capacity = SubstancePageLayout.routeCapacity(effects, flags);
                List<String> lines = SubstancePageLayout.routeLines(segments, capacity,
                        SubstancePageLayoutTest::mcAsciiWidth);
                assertTrue(lines.size() <= capacity, "effects=" + effects + " lines=" + lines);
                for (String line : lines)
                    assertTrue(mcAsciiWidth(line) <= SubstancePageLayout.INNER_WIDTH,
                            "line exceeds the page: " + line);
                String joined = String.join(" ", lines);
                assertTrue(joined.contains("out_39"),
                        "the final chain output must survive: " + lines);
                assertTrue(joined.endsWith("out_39") || joined.endsWith("steps)"),
                        "the final chain output must survive: " + lines);
                assertTrue(joined.contains("score=12.34, evidence=UNKNOWN"), joined);
            }
        }
    }
}
