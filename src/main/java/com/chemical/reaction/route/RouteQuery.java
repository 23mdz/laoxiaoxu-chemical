package com.chemical.reaction.route;

import java.util.Collection;
import java.util.Set;

/**
 * One route query: which substance to make, how many steps/routes are
 * acceptable, which substances count as raw materials and which conditions the
 * caller can provide.
 *
 * <p>{@link #rawMaterials()} empty means "derive the roots from the network"
 * (every substance that no kinetic step produces). Passing a set makes that set
 * authoritative, which is how a caller asks "what can I make from exactly these
 * materials". {@link RouteBrowser#naturalRawMaterials()} exposes the derived
 * set so a caller can extend it with its own feedstocks.</p>
 *
 * @param target       substance to produce
 * @param maxSteps     maximum number of kinetic steps in a route (1..{@value #MAX_STEPS})
 * @param maxRoutes    maximum number of routes returned per target (1..{@value #MAX_ROUTES})
 * @param rawMaterials authoritative raw-material set; empty = derive from the network
 * @param filter       optional per-step condition filter
 */
public record RouteQuery(
        String target,
        int maxSteps,
        int maxRoutes,
        Set<String> rawMaterials,
        RouteFilter filter)
{
    public static final int DEFAULT_MAX_STEPS = 4;
    public static final int MAX_STEPS = 12;
    public static final int DEFAULT_MAX_ROUTES = 20;
    public static final int MAX_ROUTES = 200;

    public RouteQuery
    {
        if (target == null || target.isBlank()) throw new IllegalArgumentException("target required");
        target = target.trim();
        maxSteps = Math.max(1, Math.min(MAX_STEPS, maxSteps));
        maxRoutes = Math.max(1, Math.min(MAX_ROUTES, maxRoutes));
        rawMaterials = rawMaterials == null ? Set.of() : Set.copyOf(rawMaterials);
        filter = filter == null ? RouteFilter.ANY : filter;
    }

    /** Default query for one target: 4 steps, 20 routes, derived roots, no condition filter. */
    public static RouteQuery of(String target)
    {
        return new RouteQuery(target, DEFAULT_MAX_STEPS, DEFAULT_MAX_ROUTES, Set.of(), RouteFilter.ANY);
    }

    public RouteQuery withMaxSteps(int steps)
    {
        return new RouteQuery(target, steps, maxRoutes, rawMaterials, filter);
    }

    public RouteQuery withMaxRoutes(int routes)
    {
        return new RouteQuery(target, maxSteps, routes, rawMaterials, filter);
    }

    /** Makes this set the authoritative raw-material set (empty = derive from the network). */
    public RouteQuery withRawMaterials(Collection<String> substances)
    {
        return new RouteQuery(target, maxSteps, maxRoutes,
                substances == null ? Set.of() : Set.copyOf(substances), filter);
    }

    public RouteQuery withFilter(RouteFilter routeFilter)
    {
        return new RouteQuery(target, maxSteps, maxRoutes, rawMaterials, routeFilter);
    }
}
