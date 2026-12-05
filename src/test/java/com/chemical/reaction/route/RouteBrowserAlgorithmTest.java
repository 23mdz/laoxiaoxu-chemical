package com.chemical.reaction.route;

import com.chemical.reaction.Reaction;
import com.chemical.reaction.Reaction.Solver;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Algorithm-level tests for {@link RouteBrowser} on a synthetic network.
 *
 * <p>The real-data test proves the shipped data is understood; these cases pin
 * the behaviour a data pack relies on: cycles terminate, routes are
 * deduplicated and ordered, caps are reported, condition filters gate steps and
 * reversible steps can run backwards. Nothing here depends on Minecraft, so the
 * cases run in milliseconds.</p>
 */
class RouteBrowserAlgorithmTest
{
    private static Reaction.Amount amount(String id)
    {
        return new Reaction.Amount(id, 10.0, 0.0, 1.0, "container");
    }

    private static List<Reaction.Amount> amounts(String... ids)
    {
        List<Reaction.Amount> out = new ArrayList<>();
        for (String id : ids) out.add(amount(id));
        return out;
    }

    private static Reaction.Kinetics kinetics(boolean reversible)
    {
        return new Reaction.Kinetics(1.0e-3, 50.0, reversible, 4.0, Map.of(), Solver.ODE);
    }

    private static Reaction reaction(String id, List<Reaction.Amount> inputs,
                                     List<Reaction.Amount> outputs, double minT, double maxT,
                                     boolean reversible, List<String> flags)
    {
        return new Reaction(id, id, id, "none", inputs, List.of(), flags, minT, maxT,
                false, false, false, 100, -10.0, kinetics(reversible), null,
                outputs, 0, List.of(), List.of());
    }

    private static Reaction reaction(String id, String[] inputs, String[] outputs)
    {
        return reaction(id, amounts(inputs), amounts(outputs), 20.0, 200.0, false, List.of("REACTOR"));
    }

    private static Reaction.Channel channel(String id, List<Reaction.Amount> inputs,
                                            List<Reaction.Amount> outputs,
                                            Reaction.ChannelConditions conditions, boolean reversible)
    {
        return new Reaction.Channel(id, id, id, inputs, outputs, List.of(),
                kinetics(reversible), -10.0, conditions);
    }

    private static Reaction channelReaction(String id, Reaction.Channel... channels)
    {
        return new Reaction(id, id, id, "none", List.of(), List.of(), List.of("REACTOR"),
                20.0, 200.0, false, false, false, 100, 0.0, null, null,
                List.of(), 0, List.of(), List.of(channels));
    }

    @Test
    void findsBothRoutesThroughASharedStep()
    {
        RouteBrowser browser = RouteBrowser.of(List.of(
                reaction("r_a_to_c", new String[]{"a"}, new String[]{"c"}),
                reaction("r_b_to_c", new String[]{"b"}, new String[]{"c"}),
                reaction("r_c_to_d", new String[]{"c"}, new String[]{"d"})));
        RouteResult result = browser.routes(RouteQuery.of("d")
                .withRawMaterials(Set.of("a", "b")).withMaxSteps(4).withMaxRoutes(10));
        assertEquals(RouteResult.Status.FOUND, result.status(), result.message());
        assertEquals(2, result.routes().size(), "a and b both reach c and then d");
        for (Route route : result.routes())
        {
            assertEquals(2, route.stepCount());
            assertEquals(1, route.rawMaterials().size());
            assertTrue(route.rawMaterials().contains("a") || route.rawMaterials().contains("b"));
            assertTrue(route.steps().get(1).id().equals("r_c_to_d"), "d producer must be last");
            assertEquals(List.of("c"), route.intermediates());
        }
        assertEquals("d", result.routes().get(0).target());
    }

