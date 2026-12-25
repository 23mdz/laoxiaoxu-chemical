package com.chemical.testindustry.client;

import com.chemical.testindustry.TestIndustryIds;
import com.chemical.testindustry.TestIndustryRegistries;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** Client-only registration of the addon's menu screens. */
@Mod.EventBusSubscriber(modid = TestIndustryIds.MOD_ID,
        bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetup
{
    private ClientSetup()
    {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event)
    {
        event.enqueueWork(() ->
        {
            MenuScreens.register(TestIndustryRegistries.RETORT_MENU.get(),
                    RetortScreen::new);
            MenuScreens.register(TestIndustryRegistries.EXAMPLE_DEVICE_MENU.get(),
                    WorldDeviceExampleScreen::new);
        });
    }
}
