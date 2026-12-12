package com.chemical.command;

import com.chemical.reaction.Reaction;
import com.chemical.reaction.route.Route;
import com.chemical.reaction.route.RouteConditions;
import com.chemical.reaction.route.RouteResult;
import com.chemical.reaction.route.RouteStep;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P6c: the dry-run plan built from the first {@code RouteBrowser} route.
 *
 * <p>The plan is pure text: it turns a route into steps plus an apparatus
 * requirement derived only from the declared window (vessel flags, temperature,
 * pressure, phase). These tests build the routes explicitly, so they assert the
 * mapping without any world or player.</p>
 */
class FlowsheetPlanTest
{
    private static Reaction.Amount amount(String id)
    {
        return new Reaction.Amount(id, 10.0, 0.0, 1.0, "container");
    }

    private static Reaction reaction(String id, String input, String output, List<String> flags,
                                     double minT, double maxT, Reaction.Condition condition)
    {
        return new Reaction(id, id, id, "none", List.of(amount(input)), List.of(), flags,
                minT, maxT, false, false, false, 100, -10.0,
                new Reaction.Kinetics(1.0e-3, 50.0, false, 4.0, Map.of(), Reaction.Solver.ODE),
                condition, List.of(amount(output)), 0, List.of(), List.of());
    }

    private static Route route()
    {
        RouteStep first = RouteStep.forward(reaction("rt_plan_a_to_b", "rt_plan_a", "rt_plan_b",
                List.of("REACTOR"), 20.0, 200.0, null));
        RouteStep second = RouteStep.forward(reaction("rt_plan_b_to_c", "rt_plan_b", "rt_plan_c",
                List.of("DISTILLS"), 110.0, 250.0, new Reaction.Condition(0.0, 14.0, 60.0, 50.0)));
        return Route.of("rt_plan_c", List.of(first, second));
    }

    private static RouteResult found(Route route)
    {
        return new RouteResult(route.target(), RouteResult.Status.FOUND, List.of(route), false,
                Set.of("rt_plan_a"), 4);
    }

    @Test
    void noRoutePrintsTheNoRouteToken()
    {
        List<String> lines = FlowsheetPlan.lines(
                new RouteResult("rt_plan_missing", RouteResult.Status.UNKNOWN_TARGET,
                        List.of(), false, Set.of(), 4));
        assertTrue(lines.get(0).startsWith(FlowsheetPlan.NO_ROUTE + ":"), lines.get(0));
        assertTrue(lines.get(0).contains("unknown target"), lines.get(0));
        assertTrue(String.join("\n", lines).contains("nothing planned"), String.join("\n", lines));
        assertFalse(String.join("\n", lines).contains("equipment requirement"),
                "no equipment may be planned without a route");
    }

    @Test
    void targetWithNoRoutePrintsTheTokenToo()
    {
        List<String> lines = FlowsheetPlan.lines(
                new RouteResult("rt_plan_c", RouteResult.Status.NO_ROUTE, List.of(), false,
                        Set.of("rt_plan_a"), 2));
        assertTrue(lines.get(0).startsWith(FlowsheetPlan.NO_ROUTE + ":"), lines.get(0));
        assertTrue(lines.get(0).contains("no route to rt_plan_c"), lines.get(0));
    }

    @Test
    void nullResultStillPrintsTheToken()
    {
        List<String> lines = FlowsheetPlan.lines(null);
        assertEquals(1, lines.size());
        assertTrue(lines.get(0).startsWith(FlowsheetPlan.NO_ROUTE + ":"), lines.get(0));
    }

    @Test
    void noPlanForNoRoute()
    {
        assertNull(FlowsheetPlan.first(null));
        assertNull(FlowsheetPlan.first(new RouteResult("x", RouteResult.Status.NO_ROUTE,
                List.of(), false, Set.of(), 4)));
    }

    @Test
    void firstRouteIsTheOnlyPlannedRoute()
    {
        Route route = route();
        Route alternative = Route.of("rt_plan_c", List.of(RouteStep.forward(
                reaction("rt_plan_alt", "rt_plan_a", "rt_plan_c", List.of("REACTOR"),
                        25.0, 25.0, null))));
        RouteResult result = new RouteResult("rt_plan_c", RouteResult.Status.FOUND,
                List.of(route, alternative), false, Set.of("rt_plan_a"), 4);
        FlowsheetPlan.Plan plan = FlowsheetPlan.first(result);
        assertTrue(plan != null, "a found result must produce a plan");
        assertSame(route, plan.route(), "the plan must use the first computed route");
        assertTrue(plan.equipment().size() > 0, "the plan must list apparatus requirements");
        String all = String.join("\n", FlowsheetPlan.lines(result));
        assertTrue(all.contains("1 route(s) from RouteBrowser"), all);
        assertFalse(all.contains("rt_plan_alt"), "only the first route is planned: " + all);
    }

    @Test
    void planLinesShowStepsAndDryRunEquipment()
    {
        String all = String.join("\n", FlowsheetPlan.lines(found(route())));
        assertTrue(all.contains("flowsheet plan (dry-run) for rt_plan_c: 1 route(s) from RouteBrowser"), all);
        assertTrue(all.contains("route 1: 2 step(s), raw materials: rt_plan_a"), all);
        assertTrue(all.contains("1. rt_plan_a"), all);
        assertTrue(all.contains("2. rt_plan_b"), all);
        assertTrue(all.contains("needs:"), all);
        assertTrue(all.contains("equipment requirement (dry-run, aggregate)"), all);
        assertTrue(all.contains("dry-run: 0 blocks placed"), all);
        assertTrue(all.contains("intermediates: rt_plan_b"), all);
    }

