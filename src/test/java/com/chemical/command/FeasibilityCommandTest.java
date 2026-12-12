package com.chemical.command;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.thermo.impl.GibbsFeasibility;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P6b.5: {@code /chemical feasibility <reaction_id> [--electrolysis]}, the
 * three-state Gibbs screen (FEASIBLE / INFEASIBLE / EQUILIBRIUM / UNKNOWN).
 *
 * <p>Every fixture is synthetic and registered for this test only, so the
 * assertions do not depend on test ordering or on the server bootstrap: the
 * bundled formation table and the real Brigadier command tree are exercised
 * with a console-style {@link CommandSourceStack} (permission 2, no player, no
 * level). The stoichiometry is derived from moles, so the expected dG values
 * are the literature formation values written in
 * {@code data/chemical/thermo/gibbs/builtin.json}.</p>
 */
class FeasibilityCommandTest
{
    private static final String FORMATION = "feas_water_formation";
    private static final String DECOMPOSITION = "feas_water_decomposition";
    private static final String DATA_ELECTROLYSIS = "feas_water_electrolysis_data";
    private static final String UNKNOWN = "feas_benzene_unknown";
    private static final String CHANNEL_ONLY = "feas_channel_only";
    private static final String EQUILIBRIUM = "feas_equilibrium";

    private static final double WATER_MOLAR = 18.015;
    private static final double HYDROGEN_MOLAR = 2.016;
    private static final double OXYGEN_MOLAR = 32.0;
    private static final double BENZENE_MOLAR = 78.11;

