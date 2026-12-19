package com.chemical.neoforge;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.util.List;

/**
 * V20 P3/P4a commands and data loading. {@code /chemical uses} and
 * {@code /chemical route} are read-only views of the migrated product-relation
 * and reaction tables; {@code /chemical neo status} keeps the P1/P2 reactor
 * readout. P4a adds {@code /chemical neo networks}, {@code mode} and
 * {@code charge} so a reactor can run the multi-reaction/channel networks and
 * be fed by real reaction id.
 */
@EventBusSubscriber(modid = ChemicalNeo.MOD_ID)
public final class NeoCommands
{
    private NeoCommands()
    {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event)
    {
        NeoData.load(event.getServer());
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event)
    {
        event.getDispatcher().register(Commands.literal("chemical")
                .then(Commands.literal("uses")
                        .then(Commands.argument("substance", StringArgumentType.word())
                                .suggests((ctx, builder) ->
                                {
                                    for (NeoProductUse use : NeoData.productUses()) builder.suggest(use.id());
                                    for (String id : NeoData.substances().keySet()) builder.suggest(id);
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> uses(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "substance")))))
                .then(Commands.literal("route")
                        .then(Commands.argument("target", StringArgumentType.word())
                                .suggests((ctx, builder) ->
                                {
                                    for (String id : NeoData.substances().keySet()) builder.suggest(id);
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> route(ctx.getSource(),
                                        StringArgumentType.getString(ctx, "target")))))
                .then(Commands.literal("neo")
                        .then(Commands.literal("status").executes(ctx ->
                        {
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    NeoReactorBlockEntity.lastStatus() + " | data="
                                            + NeoData.substances().size() + "sub/"
                                            + NeoData.reactions().size() + "rxn uses="
                                            + NeoData.productUses().size() + " engine="
                                            + (NeoData.reactorEngineReady() ? "ready" : "off")
                                            + " networks=" + String.join(",", NeoData.networkIds())), false);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(Commands.literal("networks").executes(ctx ->
                        {
                            for (String line : NeoData.networkLines())
                                ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(Commands.literal("thermo").executes(ctx ->
                        {
                            for (String line : NeoData.thermoLines())
                                ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(Commands.literal("vle")
                                .then(Commands.argument("substance", StringArgumentType.word())
                                        .suggests((ctx, builder) ->
                                        {
                                            for (String id : NeoData.thermo().propertyIds())
                                                builder.suggest(id);
                                            return builder.buildFuture();
                                        })
                                        .then(Commands.argument("temperatureK", DoubleArgumentType.doubleArg(0.1))
                                                .executes(ctx -> vle(ctx.getSource(),
                                                        StringArgumentType.getString(ctx, "substance"),
                                                        DoubleArgumentType.getDouble(ctx, "temperatureK")))
                                                .then(Commands.argument("other", StringArgumentType.word())
                                                        .suggests((ctx, builder) ->
                                                        {
                                                            for (String id : NeoData.thermo().propertyIds())
                                                                builder.suggest(id);
                                                            return builder.buildFuture();
                                                        })
                                                        .executes(ctx -> binaryVle(ctx.getSource(),
                                                                StringArgumentType.getString(ctx, "substance"),
                                                                StringArgumentType.getString(ctx, "other"),
                                                                DoubleArgumentType.getDouble(ctx, "temperatureK")))))))
                        .then(Commands.literal("energy")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> energy(ctx.getSource(),
                                                BlockPosArgument.getBlockPos(ctx, "pos")))))
                        .then(Commands.literal("mode")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .then(Commands.argument("network", StringArgumentType.word())
                                                .suggests((ctx, builder) ->
                                                {
                                                    for (String id : NeoData.networkIds())
                                                        builder.suggest(id);
                                                    return builder.buildFuture();
                                                })
                                                .executes(ctx -> mode(ctx.getSource(),
                                                        BlockPosArgument.getBlockPos(ctx, "pos"),
                                                        StringArgumentType.getString(ctx, "network"))))))
                        .then(Commands.literal("charge")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .then(Commands.argument("reaction", StringArgumentType.string())
                                                .suggests((ctx, builder) ->
                                                {
                                                    for (String networkId : NeoData.networkIds())
                                                        for (String key : NeoData.networkFeeds(networkId).keySet())
                                                            builder.suggest(key);
                                                    return builder.buildFuture();
                                                })
                                                .executes(ctx -> charge(ctx.getSource(),
                                                        BlockPosArgument.getBlockPos(ctx, "pos"),
                                                        StringArgumentType.getString(ctx, "reaction"), 1.0))
                                                .then(Commands.argument("batches",
                                                                DoubleArgumentType.doubleArg(0.001))
                                                        .executes(ctx -> charge(ctx.getSource(),
                                                                BlockPosArgument.getBlockPos(ctx, "pos"),
                                                                StringArgumentType.getString(ctx, "reaction"),
                                                                DoubleArgumentType.getDouble(ctx, "batches")))))))
                        .then(Commands.literal("conservation").executes(ctx ->
                        {
                            for (String line : NeoData.conservationLines())
                                ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(Commands.literal("eligibility").executes(ctx ->
                        {
                            for (String line : NeoData.eligibilityLines())
                                ctx.getSource().sendSuccess(() -> Component.literal(line), false);
                            return Command.SINGLE_SUCCESS;
                        }))
                        .then(Commands.literal("flowsheet")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> flowsheet(ctx.getSource(),
                                                BlockPosArgument.getBlockPos(ctx, "pos")))))
                        .then(Commands.literal("mass")
                                .then(Commands.argument("pos", BlockPosArgument.blockPos())
                                        .executes(ctx -> mass(ctx.getSource(),
                                                BlockPosArgument.getBlockPos(ctx, "pos")))))));
    }

    private static int uses(CommandSourceStack source, String id)
    {
        NeoProductUse use = NeoData.productUse(id);
        NeoReactionData.Substance substance = NeoData.substance(id);
        if (use == null && substance == null)
        {
            source.sendFailure(Component.literal("unknown substance or product: " + id));
            return 0;
        }
        List<String> lines = NeoLookup.usesLines(id, use, substance, NeoData.reactions());
        for (String line : lines)
            source.sendSuccess(() -> Component.literal(line), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int route(CommandSourceStack source, String target)
    {
        List<String> lines = NeoLookup.routeLines(target, NeoData.reactions());
        for (String line : lines)
            source.sendSuccess(() -> Component.literal(line), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int mode(CommandSourceStack source, BlockPos pos, String network)
    {
        NeoReactorBlockEntity reactor = reactorAt(source, pos);
        if (reactor == null) return 0;
        if (!NeoReactorEngine.NETWORK_IDS.contains(network))
        {
            source.sendFailure(Component.literal("unknown reactor network: " + network
                    + " (choose " + String.join(", ", NeoReactorEngine.NETWORK_IDS) + ")"));
            return 0;
        }
        if (!reactor.setNetwork(network))
        {
            source.sendFailure(Component.literal("cannot switch reactor to network " + network));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("network=" + network + " -> " + reactor.status()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int charge(CommandSourceStack source, BlockPos pos, String reaction, double batches)
    {
        NeoReactorBlockEntity reactor = reactorAt(source, pos);
        if (reactor == null) return 0;
        if (!reactor.chargeReaction(reaction, batches))
        {
            source.sendFailure(Component.literal("network " + reactor.networkId()
                    + " has no feed '" + reaction + "' (known: "
                    + String.join(", ", NeoData.networkFeeds(reactor.networkId()).keySet()) + ")"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("charged " + reaction + " x" + batches
                + " -> " + reactor.status()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int vle(CommandSourceStack source, String substance, double temperatureK)
    {
        return sendReport(source, NeoData.vleReport(substance, temperatureK));
    }

    private static int binaryVle(CommandSourceStack source, String first, String second,
                                 double temperatureK)
    {
        return sendReport(source, NeoData.binaryVleReport(first, second, temperatureK));
    }

    private static int sendReport(CommandSourceStack source, NeoThermo.Report report)
    {
        if (!report.ok())
        {
            for (String line : report.lines())
                source.sendFailure(Component.literal(line));
            return 0;
        }
        for (String line : report.lines())
            source.sendSuccess(() -> Component.literal(line), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int energy(CommandSourceStack source, BlockPos pos)
    {
        NeoReactorBlockEntity reactor = reactorAt(source, pos);
        if (reactor == null) return 0;
        source.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT,
                "energy[%s] network=%s T=%.4fK holdupCp=%.4fJ/K reactionPower=%.4fW thermoCp=%s(updated=%d)",
                pos.toShortString(), reactor.networkId(), reactor.getTemperatureK(),
                reactor.heatCapacityJPerK(), reactor.reactionPowerW(),
                reactor.usesThermoCp() ? "on" : "off", reactor.thermoCpUpdated())), false);
        return Command.SINGLE_SUCCESS;
    }

    private static int mass(CommandSourceStack source, BlockPos pos)
    {
        NeoReactorBlockEntity reactor = reactorAt(source, pos);
        if (reactor == null) return 0;
        source.sendSuccess(() -> Component.literal(String.format(java.util.Locale.ROOT,
                "mass=%.6fg species=%d network=%s", reactor.totalMassGrams(),
                reactor.speciesMolesSnapshot().size(), reactor.networkId())), false);
        return Command.SINGLE_SUCCESS;
    }

    /** V20 P4d: read-only view of the pump's tank -> pump -> heater -> reactor flow line. */
    private static int flowsheet(CommandSourceStack source, BlockPos pos)
    {
        if (!(source.getLevel().getBlockEntity(pos) instanceof NeoPumpBlockEntity pump))
        {
            source.sendFailure(Component.literal("no chemical pump at " + pos.toShortString()));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(pump.status()), false);
        return Command.SINGLE_SUCCESS;
    }

    private static NeoReactorBlockEntity reactorAt(CommandSourceStack source, BlockPos pos)
    {
        if (source.getLevel().getBlockEntity(pos) instanceof NeoReactorBlockEntity reactor)
            return reactor;
        source.sendFailure(Component.literal("no chemical reactor at " + pos.toShortString()));
        return null;
    }
}
