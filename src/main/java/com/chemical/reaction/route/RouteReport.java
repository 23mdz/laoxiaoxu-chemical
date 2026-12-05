package com.chemical.reaction.route;

import java.util.ArrayList;
import java.util.List;

/**
 * Plain-text rendering of a {@link RouteResult} for the console/player command.
 *
 * <p>Kept out of the command class so the exact output can be unit tested
 * without a running server, and shared by the command and the docs. Each route
 * is printed as {@code substance + substance -> reaction/channel -> substance}
 * with its condition window and catalysts, followed by the raw materials and
 * intermediates the route needs.</p>
 */
public final class RouteReport
{
    private RouteReport()
    {
    }

    /**
     * Formats a result.
     *
     * @param result   query result
     * @param maxRoutes maximum routes to print (0 or less = no route lines)
     */
    public static List<String> lines(RouteResult result, int maxRoutes)
    {
        List<String> lines = new ArrayList<>();
        if (result == null) return lines;
        lines.add(result.message());
        if (!result.hasRoutes() || maxRoutes <= 0) return lines;
        int printed = Math.min(maxRoutes, result.routes().size());
        for (int i = 0; i < printed; i++)
        {
            Route route = result.routes().get(i);
            lines.add("route " + (i + 1) + ": " + route.stepCount() + " step(s), raw materials: "
                    + join(route.rawMaterials()));
            int stepNumber = 1;
            for (RouteStep step : route.steps())
            {
                lines.add("  " + stepNumber + ". " + step.flowText());
                String conditions = step.conditions().summary();
                if (!conditions.isEmpty()) lines.add("     conditions: " + conditions);
                if (!step.catalysts().isEmpty()) lines.add("     catalysts: " + step.describeCatalysts());
                if (step.reversible())
                    lines.add("     reversible (reverse elementary step modelled)");
                stepNumber++;
            }
            if (!route.intermediates().isEmpty())
                lines.add("  intermediates: " + join(route.intermediates()));
        }
        if (result.routes().size() > printed)
            lines.add("... " + (result.routes().size() - printed) + " more route(s) not shown");
        if (result.truncated())
            lines.add("route search hit a limit: results are capped (raise maxSteps or narrow raw materials)");
        return lines;
    }

    /** One-line route summary, useful in logs and docs, e.g. {@code "A -> R1 -> C"}. */
    public static String summary(Route route)
    {
        if (route == null || route.steps().isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (RouteStep step : route.steps())
        {
            if (sb.length() > 0) sb.append(" -> ");
            sb.append(step.displayId());
            sb.append(" -> ").append(join(step.outputIds()));
        }
        return sb.toString();
    }

    /** Conditions of an entire route, deduplicated (used by the command header). */
    public static String conditions(Route route)
    {
        List<String> parts = new ArrayList<>();
        for (RouteStep step : route.steps())
        {
            String summary = step.conditions().summary();
            if (!summary.isEmpty() && !parts.contains(summary)) parts.add(summary);
        }
        return String.join(" | ", parts);
    }

    private static String join(List<String> values)
    {
        return String.join(", ", values);
    }
}
