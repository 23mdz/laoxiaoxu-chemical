package com.chemical.reaction.route;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * One computed production route: the ordered kinetic steps that turn raw
 * materials into {@link #target()}.
 *
 * <p>Steps are stored in dependency order (a step that produces an input of a
 * later step comes first), and the derived fields are computed from the steps:
 * the route's raw materials are the consumed substances that no earlier step of
 * the route produces, the intermediates are the substances produced by one step
 * and consumed by a later one. Nothing is copied from a fixed recipe list.</p>
 *
 * @param target         substance the route makes
 * @param steps          kinetic steps, dependencies first
 * @param rawMaterials   sorted substances the route starts from
 * @param intermediates  sorted substances produced and then consumed inside the route
 * @param products       sorted substances the route produces
 * @param catalysts      sorted catalyst ids any step needs
 */
public record Route(
        String target,
        List<RouteStep> steps,
        List<String> rawMaterials,
        List<String> intermediates,
        List<String> products,
        List<String> catalysts)
{
    public Route
    {
        if (target == null || target.isBlank()) throw new IllegalArgumentException("target required");
        steps = steps == null ? List.of() : List.copyOf(steps);
        rawMaterials = rawMaterials == null ? List.of() : List.copyOf(rawMaterials);
        intermediates = intermediates == null ? List.of() : List.copyOf(intermediates);
        products = products == null ? List.of() : List.copyOf(products);
        catalysts = catalysts == null ? List.of() : List.copyOf(catalysts);
    }

    /** Derives a route's raw materials/intermediates/products from its steps. */
    public static Route of(String target, List<RouteStep> steps)
    {
        List<RouteStep> ordered = steps == null ? List.of() : List.copyOf(steps);
        Set<String> producedSoFar = new LinkedHashSet<>();
        Set<String> raw = new TreeSet<>();
        Set<String> intermediate = new TreeSet<>();
        Set<String> allProducts = new TreeSet<>();
        Set<String> catalystIds = new TreeSet<>();
        for (RouteStep step : ordered)
        {
            for (String input : step.inputIds())
            {
                if (producedSoFar.contains(input))
                {
                    intermediate.add(input);
                }
                else
                {
                    raw.add(input);
                }
            }
            for (String output : step.outputIds())
            {
                producedSoFar.add(output);
                allProducts.add(output);
            }
            catalystIds.addAll(step.catalystIds());
        }
        // a catalyst is an auxiliary, not a stoichiometric raw material: it never
        // appears in rawMaterials even when the route network could also make it
        intermediate.removeAll(raw);
        return new Route(target, ordered, List.copyOf(raw), List.copyOf(intermediate),
                List.copyOf(allProducts), List.copyOf(catalystIds));
    }

    public int stepCount()
    {
        return steps.size();
    }

    /** True when the last step really produces the route's target. */
    public boolean reachesTarget()
    {
        if (steps.isEmpty()) return false;
        RouteStep last = steps.get(steps.size() - 1);
        return last.produces(target);
    }

    /** Every step key, unique, in order (used for route identity and dedup). */
    public List<String> stepKeys()
    {
        List<String> keys = new ArrayList<>(steps.size());
        for (RouteStep step : steps) keys.add(step.key());
        return List.copyOf(keys);
    }

    /** Canonical identity: the ordered step keys joined with {@code >}. */
    public String key()
    {
        return String.join(">", stepKeys());
    }

    /** Short {@code "step -> step -> step"} summary. */
    public String summaryText()
    {
        List<String> ids = new ArrayList<>();
        for (RouteStep step : steps) ids.add(step.displayId());
        return String.join(" -> ", ids);
    }
}
