package com.chemical.reaction.route;

import com.chemical.command.ChemicalCommands;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V15.1: {@code /chemical chains [target]} through the real Brigadier tree with
 * a console-style source. The query must print the three authored chains and
 * their steps (>=3 each), filter by final target, report an intermediate
 * substance as an intermediate instead of promoting it to a target, and never
 * invent a chain for an unknown substance.
 */
class RouteChainCommandTest
{
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    @BeforeAll
    static void setUp()
    {
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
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

    private static int run(String command, List<String> messages)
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

    private static long stepLines(String text)
    {
        return text.lines().filter(line -> line.contains(" template=") && line.contains(" substrate=")
                && line.contains(" product=")).count();
    }

    @Test
    void chainsCommandPrintsAllChainsWithAtLeastThreeStepsEach()
    {
        List<String> messages = new ArrayList<>();
        int result = run("chemical chains", messages);
        String all = String.join("\n", messages);
        assertTrue(result >= 9, "expected at least 9 printed steps, got " + result + ":\n" + all);
        assertTrue(all.contains("route chains: 3 (each >= 3 steps)"), all);
        assertTrue(all.contains("chain chain_ethyl_acetate_to_ethane target=ethane steps=3"), all);
        assertTrue(all.contains("chain chain_ethyl_acetate_to_polyethylene target=polyethylene steps=3"), all);
        assertTrue(all.contains("chain chain_methane_to_ethene target=ethene steps=3"), all);
        assertEquals(9, stepLines(all), "three chains with three step lines each:\n" + all);
        assertTrue(all.contains("1. step_hydrolysis template=tpl_hydrolysis substrate=ethyl_acetate"), all);
        assertTrue(all.contains("3. step_hydrogenation template=tpl_hydrogenation substrate=ethene")
                && all.contains("product=ethane"), all);
    }

    @Test
    void chainsCommandFiltersByFinalTarget()
    {
        List<String> messages = new ArrayList<>();
        int result = run("chemical chains ethane", messages);
        String all = String.join("\n", messages);
        assertEquals(3, result, "one three-step chain ends at ethane:\n" + all);
        assertTrue(all.contains("route chains for ethane: 1 (each >= 3 steps)"), all);
        assertTrue(all.contains("chain chain_ethyl_acetate_to_ethane target=ethane steps=3"), all);
        assertEquals(3, stepLines(all), all);
        assertTrue(!all.contains("chain_methane_to_ethene"), "a different target must not be listed:\n" + all);

        List<String> normalized = new ArrayList<>();
        int normalizedResult = run("chemical chains ETHANE", normalized);
        assertEquals(3, normalizedResult, "target lookup normalises case");
        assertTrue(String.join("\n", normalized).contains("route chains for ETHANE: 1"), normalized.toString());
    }

    @Test
    void intermediateSubstanceIsReportedAsIntermediateNotAsTarget()
    {
        List<String> messages = new ArrayList<>();
        int result = run("chemical chains ethanol", messages);
        String all = String.join("\n", messages);
        assertEquals(0, result, "ethanol is an intermediate, not a chain target:\n" + all);
        assertTrue(all.contains("route chains for ethanol: 0 (each >= 3 steps)"), all);
        assertTrue(all.contains("chain(s) mention ethanol as an intermediate but do not end at it"), all);
        assertEquals(0, stepLines(all), "no step may be printed for a non-target:\n" + all);
    }

    @Test
    void unknownTargetDoesNotInventAChain()
    {
        List<String> messages = new ArrayList<>();
        int result = run("chemical chains no_such_substance", messages);
        String all = String.join("\n", messages);
        assertEquals(0, result, all);
        assertTrue(all.contains("route chains for no_such_substance: 0"), all);
        assertTrue(all.contains("none: no authored chain targets or mentions no_such_substance"), all);
        assertEquals(0, stepLines(all), all);
    }

    @Test
    void chainsSubtreeStaysRegistered()
    {
        assertNotNull(dispatcher.getRoot().getChild("chemical"), "the chemical root must stay registered");
        assertNotNull(dispatcher.getRoot().getChild("chemical").getChild("chains"),
                "the chains subtree must stay registered");
        assertNotNull(dispatcher.getRoot().getChild("chemical").getChild("chains").getChild("target"),
                "the optional target argument must stay registered");
    }
}
