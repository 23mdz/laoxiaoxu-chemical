package com.chemical;

import com.chemical.apparatus.ApparatusType;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.item.GlasswareItem;
import com.chemical.item.VesselItem;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvent;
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
    /** P3.4: thrown reagent bottle projectile. */
    public static final DeferredRegister<net.minecraft.world.entity.EntityType<?>> ENTITIES =
            DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, ChemicalMod.MODID);
    public static final DeferredRegister<CreativeModeTab> TABS =
            DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ChemicalMod.MODID);
    public static final DeferredRegister<net.minecraft.world.inventory.MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.MENU_TYPES, ChemicalMod.MODID);
    /** P3.7: placement modifier whose count comes from the common config. */
    public static final DeferredRegister<net.minecraft.world.level.levelgen.placement.PlacementModifierType<?>>
            PLACEMENT_MODIFIER_TYPES = DeferredRegister.create(Registries.PLACEMENT_MODIFIER_TYPE,
                    ChemicalMod.MODID);
    /**
     * V10.7 audible feedback: the three sound events the block entities and the
     * leak path play. Variable-range events use the vanilla fallback range, so
     * no attenuation distance has to be declared in sounds.json.
     */
    public static final DeferredRegister<SoundEvent> SOUND_EVENTS =
            DeferredRegister.create(ForgeRegistries.SOUND_EVENTS, ChemicalMod.MODID);

    /** V10.7: a running pump (5 s cadence). */
    public static final RegistryObject<SoundEvent> PUMP_RUNNING =
            SOUND_EVENTS.register("pump_running", () -> variableRangeSound("pump_running"));
    /** V10.7: a vessel at or above the boiling point (5 s cadence). */
    public static final RegistryObject<SoundEvent> BOILING =
            SOUND_EVENTS.register("boiling", () -> variableRangeSound("boiling"));
    /** V10.7: gas escaping into the world (throttled leak path). */
    public static final RegistryObject<SoundEvent> LEAK_HISS =
            SOUND_EVENTS.register("leak_hiss", () -> variableRangeSound("leak_hiss"));

    private static SoundEvent variableRangeSound(String id)
    {
        return SoundEvent.createVariableRangeEvent(new ResourceLocation(ChemicalMod.MODID, id));
    }


    /** Apparatus id -> handheld glassware item (non-placeable). */
    public static final Map<String, RegistryObject<Item>> GLASSWARE = new LinkedHashMap<>();
    /** Apparatus id -> placeable vessel item (block item). */
    public static final Map<String, RegistryObject<Item>> VESSEL_ITEMS = new LinkedHashMap<>();
    /** Apparatus id -> vessel block. */
    public static final Map<String, RegistryObject<Block>> VESSEL_BLOCKS = new LinkedHashMap<>();
    /** One block/item pair for apparatus defined at runtime (data packs). */
    public static RegistryObject<Block> GENERIC_APPARATUS_BLOCK;
    public static RegistryObject<Item> GENERIC_APPARATUS_ITEM;
    /** P4.1 balance block; its reading block entity type follows below. */
    public static RegistryObject<Block> BALANCE_BLOCK;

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
    /** Right-click variant chooser of a family apparatus item. */
    public static net.minecraftforge.registries.RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.VariantMenu>> VARIANT_MENU;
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
    /** P4.1 balance reading block entity type; assigned during mod construction. */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.BalanceBlockEntity>> BALANCE_BLOCK_ENTITY;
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
    /** V7.5 solid compactor machine block / item / block entity. */
    public static RegistryObject<Block> COMPACTOR_BLOCK;
    public static RegistryObject<Item> COMPACTOR_ITEM;
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.CompactorBlockEntity>>
            COMPACTOR_BLOCK_ENTITY;
    /** V7.5 compressed block produced by the compactor. */
    public static RegistryObject<Block> COMPRESSED_BLOCK;
    public static RegistryObject<Item> COMPRESSED_BLOCK_ITEM;
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.CompressedBlockEntity>>
            COMPRESSED_BLOCK_ENTITY;
    /** V7.6b placeable gas tank block / item / block entity. */
    public static RegistryObject<Block> GAS_TANK_BLOCK;
    public static RegistryObject<Item> GAS_TANK_ITEM;
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.GasTankBlockEntity>>
            GAS_TANK_BLOCK_ENTITY;
    /** P3.4 continuous process blocks (CSTR / flash / HX / tank / heater). */
    public static final java.util.List<RegistryObject<Block>> PROCESS_BLOCKS = new java.util.ArrayList<>();
    /** Continuous process items by block id. */
    public static final Map<String, RegistryObject<Item>> PROCESS_ITEMS = new LinkedHashMap<>();
    /** One block entity type for all continuous process blocks. */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.ContinuousProcessBlockEntity>>
            CONTINUOUS_PROCESS_BLOCK_ENTITY;
    /** Parameter/diagnostics menu of the continuous process blocks. */
    public static RegistryObject<net.minecraft.world.inventory.MenuType<com.chemical.menu.ProcessMenu>> PROCESS_MENU;

    // ------------------------------------------------- P3.7 world resources ----
    /** Salt (halite) ore block generated in overworld stone. */
    public static RegistryObject<Block> SALT_ORE_BLOCK;
    /** Limestone block generated as large overworld veins. */
    public static RegistryObject<Block> LIMESTONE_BLOCK;
    /** Sulfur ore block generated deep in the overworld. */
    public static RegistryObject<Block> SULFUR_ORE_BLOCK;
    /** Peat lens block generated in the upper soil of wet biomes. */
    public static RegistryObject<Block> PEAT_BLOCK;
    /** Raw / refined material items (block items included), in creative order. */
    public static final java.util.List<RegistryObject<Item>> RESOURCE_ITEMS = new java.util.ArrayList<>();
    /** Material item handles (null-safe convenience for recipes / tests / docs). */
    public static RegistryObject<Item> ROCK_SALT_ITEM;
    public static RegistryObject<Item> SALT_ITEM;
    public static RegistryObject<Item> SULFUR_ITEM;
    public static RegistryObject<Item> PEAT_ITEM;
    public static RegistryObject<Item> STRAW_ITEM;
    public static RegistryObject<Item> BIOMASS_ITEM;
    /** {@code chemical:resource_density} placement modifier. */
    public static RegistryObject<net.minecraft.world.level.levelgen.placement.PlacementModifierType<
            com.chemical.block.ResourceDensityPlacement>> RESOURCE_DENSITY;

    // ------------------------------------------------------- P3.7 polymer products ----
    /** Polymer product items in creative order (block item included). */
    public static final java.util.List<RegistryObject<Item>> POLYMER_ITEMS = new java.util.ArrayList<>();
    /** Polymer insulation block (building material made from sheet + adhesive). */
    public static RegistryObject<Block> POLYMER_INSULATION_BLOCK;

    // ---------------------------------------------------- P5.1/P5.2 products ----
    /** Product items with a world effect (fertilizer, dynamite, medication), in creative order. */
    public static final java.util.List<RegistryObject<Item>> PRODUCT_ITEMS = new java.util.ArrayList<>();
    /** P5.1 ammonium nitrate fertilizer (3x3 bone-meal growth). */
    public static RegistryObject<Item> AMMONIUM_NITRATE_FERTILIZER_ITEM;
    /** P5.2 dynamite (40-tick fuse, ExplosionSafety blast). */
    public static RegistryObject<Item> DYNAMITE_ITEM;
    /** V1.3a medication (right-click dose, NBT drug_id/mass_g/dose). */
    public static RegistryObject<Item> MEDICATION_ITEM;

    // ------------------------------------------------- P3.4-P3.7 hazard puddles ----
    /** Spilled acid / flammable / toxic puddle block (P3.5). */
    public static RegistryObject<Block> PUDDLE_BLOCK;
    /** Puddle block item (creative / model audit; the block itself drops nothing). */
    public static RegistryObject<Item> PUDDLE_ITEM;
    /** P3.4 throwable reagent bottle projectile. */
    public static RegistryObject<net.minecraft.world.entity.EntityType<
            com.chemical.entity.ThrowableVessel>> THROWABLE_VESSEL;

    // ------------------------------------------------------- P3.8 process controller ----
    /** PID process controller block + item. */
    public static RegistryObject<Block> CONTROLLER_BLOCK;
    public static RegistryObject<Item> CONTROLLER_ITEM;
    /** Controller block entity (block, PID state and trend history). */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.ControllerBlockEntity>>
            CONTROLLER_BLOCK_ENTITY;
    /** Controller parameter/trend menu. */
    public static RegistryObject<net.minecraft.world.inventory.MenuType<
            com.chemical.menu.ControllerMenu>> CONTROLLER_MENU;

    // ------------------------------------------------------- V9-a multiblock ----
    /** Multiblock controller block + item (not the PID controller above). */
    public static RegistryObject<Block> MULTIBLOCK_CONTROLLER_BLOCK;
    public static RegistryObject<Item> MULTIBLOCK_CONTROLLER_ITEM;
    /** Multiblock controller block entity type (its own type, not the continuous-process type). */
    public static RegistryObject<BlockEntityType<com.chemical.blockentity.MultiblockControllerBlockEntity>>
            MULTIBLOCK_CONTROLLER_BLOCK_ENTITY;
    /** V9-a.1 multiblock controller menu (assemble / pattern select / diagnostics). */
    public static RegistryObject<net.minecraft.world.inventory.MenuType<
            com.chemical.menu.MultiblockMenu>> MULTIBLOCK_MENU;

    // ------------------------------------------------------- P2.5 blast residue ----
    /** Breakable scorched stone left by an accident blast. */
    public static RegistryObject<Block> SCORCHED_STONE_BLOCK;
    /** Block item of the scorched stone (creative tab / drops). */
    public static RegistryObject<Item> SCORCHED_STONE_ITEM;

    // ------------------------------------------------------- P2.8 incident report ----
    /** Accident report dropped at a blast centre, carrying the pre-blast vessel state. */
    public static RegistryObject<Item> INCIDENT_REPORT_ITEM;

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
            RegistryObject<Item> item;
            if ("balance".equals(t.id()))
            {
                // P4.1: the balance owns a reading block entity, so the block is
                // registered separately and kept in BALANCE_BLOCK for the block
                // entity type registration in ChemicalMod.
                BALANCE_BLOCK = BLOCKS.register(t.id(),
                        () -> new com.chemical.block.BalanceBlock(props));
                item = ITEMS.register(t.id(),
                        () -> new BlockItem(BALANCE_BLOCK.get(), new Item.Properties()));
            }
            else
            {
                item = registerBlockWithItem(t.id(),
                        () -> new com.chemical.block.DecorativeApparatusBlock(props));
            }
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
            // P3.4: a full reagent bottle can be thrown at a target; the other
            // vessel blocks keep the plain placeable block item.
            VESSEL_ITEMS.put(t.id(), ITEMS.register(t.id(), () -> "reagent_bottle".equals(t.id())
                    ? new com.chemical.entity.ThrowableVesselItem(block.get(), t.id())
                    : new VesselItem(block.get(), t.id())));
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
        // P2.8: one unique document per accident, never merged, so each report
        // keeps its own NBT payload.
        INCIDENT_REPORT_ITEM = ITEMS.register("incident_report",
                () -> new com.chemical.item.IncidentReportItem(
                        new net.minecraft.world.item.Item.Properties().stacksTo(1)));
        // V7.5: solid compactor and the compressed block it produces. Both block
        // entities have no ticker; a press is one right-click and the product is
        // an ordinary building block with its batch stored in NBT.
        COMPACTOR_BLOCK = BLOCKS.register(com.chemical.block.CompactorBlock.ID,
                () -> new com.chemical.block.CompactorBlock(Block.Properties.of()
                        .strength(2.0f).sound(net.minecraft.world.level.block.SoundType.METAL)
                        .noOcclusion()));
        COMPACTOR_ITEM = ITEMS.register(com.chemical.block.CompactorBlock.ID,
                () -> new BlockItem(COMPACTOR_BLOCK.get(), new Item.Properties()));
        COMPACTOR_BLOCK_ENTITY = BLOCK_ENTITIES.register(com.chemical.block.CompactorBlock.ID,
                () -> BlockEntityType.Builder.of(
                        com.chemical.blockentity.CompactorBlockEntity::new,
                        COMPACTOR_BLOCK.get()).build(null));
        COMPRESSED_BLOCK = BLOCKS.register(com.chemical.block.CompressedBlock.ID,
                () -> new com.chemical.block.CompressedBlock(Block.Properties.of()
                        .strength(1.5f).sound(net.minecraft.world.level.block.SoundType.STONE)));
        COMPRESSED_BLOCK_ITEM = ITEMS.register(com.chemical.block.CompressedBlock.ID,
                () -> new com.chemical.block.CompressedBlock.Item(COMPRESSED_BLOCK.get(),
                        new Item.Properties()));
        COMPRESSED_BLOCK_ENTITY = BLOCK_ENTITIES.register(com.chemical.block.CompressedBlock.ID,
                () -> BlockEntityType.Builder.of(
                        com.chemical.blockentity.CompressedBlockEntity::new,
                        COMPRESSED_BLOCK.get()).build(null));
        // V7.6b: the placeable gas tank is a sealed pressure vessel. Like the
        // compactor it has no ticker; gas moves only when a player right-clicks
        // it with a gas container, and the whole payload stays in NBT.
        GAS_TANK_BLOCK = BLOCKS.register(com.chemical.block.GasTankBlock.ID,
                () -> new com.chemical.block.GasTankBlock(Block.Properties.of()
                        .strength(2.0f).sound(net.minecraft.world.level.block.SoundType.METAL)
                        .noOcclusion()));
        GAS_TANK_ITEM = ITEMS.register(com.chemical.block.GasTankBlock.ID,
                () -> new BlockItem(GAS_TANK_BLOCK.get(), new Item.Properties()));
        GAS_TANK_BLOCK_ENTITY = BLOCK_ENTITIES.register(com.chemical.block.GasTankBlock.ID,
                () -> BlockEntityType.Builder.of(
                        com.chemical.blockentity.GasTankBlockEntity::new,
                        GAS_TANK_BLOCK.get()).build(null));
        com.chemical.item.SubstanceIngredient.registerSerializer();
    }

    /**
     * P3.7 survivable world resources: the ore blocks derived from the mineral
     * catalogue ({@code data/chemical/minerals}), the material items they drop
     * / process into, and the data/config-driven {@code chemical:resource_density}
     * placement modifier.
     *
     * <p>V14-01: ore rows with a {@code chemical:} {@code ore_block} register
     * their block and block item here (the four shipped ids keep their old
     * properties and order; extra rows get stone-like defaults). Their drops
     * come from the same row through {@link com.chemical.block.MineralOreBlock}.
     * The old loot tables and configured/placed features + Forge biome
     * modifiers under {@code data/chemical/loot_tables/blocks},
     * {@code data/chemical/worldgen} and {@code data/chemical/forge/biome_modifier}
     * remain as fallback and shipped-data references.</p>
     */
    public static void registerResources()
    {
        com.chemical.chemistry.Minerals.loadBuiltin();
        for (com.chemical.chemistry.Minerals.Mineral mineral
                : com.chemical.chemistry.Minerals.ores())
        {
            if (!mineral.oreBlock().startsWith("chemical:"))
                ChemicalMod.LOGGER.warn(
                        "Mineral '{}' targets '{}' outside the chemical namespace; ore block registration skipped",
                        mineral.id(), mineral.oreBlock());
        }
        for (com.chemical.chemistry.Minerals.Mineral mineral
                : com.chemical.chemistry.Minerals.chemicalOres())
        {
            String path = mineral.oreBlock().substring("chemical:".length());
            net.minecraft.world.level.block.Block.Properties properties = mineralOreProperties(path);
            RegistryObject<Block> block = BLOCKS.register(path,
                    () -> new com.chemical.block.MineralOreBlock(properties));
            RESOURCE_ITEMS.add(ITEMS.register(path,
                    () -> new com.chemical.item.ResourceBlockItem(block.get(),
                            new Item.Properties())));
            switch (path)
            {
                case "salt_ore" -> SALT_ORE_BLOCK = block;
                case "limestone" -> LIMESTONE_BLOCK = block;
                case "sulfur_ore" -> SULFUR_ORE_BLOCK = block;
                case "peat_block" -> PEAT_BLOCK = block;
                default -> { }
            }
        }
        if (SALT_ORE_BLOCK == null || LIMESTONE_BLOCK == null
                || SULFUR_ORE_BLOCK == null || PEAT_BLOCK == null)
            ChemicalMod.LOGGER.error("Mineral data did not register all four P3.7 ore blocks "
                    + "(salt_ore / limestone / sulfur_ore / peat_block)");

        ROCK_SALT_ITEM = ITEMS.register("rock_salt",
                () -> new com.chemical.item.ResourceMaterialItem(new Item.Properties()));
        SALT_ITEM = ITEMS.register("salt",
                () -> new com.chemical.item.ResourceMaterialItem(new Item.Properties()));
        SULFUR_ITEM = ITEMS.register("sulfur",
                () -> new com.chemical.item.ResourceMaterialItem(new Item.Properties()));
        PEAT_ITEM = ITEMS.register("peat",
                () -> new com.chemical.item.ResourceMaterialItem(new Item.Properties()));
        STRAW_ITEM = ITEMS.register("straw",
                () -> new com.chemical.item.ResourceMaterialItem(new Item.Properties()));
        BIOMASS_ITEM = ITEMS.register("biomass",
                () -> new com.chemical.item.ResourceMaterialItem(new Item.Properties()));
        RESOURCE_ITEMS.add(ROCK_SALT_ITEM);
        RESOURCE_ITEMS.add(SALT_ITEM);
        RESOURCE_ITEMS.add(SULFUR_ITEM);
        RESOURCE_ITEMS.add(PEAT_ITEM);
        RESOURCE_ITEMS.add(STRAW_ITEM);
        RESOURCE_ITEMS.add(BIOMASS_ITEM);

        RESOURCE_DENSITY = PLACEMENT_MODIFIER_TYPES.register("resource_density",
                () -> new net.minecraft.world.level.levelgen.placement.PlacementModifierType<
                        com.chemical.block.ResourceDensityPlacement>()
                {
                    @Override
                    public com.mojang.serialization.Codec<com.chemical.block.ResourceDensityPlacement> codec()
                    {
                        return com.chemical.block.ResourceDensityPlacement.CODEC.codec();
                    }
                });
    }

    /**
     * Properties of a data-registered ore block. The four shipped ids keep the
     * exact P3.7 properties; any extra mineral row gets the salt-ore stone
     * defaults so it is solid, mineable and tool-gated without code changes.
     */
    private static net.minecraft.world.level.block.Block.Properties mineralOreProperties(String path)
    {
        return switch (path)
        {
            case "salt_ore" -> net.minecraft.world.level.block.Block.Properties.of()
                    .mapColor(net.minecraft.world.level.material.MapColor.STONE)
                    .strength(3.0f, 3.0f)
                    .requiresCorrectToolForDrops()
                    .sound(net.minecraft.world.level.block.SoundType.STONE);
            case "limestone" -> net.minecraft.world.level.block.Block.Properties.of()
                    .mapColor(net.minecraft.world.level.material.MapColor.SAND)
                    .strength(1.8f, 4.0f)
                    .requiresCorrectToolForDrops()
                    .sound(net.minecraft.world.level.block.SoundType.STONE);
            case "sulfur_ore" -> net.minecraft.world.level.block.Block.Properties.of()
                    .mapColor(net.minecraft.world.level.material.MapColor.STONE)
                    .strength(2.8f, 3.0f)
                    .requiresCorrectToolForDrops()
                    .sound(net.minecraft.world.level.block.SoundType.STONE);
            case "peat_block" -> net.minecraft.world.level.block.Block.Properties.of()
                    .mapColor(net.minecraft.world.level.material.MapColor.DIRT)
                    .strength(0.7f, 0.8f)
                    .requiresCorrectToolForDrops()
                    .sound(net.minecraft.world.level.block.SoundType.GRASS);
            default -> net.minecraft.world.level.block.Block.Properties.of()
                    .mapColor(net.minecraft.world.level.material.MapColor.STONE)
                    .strength(3.0f, 3.0f)
                    .requiresCorrectToolForDrops()
                    .sound(net.minecraft.world.level.block.SoundType.STONE);
        };
    }

    /**
     * P3.7 polymer products: the crafted plastic / fibre / adhesive / coating /
     * filter / grease / fuel / waste items and the insulation building block.
     * Every entry also goes into the creative tab list and is consumed by the
     * product, recycling or machine recipes under {@code data/chemical/recipes}.
     */
    public static void registerPolymerProducts()
    {
        for (com.chemical.item.PolymerProducts.Product product
                : com.chemical.item.PolymerProducts.products())
        {
            POLYMER_ITEMS.add(ITEMS.register(product.id(),
                    () -> new com.chemical.item.PolymerProductItem(product)));
        }

        // P5.4: dedicated plain Block (hardness 0.8, no block entity); the
        // vessel thermal model recognises this class for its insulation check.
        POLYMER_INSULATION_BLOCK = BLOCKS.register("polymer_insulation_block",
                com.chemical.block.PolymerInsulationBlock::new);
        POLYMER_ITEMS.add(ITEMS.register("polymer_insulation_block",
                () -> new com.chemical.item.PolymerBlockItem(POLYMER_INSULATION_BLOCK.get(),
                        new Item.Properties())));
    }

    /**
     * P5.1/P5.2 product exit: the ammonium nitrate fertilizer (bone-meal growth
     * over a 3x3 area) and dynamite (40-tick fuse, {@code ExplosionSafety}
     * blast). Both are ordinary items with a right-click world effect; their
     * recipes live under {@code data/chemical/recipes} and their Forge tags
     * under {@code data/forge/tags/items}.
     *
     * <p>V1.3a adds the medication item: one right-click takes its NBT dose
     * ({@code drug_id}/{@code mass_g}/{@code dose}, 0.1 g resolution) through
     * {@code DrugState}, whose server tick is installed on first use. The item
     * has no crafting recipe on purpose: the effect table is the data surface,
     * not a synthesis guide.</p>
     */
    public static void registerProducts()
    {
        AMMONIUM_NITRATE_FERTILIZER_ITEM = ITEMS.register("ammonium_nitrate_fertilizer",
                () -> new com.chemical.item.FertilizerItem(new Item.Properties()));
        DYNAMITE_ITEM = ITEMS.register("dynamite",
                () -> new com.chemical.item.DynamiteItem(new Item.Properties()));
        MEDICATION_ITEM = ITEMS.register("medication",
                () -> new com.chemical.item.MedicationItem(new Item.Properties()));
        PRODUCT_ITEMS.add(AMMONIUM_NITRATE_FERTILIZER_ITEM);
        PRODUCT_ITEMS.add(DYNAMITE_ITEM);
        PRODUCT_ITEMS.add(MEDICATION_ITEM);
    }

    public static RegistryObject<Item> registerBlockWithItem(String id, Supplier<Block> block)
    {
        RegistryObject<Block> ro = BLOCKS.register(id, block);
        return ITEMS.register(id, () -> new BlockItem(ro.get(), new Item.Properties()));
    }

    /**
     * P3.8 process controller: a faced instrument panel block whose block entity
     * runs a PID loop over a nearby device measurement and drives an analogue
     * redstone output 0..15. The menu/block entity type are registered in
     * {@code ChemicalMod} once the block exists.
     */
    public static void registerController()
    {
        CONTROLLER_BLOCK = BLOCKS.register("controller",
                () -> new com.chemical.block.ControllerBlock(
                        net.minecraft.world.level.block.Block.Properties.of()
                                .mapColor(net.minecraft.world.level.material.MapColor.COLOR_GRAY)
                                .strength(2.5f, 4.0f)
                                .sound(net.minecraft.world.level.block.SoundType.METAL)
                                .noOcclusion()));
        CONTROLLER_ITEM = ITEMS.register("controller",
                () -> new BlockItem(CONTROLLER_BLOCK.get(), new Item.Properties()));
    }

    /**
     * V9-a: the multiblock controller block + item. Its block entity type,
     * reload listener and command subtree are registered in {@code ChemicalMod}.
     */
    public static void registerMultiblock()
    {
        MULTIBLOCK_CONTROLLER_BLOCK = BLOCKS.register(
                com.chemical.block.MultiblockControllerBlock.ID,
                () -> new com.chemical.block.MultiblockControllerBlock(
                        com.chemical.block.MultiblockControllerBlock.properties()));
        MULTIBLOCK_CONTROLLER_ITEM = ITEMS.register(
                com.chemical.block.MultiblockControllerBlock.ID,
                () -> new BlockItem(MULTIBLOCK_CONTROLLER_BLOCK.get(), new Item.Properties()));
    }

    /**
     * P2.5 blast residue: one plain block + block item. The block is the
     * repairable trace an accident leaves around its detonation point; it drops
     * itself and keeps stone-like hardness, but is not a worldgen resource, so
     * it stays out of {@link #RESOURCE_ITEMS} and the worldgen self-test counts.
     */
    public static void registerScorchedStone()
    {
        SCORCHED_STONE_BLOCK = BLOCKS.register("scorched_stone",
                () -> new com.chemical.block.ScorchedBlock(
                        net.minecraft.world.level.block.Block.Properties.of()
                                .mapColor(net.minecraft.world.level.material.MapColor.COLOR_BLACK)
                                .strength(1.5f, 6.0f)
                                .requiresCorrectToolForDrops()
                                .sound(net.minecraft.world.level.block.SoundType.STONE)));
        SCORCHED_STONE_ITEM = ITEMS.register("scorched_stone",
                () -> new BlockItem(SCORCHED_STONE_BLOCK.get(), new Item.Properties()));
    }

    /** Registers the P3.5 hazard puddle block + item and the P3.4 projectile type. */
    public static void registerHazards()
    {
        PUDDLE_BLOCK = BLOCKS.register("puddle",
                () -> new com.chemical.block.PuddleBlock(com.chemical.block.PuddleBlock.properties()));
        PUDDLE_ITEM = ITEMS.register("puddle",
                () -> new BlockItem(PUDDLE_BLOCK.get(), new Item.Properties()));
        THROWABLE_VESSEL = ENTITIES.register("throwable_vessel",
                () -> net.minecraft.world.entity.EntityType.Builder
                        .<com.chemical.entity.ThrowableVessel>of(
                                com.chemical.entity.ThrowableVessel::new,
                                net.minecraft.world.entity.MobCategory.MISC)
                        .sized(0.25f, 0.25f)
                        .clientTrackingRange(4)
                        .updateInterval(10)
                        .build("throwable_vessel"));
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
