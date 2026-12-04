package com.chemical.block;

import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;

import java.util.Collections;
import java.util.List;

/**
 * Drop helpers for the chemistry blocks.
 *
 * <p>The mod ships no loot tables (the blocks are registered data driven, so a
 * per-id JSON file cannot be generated for content that only exists at
 * runtime). Every block therefore returns its own item from
 * {@link net.minecraft.world.level.block.Block#getDrops}; without this, breaking
 * a pipe or a whole flask silently destroyed it.</p>
 */
public final class BlockDrops
{
    private BlockDrops()
    {
    }

    /** The block's own item, or nothing for an unregistered block. */
    public static List<ItemStack> self(BlockState state)
    {
        Item item = state.getBlock().asItem();
        return item == net.minecraft.world.item.Items.AIR
                ? Collections.emptyList()
                : List.of(new ItemStack(item));
    }

    /** The block's own item carrying one NBT sub-tag (pipe buffer, tank, coolant). */
    public static List<ItemStack> selfWithData(BlockState state, String key,
                                               net.minecraft.nbt.CompoundTag data)
    {
        Item item = state.getBlock().asItem();
        if (item == net.minecraft.world.item.Items.AIR) return Collections.emptyList();
        ItemStack stack = new ItemStack(item);
        if (data != null && !data.isEmpty()) stack.getOrCreateTag().put(key, data);
        return List.of(stack);
    }

    /** The loot-table context parameter carrying the (already removed) block entity. */
    @SuppressWarnings("unchecked")
    public static <T extends net.minecraft.world.level.block.entity.BlockEntity> T blockEntity(
            LootParams.Builder params, Class<T> type)
    {
        Object be = params.getOptionalParameter(
                net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY);
        return type.isInstance(be) ? (T) be : null;
    }
}
