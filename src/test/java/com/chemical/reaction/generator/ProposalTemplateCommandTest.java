package com.chemical.reaction.generator;

import com.chemical.chemistry.template.ReactionFamilyTemplate;
import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.chemical.chemistry.template.TemplateEvidence;
import com.chemical.chemistry.template.TemplateTestData;
import com.chemical.command.ChemicalCommands;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V3.1: {@code /chemical propose <target>} through the real Brigadier tree with
 * a console-style source. The command must list reaction-family template
 * candidates for a product substance as
 * {@code confidence=ESTIMATED, verified=false, feasibility=ESTIMATED} together
 * with their {@code ESTIMATED ΔG}. V15 command output also carries the
 * four-class {@code evidence=} and condition-gate {@code execution=} labels
 * (UNKNOWN is never executable). The command must report UNKNOWN - without
 * inventing a candidate - when no template produces the target.
 *
 * <p>The test registers the real shipped substance data for the species the
 * forty templates reference (the plain JUnit JVM does not load
 * {@code SubstanceManager} builtin data) and removes what it added.</p>
 */
class ProposalTemplateCommandTest
{
    private static final Map<String, Boolean> OWNED_SUBSTANCES = new LinkedHashMap<>();
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    @BeforeAll
    static void setUp()
    {
        OWNED_SUBSTANCES.putAll(TemplateTestData.ensureTemplateSpecies());
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    @AfterAll
    static void tearDown()
    {
        TemplateTestData.release(OWNED_SUBSTANCES);
        OWNED_SUBSTANCES.clear();
        ReactionTemplateRegistry.reload();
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
    void proposeListsTheEstimatedFamilyTemplateCandidate()
    {
        String all = String.join("\n", execute("chemical propose ethyl_acetate"));
        String line = all.lines()
                .filter(candidateLine -> candidateLine.contains("tpl_esterification"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing template candidate line:\n" + all));
        assertTrue(line.contains("family=esterification"), line);
        assertTrue(line.contains("confidence=ESTIMATED"), line);
        assertTrue(line.contains("verified=false"), line);
        assertTrue(line.contains("feasibility=ESTIMATED"), line);
        assertTrue(line.contains("evidence=DATA_SUPPORTED"), line);
        // V15.1: a console source reads no environment, so the authored gates
        // stay UNKNOWN instead of being guessed (previously CONDITIONAL).
        assertTrue(line.contains("execution=UNKNOWN"), line);
        assertFalse(line.contains("execution=CONDITIONAL"), line);
        assertTrue(line.contains("executable=false"), line);
        assertTrue(line.contains("ESTIMATED ΔG="), line);
        assertTrue(line.contains("not literature"), line);
        assertFalse(line.contains("feasibility=UNKNOWN"), line);
        assertFalse(all.contains("feasible=true"), "the command must never claim feasibility: " + all);
        assertTrue(all.contains("environment source: none ("), all);
        assertTrue(all.contains("execution stays UNKNOWN"), all);
    }

    @Test
    void everyTemplateFamilyIsReachableThroughTheCommand()
    {
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            String product = template.products().get(0).id();
            String all = String.join("\n", execute("chemical propose " + product));
            String line = all.lines()
                    .filter(candidateLine -> candidateLine.contains(template.id()))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("template " + template.id()
                            + " not listed for product " + product + ":\n" + all));
            assertTrue(line.contains("confidence=ESTIMATED"), line);
            assertTrue(line.contains("feasibility=ESTIMATED"), line);
            assertTrue(line.contains("evidence=" + TemplateEvidence.classify(template).token()), line);
            assertTrue(line.contains("execution="), line);
        }
    }

    @Test
    void targetWithoutATemplateStaysUnknown()
    {
        String all = String.join("\n", execute("chemical propose copper"));
        assertTrue(all.contains("reaction-family template candidates for copper: 0"), all);
        assertTrue(all.contains("UNKNOWN"), all);
        assertTrue(all.contains("no reaction-family template lists copper as a product"), all);
        assertFalse(all.contains("tpl_"), "no template may be invented for an unknown target: " + all);
    }
}
