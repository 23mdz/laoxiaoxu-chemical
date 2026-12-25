package com.chemical.reaction;

import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.content.SubstanceActiveFilter;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3b-4 chemistry/reaction safety: when the internal official-substance filter
 * hides the substances of a still-registered reaction, the ODE solver drops
 * that kinetic step instead of compiling a network with missing species, and
 * the engine tick leaves the container untouched. The default (unfiltered)
 * stoichiometry and kinetics are unchanged.
 */
class SubstanceFilterReactionSafetyTest
{
    private static final String REACTION_ID = "bleach_acid_chlorine";
    private SubstanceManager.Snapshot substancesBefore;
    private ReactionRegistry.Snapshot reactionsBefore;

    @BeforeEach
    void loadBundledSubstances()
    {
        SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
        substancesBefore = SubstanceManager.snapshot();
        reactionsBefore = ReactionRegistry.snapshot();
        SubstanceManager.reload();
    }

    @AfterEach
    void restore()
    {
        SubstanceActiveFilter.setOfficialFilterEnabledForTests(false);
        SubstanceManager.restore(substancesBefore);
        ReactionRegistry.restore(reactionsBefore);
    }

    @Test
    void odeSolverSkipsHiddenSubstanceReactionsWithoutThrowing() throws IOException
    {
        Reaction reaction = bundledReaction("bleach_acid.json");
        ReactionRegistry.register(reaction);

        SimpleChemicalContainer open = mixture();
        OdeReactionAdapter.OdeResult baseline = assertDoesNotThrow(
                () -> OdeReactionAdapter.step(open, List.of(reaction), reaction,
                        0.0, 298.15, 0.0, null, 0.0, new double[]{0.0}, null));
        assertNotNull(baseline, "the unfiltered ODE path still compiles and steps");
        Map<String, Double> baselineRates = assertDoesNotThrow(
                () -> OdeReactionAdapter.ratesMolPerSecond(mixture(), List.of(reaction),
                        298.15, 0.0, null));
        assertFalse(baselineRates.isEmpty(), "the unfiltered rates path still runs");

        SubstanceActiveFilter.setOfficialFilterEnabledForTests(true);
        assertTrue(SubstanceManager.get("sodium_hypochlorite").isEmpty());
        assertTrue(SubstanceManager.get("hydrochloric_acid").isEmpty());
        assertTrue(ReactionRegistry.get(REACTION_ID).isPresent(),
                "the reaction itself stays active when only the substance filter is installed");

        SimpleChemicalContainer filtered = mixture();
        double massBefore = filtered.getTotalMass();
        OdeReactionAdapter.OdeResult result = assertDoesNotThrow(
                () -> OdeReactionAdapter.step(filtered, List.of(reaction), reaction,
                        0.0, 298.15, 0.0, null, 0.0, new double[]{0.0}, null));
        assertNull(result, "a step whose substances are hidden is skipped, not partially compiled");
        Map<String, Double> rates = assertDoesNotThrow(
                () -> OdeReactionAdapter.ratesMolPerSecond(filtered, List.of(reaction),
                        298.15, 0.0, null));
        assertTrue(rates.isEmpty());
        assertEquals(massBefore, filtered.getTotalMass(), 1.0e-9,
                "hidden substances keep their stored mass");

        ReactionEngine engine = new ReactionEngine(host(filtered));
        assertDoesNotThrow(() ->
        {
            for (int i = 0; i < 10; i++) engine.tick();
        });
        assertEquals(massBefore, filtered.getTotalMass(), 1.0e-9);
        assertNull(engine.getActiveReaction());
    }

    private static SimpleChemicalContainer mixture()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(5000);
        assertEquals(0.0, container.insert("sodium_hypochlorite", 74.44), 1.0e-9);
        assertEquals(0.0, container.insert("hydrochloric_acid", 72.92), 1.0e-9);
        return container;
    }

    private static Reaction bundledReaction(String fileName) throws IOException
    {
        Path file = dataChemical().resolve("reactions").resolve(fileName);
        JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
                .getAsJsonObject();
        Reaction reaction = ReactionRegistry.parse(
                root.getAsJsonArray("reactions").get(0).getAsJsonObject());
        assertNotNull(reaction, "bundled reaction " + fileName + " must parse");
        return reaction;
    }

    private static ReactionEngine.Host host(IChemicalContainer container)
    {
        return new ReactionEngine.Host()
        {
            @Override
            public IChemicalContainer getContainer()
            {
                return container;
            }

            @Override
            public Level getLevel()
            {
                return null;
            }

            @Override
            public BlockPos getBlockPos()
            {
                return BlockPos.ZERO;
            }

            @Override
            public boolean supports(String flag)
            {
                return "REACTOR".equals(flag);
            }

            @Override
            public boolean isHeated()
            {
                return false;
            }

            @Override
            public boolean isStirring()
            {
                return false;
            }
        };
    }

    private static Path dataChemical()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate data/chemical from "
                + Path.of("").toAbsolutePath());
    }
}
