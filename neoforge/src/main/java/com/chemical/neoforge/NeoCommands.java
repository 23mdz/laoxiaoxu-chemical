package com.chemical.neoforge;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

import java.util.List;

/**
 * V20 P3 commands and data loading. {@code /chemical uses} and
 * {@code /chemical route} are read-only views of the migrated product-relation
 * and reaction tables; {@code /chemical neo status} keeps the P1/P2 reactor
 * readout.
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
                                            + (NeoData.reactorEngineReady() ? "ready" : "off")), false);
                            return Command.SINGLE_SUCCESS;
                        }))));
    }

    private static int uses(net.minecraft.commands.CommandSourceStack source, String id)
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

    private static int route(net.minecraft.commands.CommandSourceStack source, String target)
    {
        List<String> lines = NeoLookup.routeLines(target, NeoData.reactions());
        for (String line : lines)
            source.sendSuccess(() -> Component.literal(line), false);
        return Command.SINGLE_SUCCESS;
    }
}
