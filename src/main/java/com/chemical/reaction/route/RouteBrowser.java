package com.chemical.reaction.route;

import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Pure-Java route browser over the reaction network.
 *
 * <p>Every kinetic step of the data is one hyper-edge {@code inputs -> outputs}:
 * legacy single-channel reactions, every channel of a multi-channel reaction,
 * and the reverse elementary step of a reversible entry. The browser indexes
 * who produces what and then answers "which ordered steps can make target X
 * from raw materials Y" by backward search. Nothing is hard-coded: the graph,
 * the raw-material roots and the route contents all come from the
 * {@link Reaction} records that were passed in (the command and the UI pass
 * {@link ReactionRegistry#all()}).</p>
 *
 * <p>The search is deterministic (steps are indexed in stable id order, results
 * are sorted by step count then by step ids), cycle-safe and capped both in
 * route count and in explored nodes. {@link RouteResult.Status} distinguishes
 * "unknown target", "target is one of the raw materials", "no route within the
 * caps" and "found".</p>
 *
 * <p>This class deliberately has no Minecraft dependency: the same engine is
 * used by the dedicated server command, the client route screen, the optional
 * JEI category and the JUnit tests.</p>
 */
public final class RouteBrowser
{
    /** Hard cap on explored search nodes per query, so a dense data pack cannot freeze the game. */
    private static final int NODE_BUDGET = 200_000;

    private final List<RouteStep> steps;
    private final Map<String, List<RouteStep>> producers;
    private final Set<String> knownSpecies;
    private final Set<String> naturalRawMaterials;

    private RouteBrowser(List<RouteStep> steps, Map<String, List<RouteStep>> producers,
                         Set<String> knownSpecies, Set<String> naturalRawMaterials)
    {
        this.steps = List.copyOf(steps);
        this.producers = producers;
        this.knownSpecies = Set.copyOf(knownSpecies);
        this.naturalRawMaterials = Set.copyOf(naturalRawMaterials);
    }

    /** Builds the browser from the currently registered reactions (server and client share this table). */
    public static RouteBrowser fromRegistry()
    {
        return of(ReactionRegistry.all());
    }

    /** Builds the browser from an explicit reaction collection (data packs, tests, content packs). */
    public static RouteBrowser of(Collection<Reaction> reactions)
    {
        List<Reaction> ordered = new ArrayList<>(reactions == null ? List.of() : reactions);
        ordered.sort(Comparator.comparing(Reaction::id));
        List<RouteStep> steps = new ArrayList<>();
        for (Reaction reaction : ordered)
        {
            if (reaction == null || reaction.isOperation()) continue;
            if (reaction.hasChannels())
            {
                for (Reaction.Channel channel : reaction.channels())
                {
                    if (channel.inputs().isEmpty() || channel.outputs().isEmpty()) continue;
                    steps.add(RouteStep.forward(reaction, channel));
                    if (channel.reversible())
                        steps.add(RouteStep.reverse(reaction, channel));
                }
            }
            else
            {
                if (reaction.outputs().isEmpty() || reaction.inputs().isEmpty()) continue;
                if (reaction.kinetics() == null) continue;
                steps.add(RouteStep.forward(reaction));
                if (reaction.kinetics().reversible())
                    steps.add(RouteStep.reverse(reaction, null));
            }
        }
        steps.sort(Comparator.comparing(RouteStep::displayId));

        Map<String, List<RouteStep>> producers = new LinkedHashMap<>();
        Set<String> knownSpecies = new TreeSet<>();
        Set<String> forwardProducts = new TreeSet<>();
        for (RouteStep step : steps)
        {
            for (String output : step.outputIds())
            {
                producers.computeIfAbsent(output, key -> new ArrayList<>()).add(step);
                knownSpecies.add(output);
                if (!step.isReverse()) forwardProducts.add(output);
            }
            for (String input : step.inputIds()) knownSpecies.add(input);
            for (Reaction.Catalyst catalyst : step.catalysts()) knownSpecies.add(catalyst.id());
        }
        Map<String, List<RouteStep>> frozen = new LinkedHashMap<>();
        for (Map.Entry<String, List<RouteStep>> entry : producers.entrySet())
            frozen.put(entry.getKey(), List.copyOf(entry.getValue()));
        Set<String> roots = new TreeSet<>(knownSpecies);
        roots.removeAll(forwardProducts);
        return new RouteBrowser(steps, frozen, knownSpecies, roots);
    }

    /** Every indexed kinetic step, deterministic order. */
    public List<RouteStep> steps()
    {
        return steps;
    }

    /** Every substance (or catalyst) referenced by any step. */
    public Set<String> knownSpecies()
    {
        return knownSpecies;
    }

    /**
     * Roots derived from the data: substances no forward kinetic step produces.
     * These are the default raw materials of a query with an empty raw set.
     */
    public Set<String> naturalRawMaterials()
    {
        return naturalRawMaterials;
    }

    /** Substances a forward step produces, sorted (candidate route targets). */
    public Set<String> producibleSpecies()
    {
        Set<String> out = new TreeSet<>();
        for (RouteStep step : steps)
            if (!step.isReverse()) out.addAll(step.outputIds());
        return out;
    }

    /** True when at least one step produces the substance. */
    public boolean hasProducers(String substanceId)
    {
        return producers.containsKey(substanceId);
    }

    /**
     * Finds routes to {@code query.target()} under the query's raw materials,
     * caps and condition filter.
     */
    public RouteResult routes(RouteQuery query)
    {
        if (query == null) throw new IllegalArgumentException("query required");
        Set<String> roots = query.rawMaterials().isEmpty()
                ? naturalRawMaterials : query.rawMaterials();
        String target = query.target();
        if (!knownSpecies.contains(target))
            return new RouteResult(target, RouteResult.Status.UNKNOWN_TARGET,
                    List.of(), false, roots, query.maxSteps());
        if (roots.contains(target))
            return new RouteResult(target, RouteResult.Status.TARGET_IS_RAW_MATERIAL,
                    List.of(), false, roots, query.maxSteps());

        Search search = new Search(roots, query.filter(), query.maxSteps(), query.maxRoutes());
        List<List<RouteStep>> found = search.search(target);
        if (found.isEmpty())
            return new RouteResult(target, RouteResult.Status.NO_ROUTE,
                    List.of(), search.truncated, roots, query.maxSteps());

        List<Route> routes = new ArrayList<>(found.size());
        Set<String> seen = new LinkedHashSet<>();
        for (List<RouteStep> routeSteps : found)
        {
            List<RouteStep> ordered = orderTopologically(routeSteps, roots);
            Route route = Route.of(target, ordered);
            if (seen.add(route.key())) routes.add(route);
        }
        routes.sort(Comparator.comparingInt(Route::stepCount).thenComparing(Route::key));
        if (routes.size() > query.maxRoutes())
            routes = new ArrayList<>(routes.subList(0, query.maxRoutes()));
        return new RouteResult(target, RouteResult.Status.FOUND, routes, search.truncated, roots,
                query.maxSteps());
    }

    /**
     * Targets worth showing in a browser: producible substances that have at
     * least one route from the natural raw materials, most-routes first.
     * Bounded and deterministic, so the client screen and the JEI category do
     * not freeze on a large data pack.
     *
     * @param maxSteps  query step cap
     * @param maxRoutes query route cap
     * @param limit     maximum targets returned
     */
    public List<RouteResult> interestingTargets(int maxSteps, int maxRoutes, int limit)
    {
        List<RouteResult> found = new ArrayList<>();
        for (String target : producibleSpecies())
        {
            RouteResult result = routes(RouteQuery.of(target)
                    .withMaxSteps(maxSteps).withMaxRoutes(maxRoutes));
            if (result.hasRoutes()) found.add(result);
        }
        found.sort(Comparator.comparingInt((RouteResult result) -> result.routes().size()).reversed()
                .thenComparing(RouteResult::target));
        if (limit > 0 && found.size() > limit)
            return List.copyOf(found.subList(0, limit));
        return List.copyOf(found);
    }

    /**
     * Greedy dependency ordering: a step is emitted once every one of its inputs
     * is a raw material of the query or was produced by an already emitted step.
     * Falls back to the incoming order if a cycle remains (the graph search is
     * cycle-safe, so this should only trigger for a pathological data pack).
     */
    private List<RouteStep> orderTopologically(List<RouteStep> unordered, Set<String> roots)
    {
        List<RouteStep> remaining = new ArrayList<>(unordered);
        List<RouteStep> ordered = new ArrayList<>(remaining.size());
        Set<String> produced = new LinkedHashSet<>();
        boolean progress = true;
        while (!remaining.isEmpty() && progress)
        {
            progress = false;
            for (int i = 0; i < remaining.size(); i++)
            {
                RouteStep step = remaining.get(i);
                boolean ready = true;
                for (String input : step.inputIds())
                {
                    // inputs produced by a step of this route are ready only after
                    // that producer has been emitted; a raw material is ready now
                    if (!roots.contains(input) && !produced.contains(input))
                    {
                        ready = false;
                        break;
                    }
                }
                if (!ready) continue;
                ordered.add(step);
                produced.addAll(step.outputIds());
                remaining.remove(i);
                progress = true;
                break;
            }
        }
        ordered.addAll(remaining);
        return List.copyOf(ordered);
    }

    /** One backward search. Instances are per-query, so no mutable state leaks. */
    private final class Search
    {
        private final Set<String> roots;
        private final RouteFilter filter;
        private final int maxSteps;
        private final int maxRoutes;
        private int budget = NODE_BUDGET;
        private boolean truncated;

        private Search(Set<String> roots, RouteFilter filter, int maxSteps, int maxRoutes)
        {
            this.roots = roots;
            this.filter = filter;
            this.maxSteps = maxSteps;
            this.maxRoutes = maxRoutes;
        }

        private List<List<RouteStep>> search(String target)
        {
            return routesTo(target, new LinkedHashSet<>(), Set.of(), maxSteps);
        }

        /**
         * All step lists that produce {@code species}. A list holds the step
         * objects needed; the same step never appears twice and no list exceeds
         * {@link #maxSteps}.
         */
        private List<List<RouteStep>> routesTo(String species, Set<String> visiting,
                                               Set<String> usedSteps, int depthBudget)
        {
            if (roots.contains(species)) return List.of(List.of());
            if (depthBudget <= 0 || visiting.contains(species)) return List.of();
            if (--budget < 0)
            {
                truncated = true;
                return List.of();
            }
            visiting.add(species);
            List<List<RouteStep>> out = new ArrayList<>();
            Set<String> routeKeys = new LinkedHashSet<>();
            for (RouteStep step : producers.getOrDefault(species, List.of()))
            {
                if (!filter.accepts(step)) continue;
                if (usedSteps.contains(step.key())) continue;
                Set<String> usedWithStep = new LinkedHashSet<>(usedSteps);
                usedWithStep.add(step.key());
                List<String> inputs = new ArrayList<>();
                for (String input : step.inputIds())
                    if (!input.equals(species) && !inputs.contains(input)) inputs.add(input);

                List<List<RouteStep>> combinations = new ArrayList<>();
                combinations.add(List.of());
                boolean dead = false;
                for (String input : inputs)
                {
                    List<List<RouteStep>> subRoutes = routesTo(input, visiting, usedWithStep,
                            depthBudget - 1);
                    if (subRoutes.isEmpty())
                    {
                        dead = true;
                        break;
                    }
                    List<List<RouteStep>> merged = new ArrayList<>();
                    Set<String> mergedKeys = new LinkedHashSet<>();
                    outer:
                    for (List<RouteStep> base : combinations)
                    {
                        for (List<RouteStep> tail : subRoutes)
                        {
                            List<RouteStep> union = union(base, tail, usedWithStep);
                            if (union == null) continue;
                            if (!mergedKeys.add(sortedKeyStatic(union))) continue;
                            merged.add(union);
                            if (merged.size() >= maxRoutes) break outer;
                        }
                    }
                    combinations = merged;
                    if (combinations.isEmpty())
                    {
                        dead = true;
                        break;
                    }
                }
                if (dead) continue;

                for (List<RouteStep> combination : combinations)
                {
                    List<RouteStep> route = new ArrayList<>(combination);
                    if (route.size() + 1 > maxSteps) continue;
                    route.add(step);
                    if (!routeKeys.add(sortedKeyStatic(route))) continue;
                    out.add(route);
                    if (out.size() >= maxRoutes)
                    {
                        truncated = true;
                        break;
                    }
                }
                if (out.size() >= maxRoutes) break;
            }
            visiting.remove(species);
            out.sort(Comparator.comparingInt((List<RouteStep> route) -> route.size())
                    .thenComparing(RouteBrowser::sortedKeyStatic));
            return out;
        }

        /**
         * Merges two step lists, dropping duplicates by step identity and
         * rejecting the merge when it would reuse a forbidden step or exceed the
         * step cap (one slot is reserved for the step that is about to be added).
         */
        private List<RouteStep> union(List<RouteStep> base, List<RouteStep> tail, Set<String> forbidden)
        {
            Map<String, RouteStep> merged = new LinkedHashMap<>();
            for (List<RouteStep> list : List.of(base, tail))
            {
                for (RouteStep step : list)
                {
                    if (forbidden.contains(step.key())) return null;
                    merged.putIfAbsent(step.key(), step);
                }
            }
            if (merged.size() + 1 > maxSteps) return null;
            return new ArrayList<>(merged.values());
        }
    }

    private static String sortedKeyStatic(List<RouteStep> route)
    {
        List<String> keys = new ArrayList<>(route.size());
        for (RouteStep step : route) keys.add(step.key());
        keys.sort(String::compareTo);
        return String.join("|", keys);
    }
}
