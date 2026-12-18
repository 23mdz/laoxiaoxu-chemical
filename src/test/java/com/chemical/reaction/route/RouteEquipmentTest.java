package com.chemical.reaction.route;

import com.chemical.reaction.Reaction;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V16 route-to-equipment advice: step mapping, route aggregation, missing items
 * for a supplied availability set and multi-route comparison.
 */
class RouteEquipmentTest
{
    private static RouteStep step(Reaction reaction)
    {
        return RouteStep.forward(reaction);
    }

    private static Route hotRoute(String target)
    {
        Reaction hot = RouteTestSupport.reaction("req_hot_" + target, "req_a", target,
                List.of("REACTOR"), 80.0, 200.0);
        return RouteTestSupport.route(target, step(hot));
    }

    private static Route plainRoute(String target)
    {
        Reaction plain = RouteTestSupport.reaction("req_plain_" + target, "req_a", target,
                List.of("REACTOR"), 20.0, 200.0);
        return RouteTestSupport.route(target, step(plain));
    }

    @Test
    void vesselFlagsMapToApparatusFamilies()
    {
        assertEquals(List.of("flask"), RouteEquipment.forStep(step(RouteTestSupport.reaction(
                "req_reactor", "a", "b", List.of("REACTOR"), 20.0, 200.0))));
        assertEquals(List.of("flask", "magnetic_stirrer"), RouteEquipment.forStep(step(
                RouteTestSupport.reaction("req_mixes", "a", "b", List.of("REACTOR", "MIXES"),
                        20.0, 200.0))));
        assertEquals(List.of("flask", "distilling_head", "fractionating_column", "condenser"),
                RouteEquipment.forStep(step(RouteTestSupport.reaction("req_distills", "a", "b",
                        List.of("REACTOR", "DISTILLS"), 20.0, 200.0))));
        assertEquals(List.of("flask", "filter", "funnel"), RouteEquipment.forStep(step(
                RouteTestSupport.reaction("req_filters", "a", "b", List.of("REACTOR", "FILTERS"),
                        20.0, 200.0))));
        assertEquals(List.of("flask", "electrolysis_cell"), RouteEquipment.forStep(step(
                RouteTestSupport.reaction("req_electro", "a", "b", List.of("REACTOR", "ELECTROLYSES"),
                        20.0, 200.0))));
        assertEquals(List.of("magnetic_stirrer"), RouteEquipment.forStep(step(
                RouteTestSupport.reaction("req_mixes_only", "a", "b", List.of("MIXES"),
                        20.0, 200.0))));
        assertEquals(List.of("electrolysis_cell"),
                RouteEquipment.equipmentForFlag("electrolyses"));
        assertEquals(List.of(), RouteEquipment.equipmentForFlag(" not_a_flag "));
        assertEquals(List.of(), RouteEquipment.equipmentForFlag(null));
    }

    @Test
    void unknownFlagsArePreservedLowercaseAndEmptyFlagsFallBackToFlask()
    {
        RouteStep custom = step(RouteTestSupport.reaction("req_custom", "a", "b",
                List.of("custom_treatment"), 20.0, 200.0));
        assertTrue(RouteEquipment.forStep(custom).contains("custom_treatment"),
                "an unknown flag must be shown, not silently dropped: " + RouteEquipment.forStep(custom));
        assertFalse(RouteEquipment.forStep(custom).contains("flask"));

        RouteStep noFlags = step(RouteTestSupport.reaction("req_noflags", "a", "b",
                List.of(), 20.0, 200.0));
        assertEquals(List.of("flask"), RouteEquipment.forStep(noFlags));
        assertEquals(List.of(), RouteEquipment.forStep(null));
    }

    @Test
    void thermalPressureAndPhaseDutiesAddEquipment()
    {
        RouteStep hot = step(RouteTestSupport.reaction("req_duty_hot", "a", "b",
                List.of("REACTOR"), 80.0, 200.0));
        assertTrue(RouteEquipment.forStep(hot).contains("heating_mantle"));
        assertFalse(RouteEquipment.forStep(hot).contains("cooling_jacket"));

        RouteStep cold = step(RouteTestSupport.reaction("req_duty_cold", "a", "b",
                List.of("REACTOR"), -50.0, 10.0));
        assertTrue(RouteEquipment.forStep(cold).contains("cooling_jacket"));
        assertFalse(RouteEquipment.forStep(cold).contains("heating_mantle"));

        RouteStep pressurised = step(RouteTestSupport.reaction("req_duty_pressure",
                new String[]{"a"}, new String[]{"b"},
                List.of("REACTOR"), 20.0, 200.0,
                new Reaction.Condition(0.0, 14.0, 200.0, 1000.0), List.of()));
        assertTrue(RouteEquipment.forStep(pressurised).contains("compressor"));
        RouteStep vacuum = step(RouteTestSupport.reaction("req_duty_vacuum",
                new String[]{"a"}, new String[]{"b"},
                List.of("REACTOR"), 20.0, 200.0,
                new Reaction.Condition(0.0, 14.0, 0.0, 50.0), List.of()));
        assertTrue(RouteEquipment.forStep(vacuum).contains("pump"));

        Reaction.ChannelConditions gas = new Reaction.ChannelConditions(
                List.of(), 0.0, 14.0, List.of(),
                Reaction.ChannelConditions.MIN_TEMPERATURE_C,
                Reaction.ChannelConditions.MAX_TEMPERATURE_C,
                0.0, List.of(), List.of(), Reaction.ChannelConditions.Phase.GAS);
        Reaction gasReaction = RouteTestSupport.channelReaction("req_gas", "gas", "a", "b",
                List.of("REACTOR"), gas);
        RouteStep gasStep = RouteStep.forward(gasReaction, gasReaction.channels().get(0));
        List<String> gasEquipment = RouteEquipment.forStep(gasStep);
        assertTrue(gasEquipment.contains("gas_bottle"), gasEquipment.toString());
        assertTrue(gasEquipment.contains("flask"), gasEquipment.toString());
    }

