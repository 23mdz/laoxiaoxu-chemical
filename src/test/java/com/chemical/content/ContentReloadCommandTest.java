package com.chemical.content;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.command.ChemicalCommands;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.9-23: Brigadier wiring and failure path of
 * {@code /chemical content reload [dir]}. The success path (which calls the real
 * data-table reload) is covered by {@link ContentReloadTest} with a stub
 * reloader and by the live dedicated-server command run documented in
 * {@code docs/p3/p3.9-final.md}.
 */
class ContentReloadCommandTest
{
    private static CommandDispatcher<CommandSourceStack> dispatcher;
    private static final List<String> MESSAGES = new ArrayList<>();
    private static final String MARKER = "command_guard_marker";
    private static final List<String> REFERENCE_SUBSTANCES = List.of(
            "water", "hydrogen", "ethylamine", "ethene", "nickel", "iron");
    private static Map<String, Boolean> ownedBuiltins = new LinkedHashMap<>();

    @BeforeAll
    static void registerCommandTree()
    {
        dispatcher = new CommandDispatcher<>();
        ChemicalCommands.register(dispatcher);
    }

    @BeforeEach
    @AfterEach
    void cleanup()
    {
        MESSAGES.clear();
        SubstanceManager.remove(MARKER);
        for (String id : List.of("p39_nitroethane", "p39_diethylamine", "p39_butanoic_acid",
                "p39_n_n_diethylbutanamide"))
            SubstanceManager.remove(id);
        for (String id : List.of("p39_nitroethane_hydrogenation", "p39_ethylamine_ethylation"))
            com.chemical.reaction.ReactionRegistry.remove(id);
        ContentPackTestSupport.release(ownedBuiltins);
        ownedBuiltins = new LinkedHashMap<>();
        ContentPackRegistry.reset();
    }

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

    private static int execute(String command, int permission) throws CommandSyntaxException
    {
        return dispatcher.execute(command, consoleSource(permission));
    }

    @Test
    void reloadNodeIsRegisteredUnderContent()
    {
        var chemical = dispatcher.getRoot().getChild("chemical");
        assertNotNull(chemical);
        var content = chemical.getChild("content");
        assertNotNull(content, "/chemical content must be registered");
        var reload = content.getChild("reload");
        assertNotNull(reload, "/chemical content reload must be registered");
        assertNotNull(reload.getChild("dir"), "the optional directory argument must be registered");
        assertNotNull(content.getChild("routes"), "/chemical content routes must be registered");
        assertNotNull(dispatcher.getRoot().getChild("chemistry").getRedirect());
    }

    @Test
    void declaredRouteIsListedAfterPackLoad() throws CommandSyntaxException
    {
        ownedBuiltins = ContentPackTestSupport.ensureSubstances(
                REFERENCE_SUBSTANCES.toArray(String[]::new));
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(ContentPackTestSupport.p39Pack());
        assertTrue(report.success(), report.summary());

        int result = execute("chemical content routes", 2);

        assertTrue(result >= 1, MESSAGES.toString());
        assertTrue(MESSAGES.stream().anyMatch(line -> line.contains("content routes: 1")),
                MESSAGES.toString());
        assertTrue(MESSAGES.stream().anyMatch(line -> line.contains("p39_diethylamine_route")
                && line.contains("target=p39_diethylamine")), MESSAGES.toString());
    }

    @Test
    void invalidDirectoryReportsFailureAndPreservesOldContent() throws CommandSyntaxException
    {
        SubstanceManager.register(new Substance(MARKER, "X", "Command marker", "Command marker",
                SubstanceState.SOLID, 0xFFFFFFFF, 1.0, 10.0, 0.0, 100.0, new LinkedHashSet<>()));

        int result = execute("chemical content reload " + "does/not/exist/p39_pack", 2);

        assertEquals(0, result, "a failed reload reports a command failure");
        assertTrue(MESSAGES.stream().anyMatch(line -> line.contains("content reload failed")),
                MESSAGES.toString());
        assertTrue(MESSAGES.stream().anyMatch(line -> line.contains("content directory not found")),
                MESSAGES.toString());
        assertTrue(SubstanceManager.get(MARKER).isPresent(), "old content survived the rejection");
    }

    @Test
    void commandTreeIsPermissionLevelTwo() throws CommandSyntaxException
    {
        assertThrows(CommandSyntaxException.class,
                () -> execute("chemical content reload does/not/exist", 0));
        assertTrue(SubstanceManager.get(MARKER).isEmpty());
    }
}
