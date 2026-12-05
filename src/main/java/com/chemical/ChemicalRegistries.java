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


    /** Apparatus id -> handheld glassware item (non-placeable). */
    public static final Map<String, RegistryObject<Item>> GLASSWARE = new LinkedHashMap<>();
    /** Apparatus id -> placeable vessel item (block item). */
    public static final Map<String, RegistryObject<Item>> VESSEL_ITEMS = new LinkedHashMap<>();
    /** Apparatus id -> vessel block. */
    public static final Map<String, RegistryObject<Block>> VESSEL_BLOCKS = new LinkedHashMap<>();
    /** One block/item pair for apparatus defined at runtime (data packs). */
    public static RegistryObject<Block> GENERIC_APPARATUS_BLOCK;
    public static RegistryObject<Item> GENERIC_APPARATUS_ITEM;

    /** Apparatus id -> plain machine/pipe block items (PIPE/PUMP/MANTLE/STIRRER). */
    public static final Map<String, RegistryObject<Item>> BLOCK_APPARATUS_ITEMS = new LinkedHashMap<>();
    /** Heating mantle / magnetic stirrer blocks (one shared settings BE). */
    public static final java.util.List<RegistryObject<Block>> MACHINE_BLOCKS = new java.util.ArrayList<>();
    /** Settings menu of the bench machines. */
    public static net.minecraftforge.registries.RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.MachineSettingsMenu>> MACHINE_SETTINGS_MENU;
    /** Read-only reactor status menu. */
    public static net.minecraftforge.registries.RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.ReactorMenu>> REACTOR_MENU;
    /** Status dashboard of instruments (jacket / pump). */
    public static net.minecraftforge.registries.RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.StatusMenu>> STATUS_MENU;
    /** Amount chooser for pouring a held container into a vessel. */
    public static net.minecraftforge.registries.RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.PourMenu>> POUR_MENU;
    /** Pump block positions for the block entity type. */
    public static final java.util.List<RegistryObject<Block>> PUMP_BLOCKS = new java.util.ArrayList<>();
    /** Pipe blocks (one block entity type for all of them). */
    public static final java.util.List<RegistryObject<Block>> PIPE_BLOCKS = new java.util.ArrayList<>();

    /** Vessel block entity type; assigned during mod construction. */
    public static RegistryObject<BlockEntityType<VesselBlockEntity>> VESSEL_BLOCK_ENTITY;
    /** Settings block entity of the mantle / stirring hotplate. */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.MachineSettingsBlockEntity>> MACHINE_SETTINGS_BLOCK_ENTITY;
    /** Pump block entity type; assigned during mod construction. */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.PumpBlockEntity>> PUMP_BLOCK_ENTITY;
    /** Compressor block entity type; assigned during mod construction. */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.CompressorBlockEntity>> COMPRESSOR_BLOCK_ENTITY;
    /** Pipe block entity type; assigned during mod construction. */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.PipeBlockEntity>> PIPE_BLOCK_ENTITY;
    /** Cooling jacket block/item/entity (stage P0). */
    public static RegistryObject<Block> COOLING_JACKET_BLOCK;
    public static RegistryObject<Item> COOLING_JACKET_ITEM;
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.CoolingJacketBlockEntity>> COOLING_JACKET_BLOCK_ENTITY;
    /** Config wand item (stage P0). */
    public static RegistryObject<Item> CONFIG_WAND_ITEM;
    /** Ponder-style tutorial book (stage P2-F). */
    public static RegistryObject<Item> LAB_MANUAL_ITEM;
    /** P3.4-C survival item cured from ethyl acetate and used by the advanced apparatus recipes. */
    public static RegistryObject<Item> PROTECTIVE_COATING_ITEM;
    /** Compressor blocks. */
    public static final java.util.List<RegistryObject<Block>> COMPRESSOR_BLOCKS = new java.util.ArrayList<>();
    /** P3.4 continuous process blocks (CSTR / flash / HX / tank / heater). */
    public static final java.util.List<RegistryObject<Block>> PROCESS_BLOCKS = new java.util.ArrayList<>();
    /** Continuous process items by block id. */
    public static final Map<String, RegistryObject<Item>> PROCESS_ITEMS = new LinkedHashMap<>();
    /** One block entity type for all continuous process blocks. */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.ContinuousProcessBlockEntity>>
            CONTINUOUS_PROCESS_BLOCK_ENTITY;
    /** Parameter/diagnostics menu of the continuous process blocks. */
    public static RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.ProcessMenu>> PROCESS_MENU;

    private ChemicalRegistries()
    {
    }

    /**
     * Registers one apparatus piece:
     * <ul>
     *   <li>PLACEABLE with capacity &gt; 0 -&gt; {@code VesselBlock} + block item</li>
     *   <li>PLACEABLE with capacity 0 -&gt; plain decorative block (no container)</li>
     *   <li>MANTLE/STIRRER/PIPE/PUMP -&gt; machine blocks</li>
     *   <li>anything else -&gt; handheld glassware item</li>
     * </ul>
     */
    public static void registerApparatus(ApparatusType t)
    {
        if (t.hasFlag("PLACEABLE") && t.defaultCapacity() <= 0)
        {
            net.minecraft.world.level.block.Block.Properties props =
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(0.6f)
                            .sound(net.minecraft.world.level.block.SoundType.STONE)
                            .noOcclusion();
            RegistryObject<Item> item = "balance".equals(t.id())
                    ? registerBlockWithItem(t.id(), () -> new com.chemical.block.BalanceBlock(props))
                    : registerBlockWithItem(t.id(),
                            () -> new com.chemical.block.DecorativeApparatusBlock(props));
            BLOCK_APPARATUS_ITEMS.put(t.id(), item);
        }
        else if (t.hasFlag("PLACEABLE"))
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
            RegistryObject<Block> block = BLOCKS.register(t.id(), () -> new com.chemical.block.HeatingMantleBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.STONE).noOcclusion()));
            MACHINE_BLOCKS.add(block);
            BLOCK_APPARATUS_ITEMS.put(t.id(), ITEMS.register(t.id(),
                    () -> new BlockItem(block.get(), new Item.Properties())));
        }
        else if (t.hasFlag("STIRRER"))
        {
            RegistryObject<Block> block = BLOCKS.register(t.id(), () -> new com.chemical.block.MagneticStirrerBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.STONE).noOcclusion()));
            MACHINE_BLOCKS.add(block);
            BLOCK_APPARATUS_ITEMS.put(t.id(), ITEMS.register(t.id(),
                    () -> new BlockItem(block.get(), new Item.Properties())));
        }
        else if (t.hasFlag("COMPRESSOR"))
        {
            RegistryObject<Block> block = BLOCKS.register(t.id(), () -> new com.chemical.block.CompressorBlock(
                    net.minecraft.world.level.block.Block.Properties.of()
                            .strength(2f).sound(net.minecraft.world.level.block.SoundType.METAL).noOcclusion()));
            COMPRESSOR_BLOCKS.add(block);
            BLOCK_APPARATUS_ITEMS.put(t.id(), ITEMS.register(t.id(),
                    () -> new BlockItem(block.get(), new Item.Properties())));
        }
        else if (t.hasFlag("PIPE"))
        {
            RegistryObject<Block> block = BLOCKS.register(t.id(), com.chemical.block.PipeBlock::new);
            PIPE_BLOCKS.add(block);
            RegistryObject<Item> item = ITEMS.register(t.id(),
                    () -> new BlockItem(block.get(), new Item.Properties()));
            BLOCK_APPARATUS_ITEMS.put(t.id(), item);
        }
        else if (t.hasFlag("PUMP"))
        {
            RegistryObject<Block> block = BLOCKS.register(t.id(), com.chemical.block.PumpBlock::new);
            PUMP_BLOCKS.add(block);
            BLOCK_APPARATUS_ITEMS.put(t.id(), ITEMS.register(t.id(), () -> new BlockItem(block.get(), new Item.Properties())));
        }
        else
        {
            RegistryObject<Item> ro = ITEMS.register(t.id(), () -> new GlasswareItem(t.id()));
            GLASSWARE.put(t.id(), ro);
        }
    }

    /** Simple block + block item helper. */
    /** Registers the P0 machines/additions that are not apparatus-defined. */
    public static void registerMachines()
    {
        COOLING_JACKET_BLOCK = BLOCKS.register("cooling_jacket", com.chemical.block.CoolingJacketBlock::new);
        COOLING_JACKET_ITEM = ITEMS.register("cooling_jacket",
                () -> new net.minecraft.world.item.BlockItem(COOLING_JACKET_BLOCK.get(),
                        new net.minecraft.world.item.Item.Properties()));
        CONFIG_WAND_ITEM = ITEMS.register("config_wand",
                () -> new com.chemical.item.ConfigWandItem(new net.minecraft.world.item.Item.Properties()
                        .stacksTo(1)));
        LAB_MANUAL_ITEM = ITEMS.register("lab_manual",
                () -> new com.chemical.item.LabManualItem(new net.minecraft.world.item.Item.Properties()
                        .stacksTo(1)));
        // P3.4-C: survival use of the ethyl-acetate production line. The recipe
        // matches a chemical container holding >= 10 g ethyl acetate (custom
        // ingredient serializer registered alongside the item).
        PROTECTIVE_COATING_ITEM = ITEMS.register("protective_coating",
                () -> new net.minecraft.world.item.Item(new net.minecraft.world.item.Item.Properties()));
        com.chemical.item.SubstanceIngredient.registerSerializer();
    }

    public static RegistryObject<Item> registerBlockWithItem(String id, Supplier<Block> block)
    {
        RegistryObject<Block> ro = BLOCKS.register(id, block);
        return ITEMS.register(id, () -> new BlockItem(ro.get(), new Item.Properties()));
    }

    /** Registers the five P3.4 continuous process blocks, their items and the P3.5 devices. */
    public static void registerContinuousProcess()
    {
        for (com.chemical.blockentity.ContinuousProcessBlockEntity.Kind kind
                : com.chemical.blockentity.ContinuousProcessBlockEntity.Kind.values())
        {
            String id = kind.blockId();
            RegistryObject<Block> block = BLOCKS.register(id, () -> switch (kind)
            {
                case DISTILLATION -> new com.chemical.block.DistillationColumnBlock(kind);
                default -> kind.directional()
                        ? new com.chemical.block.P35ProcessBlock(kind)
                        : new com.chemical.block.ContinuousProcessBlock(kind);
            });
            PROCESS_BLOCKS.add(block);
            PROCESS_ITEMS.put(id, ITEMS.register(id,
                    () -> new BlockItem(block.get(), new Item.Properties())));
        }
    }

    /** Look up the item for an apparatus id regardless of kind. */
    /** Registers the single generic apparatus block + item (once, at startup). */
    public static void registerGenericApparatus()
    {
        if (GENERIC_APPARATUS_BLOCK != null) return;
        GENERIC_APPARATUS_BLOCK = BLOCKS.register("apparatus",
                () -> new com.chemical.block.GenericApparatusBlock(
                        net.minecraft.world.level.block.Block.Properties.of()
                                .strength(0.6f)
                                .sound(net.minecraft.world.level.block.SoundType.GLASS)
                                .noOcclusion()));
        GENERIC_APPARATUS_ITEM = ITEMS.register("apparatus",
                () -> new com.chemical.item.GenericApparatusItem(GENERIC_APPARATUS_BLOCK.get()));
    }

    /** True when an apparatus can use the generic block/item path. */
    public static boolean usesGenericBlock(com.chemical.apparatus.ApparatusType type)
    {
        return type.hasFlag("PLACEABLE") && type.defaultCapacity() > 0
                && !type.hasFlag("MANTLE") && !type.hasFlag("STIRRER")
                && !type.hasFlag("PUMP") && !type.hasFlag("PIPE") && !type.hasFlag("COMPRESSOR");
    }

    /** Item stack for an apparatus: per-id item when registered, generic otherwise. */
    public static net.minecraft.world.item.ItemStack apparatusStack(String apparatusId, int capacity)
    {
        Item item = apparatusItem(apparatusId);
        if (item == null) return net.minecraft.world.item.ItemStack.EMPTY;
        if (item instanceof com.chemical.item.GenericApparatusItem)
            return com.chemical.item.GenericApparatusItem.createStack(apparatusId, capacity);
        return com.chemical.util.ContainerItemBehavior.makeStack(apparatusId, capacity);
    }

    public static Item apparatusItem(String apparatusId)
    {
        RegistryObject<Item> ro = GLASSWARE.get(apparatusId);
        if (ro == null) ro = VESSEL_ITEMS.get(apparatusId);
        if (ro == null)
        {
            var type = com.chemical.apparatus.ApparatusRegistry.get(apparatusId);
            if (type.isPresent() && GENERIC_APPARATUS_ITEM != null && usesGenericBlock(type.get()))
                return GENERIC_APPARATUS_ITEM.get();
        }
        if (ro == null) ro = BLOCK_APPARATUS_ITEMS.get(apparatusId);
        return ro != null && ro.isPresent() ? ro.get() : null;
    }
}
