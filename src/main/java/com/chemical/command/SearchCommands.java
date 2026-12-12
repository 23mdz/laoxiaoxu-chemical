package com.chemical.command;

import com.chemical.core.search.DdgProvider;
import com.chemical.core.search.KnowledgeEntry;
import com.chemical.core.search.KnowledgeStore;
import com.chemical.core.search.PendingResult;
import com.chemical.core.search.ReviewResult;
import com.chemical.core.search.SearchConfig;
import com.chemical.core.search.SearchResponse;
import com.chemical.core.search.SearchResult;
import com.chemical.core.search.SearchService;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.fml.loading.FMLPaths;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * {@code /chemical search} and {@code /chemical knowledge} commands: the chat
 * review gate for the optional online knowledge search.
 *
 * <p>The search command is server/admin tooling (the user requirement says
 * "S1+S3 minimal"): it only runs on request, refuses to touch the network
 * unless {@code config/chemical/search.json} has both {@code enabled=true} and
 * {@code allow_network=true}, performs the HTTP request on a daemon worker
 * thread (never on the server tick thread) and reports the numbered results
 * back on the server thread. Results stay in memory until a player runs
 * {@code /chemical knowledge adopt <index>}; nothing is written to game data
 * automatically.</p>
 *
 * <p>Per-player pending lists are intentionally not implemented in this
 * minimal version: the review list is server-wide (one admin session), and a
 * new search replaces it. Adopted entries persist in
 * {@code config/chemical/knowledge.json}.</p>
 */
