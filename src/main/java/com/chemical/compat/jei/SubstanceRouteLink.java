package com.chemical.compat.jei;

import com.chemical.reaction.route.RouteProposal;
import com.chemical.reaction.route.RouteReport;
import com.chemical.reaction.route.RouteSearch;

import java.util.List;
import java.util.Locale;

/**
 * V16 pure-Java text of the candidate-route entry on a substance JEI page.
 *
 * <p>The JEI plugin draws this line next to the existing inferred-uses line, so
 * a substance page links to the computed route alternatives instead of only
 * listing uses. Kept out of the JEI class so JUnit can assert it without JEI or
 * Minecraft being present. UNKNOWN evidence is printed as UNKNOWN, never
 * upgraded.</p>
 */
public final class SubstanceRouteLink
{
    /** Text shown when no candidate route was computed for the substance. */
    public static final String NONE = "routes: none computed";

    private SubstanceRouteLink()
    {
    }

    /** Candidate-route entry for one ranked search result, or {@link #NONE}. */
    public static String line(RouteSearch.Result result)
    {
        if (result == null || !result.hasProposals()) return NONE;
        RouteProposal best = result.proposals().get(0);
        return "routes: " + result.proposals().size() + " candidate(s), best "
                + RouteReport.summary(best.route())
                + " [score=" + String.format(Locale.ROOT, "%.2f", best.score())
                + ", evidence=" + best.evidence().token() + "]";
    }

    /** Route-search hint used on pages where no search was run. */
    public static String commandHint()
    {
        return "routes: /chemical route search <target>";
    }

    /**
     * V21.1 compact form used on the 176 px JEI page: the candidate count,
     * score and evidence come before the (possibly long) chain of the best
     * route, so wrapping at the page width never hides the numbers behind the
     * chain. The full one-line report form stays {@link #line(RouteSearch.Result)}.
     */
    public static String pageLine(RouteSearch.Result result)
    {
        if (result == null || !result.hasProposals()) return NONE;
        RouteProposal best = result.proposals().get(0);
        return "routes: " + result.proposals().size() + " candidate(s), score="
                + String.format(Locale.ROOT, "%.2f", best.score())
                + ", evidence=" + best.evidence().token()
                + "; best: " + RouteReport.summary(best.route());
    }

    /**
     * V21.3 segmented form used by the 212 px JEI page: the candidate count,
     * the score/evidence metrics and the best-route chain are separate rows so
     * the page wrapper can keep the two numbers together and never split
     * {@code score=...} / {@code evidence=...} in the middle. The text of each
     * row is identical to {@link #pageLine(RouteSearch.Result)} (minus the
     * punctuation joining the rows).
     */
    public static List<String> pageSegments(RouteSearch.Result result)
    {
        if (result == null || !result.hasProposals()) return List.of(NONE);
        RouteProposal best = result.proposals().get(0);
        return List.of(
                "routes: " + result.proposals().size() + " candidate(s)",
                "score=" + String.format(Locale.ROOT, "%.2f", best.score())
                        + ", evidence=" + best.evidence().token(),
                "best: " + RouteReport.summary(best.route()));
    }
}
