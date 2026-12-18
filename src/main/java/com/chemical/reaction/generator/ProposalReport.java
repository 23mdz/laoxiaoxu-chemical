package com.chemical.reaction.generator;

import com.chemical.reaction.Reaction;
import com.chemical.reaction.generator.ProposalEngine.TemplateCandidate;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * P6b.8 / V3.1: plain-text rendering of one proposal query, shared by the
 * command and the JUnit tests.
 *
 * <p>The report keeps the provenances visibly apart. Candidate generator rules
 * are rendered as {@code source=TEMPLATE, verified=false,
 * feasibility=UNKNOWN}: a category rule is not a reaction and must never be
 * shown as a feasible one. Reaction-family templates (V3.1) are a separate
 * group rendered as {@code confidence=ESTIMATED, verified=false,
 * feasibility=ESTIMATED} plus their authored {@code ESTIMATED ΔG}: an
 * ESTIMATED confidence is a definite estimate, not UNKNOWN, but it is still
 * never a measured or literature value. V15 adds the dual axis on every
 * template line ({@code evidence=LITERATURE|DATA_SUPPORTED|ESTIMATED|UNKNOWN} and
 * {@code execution=EXECUTABLE|CONDITIONAL|UNKNOWN}); {@code executable=true}
 * is printed only when the authored condition gate was fully satisfied and
 * UNKNOWN is never rendered as feasible. Hand-authored reactions loaded from
 * the data tables are rendered as {@code source=DATA, verified=true};
 * "verified" here means author-curated data, not that a thermodynamic screen
 * passed. The groups are never merged and never printed with the same
 * labels.</p>
 */
public final class ProposalReport
{
    /** Header used when a query found neither candidates nor authored reactions. */
    public static final String LIMITED_NOTE =
            "note: TEMPLATE candidates are unverified proposals; UNKNOWN is not 'infeasible' "
                    + "and not 'feasible' either";

    /** Provenance suffix of every reaction-family template line. */
    public static final String TEMPLATE_ESTIMATE_NOTE = "game estimate, not literature";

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
        return lines(target, candidates, List.of(), authored, null, null);
    }

    /**
     * Renders one proposal query with an optional group-contribution estimate
     * line (P6b.7); {@code estimateLine} null means "no estimate requested".
     */
    public static List<String> lines(String target, List<ProposalRule> candidates, List<Reaction> authored,
                                     String estimateLine)
    {
        return lines(target, candidates, List.of(), authored, estimateLine, null);
    }

    /** Renders one proposal query including the V3.1 reaction-family candidates. */
    public static List<String> lines(String target, List<ProposalRule> candidates,
                                     List<TemplateCandidate> templates, List<Reaction> authored,
                                     String estimateLine)
    {
        return lines(target, candidates, templates, authored, estimateLine, null);
    }

    /**
     * Renders one proposal query.
     *
     * <p>When {@code templateProblem} is non-blank the template data failed its
     * conservation gate: no ESTIMATED candidate is shown and the report says
     * so, instead of silently presenting unvalidated templates.</p>
     */
    public static List<String> lines(String target, List<ProposalRule> candidates,
                                     List<TemplateCandidate> templates, List<Reaction> authored,
                                     String estimateLine, String templateProblem)
    {
        return lines(target, candidates, templates, authored, estimateLine, templateProblem, List.of());
    }

    /**
     * V15.1: renders one proposal query including the environment provenance
     * lines (source plus unreadable axes). The environment lines are printed
     * before the candidate groups so the reader sees where each execution state
     * came from before reading {@code execution=}/{@code executable=}.
     */
    public static List<String> lines(String target, List<ProposalRule> candidates,
                                     List<TemplateCandidate> templates, List<Reaction> authored,
                                     String estimateLine, String templateProblem,
                                     List<String> environmentLines)
    {
        List<String> lines = new ArrayList<>();
        String label = target == null ? "" : target;
        List<ProposalRule> rules = candidates == null ? List.of() : candidates;
        List<TemplateCandidate> familyTemplates = templates == null ? List.of() : templates;
        List<Reaction> reactions = authored == null ? List.of() : authored;
        lines.add("propose " + label + ": " + rules.size() + " candidate template rule(s), "
                + reactions.size() + " authored reaction(s) (UNVERIFIED - not a feasibility claim)");
        if (environmentLines != null) lines.addAll(environmentLines);

        lines.add("candidate template rules: " + rules.size());
        for (ProposalRule rule : rules)
            lines.add(String.format(Locale.ROOT,
                    "  - %s target=%s requires=[%s] source=TEMPLATE verified=false feasibility=UNKNOWN",
                    rule.id(), rule.target(), rule.requiredCapabilitiesText()));
        if (rules.isEmpty())
            lines.add("  none: no TEMPLATE rule declares the target category " + label);

        lines.add("reaction-family template candidates for " + label + ": " + familyTemplates.size()
                + " (confidence=ESTIMATED, verified=false)");
        for (TemplateCandidate candidate : familyTemplates)
            lines.add("  - " + candidate.id() + " family=" + candidate.family()
                    + " confidence=" + candidate.confidence()
                    + " verified=false feasibility=" + candidate.feasibility()
                    + " evidence=" + candidate.scientificConfidence()
                    + " execution=" + candidate.executionState()
                    + " executable=" + candidate.executable()
                    + " ESTIMATED ΔG=" + decimal(candidate.estimatedDeltaGKjPerMol()) + " kJ/mol"
                    + " (" + TEMPLATE_ESTIMATE_NOTE + ")");
        if (templateProblem != null && !templateProblem.isBlank())
            lines.add("  none: reaction-family template data failed its conservation gate; "
                    + "no ESTIMATED candidate is shown (UNKNOWN)");
        else if (familyTemplates.isEmpty())
            lines.add("  none: no reaction-family template lists " + label + " as a product (UNKNOWN)");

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

    private static String decimal(double value)
    {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}
