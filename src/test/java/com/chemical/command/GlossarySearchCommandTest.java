package com.chemical.command;

import com.chemical.chemistry.GlossaryRegistry;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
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
 * V16 {@code /chemical glossary search <keyword>}: route/alias keywords,
 * declared aliases, language flag and clickable detail links through the real
 * Brigadier tree.
 */
class GlossarySearchCommandTest
{
    private static final List<Component> MESSAGES = new ArrayList<>();
    private static CommandDispatcher<CommandSourceStack> dispatcher;

    @BeforeAll
    static void setUp()
    {
        GlossaryRegistry.reload();
        dispatcher = new CommandDispatcher<>();
        GlossaryCommand.register(dispatcher);
        GlossaryCommand.resetLanguageSupplier();
    }

    @BeforeEach
    void clearMessages()
    {
        MESSAGES.clear();
    }

    @AfterEach
    void resetLanguage()
    {
        GlossaryCommand.resetLanguageSupplier();
        MESSAGES.clear();
    }

    private static CommandSourceStack source()
    {
        CommandSource commandSource = new CommandSource()
        {
            @Override
            public void sendSystemMessage(Component component)
            {
                MESSAGES.add(component);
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
        return new CommandSourceStack(commandSource, Vec3.ZERO, Vec2.ZERO, null,
                2, "console", Component.literal("console"), null, null);
    }

    private static int execute(String command) throws CommandSyntaxException
    {
        return dispatcher.execute(command, source());
    }

    private static String joined()
    {
        StringBuilder text = new StringBuilder();
        for (Component component : MESSAGES) text.append(component.getString()).append('\n');
        return text.toString();
    }

    private static void collectClicks(Component component, List<String> out)
    {
        ClickEvent click = component.getStyle().getClickEvent();
        if (click != null && click.getAction() == ClickEvent.Action.RUN_COMMAND)
            out.add(click.getValue());
        for (Component sibling : component.getSiblings()) collectClicks(sibling, out);
    }

    private static List<String> clicks()
    {
        List<String> out = new ArrayList<>();
        for (Component component : MESSAGES) collectClicks(component, out);
        return out;
    }

    @Test
    void searchRoutePrintsTheTermAliasesAndClickableDetail() throws CommandSyntaxException
    {
        int result = execute("chemical glossary search route");
        assertTrue(result >= 1, "route keyword must match at least the shipped route term");
        assertTrue(MESSAGES.get(0).getString().contains("Chemical glossary search \"route\""),
                MESSAGES.get(0).getString());
        String all = joined();
        assertTrue(all.contains("Route (路线)  [route]"), all);
        assertTrue(all.contains("aliases: route_search"), all);
        assertTrue(clicks().contains("/chemical glossary route"), "search result must be clickable: " + clicks());
    }

    @Test
    void searchAliasWithChineseLanguageFlagUsesChineseOutputAndKeepsLanguage()
            throws CommandSyntaxException
    {
        int result = execute("chemical glossary search --lang zh alias");
        assertTrue(result >= 1);
        assertTrue(MESSAGES.get(0).getString().contains("化学词典搜索“alias”"), MESSAGES.get(0).getString());
        String all = joined();
        assertTrue(all.contains("别名 (Alias)  [alias]"), all);
        assertTrue(all.contains("别名：aliases"), all);
        assertTrue(clicks().contains("/chemical glossary alias --lang zh"), "click must keep --lang zh: " + clicks());
    }

    @Test
    void searchFindsDeclaredAliasesAcrossTerms() throws CommandSyntaxException
    {
        int result = execute("chemical glossary search redox");
        assertTrue(result >= 2, "redox must find oxidation and reduction: " + joined());
        String all = joined();
        assertTrue(all.contains("[oxidation]"), all);
        assertTrue(all.contains("[reduction]"), all);
        assertTrue(all.contains("aliases: redox"), all);
    }

    @Test
    void unknownKeywordFailsWithoutPrintingAClickableTerm() throws CommandSyntaxException
    {
        assertEquals(0, execute("chemical glossary search zzz_no_such_keyword"));
        assertEquals(1, MESSAGES.size());
        assertTrue(joined().contains("zzz_no_such_keyword"));
        assertTrue(clicks().isEmpty());
    }

    @Test
    void searchSubtreeIsRegisteredAndMissingKeywordIsASyntaxError()
    {
        var glossary = dispatcher.getRoot().getChild("chemical").getChild("glossary");
        assertNotNull(glossary);
        assertNotNull(glossary.getChild("search"), "/chemical glossary search");
        assertNotNull(glossary.getChild("--lang"));
        assertNotNull(glossary.getChild("id"));
        assertEquals(0, dispatcher.parse("chemical glossary search route", source())
                .getReader().getRemainingLength());
        assertThrows(CommandSyntaxException.class, () -> execute("chemical glossary search"));
    }
}
