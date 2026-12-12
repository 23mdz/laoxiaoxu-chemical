package com.chemical.command;

import com.chemical.reaction.route.Route;
import com.chemical.reaction.route.RouteResult;
import com.chemical.reaction.route.RouteStep;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * P6c: dry-run flowsheet plan for one target.
 *
 * <p>The plan takes the first route the existing
 * {@link com.chemical.reaction.route.RouteBrowser} computed and turns it into
 * two things a player can act on: the ordered kinetic steps and the apparatus
 * requirement derived from each step's declared window (vessel flags,
 * temperature, pressure and phase). Nothing is placed in the world: the class
 * only renders text, so the command is a pure read-only plan and the JUnit
 * tests can assert it without a running server.</p>
 *
 * <p>Equipment ids are the apparatus family ids of
 * {@code assets/chemical/apparatus/families.json} where one exists (for example
 * {@code flask}, {@code condenser}, {@code electrolysis_cell}) plus the
 * registered {@code cooling_jacket} block for a sub-ambient window. A vessel
 * flag the plan does not know is reported by its lower-case id instead of being
 * silently dropped.</p>
 */
public final class FlowsheetPlan
{
    /** Token printed when the target has no computed route. */
    public static final String NO_ROUTE = "NO_ROUTE";

    /** Ambient temperature used to decide whether a thermal duty is needed, Celsius. */
    public static final double AMBIENT_TEMPERATURE_C = 25.0;
    /** Standard atmosphere used to decide whether a pressure duty is needed, kPa. */
    public static final double AMBIENT_PRESSURE_KPA = 101.325;

    /** One aggregated apparatus requirement. */
    public record Equipment(String id, int count)
    {
        public Equipment
        {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("equipment id required");
            if (count <= 0) throw new IllegalArgumentException("equipment count must be positive: " + id);
        }
    }

    /**
     * One plan: the route used and the apparatus the route asks for.
     *
     * @param target    substance to produce
     * @param route     first computed route, never null
     * @param equipment aggregated requirements, sorted by id
     */
    public record Plan(String target, Route route, List<Equipment> equipment)
    {
        public Plan
        {
            if (target == null || target.isBlank()) throw new IllegalArgumentException("plan target required");
            if (route == null) throw new IllegalArgumentException("plan route required");
            equipment = equipment == null ? List.of() : List.copyOf(equipment);
        }
    }

    private FlowsheetPlan()
    {
    }

    /** Plan over the first route of a result, or {@code null} when there is no route. */
    public static Plan first(RouteResult result)
    {
        if (result == null || !result.hasRoutes()) return null;
        Route route = result.routes().get(0);
        return new Plan(result.target(), route, equipment(route));
    }

    /** Aggregated apparatus requirement of a route, deterministic order. */
    public static List<Equipment> equipment(Route route)
    {
        if (route == null) return List.of();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (RouteStep step : route.steps())
            for (String id : equipmentFor(step))
                counts.merge(id, 1, Integer::sum);
        List<Equipment> out = new ArrayList<>(counts.size());
        for (Map.Entry<String, Integer> entry : counts.entrySet())
            out.add(new Equipment(entry.getKey(), entry.getValue()));
        out.sort(Comparator.comparing(Equipment::id));
        return List.copyOf(out);
    }

    /**
     * Apparatus one step needs, derived from its declared window only. A step
     * with no declared vessel flag still needs a vessel, so {@code flask} is the
     * documented fallback.
     */
    public static List<String> equipmentFor(RouteStep step)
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
            boolean known = false;
            for (String flag : flags)
            {
                List<String> mapped = equipmentForFlag(flag);
                if (mapped.isEmpty())
                {
                    ids.add(flag.toLowerCase(Locale.ROOT));
                    known = true;
                    continue;
                }
                ids.addAll(mapped);
                known = true;
            }
            if (!known) ids.add("flask");
        }

        if (step.conditions().minTemperatureC() > AMBIENT_TEMPERATURE_C) ids.add("heating_mantle");
        if (step.conditions().maxTemperatureC() < AMBIENT_TEMPERATURE_C) ids.add("cooling_jacket");
        if (step.conditions().minPressureKpa() > AMBIENT_PRESSURE_KPA) ids.add("compressor");
        if (step.conditions().maxPressureKpa() < AMBIENT_PRESSURE_KPA) ids.add("pump");
        if (step.conditions().phase() == com.chemical.reaction.Reaction.ChannelConditions.Phase.GAS)
            ids.add("gas_bottle");
        return List.copyOf(ids);
    }

    /**
     * Apparatus family ids a vessel flag asks for. The mapping only uses
     * families that exist in the shipped apparatus data; an unknown flag returns
     * an empty list and is surfaced by its own id instead.
     */
    private static List<String> equipmentForFlag(String flag)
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

    /**
     * Plain-text plan lines.
     *
     * <p>A result without a route renders the literal {@value #NO_ROUTE} token
     * followed by the {@link RouteResult#message()} reason, so a console or RCON
     * caller can grep the token. A plan renders the steps first and the
     * aggregated apparatus afterwards, and closes with an explicit dry-run
     * line: nothing was placed.</p>
     */
    public static List<String> lines(RouteResult result)
    {
        List<String> lines = new ArrayList<>();
        if (result == null)
        {
            lines.add(NO_ROUTE + ": no route result (the route browser was not queried)");
            return lines;
        }
        Plan plan = first(result);
        if (plan == null)
        {
            lines.add(NO_ROUTE + ": " + result.message());
            lines.add("dry-run: nothing planned for " + result.target() + " and nothing placed");
            return lines;
        }

        Route route = plan.route();
        lines.add("flowsheet plan (dry-run) for " + plan.target() + ": 1 route(s) from RouteBrowser");
        lines.add("route 1: " + route.stepCount() + " step(s), raw materials: "
                + join(route.rawMaterials()));
        if (!route.intermediates().isEmpty())
            lines.add("  intermediates: " + join(route.intermediates()));
        if (!route.catalysts().isEmpty())
            lines.add("  catalysts: " + join(route.catalysts()));

        int number = 1;
        for (RouteStep step : route.steps())
        {
            lines.add("  " + number + ". " + step.flowText());
            String conditions = step.conditions().summary();
            if (!conditions.isEmpty()) lines.add("     conditions: " + conditions);
            if (!step.catalysts().isEmpty()) lines.add("     catalysts: " + step.describeCatalysts());
            lines.add("     needs: " + join(equipmentFor(step)));
            number++;
        }

        lines.add("equipment requirement (dry-run, aggregate): " + plan.equipment().size() + " kind(s)");
        for (Equipment equipment : plan.equipment())
            lines.add("  " + equipment.id() + " x" + equipment.count());
        lines.add("dry-run: 0 blocks placed; this is a plan only (build the devices yourself)");
        return lines;
    }

    private static String join(List<String> values)
    {
        return String.join(", ", values);
    }
}
