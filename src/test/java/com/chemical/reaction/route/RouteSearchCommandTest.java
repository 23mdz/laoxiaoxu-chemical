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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V16 {@code /chemical route search} and {@code /chemical route equipment}
 * executed through the real Brigadier tree with a console-style source
 * (permission 2, no player, no level). The synthetic network registers a room
 * direct route, a hot direct route, a catalyst direct route and a two-step
 * route, so ranking, gates, equipment and missing items are observable.
 */
class RouteSearchCommandTest
{
    private static final List<String> REGISTERED = new ArrayList<>();
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    private static void register(Reaction reaction)
    {
        ReactionRegistry.register(reaction);
        REGISTERED.add(reaction.id());
    }

    @BeforeAll
    static void registerNetwork()
    {
        register(RouteTestSupport.reaction("rt_v16_a_to_b", "rt_v16_a", "rt_v16_b",
                List.of("REACTOR"), 20.0, 200.0));
        register(RouteTestSupport.reaction("rt_v16_b_to_c", "rt_v16_b", "rt_v16_c",
                List.of("REACTOR"), 20.0, 200.0));
        register(RouteTestSupport.reaction("rt_v16_hot", "rt_v16_a", "rt_v16_c",
                List.of("REACTOR"), 500.0, 800.0));
        register(RouteTestSupport.reaction("rt_v16_cat", new String[]{"rt_v16_a"},
                new String[]{"rt_v16_c"}, List.of("REACTOR"), 20.0, 200.0, null,
                List.of(new Reaction.Catalyst("rt_v16_cat_x", 5.0, 0.9))));
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    @AfterAll
    static void unregisterNetwork()
    {
        for (String id : REGISTERED) ReactionRegistry.remove(id);
        REGISTERED.clear();
    }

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

    private static List<String> execute(String command)
    {
        List<String> messages = new ArrayList<>();
        execute(command, messages);
        return messages;
    }

    private static String joined(List<String> messages)
    {
        return String.join("\n", messages);
    }

    @Test
    void searchPrintsRankedCandidatesWithStructuredFields()
    {
        List<String> messages = execute("chemical route search rt_v16_c");
        String all = joined(messages);
        assertTrue(messages.get(0).contains("route search for rt_v16_c: 3 candidate(s)"), messages.get(0));
        assertTrue(all.contains("route 1: score=60.00 evidence=ESTIMATED steps=1 gates=2/3"), all);
        assertTrue(all.contains("route 2: score=50.00 evidence=ESTIMATED steps=1 gates=1/3"), all);
        assertTrue(all.contains("route 3: score=45.00 evidence=ESTIMATED steps=2 gates=4/6"), all);
        assertTrue(all.contains("gate: step=rt_v16_hot axis=TEMPERATURE status=UNVERIFIED detail=temperature not provided"),
                all);
        assertTrue(all.contains("equipment: flask x1"), all);
        assertTrue(all.contains("equipment missing: flask x1"), all);
        assertTrue(all.contains("note: "), all);
        assertTrue(all.contains("query: maxSteps=4"), all);
    }

    @Test
    void availableEquipmentArgumentRemovesMissingItems()
    {
        List<String> messages = execute("chemical route search rt_v16_c flask");
        String all = joined(messages);
        assertTrue(all.contains("available equipment=flask"), all);
        assertTrue(all.contains("route 1: score=70.00 evidence=ESTIMATED steps=1 gates=1/3"), all);
        assertTrue(all.contains("route 2: score=70.00 evidence=ESTIMATED steps=1 gates=2/3"), all);
        assertTrue(all.contains("route 3: score=65.00 evidence=ESTIMATED steps=2 gates=4/6"), all);
        assertTrue(all.contains("equipment missing: none"), all);
        assertTrue(all.contains("equipment coverage: 100%"), all);
        assertTrue(all.contains("note: all required equipment supplied"), all);

        String csv = joined(execute("chemical route search rt_v16_c flask,heating_mantle"));
        assertTrue(csv.contains("available equipment=flask,heating_mantle"), csv);
        assertTrue(dispatcher.getRoot().getChild("chemical").getChild("route").getChild("search") != null);
    }

    @Test
    void equipmentCommandComparesRoutesAndShowsCommonUnionAndMissing()
    {
        List<String> messages = execute("chemical route equipment rt_v16_c flask");
        String all = joined(messages);
        assertTrue(messages.get(0).contains("equipment comparison for rt_v16_c: 3 candidate(s)"),
                messages.get(0));
        assertTrue(all.contains("available=flask"), all);
        assertTrue(all.contains("route 1: score=70.00 steps=1 required=flask x1 missing=none coverage=100%"),
                all);
        assertTrue(all.contains("route 2: score=70.00 steps=1 required=flask x1, heating_mantle x1"
                + " missing=heating_mantle x1 coverage=50%"), all);
        assertTrue(all.contains("common equipment: flask x1"), all);
        assertTrue(all.contains("union equipment: flask x2, heating_mantle x1"), all);
        assertTrue(all.contains("missing on every route: none"), all);

        String none = joined(execute("chemical route equipment rt_v16_c"));
        assertTrue(none.contains("available=none supplied"), none);
        assertTrue(none.contains("missing on every route: flask"), none);
    }

    @Test
    void unknownTargetAndRawMaterialFailGracefully()
    {
        List<String> unknown = new ArrayList<>();
        assertEquals(0, execute("chemical route search rt_v16_missing", unknown));
        assertTrue(joined(unknown).contains("unknown target rt_v16_missing"), joined(unknown));

        List<String> raw = new ArrayList<>();
        assertEquals(0, execute("chemical route search rt_v16_a", raw));
        assertTrue(joined(raw).contains("raw material"), joined(raw));

        List<String> equipment = new ArrayList<>();
        assertEquals(0, execute("chemical route equipment rt_v16_missing", equipment));
        assertTrue(joined(equipment).contains("unknown target rt_v16_missing"), joined(equipment));
    }

    @Test
    void olderRouteChainsAndProposeSubtreesRemainRegistered()
    {
        var chemical = dispatcher.getRoot().getChild("chemical");
        assertNotNull(chemical);
        assertNotNull(chemical.getChild("routes"), "older /chemical routes subtree must stay");
        assertNotNull(chemical.getChild("chains"), "/chemical chains subtree must stay");
        assertNotNull(chemical.getChild("propose"), "/chemical propose subtree must stay");
        assertNotNull(chemical.getChild("route"), "new /chemical route subtree");
        assertNotNull(chemical.getChild("route").getChild("search"));
        assertNotNull(chemical.getChild("route").getChild("equipment"));

        String old = joined(execute("chemical routes rt_v16_c"));
        assertTrue(old.contains("routes to rt_v16_c: 3"), old);
        String next = joined(execute("chemical route search rt_v16_b"));
        assertTrue(next.contains("route search for rt_v16_b"), next);
        assertTrue(next.contains("rt_v16_a_to_b"), next);
    }

    @Test
    void searchAndEquipmentReturnTheProposalCount()
    {
        List<String> messages = new ArrayList<>();
        assertEquals(3, execute("chemical route search rt_v16_c", messages));
        List<String> equipment = new ArrayList<>();
        assertEquals(3, execute("chemical route equipment rt_v16_c", equipment));
    }
}
