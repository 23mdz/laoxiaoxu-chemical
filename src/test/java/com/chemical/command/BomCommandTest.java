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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V10.6 {@code /chemical bom <target>} through the real Brigadier tree with a
 * console-style source (permission 2, no player, no level).
 *
 * <p>A console owns no apparatus, so the bill of materials reports the whole
 * plan requirement. The command is read-only: it prints the BOM and never buys,
 * crafts or places anything.</p>
 */
class BomCommandTest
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
        register(reaction("rt_bom_cmd_a_to_b", "rt_bom_cmd_a", "rt_bom_cmd_b"));
        register(reaction("rt_bom_cmd_b_to_c", "rt_bom_cmd_b", "rt_bom_cmd_c"));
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

    private static int execute(String command, List<String> messages)
    {
        try
        {
            return dispatcher.execute(command, consoleSource(messages));
        }
        catch (Exception e)
        {
            throw new AssertionError("command failed: /" + command, e);
        }
    }

    @Test
    void consoleOwnsNothingSoTheWholePlanIsMissing()
    {
        List<String> messages = new ArrayList<>();
        assertEquals(1, execute("chemical bom rt_bom_cmd_c", messages));
        String all = String.join("\n", messages);
        assertTrue(messages.get(0).startsWith("BOM for rt_bom_cmd_c"), all);
        assertTrue(all.contains("read-only"), all);
        assertTrue(all.contains("缺 flask x2"), all);
        assertTrue(!all.contains("齐套"), all);
    }

    @Test
    void unknownTargetReportsNoRouteToken()
    {
        List<String> messages = new ArrayList<>();
        assertEquals(0, execute("chemical bom rt_bom_cmd_missing", messages));
        assertEquals(1, messages.size(), messages.toString());
        assertTrue(messages.get(0).startsWith(FlowsheetPlan.NO_ROUTE + ":"), messages.get(0));
        assertTrue(messages.get(0).contains("unknown target"), messages.get(0));
    }

    @Test
    void rawMaterialTargetReportsNoRouteToken()
    {
        List<String> messages = new ArrayList<>();
        assertEquals(0, execute("chemical bom rt_bom_cmd_a", messages));
        assertTrue(messages.get(0).startsWith(FlowsheetPlan.NO_ROUTE + ":"), messages.get(0));
        assertTrue(messages.get(0).contains("raw material"), messages.get(0));
    }

    @Test
    void bomNodeStaysRegisteredNextToFlowsheet()
    {
        assertNotNull(dispatcher.getRoot().getChild("chemical"), "the chemical root must stay registered");
        assertNotNull(dispatcher.getRoot().getChild("chemical").getChild("bom"),
                "the bom subtree must stay registered");
        assertNotNull(dispatcher.getRoot().getChild("chemical").getChild("bom").getChild("target"),
                "bom takes a target argument");
        assertNotNull(dispatcher.getRoot().getChild("chemical").getChild("flowsheet"),
                "flowsheet must stay registered");
    }
}