    private static final List<String> REGISTERED_REACTIONS = new ArrayList<>();
    private static final Map<String, Boolean> OWNED_SUBSTANCES = new LinkedHashMap<>();
    private static final List<String> MESSAGES = new ArrayList<>();
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    @BeforeAll
    static void registerFixtures()
    {
        ensureSubstance("water", "H2O", WATER_MOLAR);
        ensureSubstance("hydrogen", "H2", HYDROGEN_MOLAR);
        ensureSubstance("oxygen", "O2", OXYGEN_MOLAR);
        ensureSubstance("benzene", "C6H6", BENZENE_MOLAR);
        ensureSubstance("feas_alpha", "FeAsA", 10.0);
        ensureSubstance("feas_beta", "FeAsB", 20.0);

        // H2 + O2 -> H2O, one mole each: dG = dGf(water) = -237.13 kJ/mol
        register(reaction(FORMATION,
                List.of(amount("hydrogen", HYDROGEN_MOLAR), amount("oxygen", OXYGEN_MOLAR)),
                List.of(amount("water", WATER_MOLAR)), "REACTOR"));
        // H2O -> H2 + 1/2 O2: dG = +237.13 kJ/mol
        register(reaction(DECOMPOSITION,
                List.of(amount("water", WATER_MOLAR)),
                List.of(amount("hydrogen", HYDROGEN_MOLAR), amount("oxygen", OXYGEN_MOLAR / 2.0)),
                "REACTOR"));
        // same decomposition, but the reaction data declares the electrolysis cell
        register(reaction(DATA_ELECTROLYSIS,
                List.of(amount("water", WATER_MOLAR)),
                List.of(amount("hydrogen", HYDROGEN_MOLAR), amount("oxygen", OXYGEN_MOLAR / 2.0)),
                "REACTOR", "ELECTROLYSES"));
        // benzene is in the bundled table with confidence UNKNOWN and a null value
        register(reaction(UNKNOWN,
                List.of(amount("benzene", BENZENE_MOLAR)),
                List.of(amount("hydrogen", HYDROGEN_MOLAR)), "REACTOR"));
        register(reaction(EQUILIBRIUM,
                List.of(amount("feas_alpha", 10.0)),
                List.of(amount("feas_beta", 20.0)), "REACTOR"));
        Reaction.Channel onlyChannel = new Reaction.Channel("only", "Only", "Only",
                List.of(amount("feas_alpha", 10.0)), List.of(amount("feas_beta", 20.0)),
                List.of(), null, 0.0, null);
        register(new Reaction(CHANNEL_ONLY, CHANNEL_ONLY, CHANNEL_ONLY, "none", List.of(), List.of(),
                List.of("REACTOR"), 20.0, 200.0, false, false, false, 100, 0.0, null, null,
                List.of(), 0, List.of(), List.of(onlyChannel)));

        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    @AfterAll
    static void cleanup()
    {
        for (String id : REGISTERED_REACTIONS) ReactionRegistry.remove(id);
        REGISTERED_REACTIONS.clear();
        for (Map.Entry<String, Boolean> entry : OWNED_SUBSTANCES.entrySet())
            if (Boolean.TRUE.equals(entry.getValue())) SubstanceManager.remove(entry.getKey());
        OWNED_SUBSTANCES.clear();
    }

    @BeforeEach
    void clearMessages()
    {
        MESSAGES.clear();
    }

    private static void ensureSubstance(String id, String formula, double molarMass)
    {
        if (SubstanceManager.get(id).isPresent())
        {
            OWNED_SUBSTANCES.put(id, false);
            return;
        }
        SubstanceManager.register(new Substance(id, formula, id, id, SubstanceState.LIQUID,
                0xFF88AACC, 1.0, molarMass, 0.0, 100.0, Set.of("test")));
        OWNED_SUBSTANCES.put(id, true);
    }

    private static Reaction.Amount amount(String id, double grams)
    {
        return new Reaction.Amount(id, grams, 0.0, 1.0, "container");
    }

    private static Reaction reaction(String id, List<Reaction.Amount> inputs,
                                     List<Reaction.Amount> outputs, String... flags)
    {
        return new Reaction(id, id, id, "none", inputs, List.of(), List.of(flags),
                20.0, 200.0, false, false, false, 100, 0.0, null, null, outputs, 0,
                List.of(), List.of());
    }

    private static void register(Reaction reaction)
    {
        ReactionRegistry.register(reaction);
        REGISTERED_REACTIONS.add(reaction.id());
    }

    /** Console/RCON-like source: permission 2, no player, no level, no server. */
    private static CommandSourceStack consoleSource(int permission)
    {
        CommandSource source = new CommandSource()
        {
            @Override
            public void sendSystemMessage(Component component)
            {
                MESSAGES.add(component.getString());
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
                permission, "console", Component.literal("console"), null, null);
    }

    private static int execute(String command) throws CommandSyntaxException
    {
        return dispatcher.execute(command, consoleSource(2));
    }

    private static String joinMessages()
    {
        return String.join("\n", MESSAGES);
    }

    @Test
    void commandIsRegisteredWithBothFlagPositions()
    {
        var chemical = dispatcher.getRoot().getChild("chemical");
        assertNotNull(chemical, "the /chemical root must exist");
        var feasibility = chemical.getChild("feasibility");
        assertNotNull(feasibility, "/chemical feasibility must be registered");
        assertNotNull(feasibility.getChild("reaction"), "the reaction id argument must be registered");
        assertNotNull(feasibility.getChild("reaction").getChild("--electrolysis"),
                "/chemical feasibility <id> --electrolysis must be registered");
        assertNotNull(feasibility.getChild("--electrolysis"),
                "/chemical feasibility --electrolysis <id> must be registered");
    }

    @Test
    void hydrogenCombustionIsFeasibleWithDeltaGAndK()
            throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical feasibility " + FORMATION), joinMessages());
        String text = joinMessages();
        assertTrue(text.contains("feasibility: FEASIBLE"), text);
        assertTrue(text.contains("dG = -237.130 kJ/mol"), text);
        assertTrue(text.contains("K = "), text);
        assertTrue(text.contains("e+41 at 298.15 K"), text);
        assertTrue(text.contains("electrolysis: false (not declared)"), text);
    }

    @Test
    void waterDecompositionIsInfeasibleWithoutElectrolysis()
            throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical feasibility " + DECOMPOSITION), joinMessages());
        String text = joinMessages();
        assertTrue(text.contains("feasibility: INFEASIBLE"), text);
        assertTrue(text.contains("dG = 237.130 kJ/mol"), text);
        assertTrue(text.contains("e-42 at 298.15 K"), text);
        assertTrue(text.contains("external work"), text);
        assertTrue(text.contains("electrolysis: false (not declared)"), text);
    }

