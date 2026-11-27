package com.chemical;

import com.chemical.apparatus.ApparatusType;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.item.GlasswareItem;
import com.chemical.item.VesselItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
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
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.BLOCK_ENTITY_TYPES, ChemicalMod.MODID);
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ChemicalMod.MODID);
    public static final DeferredRegister<net.minecraft.world.inventory.MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, ChemicalMod.MODID);

    /** Formula dispenser menu; assigned during mod construction. */
    public static net.minecraftforge.registries.RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.FormulaMenu>> FORMULA_MENU;

    /** Apparatus id -> handheld glassware item (non-placeable). */
    public static final Map<String, RegistryObject<Item>> GLASSWARE = new LinkedHashMap<>();
    /** Apparatus id -> placeable vessel item (block item). */
    public static final Map<String, RegistryObject<Item>> VESSEL_ITEMS = new LinkedHashMap<>();
    /** Apparatus id -> vessel block. */
    public static final Map<String, RegistryObject<Block>> VESSEL_BLOCKS = new LinkedHashMap<>();

    /** Vessel block entity type; assigned during mod construction. */
    public static RegistryObject<BlockEntityType<VesselBlockEntity>> VESSEL_BLOCK_ENTITY;

    private ChemicalRegistries()
    {
    }

    /**
     * Registers one apparatus piece. PLACEABLE pieces become {@code VesselBlock}s,
     * MANTLE/STIRRER become machine blocks, everything else is handheld glassware.
     */
    public static void registerApparatus(ApparatusType t)
    {
        if (t.hasFlag("PLACEABLE"))
        {
            RegistryObject<Block> block = BLOCKS.register(t.id(),
                    () -> new com.chemical.block.VesselBlock(net.minecraft.world.level.block.Block.Properties.of()
                            .strength(0.6f)
                            .sound(net.minecraft.world.level.block.SoundType.GLASS)
                            .noOcclusion()));
            VESSEL_BLOCKS.put(t.id(), block);
            VESSEL_ITEMS.put(t.id(), ITEMS.register(t.id(), () -> new VesselItem(block.get(), t.id())));
        }
        else if (t.hasFlag("MANTLE"))
        {
            registerBlockWithItem(t.id(), () -> new com.chemical.block.HeatingMantleBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.STONE).noOcclusion()));
        }
        else if (t.hasFlag("STIRRER"))
        {
            registerBlockWithItem(t.id(), () -> new com.chemical.block.MagneticStirrerBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.STONE).noOcclusion()));
        }
        else
        {
            RegistryObject<Item> ro = ITEMS.register(t.id(), () -> new GlasswareItem(t.id()));
            GLASSWARE.put(t.id(), ro);
        }
    }

    /** Simple block + block item helper. */
    public static RegistryObject<Block> registerBlockWithItem(String id, Supplier<Block> block)
    {
        RegistryObject<Block> ro = BLOCKS.register(id, block);
        ITEMS.register(id, () -> new BlockItem(ro.get(), new Item.Properties()));
        return ro;
    }

    /** Look up the item for an apparatus id regardless of kind. */
    public static Item apparatusItem(String apparatusId)
    {
        RegistryObject<Item> ro = GLASSWARE.get(apparatusId);
        if (ro == null) ro = VESSEL_ITEMS.get(apparatusId);
        return ro != null && ro.isPresent() ? ro.get() : null;
    }
}