    @Test
    void capsAndMissingRoutesAreExplicit()
    {
        RouteBrowser browser = RouteBrowser.of(List.of(
                reaction("r_a_to_c", new String[]{"a"}, new String[]{"c"}),
                reaction("r_b_to_c", new String[]{"b"}, new String[]{"c"})));
        RouteResult capped = browser.routes(RouteQuery.of("c")
                .withRawMaterials(Set.of("a", "b")).withMaxRoutes(1));
        assertEquals(RouteResult.Status.FOUND, capped.status());
        assertEquals(1, capped.routes().size());
        assertTrue(capped.truncated(), "hitting the route cap must be reported");

        RouteResult tooShort = browser.routes(RouteQuery.of("c")
                .withRawMaterials(Set.of("a", "b")).withMaxSteps(1));
        assertEquals(RouteResult.Status.FOUND, tooShort.status());
        assertEquals(1, tooShort.routes().get(0).stepCount());

        RouteResult unknown = browser.routes(RouteQuery.of("zzz"));
        assertEquals(RouteResult.Status.UNKNOWN_TARGET, unknown.status());
        assertEquals(RouteResult.Status.TARGET_IS_RAW_MATERIAL,
                browser.routes(RouteQuery.of("a").withRawMaterials(Set.of("a"))).status());
        assertEquals(RouteResult.Status.NO_ROUTE,
                browser.routes(RouteQuery.of("c").withRawMaterials(Set.of("x"))).status());
    }

    @Test
    void cyclesTerminateAndDoNotReportFalseRoutes()
    {
        RouteBrowser browser = RouteBrowser.of(List.of(
                reaction("r_y_to_x", new String[]{"y"}, new String[]{"x"}),
                reaction("r_x_to_y", new String[]{"x"}, new String[]{"y"})));
        // neither x nor y is a natural root: the only path is the cycle
        assertEquals(Set.of(), browser.naturalRawMaterials());
        long start = System.nanoTime();
        RouteResult result = browser.routes(RouteQuery.of("x").withMaxSteps(8));
        long millis = (System.nanoTime() - start) / 1_000_000L;
        assertEquals(RouteResult.Status.NO_ROUTE, result.status());
        assertTrue(millis < 2_000, "cycle search must terminate quickly, took " + millis + " ms");
    }

    @Test
    void conditionFiltersGateIndividualSteps()
    {
        Reaction cold = reaction("r_cold", amounts("a"), amounts("c"), 0.0, 100.0, false,
                List.of("REACTOR"));
        Reaction hot = reaction("r_hot", amounts("b"), amounts("c"), 150.0, 300.0, false,
                List.of("REACTOR"));
        RouteBrowser browser = RouteBrowser.of(List.of(cold, hot));

        RouteResult at50 = browser.routes(RouteQuery.of("c").withRawMaterials(Set.of("a", "b"))
                .withFilter(new RouteFilter(50.0, null, null, Set.of())));
        assertEquals(1, at50.routes().size());
        assertTrue(at50.routes().get(0).steps().get(0).id().equals("r_cold"));

        RouteResult at200 = browser.routes(RouteQuery.of("c").withRawMaterials(Set.of("a", "b"))
                .withFilter(new RouteFilter(200.0, null, null, Set.of())));
        assertEquals(1, at200.routes().size());
        assertTrue(at200.routes().get(0).steps().get(0).id().equals("r_hot"));

        RouteResult at500 = browser.routes(RouteQuery.of("c").withRawMaterials(Set.of("a", "b"))
                .withFilter(new RouteFilter(500.0, null, null, Set.of())));
        assertEquals(RouteResult.Status.NO_ROUTE, at500.status());

        RouteResult wrongFlags = browser.routes(RouteQuery.of("c").withRawMaterials(Set.of("a", "b"))
                .withFilter(new RouteFilter(null, null, null, Set.of("FLOWSHEET"))));
        assertEquals(RouteResult.Status.NO_ROUTE, wrongFlags.status(),
                "the steps need a REACTOR flag the caller does not offer");
        RouteResult rightFlags = browser.routes(RouteQuery.of("c").withRawMaterials(Set.of("a", "b"))
                .withFilter(new RouteFilter(null, null, null, Set.of("REACTOR"))));
        assertTrue(rightFlags.hasRoutes());
    }

