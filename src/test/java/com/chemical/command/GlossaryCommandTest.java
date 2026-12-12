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
 * V3.3 {@code /chemical glossary}: the real Brigadier tree, both argument
 * orders, the language fallback/flag, the clickable cross links and the failure
 * paths. Runs headlessly; the client command registration and the manual-click
 * path are client-only and are not exercised here.
 */
class GlossaryCommandTest
{
    private static CommandDispatcher<CommandSourceStack> dispatcher;
    private static final List<Component> MESSAGES = new ArrayList<>();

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

    private static CommandSourceStack source(int permission)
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
                permission, "console", Component.literal("console"), null, null);
    }

    private static int execute(String command) throws CommandSyntaxException
    {
        return dispatcher.execute(command, source(2));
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

    private static List<String> clickCommands()
    {
        List<String> out = new ArrayList<>();
        for (Component component : MESSAGES) collectClicks(component, out);
        return out;
    }

    private static String definition(String id, String language)
    {
        return GlossaryRegistry.find(id).orElseThrow().definition(language);
    }

    @Test
    void treeAcceptsBothIdAndLanguageOrders()
    {
        var chemical = dispatcher.getRoot().getChild("chemical");
        assertNotNull(chemical, "/chemical root");
        var glossary = chemical.getChild("glossary");
        assertNotNull(glossary, "/chemical glossary");
        assertNotNull(glossary.getChild("--lang"));
        assertNotNull(glossary.getChild("id"));

        for (String command : List.of(
                "chemical glossary",
                "chemical glossary oxidation",
                "chemical glossary oxidation --lang en",
                "chemical glossary --lang zh oxidation",
                "chemical glossary --lang zh"))
        {
            assertEquals(0, dispatcher.parse(command, source(2)).getReader().getRemainingLength(),
                    "unparsed remainder in " + command);
        }
    }

    @Test
    void listPrintsEveryTermWithAClickableDetailCommand() throws CommandSyntaxException
    {
        int result = execute("chemical glossary");
        List<GlossaryRegistry.Term> terms = GlossaryRegistry.all();
        assertEquals(terms.size(), result);
        assertEquals(terms.size() + 1, MESSAGES.size(), "header plus one line per term");
        assertTrue(MESSAGES.get(0).getString().contains(String.valueOf(terms.size())));

        List<String> clicks = clickCommands();
        for (GlossaryRegistry.Term term : terms)
            assertTrue(clicks.contains("/chemical glossary " + term.id()),
                    "list line of " + term.id() + " must be clickable");
    }

    @Test
    void detailPrintsTheSelectedLanguageDefinition() throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical glossary oxidation --lang zh"));
        assertTrue(joined().contains(definition("oxidation", "zh")));
        assertFalse(joined().contains(definition("oxidation", "en")),
                "an explicit --lang must pick exactly one definition language");

        MESSAGES.clear();
        assertEquals(1, execute("chemical glossary oxidation --lang en"));
        assertTrue(joined().contains(definition("oxidation", "en")));
        assertFalse(joined().contains(definition("oxidation", "zh")));
    }

    @Test
    void languageFlagBeforeTheIdIsEquivalent() throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical glossary --lang zh oxidation"));
        assertTrue(joined().contains(definition("oxidation", "zh")));
        assertTrue(joined().contains("关联词条"));
    }

    @Test
    void defaultLanguageIsEnglishWithoutTheFlag() throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical glossary reduction"));
        assertTrue(joined().contains(definition("reduction", "en")));
        assertTrue(joined().contains("Related terms"));
    }

    @Test
    void clientLanguageSupplierIsUsedWhenNoFlagIsGiven() throws CommandSyntaxException
    {
        GlossaryCommand.setLanguageSupplier(() -> "zh_cn");
        assertEquals(1, execute("chemical glossary hydrolysis"));
        assertTrue(joined().contains(definition("hydrolysis", "zh")));
        assertTrue(joined().contains("关联词条"));
    }

    @Test
    void relatedTermsAreClickableAndCarryTheLanguageFlag() throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical glossary oxidation --lang zh"));
        List<String> clicks = clickCommands();
        assertTrue(clicks.contains("/chemical glossary reduction --lang zh"),
                "related reduction link must keep the language: " + clicks);
        assertTrue(clicks.contains("/chemical glossary half_cell --lang zh"),
                "related half-cell link must keep the language: " + clicks);
    }

    @Test
    void relatedTermsWithoutAnExplicitFlagUseTheClickTimeDefault() throws CommandSyntaxException
    {
        assertEquals(1, execute("chemical glossary reduction"));
        List<String> clicks = clickCommands();
        assertTrue(clicks.contains("/chemical glossary oxidation"), "default links carry no --lang");
        assertTrue(clicks.contains("/chemical glossary half_cell"));
    }

    @Test
    void unknownTermFailsWithoutPrintingADefinition() throws CommandSyntaxException
    {
        assertEquals(0, execute("chemical glossary no_such_term"));
        assertTrue(joined().contains("no_such_term"));
    }

    @Test
    void unknownLanguageIsRejectedBeforeTouchingTheDictionary() throws CommandSyntaxException
    {
        assertEquals(0, execute("chemical glossary oxidation --lang fr"));
        assertTrue(joined().contains("fr"));
        assertEquals(1, MESSAGES.size(), "only the failure message is sent");
    }

    @Test
    void missingArgumentIsASyntaxError()
    {
        assertThrows(CommandSyntaxException.class,
                () -> execute("chemical glossary oxidation --lang"));
    }

    @Test
    void languageNormalisationAndClickPayloadArePureFunctions()
    {
        assertEquals("zh", GlossaryCommand.normalizeLanguage("zh"));
        assertEquals("zh", GlossaryCommand.normalizeLanguage("ZH_cn"));
        assertEquals("zh", GlossaryCommand.normalizeLanguage("zh-CN"));
        assertEquals("zh", GlossaryCommand.normalizeLanguage("chinese"));
        assertEquals("en", GlossaryCommand.normalizeLanguage("en_us"));
        assertEquals("en", GlossaryCommand.normalizeLanguage("English"));
        assertEquals(null, GlossaryCommand.normalizeLanguage("fr"));
        assertEquals(null, GlossaryCommand.normalizeLanguage(null));

        assertEquals("/chemical glossary mole",
                GlossaryCommand.clickCommand("mole", null));
        assertEquals("/chemical glossary mole --lang zh",
                GlossaryCommand.clickCommand("mole", "zh"));
    }
}
