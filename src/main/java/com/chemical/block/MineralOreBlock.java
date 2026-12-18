package com.chemical.block;

import com.chemical.chemistry.Minerals;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;

import java.util.List;
import java.util.Optional;

/**
 * V14-01 runtime wiring: an ore block whose drops come from the mineral table
 * ({@code drop.item} / {@code drop.count}) instead of the static loot table.
 *
 * <p>The block is registered from a mineral row's {@code ore_block}, so an ore
 * added through data gets its drop without a new loot-table JSON. When the
 * row is missing (data removed or bad reload) the vanilla loot-table path is
 * used, which keeps the four shipped ores working exactly as before. The old
 * loot tables contained no fortune/silk/explosion functions, so returning the
 * single configured stack matches the previous behaviour.</p>
 */
public final class MineralOreBlock extends Block
{
    public MineralOreBlock(Properties properties)
    {
        super(properties);
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(this);
        if (blockId != null)
        {
            Optional<Minerals.Drop> drop = Minerals.dropForOreBlock(blockId.toString());
            if (drop.isPresent())
            {
                ResourceLocation itemId = ResourceLocation.tryParse(drop.get().item());
                if (itemId != null)
                {
                    Item item = BuiltInRegistries.ITEM.get(itemId);
                    if (item != null && item != Items.AIR)
                        return List.of(new ItemStack(item, drop.get().count()));
                }
            }
        }
        return super.getDrops(state, params);
    }
}