    @Test
    void equipmentIsDerivedFromTheDeclaredWindow()
    {
        RouteStep step = RouteStep.forward(reaction("rt_eq_react", "rt_eq_a", "rt_eq_b",
                List.of("REACTOR"), 120.0, 300.0, new Reaction.Condition(0.0, 14.0, 130.0, 90.0)));
        List<String> ids = FlowsheetPlan.equipmentFor(step);
        assertTrue(ids.contains("flask"), "REACTOR needs a vessel: " + ids);
        assertTrue(ids.contains("heating_mantle"), "a window above ambient needs heating: " + ids);
        assertTrue(ids.contains("compressor"), "a window above ambient pressure needs compression: " + ids);
        assertFalse(ids.contains("cooling_jacket"), "nothing cools a hot window: " + ids);
    }

    @Test
    void subAmbientWindowNeedsCoolingAndVacuum()
    {
        RouteStep step = RouteStep.forward(reaction("rt_eq_cool", "rt_eq_a", "rt_eq_b",
                List.of("MIXES"), -20.0, 10.0, new Reaction.Condition(0.0, 14.0, 0.0, 60.0)));
        List<String> ids = FlowsheetPlan.equipmentFor(step);
        assertTrue(ids.contains("magnetic_stirrer"), "MIXES needs a stirrer: " + ids);
        assertTrue(ids.contains("cooling_jacket"), "a window below ambient needs cooling: " + ids);
        assertTrue(ids.contains("pump"), "a window below ambient pressure needs a vacuum pump: " + ids);
        assertFalse(ids.contains("heating_mantle"), "nothing heats a cold window: " + ids);
    }

    @Test
    void distillationFlagsMapToRealApparatusFamilies()
    {
        RouteStep step = RouteStep.forward(reaction("rt_eq_distill", "rt_eq_a", "rt_eq_b",
                List.of("DISTILLS"), 25.0, 25.0, null));
        List<String> ids = FlowsheetPlan.equipmentFor(step);
        assertTrue(ids.contains("distilling_head"), ids.toString());
        assertTrue(ids.contains("fractionating_column"), ids.toString());
        assertTrue(ids.contains("condenser"), ids.toString());
        assertFalse(ids.contains("heating_mantle"), "25 C is the ambient boundary, no duty: " + ids);
    }

    @Test
    void unknownVesselFlagIsSurfacedByItsOwnId()
    {
        RouteStep step = RouteStep.forward(reaction("rt_eq_custom", "rt_eq_a", "rt_eq_b",
                List.of("CUSTOM_TREATMENT"), 25.0, 25.0, null));
        assertTrue(FlowsheetPlan.equipmentFor(step).contains("custom_treatment"),
                "an unknown flag must be shown, not silently dropped: " + FlowsheetPlan.equipmentFor(step));
    }

    @Test
    void stepWithoutVesselFlagsFallsBackToAFlask()
    {
        RouteStep step = RouteStep.forward(reaction("rt_eq_bare", "rt_eq_a", "rt_eq_b",
                List.of(), 25.0, 25.0, null));
        assertEquals(List.of("flask"), FlowsheetPlan.equipmentFor(step));
    }

    @Test
    void gasPhaseAsksForAGasBottle()
    {
        RouteConditions conditions = new RouteConditions(25.0, 25.0, 0.0, 14.0, 0.0, Double.MAX_VALUE,
                List.of(), List.of(), 0.0, List.of(), List.of(),
                Reaction.ChannelConditions.Phase.GAS, List.of("REACTOR"));
        RouteStep step = new RouteStep("rt_eq_gas", null, "gas", "gas", RouteStep.Direction.FORWARD,
                false, List.of(amount("rt_eq_a")), List.of(amount("rt_eq_b")), List.of(), 0.0, conditions);
        assertTrue(FlowsheetPlan.equipmentFor(step).contains("gas_bottle"),
                FlowsheetPlan.equipmentFor(step).toString());
    }

    @Test
    void equipmentIsAggregatedAndSortedById()
    {
        Route route = route();
        List<FlowsheetPlan.Equipment> equipment = FlowsheetPlan.equipment(route);
        List<String> ids = new ArrayList<>();
        for (FlowsheetPlan.Equipment item : equipment) ids.add(item.id());
        List<String> sorted = new ArrayList<>(ids);
        sorted.sort(String::compareTo);
        assertEquals(sorted, ids, "equipment must be sorted by id");
        for (FlowsheetPlan.Equipment item : equipment)
            assertTrue(item.count() > 0, "every requirement has a positive count");
        assertTrue(equipment.stream().anyMatch(item -> item.id().equals("flask") && item.count() == 1), ids.toString());
        assertTrue(equipment.stream().anyMatch(item -> item.id().equals("condenser")), ids.toString());
    }

    @Test
    void equipmentIdsAreUnique()
    {
        List<FlowsheetPlan.Equipment> equipment = FlowsheetPlan.equipment(route());
        assertEquals(equipment.size(),
                equipment.stream().map(FlowsheetPlan.Equipment::id).distinct().count());
    }
}
