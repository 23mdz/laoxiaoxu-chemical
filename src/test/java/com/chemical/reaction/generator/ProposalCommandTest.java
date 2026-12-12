package com.chemical.reaction.generator;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.command.ChemicalCommands;
import com.chemical.core.species.impl.SpeciesExtras;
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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code /chemical propose <target>} through the real Brigadier tree with a
 * console-style source (permission 2, no player, no level).
 *
 * <p>P6b.6/P6b.8 acceptance: every candidate is printed as
 * {@code source=TEMPLATE verified=false feasibility=UNKNOWN}; hand-authored
 * reactions are printed as a separate {@code source=DATA verified=true} group.
 * The test registers its own reaction/substance ids and removes them again, so
 * it does not depend on test order or on the shipped data tables.</p>
 */
class ProposalCommandTest
{
    private static final List<String> REGISTERED_REACTIONS = new ArrayList<>();
    private static final List<String> REGISTERED_SUBSTANCES = new ArrayList<>();
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    private static Reaction.Amount amount(String id)
    {
        return new Reaction.Amount(id, 10.0, 0.0, 1.0, "container");
    }

    private static Reaction reaction(String id, String input, String output)
    {
        return new Reaction(id, "Proposal " + id, "Proposal " + id, "none",
                List.of(amount(input)), List.of(), List.of("REACTOR"),
                20.0, 200.0, false, false, false, 100, -10.0,
                new Reaction.Kinetics(1.0e-3, 50.0, false, 4.0, Map.of(), Reaction.Solver.ODE),
                null, List.of(amount(output)), 0, List.of(), List.of());
    }

    private static void register(Reaction reaction)
    {
        ReactionRegistry.register(reaction);
        REGISTERED_REACTIONS.add(reaction.id());
    }

    private static void registerSubstance(String id, List<String> functionalGroups)
    {
        if (SubstanceManager.get(id).isEmpty()) REGISTERED_SUBSTANCES.add(id);
        SubstanceManager.register(
                new Substance(id, "C2H4O2", id, id, SubstanceState.LIQUID,
                        0xFF9AA8B8, 1.05, 60.05, 16.0, 118.0, Set.of("test")),
                new SpeciesExtras(functionalGroups, List.of(), List.of(), List.of()));
    }

    @BeforeAll
    static void registerFixture()
    {
        register(reaction("rt_prop_make_x", "rt_prop_feed", "rt_prop_x"));
        register(reaction("rt_prop_make_acid", "rt_prop_feed", "rt_prop_acid"));
        registerSubstance("rt_prop_acid", List.of("carboxyl"));
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    @AfterAll
    static void unregisterFixture()
    {
        for (String id : REGISTERED_REACTIONS) ReactionRegistry.remove(id);
        REGISTERED_REACTIONS.clear();
        for (String id : REGISTERED_SUBSTANCES) SubstanceManager.remove(id);
        REGISTERED_SUBSTANCES.clear();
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
    void candidateRuleIsMarkedTemplateUnverifiedAndUnknown()
    {
        List<String> messages = execute("chemical propose carboxyl");
        String all = String.join("\n", messages);
        assertTrue(all.contains("candidate template rule(s)"), all);
        assertTrue(all.contains("gen_aldehyde_oxidizer_carboxyl"), all);
        assertTrue(all.contains("requires=[ALDEHYDE, OXIDIZER]"), all);
        assertTrue(all.contains("source=TEMPLATE verified=false feasibility=UNKNOWN"), all);
        assertFalse(all.contains("feasible=true"), "the command must never claim feasibility: " + all);
    }

    @Test
    void authoredReactionIsMarkedVerifiedInItsOwnGroup()
    {
        String all = String.join("\n", execute("chemical propose rt_prop_x"));
        assertTrue(all.contains("authored data reactions producing rt_prop_x: 1"), all);
        assertTrue(all.contains("rt_prop_make_x"), all);
        assertTrue(all.contains("source=DATA verified=true"), all);
        assertTrue(all.contains("0 candidate template rule(s)"), all);
        assertFalse(all.contains("feasibility=UNKNOWN"), "no generated candidate exists for this target: " + all);
    }

    @Test
    void substanceFunctionalGroupsSelectARuleAndPrintTheEstimate()
    {
        String all = String.join("\n", execute("chemical propose rt_prop_acid"));
        assertTrue(all.contains("gen_aldehyde_oxidizer_carboxyl"), all);
        assertTrue(all.contains("source=TEMPLATE verified=false feasibility=UNKNOWN"), all);
        assertTrue(all.contains("authored data reactions producing rt_prop_acid: 1"), all);
        assertTrue(all.contains("group-contribution estimate for rt_prop_acid: ESTIMATED"), all);
        assertTrue(all.contains("Ea=41.0"), all);
        assertTrue(all.contains("not measured"), all);
    }

    @Test
    void unknownTargetReportsUnknownWithoutInventingACandidate()
    {
        List<String> messages = execute("chemical propose rt_prop_nothing");
        String all = String.join("\n", messages);
        assertTrue(all.contains("propose rt_prop_nothing: 0 candidate template rule(s), 0 authored reaction(s)"), all);
        assertTrue(all.contains("none: no TEMPLATE rule declares the target category rt_prop_nothing"), all);
        assertTrue(all.contains("UNKNOWN is not 'infeasible'"), all);
        assertFalse(all.contains("gen_"), "no rule may be invented for an unknown target: " + all);
    }

    @Test
    void proposeSubtreeStaysRegistered()
    {
        assertNotNull(dispatcher.getRoot().getChild("chemical"), "the chemical root must stay registered");
        assertNotNull(dispatcher.getRoot().getChild("chemical").getChild("propose"),
                "the propose subtree must stay registered");
    }
}