    @Test
    void channelConditionsFilterSolventAndPh()
    {
        Reaction.ChannelConditions water = new Reaction.ChannelConditions(
                List.of("water"), 4.0, 7.0, List.of("hydroxyl"), 20.0, 90.0, 0.0,
                List.of(), List.of(), Reaction.ChannelConditions.Phase.AQUEOUS);
        Reaction.ChannelConditions hexane = new Reaction.ChannelConditions(
                List.of("hexane"), 0.0, 14.0, List.of(), 20.0, 90.0, 0.0,
                List.of(), List.of(), Reaction.ChannelConditions.Phase.ANY);
        RouteBrowser browser = RouteBrowser.of(List.of(channelReaction("r_channels",
                channel("aqueous", amounts("a"), amounts("c"), water, false),
                channel("organic", amounts("a"), amounts("c"), hexane, false))));

        RouteResult inWater = browser.routes(RouteQuery.of("c").withRawMaterials(Set.of("a"))
                .withFilter(new RouteFilter(50.0, 6.0, "water", Set.of())));
        assertEquals(1, inWater.routes().size());
        assertTrue(inWater.routes().get(0).steps().get(0).channelId().equals("aqueous"));
        assertEquals("aqueous", inWater.routes().get(0).steps().get(0).channelId());

        RouteResult inHexane = browser.routes(RouteQuery.of("c").withRawMaterials(Set.of("a"))
                .withFilter(new RouteFilter(50.0, 6.0, "hexane", Set.of())));
        assertEquals(1, inHexane.routes().size());
        assertEquals("organic", inHexane.routes().get(0).steps().get(0).channelId());

        RouteResult badPh = browser.routes(RouteQuery.of("c").withRawMaterials(Set.of("a"))
                .withFilter(new RouteFilter(50.0, 1.0, "water", Set.of())));
        assertEquals(RouteResult.Status.NO_ROUTE, badPh.status(),
                "both channels declare a pH window that pH 1 fails");
    }

    @Test
    void reversibleStepsProduceTheirReactants()
    {
        Reaction ester = reaction("r_ester", amounts("acid", "alcohol"),
                amounts("ester", "water"), 60.0, 150.0, true, List.of("REACTOR"));
        RouteBrowser browser = RouteBrowser.of(List.of(ester));

        RouteResult forward = browser.routes(RouteQuery.of("ester").withRawMaterials(
                Set.of("acid", "alcohol", "water")));
        assertEquals(RouteResult.Status.FOUND, forward.status());
        assertFalse(forward.routes().get(0).steps().get(0).isReverse());

        RouteResult reverse = browser.routes(RouteQuery.of("alcohol").withMaxSteps(1)
                .withRawMaterials(Set.of("ester", "water")));
        assertEquals(RouteResult.Status.FOUND, reverse.status(), reverse.message());
        RouteStep step = reverse.routes().get(0).steps().get(0);
        assertTrue(step.isReverse());
        assertTrue(step.produces("alcohol"));
        assertTrue(step.consumes("ester"));
        assertTrue(step.enthalpyKj() > 0.0, "reverse enthalpy is sign-flipped");
    }

    @Test
    void multiInputStepsMergeSubRoutesInDependencyOrder()
    {
        RouteBrowser browser = RouteBrowser.of(List.of(
                reaction("r_a_to_c", new String[]{"a"}, new String[]{"c"}),
                reaction("r_b_to_d", new String[]{"b"}, new String[]{"d"}),
                reaction("r_cd_to_e", new String[]{"c", "d"}, new String[]{"e"})));
        RouteResult result = browser.routes(RouteQuery.of("e").withMaxSteps(4)
                .withRawMaterials(Set.of("a", "b")));
        assertEquals(RouteResult.Status.FOUND, result.status(), result.message());
        assertEquals(1, result.routes().size());
        Route route = result.routes().get(0);
        assertEquals(3, route.stepCount());
        assertEquals(Set.of("a", "b"), new java.util.HashSet<>(route.rawMaterials()));
        assertEquals(Set.of("c", "d"), new java.util.HashSet<>(route.intermediates()));
        // the merge step must come last and both producers before it
        assertEquals("r_cd_to_e", route.steps().get(2).id());
        assertEquals(Set.of("r_a_to_c", "r_b_to_d"), new java.util.HashSet<>(
                List.of(route.steps().get(0).id(), route.steps().get(1).id())));
    }

    @Test
    void repeatedQueriesAreDeterministic()
    {
        RouteBrowser browser = RouteBrowser.of(List.of(
                reaction("r_a_to_c", new String[]{"a"}, new String[]{"c"}),
                reaction("r_b_to_c", new String[]{"b"}, new String[]{"c"}),
                reaction("r_c_to_d", new String[]{"c"}, new String[]{"d"})));
        RouteQuery query = RouteQuery.of("d").withRawMaterials(Set.of("a", "b")).withMaxSteps(4);
        RouteResult first = browser.routes(query);
        RouteResult second = browser.routes(query);
        assertEquals(first.routes().size(), second.routes().size());
        for (int i = 0; i < first.routes().size(); i++)
            assertEquals(first.routes().get(i).key(), second.routes().get(i).key());
    }
}
