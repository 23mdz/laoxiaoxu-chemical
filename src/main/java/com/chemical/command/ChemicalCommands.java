package com.chemical.command;

import com.chemical.ChemicalMod;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.reaction.route.RouteBrowser;
import com.chemical.reaction.route.RouteQuery;
import com.chemical.reaction.route.RouteReport;
import com.chemical.reaction.route.RouteResult;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.List;

/**
 * {@code /chemical} debug commands: inspect (held item + looked-at vessel),
 * dump substance/reaction (full data-driven definitions), debug reactor
 * (rich vessel state), network (pump/jacket diagnostics), pour (amount chooser),
 * panel (reactor status screen) and reload (hot-reload the data tables).
 */
public final class ChemicalCommands
{
    /** Routes the command searches for; extra routes are only counted, not printed. */
    private static final int ROUTE_COMMAND_MAX_ROUTES = 20;
    /** Routes printed per invocation (the rest are counted in the header). */
    private static final int ROUTE_COMMAND_PRINTED_ROUTES = 3;

    private ChemicalCommands()
    {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher)
    {
        // the whole tree is server/diagnostic tooling: a normal player could
        // otherwise spawn apparatus or inspect every vessel with it
        var chemical = Commands.literal("chemical").requires(src -> src.hasPermission(2))
                .then(Commands.literal("inspect").executes(ctx -> inspect(ctx.getSource())))
                .then(Commands.literal("dump")
                        .then(Commands.literal("substance")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> dumpSubstance(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "id")))))
                        .then(Commands.literal("reaction")
                                .then(Commands.argument("id", StringArgumentType.word())
                                        .executes(ctx -> dumpReaction(ctx.getSource(),
                                                StringArgumentType.getString(ctx, "id"))))))
                .then(Commands.literal("audit")
                        .then(Commands.literal("content").executes(ctx -> auditContent(ctx.getSource()))))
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
                                                                com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(ctx, "purity"))))))))
                .then(Commands.literal("vessel")
                        .then(Commands.literal("export").executes(ctx -> vesselExport(ctx.getSource())))
                        .then(Commands.literal("clear").executes(ctx -> vesselClear(ctx.getSource()))))
                .then(Commands.literal("debug")
                        .then(Commands.literal("reactor").executes(ctx -> debugReactor(ctx.getSource())))
                        .then(Commands.literal("network").executes(ctx -> debugNetwork(ctx.getSource())))
                        .then(Commands.literal("pour").executes(ctx -> debugPour(ctx.getSource())))
                        .then(Commands.literal("panel").executes(ctx -> debugPanel(ctx.getSource()))))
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
                                                com.mojang.brigadier.arguments.BoolArgumentType.getBool(ctx, "state"))))))
                .then(Commands.literal("stream")
                        .executes(ctx -> streamSummary(ctx.getSource())))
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
                .then(Commands.literal("reload").requires(src -> src.hasPermission(2))
                        .executes(ctx -> reload(ctx.getSource())));
        dispatcher.register(chemical);
        // the documentation and the old play loop use /chemistry: keep both
        // spellings pointing at the same command tree
        dispatcher.register(Commands.literal("chemistry")
                .redirect(dispatcher.getRoot().getChild("chemical")));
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
        return 1;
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
        source.sendSuccess(() -> Component.literal(
                "reloaded data tables: " + com.chemical.chemistry.SubstanceManager.all().size()
                        + " substances, " + com.chemical.reaction.ReactionRegistry.all().size()
                        + " reactions"), false);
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
