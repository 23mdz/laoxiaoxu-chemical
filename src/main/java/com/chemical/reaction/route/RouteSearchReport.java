package com.chemical.reaction.route;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * V16 plain-text report for {@link RouteSearch}.
 *
 * <p>Kept out of the command class so the exact structured output (score,
 * evidence, gates, equipment, missing items, notes) is unit-tested without a
 * running server and shared by the command, JEI and the docs. Every line is
 * deterministic and uses {@code key=value} / {@code key: value} labels so a
 * console or RCON caller can grep it.</p>
 */
public final class RouteSearchReport
{
    /** Detail lines for the per-step gates printed below each route. */
    private static final int MAX_GATE_STEPS_PRINTED = 12;

    private RouteSearchReport()
    {
    }

    /**
     * Report lines of a search result.
     *
     * @param result       search result
     * @param maxProposals maximum proposals to print (0 or less = no route body)
     */
    public static List<String> lines(RouteSearch.Result result, int maxProposals)
    {
        List<String> lines = new ArrayList<>();
        if (result == null) return lines;
        lines.add(result.message());
        lines.add(queryLine(result.query()));
        if (!result.hasProposals() || maxProposals <= 0) return lines;

        int printed = Math.min(maxProposals, result.proposals().size());
        for (int i = 0; i < printed; i++)
        {
            RouteProposal proposal = result.proposals().get(i);
            Route route = proposal.route();
            lines.add("route " + (i + 1) + ": score=" + score(proposal.score())
                    + " evidence=" + proposal.evidence().token()
                    + " steps=" + proposal.stepCount()
                    + " gates=" + proposal.satisfiedGates() + "/" + proposal.gates().size());
            lines.add("  status: satisfied=" + proposal.satisfiedGates()
                    + ", unsatisfied=" + proposal.unsatisfiedGates()
                    + ", unverified=" + proposal.unverifiedGates());
            lines.add("  path: " + RouteReport.summary(route));
            lines.add("  raw materials: " + join(route.rawMaterials()));
            if (!route.intermediates().isEmpty())
                lines.add("  intermediates: " + join(route.intermediates()));
            if (!route.catalysts().isEmpty())
                lines.add("  catalysts: " + join(route.catalysts()));

            int stepNumber = 1;
            int gatesPrinted = 0;
            for (RouteStep step : route.steps())
            {
                lines.add("  step " + stepNumber + ": " + step.flowText());
                String conditions = step.conditions().summary();
                if (!conditions.isEmpty()) lines.add("    conditions: " + conditions);
                if (!step.catalysts().isEmpty())
                    lines.add("    catalysts: " + step.describeCatalysts());
                for (RouteGate gate : proposal.gates())
                {
                    if (!gate.stepId().equals(step.displayId())) continue;
                    if (gatesPrinted >= MAX_GATE_STEPS_PRINTED * 3) break;
                    lines.add("    gate: step=" + gate.stepId()
                            + " axis=" + gate.axis().token()
                            + " status=" + gate.status().token()
                            + " detail=" + gate.detail());
                    gatesPrinted++;
                }
                stepNumber++;
            }

            lines.add("  equipment: " + items(proposal.equipment().required()));
            lines.add("  equipment missing: " + items(proposal.equipment().missing()));
            lines.add("  equipment coverage: " + percent(proposal.equipment().coverage()));
            for (String note : proposal.notes()) lines.add("  note: " + note);
        }
        if (result.proposals().size() > printed)
            lines.add("... " + (result.proposals().size() - printed) + " more candidate(s) not shown");
        if (result.source().truncated())
            lines.add("route search hit a cap: results may be incomplete (raise maxSteps or narrow raw materials)");
        return lines;
    }

    /**
     * Multi-route equipment comparison lines: each route's required/missing
     * items, equipment common to every compared route and the union.
     */
    public static List<String> equipmentLines(RouteSearch.Result result, int maxProposals)
    {
        List<String> lines = new ArrayList<>();
        if (result == null) return lines;
        if (!result.hasProposals() || maxProposals <= 0)
        {
            lines.add(result.message());
            lines.add(queryLine(result.query()));
            return lines;
        }
        RouteSearch.Query query = result.query();
        int printed = Math.min(maxProposals, result.proposals().size());
        lines.add("equipment comparison for " + query.target() + ": " + printed + " candidate(s), available="
                + (query.availableEquipment().isEmpty()
                        ? "none supplied" : String.join(",", query.availableEquipment())));
        List<Route> routes = new ArrayList<>();
        for (int i = 0; i < printed; i++) routes.add(result.proposals().get(i).route());
        RouteEquipment.Comparison comparison = RouteEquipment.compare(routes, query.availableEquipment());
        for (int i = 0; i < printed; i++)
        {
            RouteProposal proposal = result.proposals().get(i);
            RouteEquipment.Advice advice = proposal.equipment();
            lines.add("route " + (i + 1) + ": score=" + score(proposal.score())
                    + " steps=" + proposal.stepCount()
                    + " required=" + items(advice.required())
                    + " missing=" + items(advice.missing())
                    + " coverage=" + percent(advice.coverage()));
        }
        lines.add("common equipment: " + items(comparison.common()));
        lines.add("union equipment: " + items(comparison.union()));
        lines.add("missing on every route: "
                + (comparison.missingEverywhere().isEmpty()
                        ? "none" : String.join(", ", comparison.missingEverywhere())));
        return lines;
    }

    /** Structured query line shared by both reports. */
    public static String queryLine(RouteSearch.Query query)
    {
        if (query == null) return "query: none";
        return "query: maxSteps=" + query.maxSteps()
                + ", maxRoutes=" + query.maxRoutes()
                + ", raw materials=" + (query.rawMaterials().isEmpty()
                        ? "derived" : String.join(",", query.rawMaterials()))
                + ", environment: " + query.environment().describe()
                + ", available equipment=" + (query.availableEquipment().isEmpty()
                        ? "none supplied" : String.join(",", query.availableEquipment()));
    }

    private static String join(List<String> values)
    {
        return values == null || values.isEmpty() ? "none" : String.join(", ", values);
    }

    private static String items(List<RouteEquipment.Item> items)
    {
        if (items == null || items.isEmpty()) return "none";
        List<String> labels = new ArrayList<>(items.size());
        for (RouteEquipment.Item item : items) labels.add(item.label());
        return String.join(", ", labels);
    }

    private static String score(double score)
    {
        return String.format(Locale.ROOT, "%.2f", score);
    }

    private static String percent(double coverage)
    {
        return Math.round(coverage * 100.0) + "%";
    }
}
