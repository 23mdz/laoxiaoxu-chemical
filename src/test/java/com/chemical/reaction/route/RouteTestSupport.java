package com.chemical.reaction.route;

import com.chemical.reaction.Reaction;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Shared builders for the V16 route-search tests (not a test class). */
public final class RouteTestSupport
{
    private RouteTestSupport()
    {
    }

    public static Reaction.Amount amount(String id)
    {
        return new Reaction.Amount(id, 10.0, 0.0, 1.0, "container");
    }

    public static List<Reaction.Amount> amounts(String... ids)
    {
        List<Reaction.Amount> out = new ArrayList<>();
        for (String id : ids) out.add(amount(id));
        return out;
    }

    public static Reaction.Kinetics kinetics(boolean reversible)
    {
        return new Reaction.Kinetics(1.0e-3, 50.0, reversible, 4.0, Map.of(), Reaction.Solver.ODE);
    }

    public static Reaction reaction(String id, String input, String output, List<String> flags,
                                    double minT, double maxT)
    {
        return reaction(id, new String[]{input}, new String[]{output}, flags, minT, maxT,
                null, List.of());
    }

    public static Reaction reaction(String id, String[] inputs, String[] outputs, List<String> flags,
                                    double minT, double maxT)
    {
        return reaction(id, inputs, outputs, flags, minT, maxT, null, List.of());
    }

    public static Reaction reaction(String id, String[] inputs, String[] outputs, List<String> flags,
                                    double minT, double maxT, Reaction.Condition condition,
                                    List<Reaction.Catalyst> catalystSpecs)
    {
        return new Reaction(id, id, id, "none", amounts(inputs), List.of(), flags, minT, maxT,
                false, false, false, 100, 0.0, kinetics(false), condition, amounts(outputs),
                0, catalystSpecs, List.of());
    }

    public static Reaction channelReaction(String id, String channelId, String input, String output,
                                           List<String> flags, Reaction.ChannelConditions conditions)
    {
        Reaction.Channel channel = new Reaction.Channel(channelId, channelId, channelId,
                amounts(input), amounts(output), List.of(), kinetics(false), 0.0, conditions);
        return new Reaction(id, id, id, "none", List.of(), List.of(), flags,
                Reaction.ChannelConditions.MIN_TEMPERATURE_C,
                Reaction.ChannelConditions.MAX_TEMPERATURE_C,
                false, false, false, 100, 0.0, null, null, List.of(), 0, List.of(),
                List.of(channel));
    }

    public static Route route(String target, RouteStep... steps)
    {
        return Route.of(target, List.of(steps));
    }

    public static RouteSearch.Query satisfiedQuery(String target)
    {
        return RouteSearch.Query.of(target)
                .withEnvironment(new RouteSearch.Environment(25.0, 101.325, Set.of()))
                .withAvailableEquipment(Set.of("flask"));
    }
}
