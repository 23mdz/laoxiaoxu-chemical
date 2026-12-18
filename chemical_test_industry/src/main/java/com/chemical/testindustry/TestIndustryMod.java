package com.chemical.testindustry;

import com.mojang.logging.LogUtils;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

/**
 * Mod entry point of the independent V17 test addon.
 *
 * <p>The mod registers its Forge objects on the mod event bus and its
 * Chemical public-API contributions in common setup. It never touches a
 * Chemical internal class.</p>
 */
@Mod(TestIndustryIds.MOD_ID)
public final class TestIndustryMod
{
    private static final Logger LOGGER = LogUtils.getLogger();

    public TestIndustryMod()
    {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        TestIndustryRegistries.register(modBus);
        modBus.addListener(TestIndustryMod::onCommonSetup);
    }

    private static void onCommonSetup(FMLCommonSetupEvent event)
    {
        TestIndustryContent.Registration registration = TestIndustryContent.ensureRegistered();
        for (String warning : registration.warnings()) LOGGER.warn("[chemical_test_industry] {}", warning);
        LOGGER.info("[chemical_test_industry] registered {} substance, {} device, {} solver, {} models, "
                        + "chemical base extended: {}, property provider: {}",
                registration.substanceId(), registration.deviceId(), registration.solverId(),
                registration.modelIds().size(), registration.chemicalBaseExtended(),
                registration.propertyProviderPresent());
        TestIndustrySmoke.afterRegistration(registration);
    }

    /** Logger of the addon. */
    public static Logger logger()
    {
        return LOGGER;
    }
}
