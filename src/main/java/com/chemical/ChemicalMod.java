package com.chemical;

import com.mojang.logging.LogUtils;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

/**
 * Chemical — mod entry point.
 *
 * <p>This is the clean skeleton produced by the Forge 1.20.1 MDK. Add registries
 * (DeferredRegister) and event listeners here as the mod grows.</p>
 */
@Mod(ChemicalMod.MODID)
public class ChemicalMod
{
    public static final String MODID = "chemical";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ChemicalMod(FMLJavaModLoadingContext context)
    {
        IEventBus modEventBus = context.getModEventBus();

        // Register the mod class itself on the main (game) event bus.
        MinecraftForge.EVENT_BUS.register(this);

        LOGGER.info("Chemical loaded (Minecraft 1.20.1 / Forge)");
    }
}
