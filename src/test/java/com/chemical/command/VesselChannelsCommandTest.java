package com.chemical.command;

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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.6-7 {@code /chemical vessel channels}: real Brigadier registration and
 * console-source dispatch, plus headless tests of the pure channel report
 * formatting (name, rate, cumulative product, catalyst activity, conditions).
 *
 * <p>A JUnit test cannot build a {@code ServerLevel}/vessel without booting the
 * game, so the level-dependent branches are kept thin and verified on a real
 * server by the GUI/server verification runs; the command-source contract
 * (console/RCON needs no player, coordinates are accepted, a missing level is
 * reported instead of throwing) is covered here.</p>
 */
class VesselChannelsCommandTest
{
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    @BeforeAll
    static void registerCommandTree()
    {
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    /** Console/RCON-like source: permission 2, no player, no level, no server. */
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

    private static String joined(List<String> messages)
    {
        return String.join("\n", messages);
    }

    @Test
    void vesselChannelsNodeIsRegisteredWithOptionalCoordinates()
    {
        var chemical = dispatcher.getRoot().getChild("chemical");
        assertNotNull(chemical, "chemical root");
        var vessel = chemical.getChild("vessel");
        assertNotNull(vessel, "vessel subtree");
        var channels = vessel.getChild("channels");
        assertNotNull(channels, "vessel channels subtree");
        assertNotNull(channels.getCommand(), "vessel channels must run without a position");
        assertNotNull(channels.getChild("pos"), "vessel channels [pos] coordinate argument");
    }

    @Test
    void consoleWithoutPlayerOrLevelIsReportedNotThrown()
    {
        String all = joined(execute("chemical vessel channels"));
        assertTrue(all.toLowerCase().contains("no server level"), all);
    }

    @Test
    void consoleCanPassCoordinates()
    {
        String all = joined(execute("chemical vessel channels 10 70 10"));
        assertTrue(all.toLowerCase().contains("no server level"), all);
    }

    @Test
    void channelLinesExposeNameRateProductsActivityAndConditions()
    {
        ChemicalCommands.VesselChannelView view = new ChemicalCommands.VesselChannelView(
                "p36_benzene_electrophilic_substitution", "chlorination", "Chlorination channel",
                "氯代通道", 0.0123, 0.25, 22.5, 0.875, "T 30..80 C; groups=aromatic");
        List<String> lines = ChemicalCommands.vesselChannelLines(
                "vessel at 1, 2, 3 in minecraft:overworld", List.of(view));
        assertEquals(2, lines.size(), "header + channel row");
        assertTrue(lines.get(0).contains("1 active reaction channel"), lines.get(0));
        String row = lines.get(1);
        assertTrue(row.contains("p36_benzene_electrophilic_substitution#chlorination"), row);
        assertTrue(row.contains("Chlorination channel"), row);
        assertTrue(row.contains("rate 0.0123 mol/tick"), row);
        assertTrue(row.contains("cumulative 22.500 g (0.2500 mol)"), row);
        assertTrue(row.contains("catalyst activity 87.5%"), row);
        assertTrue(row.contains("conditions T 30..80 C; groups=aromatic"), row);
    }

    @Test
    void emptyChannelReportExplainsWhyThereIsNothing()
    {
        List<String> lines = ChemicalCommands.vesselChannelLines("vessel at 0, 64, 0", List.of());
        assertTrue(lines.get(0).contains("no active reaction channels"), lines.get(0));
        assertTrue(joined(lines).contains("multi-channel reaction"), joined(lines));
        assertTrue(joined(lines).contains("compiled and running"), joined(lines));
    }

    @Test
    void numericFormattingIsStableAndGuardsSentinels()
    {
        assertEquals("0", ChemicalCommands.formatRate(0.0));
        assertEquals("1.200e-05", ChemicalCommands.formatRate(1.2e-5));
        assertEquals("0.0123", ChemicalCommands.formatRate(0.0123));
        assertEquals("n/a", ChemicalCommands.formatRate(Double.NaN));
        assertEquals("22.500", ChemicalCommands.formatGrams(22.5));
        assertEquals("n/a", ChemicalCommands.formatGrams(Double.POSITIVE_INFINITY));
        assertEquals("0.2500", ChemicalCommands.formatMol(0.25));
        assertEquals("87.5%", ChemicalCommands.formatPercent(0.875));
        assertFalse(ChemicalCommands.formatRate(Double.MAX_VALUE).contains("E308"));
    }
}
