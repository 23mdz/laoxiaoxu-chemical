package com.chemical;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.apparatus.ApparatusType;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.item.GlasswareItem;
import com.mojang.logging.LogUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import org.slf4j.Logger;

/**
 * Chemical — Create-style laboratory glassware and chemistry mod for
 * Minecraft 1.20.1 / Forge. Substances and apparatus are data-driven so
 * other mods and data packs can extend, replace or remove anything.
 */
@Mod(ChemicalMod.MODID)
public class ChemicalMod
{
    public static final String MODID = "chemical";
    public static final Logger LOGGER = LogUtils.getLogger();

    public ChemicalMod(FMLJavaModLoadingContext context)
    {
        IEventBus bus = context.getModEventBus();

        SubstanceManager.loadBuiltin();
        ApparatusRegistry.loadBuiltin();
        com.chemical.reaction.ReactionRegistry.loadBuiltin();

        for (ApparatusType t : ApparatusRegistry.sorted())
            ChemicalRegistries.registerGlassware(t);

        registerCreativeTab();

        ChemicalRegistries.ITEMS.register(bus);
        ChemicalRegistries.BLOCKS.register(bus);
        ChemicalRegistries.TABS.register(bus);

        LOGGER.info("Chemical ready: {} substances, {} apparatus pieces",
                SubstanceManager.all().size(), ApparatusRegistry.all().size());
    }

    private void registerCreativeTab()
    {
        ChemicalRegistries.TABS.register("main", () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.chemical"))
                .icon(() ->
                {
                    if (ChemicalRegistries.GLASSWARE.containsKey("reagent_bottle"))
                        return GlasswareItem.createStack("reagent_bottle", 500);
                    return new ItemStack(Items.GLASS_BOTTLE);
                })
                .displayItems((params, output) ->
                {
                    for (ApparatusType t : ApparatusRegistry.sorted())
                    {
                        if (!ChemicalRegistries.GLASSWARE.containsKey(t.id())) continue;
                        for (int cap : t.allCapacities())
                            output.accept(GlasswareItem.createStack(t.id(), cap));
                    }
                })
                .build());
    }
}
