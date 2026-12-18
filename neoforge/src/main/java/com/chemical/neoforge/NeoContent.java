package com.chemical.neoforge;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;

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

    public static final DeferredItem<BlockItem> PUMP_ITEM =
            ITEMS.registerSimpleBlockItem("pump", PUMP);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NeoPumpBlockEntity>> PUMP_BE =
            BLOCK_ENTITIES.register("pump",
                    () -> BlockEntityType.Builder.of(NeoPumpBlockEntity::new, PUMP.get()).build(null));

    public static final DeferredBlock<NeoHeatingMantleBlock> HEATING_MANTLE = BLOCKS.register("heating_mantle",
            () -> new NeoHeatingMantleBlock(BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_ORANGE)
                    .strength(3.0f)));

    public static final DeferredItem<BlockItem> HEATING_MANTLE_ITEM =
            ITEMS.registerSimpleBlockItem("heating_mantle", HEATING_MANTLE);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<NeoHeatingMantleBlockEntity>> HEATING_MANTLE_BE =
            BLOCK_ENTITIES.register("heating_mantle",
                    () -> BlockEntityType.Builder.of(NeoHeatingMantleBlockEntity::new, HEATING_MANTLE.get()).build(null));

    private NeoContent()
    {
    }

    public static void register(IEventBus modEventBus)
    {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
        MENUS.register(modEventBus);
    }
}
