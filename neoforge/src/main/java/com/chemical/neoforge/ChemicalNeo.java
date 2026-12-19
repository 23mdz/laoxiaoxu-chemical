package com.chemical.neoforge;

import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import org.slf4j.Logger;

/**
 * V20 NeoForge 1.21.1 base entry point.
 *
 * <p>Deliberately isolated from the 1.20.1 Forge source tree. P0 only loads the
 * mod and registers a small set of content; later phases port the chemistry
 * engine and devices.</p>
 */
@Mod(ChemicalNeo.MOD_ID)
public final class ChemicalNeo
{
    public static final String MOD_ID = "chemical";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ChemicalNeo(IEventBus modEventBus, ModContainer modContainer)
    {
        NeoContent.register(modEventBus);
        // P4f: register the built-in example extension of the public API so the
        // pure-Java SPI is live in the mod runtime, not just in tests.
        NeoApiExample.ensureRegistered();
        LOGGER.info(NeoApiExample.startupLine());
        LOGGER.info("Chemical NeoForge 1.21.1 base (V20 P4h2) loaded");
    }
}
