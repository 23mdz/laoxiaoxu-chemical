package com.chemical.client;

import com.chemical.ChemicalMod;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * Client-only connection lifecycle for the guide progress mirror (ADR-001 D6).
 *
 * <p>Login records whether the peer advertises the optional guide channel and
 * whether its protocol version matches; logout drops the mirror and pending
 * work so a later single-player/legacy session uses the local store again.
 * The event only carries a {@link net.minecraft.network.Connection}, so the
 * channel capability can be read without touching client HUD state.</p>
 */
@Mod.EventBusSubscriber(modid = ChemicalMod.MODID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class GuideClientEvents
{
    private GuideClientEvents()
    {
    }

    @SubscribeEvent
    public static void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event)
    {
        GuideClientSync.onLogin(event.getConnection());
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event)
    {
        GuideClientSync.onDisconnect();
    }
}
