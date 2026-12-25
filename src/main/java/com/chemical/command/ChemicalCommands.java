package com.chemical.command;

import com.chemical.ChemicalMod;
import com.chemical.api.Substance;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.blockentity.GasTankBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.chemistry.ChallengeBook;
import com.chemical.chemistry.ChallengeMode;
import com.chemical.chemistry.FertilizerInference;
import com.chemical.chemistry.FluidColorCoverage;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.chemistry.sandbox.CapabilityJsonLoader;
import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.core.reaction.sandbox.CapabilityCatalog;
import com.chemical.core.reaction.sandbox.SpeciesCapability;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.species.impl.SpeciesExtras;
import com.chemical.core.thermo.impl.GibbsFeasibility;
import com.chemical.item.IncidentReport;
import com.chemical.item.IncidentReportItem;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.chemical.reaction.generator.GroupContribution;
import com.chemical.reaction.generator.ProposalEngine;
import com.chemical.reaction.generator.ProposalEnvironment;
import com.chemical.reaction.generator.ProposalReport;
import com.chemical.reaction.generator.ProposalRule;
import com.chemical.reaction.route.RouteBrowser;
import com.chemical.reaction.route.RouteChainRegistry;
import com.chemical.reaction.route.RouteQuery;
import com.chemical.reaction.route.RouteReport;
import com.chemical.reaction.route.RouteResult;
import com.chemical.reaction.route.RouteSearch;
import com.chemical.reaction.route.RouteSearchReport;
import com.chemical.reaction.sandbox.VesselSandboxRunner;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * {@code /chemical} debug commands: inspect (held item + looked-at vessel),
 * dump substance/reaction (full data-driven definitions), debug reactor
 * (rich vessel state), network (pump/jacket diagnostics), pour (amount chooser),
 * panel (reactor status screen), sandbox/sandboxat (generic P4.1 kinetics on
 * the looked-at vessel or at a block position), sandboxon (per-vessel opt-in
 * for the automatic fallback) and reload (hot-reload the data tables).
 */
public final class ChemicalCommands
{
    /** Routes the command searches for; extra routes are only counted, not printed. */
    private static final int ROUTE_COMMAND_MAX_ROUTES = 20;
    /** Routes printed per invocation (the rest are counted in the header). */
    private static final int ROUTE_COMMAND_PRINTED_ROUTES = 3;
    /** Cached capability catalog for {@code propose}; loaded once per server. */
    private static volatile CapabilityCatalog proposeCatalog;
    /** True once the capability catalog load was attempted (null result = unavailable). */
    private static volatile boolean proposeCatalogLoaded = false;
    /** Vessel headers printed by one {@code /chemical vessel channels} invocation. */
    private static final int VESSEL_CHANNEL_MAX_VESSELS = 24;
    /** Player fallback radius: "nearest vessel" only makes sense close by. */
    private static final double VESSEL_CHANNEL_NEAREST_RANGE = 16.0;
    /** Chunk radius scanned around a player for the nearest-vessel fallback. */
    private static final int VESSEL_CHANNEL_NEAREST_CHUNKS = 2;
    /** Chunk radius scanned around spawn when a console lists all loaded vessels. */
    private static final int VESSEL_CHANNEL_SPAWN_CHUNKS = 10;
    /** Upper bound for the per-player chunk scan (commands must stay cheap). */
    private static final int VESSEL_CHANNEL_PLAYER_CHUNKS = 10;
    /** Reaction vessel flag that marks an electrolysis-driven reaction. */
    private static final String ELECTROLYSIS_FLAG = "ELECTROLYSES";
    /** Temperature of the bundled formation values: 298.15 K at 1 bar. */
    private static final double FEASIBILITY_REFERENCE_TEMPERATURE_K = 298.15;
    /** Bundled Gibbs formation table; loaded lazily because the command is rare. */
    private static GibbsFeasibility sharedFeasibility;

