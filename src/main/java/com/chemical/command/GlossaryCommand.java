package com.chemical.command;

import com.chemical.chemistry.GlossaryRegistry;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * V3.3 {@code /chemical glossary ...}: a client-local dictionary command.
 *
 * <pre>
 * /chemical glossary                      list every term
 * /chemical glossary &lt;id&gt;                 definition plus clickable links
 * /chemical glossary &lt;id&gt; --lang en|zh    force the definition language
 * /chemical glossary --lang en|zh [id]    flag first, same behaviour
 * </pre>
 *
 * <p>The command is registered on the Forge <em>client</em> dispatcher by
 * {@link com.chemical.client.GlossaryClient}: the dictionary is a display-only
 * feature and the default language is the client language, which the server
 * never receives. An explicit {@code --lang} keeps working when the client
 * language is not the wanted one, and the clickable links carry the flag
 * forward so a detail chain stays in the chosen language.</p>
 *
 * <p>The tree and the output builders are plain command code: JUnit drives the
 * real Brigadier tree without a Minecraft bootstrap.</p>
 */
public final class GlossaryCommand
{
    public static final String ROOT = "chemical";
    public static final String NAME = "glossary";
    /** V16 keyword search subcommand: {@code /chemical glossary search <keyword>}. */
    public static final String SEARCH = "search";
    public static final String LANG_FLAG = "--lang";
    public static final String LANG_ARGUMENT = "lang";
    public static final String ID_ARGUMENT = "id";
    public static final String KEYWORD_ARGUMENT = "keyword";

    /** Client language by default; replaced by {@link #setLanguageSupplier}. */
    private static final Supplier<String> FALLBACK_LANGUAGE = () -> "en";
    private static volatile Supplier<String> languageSupplier = FALLBACK_LANGUAGE;

    private GlossaryCommand()
    {
    }

