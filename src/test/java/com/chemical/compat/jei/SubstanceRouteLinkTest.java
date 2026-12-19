package com.chemical.compat.jei;

import com.chemical.reaction.Reaction;
import com.chemical.reaction.route.RouteBrowser;
import com.chemical.reaction.route.RouteEvidence;
import com.chemical.reaction.route.RouteSearch;
import com.chemical.reaction.route.RouteTestSupport;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V16 pure-Java content of the candidate-route entry shown on a substance JEI
 * page (the page itself is covered by the client walkthrough, not JUnit).
 */
class SubstanceRouteLinkTest
{
    private static RouteSearch.Result result(RouteSearch.EvidenceResolver resolver)
    {
        Reaction step = RouteTestSupport.reaction("rs_sl_step", "rs_sl_a", "rs_sl_t",
                List.of("REACTOR"), 20.0, 200.0);
        RouteBrowser browser = RouteBrowser.of(List.of(step));
        RouteSearch search = resolver == null
                ? RouteSearch.of(browser) : RouteSearch.of(browser, resolver);
        return search.search(RouteTestSupport.satisfiedQuery("rs_sl_t"));
    }

    @Test
    void lineNamesCandidateCountBestRouteScoreAndEvidence()
    {
        String line = SubstanceRouteLink.line(result(null));
        assertTrue(line.contains("routes: 1 candidate(s), best rs_sl_step -> rs_sl_t"), line);
        assertTrue(line.contains("[score=90.00, evidence=ESTIMATED]"), line);
    }

    @Test
    void unknownEvidenceIsShownAsUnknownAndNeverUpgraded()
    {
        String line = SubstanceRouteLink.line(result(step -> RouteEvidence.UNKNOWN));
        assertTrue(line.contains("evidence=UNKNOWN"), line);
        assertFalse(line.contains("LITERATURE"), line);
        assertFalse(line.contains("DATA_SUPPORTED"), line);
        assertFalse(line.contains("ESTIMATED"), line);
    }

    @Test
    void missingOrEmptySearchResultUsesTheNoneEntry()
    {
        assertEquals(SubstanceRouteLink.NONE, SubstanceRouteLink.line(null));
        Reaction step = RouteTestSupport.reaction("rs_sl_step", "rs_sl_a", "rs_sl_t",
                List.of("REACTOR"), 20.0, 200.0);
        RouteSearch search = RouteSearch.of(RouteBrowser.of(List.of(step)));
        RouteSearch.Result missing = search.search(RouteTestSupport.satisfiedQuery("rs_sl_missing"));
        assertEquals(SubstanceRouteLink.NONE, SubstanceRouteLink.line(missing));
        assertTrue(SubstanceRouteLink.NONE.startsWith("routes:"));
    }

    @Test
    void commandHintPointsAtTheRouteSearchCommand()
    {
        assertTrue(SubstanceRouteLink.commandHint().contains("/chemical route search <target>"));
        assertFalse(SubstanceRouteLink.commandHint().isBlank());
    }

    @Test
    void pageLineKeepsCountScoreAndEvidenceAheadOfTheLongBestRouteChain()
    {
        String line = SubstanceRouteLink.pageLine(result(null));
        assertTrue(line.startsWith("routes: 1 candidate(s), score=90.00, evidence=ESTIMATED"), line);
        int score = line.indexOf("score=");
        int evidence = line.indexOf("evidence=");
        int best = line.indexOf("best: ");
        assertTrue(score >= 0 && evidence > score && best > evidence,
                "the JEI page order must be count/score/evidence, then the best-route chain: " + line);
        assertTrue(line.contains("rs_sl_step -> rs_sl_t"), line);
    }

    @Test
    void pageLineShowsUnknownEvidenceAndTheNoneEntry()
    {
        String line = SubstanceRouteLink.pageLine(result(step -> RouteEvidence.UNKNOWN));
        assertTrue(line.contains("evidence=UNKNOWN"), line);
        assertFalse(line.contains("ESTIMATED"), line);
        assertFalse(line.contains("DATA_SUPPORTED"), line);
        assertFalse(line.contains("LITERATURE"), line);
        assertEquals(SubstanceRouteLink.NONE, SubstanceRouteLink.pageLine(null));
    }

    @Test
    void pageSegmentsKeepsCountMetricsAndChainAsSeparateRows()
    {
        List<String> segments = SubstanceRouteLink.pageSegments(result(null));
        assertEquals(3, segments.size(), segments.toString());
        assertEquals("routes: 1 candidate(s)", segments.get(0));
        assertEquals("score=90.00, evidence=ESTIMATED", segments.get(1));
        assertEquals("best: rs_sl_step -> rs_sl_t", segments.get(2));
    }

    @Test
    void pageSegmentsShowsUnknownEvidenceAndTheNoneEntry()
    {
        List<String> segments =
                SubstanceRouteLink.pageSegments(result(step -> RouteEvidence.UNKNOWN));
        assertEquals(3, segments.size(), segments.toString());
        assertTrue(segments.get(1).startsWith("score="), segments.get(1));
        assertTrue(segments.get(1).contains(", evidence=UNKNOWN"), segments.get(1));
        assertTrue(segments.get(1).contains("evidence=UNKNOWN"), segments.get(1));
        assertFalse(segments.get(1).contains("ESTIMATED"), segments.get(1));
        assertFalse(segments.get(1).contains("DATA_SUPPORTED"), segments.get(1));
        assertFalse(segments.get(1).contains("LITERATURE"), segments.get(1));
        assertEquals(List.of(SubstanceRouteLink.NONE), SubstanceRouteLink.pageSegments(null));
    }
}