    private ChemicalCommands()
    {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher)
    {
        // the whole tree is server/diagnostic tooling: a normal player could
        // otherwise spawn apparatus or inspect every vessel with it
        var chemical = Commands.literal("chemical").requires(src -> src.hasPermission(2))
                .then(Commands.literal("inspect").executes(ctx -> inspect(ctx.getSource())))
                // V11-03: read-only coverage report of the render colours
                // (authored / estimated / transparent) over every substance.
                .then(Commands.literal("colors").executes(ctx -> colors(ctx.getSource())))
                // V7.2: read-only N/P/K grade inference for one substance; no
                // recipe/synthesis output is attached to this node.
                .then(Commands.literal("fertilizer")
                        .then(Commands.argument("substance", StringArgumentType.word())
                                .executes(ctx -> fertilizer(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "substance")))))
                // V7.2b: read-only multi-use inference (fertilizer + explosive can
                // both be reported at once); no synthesis/acquisition guidance.
                .then(Commands.literal("uses")
                        .then(Commands.argument("substance", StringArgumentType.word())
                                .executes(ctx -> uses(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "substance")))))
                .then(SearchCommands.searchNode())
                .then(SearchCommands.knowledgeNode())
                .then(Commands.literal("dump")
                        .then(Commands.literal("substance")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> dumpSubstance(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "id")))))
                        .then(Commands.literal("reaction")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> dumpReaction(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "id"))))))
                // P6b.5 three-state Gibbs screen: the electrolysis flag may come
                // from the reaction data (ELECTROLYSES vessel flag) or the command.
                .then(Commands.literal("feasibility")
                        .then(Commands.literal("--electrolysis")
                                .then(Commands.argument("reaction", StringArgumentType.word())
                                        .executes(ctx -> feasibility(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "reaction"), true))))
                        .then(Commands.argument("reaction", StringArgumentType.word())
                                .executes(ctx -> feasibility(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "reaction"), false))
                                .then(Commands.literal("--electrolysis")
                                        .executes(ctx -> feasibility(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "reaction"), true)))))
                .then(Commands.literal("audit")
                        .then(Commands.literal("content").executes(ctx -> auditContent(ctx.getSource()))))
                .then(Commands.literal("content").requires(src -> src.hasPermission(2))
                        .then(Commands.literal("reload")
                                .executes(ctx -> contentReload(ctx.getSource(), null))
                                .then(Commands.argument("dir", StringArgumentType.greedyString())
                                        .executes(ctx -> contentReload(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "dir")))))
                        .then(Commands.literal("routes").executes(ctx -> contentRoutes(ctx.getSource()))))
                .then(Commands.literal("give").requires(src -> src.hasPermission(2))
                        .then(Commands.literal("apparatus")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> giveApparatus(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "id")))))
                        .then(Commands.literal("substance")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> giveSubstance(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "id"), 100.0, 1.0))
                                        .then(Commands.argument("grams",
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0.0, 100000.0))
                                                .executes(ctx -> giveSubstance(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "id"),
                                                        com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(ctx, "grams"), 1.0))
                                                .then(Commands.argument("purity",
                                                                com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(0.0, 1.0))
                                                        .executes(ctx -> giveSubstance(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "id"),
                                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(ctx, "grams"),
                                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(ctx, "purity")))))))
                        // V7.2b: the inferred fertiliser behaviour path. The stack
                        // carries the substance id in item NBT; any substance the
                        // use layer lists as fertilizer is accepted.
                        .then(Commands.literal("fertilizer")
                                .then(Commands.argument("substance", StringArgumentType.word())
                                        .executes(ctx -> giveFertilizer(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "substance"))))))
                .then(Commands.literal("vessel")
                        .then(Commands.literal("export").executes(ctx -> vesselExport(ctx.getSource())))
                        .then(Commands.literal("clear").executes(ctx -> vesselClear(ctx.getSource())))
                        .then(Commands.literal("channels")
                                .executes(ctx -> vesselChannels(ctx.getSource(), null))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> vesselChannels(ctx.getSource(),
                                                BlockPosArgument.getBlockPos(ctx, "pos"))))))
                // V10-05: read the persisted batch ledger (recent batches + unaccounted mass).
                .then(Commands.literal("batch")
                        .executes(ctx -> batchReport(ctx.getSource(), null))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(ctx -> batchReport(ctx.getSource(),
                                        BlockPosArgument.getBlockPos(ctx, "pos")))))
                .then(Commands.literal("debug")
                        .then(Commands.literal("reactor").executes(ctx -> debugReactor(ctx.getSource())))
                        .then(Commands.literal("network").executes(ctx -> debugNetwork(ctx.getSource())))
                        .then(Commands.literal("pour").executes(ctx -> debugPour(ctx.getSource())))
                        .then(Commands.literal("panel").executes(ctx -> debugPanel(ctx.getSource())))
                        .then(Commands.literal("sandbox")
                                .then(Commands.argument("seconds",
                                                IntegerArgumentType.integer(1, VesselSandboxRunner.MAX_SECONDS))
                                        .executes(ctx -> debugSandbox(ctx.getSource(),
                                                IntegerArgumentType.getInteger(ctx, "seconds")))))
                        .then(Commands.literal("sandboxat")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .then(Commands.argument("seconds",
                                                        IntegerArgumentType.integer(1, VesselSandboxRunner.MAX_SECONDS))
                                                .executes(ctx -> debugSandboxAt(ctx.getSource(),
                                                        BlockPosArgument.getBlockPos(ctx, "pos"),
                                                        IntegerArgumentType.getInteger(ctx, "seconds"))))))
                        .then(Commands.literal("sandboxon")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                                .executes(ctx -> debugSandboxOn(ctx.getSource(),
                                                        BlockPosArgument.getBlockPos(ctx, "pos"),
                                                        BoolArgumentType.getBool(ctx, "enabled")))))))
                .then(Commands.literal("flowsheet")
                        .executes(ctx -> flowsheet(ctx.getSource(), FlowView.OVERVIEW))
                        .then(Commands.literal("info")
                                .executes(ctx -> flowsheet(ctx.getSource(), FlowView.OVERVIEW)))
                        .then(Commands.literal("devices")
                                .executes(ctx -> flowsheet(ctx.getSource(), FlowView.DEVICES)))
                        .then(Commands.literal("edges")
                                .executes(ctx -> flowsheet(ctx.getSource(), FlowView.EDGES)))
                        .then(Commands.literal("report")
                                .executes(ctx -> flowsheet(ctx.getSource(), FlowView.REPORT)))
                        .then(Commands.literal("diagnostics")
                                .executes(ctx -> flowsheet(ctx.getSource(), FlowView.DIAGNOSTICS)))
                        .then(Commands.literal("compile")
                                .executes(ctx -> flowsheetCompile(ctx.getSource())))
                        .then(Commands.literal("commit")
                                .then(Commands.argument("state",
                                                com.mojang.brigadier.arguments.BoolArgumentType.bool())
                                        .executes(ctx -> flowsheetCommit(ctx.getSource(),
                                                com.mojang.brigadier.arguments.BoolArgumentType.getBool(ctx, "state")))))
                        // P6c: dry-run plan for one route target (RouteBrowser x
                        // apparatus requirement). Never places a block.
                        .then(Commands.literal("plan")
                                .then(Commands.argument("target", StringArgumentType.word())
                                        .executes(ctx -> flowsheetPlan(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "target"))))))
                // V10.6: bill of materials of the same dry-run plan compared
                // with the caller's inventory; read-only, nothing is bought.
                .then(Commands.literal("bom")
                        .then(Commands.argument("target", StringArgumentType.word())
                                .executes(ctx -> bom(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "target")))))
                .then(Commands.literal("stream")
                        .executes(ctx -> streamSummary(ctx.getSource())))
                // P3.8-2: material/energy balance of one network, printed from the
                // same snapshot the stream table GUI renders ("ui" opens the GUI)
                .then(Commands.literal("balance")
                        .executes(ctx -> balance(ctx.getSource(), null, false))
                        .then(Commands.literal("ui")
                                .executes(ctx -> balance(ctx.getSource(), null, true))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> balance(ctx.getSource(),
                                                BlockPosArgument.getBlockPos(ctx, "pos"), true))))
                        .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                .executes(ctx -> balance(ctx.getSource(),
                                        BlockPosArgument.getBlockPos(ctx, "pos"), false))))
                .then(Commands.literal("routes")
                        .then(Commands.argument("target", StringArgumentType.word())
                                .executes(ctx -> routes(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "target"),
                                        RouteQuery.DEFAULT_MAX_STEPS))
                                .then(Commands.argument("maxSteps",
                                                IntegerArgumentType.integer(1, RouteQuery.MAX_STEPS))
                                        .executes(ctx -> routes(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "target"),
                                                IntegerArgumentType.getInteger(ctx, "maxSteps"))))))
                // V16: ranked target-to-route search and route-to-equipment
                // advice. Kept as a separate `route` subtree so the older
                // `routes` command stays byte-for-byte compatible.
                .then(Commands.literal("route")
                        .then(Commands.literal("search")
                                .then(Commands.argument("target", StringArgumentType.word())
                                        .executes(ctx -> routeSearch(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "target"), null))
                                        .then(Commands.argument("available", StringArgumentType.greedyString())
                                                .executes(ctx -> routeSearch(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "target"),
                                                        StringArgumentType.getString(ctx, "available"))))))
                        .then(Commands.literal("equipment")
                                .then(Commands.argument("target", StringArgumentType.word())
                                        .executes(ctx -> routeEquipment(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "target"), null))
                                        .then(Commands.argument("available", StringArgumentType.greedyString())
                                                .executes(ctx -> routeEquipment(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "target"),
                                                        StringArgumentType.getString(ctx, "available")))))))
                // V15.1: authored >=3-step reaction chains (RouteChainRegistry).
                .then(Commands.literal("chains")
                        .executes(ctx -> chains(ctx.getSource(), null))
                        .then(Commands.argument("target", StringArgumentType.word())
                                .executes(ctx -> chains(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "target")))))
                // P6b.6/P6b.8: candidate generator rules for a target category or
                // substance id. Every candidate is TEMPLATE/UNKNOWN; hand-authored
                // reactions are listed as a separate verified=true group.
                .then(Commands.literal("propose")
                        .then(Commands.argument("target", StringArgumentType.word())
                                .executes(ctx -> propose(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "target"), null))
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> propose(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "target"),
                                                BlockPosArgument.getBlockPos(ctx, "pos"))))))
                // V1.3a: admin-only drug dose entry point (no acquisition path is
                // documented here; the effect table is the data surface).
                .then(Commands.literal("drug").requires(src -> src.hasPermission(2))
                        .then(Commands.argument("player", EntityArgument.player())
                                .then(Commands.argument("drug", StringArgumentType.word())
                                        .then(Commands.argument("grams",
                                                        DoubleArgumentType.doubleArg(0.1, 100.0))
                                                .executes(ctx -> drug(ctx.getSource(),
                                                        EntityArgument.getPlayer(ctx, "player"),
                                                        StringArgumentType.getString(ctx, "drug"),
                                                        DoubleArgumentType.getDouble(ctx, "grams")))))))
                // V6: current-dimension network tick statistics (read-only).
                .then(Commands.literal("stats").executes(ctx -> stats(ctx.getSource())))
                // Quality §4 C: per-system tick budget consumption (read-only).
                .then(Commands.literal("budgets").executes(ctx -> budgets(ctx.getSource())))
                // V6: read-only archive of incident reports near the player.
                .then(Commands.literal("incidents").executes(ctx -> incidents(ctx.getSource())))
                // V6: challenge mode on/off (config default in challenge.json).
                .then(Commands.literal("challenge")
                        .executes(ctx -> challenge(ctx.getSource(), null))
                        .then(Commands.argument("enabled", BoolArgumentType.bool())
                                .executes(ctx -> challenge(ctx.getSource(),
                                        BoolArgumentType.getBool(ctx, "enabled")))))
                // V10.4: the three challenge-book achievements of this dimension
                // (read-only; console/RCON friendly - no player required).
                .then(Commands.literal("challenges").executes(ctx -> challenges(ctx.getSource())))
                // V9-a multiblock query/assembly subtree (list/status/pos/inspect/validate/assemble/disassemble)
                .then(com.chemical.command.MultiblockCommands.node())
                .then(Commands.literal("reload").requires(src -> src.hasPermission(2))
                        .executes(ctx -> reload(ctx.getSource())));
        dispatcher.register(chemical);
        // the documentation and the old play loop use /chemistry: keep both
        // spellings pointing at the same command tree
        dispatcher.register(Commands.literal("chemistry")
                .redirect(dispatcher.getRoot().getChild("chemical")));
        // V1.3a: install the drug tick as soon as a server accepts players, so a
        // relogged player's persisted drug state keeps metabolising (the dose
        // paths call the same idempotent installer).
        com.chemical.item.DrugState.install();
    }

    private static int inspect(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        var held = player.getMainHandItem();
        source.sendSuccess(() -> Component.literal(
                "held item: " + held.getItem().builtInRegistryHolder().key().location()
                        + " count=" + held.getCount()), false);
        source.sendSuccess(() -> Component.literal(
                "held container NBT: " + held.getTagElement("container")), false);
        held.getCapability(ChemicalContainerCapability.CAPABILITY).ifPresent(c ->
                source.sendSuccess(() -> Component.literal(
                        "held capability: capacity=" + c.getCapacity()
                                + " mL, contents=" + c.getContents()
                                + ", occupied=" + String.format("%.2f", c.getTotalVolume()) + " mL"), false));

        var vessel = lookedAtVessel(source);
        if (vessel != null)
            vesselLines(source, vessel);
        return 1;
    }

    /** V11-03: read-only colour coverage report; never mutates a substance. */
    private static int colors(CommandSourceStack source)
    {
        FluidColorCoverage.Report report = FluidColorCoverage.scanAll();
        source.sendSuccess(() -> Component.literal(FluidColorCoverage.describe(report)), false);
        if (report.transparent() > 0)
        {
            String ids = report.of(FluidColorCoverage.Source.TRANSPARENT).stream()
                    .map(FluidColorCoverage.Entry::id)
                    .reduce((a, b) -> a + ", " + b).orElse("");
            source.sendSuccess(() -> Component.literal("transparent (not guessed): " + ids), false);
        }
        return report.total();
    }

    private static int dumpSubstance(CommandSourceStack source, String id) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        var s = com.chemical.chemistry.SubstanceManager.get(id);
        if (s.isEmpty())
        {
            source.sendFailure(Component.literal("unknown substance: " + id));
            return 0;
        }
        var sub = s.get();
        source.sendSuccess(() -> Component.literal(
                "substance " + id + " = " + sub.formula()
                        + " | " + sub.nameEn() + " / " + sub.nameZh()
                        + " | state=" + sub.state()
                        + " | density=" + sub.density() + " g/mL"
                        + " | molar=" + sub.molarMass() + " g/mol"
                        + " | mp=" + sub.meltingC() + " C bp=" + sub.boilingC() + " C"
                        + " | flags=" + sub.flags()), false);
        com.chemical.chemistry.AcidityRegistry.get(id).ifPresent(a -> source.sendSuccess(() ->
                Component.literal("  acidity: " + (a.base() ? "base" : "acid")
                        + (a.strong() ? " strong" : " weak pKa=" + a.pKa())), false));
        source.sendSuccess(() -> Component.literal(
                "  specific heat: " + com.chemical.chemistry.ThermoRegistry.specificHeat(id, sub.state()) + " J/g/K"), false);
        return 1;
    }

    /**
     * V7.2 {@code /chemical fertilizer <substance>}: prints the elemental
     * N/P/K grade, the 0..5 strength tier and the crop hint. Read-only; the
     * output deliberately contains no synthesis or usage guidance.
     */
    private static int fertilizer(CommandSourceStack source, String id)
    {
        var found = SubstanceManager.get(id);
        if (found.isEmpty())
        {
            source.sendFailure(Component.literal("unknown substance: " + id));
            return 0;
        }
        for (String line : fertilizerLines(found.get()))
            source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /** Pure text builder of {@code /chemical fertilizer}; tested headlessly. */
    static List<String> fertilizerLines(Substance substance)
    {
        FertilizerInference.Profile profile = FertilizerInference.infer(substance);
        List<String> lines = new ArrayList<>();
        lines.add("fertilizer " + profile.substanceId() + " formula="
                + (profile.formula().isBlank() ? "?" : profile.formula()));
        lines.add(String.format(Locale.ROOT,
                "  grade=%s strength=%d/5 total=%.2f wt%% (N=%.2f P=%.2f K=%.2f) major=%s",
                profile.grade(), profile.strength(), profile.totalNutrientPercent(),
                profile.nitrogenPercent(), profile.phosphorusPercent(), profile.potassiumPercent(),
                profile.majorNutrients().isEmpty() ? "none" : profile.majorNutrients()));
        lines.add("  crops=" + cropLabels(profile));
        lines.add("  provenance=" + profile.confidence() + " (" + profile.note()
                + "; read-only, no synthesis guidance)");
        return lines;
    }

    private static String cropLabels(FertilizerInference.Profile profile)
    {
        if (profile.cropUses().isEmpty()) return "none";
        StringBuilder text = new StringBuilder();
        for (FertilizerInference.CropUse use : profile.cropUses())
        {
            if (text.length() > 0) text.append(", ");
            text.append(use.label());
        }
        return text.toString();
    }

    /**
     * V7.2b {@code /chemical uses <substance>}: prints every inferred use with
     * its confidence and parameters. Read-only; the output deliberately
     * contains no synthesis or acquisition guidance.
     */
    private static int uses(CommandSourceStack source, String id)
    {
        var found = SubstanceManager.get(id);
        if (found.isEmpty())
        {
            source.sendFailure(Component.literal("unknown substance: " + id));
            return 0;
        }
        for (String line : usesLines(found.get()))
            source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /** Pure text builder of {@code /chemical uses}; tested headlessly. */
    static List<String> usesLines(Substance substance)
    {
        com.chemical.core.usecase.UseInference.Uses result =
                com.chemical.core.usecase.UseInference.infer(substance);
        List<String> lines = new ArrayList<>();
        lines.add("uses " + result.substanceId() + " formula="
                + (result.formula().isBlank() ? "?" : result.formula()));
        if (!result.known())
        {
            lines.add("  uses=0 confidence=" + result.confidence());
            lines.add("  oxygen_balance=" + oxygenBalanceText(result));
            lines.add("  heat_of_combustion=" + heatOfCombustionText(result));
            lines.add("  note=" + result.note());
            return lines;
        }
        lines.add("  uses=" + result.uses().size() + " confidence=" + result.confidence());
        for (com.chemical.core.usecase.UseInference.InferredUse use : result.uses())
        {
            lines.add("  - " + use.useId() + " (" + use.confidence() + ") rule=" + use.ruleId());
            com.chemical.core.usecase.UseInference.domain(use.useId()).ifPresent(domain ->
            {
                lines.add("      label=" + domain.label());
                if (!domain.description().isBlank())
                    lines.add("      description=" + domain.description());
            });
            if (!use.source().isBlank()) lines.add("      source=" + use.source());
            lines.add("      params=" + paramsText(use.params()));
            if (!use.evidence().isBlank()) lines.add("      evidence=" + use.evidence());
        }
        lines.add("  oxygen_balance=" + oxygenBalanceText(result));
        lines.add("  heat_of_combustion=" + heatOfCombustionText(result));
        com.chemical.core.usecase.UseInference.ExplosiveEligibility eligibility =
                result.explosive();
        lines.add("  explosive_eligibility=" + (eligibility.eligible()
                ? "yes (" + eligibility.role() + ": " + eligibility.reason() + ")"
                : "no (" + eligibility.reason() + ")"));
        lines.add("  note=" + result.note());
        return lines;
    }

    private static String oxygenBalanceText(
            com.chemical.core.usecase.UseInference.Uses result)
    {
        com.chemical.core.usecase.UseInference.OxygenBalance balance = result.oxygenBalance();
        if (balance.known())
            return String.format(Locale.ROOT, "%+.2f%%", balance.percent())
                    + " (OB% = (O - 2C - 0.5H)/M*1600; " + balance.note() + ")";
        return "UNKNOWN (" + balance.note() + ")";
    }

    private static String heatOfCombustionText(
            com.chemical.core.usecase.UseInference.Uses result)
    {
        if (result.deltaHcKnown())
            return String.format(Locale.ROOT, "%.1f kJ/mol (%s)",
                    result.deltaHcKjPerMol(), result.deltaHcSource());
        String reason = result.deltaHcReason().isBlank() ? "" : ": " + result.deltaHcReason();
        return "UNKNOWN (" + result.deltaHcSource() + reason + ")";
    }

    private static String paramsText(java.util.Map<String, String> params)
    {
        if (params.isEmpty()) return "none";
        StringBuilder text = new StringBuilder();
        for (java.util.Map.Entry<String, String> entry : params.entrySet())
        {
            if (text.length() > 0) text.append(' ');
            text.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return text.toString();
    }

    /**
     * V7.2b {@code /chemical give fertilizer <substance>}: hands out the normal
     * ammonium nitrate fertiliser item tagged with the substance id in NBT, so
     * the inferred fertiliser behaviour can be used without a new item.
     */
    private static int giveFertilizer(CommandSourceStack source, String id)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        var found = SubstanceManager.get(id);
        if (found.isEmpty())
        {
            source.sendFailure(Component.literal("unknown substance: " + id));
            return 0;
        }
        var uses = com.chemical.core.usecase.UseInference.infer(found.get());
        if (!uses.hasUse("fertilizer"))
        {
            source.sendFailure(Component.literal("not a fertiliser (no N/P/K): " + id));
            return 0;
        }
        var registered = com.chemical.ChemicalRegistries.AMMONIUM_NITRATE_FERTILIZER_ITEM;
        if (registered == null || registered.get() == null)
        {
            source.sendFailure(Component.literal("fertiliser item is not registered"));
            return 0;
        }
        net.minecraft.world.item.ItemStack stack =
                new net.minecraft.world.item.ItemStack(registered.get());
        com.chemical.item.FertilizerItem.withSubstance(stack, id);
        player.getInventory().add(stack);
        source.sendSuccess(() -> Component.literal("gave fertiliser tagged " + id), false);
        return 1;
    }

    private static int dumpReaction(CommandSourceStack source, String id) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        var r = com.chemical.reaction.ReactionRegistry.get(id);
        if (r.isEmpty())
        {
            source.sendFailure(Component.literal("unknown reaction: " + id));
            return 0;
        }
        var reaction = r.get();
        source.sendSuccess(() -> Component.literal(
                "reaction " + id + " op=" + reaction.op()
                        + " | inputs=" + reaction.inputs()
                        + " | catalysts=" + reaction.catalysts()
                        + " | outputs=" + reaction.outputs()
                        + " | flags=" + reaction.vesselFlags()), false);
        source.sendSuccess(() -> Component.literal(
                "  temp " + reaction.minTemperature() + ".." + reaction.maxTemperature()
                        + " C, heat=" + reaction.requiresHeat() + " stir=" + reaction.requiresStir()
                        + " sealed=" + reaction.requiresSealed()
                        + " duration=" + reaction.durationTicks()
                        + " enthalpy=" + reaction.enthalpyKj()
                        + " kinetics=" + (reaction.kinetics() == null ? "none" : reaction.kinetics())), false);
        if (reaction.hasChannels())
        {
            // P3.6 channel data is part of the reaction; list it so a data-pack
            // author can verify an injected multi-channel reaction after reload
            source.sendSuccess(() -> Component.literal(
                    "  channels: " + reaction.channels().size()), false);
            for (com.chemical.reaction.Reaction.Channel channel : reaction.channels())
                source.sendSuccess(() -> Component.literal(
                        "  channel " + channel.id() + " (" + channel.nameEn() + ")"
                                + " inputs=" + channel.inputs()
                                + " outputs=" + channel.outputs()
                                + " reversible=" + channel.reversible()
                                + " " + channel.conditions()), false);
        }
        return 1;
    }

    /**
     * {@code /chemical feasibility <reaction_id> [--electrolysis]}: P6b.5
     * three-state Gibbs screen. The mole stoichiometry is derived from the
     * declared input/output masses (negative reactants, positive products) and
     * the electrolysis flag comes from the reaction's ELECTROLYSES vessel flag
     * and/or the command argument (either one enables it). Only the bundled
     * 298.15 K formation values are used; an UNKNOWN result is reported as
     * unknown and is never coerced into INFEASIBLE.
     */
    private static int feasibility(CommandSourceStack source, String reactionId, boolean electrolysisRequested)
    {
        var found = ReactionRegistry.get(reactionId);
        if (found.isEmpty())
        {
            source.sendFailure(Component.literal("unknown reaction: " + reactionId));
            return 0;
        }
        List<String> lines;
        try
        {
            lines = feasibilityLines(found.get(), feasibilityTable(), electrolysisRequested);
        }
        catch (RuntimeException e)
        {
            source.sendFailure(Component.literal("feasibility failed: " + e.getMessage()));
            return 0;
        }
        for (String line : lines) source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /** Pure text builder of the {@code /chemical feasibility} output; tested headlessly. */
    static List<String> feasibilityLines(Reaction reaction, GibbsFeasibility table, boolean electrolysisRequested)
    {
        boolean electrolysis = electrolysisRequested || reaction.requiresFlag(ELECTROLYSIS_FLAG);
        Map<String, Double> stoichiometry = reactionStoichiometry(reaction);
        GibbsFeasibility.Assessment assessment = stoichiometry == null
                ? new GibbsFeasibility.Assessment(GibbsFeasibility.Feasibility.UNKNOWN, null, electrolysis)
                : table.assess(stoichiometry, electrolysis);

        List<String> lines = new ArrayList<>();
        lines.add("reaction " + reaction.id() + " feasibility: " + assessment.feasibility());
        if (assessment.feasibility() == GibbsFeasibility.Feasibility.UNKNOWN)
        {
            List<String> missing = missingFormationIds(table, stoichiometry);
            String detail;
            if (reaction.hasChannels())
                detail = "reaction declares " + reaction.channels().size()
                        + " channel(s), channel stoichiometry is not lumped";
            else if (stoichiometry == null)
                detail = "reaction declares no usable inputs/outputs";
            else
                detail = "no verified formation energy";
            lines.add("  dG = n/a, K = n/a (" + detail + ")");
            if (!missing.isEmpty()) lines.add("  unknown substances: " + String.join(", ", missing));
            lines.add("  unknown: 未知，不判不可行");
        }
        else
        {
            double deltaG = assessment.deltaGKJPerMol();
            lines.add(String.format(Locale.ROOT, "  dG = %.3f kJ/mol (sum nu*dGf, %.2f K)",
                    deltaG, FEASIBILITY_REFERENCE_TEMPERATURE_K));
            lines.add(String.format(Locale.ROOT, "  K = %.4e at %.2f K",
                    GibbsFeasibility.equilibriumK(deltaG, FEASIBILITY_REFERENCE_TEMPERATURE_K),
                    FEASIBILITY_REFERENCE_TEMPERATURE_K));
        }
        lines.add("  electrolysis: " + electrolysis + " ("
                + electrolysisSource(reaction, electrolysisRequested) + ")");
        if (assessment.feasibility() == GibbsFeasibility.Feasibility.EQUILIBRIUM)
            lines.add("  note: |dG| is inside the 1.0 kJ/mol equilibrium band (modelling choice)");
        else if (assessment.feasibility() == GibbsFeasibility.Feasibility.INFEASIBLE)
            lines.add("  note: positive dG cannot run without external work "
                    + "(an electrolysis flag would allow it)");
        else if (assessment.feasibility() == GibbsFeasibility.Feasibility.FEASIBLE && electrolysis
                && assessment.deltaGKJPerMol() != null && assessment.deltaGKJPerMol() > 0.0)
            lines.add("  note: positive dG is driven by external electric work (electrolysis)");
        return lines;
    }

    /** Mole stoichiometry of the declared reaction: negative inputs, positive outputs. */
    private static Map<String, Double> reactionStoichiometry(Reaction reaction)
    {
        Map<String, Double> stoichiometry = new LinkedHashMap<>();
        addStoichiometry(stoichiometry, reaction.inputs(), -1.0);
        addStoichiometry(stoichiometry, reaction.outputs(), 1.0);
        stoichiometry.entrySet().removeIf(entry -> Math.abs(entry.getValue()) < 1.0e-12);
        return stoichiometry.isEmpty() ? null : stoichiometry;
    }

    private static void addStoichiometry(Map<String, Double> target, List<Reaction.Amount> amounts, double sign)
    {
        for (Reaction.Amount amount : amounts)
        {
            if (!Double.isFinite(amount.grams()) || amount.grams() <= 0.0) continue;
            double molarMass = SubstanceManager.getOrFallback(amount.id()).molarMass();
            if (!Double.isFinite(molarMass) || molarMass <= 0.0) continue;
            target.merge(amount.id(), sign * amount.grams() / molarMass, Double::sum);
        }
    }

    private static List<String> missingFormationIds(GibbsFeasibility table, Map<String, Double> stoichiometry)
    {
        List<String> missing = new ArrayList<>();
        if (stoichiometry == null) return missing;
        for (String substance : stoichiometry.keySet())
            if (table.find(substance).filter(GibbsFeasibility.FormationData::known).isEmpty())
                missing.add(substance);
        return missing;
    }

    private static String electrolysisSource(Reaction reaction, boolean requested)
    {
        boolean declared = reaction.requiresFlag(ELECTROLYSIS_FLAG);
        if (requested && declared) return "command --electrolysis + reaction ELECTROLYSES flag";
        if (requested) return "command --electrolysis";
        if (declared) return "reaction ELECTROLYSES flag";
        return "not declared";
    }

    private static synchronized GibbsFeasibility feasibilityTable()
    {
        if (sharedFeasibility == null) sharedFeasibility = GibbsFeasibility.loadBundled();
        return sharedFeasibility;
    }



    private static int vesselExport(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        VesselBlockEntity vessel = lookedAtVessel(source);
        if (vessel == null)
        {
            source.sendFailure(Component.literal("look at a vessel"));
            return 0;
        }
        String json = vessel.getContainer().getContents().entrySet().stream()
                .map(e -> String.format("{\"id\":\"%s\",\"mass\":%.3f,\"purity\":%.3f}",
                        e.getKey(), e.getValue(), vessel.getContainer().getPurity(e.getKey())))
                .reduce((a, b) -> a + "," + b).orElse("");
        String line = "{\"apparatus\":\"" + vessel.getApparatusId() + "\",\"temperature\":"
                + String.format("%.1f", vessel.getContainer().getTemperature())
                + ",\"sealed\":" + vessel.getContainer().isSealed()
                + ",\"contents\":[" + json + "]}";
        source.sendSuccess(() -> Component.literal(line), false);
        ChemicalMod.LOGGER.info("Vessel export at {}: {}", vessel.getBlockPos().toShortString(), line);
        return 1;
    }

    private static int vesselClear(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        VesselBlockEntity vessel = lookedAtVessel(source);
        if (vessel == null)
        {
            source.sendFailure(Component.literal("look at a vessel"));
            return 0;
        }
        int removed = vessel.clearMissingContent();
        if (removed == 0)
            source.sendSuccess(() -> Component.literal("no missing content in the vessel"), false);
        else
            source.sendSuccess(() -> Component.literal("cleared " + removed + " missing substance(s)"), false);
        return 1;
    }

    // ------------------------------------------------------- vessel channels --

    /**
     * One channel row of the vessel report. Values are copied from
     * {@link VesselBlockEntity}'s P3.6-5 snapshot so the formatting can be unit
     * tested without a running level and the command does not touch the block
     * entity while sending messages.
     */
    static record VesselChannelView(String reactionId, String channelId, String nameEn, String nameZh,
                                    double rateMolPerTick, double cumulativeMol, double productGrams,
                                    double catalystActivity, String conditions)
    {
    }

    /**
     * {@code /chemical vessel channels [pos]}.
     *
     * <p>A player reports the looked-at vessel, or the nearest one within
     * {@value #VESSEL_CHANNEL_NEAREST_RANGE} blocks. A console/RCON source with
     * no coordinates reports every loaded vessel with channel metrics (scanned
     * on demand: spawn area, online players' loaded chunks and forced chunks;
     * nothing runs per tick). Coordinates address one vessel from any source.
     * An explicit position or player fallback with no channels prints a clear
     * "no active reaction channels" message.</p>
     */
    private static int vesselChannels(CommandSourceStack source, BlockPos target)
    {
        ServerLevel level = source.getLevel();
        if (level == null)
        {
            source.sendFailure(Component.literal(
                    "no server level in this command source: run vessel channels from a player, "
                            + "the server console/RCON or with coordinates"));
            return 0;
        }
        if (target != null)
        {
            if (!level.isLoaded(target))
            {
                source.sendFailure(Component.literal("chunk at " + target.toShortString()
                        + " is not loaded in " + level.dimension().location()));
                return 0;
            }
            if (!(level.getBlockEntity(target) instanceof VesselBlockEntity vessel))
            {
                source.sendFailure(Component.literal("no vessel at " + target.toShortString()
                        + " in " + level.dimension().location()));
                return 0;
            }
            return reportOneVessel(source, level, vessel,
                    "vessel at " + target.toShortString());
        }
        ServerPlayer player = source.getPlayer();
        if (player != null)
        {
            VesselBlockEntity looked = lookedAtVesselOrNull(player);
            if (looked != null)
                return reportOneVessel(source, level, looked,
                        "looked-at vessel at " + looked.getBlockPos().toShortString());
            VesselBlockEntity nearest = nearestVessel(level, player);
            if (nearest == null)
            {
                source.sendFailure(Component.literal("look at a vessel or stand within "
                        + (int) VESSEL_CHANNEL_NEAREST_RANGE + " blocks of one"));
                return 0;
            }
            return reportOneVessel(source, level, nearest,
                    "nearest vessel at " + nearest.getBlockPos().toShortString());
        }
        List<ServerLevel> levels = new ArrayList<>();
        if (source.getServer() != null)
            for (ServerLevel candidate : source.getServer().getAllLevels()) levels.add(candidate);
        if (levels.isEmpty()) levels.add(level);
        return reportLoadedVessels(source, levels);
    }

    /** Reports one vessel's channel snapshot (or its empty state) and returns the channel count. */
    private static int reportOneVessel(CommandSourceStack source, ServerLevel level,
                                       VesselBlockEntity vessel, String label)
    {
        List<VesselChannelView> channels = channelViews(vessel);
        List<String> lines = vesselChannelLines(label + " in " + level.dimension().location(), channels);
        if (channels.isEmpty())
        {
            source.sendFailure(Component.literal(lines.get(0)));
            for (int i = 1; i < lines.size(); i++)
            {
                String extra = lines.get(i);
                source.sendSuccess(() -> Component.literal(extra), false);
            }
            return 0;
        }
        for (String line : lines) source.sendSuccess(() -> Component.literal(line), false);
        return channels.size();
    }

    /** Console/RCON path: every loaded vessel with channel metrics, across all server levels. */
    private static int reportLoadedVessels(CommandSourceStack source, List<ServerLevel> levels)
    {
        int checked = 0;
        int withChannels = 0;
        int printed = 0;
        for (ServerLevel level : levels)
        {
            for (VesselBlockEntity vessel : loadedVessels(level))
            {
                checked++;
                List<VesselChannelView> channels = channelViews(vessel);
                if (channels.isEmpty()) continue;
                withChannels++;
                if (printed >= VESSEL_CHANNEL_MAX_VESSELS) continue;
                for (String line : vesselChannelLines(vesselLabel(level, vessel), channels))
                    source.sendSuccess(() -> Component.literal(line), false);
                printed++;
            }
        }
        if (checked == 0)
        {
            source.sendFailure(Component.literal("no loaded vessel found in " + levels.size()
                    + " level(s) (searched spawn chunks, players' chunks and forced chunks)"));
            return 0;
        }
        if (withChannels == 0)
        {
            source.sendFailure(Component.literal("no active reaction channels in " + checked
                    + " loaded vessel(s) on " + levels.size()
                    + " level(s) (per-channel metrics exist only while a multi-channel reaction "
                    + "is compiled and running)"));
            return 0;
        }
        if (withChannels > printed)
        {
            int notShown = withChannels - printed;
            source.sendSuccess(() -> Component.literal("... " + notShown
                    + " vessel(s) with channels not shown"), false);
        }
        return withChannels;
    }

    private static String vesselLabel(ServerLevel level, VesselBlockEntity vessel)
    {
        BlockPos pos = vessel.getBlockPos();
        return "vessel at " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ()
                + " in " + level.dimension().location();
    }

    /** The vessel under the crosshair, or {@code null}; never throws when there is no player. */
    private static VesselBlockEntity lookedAtVesselOrNull(ServerPlayer player)
    {
        HitResult hit = player.pick(8.0, 0.0f, false);
        if (hit instanceof BlockHitResult bhr
                && player.level().getBlockEntity(bhr.getBlockPos()) instanceof VesselBlockEntity vessel)
            return vessel;
        return null;
    }

    /** Nearest vessel in the player's loaded neighbourhood (command-triggered scan only). */
    private static VesselBlockEntity nearestVessel(ServerLevel level, ServerPlayer player)
    {
        ChunkPos center = player.chunkPosition();
        VesselBlockEntity best = null;
        double bestDistance = VESSEL_CHANNEL_NEAREST_RANGE * VESSEL_CHANNEL_NEAREST_RANGE;
        for (int cx = center.x - VESSEL_CHANNEL_NEAREST_CHUNKS;
             cx <= center.x + VESSEL_CHANNEL_NEAREST_CHUNKS; cx++)
        {
            for (int cz = center.z - VESSEL_CHANNEL_NEAREST_CHUNKS;
                 cz <= center.z + VESSEL_CHANNEL_NEAREST_CHUNKS; cz++)
            {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk == null) continue;
                for (BlockEntity blockEntity : chunk.getBlockEntities().values())
                {
                    if (!(blockEntity instanceof VesselBlockEntity vessel)) continue;
                    BlockPos pos = vessel.getBlockPos();
                    double distance = player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5,
                            pos.getZ() + 0.5);
                    if (distance <= bestDistance)
                    {
                        bestDistance = distance;
                        best = vessel;
                    }
                }
            }
        }
        return best;
    }

    /**
     * Loaded vessels of a level for the player-less command. Loaded chunk
     * positions are not exposed by the vanilla chunk map, so the scan covers the
     * areas that keep chunks loaded: each online player's view distance, the
     * shared spawn area and the forced-chunk set. Uses {@code getChunkNow} (no
     * chunk loading, no ticking) and runs only when the command is executed.
     */
    private static List<VesselBlockEntity> loadedVessels(ServerLevel level)
    {
        Map<BlockPos, VesselBlockEntity> found = new LinkedHashMap<>();
        int playerRadius = Math.min(VESSEL_CHANNEL_PLAYER_CHUNKS,
                Math.max(2, level.getServer().getPlayerList().getViewDistance()));
        for (ServerPlayer player : level.players())
        {
            ChunkPos chunk = player.chunkPosition();
            collectChunkArea(level, chunk.x, chunk.z, playerRadius, found);
        }
        BlockPos spawn = level.getSharedSpawnPos();
        collectChunkArea(level, spawn.getX() >> 4, spawn.getZ() >> 4,
                VESSEL_CHANNEL_SPAWN_CHUNKS, found);
        var forced = level.getForcedChunks().longIterator();
        while (forced.hasNext())
        {
            long packed = forced.nextLong();
            LevelChunk chunk = level.getChunkSource()
                    .getChunkNow(ChunkPos.getX(packed), ChunkPos.getZ(packed));
            if (chunk != null) collectVessels(chunk, found);
        }
        return new ArrayList<>(found.values());
    }

    private static void collectChunkArea(ServerLevel level, int centerX, int centerZ, int radius,
                                         Map<BlockPos, VesselBlockEntity> found)
    {
        for (int cx = centerX - radius; cx <= centerX + radius; cx++)
            for (int cz = centerZ - radius; cz <= centerZ + radius; cz++)
            {
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk != null) collectVessels(chunk, found);
            }
    }

    private static void collectVessels(LevelChunk chunk, Map<BlockPos, VesselBlockEntity> found)
    {
        for (BlockEntity blockEntity : chunk.getBlockEntities().values())
            if (blockEntity instanceof VesselBlockEntity vessel)
                found.putIfAbsent(vessel.getBlockPos(), vessel);
    }

    /** Copies a vessel's parallel channel-snapshot lists into plain views. */
    private static List<VesselChannelView> channelViews(VesselBlockEntity vessel)
    {
        if (!vessel.hasSimChannelMetrics()) return List.of();
        List<String> reactionIds = vessel.getSimChannelReactionIds();
        List<String> channelIds = vessel.getSimChannelIds();
        List<String> namesEn = vessel.getSimChannelNamesEn();
        List<String> namesZh = vessel.getSimChannelNamesZh();
        List<String> conditions = vessel.getSimChannelConditions();
        List<Double> rates = vessel.getSimChannelRates();
        List<Double> cumulative = vessel.getSimChannelCumulativeMol();
        List<Double> products = vessel.getSimChannelProductGrams();
        List<Double> activities = vessel.getSimChannelCatalystActivity();
        int count = Math.min(
                Math.min(Math.min(reactionIds.size(), channelIds.size()),
                        Math.min(namesEn.size(), namesZh.size())),
                Math.min(Math.min(conditions.size(), rates.size()),
                        Math.min(Math.min(cumulative.size(), products.size()), activities.size())));
        List<VesselChannelView> views = new ArrayList<>(count);
        for (int i = 0; i < count; i++)
        {
            views.add(new VesselChannelView(reactionIds.get(i), channelIds.get(i),
                    namesEn.get(i), namesZh.get(i), rates.get(i), cumulative.get(i),
                    products.get(i), activities.get(i), conditions.get(i)));
        }
        return List.copyOf(views);
    }

    /**
     * One vessel's report lines. Kept pure (plain views) so the command output
     * can be tested headlessly: a channel line names the channel and reports its
     * rate, cumulative product, catalyst activity and declared conditions.
     */
    static List<String> vesselChannelLines(String label, List<VesselChannelView> channels)
    {
        List<String> lines = new ArrayList<>();
        if (channels == null || channels.isEmpty())
        {
            lines.add(label + ": no active reaction channels");
            lines.add("  (per-channel metrics are reported only while a multi-channel reaction "
                    + "is compiled and running)");
            return lines;
        }
        lines.add(label + ": " + channels.size() + " active reaction channel(s)");
        for (VesselChannelView view : channels) lines.add(vesselChannelLine(view));
        return lines;
    }

    /** One channel row: {@code reaction#channel "name": rate ..., cumulative ...}. */
    static String vesselChannelLine(VesselChannelView view)
    {
        String conditions = view.conditions() == null || view.conditions().isBlank()
                ? "none" : view.conditions();
        return String.format(Locale.ROOT,
                "  %s#%s \"%s\": rate %s mol/tick, cumulative %s g (%s mol), "
                        + "catalyst activity %s, conditions %s",
                view.reactionId(), view.channelId(), view.nameEn(),
                formatRate(view.rateMolPerTick()), formatGrams(view.productGrams()),
                formatMol(view.cumulativeMol()), formatPercent(view.catalystActivity()),
                conditions);
    }

    /** Rate formatting: small rates keep scientific notation, common rates four decimals. */
    static String formatRate(double value)
    {
        if (!Double.isFinite(value)) return "n/a";
        if (value == 0.0) return "0";
        if (Math.abs(value) < 1.0e-3) return String.format(Locale.ROOT, "%.3e", value);
        return String.format(Locale.ROOT, "%.4f", value);
    }

    static String formatGrams(double value)
    {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.3f", value) : "n/a";
    }

    static String formatMol(double value)
    {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.4f", value) : "n/a";
    }

    static String formatPercent(double value)
    {
        return Double.isFinite(value) ? String.format(Locale.ROOT, "%.1f%%", value * 100.0) : "n/a";
    }

    // ------------------------------------------------------ V6 network stats ----

    /**
     * V6 snapshot of one dimension's network scheduler counters. Built only
     * from the existing {@link NetworkScheduler} getters; the command never
     * forces a topology scan.
     */
    static record NetworkStatsView(int networks, int devices, int activeDevices,
                                   long lastTickNs, long totalScans, long totalTicks)
    {
        /** Latest tick's cost in microseconds (the scheduler only keeps the last tick). */
        double averageMicros()
        {
            return lastTickNs / 1000.0;
        }
    }

    /**
     * Pure chat report of one dimension's network counters: network count,
     * device count, active devices, last tick cost (ns), total scans, total
     * ticks and the latest tick's average cost in microseconds.
     */
    static List<String> networkStatsLines(String dimension, NetworkStatsView view)
    {
        if (view == null) throw new IllegalArgumentException("a stats view is required");
        String label = dimension == null || dimension.isBlank() ? "unknown dimension" : dimension;
        List<String> lines = new ArrayList<>(7);
        lines.add("Chemical network stats - " + label);
        lines.add("  networks: " + view.networks());
        lines.add("  devices: " + view.devices() + " (" + view.activeDevices() + " active)");
        lines.add("  last tick cost: " + view.lastTickNs() + " ns");
        lines.add("  total scans: " + view.totalScans());
        lines.add("  total ticks: " + view.totalTicks());
        lines.add(String.format(Locale.ROOT, "  avg: %.3f us", view.averageMicros()));
        return List.copyOf(lines);
    }

    /**
     * {@code /chemical stats}: current dimension's network scheduler state,
     * printed from the existing getters only. Read-only and gated by the
     * regular /chemical permission rule (no extra requirement).
     */
    private static int stats(CommandSourceStack source)
    {
        ServerLevel level = source.getLevel();
        if (level == null)
        {
            source.sendFailure(Component.literal(
                    "no server level in this command source: run stats from a player, the console/RCON"));
            return 0;
        }
        int devices = 0;
        int activeDevices = 0;
        for (ApparatusNetwork network : NetworkScheduler.networks(level))
        {
            int nodes = network.nodeCount();
            devices += nodes;
            if (network.active()) activeDevices += nodes;
        }
        NetworkStatsView view = new NetworkStatsView(NetworkScheduler.networkCount(level),
                devices, activeDevices, NetworkScheduler.lastTickCostNs(level),
                NetworkScheduler.totalScans(), NetworkScheduler.totalTicks());
        String dimension = level.dimension().location().toString();
        for (String line : networkStatsLines(dimension, view))
            source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    // ---------------------------------------------- tick budget (quality §4) ----

    /**
     * Pure chat report of the unified tick budget table: one row per system with
     * its configured max, rolling average, last sample, degraded flag and
     * effective factor, plus the shared whole-server budget in the header.
     */
    static List<String> budgetLines(List<com.chemical.chemistry.quality.BudgetGovernor.View> views,
                                    double totalMaxMsPerTick)
    {
        List<String> lines = new ArrayList<>((views == null ? 0 : views.size()) + 1);
        lines.add(String.format(Locale.ROOT,
                "Chemical tick budgets (total max %.2f ms/tick)", totalMaxMsPerTick));
        if (views != null)
        {
            for (com.chemical.chemistry.quality.BudgetGovernor.View view : views)
                lines.add(String.format(Locale.ROOT,
                        "  %-9s max %5.2f ms  avg %6.3f ms  last %6.3f ms"
                                + "  degraded %s  factor %.2f  samples %d",
                        view.system(), view.maxMsPerTick(), view.averageMs(), view.lastMs(),
                        view.degraded() ? "YES" : "no", view.factor(), view.samples()));
        }
        return List.copyOf(lines);
    }

    /**
     * {@code /chemical budgets}: read-only per-system budget consumption. It never
     * reloads or resets the governor, so two invocations show real movement.
     */
    private static int budgets(CommandSourceStack source)
    {
        for (String line : budgetLines(com.chemical.chemistry.quality.BudgetGovernor.views(),
                com.chemical.chemistry.quality.BudgetRegistry.totalMaxMsPerTick()))
            source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    // -------------------------------------------------- V6 incident archive ----

    /**
     * {@code /chemical incidents}: read-only list of the readable
     * incident_report item entities within {@link IncidentArchive#RADIUS_BLOCKS}
     * blocks of the player, nearest first (at most
     * {@link IncidentArchive#MAX_REPORTS}). No stack is ever modified.
     */
    private static int incidents(CommandSourceStack source)
    {
        ServerLevel level = source.getLevel();
        if (level == null)
        {
            source.sendFailure(Component.literal(
                    "no server level in this command source: run incidents from a player"));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        if (player == null)
        {
            source.sendFailure(Component.literal(
                    "the incident archive is centred on a player: run /chemical incidents in game"));
            return 0;
        }
        List<ItemEntity> entities = level.getEntitiesOfClass(ItemEntity.class,
                player.getBoundingBox().inflate(IncidentArchive.RADIUS_BLOCKS),
                item -> IncidentReportItem.isReport(item.getItem()));
        entities.sort(java.util.Comparator.comparingDouble(item -> item.distanceToSqr(player)));
        List<IncidentArchive.Found> found = new ArrayList<>(entities.size());
        for (ItemEntity entity : entities)
        {
            IncidentReport report = IncidentReport.read(entity.getItem());
            if (report == null) continue;
            found.add(new IncidentArchive.Found(report, Math.sqrt(entity.distanceToSqr(player))));
        }
        for (String line : IncidentArchive.lines(found))
            source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    // ---------------------------------------------------- V6 challenge mode ----

    /**
     * {@code /chemical challenge [enabled]}: prints the challenge state or
     * toggles the runtime switch. The shipped JSON default stays disabled and
     * the switch is not persisted; edit challenge.json for a server default.
     */
    private static int challenge(CommandSourceStack source, Boolean enabled)
    {
        if (enabled != null) ChallengeMode.setEnabled(enabled);
        boolean active = ChallengeMode.isEnabled();
        List<String> lines = new ArrayList<>(4);
        lines.add("Challenge mode: " + (active ? "ON" : "OFF"));
        lines.add(String.format(Locale.ROOT, "  explosion radius x%.2f",
                ChallengeMode.explosionMultiplier()));
        lines.add(String.format(Locale.ROOT, "  yield factor x%.2f (penalty %.0f%%)",
                ChallengeMode.yieldFactor(), ChallengeMode.configuredYieldPenalty() * 100.0));
        lines.add("  (default lives in data/chemical/safety/challenge.json; "
                + "this command only toggles the running server)");
        for (String line : lines) source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /**
     * V10.4 {@code /chemical challenges}: the three dimension-wide readings
     * achievements, one line each (name + running progress or completed), in
     * the order declared by {@link ChallengeBook.Challenge}. Read-only and
     * executable from console/RCON: the source's level selects the book, with
     * {@link ChallengeBook#DEFAULT_DIMENSION} as the level-less fallback.
     */
    private static int challenges(CommandSourceStack source)
    {
        ServerLevel level = source.getLevel();
        String dimension = level == null
                ? ChallengeBook.DEFAULT_DIMENSION
                : level.dimension().location().toString();
        ChallengeBook book = ChallengeBook.forDimension(dimension);
        for (ChallengeBook.Challenge challenge : ChallengeBook.Challenge.values())
        {
            ChallengeBook.State state = book.state(challenge);
            String percentage = String.format(Locale.ROOT, "%.1f", state.progress() * 100.0);
            Component status = state.completed()
                    ? Component.translatable(challenge.completedKey(),
                            state.heldTicks(), state.requiredTicks())
                    : Component.translatable(challenge.progressKey(),
                            percentage, state.heldTicks(), state.requiredTicks());
            source.sendSuccess(() -> Component.empty()
                    .append(Component.translatable(challenge.nameKey()))
                    .append(" ")
                    .append(status), false);
        }
        return 1;
    }

    private static int giveApparatus(CommandSourceStack source, String id)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        var type = com.chemical.apparatus.ApparatusRegistry.get(id);
        if (type.isEmpty())
        {
            source.sendFailure(Component.literal("unknown apparatus: " + id));
            return 0;
        }
        var stack = com.chemical.ChemicalRegistries.apparatusStack(id, type.get().defaultCapacity());
        if (stack.isEmpty())
        {
            source.sendFailure(Component.literal("apparatus has no item: " + id));
            return 0;
        }
        player.getInventory().add(stack);
        source.sendSuccess(() -> Component.literal("gave " + id), false);
        return 1;
    }

    /**
     * Fills the held chemical container (or hands out a fresh reagent bottle)
     * with a substance and an assay. This is the in-game way to obtain the
     * reagents every experiment starts from: the content is data driven, so
     * there is no crafting recipe for 182 substances.
     */
    private static int giveSubstance(CommandSourceStack source, String id, double grams, double purity)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        if (com.chemical.chemistry.SubstanceManager.get(id).isEmpty())
        {
            source.sendFailure(Component.literal("unknown substance: " + id));
            return 0;
        }
        double amount = grams <= 0 ? 100.0 : grams;
        double assay = Math.max(0.0, Math.min(1.0, purity));
        net.minecraft.world.item.ItemStack held = player.getMainHandItem();
        var container = held.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
        boolean intoHand = container != null && container.getCapacity() > 0;
        net.minecraft.world.item.ItemStack targetStack = held;
        if (!intoHand)
        {
            if (com.chemical.apparatus.ApparatusRegistry.get("reagent_bottle").isEmpty())
            {
                source.sendFailure(Component.literal(
                        "no active container apparatus for " + id + " (provide a container in hand)"));
                return 0;
            }
            targetStack = com.chemical.ChemicalRegistries.apparatusStack("reagent_bottle", 500);
            container = targetStack.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
            if (container == null)
            {
                source.sendFailure(Component.literal("cannot create a container for " + id));
                return 0;
            }
        }
        double leftover = container.insert(id, amount);
        double added = amount - leftover;
        if (added > 1e-9) container.setPurity(id, assay);
        if (!intoHand && !player.getInventory().add(targetStack)) player.drop(targetStack, false);
        player.containerMenu.broadcastChanges();
        String text = String.format("gave %.1f g %s at %.0f %%", added, id, assay * 100.0);
        if (leftover > 1e-6)
            source.sendFailure(Component.literal(text + " (" + String.format("%.1f", leftover)
                    + " g did not fit, " + container.getFreeVolume() + " mL free)"));
        else
            source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int auditContent(CommandSourceStack source)
    {
        var problems = com.chemical.content.ReferenceValidator.validate();
        if (problems.isEmpty())
        {
            source.sendSuccess(() -> Component.literal("content audit: ok"), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal("content audit: " + problems.size() + " problem(s)"), false);
        for (String problem : problems)
            source.sendSuccess(() -> Component.literal("  " + problem), false);
        return 1;
    }

    /**
     * {@code /chemical content reload [dir]}: hot-injects content packs from
     * {@code config/chemical/content} or a given directory. Every pack is
     * validated before the data tables are reloaded, so a rejected pack keeps
     * the currently loaded content (see {@link com.chemical.content.ContentReload}).
     */
    private static int contentReload(CommandSourceStack source, String rawDir)
    {
        java.nio.file.Path directory = com.chemical.content.ContentReload.resolveDirectory(rawDir);
        com.chemical.content.ContentReload.Result result =
                com.chemical.content.ContentReload.reload(directory, ChemicalMod::reloadData);
        if (!result.success())
        {
            source.sendFailure(Component.literal("content reload failed: " + directory));
            for (String error : result.errors())
                source.sendFailure(Component.literal("  " + error));
            if (result.errors().isEmpty())
                source.sendFailure(Component.literal("  no error detail reported"));
            return 0;
        }
        // P2b: guide enable/disable/content changes require a fresh hello and
        // progress snapshot for every online player (ADR-001 D6).
        com.chemical.guide.GuideServer.resyncAll(source.getServer());
        source.sendSuccess(() -> Component.literal(
                "content reload: " + result.summary() + " from " + directory), false);
        for (String warning : result.warnings())
            source.sendSuccess(() -> Component.literal("  note: " + warning), false);
        return 1;
    }

    /**
     * {@code /chemical content routes}: lists the multi-step routes declared by
     * the last applied content pack. The declarations are validated during pack
     * loading (reaction order, reachability), so a printed route is a checked
     * content-pack route, independent of the general route browser.
     */
    private static int contentRoutes(CommandSourceStack source)
    {
        var routes = com.chemical.content.ContentPackRegistry.routes();
        if (routes.isEmpty())
        {
            source.sendFailure(Component.literal("no content-pack routes loaded"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("content routes: " + routes.size()), false);
        for (com.chemical.content.ContentPackRoute route : routes.values())
            source.sendSuccess(() -> Component.literal(
                    "  route " + route.id() + " target=" + route.target()
                            + " raw=" + route.rawMaterials()
                            + " steps=" + route.steps()), false);
        return routes.size();
    }

    private static int debugNetwork(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        HitResult hit = player.pick(8.0, 0.0f, false);
        if (!(hit instanceof BlockHitResult bhr))
        {
            source.sendFailure(Component.literal("look at a pipe / vessel / pump"));
            return 0;
        }
        var network = com.chemical.apparatus.network.NetworkScheduler.networkAt(player.level(), bhr.getBlockPos());
        if (network == null)
        {
            source.sendSuccess(() -> Component.literal(
                    "no apparatus network at " + bhr.getBlockPos().toShortString()), false);
            return 1;
        }
        source.sendSuccess(() -> Component.literal(String.format(
                "network @%s: %d nodes, %d edges, %s, tick %d us, %d ticks",
                network.seed().toShortString(), network.nodeCount(), network.edgeCount(),
                network.active() ? "ACTIVE" : "idle", network.lastTickCostNs() / 1000,
                network.tickCount())), false);
        for (String line : com.chemical.apparatus.network.NetworkVisualState.describe(network, player.level()))
            source.sendSuccess(() -> Component.literal("  " + line), false);
        return 1;
    }

    private static int debugReactor(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        var vessel = lookedAtVessel(source);
        if (vessel == null)
        {
            source.sendFailure(Component.literal("look at a vessel"));
            return 0;
        }
        vesselLines(source, vessel);
        var container = vessel.getContainer();
        source.sendSuccess(() -> Component.literal(
                "progress=" + String.format("%.2f", vessel.getReactionProgress())
                        + " active=" + (vessel.getActiveReaction().isEmpty() ? "none" : vessel.getActiveReaction())
                        + " attachments=" + vessel.getAttachments()), false);
        com.chemical.chemistry.PhCalculator.estimate(container).ifPresent(pH ->
                source.sendSuccess(() -> Component.literal("  pH=" + String.format("%.2f", pH)), false));
        double pressure = com.chemical.chemistry.PressureModel.pressureKpa(container);
        if (pressure > 1e-6)
            source.sendSuccess(() -> Component.literal("  pressure=" + String.format("%.1f", pressure) + " kPa"), false);
        return 1;
    }

    private static int reload(CommandSourceStack source)
    {
        ChemicalMod.reloadData();
        // V1.3a: the drug table is pure data; reload it with the rest so a data
        // pack can change dimensions/doses without restarting the server.
        com.chemical.core.effect.EffectRegistry.reload();
        // Quality §4 C: the unified tick budget table is data too. A successful
        // reload bumps its generation, which resets the governor on next access;
        // a corrupt document keeps the previous good table.
        com.chemical.chemistry.quality.BudgetRegistry.reload();
        // V6: challenge switches are data too, so /chemical reload re-reads them
        ChallengeMode.reload();
        // P2b: content reload can change the enabled guide set/versions.
        com.chemical.guide.GuideServer.resyncAll(source.getServer());
        source.sendSuccess(() -> Component.literal(
                "reloaded data tables: " + com.chemical.chemistry.SubstanceManager.all().size()
                        + " substances, " + com.chemical.reaction.ReactionRegistry.all().size()
                        + " reactions, " + com.chemical.core.effect.EffectRegistry.dimensionIds().size()
                        + " drug dimensions, "
                        + com.chemical.chemistry.quality.BudgetRegistry.systems().size()
                        + " tick budgets"), false);
        return 1;
    }

    /**
     * {@code /chemical drug <player> <drug> <grams>}: administrator debug entry
     * point that feeds one dose through {@code DrugState} (0.1 g resolution,
     * thresholds from {@code data/chemical/effects/drugs.json}). This is the
     * only command-side drug action; the player-facing path is the medication
     * item's right-click.
     */
    private static int drug(CommandSourceStack source, ServerPlayer target, String drugId, double grams)
    {
        com.chemical.item.DrugState.DoseReport report =
                com.chemical.item.DrugState.dose(target, drugId, grams).orElse(null);
        if (report == null)
        {
            source.sendFailure(Component.literal("unknown drug or dose below 0.1 g: '" + drugId
                    + "' (known: " + com.chemical.core.effect.EffectRegistry.drugIds() + ")"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("drug " + report.drugId() + " "
                + com.chemical.core.effect.DrugMetabolism.formatGrams(report.grams()) + " g -> "
                + report.levels() + " (antibiotic courses: " + report.antibioticCourses() + ")"), true);
        return 1;
    }

    /**
     * {@code /chemical routes <target> [maxSteps]}: prints the production routes
     * the reaction network computes for the target, with each step's reactants,
     * products, condition window and catalysts. Works from the console/RCON: it
     * never asks for a player, so a dedicated server can use it.
     */
    private static int routes(CommandSourceStack source, String target, int maxSteps)
    {
        RouteBrowser browser = RouteBrowser.fromRegistry();
        RouteResult result = browser.routes(RouteQuery.of(target)
                .withMaxSteps(maxSteps)
                .withMaxRoutes(ROUTE_COMMAND_MAX_ROUTES));
        List<String> lines = RouteReport.lines(result, ROUTE_COMMAND_PRINTED_ROUTES);
        if (!result.hasRoutes())
        {
            source.sendFailure(Component.literal(lines.get(0)));
            for (int i = 1; i < lines.size(); i++)
            {
                String extra = lines.get(i);
                source.sendSuccess(() -> Component.literal(extra), false);
            }
            return 0;
        }
        for (String line : lines) source.sendSuccess(() -> Component.literal(line), false);
        return result.routes().size();
    }

    /**
     * V16 {@code /chemical route search <target> [available]}: ranks every
     * candidate route by step count, condition satisfaction, scientific
     * credibility and equipment availability. {@code available} is an optional
     * comma-separated equipment id list the player can provide (for example
     * {@code flask,heating_mantle}); without it no equipment is assumed and
     * every required item is reported missing. Works from the console/RCON and
     * never asks for a player.
     */
    private static int routeSearch(CommandSourceStack source, String target, String available)
    {
        RouteSearch.Result result = RouteSearch.fromRegistry().search(RouteSearch.Query.of(target)
                .withAvailableEquipment(parseEquipmentList(available)));
        List<String> lines = RouteSearchReport.lines(result, ROUTE_COMMAND_PRINTED_ROUTES);
        if (!result.hasProposals())
        {
            source.sendFailure(Component.literal(lines.get(0)));
            for (int i = 1; i < lines.size(); i++)
            {
                String extra = lines.get(i);
                source.sendSuccess(() -> Component.literal(extra), false);
            }
            return 0;
        }
        for (String line : lines) source.sendSuccess(() -> Component.literal(line), false);
        return result.proposals().size();
    }

    /**
     * V16 {@code /chemical route equipment <target> [available]}: compares the
     * equipment requirements and missing items of the candidate routes for one
     * target. Same optional comma-separated availability list as
     * {@code route search}.
     */
    private static int routeEquipment(CommandSourceStack source, String target, String available)
    {
        RouteSearch.Result result = RouteSearch.fromRegistry().search(RouteSearch.Query.of(target)
                .withAvailableEquipment(parseEquipmentList(available)));
        List<String> lines = RouteSearchReport.equipmentLines(result, ROUTE_COMMAND_PRINTED_ROUTES);
        if (!result.hasProposals())
        {
            source.sendFailure(Component.literal(lines.get(0)));
            for (int i = 1; i < lines.size(); i++)
            {
                String extra = lines.get(i);
                source.sendSuccess(() -> Component.literal(extra), false);
            }
            return 0;
        }
        for (String line : lines) source.sendSuccess(() -> Component.literal(line), false);
        return result.proposals().size();
    }

    /** Comma-separated equipment ids, trimmed/lower-cased; blank or null is the empty set. */
    private static Set<String> parseEquipmentList(String available)
    {
        if (available == null || available.isBlank()) return Set.of();
        Set<String> ids = new LinkedHashSet<>();
        for (String part : available.split(","))
        {
            String id = part.trim().toLowerCase(Locale.ROOT);
            if (!id.isEmpty()) ids.add(id);
        }
        return Set.copyOf(ids);
    }

    /**
     * {@code /chemical chains [target]}: lists the V15 authored reaction chains
     * (at least three steps each) from {@link RouteChainRegistry}. With a target
     * only chains ending at that substance are listed; a substance that is only
     * an intermediate is reported as such and never promoted to a chain target.
     * Works from the console/RCON. Returns the number of step lines printed.
     */
    private static int chains(CommandSourceStack source, String target)
    {
        List<RouteChainRegistry.Chain> chains;
        try
        {
            chains = target == null || target.isBlank()
                    ? RouteChainRegistry.all() : RouteChainRegistry.forTarget(target);
        }
        catch (RuntimeException e)
        {
            source.sendFailure(Component.literal("route chains unavailable: " + e.getMessage()));
            return 0;
        }
        String label = target == null || target.isBlank() ? "" : " for " + target;
        source.sendSuccess(() -> Component.literal("route chains" + label + ": " + chains.size()
                + " (each >= " + RouteChainRegistry.MIN_STEPS + " steps)"), false);
        if (chains.isEmpty())
        {
            if (target != null && !target.isBlank())
            {
                List<RouteChainRegistry.Chain> mentions = RouteChainRegistry.containing(target);
                if (mentions.isEmpty())
                {
                    source.sendSuccess(() -> Component.literal("  none: no authored chain targets or mentions "
                            + target), false);
                }
                else
                {
                    String ids = mentions.stream().map(RouteChainRegistry.Chain::id)
                            .collect(java.util.stream.Collectors.joining(", "));
                    source.sendSuccess(() -> Component.literal("  note: " + mentions.size()
                            + " chain(s) mention " + target
                            + " as an intermediate but do not end at it: " + ids), false);
                }
            }
            return 0;
        }
        int steps = 0;
        for (RouteChainRegistry.Chain chain : chains)
        {
            source.sendSuccess(() -> Component.literal("  chain " + chain.id() + " target=" + chain.target()
                    + " steps=" + chain.steps().size()
                    + " path=" + String.join(" -> ", chain.path())), false);
            int index = 1;
            for (RouteChainRegistry.Step step : chain.steps())
            {
                int number = index++;
                source.sendSuccess(() -> Component.literal("    " + number + ". " + step.id()
                        + " template=" + step.template() + " substrate=" + step.substrate()
                        + " inputs=" + step.inputs() + " outputs=" + step.outputs()
                        + " product=" + step.product()), false);
                steps++;
            }
        }
        return steps;
    }

    /**
     * {@code /chemical propose <target>}: lists the authored TEMPLATE candidate
     * rules for a target category (or registered substance id), the V3.1
     * reaction-family templates that produce it, and, separately, the
     * hand-authored reactions that produce it.
     *
     * <p>P6b.6/P6b.8 contract: a category rule candidate is printed as
     * {@code source=TEMPLATE, verified=false, feasibility=UNKNOWN}. V3.1
     * template candidates are printed as
     * {@code confidence=ESTIMATED, verified=false, feasibility=ESTIMATED} with
     * their authored {@code ESTIMATED ΔG}: an ESTIMATED confidence is not
     * UNKNOWN, but it is still a game estimate and never a literature value.
     * V15 adds the dual axis on that same line: {@code evidence=} is the
     * four-class scientific credibility (LITERATURE / DATA_SUPPORTED /
     * ESTIMATED / UNKNOWN) and {@code execution=} is the condition-gate state
     * (EXECUTABLE / CONDITIONAL / UNKNOWN) with an explicit {@code executable=}
     * boolean. UNKNOWN is never printed as executable. V15.1 reads the live
     * environment from the looked-at vessel/chemical container (or an optional
     * block position): temperature, pressure and catalyst presence come from the
     * live container; UV has no runtime source and is marked unreadable, so a
     * UV-requiring template stays UNKNOWN. When no environment can be read at
     * all every authored gate stays UNKNOWN instead of being guessed. The report
     * prints the environment source and the unknown-axis reasons; this
     * chat/console output is the V15 command surface (a dedicated proposal GUI
     * does not exist yet).
     * The command never claims a candidate is feasible or that a reaction
     * exists: templates are data-declared shapes, not a screened route. When
     * the target names a registered substance with functional-group data, its
     * P6b.7 group estimate is printed with the ESTIMATED label; without data it
     * stays UNKNOWN and no number is fabricated.</p>
     */
    private static int propose(CommandSourceStack source, String target, BlockPos pos)
    {
        ProposalEnvironment.Reading reading = readProposalEnvironment(source, pos);
        ProposalEngine engine;
        List<ProposalRule> candidates;
        try
        {
            engine = ProposalEngine.load();
            candidates = engine.candidates(target, proposeTargetTags(target));
        }
        catch (RuntimeException e)
        {
            source.sendFailure(Component.literal("proposal rules unavailable: " + e.getMessage()));
            return 0;
        }

        // V3.1: the reaction-family templates are a separate provenance. They
        // are loaded from the classpath and gated by the conservation validator
        // against the live substance table; a failed gate withholds them
        // instead of presenting unvalidated candidates.
        List<ProposalEngine.TemplateCandidate> templates = List.of();
        String templateProblem = null;
        try
        {
            ReactionTemplateRegistry.loadBuiltin(ChemicalCommands::templateSpeciesFacts);
            templates = engine.templateCandidates(target, reading.environment());
        }
        catch (RuntimeException e)
        {
            templateProblem = e.getMessage();
            ChemicalMod.LOGGER.warn("reaction-family templates withheld from /chemical propose: {}", e.getMessage());
        }

        List<Reaction> authored = ReactionRegistry.reactionsProducing(target);
        String estimateLine = null;
        Optional<Substance> substance = SubstanceManager.get(target);
        if (substance.isPresent())
            estimateLine = ProposalReport.estimateLine(target, GroupContribution.estimate(substance.get()));

        List<String> lines = ProposalReport.lines(target, candidates, templates, authored, estimateLine,
                templateProblem, reading.describe());
        if (candidates.isEmpty() && templates.isEmpty() && authored.isEmpty())
        {
            source.sendFailure(Component.literal(lines.get(0)));
            for (int i = 1; i < lines.size(); i++)
            {
                String extra = lines.get(i);
                source.sendSuccess(() -> Component.literal(extra), false);
            }
            return 0;
        }
        for (String line : lines) source.sendSuccess(() -> Component.literal(line), false);
        return Math.max(1, candidates.size() + templates.size() + authored.size());
    }

    /**
     * V15.1: resolves the live environment for {@code /chemical propose}. A
     * player's crosshair picks a vessel or chemical container; an explicit
     * position lets a console/RCON read the same environment. A missing player,
     * a missing block entity or a non-container block is reported as "no
     * environment data", so the condition gate stays UNKNOWN instead of being
     * guessed.
     */
    private static ProposalEnvironment.Reading readProposalEnvironment(CommandSourceStack source, BlockPos pos)
    {
        if (pos != null)
        {
            ServerLevel level = source.getLevel();
            if (level == null)
                return ProposalEnvironment.none("no server level for position " + pos.toShortString());
            return readContainerEnvironment(level.getBlockEntity(pos), pos);
        }
        ServerPlayer player = source.getPlayer();
        if (player == null)
            return ProposalEnvironment.none("console/RCON has no player; pass a position to read an environment");
        HitResult hit = player.pick(8.0, 0.0f, false);
        if (!(hit instanceof BlockHitResult bhr))
            return ProposalEnvironment.none("player is not looking at a vessel or chemical container");
        return readContainerEnvironment(player.level().getBlockEntity(bhr.getBlockPos()), bhr.getBlockPos());
    }

    /**
     * Maps one looked-at/position block entity to a live environment reading.
     * Temperature, pressure and catalyst presence are read from its container;
     * pressure comes from {@code PressureModel} except for a gas tank, whose own
     * clamped pressure model is used. UV is never readable in this runtime.
     */
    private static ProposalEnvironment.Reading readContainerEnvironment(BlockEntity blockEntity, BlockPos pos)
    {
        String where = pos.toShortString();
        if (blockEntity instanceof VesselBlockEntity vessel)
            return ProposalEnvironment.fromContainer(vessel.getContainer(), vessel.getDosingBuffer(),
                    "looked-at vessel at " + where);
        if (blockEntity instanceof ContinuousProcessBlockEntity process)
            return ProposalEnvironment.fromContainer(process.getContainer(), null,
                    "looked-at continuous process device at " + where);
        if (blockEntity instanceof GasTankBlockEntity tank)
            return ProposalEnvironment.fromContainer(tank.getContainer(), null,
                    "looked-at gas tank at " + where,
                    GasTankBlockEntity.pressureKpa(tank.getContainer(), tank.getMaxPressureKpa()));
        return ProposalEnvironment.none("block at " + where + " is not a vessel or chemical container");
    }

    /**
     * Species facts for the V3.1 template conservation gate, resolved from the
     * live {@link SubstanceManager}. Unknown ids stay empty: the gate reports
     * them as UNKNOWN_SPECIES rather than inventing a formula.
     */
    private static Optional<ReactionTemplateRegistry.SpeciesFacts> templateSpeciesFacts(String substanceId)
    {
        return SubstanceManager.get(substanceId).map(substance -> new ReactionTemplateRegistry.SpeciesFacts(
                substance.id(), substance.formula(), substance.molarMass(),
                SubstanceManager.extras(substance.id())
                        .map(SpeciesExtras::totalFormalCharge)
                        .orElse(0)));
    }

    /**
     * Tags a target resolves to for rule matching: the functional groups of the
     * registered substance (P3 species extras) plus the authored capability tags
     * of the bundled capability data. Nothing is inferred: a target without
     * declared tags is only matched by its own token.
     */
    private static Set<String> proposeTargetTags(String target)
    {
        Set<String> tags = new LinkedHashSet<>();
        SubstanceManager.get(target).flatMap(substance -> SubstanceManager.extras(substance.id()))
                .ifPresent(extras -> tags.addAll(extras.functionalGroups()));
        CapabilityCatalog catalog = proposeCapabilityCatalog();
        if (catalog != null)
            for (SpeciesCapability capability : catalog.capabilities(new SpeciesId(target)))
                tags.add(capability.name());
        return tags;
    }

    /**
     * Bundled capability catalog, parsed once. A missing/corrupt file disables
     * capability-based matching instead of breaking the command: the target's
     * own token still matches rules.
     */
    private static synchronized CapabilityCatalog proposeCapabilityCatalog()
    {
        if (proposeCatalogLoaded) return proposeCatalog;
        try
        {
            proposeCatalog = CapabilityJsonLoader.loadBuiltin();
        }
        catch (RuntimeException e)
        {
            ChemicalMod.LOGGER.warn("capability data unavailable for /chemical propose", e);
            proposeCatalog = null;
        }
        proposeCatalogLoaded = true;
        return proposeCatalog;
    }

    /**
     * {@code /chemical flowsheet plan <target>}: dry-run plan from the first
     * route the existing {@link RouteBrowser} computes. Prints the ordered steps
     * and the apparatus requirement; never places a block. A target without a
     * route reports the {@value FlowsheetPlan#NO_ROUTE} token.
     */
    private static int flowsheetPlan(CommandSourceStack source, String target)
    {
        RouteResult result = routeFor(target);
        List<String> lines = FlowsheetPlan.lines(result);
        if (FlowsheetPlan.first(result) == null)
        {
            source.sendFailure(Component.literal(lines.get(0)));
            for (int i = 1; i < lines.size(); i++)
            {
                String extra = lines.get(i);
                source.sendSuccess(() -> Component.literal(extra), false);
            }
            return 0;
        }
        for (String line : lines) source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /**
     * V10.6 {@code /chemical bom <target>}: the bill of materials of the same
     * dry-run plan, compared with the apparatus families in the caller's
     * inventory. Read-only: nothing is bought, crafted or placed. A target
     * without a route reports the {@value FlowsheetPlan#NO_ROUTE} token.
     */
    private static int bom(CommandSourceStack source, String target)
    {
        RouteResult result = routeFor(target);
        FlowsheetPlan.Plan plan = FlowsheetPlan.first(result);
        if (plan == null)
        {
            source.sendFailure(Component.literal(FlowsheetPlan.NO_ROUTE + ": " + result.message()));
            return 0;
        }
        Map<String, Integer> owned = ownedApparatus(source);
        List<String> lines = BomPlan.lines(plan, owned);
        source.sendSuccess(() -> Component.literal("BOM for " + plan.target()
                + " (" + plan.equipment().size() + " kind(s) required, "
                + owned.size() + " kind(s) owned, read-only)"), false);
        for (String line : lines) source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /**
     * The single route query behind {@code flowsheet plan} and {@code bom}, so
     * the plan and its bill of materials can never disagree.
     */
    private static RouteResult routeFor(String target)
    {
        return RouteBrowser.fromRegistry().routes(RouteQuery.of(target)
                .withMaxSteps(RouteQuery.DEFAULT_MAX_STEPS)
                .withMaxRoutes(1));
    }

    /**
     * Apparatus family id -> count in the caller's inventory (main inventory
     * and offhand). A console/RCON source owns nothing, so the BOM reports the
     * whole requirement as missing.
     */
    private static Map<String, Integer> ownedApparatus(CommandSourceStack source)
    {
        ServerPlayer player = source.getPlayer();
        if (player == null) return Map.of();
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (net.minecraft.world.item.ItemStack stack : player.getInventory().items)
            countApparatus(stack, counts);
        for (net.minecraft.world.item.ItemStack stack : player.getInventory().offhand)
            countApparatus(stack, counts);
        return counts;
    }

    private static void countApparatus(net.minecraft.world.item.ItemStack stack,
                                       Map<String, Integer> counts)
    {
        com.chemical.item.ApparatusVariants.familyIdOf(stack)
                .ifPresent(id -> counts.merge(id, stack.getCount(), Integer::sum));
    }

    private static VesselBlockEntity lookedAtVessel(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        HitResult hit = player.pick(8.0, 0.0f, false);
        if (hit instanceof BlockHitResult bhr)
            return player.level().getBlockEntity(bhr.getBlockPos()) instanceof VesselBlockEntity vessel ? vessel : null;
        return null;
    }

    // ---------------------------------------------------------- flowsheet ----

    /** Which part of the flowsheet a command invocation reports. */
    private enum FlowView
    {
        OVERVIEW,
        DEVICES,
        EDGES,
        REPORT,
        DIAGNOSTICS
    }

    /**
     * {@code /chemical flowsheet [info|devices|edges|report|diagnostics]}:
     * player-visible topology, devices, edges, the last SolveReport and every
     * diagnostic. A player sees the network under the crosshair (or a summary of
     * all compiled networks); a player-less source (console, RCON, command
     * block) reports every loaded network of its level.
     */
    private static int flowsheet(CommandSourceStack source, FlowView view)
    {
        ServerPlayer player = source.getPlayer();
        ServerLevel level = source.getLevel();
        com.chemical.apparatus.flowsheet.FlowsheetRun focused = player == null ? null : lookedAtFlowsheet(player);
        if (focused != null)
        {
            for (String line : focused.describeTopology()) sendFlowsheetLine(source, line);
            sendFlowsheetView(source, level, focused, view, "");
            return 1;
        }

        List<com.chemical.apparatus.flowsheet.FlowsheetRun> runs =
                com.chemical.apparatus.flowsheet.FlowsheetScheduler.ensureRuns(level);
        if (runs.isEmpty())
        {
            source.sendFailure(Component.literal(player == null
                    ? "no loaded apparatus network with a flowsheet on "
                    + level.dimension().location() + " (place a vessel / pump / pipe first)"
                    : "look at a vessel / pump / pipe in an apparatus network (no flowsheet compiled yet)"));
            return 0;
        }
        if (player == null)
        {
            source.sendSuccess(() -> Component.literal("flowsheet networks: " + runs.size()
                    + " (console/RCON: all loaded networks on " + level.dimension().location() + ")"), false);
            for (com.chemical.apparatus.flowsheet.FlowsheetRun run : runs)
            {
                source.sendSuccess(() -> Component.literal("network " + run.anchor() + ":"), false);
                for (String line : run.describeTopology()) sendFlowsheetLine(source, "  " + line);
                sendFlowsheetView(source, level, run, view, "  ");
            }
            return 1;
        }
        // unchanged player fallback: summary only until a device is looked at
        source.sendSuccess(() -> Component.literal(
                "compiled flowsheets: " + runs.size() + " (look at a device for details)"), false);
        for (com.chemical.apparatus.flowsheet.FlowsheetRun run : runs)
            for (String line : run.describeTopology()) sendFlowsheetLine(source, "  " + line);
        return 1;
    }

    private static void sendFlowsheetLine(CommandSourceStack source, String line)
    {
        source.sendSuccess(() -> Component.literal(line), false);
    }

    /** Sends the requested part of one network's report (optionally indented). */
    private static void sendFlowsheetView(CommandSourceStack source,
                                          ServerLevel level,
                                          com.chemical.apparatus.flowsheet.FlowsheetRun run,
                                          FlowView view,
                                          String prefix)
    {
        switch (view)
        {
            case OVERVIEW ->
            {
                for (String line : run.describeDevices()) sendFlowsheetLine(source, prefix + line);
                var table = com.chemical.apparatus.flowsheet.FlowsheetScheduler.streamTable(level, run);
                for (String line : run.describeEdges(table)) sendFlowsheetLine(source, prefix + line);
                for (String line : run.describeReport()) sendFlowsheetLine(source, prefix + line);
            }
            case DEVICES ->
            {
                for (String line : run.describeDevices()) sendFlowsheetLine(source, prefix + line);
            }
            case EDGES ->
            {
                var table = com.chemical.apparatus.flowsheet.FlowsheetScheduler.streamTable(level, run);
                for (String line : run.describeEdges(table)) sendFlowsheetLine(source, prefix + line);
            }
            case REPORT ->
            {
                for (String line : run.describeReport()) sendFlowsheetLine(source, prefix + line);
            }
            case DIAGNOSTICS ->
            {
                for (String line : run.describeDiagnostics()) sendFlowsheetLine(source, prefix + line);
            }
        }
    }

    /** {@code /chemical flowsheet compile}: forces a topology recompile. */
    private static int flowsheetCompile(CommandSourceStack source)
    {
        ServerPlayer player = source.getPlayer();
        ServerLevel level = source.getLevel();
        if (player != null)
        {
            HitResult hit = player.pick(8.0, 0.0f, false);
            if (!(hit instanceof BlockHitResult bhr))
            {
                source.sendFailure(Component.literal("look at a vessel / pump / pipe"));
                return 0;
            }
            if (!com.chemical.apparatus.flowsheet.FlowsheetScheduler.forceRecompile(
                    level, bhr.getBlockPos()))
            {
                source.sendFailure(Component.literal("no apparatus network at " + bhr.getBlockPos().toShortString()));
                return 0;
            }
            var run = com.chemical.apparatus.flowsheet.FlowsheetScheduler
                    .runAt(level, bhr.getBlockPos()).orElse(null);
            if (run == null)
            {
                source.sendFailure(Component.literal("flowsheet could not be compiled"));
                return 0;
            }
            sendFlowsheetLine(source, "recompiled " + run.anchor() + ": " + run.stats().nodes()
                    + " devices, " + run.stats().edges() + " edges, "
                    + run.compileDiagnostics().size() + " diagnostic(s)");
            return 1;
        }

        int count = com.chemical.apparatus.flowsheet.FlowsheetScheduler.recompileAll(level);
        if (count == 0)
        {
            source.sendFailure(Component.literal("no loaded apparatus network with a flowsheet on "
                    + level.dimension().location()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(
                "recompiled " + count + " flowsheet network(s) on " + level.dimension().location()), false);
        for (var run : com.chemical.apparatus.flowsheet.FlowsheetScheduler.ensureRuns(level))
        {
            sendFlowsheetLine(source, "  " + run.anchor() + ": " + run.status()
                    + ", " + run.stats().nodes() + " devices, " + run.stats().edges()
                    + " edges, " + run.compileDiagnostics().size() + " diagnostic(s)");
        }
        return 1;
    }

    /** {@code /chemical flowsheet commit <true|false>}: hand transport to the flowsheet. */
    private static int flowsheetCommit(CommandSourceStack source, boolean enabled)
    {
        ServerPlayer player = source.getPlayer();
        ServerLevel level = source.getLevel();
        if (player != null)
        {
            HitResult hit = player.pick(8.0, 0.0f, false);
            if (!(hit instanceof BlockHitResult bhr))
            {
                source.sendFailure(Component.literal("look at a vessel / pump / pipe"));
                return 0;
            }
            if (!com.chemical.apparatus.flowsheet.FlowsheetScheduler.setCommitMode(
                    level, bhr.getBlockPos(), enabled))
            {
                source.sendFailure(Component.literal("no apparatus network at " + bhr.getBlockPos().toShortString()));
                return 0;
            }
            source.sendSuccess(() -> Component.literal("flowsheet commit mode "
                    + (enabled ? "ON: device models move material, legacy flow pass suspended"
                    : "OFF: observation only, legacy flow pass restored")), false);
            return 1;
        }

        int count = com.chemical.apparatus.flowsheet.FlowsheetScheduler.setLevelCommitMode(level, enabled);
        if (count == 0)
        {
            source.sendFailure(Component.literal("no loaded apparatus network with a flowsheet on "
                    + level.dimension().location()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("flowsheet commit mode "
                + (enabled ? "ON" : "OFF") + " for " + count + " network(s) on "
                + level.dimension().location() + " (level-wide switch)"), false);
        return 1;
    }

    /**
     * {@code /chemical stream}: stream-table summary (edge, components, mol/s,
     * g/s, T/P and the scheduled design flow). A player reports the looked-at
     * network; a player-less source reports every loaded network of its level.
     */
    private static int streamSummary(CommandSourceStack source)
    {
        ServerPlayer player = source.getPlayer();
        ServerLevel level = source.getLevel();
        List<com.chemical.apparatus.flowsheet.FlowsheetRun> runs;
        if (player != null)
        {
            var focused = lookedAtFlowsheet(player);
            if (focused == null)
            {
                source.sendFailure(Component.literal("look at a vessel / pump / pipe in an apparatus network"));
                return 0;
            }
            runs = List.of(focused);
        }
        else
        {
            runs = com.chemical.apparatus.flowsheet.FlowsheetScheduler.ensureRuns(level);
            if (runs.isEmpty())
            {
                source.sendFailure(Component.literal("no loaded apparatus network with a flowsheet on "
                        + level.dimension().location()));
                return 0;
            }
        }
        for (com.chemical.apparatus.flowsheet.FlowsheetRun run : runs) sendStreamSummary(source, level, run);
        return 1;
    }

    /** Sends the stream table of one compiled network. */
    private static void sendStreamSummary(CommandSourceStack source,
                                          ServerLevel level,
                                          com.chemical.apparatus.flowsheet.FlowsheetRun run)
    {
        var table = com.chemical.apparatus.flowsheet.FlowsheetScheduler.streamTable(level, run);
        sendFlowsheetLine(source, "streams of " + run.anchor() + ": " + table.size() + " edge(s), status="
                + run.status() + ", step " + String.format("%.1f", run.simulatedSeconds()) + " s");
        if (table.isEmpty())
        {
            sendFlowsheetLine(source, "  (no solve yet - the network may be idle or paused)");
            return;
        }
        for (String edgeId : table.names())
        {
            var stream = table.stream(edgeId).orElse(null);
            if (stream == null) continue;
            double gramsPerSecond = 0.0;
            for (var species : stream.components())
            {
                var substance = com.chemical.chemistry.SubstanceManager.get(species.value());
                if (substance.isPresent())
                    gramsPerSecond += stream.molarFlow(species) * substance.get().molarMass();
            }
            final double flow = gramsPerSecond;
            sendFlowsheetLine(source, String.format(
                    "  %s: %.4f mol/s, %.3f g/s, %.1f K, %.0f Pa, %d component(s), design %.1f mL/s",
                    edgeId, stream.totalMolarFlow(), flow, stream.temperatureK(), stream.pressurePa(),
                    stream.componentCount(),
                    run.designFlows().getOrDefault(edgeId, 0.0)));
        }
    }

    /**
     * {@code /chemical balance [pos]} and {@code /chemical balance ui [pos]}.
     *
     * <p>The text output is built by {@link com.chemical.network.BalanceSnapshot#describe}
     * from the snapshot of {@link com.chemical.network.BalanceSnapshotBuilder}, i.e.
     * exactly the record the stream table GUI renders, so the command and the GUI
     * can never diverge. Resolving the anchor: an explicit position wins, a
     * player falls back to its own position (the builder then picks the network
     * at or nearest to it), a console/RCON source must pass coordinates.</p>
     *
     * <p>{@code ui} asks the server to send the same snapshot with an "open the
     * screen" flag; it needs a player because a console has no client.</p>
     */
    private static int balance(CommandSourceStack source, BlockPos target, boolean openGui)
    {
        ServerLevel level = source.getLevel();
        if (level == null)
        {
            source.sendFailure(Component.literal(
                    "no server level in this command source: run balance from a player, "
                            + "the server console/RCON or with coordinates"));
            return 0;
        }
        if (target != null && !level.isLoaded(target))
        {
            source.sendFailure(Component.literal("chunk at " + target.toShortString()
                    + " is not loaded in " + level.dimension().location()));
            return 0;
        }
        ServerPlayer player = source.getPlayer();
        BlockPos anchor = target;
        if (anchor == null)
        {
            if (player == null)
            {
                source.sendFailure(Component.literal(
                        "no position given: console/RCON needs /chemical balance <x y z> "
                                + "(a player may omit it and gets the network at or near the player)"));
                return 0;
            }
            anchor = player.blockPosition();
        }
        com.chemical.network.BalanceSnapshot snapshot =
                com.chemical.network.BalanceSnapshotBuilder.at(level, anchor, true);
        if (openGui)
        {
            if (player == null)
            {
                source.sendFailure(Component.literal(
                        "the balance GUI needs a player: run /chemical balance <x y z> "
                                + "from the console for the text report"));
                return 0;
            }
            com.chemical.network.ChemicalNetwork.sendBalanceScreen(player, snapshot);
            source.sendSuccess(() -> Component.literal("balance screen: "
                    + (snapshot.present() ? snapshot.anchor().toShortString() : "no network")
                    + " (snapshot matches /chemical balance)"), false);
            return snapshot.present() ? 1 : 0;
        }
        List<String> lines = snapshot.describe(true);
        if (!snapshot.present())
        {
            source.sendFailure(Component.literal(lines.isEmpty()
                    ? "no flowsheet network at " + anchor.toShortString() : lines.get(0)));
            return 0;
        }
        for (String line : lines) source.sendSuccess(() -> Component.literal(line), false);
        return 1;
    }

    /** The compiled flowsheet run of the network under the player's crosshair. */
    private static com.chemical.apparatus.flowsheet.FlowsheetRun lookedAtFlowsheet(ServerPlayer player)
    {
        HitResult hit = player.pick(8.0, 0.0f, false);
        if (!(hit instanceof BlockHitResult bhr)) return null;
        return com.chemical.apparatus.flowsheet.FlowsheetScheduler
                .runAt(player.level(), bhr.getBlockPos()).orElse(null);
    }

    /**
     * Opens the pour-amount chooser for the looked-at vessel and whichever hand
     * holds a filled chemical container. Debug/verification aid for the screen.
     */
    private static int debugPour(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        HitResult hit = player.pick(8.0, 0.0f, false);
        if (!(hit instanceof BlockHitResult bhr)
                || !(player.level().getBlockEntity(bhr.getBlockPos()) instanceof VesselBlockEntity))
        {
            source.sendFailure(Component.literal("look at a vessel"));
            return 0;
        }
        for (net.minecraft.world.InteractionHand hand : net.minecraft.world.InteractionHand.values())
        {
            if (com.chemical.interaction.VesselInteractions.openPourChooser(player,
                    bhr.getBlockPos(), hand))
            {
                source.sendSuccess(() -> Component.literal(
                        "pour chooser opened (" + hand.name().toLowerCase() + ")"), false);
                return 1;
            }
        }
        source.sendFailure(Component.literal("hold a filled chemical container in a hand"));
        return 0;
    }

    /**
     * Opens the reactor status panel for the looked-at vessel, exactly as an
     * empty-hand right-click does ({@code VesselInteractions.openStatus}), so
     * the client screen can be exercised from a command. The extra buffer body
     * must stay identical to {@code ReactorMenu.fromBuffer}: one block position.
     */
    private static int debugPanel(CommandSourceStack source)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        ServerPlayer player = source.getPlayerOrException();
        HitResult hit = player.pick(8.0, 0.0f, false);
        if (!(hit instanceof BlockHitResult bhr)
                || !(player.level().getBlockEntity(bhr.getBlockPos()) instanceof VesselBlockEntity))
        {
            source.sendFailure(Component.literal("look at a vessel"));
            return 0;
        }
        var pos = bhr.getBlockPos();
        net.minecraftforge.network.NetworkHooks.openScreen(player,
                new net.minecraft.world.SimpleMenuProvider(
                        (id, inv, p) -> new com.chemical.menu.ReactorMenu(id, inv, pos),
                        Component.translatable("chemical.reactor.title")),
                buf -> buf.writeBlockPos(pos));
        source.sendSuccess(() -> Component.literal(
                "reactor panel opened at " + pos.toShortString()), false);
        return 1;
    }

    /**
     * {@code /chemical debug sandbox <seconds>}: runs the P4.1 generic sandbox
     * kinetics on the looked-at vessel for the given simulated seconds, writes
     * the net change back into the container and reports products, consumption
     * and diagnostics. This is an explicit verification path, separate from the
     * normal {@code ReactionEngine} tick.
     */
    private static int debugSandbox(CommandSourceStack source, int seconds)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        VesselBlockEntity vessel = lookedAtVessel(source);
        if (vessel == null)
        {
            source.sendFailure(Component.literal("look at a vessel"));
            return 0;
        }
        return runSandbox(source, vessel, seconds, "sandbox");
    }

    /**
     * {@code /chemical debug sandboxat <pos> <seconds>}: the player-less
     * variant used by a dedicated server / RCON: resolves the vessel by block
     * position instead of the crosshair and otherwise behaves exactly like
     * {@code debug sandbox}.
     */
    private static int debugSandboxAt(CommandSourceStack source, BlockPos pos, int seconds)
    {
        if (!(source.getLevel().getBlockEntity(pos) instanceof VesselBlockEntity vessel))
        {
            source.sendFailure(Component.literal("no vessel block entity at " + pos.toShortString()));
            return 0;
        }
        return runSandbox(source, vessel, seconds, "sandboxat " + pos.toShortString());
    }

    /**
     * {@code /chemical debug sandboxon <pos> <enabled>}: opts the vessel into
     * or out of the automatic generic sandbox fallback (off by default);
     * {@code sandboxat} remains a one-shot command and never changes this flag.
     */
    private static int debugSandboxOn(CommandSourceStack source, BlockPos pos, boolean enabled)
    {
        if (!(source.getLevel().getBlockEntity(pos) instanceof VesselBlockEntity vessel))
        {
            source.sendFailure(Component.literal("no vessel block entity at " + pos.toShortString()));
            return 0;
        }
        vessel.setSandboxEnabled(enabled);
        source.sendSuccess(() -> Component.literal("sandbox automation "
                + (enabled ? "enabled" : "disabled") + " at " + pos.toShortString()), false);
        return 1;
    }

    /**
     * V10-05 {@code /chemical batch [pos]}: prints the recent batches of a vessel
     * and the unaccounted mass. A missing argument uses the vessel under the
     * player's crosshair, the same rule as the sandbox command.
     */
    private static int batchReport(CommandSourceStack source, BlockPos pos)
    {
        VesselBlockEntity vessel;
        if (pos == null)
        {
            try
            {
                vessel = lookedAtVessel(source);
            }
            catch (Exception e)
            {
                source.sendFailure(Component.literal("look at a vessel or pass a position"));
                return 0;
            }
        }
        else
        {
            vessel = source.getLevel().getBlockEntity(pos) instanceof VesselBlockEntity v ? v : null;
        }
        if (vessel == null)
        {
            source.sendFailure(Component.literal("no vessel found"));
            return 0;
        }
        com.chemical.chemistry.BatchLedger ledger = vessel.getBatchLedger();
        if (ledger.size() == 0)
        {
            source.sendSuccess(() -> Component.literal("no finished batches at "
                    + vessel.getBlockPos().toShortString()), false);
            return 1;
        }
        int from = Math.max(0, ledger.size() - 10);
        for (int i = from; i < ledger.size(); i++)
        {
            final com.chemical.chemistry.BatchLedger.Batch batch = ledger.entries().get(i);
            source.sendSuccess(() -> Component.literal(batch.describe()), false);
        }
        source.sendSuccess(() -> Component.literal("batches=" + ledger.size()
                + " dropped=" + ledger.droppedCount()
                + " visibleSink=" + ledger.visibleSinkMass() + "g"), false);
        return 1;
    }

    /** Shared runner invocation and output for the two sandbox subcommands. */
    private static int runSandbox(CommandSourceStack source, VesselBlockEntity vessel, int seconds,
                                  String label)
    {
        VesselSandboxRunner.Result result;
        try
        {
            result = VesselSandboxRunner.run(vessel, seconds);
        }
        catch (RuntimeException e)
        {
            source.sendFailure(Component.literal("sandbox failed: " + e.getMessage()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "%s %ds: %d steps, extent %.4f mol, %d product(s), %d consumed, %d diagnostic(s)",
                label, seconds, result.steps(), result.extentTotal(), result.producedGrams().size(),
                result.consumedGrams().size(), result.diagnostics().size())), false);
        for (Map.Entry<String, Double> entry : result.producedGrams().entrySet())
            source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "  + %s %.3f g",
                    entry.getKey(), entry.getValue())), false);
        for (Map.Entry<String, Double> entry : result.consumedGrams().entrySet())
            source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "  - %s %.3f g",
                    entry.getKey(), entry.getValue())), false);
        for (String diagnostic : result.diagnostics())
            source.sendSuccess(() -> Component.literal("  ! " + diagnostic), false);
        return 1;
    }

    private static void vesselLines(CommandSourceStack source, VesselBlockEntity vessel)
    {
        var container = vessel.getContainer();
        source.sendSuccess(() -> Component.literal(
                "vessel at " + vessel.getBlockPos().toShortString()
                        + ": apparatus=" + vessel.getApparatusId()
                        + " capacity=" + container.getCapacity() + " mL"
                        + ", contents=" + container.getContents()
                        + ", occupied=" + String.format("%.2f", container.getTotalVolume()) + " mL"
                        + ", sealed=" + container.isSealed()
                        + ", temp=" + String.format("%.1f", container.getTemperature())), false);
    }
}
