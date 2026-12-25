package com.chemical.testindustry;

import com.chemical.testindustry.block.RetortBlock;
import com.chemical.testindustry.block.RetortBlockEntity;
import com.chemical.testindustry.menu.RetortMenu;
import com.chemical.testindustry.world.WorldDeviceExampleBlock;
import com.chemical.testindustry.world.WorldDeviceExampleBlockEntity;
import com.chemical.testindustry.world.WorldDeviceExampleMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraftforge.common.extensions.IForgeMenuType;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

/**
 * Forge registries of the addon. Every object lives under the addon's own
 * namespace; nothing is added to Chemical's registries.
 *
 * <p>The registries are created from Forge registry keys
 * ({@code ForgeRegistries.Keys}) rather than from the live registry objects so
 * this class only declares keys and can be loaded in a headless JUnit JVM, where
 * the Forge registries are not bootstrapped. In a real Forge process the same
 * {@code DeferredRegister}s add the objects to the mod event bus, exactly as
 * before.</p>
 */
public final class TestIndustryRegistries
{
    /** Block registry. */
    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(ForgeRegistries.Keys.BLOCKS, TestIndustryIds.MOD_ID);
    /** Item registry. */
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(ForgeRegistries.Keys.ITEMS, TestIndustryIds.MOD_ID);
    /** Block-entity-type registry. */
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(ForgeRegistries.Keys.BLOCK_ENTITY_TYPES, TestIndustryIds.MOD_ID);
    /** Menu-type registry. */
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(ForgeRegistries.Keys.MENU_TYPES, TestIndustryIds.MOD_ID);

    /** The retort block. */
    public static final RegistryObject<Block> RETORT_BLOCK = BLOCKS.register("retort",
            () -> new RetortBlock(Block.Properties.of().strength(2.0F).sound(SoundType.METAL).noOcclusion()));
    /** The retort block item. */
    public static final RegistryObject<Item> RETORT_ITEM = ITEMS.register("retort",
            () -> new BlockItem(RETORT_BLOCK.get(), new Item.Properties()));
    /** The retort block entity type. */
    public static final RegistryObject<BlockEntityType<RetortBlockEntity>> RETORT_BLOCK_ENTITY =
            BLOCK_ENTITIES.register("retort", () -> BlockEntityType.Builder
                    .of(RetortBlockEntity::new, RETORT_BLOCK.get()).build(null));
    /** The retort menu type, with the position written to the menu buffer. */
    public static final RegistryObject<MenuType<RetortMenu>> RETORT_MENU = MENUS.register("retort",
            () -> IForgeMenuType.create(RetortMenu::fromNetwork));

    /**
     * The minimal world-device example block. It extends the platform
     * {@code WorldDeviceBlock}; the addon still registers it itself.
     */
    public static final RegistryObject<Block> EXAMPLE_DEVICE_BLOCK = BLOCKS.register("example_device",
            () -> new WorldDeviceExampleBlock(Block.Properties.of().strength(2.0F)
                    .sound(SoundType.METAL).noOcclusion()));
    /** The example block item. */
    public static final RegistryObject<Item> EXAMPLE_DEVICE_ITEM = ITEMS.register("example_device",
            () -> new BlockItem(EXAMPLE_DEVICE_BLOCK.get(), new Item.Properties()));
    /** The example block entity type, bound to the example block. */
    public static final RegistryObject<BlockEntityType<WorldDeviceExampleBlockEntity>> EXAMPLE_DEVICE_BLOCK_ENTITY =
            BLOCK_ENTITIES.register("example_device", () -> BlockEntityType.Builder
                    .of(WorldDeviceExampleBlockEntity::new, EXAMPLE_DEVICE_BLOCK.get()).build(null));
    /** The example menu type, with the block position written to the menu buffer. */
    public static final RegistryObject<MenuType<WorldDeviceExampleMenu>> EXAMPLE_DEVICE_MENU =
            MENUS.register("example_device",
                    () -> IForgeMenuType.create(WorldDeviceExampleMenu::fromNetwork));

    private TestIndustryRegistries()
    {
    }

    /** Adds every deferred register of the addon to the mod event bus. */
    public static void register(IEventBus modBus)
    {
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        BLOCK_ENTITIES.register(modBus);
        MENUS.register(modBus);
    }
}
