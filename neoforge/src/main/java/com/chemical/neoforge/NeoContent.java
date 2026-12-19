package com.chemical.neoforge;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.item.BlockItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal P0 content for the NeoForge 1.21.1 base port.
 *
 * <p>The block is a plain block used to prove registry/bootstrap wiring. It is
 * intentionally not a gameplay device yet; P1 replaces this probe with the
 * reactor and its block entity.</p>
 */
public final class NeoContent
{
    private static final DeferredRegister.Blocks BLOCKS =
            DeferredRegister.createBlocks(ChemicalNeo.MOD_ID);
    private static final DeferredRegister.Items ITEMS =
            DeferredRegister.createItems(ChemicalNeo.MOD_ID);
    private static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ChemicalNeo.MOD_ID);
    private static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, ChemicalNeo.MOD_ID);

    public static final DeferredBlock<Block> TEST_BLOCK = BLOCKS.register("test_block",
            () -> new Block(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.STONE)
                    .strength(2.0f)
                    .requiresCorrectToolForDrops()));

    public static final DeferredItem<BlockItem> TEST_BLOCK_ITEM =
            ITEMS.registerSimpleBlockItem("test_block", TEST_BLOCK);

    public static final DeferredBlock<NeoReactorBlock> REACTOR = BLOCKS.register("reactor",
            () -> new NeoReactorBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_ORANGE)
                    .strength(3.0f)
                    .noOcclusion()
                    .lightLevel(state -> 7)));

    public static final DeferredItem<BlockItem> REACTOR_ITEM =
            ITEMS.registerSimpleBlockItem("reactor", REACTOR);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NeoReactorBlockEntity>> REACTOR_BE =
            BLOCK_ENTITIES.register("reactor",
                    () -> BlockEntityType.Builder.of(NeoReactorBlockEntity::new, REACTOR.get()).build(null));

    public static final DeferredHolder<MenuType<?>, MenuType<NeoReactorMenu>> REACTOR_MENU =
            MENUS.register("reactor",
                    () -> IMenuTypeExtension.create((containerId, inventory, data) ->
                            new NeoReactorMenu(containerId, inventory, data)));

    public static final DeferredBlock<NeoStorageTankBlock> STORAGE_TANK = BLOCKS.register("storage_tank",
            () -> new NeoStorageTankBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0f)));

    public static final DeferredItem<BlockItem> STORAGE_TANK_ITEM =
            ITEMS.registerSimpleBlockItem("storage_tank", STORAGE_TANK);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NeoStorageTankBlockEntity>> STORAGE_TANK_BE =
            BLOCK_ENTITIES.register("storage_tank",
                    () -> BlockEntityType.Builder.of(NeoStorageTankBlockEntity::new, STORAGE_TANK.get()).build(null));

    public static final DeferredHolder<MenuType<?>, MenuType<NeoStorageTankMenu>> STORAGE_TANK_MENU =
            MENUS.register("storage_tank",
                    () -> IMenuTypeExtension.create((containerId, inventory, data) ->
                            new NeoStorageTankMenu(containerId, inventory, data)));

    public static final DeferredBlock<NeoPumpBlock> PUMP = BLOCKS.register("pump",
            () -> new NeoPumpBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(3.0f)));

    public static final DeferredItem<NeoApparatusItem> PUMP_ITEM =
            ITEMS.register("pump", () -> new NeoApparatusItem(PUMP.get(), new Item.Properties(), "pump"));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NeoPumpBlockEntity>> PUMP_BE =
            BLOCK_ENTITIES.register("pump",
                    () -> BlockEntityType.Builder.of(NeoPumpBlockEntity::new, PUMP.get()).build(null));

    // V20 P4h2: unified read-only device screen menus (pump, heating mantle,
    // process heater). All three use NeoDeviceMenu/NeoDeviceScreen.
    public static final DeferredHolder<MenuType<?>, MenuType<NeoDeviceMenu>> PUMP_MENU =
            MENUS.register("pump",
                    () -> IMenuTypeExtension.create((containerId, inventory, data) ->
                            new NeoDeviceMenu(containerId, inventory, data, NeoClientGui.DeviceKind.PUMP)));

    public static final DeferredBlock<NeoHeatingMantleBlock> HEATING_MANTLE = BLOCKS.register("heating_mantle",
            () -> new NeoHeatingMantleBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_ORANGE)
                    .strength(3.0f)));

    public static final DeferredItem<NeoApparatusItem> HEATING_MANTLE_ITEM =
            ITEMS.register("heating_mantle",
                    () -> new NeoApparatusItem(HEATING_MANTLE.get(), new Item.Properties(), "heating_mantle"));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NeoHeatingMantleBlockEntity>> HEATING_MANTLE_BE =
            BLOCK_ENTITIES.register("heating_mantle",
                    () -> BlockEntityType.Builder.of(NeoHeatingMantleBlockEntity::new, HEATING_MANTLE.get()).build(null));

    public static final DeferredHolder<MenuType<?>, MenuType<NeoDeviceMenu>> HEATING_MANTLE_MENU =
            MENUS.register("heating_mantle",
                    () -> IMenuTypeExtension.create((containerId, inventory, data) ->
                            new NeoDeviceMenu(containerId, inventory, data,
                                    NeoClientGui.DeviceKind.HEATING_MANTLE)));

    // V20 P4h2: process_heater was a plain legacy block with no block entity.
    // It now owns a minimal block entity (status, temperature, duty, neighbour
    // counts) so the unified read-only device screen has live data to show.
    // The item keeps the legacy id and loot table.
    public static final DeferredBlock<NeoProcessHeaterBlock> PROCESS_HEATER = BLOCKS.register("process_heater",
            () -> new NeoProcessHeaterBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.METAL)
                    .strength(2.0f)
                    .requiresCorrectToolForDrops()));

    public static final DeferredItem<NeoDeviceItem> PROCESS_HEATER_ITEM = ITEMS.register("process_heater",
            () -> new NeoDeviceItem(PROCESS_HEATER.get(), new Item.Properties(), "process_heater"));

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NeoProcessHeaterBlockEntity>> PROCESS_HEATER_BE =
            BLOCK_ENTITIES.register("process_heater",
                    () -> BlockEntityType.Builder.of(NeoProcessHeaterBlockEntity::new, PROCESS_HEATER.get()).build(null));

    public static final DeferredHolder<MenuType<?>, MenuType<NeoDeviceMenu>> PROCESS_HEATER_MENU =
            MENUS.register("process_heater",
                    () -> IMenuTypeExtension.create((containerId, inventory, data) ->
                            new NeoDeviceMenu(containerId, inventory, data,
                                    NeoClientGui.DeviceKind.PROCESS_HEATER)));

    // V20 P4e: two apparatus families ported from the 1.20.1 vessel system.
    // Their models, capacities and tooltips come from the copied
    // assets/chemical/apparatus/*.json catalog (NeoApparatusData).
    public static final DeferredBlock<NeoApparatusBlock> BEAKER = BLOCKS.register("beaker",
            () -> new NeoApparatusBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_LIGHT_BLUE)
                    .strength(0.6f)
                    .sound(SoundType.GLASS)
                    .noOcclusion()));

    public static final DeferredItem<NeoApparatusItem> BEAKER_ITEM = ITEMS.register("beaker",
            () -> new NeoApparatusItem(BEAKER.get(), new Item.Properties(), "beaker"));

    public static final DeferredBlock<NeoApparatusBlock> ROUND_FLASK = BLOCKS.register("round_flask",
            () -> new NeoApparatusBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_LIGHT_BLUE)
                    .strength(0.6f)
                    .sound(SoundType.GLASS)
                    .noOcclusion()));

    public static final DeferredItem<NeoApparatusItem> ROUND_FLASK_ITEM = ITEMS.register("round_flask",
            () -> new NeoApparatusItem(ROUND_FLASK.get(), new Item.Properties(), "round_flask"));

    // V20 P4e: two real 1.20.1 ore types plus their mineral drop items.
    public static final DeferredBlock<NeoMineralOreBlock> SALT_ORE = BLOCKS.register("salt_ore",
            () -> new NeoMineralOreBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.STONE)
                    .strength(3.0f)));

    public static final DeferredItem<BlockItem> SALT_ORE_ITEM =
            ITEMS.registerSimpleBlockItem("salt_ore", SALT_ORE);

    public static final DeferredBlock<NeoMineralOreBlock> SULFUR_ORE = BLOCKS.register("sulfur_ore",
            () -> new NeoMineralOreBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.STONE)
                    .strength(3.0f)));

    public static final DeferredItem<BlockItem> SULFUR_ORE_ITEM =
            ITEMS.registerSimpleBlockItem("sulfur_ore", SULFUR_ORE);

    public static final DeferredItem<Item> ROCK_SALT_ITEM = ITEMS.register("rock_salt",
            () -> new Item(new Item.Properties()));

    public static final DeferredItem<Item> SULFUR_ITEM = ITEMS.register("sulfur",
            () -> new Item(new Item.Properties()));

    // V20 P4h1: the remaining apparatus families and the legacy 1.20.1
    // blocks/items referenced by the migrated recipes, advancements and loot
    // tables. The lists come from assets/chemical/neo/content_plan.json plus
    // assets/chemical/apparatus/families.json (NeoContentPlan), so this block
    // registers exactly the 32 new families and 42 legacy content ids reported
    // by tests and /chemical neo bundle.
    private static final Map<String, DeferredBlock<Block>> FAMILY_BLOCKS = new LinkedHashMap<>();
    private static final Map<String, DeferredItem<?>> FAMILY_ITEMS = new LinkedHashMap<>();
    private static final Map<String, DeferredBlock<?>> LEGACY_BLOCKS = new LinkedHashMap<>();
    private static final Map<String, DeferredItem<?>> LEGACY_ITEMS = new LinkedHashMap<>();

    static
    {
        for (NeoContentPlan.Family family : NeoContentPlan.newFamilies())
        {
            DeferredBlock<Block> block = BLOCKS.register(family.block(),
                    () -> new NeoApparatusBlock(apparatusProperties(), family.apparatus()));
            FAMILY_BLOCKS.put(family.family(), block);
            FAMILY_ITEMS.put(family.family(), ITEMS.register(family.item(),
                    () -> new NeoApparatusItem(block.get(), new Item.Properties(), family.apparatus())));
        }
        for (String id : NeoContentPlan.legacyBlocks())
        {
            if ("process_heater".equals(id)) continue; // registered with its block entity above
            DeferredBlock<Block> block = BLOCKS.register(id,
                    () -> new Block(BlockBehaviour.Properties.of()
                            .mapColor(MapColor.METAL)
                            .strength(2.0f)
                            .requiresCorrectToolForDrops()));
            LEGACY_BLOCKS.put(id, block);
            LEGACY_ITEMS.put(id, ITEMS.registerSimpleBlockItem(id, block));
        }
        LEGACY_BLOCKS.put("process_heater", PROCESS_HEATER);
        LEGACY_ITEMS.put("process_heater", PROCESS_HEATER_ITEM);
        for (String id : NeoContentPlan.legacyItems())
            LEGACY_ITEMS.put(id, ITEMS.register(id, () -> new Item(new Item.Properties())));
    }

    private NeoContent()
    {
    }

    private static BlockBehaviour.Properties apparatusProperties()
    {
        return BlockBehaviour.Properties.of()
                .mapColor(MapColor.COLOR_LIGHT_BLUE)
                .strength(0.6f)
                .sound(SoundType.GLASS)
                .noOcclusion();
    }

    /** Family blocks newly registered by P4h1, keyed by catalog family id. */
    public static Map<String, DeferredBlock<Block>> familyBlocks()
    {
        return Map.copyOf(FAMILY_BLOCKS);
    }

    /** Legacy blocks newly registered by P4h1, keyed by 1.20.1 id. */
    public static Map<String, DeferredBlock<?>> legacyBlocks()
    {
        return Map.copyOf(LEGACY_BLOCKS);
    }

    /** Legacy items newly registered by P4h1 (block items included). */
    public static Map<String, DeferredItem<?>> legacyItems()
    {
        return Map.copyOf(LEGACY_ITEMS);
    }

    /** Catalog families whose block and item are present in the live registries. */
    public static int registeredFamilyCount()
    {
        int count = 0;
        for (NeoContentPlan.Family family : NeoContentPlan.families().values())
        {
            if (BuiltInRegistries.BLOCK.containsKey(ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, family.block()))
                    && BuiltInRegistries.ITEM.containsKey(ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, family.item())))
                count++;
        }
        return count;
    }

    /** Catalog families without both a live block and item; empty when coverage is 36/36. */
    public static List<String> missingFamilies()
    {
        List<String> missing = new ArrayList<>();
        for (NeoContentPlan.Family family : NeoContentPlan.families().values())
        {
            if (!BuiltInRegistries.BLOCK.containsKey(ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, family.block()))
                    || !BuiltInRegistries.ITEM.containsKey(ResourceLocation.fromNamespaceAndPath(ChemicalNeo.MOD_ID, family.item())))
                missing.add(family.family());
        }
        return List.copyOf(missing);
    }

    /** One-line registry coverage summary logged at server start and by the bundle command. */
    public static String coverageLine()
    {
        return "apparatus families registered=" + registeredFamilyCount() + "/" + NeoContentPlan.families().size()
                + " (new blocks=" + FAMILY_BLOCKS.size() + ", legacy blocks=" + LEGACY_BLOCKS.size()
                + ", legacy items=" + LEGACY_ITEMS.size() + ")"
                + (missingFamilies().isEmpty() ? "" : ", missing=" + missingFamilies());
    }

    public static void register(IEventBus modEventBus)
    {
        // Fail fast when the copied apparatus catalog is missing or unreadable.
        NeoApparatusData.ensureLoaded();
        NeoContentPlan.ensureLoaded();
        ChemicalNeo.LOGGER.info("Chemical Neo apparatus catalog: {} type(s), {} family/families, {} alias(es)",
                NeoApparatusData.types().size(), NeoApparatusData.families().size(),
                NeoApparatusData.aliases().size());
        ChemicalNeo.LOGGER.info("Chemical Neo P4h1 registration plan: {} new family/families, "
                        + "{} legacy block(s), {} legacy item(s), {} registered item id(s)",
                FAMILY_BLOCKS.size(), LEGACY_BLOCKS.size(), LEGACY_ITEMS.size(),
                NeoContentPlan.registeredItemIds().size());
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
        MENUS.register(modEventBus);
    }
}
