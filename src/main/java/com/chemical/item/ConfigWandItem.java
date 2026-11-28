package com.chemical.item;

import com.chemical.apparatus.IApparatusConfigurable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/**
 * Config wand: right-click a machine / jacket / reactor to open its
 * configuration screen through {@link IApparatusConfigurable}, without
 * requiring an empty hand. P0 exposes the interface and wires the bench
 * machines and the cooling jacket; more apparatus follow in P1.
 */
public class ConfigWandItem extends Item
{
    public ConfigWandItem(Properties properties)
    {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context)
    {
        Level level = context.getLevel();
        BlockPos pos = context.getClickedPos();
        if (!(level.getBlockEntity(pos) instanceof IApparatusConfigurable configurable))
            return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (context.getPlayer() == null) return InteractionResult.PASS;
        return configurable.configure(level, pos, context.getPlayer(), context.getHand());
    }
}
