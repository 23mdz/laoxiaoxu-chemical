package com.chemical.compat.jei;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V21.1: the substance page now wraps the candidate-route row (V16 drew one
 * clipped line on a 132 px page). The page geometry must keep every row,
 * including the wrapped route row, inside the page.
 */
class SubstancePageLayoutTest
{
    /** Deterministic stand-in for the font: 6 px per ASCII character. */
    private static int sixPixelsPerChar(String text)
    {
        return text.length() * 6;
    }

    private static final String ROUTE_LINE =
            "routes: 10 candidate(s), score=40.00, evidence=DATA_SUPPORTED; best: "
                    + "hydrogen_peroxide_decomposition -> water, oxygen -> sucrose_hydrolysis -> "
                    + "glucose, fructose -> fermentation -> ethanol, carbon_dioxide -> "
                    + "acetylation_anhydride -> ethyl_acetate, acetic_acid";

    @Test
    void everyWorstCaseRowFitsInsideThePage()
    {
        for (int effects = 0; effects <= SubstancePageLayout.EFFECT_MAX_LINES; effects++)
        {
            for (boolean flags : new boolean[] {false, true})
            {
                for (int routes = 0; routes <= SubstancePageLayout.ROUTE_MAX_LINES; routes++)
                {
                    SubstancePageLayout.Rows rows =
                            SubstancePageLayout.plan(effects, flags, routes);
                    String label = "effects=" + effects + " flags=" + flags + " routes=" + routes;
                    assertTrue(rows.fits(), "rows leave the page: " + label);
                    assertTrue(rows.textBottom()
                                    <= SubstancePageLayout.HEIGHT - SubstancePageLayout.BOTTOM_MARGIN,
                            "missing bottom margin: " + label);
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
        assertEquals(176, SubstancePageLayout.WIDTH);
        assertEquals(168, SubstancePageLayout.INNER_WIDTH);
        assertTrue(SubstancePageLayout.HEIGHT >= 160,
                "the wrapped route row needs more than the old 132 px page");
        SubstancePageLayout.Rows worst = SubstancePageLayout.plan(
                SubstancePageLayout.EFFECT_MAX_LINES, true, SubstancePageLayout.ROUTE_MAX_LINES);
        assertTrue(worst.routesY() + (worst.routeLines() - 1) * SubstancePageLayout.LINE
                        + SubstancePageLayout.TEXT_HEIGHT > 132,
                "the legacy page height would cut the last route line");
        assertTrue(worst.fits());
    }

    @Test
    void wrapTakesTheLongestFittingPrefixAndCapsTheLineCount()
    {
        List<String> lines = SubstancePageLayout.wrap(ROUTE_LINE, SubstancePageLayout.INNER_WIDTH,
                SubstancePageLayoutTest::sixPixelsPerChar, SubstancePageLayout.ROUTE_MAX_LINES);
        assertEquals(SubstancePageLayout.ROUTE_MAX_LINES, lines.size());
        for (String line : lines)
            assertTrue(sixPixelsPerChar(line) <= SubstancePageLayout.INNER_WIDTH,
                    "line exceeds the page: " + line);
        assertEquals(SubstancePageLayout.INNER_WIDTH / 6, lines.get(0).length(),
                "the first line must be the longest prefix that fits");
        assertTrue(lines.get(0).startsWith("routes: "), lines.get(0));

        String numericPart = String.join("", lines.subList(0, 3)).replace(" ", "");
        assertTrue(numericPart.contains("score=40.00"),
                "score must be visible before the best-route chain: " + lines);
        assertTrue(numericPart.contains("evidence=DATA_SUPPORTED"),
                "evidence must be visible before the best-route chain: " + lines);
        assertTrue(String.join("", lines).replace(" ", "").contains("best:"),
                "the best-route entry must still start inside the wrapped row");
        assertFalse(lines.get(3).isBlank());
    }

    @Test
    void shortTextStaysOnOneLineAndTheLineCapIsHonoured()
    {
        List<String> none = SubstancePageLayout.wrap(SubstanceRouteLink.NONE,
                SubstancePageLayout.INNER_WIDTH, SubstancePageLayoutTest::sixPixelsPerChar, 4);
        assertEquals(List.of(SubstanceRouteLink.NONE), none);

        List<String> capped = SubstancePageLayout.wrap(ROUTE_LINE,
                SubstancePageLayout.INNER_WIDTH, SubstancePageLayoutTest::sixPixelsPerChar, 1);
        assertEquals(1, capped.size());
        assertTrue(capped.get(0).startsWith("routes: 10 candidate(s)"), capped.get(0));
    }
}
