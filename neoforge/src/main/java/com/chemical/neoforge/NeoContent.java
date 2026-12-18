package com.chemical.neoforge;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.core.registries.Registries;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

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

    private NeoContent()
    {
    }

    public static void register(IEventBus modEventBus)
    {
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
        BLOCK_ENTITIES.register(modEventBus);
    }
}
