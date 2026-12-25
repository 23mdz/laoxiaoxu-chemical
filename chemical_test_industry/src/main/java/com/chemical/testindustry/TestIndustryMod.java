package com.chemical.testindustry;

import com.chemical.testindustry.world.WorldDeviceExample;
import com.chemical.world.api.WorldDeviceRegistry;
import com.mojang.logging.LogUtils;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLLoadCompleteEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

import java.util.Optional;

/**
 * Mod entry point of the independent V17 test addon.
 *
 * <p>The mod registers its Forge objects on the mod event bus and its
 * Chemical public-API contributions in common setup. It never touches a
 * Chemical internal class. The world-device descriptor is declared during mod
 * construction, before Forge runs any common setup, so the platform binding
 * phase in Chemical's common setup can see it; binding itself stays owned by
 * the platform.</p>
 */
@Mod(TestIndustryIds.MOD_ID)
public final class TestIndustryMod
{
    private static final Logger LOGGER = LogUtils.getLogger();

    public TestIndustryMod()
    {
        IEventBus modBus = FMLJavaModLoadingContext.get().getModEventBus();
        TestIndustryRegistries.register(modBus);
        // P4b-2b declaration phase: the descriptor is built from the addon's own
        // RegistryObjects; the platform never registers or claims them.
        WorldDeviceExample.declare();
        modBus.addListener(TestIndustryMod::onCommonSetup);
        modBus.addListener(TestIndustryMod::onLoadComplete);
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

    private static void onLoadComplete(FMLLoadCompleteEvent event)
    {
        Optional<WorldDeviceRegistry.Entry> binding = WorldDeviceExample.binding();
        if (binding.isPresent() && binding.get().bound())
        {
            LOGGER.info("[chemical_test_industry] world device {} bound (owner={}, protocol={})",
                    binding.get().id(), binding.get().device().owner(),
                    binding.get().device().protocolVersion());
        }
        else
        {
            LOGGER.warn("[chemical_test_industry] world device {} not bound: {}",
                    WorldDeviceExample.deviceId(),
                    binding.map(entry -> entry.state() + " " + entry.failure() + " "
                            + entry.failureMessage()).orElse("not declared"));
        }
    }

    /** Logger of the addon. */
    public static Logger logger()
    {
        return LOGGER;
    }
}