    @Test
    void requiredAggregatesRepeatedEquipmentAndSortsById()
    {
        Reaction first = RouteTestSupport.reaction("req_agg_first", "a", "m",
                List.of("REACTOR"), 80.0, 200.0);
        Reaction second = RouteTestSupport.reaction("req_agg_second", "m", "t",
                List.of("REACTOR"), 80.0, 200.0);
        Route route = RouteTestSupport.route("t", step(first), step(second));

        List<RouteEquipment.Item> required = RouteEquipment.required(route);
        assertEquals(List.of(new RouteEquipment.Item("flask", 2),
                new RouteEquipment.Item("heating_mantle", 2)), required);
        for (int i = 1; i < required.size(); i++)
            assertTrue(required.get(i - 1).id().compareTo(required.get(i).id()) < 0,
                    "requirements must be sorted by id");
        assertEquals(List.of(), RouteEquipment.required(null));
    }

    @Test
    void adviceReportsMissingItemsAndCoverage()
    {
        Route route = hotRoute("t");
        RouteEquipment.Advice none = RouteEquipment.advice(route, Set.of());
        assertEquals(2, none.required().size());
        assertEquals(2, none.missing().size());
        assertEquals(List.of("flask", "heating_mantle"), none.missingIds());
        assertFalse(none.complete());
        assertEquals(0.0, none.coverage(), 0.0);

        RouteEquipment.Advice partial = RouteEquipment.advice(route, Set.of("FLASK"));
        assertEquals(List.of("heating_mantle"), partial.missingIds());
        assertFalse(partial.complete());
        assertEquals(0.5, partial.coverage(), 0.0001);
        assertEquals(Set.of("flask"), partial.available());

        RouteEquipment.Advice complete = RouteEquipment.advice(route, Set.of("flask", "heating_mantle"));
        assertTrue(complete.complete());
        assertEquals(1.0, complete.coverage(), 0.0);
        assertTrue(complete.missing().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> RouteEquipment.advice(null, Set.of()));
    }

    @Test
    void comparisonComputesCommonUnionAndSharedMissingEquipment()
    {
        Route hot = hotRoute("t_hot");
        Route plain = plainRoute("t_plain");
        RouteEquipment.Comparison partial = RouteEquipment.compare(List.of(hot, plain), Set.of("flask"));

        assertEquals(2, partial.advices().size());
        assertFalse(partial.empty());
        assertFalse(partial.identical());
        assertEquals(List.of(new RouteEquipment.Item("flask", 1)), partial.common());
        assertEquals(List.of(new RouteEquipment.Item("flask", 1),
                new RouteEquipment.Item("heating_mantle", 1)), partial.union());
        assertTrue(partial.missingEverywhere().isEmpty(), "flask is available on every route");
        assertEquals(List.of("heating_mantle"), partial.advices().get(0).missingIds());
        assertTrue(partial.advices().get(1).complete());

        RouteEquipment.Comparison none = RouteEquipment.compare(List.of(hot, plain), Set.of());
        assertEquals(List.of("flask"), none.missingEverywhere());
        assertEquals(List.of("flask", "heating_mantle"), none.advices().get(0).missingIds());
        assertFalse(none.identical());
    }

    @Test
    void comparisonOfIdenticalOrEmptyRoutesIsWellDefined()
    {
        Route plain = plainRoute("t_same");
        RouteEquipment.Comparison same = RouteEquipment.compare(List.of(plain, plain), Set.of("flask"));
        assertTrue(same.identical());
        assertTrue(same.missingEverywhere().isEmpty());
        assertEquals(List.of(new RouteEquipment.Item("flask", 1)), same.common());
        assertEquals(same.common(), same.union());

        RouteEquipment.Comparison empty = RouteEquipment.compare(List.of(), Set.of());
        assertTrue(empty.empty());
        assertTrue(empty.identical());
        assertTrue(empty.common().isEmpty());
        assertTrue(empty.union().isEmpty());
        assertTrue(empty.missingEverywhere().isEmpty());
        assertTrue(RouteEquipment.compare(null, null).empty());
    }
}
