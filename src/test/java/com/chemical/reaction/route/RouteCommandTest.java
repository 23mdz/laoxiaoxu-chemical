package com.chemical.reaction.route;

import com.chemical.command.ChemicalCommands;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code /chemical routes <target> [maxSteps]} executed through the real
 * Brigadier tree with a console-style {@link CommandSourceStack}: permission 2,
 * no player, no level.
 *
 * <p>This is the dedicated-server / RCON path: the command must not call
 * {@code getPlayerOrException()}. The reaction network is a small synthetic set
 * registered for the test (removed again afterwards), so the assertions do not
 * depend on test ordering or on other classes registering real data.</p>
 */
class RouteCommandTest
{
    private static final List<String> REGISTERED = new ArrayList<>();
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    private static Reaction.Amount amount(String id)
    {
        return new Reaction.Amount(id, 10.0, 0.0, 1.0, "container");
    }

    private static Reaction.Kinetics kinetics(boolean reversible)
    {
        return new Reaction.Kinetics(1.0e-3, 50.0, reversible, 4.0, Map.of(), Reaction.Solver.ODE);
    }

    private static Reaction reaction(String id, String[] inputs, String[] outputs,
                                     double minT, double maxT)
    {
        return new Reaction(id, id, id, "none", amounts(inputs), List.of(), List.of("REACTOR"),
                minT, maxT, false, false, false, 100, -10.0, kinetics(false), null,
                amounts(outputs), 0, List.of(), List.of());
    }

    private static Reaction channelReaction(String id, String channelId,
                                            double minT, double maxT, String solvent)
    {
        Reaction.ChannelConditions conditions = new Reaction.ChannelConditions(
                List.of(solvent), 0.0, 14.0, List.of(), minT, maxT, 0.0,
                List.of(), List.of(), Reaction.ChannelConditions.Phase.ANY);
        Reaction.Channel channel = new Reaction.Channel(channelId, channelId, channelId,
                amounts(new String[]{"rt_cmd_cat"}), amounts(new String[]{"rt_cmd_channel_product"}),
                List.of(new Reaction.Catalyst("rt_cmd_cat2", 5.0, 0.9)), kinetics(false),
                -5.0, conditions);
        return new Reaction(id, id, id, "none", List.of(), List.of(), List.of("REACTOR"),
                10.0, 300.0, false, false, false, 100, 0.0, null, null,
                List.of(), 0, List.of(), List.of(channel));
    }

    private static List<Reaction.Amount> amounts(String[] ids)
    {
        List<Reaction.Amount> out = new ArrayList<>();
        for (String id : ids) out.add(amount(id));
        return out;
    }

    private static void register(Reaction reaction)
    {
        ReactionRegistry.register(reaction);
        REGISTERED.add(reaction.id());
    }

    @BeforeAll
    static void registerNetwork()
    {
        register(reaction("rt_cmd_a_to_c", new String[]{"rt_cmd_a"}, new String[]{"rt_cmd_c"},
                20.0, 200.0));
        register(reaction("rt_cmd_c_to_d", new String[]{"rt_cmd_c"}, new String[]{"rt_cmd_d"},
                20.0, 200.0));
        register(reaction("rt_cmd_hot_only", new String[]{"rt_cmd_x"}, new String[]{"rt_cmd_c"},
                500.0, 800.0));
        register(channelReaction("rt_cmd_channels", "wet", 40.0, 120.0, "water"));
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    @AfterAll
    static void unregisterNetwork()
    {
        for (String id : REGISTERED) ReactionRegistry.remove(id);
        REGISTERED.clear();
    }

    /** A console/RCON-like source: permission 2, no player, no level, no server. */
    private static CommandSourceStack consoleSource(List<String> messages)
    {
        CommandSource source = new CommandSource()
        {
            @Override
            public void sendSystemMessage(Component component)
            {
                messages.add(component.getString());
            }

            @Override
            public boolean acceptsSuccess()
            {
                return true;
            }

            @Override
            public boolean acceptsFailure()
            {
                return true;
            }

            @Override
            public boolean shouldInformAdmins()
            {
                return false;
            }
        };
        return new CommandSourceStack(source, Vec3.ZERO, Vec2.ZERO, null,
                2, "console", Component.literal("console"), null, null);
    }

    private static List<String> execute(String command)
    {
        List<String> messages = new ArrayList<>();
        try
        {
            dispatcher.execute(command, consoleSource(messages));
        }
        catch (Exception e)
        {
            throw new AssertionError("command failed: /" + command, e);
        }
        return messages;
    }

    @Test
    void consoleSourcePrintsMultiStepRoutes()
    {
        List<String> messages = execute("chemical routes rt_cmd_d");
        assertFalse(messages.isEmpty(), "the command must answer the console");
        assertTrue(messages.get(0).contains("routes to rt_cmd_d"),
                "header must name the target: " + messages.get(0));
        String all = String.join("\n", messages);
        assertTrue(all.contains("route 1"), "the route must be listed");
        assertTrue(all.contains("rt_cmd_a_to_c"), "first step must be shown");
        assertTrue(all.contains("rt_cmd_c_to_d"), "second step must be shown");
        assertTrue(all.contains("2 step(s)"), "the route step count must be shown");
        assertTrue(all.contains("rt_cmd_a"), "the raw material must be shown");
    }

    @Test
    void maxStepsArgumentLimitsTheSearch()
    {
        List<String> twoSteps = execute("chemical routes rt_cmd_d 2");
        assertTrue(String.join("\n", twoSteps).contains("rt_cmd_d"));

        List<String> oneStep = execute("chemical routes rt_cmd_d 1");
        String all = String.join("\n", oneStep);
        assertTrue(all.contains("no route to rt_cmd_d"),
                "maxSteps=1 cannot reach a two-step target: " + all);
        assertFalse(all.contains("route 1"), "no route body expected when the search is capped");
    }

    @Test
    void unknownTargetAndRawMaterialAreReportedExplicitly()
    {
        String unknown = String.join("\n", execute("chemical routes rt_cmd_does_not_exist"));
        assertTrue(unknown.contains("unknown target"), unknown);

        String raw = String.join("\n", execute("chemical routes rt_cmd_a"));
        assertTrue(raw.contains("raw material"), raw);
        assertFalse(raw.contains("route 1"), "a raw material has no route body");
    }

    @Test
    void channelAndConditionDetailsArePrinted()
    {
        String all = String.join("\n", execute("chemical routes rt_cmd_channel_product"));
        assertTrue(all.contains("rt_cmd_channels#wet"), "the channel step id must be shown: " + all);
        assertTrue(all.contains("conditions:"), "the condition window must be shown: " + all);
        assertTrue(all.contains("water"), "the declared solvent must be shown: " + all);
        assertTrue(all.contains("catalysts:"), "the catalyst charge must be shown: " + all);
        assertTrue(all.contains("rt_cmd_cat2"), "the catalyst id must be shown: " + all);
    }

    @Test
    void maxStepsOutOfRangeIsRejectedByTheArgument()
    {
        List<String> messages = new ArrayList<>();
        boolean rejected = false;
        try
        {
            dispatcher.execute("chemical routes rt_cmd_d 99", consoleSource(messages));
        }
        catch (com.mojang.brigadier.exceptions.CommandSyntaxException e)
        {
            rejected = true;
        }
        catch (Exception e)
        {
            throw new AssertionError("unexpected failure", e);
        }
        assertTrue(rejected, "Brigadier must reject maxSteps beyond the documented cap");
        assertTrue(dispatcher.getRoot().getChild("chemical").getChild("routes") != null,
                "the routes subtree must stay registered");
    }
}
