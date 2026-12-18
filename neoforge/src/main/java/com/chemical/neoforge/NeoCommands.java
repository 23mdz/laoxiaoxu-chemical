package com.chemical.neoforge;

import com.mojang.brigadier.Command;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;

/** V20 P1 commands and data loading. */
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
                .then(Commands.literal("neo")
                        .then(Commands.literal("status").executes(ctx ->
                        {
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    NeoReactorBlockEntity.lastStatus() + " | data="
                                            + NeoData.substances().size() + "sub/"
                                            + NeoData.reactions().size() + "rxn"), false);
                            return Command.SINGLE_SUCCESS;
                        }))));
    }
}