    @Test
    void commandElectrolysisFlagFlipsTheScreenToFeasible()
            throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical feasibility " + DECOMPOSITION + " --electrolysis"),
                joinMessages());
        String text = joinMessages();
        assertTrue(text.contains("feasibility: FEASIBLE"), text);
        assertTrue(text.contains("dG = 237.130 kJ/mol"), text);
        assertTrue(text.contains("external electric work"), text);
        assertTrue(text.contains("electrolysis: true (command --electrolysis)"), text);
    }

    @Test
    void reactionElectrolysisFlagIsUsedWithoutTheCommandArgument()
            throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical feasibility " + DATA_ELECTROLYSIS), joinMessages());
        String text = joinMessages();
        assertTrue(text.contains("feasibility: FEASIBLE"), text);
        assertTrue(text.contains("electrolysis: true (reaction ELECTROLYSES flag)"), text);
    }

    @Test
    void unknownFormationDataIsUnknownAndNeverInfeasible()
            throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical feasibility " + UNKNOWN), joinMessages());
        String text = joinMessages();
        assertTrue(text.contains("feasibility: UNKNOWN"), text);
        assertTrue(text.contains("dG = n/a, K = n/a"), text);
        assertTrue(text.contains("unknown substances: benzene"), text);
        assertTrue(text.contains("未知，不判不可行"), text);
        assertFalse(text.contains("INFEASIBLE"), "UNKNOWN must never be reported as INFEASIBLE: " + text);
    }

    @Test
    void channelOnlyReactionIsUnknownAndNeverInfeasible()
            throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical feasibility " + CHANNEL_ONLY), joinMessages());
        String text = joinMessages();
        assertTrue(text.contains("feasibility: UNKNOWN"), text);
        assertTrue(text.contains("channel(s), channel stoichiometry is not lumped"), text);
        assertTrue(text.contains("未知，不判不可行"), text);
        assertFalse(text.contains("INFEASIBLE"), "UNKNOWN must never be reported as INFEASIBLE: " + text);
    }

    @Test
    void equilibriumBandIsReportedAsEquilibrium()
    {
        // feq_alpha -> feq_beta with dGf = +0.4 / 0.0 kJ/mol: |dG| = 0.4 is
        // inside the 1 kJ/mol modelling band, so the state is EQUILIBRIUM
        GibbsFeasibility table = new GibbsFeasibility(List.of(
                new GibbsFeasibility.FormationData("feas_alpha", 0.4, "unit test",
                        GibbsFeasibility.Confidence.LITERATURE),
                new GibbsFeasibility.FormationData("feas_beta", 0.0, "unit test",
                        GibbsFeasibility.Confidence.LITERATURE)));
        Reaction reaction = ReactionRegistry.get(EQUILIBRIUM).orElseThrow();

        List<String> lines = ChemicalCommands.feasibilityLines(reaction, table, false);

        assertEquals("reaction " + EQUILIBRIUM + " feasibility: EQUILIBRIUM", lines.get(0));
        assertTrue(String.join("\n", lines).contains("dG = -0.400 kJ/mol"), String.join("\n", lines));
        assertTrue(lines.stream().anyMatch(line -> line.contains("equilibrium band")),
                String.join("\n", lines));
    }

    @Test
    void unknownReactionFailsWithoutTouchingTheThermoTable()
            throws CommandSyntaxException
    {
        assertEquals(0, execute("chemical feasibility feas_no_such_reaction"));
        assertEquals("unknown reaction: feas_no_such_reaction", joinMessages());
    }
}
