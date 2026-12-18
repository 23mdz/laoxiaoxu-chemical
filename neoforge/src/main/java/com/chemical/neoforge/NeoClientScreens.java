package com.chemical.neoforge;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;

/**
 * V20 P2c client-only screen registration. Loaded only on the client dist;
 * the dedicated server never references the screen classes.
 */
@EventBusSubscriber(modid = ChemicalNeo.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class NeoClientScreens
{
    private NeoClientScreens()
    {
    }

    @SubscribeEvent
    public static void registerScreens(RegisterMenuScreensEvent event)
    {
        event.register(NeoContent.REACTOR_MENU.get(), NeoReactorScreen::new);
        event.register(NeoContent.STORAGE_TANK_MENU.get(), NeoStorageTankScreen::new);
    }
}
