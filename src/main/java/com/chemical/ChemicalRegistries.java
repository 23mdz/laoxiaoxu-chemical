package com.chemical;

import com.chemical.apparatus.ApparatusType;
import com.chemical.item.GlasswareItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * Public registry handles. Other mods can grab items/blocks/tabs from here
 * and register their own apparatus through {@code ApparatusRegistry} /
 * {@code SubstanceManager} plus a normal {@link DeferredRegister}.
 */
public final class ChemicalRegistries
{
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.ITEMS, ChemicalMod.MODID);
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.BLOCKS, ChemicalMod.MODID);
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ChemicalMod.MODID);

    /** Apparatus id -> glassware item. */
    public static final Map<String, RegistryObject<Item>> GLASSWARE = new LinkedHashMap<>();

    private ChemicalRegistries()
    {
    }

    public static RegistryObject<Item> registerGlassware(ApparatusType t)
    {
        RegistryObject<Item> ro = ITEMS.register(t.id(), () -> new GlasswareItem(t.id()));
        GLASSWARE.put(t.id(), ro);
        return ro;
    }

    /** Simple block + block item helper. */
    public static RegistryObject<Block> registerBlockWithItem(String id, Supplier<Block> block)
    {
        RegistryObject<Block> ro = BLOCKS.register(id, block);
        ITEMS.register(id, () -> new BlockItem(ro.get(), new Item.Properties()));
        return ro;
    }
}
