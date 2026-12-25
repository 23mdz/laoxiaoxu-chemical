package com.chemical.reaction.route;

import com.chemical.reaction.Reaction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * V16 route-to-equipment advice.
 *
 * <p>The required apparatus of a route is derived from each step's declared
 * vessel flags and condition window, never from a fixed recipe. This is the
 * same mapping the existing dry-run {@code FlowsheetPlan} uses; the class is the
 * pure-Java home of that mapping so the route search, the command report, JEI
 * and the older flowsheet command cannot drift apart.</p>
 *
 * <p>Given the equipment a player can provide, {@link #advice(Route, Set)}
 * reports the missing items and {@link #compare(List, Set)} compares several
 * routes at once (each route's own requirement plus equipment common to every
 * route and the union).</p>
 */
public final class RouteEquipment
{
    /** Ambient temperature used to decide whether a thermal duty is needed, Celsius. */
    public static final double AMBIENT_TEMPERATURE_C = 25.0;
    /** Standard atmosphere used to decide whether a pressure duty is needed, kPa. */
    public static final double AMBIENT_PRESSURE_KPA = 101.325;

    /** One aggregated apparatus requirement. */
    public record Item(String id, int count)
    {
        public Item
        {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("equipment id required");
            id = id.trim().toLowerCase(Locale.ROOT);
            if (count <= 0) throw new IllegalArgumentException("equipment count must be positive: " + id);
        }

        public String label()
        {
            return id + " x" + count;
        }
    }

    /**
     * Required equipment of one route and what is missing from the supplied
     * available set.
     *
     * @param route     route the advice is for
     * @param required  aggregated requirements, sorted by id
     * @param available normalised equipment ids the caller supplied
     * @param missing   required items whose id is not in {@code available}
     */
    public record Advice(Route route, List<Item> required, Set<String> available, List<Item> missing)
    {
        public Advice
        {
            if (route == null) throw new IllegalArgumentException("route required");
            required = required == null ? List.of() : List.copyOf(required);
            available = available == null ? Set.of() : Set.copyOf(available);
            missing = missing == null ? List.of() : List.copyOf(missing);
        }

        /** True when every required equipment id is supplied. */
        public boolean complete()
        {
            return missing.isEmpty();
        }

        /** Distinct equipment ids that are still missing, sorted. */
        public List<String> missingIds()
        {
            List<String> ids = new ArrayList<>(missing.size());
            for (Item item : missing) ids.add(item.id());
            return List.copyOf(ids);
        }

        /**
         * Fraction of distinct required ids that are available, 0..1. A route
         * with no requirement is complete (1.0). Availability is by id: the
         * available set carries no counts, so the report still shows counts as
         * required amounts.
         */
        public double coverage()
        {
            Set<String> ids = new LinkedHashSet<>();
            for (Item item : required) ids.add(item.id());
            if (ids.isEmpty()) return 1.0;
            int present = 0;
            for (String id : ids)
                if (available.contains(id)) present++;
            return (double) present / ids.size();
        }
    }

    /**
     * Multi-route comparison.
     *
     * @param advices per-route advice in the supplied route order
     * @param common  equipment every route needs (minimum count), sorted by id
     * @param union   equipment at least one route needs (maximum count), sorted by id
     */
    public record Comparison(List<Advice> advices, List<Item> common, List<Item> union)
    {
        public Comparison
        {
            advices = advices == null ? List.of() : List.copyOf(advices);
            common = common == null ? List.of() : List.copyOf(common);
            union = union == null ? List.of() : List.copyOf(union);
        }

        public boolean empty()
        {
            return advices.isEmpty();
        }

        /** True when every route requires exactly the same equipment ids and counts. */
        public boolean identical()
        {
            if (advices.size() < 2) return true;
            List<Item> first = advices.get(0).required();
            for (int i = 1; i < advices.size(); i++)
                if (!first.equals(advices.get(i).required())) return false;
            return true;
        }

        /** Missing ids shared by every route (equipment none of the routes can get). */
        public List<String> missingEverywhere()
        {
            if (advices.isEmpty()) return List.of();
            Set<String> shared = new TreeSet<>();
            for (Item item : common)
                if (!advices.get(0).available().contains(item.id())) shared.add(item.id());
            return List.copyOf(shared);
        }
    }

    private RouteEquipment()
    {
    }

    /**
     * Apparatus one step needs, derived from its declared window only. A step
     * with no declared vessel flag still needs a vessel, so {@code flask} is the
     * documented fallback.
     */
    public static List<String> forStep(RouteStep step)
    {
        if (step == null) return List.of();
        List<String> ids = new ArrayList<>();
        List<String> flags = step.conditions().vesselFlags();
        if (flags.isEmpty())
        {
            ids.add("flask");
        }
        else
        {
            for (String flag : flags)
            {
                List<String> mapped = equipmentForFlag(flag);
                if (mapped.isEmpty())
                {
                    if (flag != null && !flag.isBlank())
                        ids.add(flag.trim().toLowerCase(Locale.ROOT));
                    continue;
                }
                ids.addAll(mapped);
            }
            if (ids.isEmpty()) ids.add("flask");
        }

        if (step.conditions().minTemperatureC() > AMBIENT_TEMPERATURE_C) ids.add("heating_mantle");
        if (step.conditions().maxTemperatureC() < AMBIENT_TEMPERATURE_C) ids.add("cooling_jacket");
        if (step.conditions().minPressureKpa() > AMBIENT_PRESSURE_KPA) ids.add("compressor");
        if (step.conditions().maxPressureKpa() < AMBIENT_PRESSURE_KPA) ids.add("pump");
        if (step.conditions().phase() == Reaction.ChannelConditions.Phase.GAS)
            ids.add("gas_bottle");
        // P3b-2: an apparatus id whose active definition is gone (pack deletion
        // or the internal official active filter) must not be advertised as
        // usable equipment; unknown vessel flags are not shell ids and survive.
        List<String> active = new ArrayList<>(ids.size());
        for (String id : ids)
            if (apparatusActiveOrUnknown(id)) active.add(id);
        return List.copyOf(active);
    }

    /**
     * True when the id is not a known apparatus registration shell, or it still
     * has an active definition. Pure-Java unit tests that never load apparatus
     * data see an empty shell and therefore keep the legacy mapping unchanged.
     */
    private static boolean apparatusActiveOrUnknown(String id)
    {
        return !com.chemical.apparatus.ApparatusRegistry.hasRegistrationShell(id)
                || com.chemical.apparatus.ApparatusRegistry.get(id).isPresent();
    }

    /** Aggregated apparatus requirement of a route, deterministic order. */
    public static List<Item> required(Route route)
    {
        if (route == null) return List.of();
        Map<String, Integer> counts = new TreeMap<>();
        for (RouteStep step : route.steps())
            for (String id : forStep(step))
                counts.merge(id.toLowerCase(Locale.ROOT), 1, Integer::sum);
        List<Item> out = new ArrayList<>(counts.size());
        for (Map.Entry<String, Integer> entry : counts.entrySet())
            out.add(new Item(entry.getKey(), entry.getValue()));
        return List.copyOf(out);
    }

    /** Advice for one route: required equipment, supplied availability and missing items. */
    public static Advice advice(Route route, Set<String> availableEquipment)
    {
        if (route == null) throw new IllegalArgumentException("route required");
        Set<String> available = normalise(availableEquipment);
        List<Item> required = required(route);
        List<Item> missing = new ArrayList<>();
        for (Item item : required)
            if (!available.contains(item.id())) missing.add(item);
        return new Advice(route, required, available, missing);
    }

    /** Compares the equipment needs of several routes against the same availability set. */
    public static Comparison compare(List<Route> routes, Set<String> availableEquipment)
    {
        if (routes == null || routes.isEmpty()) return new Comparison(List.of(), List.of(), List.of());
        List<Advice> advices = new ArrayList<>(routes.size());
        for (Route route : routes) advices.add(advice(route, availableEquipment));

        Map<String, Integer> common = new LinkedHashMap<>();
        Map<String, Integer> union = new LinkedHashMap<>();
        boolean first = true;
        for (Advice advice : advices)
        {
            Set<String> seen = new LinkedHashSet<>();
            for (Item item : advice.required())
            {
                union.merge(item.id(), item.count(), Math::max);
                if (first || common.containsKey(item.id()))
                    common.merge(item.id(), item.count(), Math::min);
                seen.add(item.id());
            }
            // an item absent from this route cannot be common
            if (!first) common.keySet().removeIf(id -> !seen.contains(id));
            first = false;
        }
        return new Comparison(advices, toItems(common), toItems(union));
    }

    private static List<Item> toItems(Map<String, Integer> counts)
    {
        List<Item> out = new ArrayList<>(counts.size());
        for (Map.Entry<String, Integer> entry : counts.entrySet())
            out.add(new Item(entry.getKey(), entry.getValue()));
        out.sort(Comparator.comparing(Item::id));
        return List.copyOf(out);
    }

    private static Set<String> normalise(Set<String> availableEquipment)
    {
        Set<String> out = new TreeSet<>();
        if (availableEquipment == null) return Set.of();
        for (String id : availableEquipment)
            if (id != null && !id.isBlank()) out.add(id.trim().toLowerCase(Locale.ROOT));
        return Set.copyOf(out);
    }

    /**
     * Apparatus family ids a vessel flag asks for. The mapping only uses
     * families that exist in the shipped apparatus data; an unknown flag returns
     * an empty list and is surfaced by its own id instead.
     */
    public static List<String> equipmentForFlag(String flag)
    {
        if (flag == null || flag.isBlank()) return List.of();
        return switch (flag.trim().toUpperCase(Locale.ROOT))
        {
            case "REACTOR" -> List.of("flask");
            case "MIXES" -> List.of("magnetic_stirrer");
            case "DISTILLS" -> List.of("distilling_head", "fractionating_column", "condenser");
            case "CONDENSES" -> List.of("condenser");
            case "DRIES" -> List.of("drying_tube");
            case "EVAPORATES" -> List.of("dish");
            case "FILTERS" -> List.of("filter", "funnel");
            case "SEPARATES" -> List.of("separating_funnel");
            case "ELECTROLYSES" -> List.of("electrolysis_cell");
            default -> List.of();
        };
    }
}
