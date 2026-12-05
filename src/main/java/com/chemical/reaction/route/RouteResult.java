package com.chemical.reaction.route;

import java.util.List;
import java.util.Set;

/**
 * Result of one {@link RouteQuery}: the routes found plus why an empty result is
 * empty, so a command or GUI can print a precise message instead of a bare
 * "nothing".
 *
 * @param target       queried substance
 * @param status       outcome classification
 * @param routes       computed routes, shortest first
 * @param truncated    true when the route or step cap cut the search short
 * @param rawMaterials effective raw-material roots used by the query
 * @param maxSteps     step cap the query used
 */
public record RouteResult(
        String target,
        Status status,
        List<Route> routes,
        boolean truncated,
        Set<String> rawMaterials,
        int maxSteps)
{
    /** Why a query returned what it returned. */
    public enum Status
    {
        /** At least one route was found. */
        FOUND,
        /** The target is a raw material of this query, so it is not produced. */
        TARGET_IS_RAW_MATERIAL,
        /** The target exists in the network but no route reaches it from these roots. */
        NO_ROUTE,
        /** No reaction in the network consumes or produces the target. */
        UNKNOWN_TARGET
    }

    public RouteResult
    {
        routes = routes == null ? List.of() : List.copyOf(routes);
        rawMaterials = rawMaterials == null ? Set.of() : Set.copyOf(rawMaterials);
    }

    public boolean hasRoutes()
    {
        return !routes.isEmpty();
    }

    /** Short English explanation, used by the command and logs. */
    public String message()
    {
        return switch (status)
        {
            case FOUND -> "routes to " + target + ": " + routes.size()
                    + (truncated ? " (capped)" : "");
            case TARGET_IS_RAW_MATERIAL -> target
                    + " is a raw material of this query: it has no production route";
            case NO_ROUTE -> "no route to " + target + " from the current raw materials in <= "
                    + maxSteps + " step(s)";
            case UNKNOWN_TARGET -> "unknown target " + target
                    + ": no reaction in the network consumes or produces it";
        };
    }
}
