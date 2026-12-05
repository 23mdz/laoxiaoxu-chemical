package com.chemical.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.8-2 {@code /chemical balance [pos]} and {@code /chemical balance ui [pos]}:
 * the real Brigadier tree, the console command source (no player, no level) and
 * the permission gate.
 *
 * <p>The command shares {@code BalanceSnapshotBuilder} with the GUI, so the
 * snapshot text itself is covered headlessly by
 * {@code com.chemical.network.BalanceSnapshotTest}; the level/world branches are
 * exercised by the server verification run and are documented as such.</p>
 */
class ChemicalBalanceCommandTest
{
    private static CommandDispatcher<CommandSourceStack> dispatcher;
    private static final List<String> MESSAGES = new ArrayList<>();

    @BeforeAll
    static void registerCommandTree()
    {
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    @BeforeEach
    void clearMessages()
    {
        MESSAGES.clear();
    }

    /** Console/RCON-like source: no player, no level, no server. */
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

    private static int execute(String command)
            throws CommandSyntaxException
    {
        return dispatcher.execute(command, consoleSource(2));
    }

    @Test
    void balanceIsRegisteredUnderChemicalWithUiAndPosition()
    {
        var chemical = dispatcher.getRoot().getChild("chemical");
        assertNotNull(chemical, "the /chemical root must exist");
        var balance = chemical.getChild("balance");
        assertNotNull(balance, "/chemical balance must be registered");
        var ui = balance.getChild("ui");
        assertNotNull(ui, "/chemical balance ui must be registered");
        assertNotNull(ui.getChild("pos"), "/chemical balance ui <pos> must be registered");
        assertNotNull(balance.getChild("pos"), "/chemical balance <pos> must be registered");
        // /chemistry is the documented legacy alias of the same tree
        assertNotNull(dispatcher.getRoot().getChild("chemistry").getRedirect(),
                "/chemistry must redirect to /chemical");
    }

    @Test
    void consoleWithoutLevelReportsTheMissingLevel()
            throws CommandSyntaxException
    {
        int result = execute("chemical balance");
        assertEquals(0, result);
        assertTrue(joinMessages().contains("no server level"), joinMessages());
    }

    @Test
    void consoleWithCoordinatesParsesThePositionAndReportsTheMissingLevel()
            throws CommandSyntaxException
    {
        int result = execute("chemical balance 10 64 20");
        assertEquals(0, result);
        assertTrue(joinMessages().contains("no server level"), joinMessages());
    }

    @Test
    void uiWithoutLevelIsRejectedBeforeTheGuiOpens()
            throws CommandSyntaxException
    {
        int result = execute("chemical balance ui");
        assertEquals(0, result);
        assertTrue(joinMessages().contains("no server level"), joinMessages());
    }

    @Test
    void explicitPositionArgumentIsAcceptedByTheParser()
    {
        // parse only: the level branch is not reached, so this must not throw
        var parsed = dispatcher.parse("chemical balance 10 64 20", consoleSource(2));
        assertEquals(0, parsed.getReader().getRemainingLength());
        parsed = dispatcher.parse("chemical balance ui 10 64 20", consoleSource(2));
        assertEquals(0, parsed.getReader().getRemainingLength());
    }

    @Test
    void nonOperatorCannotUseTheDiagnosticTree()
    {
        // the /chemical tree stays operator-only (the GUI/overlay is the
        // player-facing path); Brigadier checks the root requirement first
        assertFalse(dispatcher.getRoot().getChild("chemical").canUse(consoleSource(0)));
        assertTrue(dispatcher.getRoot().getChild("chemical").canUse(consoleSource(2)));
    }

    @Test
    void unknownSubcommandStillFails()
    {
        assertThrows(CommandSyntaxException.class,
                () -> execute("chemical balance nope"));
    }

    private static String joinMessages()
    {
        return String.join("\n", MESSAGES);
    }
}
