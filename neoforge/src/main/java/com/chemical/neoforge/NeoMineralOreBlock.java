package com.chemical.neoforge;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;

import java.util.List;

/**
 * V20 P4e: ore block whose drop comes from the real 1.20.1 mineral row
 * ({@code data/chemical/minerals/*.json}, {@code drop.item}/{@code drop.count}),
 * the same rule the 1.20.1 {@code MineralOreBlock} used. When the mineral row
 * is unavailable the vanilla loot table is used as fallback, which is also the
 * active 1.21.1 {@code loot_table/blocks/<id>.json} shipped for both ores.
 */
public class NeoMineralOreBlock extends Block
{
    public static final MapCodec<NeoMineralOreBlock> CODEC = simpleCodec(NeoMineralOreBlock::new);

    public NeoMineralOreBlock(BlockBehaviour.Properties properties)
    {
        super(properties);
    }

    @Override
    protected MapCodec<? extends Block> codec()
    {
        return CODEC;
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        ResourceLocation blockId = BuiltInRegistries.BLOCK.getKey(this);
        if (blockId != null)
        {
            NeoRealBundle.MineralRow mineral = NeoData.realMineral(blockId.getPath());
            if (mineral != null && mineral.dropItem() != null && !mineral.dropItem().isEmpty())
            {
                Item item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(mineral.dropItem()));
                if (item != null && item != Items.AIR)
                    return List.of(new ItemStack(item, Math.max(1, mineral.dropCount())));
            }
        }
        return super.getDrops(state, params);
    }
}