public final class SearchCommands
{
    private static final int MAX_LISTED_RESULTS = 20;
    private static final int MAX_LISTED_KNOWLEDGE = 20;
    private static final int RESULT_TITLE_PREVIEW = 120;
    private static final int RESULT_SNIPPET_PREVIEW = 180;
    private static final int KNOWLEDGE_TITLE_PREVIEW = 100;
    private static final int KNOWLEDGE_TEXT_PREVIEW = 80;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable ->
    {
        Thread thread = new Thread(runnable, "chemical-search");
        thread.setDaemon(true);
        return thread;
    });

    private static volatile SearchService service;

    private SearchCommands()
    {
    }

    /** {@code /chemical search} subtree. */
    public static LiteralArgumentBuilder<CommandSourceStack> searchNode()
    {
        return Commands.literal("search")
                .executes(ctx -> status(ctx.getSource()))
                .then(Commands.argument("query", StringArgumentType.greedyString())
                        .executes(ctx -> startSearch(ctx.getSource(),
                                StringArgumentType.getString(ctx, "query"))));
    }

    /** {@code /chemical knowledge} subtree (list / adopt / reject / clear). */
    public static LiteralArgumentBuilder<CommandSourceStack> knowledgeNode()
    {
        return Commands.literal("knowledge")
                .executes(ctx -> listKnowledge(ctx.getSource()))
                .then(Commands.literal("list").executes(ctx -> listKnowledge(ctx.getSource())))
                .then(Commands.literal("clear").executes(ctx -> clearKnowledge(ctx.getSource())))
                .then(Commands.literal("adopt")
                        .then(Commands.argument("index", IntegerArgumentType.integer(1))
                                .executes(ctx -> adopt(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "index"), ""))
                                .then(Commands.argument("text", StringArgumentType.greedyString())
                                        .executes(ctx -> adopt(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "index"),
                                                StringArgumentType.getString(ctx, "text"))))))
                .then(Commands.literal("reject")
                        .then(Commands.argument("index", IntegerArgumentType.integer(1))
                                .executes(ctx -> reject(ctx.getSource(),
                                        IntegerArgumentType.getInteger(ctx, "index")))));
    }

    /** Shows the effective search configuration without touching the network. */
    private static int status(CommandSourceStack source)
    {
        SearchService search = service();
        SearchConfig config = search.config();
        success(source, "online knowledge search: enabled=" + config.enabled()
                + " allow_network=" + config.allowNetwork()
                + " provider=" + config.provider()
                + " endpoint=" + config.endpoint()
                + " max_results=" + config.maxResults()
                + " timeout_ms=" + config.timeoutMs());
        success(source, "config: config/chemical/search.json"
                + " | pending review items: " + search.pending().size()
                + " | knowledge entries: " + search.knowledge().size());
        if (!config.enabled() || !config.allowNetwork())
        {
            success(source, "network calls are disabled: /chemical search <query> will refuse to run");
        }
        return 1;
    }

    private static int startSearch(CommandSourceStack source, String query)
    {
        SearchService search;
        try
        {
            search = service();
        }
        catch (RuntimeException e)
        {
            source.sendFailure(Component.literal("search backend unavailable: " + e.getMessage()));
            return 0;
        }
        SearchConfig config = search.config();
        if (!config.enabled())
        {
            source.sendFailure(Component.literal("online knowledge search is disabled on this server "
                    + "(config/chemical/search.json: enabled=false); no network request was made"));
            return 0;
        }
        if (!config.allowNetwork())
        {
            source.sendFailure(Component.literal("online knowledge search is enabled but network access "
                    + "is not allowed (allow_network=false); no network request was made"));
            return 0;
        }
        success(source, "searching \"" + shortText(query, 120) + "\" via "
                + search.provider().displayName() + " (timeout " + config.timeoutMs()
                + " ms, max " + config.maxResults() + " results) ...");
        // HTTP must never run on the server tick thread; the worker reports back
        // through the server executor so chat writes stay on the server thread.
        WORKER.execute(() ->
        {
            SearchResponse response;
            try
            {
                response = search.search(query);
            }
            catch (Throwable t)
            {
                response = SearchResponse.error("search failed: " + t);
            }
            SearchResponse completed = response;
            try
            {
                source.getServer().execute(() -> report(source, completed));
            }
            catch (Throwable ignored)
            {
                // server stopped while the request was in flight: nothing to report
            }
        });
        return 1;
    }

    private static void report(CommandSourceStack source, SearchResponse response)
    {
        switch (response.status())
        {
            case DISABLED, EMPTY, ERROR ->
                    source.sendFailure(Component.literal("[search] " + response.message()));
            case OK ->
            {
                List<SearchResult> results = response.results();
                success(source, "[search] " + results.size() + " result(s). Review only: nothing is stored "
                        + "until you run /chemical knowledge adopt <index> [text]");
                int printed = Math.min(results.size(), MAX_LISTED_RESULTS);
                for (int i = 0; i < printed; i++)
                {
                    SearchResult result = results.get(i);
                    success(source, "[" + (i + 1) + "] " + shortText(result.title(), RESULT_TITLE_PREVIEW)
                            + " | " + result.url()
                            + " | " + shortText(result.snippet(), RESULT_SNIPPET_PREVIEW)
                            + " | confidence=" + result.confidence());
                }
                if (results.size() > printed)
                {
                    success(source, "... " + (results.size() - printed) + " more result(s) not shown");
                }
                success(source, "adopt: /chemical knowledge adopt <index> [text] | "
                        + "reject: /chemical knowledge reject <index>");
            }
        }
    }

    private static int adopt(CommandSourceStack source, int index, String text)
    {
        SearchService search = service();
        ReviewResult result = search.adopt(index, text);
        if (!result.ok())
        {
            source.sendFailure(Component.literal("[knowledge] " + result.message()));
            return 0;
        }
        KnowledgeEntry entry = result.entry();
        success(source, "[knowledge] adopted #" + index + " (" + search.knowledge().size()
                + " entries in config/chemical/knowledge.json)");
        success(source, "  " + shortText(entry.title(), KNOWLEDGE_TITLE_PREVIEW) + " | " + entry.url());
        success(source, "  provenance: source=" + entry.source() + " confidence=" + entry.confidence()
                + " adopted_at=" + entry.adoptedAt()
                + " | data supplement only, not an automatic simulation input");
        success(source, "  text: " + shortText(entry.text(), KNOWLEDGE_TEXT_PREVIEW));
        return 1;
    }

    private static int reject(CommandSourceStack source, int index)
    {
        SearchService search = service();
        ReviewResult result = search.reject(index);
        if (!result.ok())
        {
            source.sendFailure(Component.literal("[knowledge] " + result.message()));
            return 0;
        }
        success(source, "[knowledge] rejected #" + index + "; nothing was stored");
        return 1;
    }

    private static int listKnowledge(CommandSourceStack source)
    {
        SearchService search = service();
        List<KnowledgeEntry> entries = search.knowledge().entries();
        if (entries.isEmpty())
        {
            success(source, "[knowledge] no adopted entries yet (adopt a search result first)");
            return 1;
        }
        success(source, "[knowledge] " + entries.size() + " adopted entr"
                + (entries.size() == 1 ? "y" : "ies")
                + " (source=user-adopted, confidence=estimated; data supplements, not simulation inputs)");
        int printed = Math.min(entries.size(), MAX_LISTED_KNOWLEDGE);
        for (int i = 0; i < printed; i++)
        {
            KnowledgeEntry entry = entries.get(i);
            success(source, "[" + (i + 1) + "] " + shortText(entry.title(), KNOWLEDGE_TITLE_PREVIEW)
                    + " | " + entry.url() + " | adopted_at=" + entry.adoptedAt()
                    + " | text=" + shortText(entry.text(), KNOWLEDGE_TEXT_PREVIEW));
        }
        if (entries.size() > printed)
        {
            success(source, "... " + (entries.size() - printed) + " more entr"
                    + (entries.size() - printed == 1 ? "y" : "ies") + " not shown");
        }
        return 1;
    }

    private static int clearKnowledge(CommandSourceStack source)
    {
        SearchService search = service();
        int count = search.knowledge().size();
        if (!search.knowledge().clear())
        {
            source.sendFailure(Component.literal("[knowledge] could not clear the knowledge store: "
                    + search.knowledge().lastError()));
            return 0;
        }
        success(source, "[knowledge] cleared " + count + " entr" + (count == 1 ? "y" : "ies")
                + " from config/chemical/knowledge.json");
        return 1;
    }

    /**
     * Lazily loads {@code config/chemical/search.json} and the knowledge store.
     * The default template is written on first use; clients never reach this
     * class because the command tree only exists on the logical server.
     */
    private static SearchService service()
    {
        SearchService local = service;
        if (local != null) return local;
        synchronized (SearchCommands.class)
        {
            if (service == null)
            {
                Path dir = FMLPaths.CONFIGDIR.get().resolve("chemical");
                Path configFile = dir.resolve("search.json");
                SearchConfig config = SearchConfig.load(configFile);
                SearchConfig.writeTemplate(configFile);
                KnowledgeStore knowledge = new KnowledgeStore(dir.resolve("knowledge.json"));
                service = new SearchService(config, new DdgProvider(config), knowledge);
            }
            return service;
        }
    }

    private static void success(CommandSourceStack source, String message)
    {
        source.sendSuccess(() -> Component.literal(message), false);
    }

    private static String shortText(String text, int max)
    {
        if (text == null) return "";
        String trimmed = text.replace('\n', ' ').replace('\r', ' ').trim();
        if (trimmed.length() <= max) return trimmed;
        return trimmed.substring(0, max) + "...";
    }
}
