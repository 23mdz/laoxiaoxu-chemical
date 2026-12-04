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

    /**
     * Runs before the block's own {@code use}: without this the pump toggled its
     * EXTRACT/INSERT mode and the reactor vessel swallowed the click, so a plain
     * wand right-click could never open any configuration screen.
     */
    @Override
    public InteractionResult onItemUseFirst(net.minecraft.world.item.ItemStack stack,
                                           UseOnContext context)
    {
        return configure(context);
    }

    @Override
    public InteractionResult useOn(UseOnContext context)
    {
        return configure(context);
    }

    private static InteractionResult configure(UseOnContext context)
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