    /** Registers the command tree; null-safe so tests can call it directly. */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher)
    {
        if (dispatcher == null) return;
        dispatcher.register(Commands.literal(ROOT)
                .then(Commands.literal(NAME)
                        .executes(context -> list(context.getSource(), null))
                        // --lang <lang> [id]
                        .then(Commands.literal(LANG_FLAG)
                                .then(Commands.argument(LANG_ARGUMENT, StringArgumentType.word())
                                        .executes(context -> list(context.getSource(),
                                                StringArgumentType.getString(context, LANG_ARGUMENT)))
                                        .then(Commands.argument(ID_ARGUMENT, StringArgumentType.word())
                                                .executes(context -> show(context.getSource(),
                                                        StringArgumentType.getString(context, ID_ARGUMENT),
                                                        StringArgumentType.getString(context, LANG_ARGUMENT))))))
                        // V16 keyword search: route/alias keywords and term aliases.
                        .then(Commands.literal(SEARCH)
                                .then(Commands.literal(LANG_FLAG)
                                        .then(Commands.argument(LANG_ARGUMENT, StringArgumentType.word())
                                                .then(Commands.argument(KEYWORD_ARGUMENT,
                                                                StringArgumentType.greedyString())
                                                        .executes(context -> search(context.getSource(),
                                                                StringArgumentType.getString(context,
                                                                        KEYWORD_ARGUMENT),
                                                                StringArgumentType.getString(context,
                                                                        LANG_ARGUMENT))))))
                                .then(Commands.argument(KEYWORD_ARGUMENT, StringArgumentType.greedyString())
                                        .executes(context -> search(context.getSource(),
                                                StringArgumentType.getString(context, KEYWORD_ARGUMENT),
                                                null))))
                        // <id> [--lang <lang>]
                        .then(Commands.argument(ID_ARGUMENT, StringArgumentType.word())
                                .executes(context -> show(context.getSource(),
                                        StringArgumentType.getString(context, ID_ARGUMENT), null))
                                .then(Commands.literal(LANG_FLAG)
                                        .then(Commands.argument(LANG_ARGUMENT, StringArgumentType.word())
                                                .executes(context -> show(context.getSource(),
                                                        StringArgumentType.getString(context, ID_ARGUMENT),
                                                        StringArgumentType.getString(context, LANG_ARGUMENT))))))));
    }

    /** Replaces the language supplier (the client installs its locale reader). */
    public static void setLanguageSupplier(Supplier<String> supplier)
    {
        languageSupplier = supplier == null ? FALLBACK_LANGUAGE : supplier;
    }

    /** Restores the English fallback (JUnit helper). */
    public static void resetLanguageSupplier()
    {
        languageSupplier = FALLBACK_LANGUAGE;
    }

    /** Effective default language, never null: "en" unless the supplier says zh. */
    public static String defaultLanguage()
    {
        try
        {
            String language = normalizeLanguage(languageSupplier.get());
            return language == null ? "en" : language;
        }
        catch (RuntimeException e)
        {
            return "en";
        }
    }

    /**
     * Normalises a language token: "zh", "zh_cn", "zh-CN" and "chinese" all
     * become "zh"; "en", "en_us" and "english" become "en". Returns null for
     * anything else (the command then reports a failure).
     */
    public static String normalizeLanguage(String raw)
    {
        if (raw == null) return null;
        String code = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        if (code.equals("zh") || code.startsWith("zh_") || code.equals("chinese")) return "zh";
        if (code.equals("en") || code.startsWith("en_") || code.equals("english")) return "en";
        return null;
    }

    /** Click payload of a related term; {@code language} is null for the client default. */
    public static String clickCommand(String id, String language)
    {
        String command = "/" + ROOT + " " + NAME + " " + id;
        return language == null ? command : command + " " + LANG_FLAG + " " + language;
    }

    // -------------------------------------------------------------- execution

    private static int list(CommandSourceStack source, String requestedLanguage)
    {
        String language = resolveLanguage(source, requestedLanguage);
        if (language == null) return 0;
        GlossaryRegistry.ensureLoaded();
        List<GlossaryRegistry.Term> terms = GlossaryRegistry.all();
        if (terms.isEmpty())
        {
            source.sendFailure(Component.literal(language.equals("zh")
                    ? "化学词典数据未加载。" : "Chemical glossary data is not loaded."));
            return 0;
        }

        String explicit = requestedLanguage == null ? null : language;
        source.sendSuccess(() -> Component.literal(language.equals("zh")
                ? "化学词典（" + terms.size() + " 条）——点击词条查看定义"
                : "Chemical glossary (" + terms.size() + " terms) - click a term for its definition"), false);
        for (GlossaryRegistry.Term term : terms)
        {
            source.sendSuccess(() -> Component.literal(language.equals("zh")
                            ? term.termZh() + " (" + term.termEn() + ")  [" + term.id() + "]"
                            : term.termEn() + " (" + term.termZh() + ")  [" + term.id() + "]")
                    .withStyle(style -> style.withClickEvent(new ClickEvent(
                            ClickEvent.Action.RUN_COMMAND, clickCommand(term.id(), explicit)))), false);
        }
        return terms.size();
    }

    private static int show(CommandSourceStack source, String id, String requestedLanguage)
    {
        String language = resolveLanguage(source, requestedLanguage);
        if (language == null) return 0;
        GlossaryRegistry.ensureLoaded();
        Optional<GlossaryRegistry.Term> found = GlossaryRegistry.find(id);
        if (found.isEmpty())
        {
            source.sendFailure(Component.literal(language.equals("zh")
                    ? "未找到词条：" + id : "Unknown glossary term: " + id));
            return 0;
        }

        GlossaryRegistry.Term term = found.get();
        String explicit = requestedLanguage == null ? null : language;
        source.sendSuccess(() -> Component.literal(language.equals("zh")
                ? term.termZh() + " · " + term.termEn() + "  [" + term.id() + "]"
                : term.termEn() + " · " + term.termZh() + "  [" + term.id() + "]"), false);
        source.sendSuccess(() -> Component.literal(term.definition(language)), false);

        List<GlossaryRegistry.Term> related = GlossaryRegistry.links(term.id());
        MutableComponent links = Component.literal(language.equals("zh") ? "关联词条：" : "Related terms: ");
        if (related.isEmpty())
        {
            links.append(Component.literal(language.equals("zh") ? "（暂无）" : "(none)"));
        }
        else
        {
            for (int i = 0; i < related.size(); i++)
            {
                if (i > 0) links.append(Component.literal(" · "));
                GlossaryRegistry.Term link = related.get(i);
                String label = language.equals("zh")
                        ? link.termZh() + " (" + link.termEn() + ")"
                        : link.termEn() + " (" + link.termZh() + ")";
                links.append(Component.literal(label).withStyle(style -> style
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                                clickCommand(link.id(), explicit)))));
            }
        }
        source.sendSuccess(() -> links, false);
        return 1;
    }

    /**
     * V16 {@code /chemical glossary search <keyword> [--lang]}: keyword search
     * over ids, names, aliases and definitions. The keyword may be the literal
     * {@code route} or {@code alias} (both shipped terms have aliases), or any
     * declared alias such as {@code redox}. Matches are printed as clickable
     * term lines carrying their aliases.
     */
    private static int search(CommandSourceStack source, String keyword, String requestedLanguage)
    {
        String language = resolveLanguage(source, requestedLanguage);
        if (language == null) return 0;
        GlossaryRegistry.ensureLoaded();
        List<GlossaryRegistry.Term> matches = GlossaryRegistry.search(keyword);
        if (matches.isEmpty())
        {
            source.sendFailure(Component.literal(language.equals("zh")
                    ? "未找到匹配的化学词典词条：" + keyword
                    : "No glossary term matches: " + keyword));
            return 0;
        }
        String explicit = requestedLanguage == null ? null : language;
        source.sendSuccess(() -> Component.literal(language.equals("zh")
                ? "化学词典搜索“" + keyword + "”（" + matches.size() + " 条）"
                : "Chemical glossary search \"" + keyword + "\" (" + matches.size() + " match(es))"), false);
        for (GlossaryRegistry.Term term : matches)
        {
            String label = language.equals("zh")
                    ? term.termZh() + " (" + term.termEn() + ")  [" + term.id() + "]"
                    : term.termEn() + " (" + term.termZh() + ")  [" + term.id() + "]";
            String aliases = term.aliases().isEmpty() ? ""
                    : (language.equals("zh") ? "  别名：" : "  aliases: ")
                            + String.join("/", term.aliases());
            source.sendSuccess(() -> Component.literal(label + aliases).withStyle(style -> style
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND,
                            clickCommand(term.id(), explicit)))), false);
        }
        return matches.size();
    }

    /** Null when the explicit token is invalid (a failure message is sent). */
    private static String resolveLanguage(CommandSourceStack source, String requested)
    {
        if (requested == null) return defaultLanguage();
        String normalized = normalizeLanguage(requested);
        if (normalized == null)
        {
            String language = defaultLanguage();
            source.sendFailure(Component.literal(language.equals("zh")
                    ? "不支持的语言：" + requested + "（可用 zh/en）"
                    : "Unsupported language: " + requested + " (use zh/en)"));
            return null;
        }
        return normalized;
    }
}
