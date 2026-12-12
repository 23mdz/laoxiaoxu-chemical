package com.chemical.command;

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

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code /chemical flowsheet plan <target>} through the real Brigadier tree with
 * a console-style source (permission 2, no player, no level).
 *
 * <p>P6c acceptance: the command prints the steps of the first computed route
 * plus the apparatus requirement, explicitly as a dry run, and never places a
 * block. A target the browser cannot route reports the
 * {@value FlowsheetPlan#NO_ROUTE} token.</p>
 */
class FlowsheetPlanCommandTest
{
    private static final List<String> REGISTERED = new ArrayList<>();
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    private static Reaction.Amount amount(String id)
    {
        return new Reaction.Amount(id, 10.0, 0.0, 1.0, "container");
    }

    private static Reaction reaction(String id, String input, String output)
    {
        return new Reaction(id, id, id, "none", List.of(amount(input)), List.of(), List.of("REACTOR"),
                20.0, 200.0, false, false, false, 100, -10.0,
                new Reaction.Kinetics(1.0e-3, 50.0, false, 4.0, Map.of(), Reaction.Solver.ODE),
                null, List.of(amount(output)), 0, List.of(), List.of());
    }

    private static void register(Reaction reaction)
    {
        ReactionRegistry.register(reaction);
        REGISTERED.add(reaction.id());
    }

    @BeforeAll
    static void registerNetwork()
    {
        register(reaction("rt_plan_cmd_a_to_b", "rt_plan_cmd_a", "rt_plan_cmd_b"));
        register(reaction("rt_plan_cmd_b_to_c", "rt_plan_cmd_b", "rt_plan_cmd_c"));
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
    void planPrintsStepsEquipmentAndDryRunNotice()
    {
        List<String> messages = execute("chemical flowsheet plan rt_plan_cmd_c");
        String all = String.join("\n", messages);
        assertTrue(all.contains("flowsheet plan (dry-run) for rt_plan_cmd_c"), all);
        assertTrue(all.contains("route 1: 2 step(s)"), all);
        assertTrue(all.contains("rt_plan_cmd_a_to_b"), all);
        assertTrue(all.contains("rt_plan_cmd_b_to_c"), all);
        assertTrue(all.contains("needs:"), all);
        assertTrue(all.contains("equipment requirement (dry-run, aggregate)"), all);
        assertTrue(all.contains("flask x2"), all);
        assertTrue(all.contains("dry-run: 0 blocks placed"), all);
    }

    @Test
    void unreachableTargetReportsNoRouteToken()
    {
        List<String> messages = execute("chemical flowsheet plan rt_plan_cmd_missing");
        assertTrue(messages.get(0).startsWith(FlowsheetPlan.NO_ROUTE + ":"), messages.get(0));
        assertTrue(messages.get(0).contains("unknown target"), messages.get(0));
        assertTrue(String.join("\n", messages).contains("nothing planned"), String.join("\n", messages));
    }

    @Test
    void rawMaterialTargetReportsNoRouteToken()
    {
        List<String> messages = execute("chemical flowsheet plan rt_plan_cmd_a");
        assertTrue(messages.get(0).startsWith(FlowsheetPlan.NO_ROUTE + ":"), messages.get(0));
        assertTrue(messages.get(0).contains("raw material"), messages.get(0));
    }

    @Test
    void planSubtreeStaysRegistered()
    {
        assertNotNull(dispatcher.getRoot().getChild("chemical"), "the chemical root must stay registered");
        assertNotNull(dispatcher.getRoot().getChild("chemical").getChild("flowsheet"),
                "the flowsheet subtree must stay registered");
        assertNotNull(dispatcher.getRoot().getChild("chemical").getChild("flowsheet").getChild("plan"),
                "the flowsheet plan subtree must stay registered");
    }
}
