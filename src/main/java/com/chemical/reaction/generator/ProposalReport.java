package com.chemical.reaction.generator;

import com.chemical.reaction.Reaction;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * P6b.8: plain-text rendering of one proposal query, shared by the command and
 * the JUnit tests.
 *
 * <p>The report keeps the two provenances visibly apart. Candidate generator
 * rules are rendered as {@code source=TEMPLATE, verified=false,
 * feasibility=UNKNOWN}: a template is not a reaction and must never be shown as
 * a feasible one. Hand-authored reactions loaded from the data tables are
 * rendered as {@code source=DATA, verified=true}; "verified" here means
 * author-curated data, not that a thermodynamic screen passed. The two groups
 * are never merged and never printed with the same labels.</p>
 */
public final class ProposalReport
{
    /** Header used when a query found neither candidates nor authored reactions. */
    public static final String LIMITED_NOTE =
            "note: TEMPLATE candidates are unverified proposals; UNKNOWN is not 'infeasible' "
                    + "and not 'feasible' either";

    private ProposalReport()
    {
    }

    /**
     * Renders one proposal query.
     *
     * @param target    queried target token or substance id
     * @param candidates matching generator rules (may be empty)
     * @param authored  hand-authored reactions producing the target (may be empty)
     */
    public static List<String> lines(String target, List<ProposalRule> candidates, List<Reaction> authored)
    {
        return lines(target, candidates, authored, null);
    }

    /**
     * Renders one proposal query with an optional group-contribution estimate
     * line (P6b.7); {@code estimateLine} null means "no estimate requested".
     */
    public static List<String> lines(String target, List<ProposalRule> candidates, List<Reaction> authored,
                                     String estimateLine)
    {
        List<String> lines = new ArrayList<>();
        String label = target == null ? "" : target;
        List<ProposalRule> rules = candidates == null ? List.of() : candidates;
        List<Reaction> reactions = authored == null ? List.of() : authored;
        lines.add("propose " + label + ": " + rules.size() + " candidate template rule(s), "
                + reactions.size() + " authored reaction(s) (UNVERIFIED - not a feasibility claim)");

        lines.add("candidate template rules: " + rules.size());
        for (ProposalRule rule : rules)
            lines.add(String.format(Locale.ROOT,
                    "  - %s target=%s requires=[%s] source=TEMPLATE verified=false feasibility=UNKNOWN",
                    rule.id(), rule.target(), rule.requiredCapabilitiesText()));
        if (rules.isEmpty())
            lines.add("  none: no TEMPLATE rule declares the target category " + label);

        lines.add("authored data reactions producing " + label + ": " + reactions.size());
        for (Reaction reaction : reactions)
            lines.add("  - " + reaction.id() + " \"" + reaction.nameEn() + "\" source=DATA verified=true");
        if (reactions.isEmpty())
            lines.add("  none: no hand-authored reaction declares " + label + " as a product");

        if (estimateLine != null && !estimateLine.isBlank()) lines.add(estimateLine);
        lines.add(LIMITED_NOTE);
        return lines;
    }

    /** Status line for the group-contribution estimate of a substance. */
    public static String estimateLine(String target, GroupContribution.Estimate estimate)
    {
        if (estimate == null || !estimate.known())
            return "group-contribution estimate for " + target + ": UNKNOWN ("
                    + (estimate == null ? "no estimate" : estimate.reason()) + "); values not fabricated";
        return "group-contribution estimate for " + target + ": "
                + estimate.summary() + " (ESTIMATED, not measured)";
    }
}
