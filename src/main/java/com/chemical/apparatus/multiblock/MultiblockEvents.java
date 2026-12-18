package com.chemical.apparatus.multiblock;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ExplosionEvent;

/**
 * Server-side block-change hooks that mark nearby multiblock controllers dirty.
 * The controller re-checks on its next tick; a 20-tick safety sweep covers
 * changes that fire no event (e.g. an explosion path that only removes blocks).
 *
 * <p>No world scan happens here: {@link MultiblockService} keeps a per-level
 * controller index, so the cost is proportional to the number of controllers,
 * not to the size of the structure.</p>
 */
public final class MultiblockEvents
{
    private MultiblockEvents()
    {
    }

    public static void onBlockBreak(BlockEvent.BreakEvent event)
    {
        if (event == null) return;
        if (event.getLevel() instanceof Level level && !level.isClientSide())
            MultiblockService.markNear(level, event.getPos());
    }

    public static void onEntityPlace(BlockEvent.EntityPlaceEvent event)
    {
        if (event == null) return;
        if (event.getLevel() instanceof Level level && !level.isClientSide())
            MultiblockService.markNear(level, event.getPos());
    }

    public static void onExplosion(ExplosionEvent.Detonate event)
    {
        if (event == null) return;
        Level level = event.getLevel();
        if (level == null || level.isClientSide()) return;
        int budget = 256;
        for (BlockPos pos : event.getAffectedBlocks())
        {
            if (budget-- <= 0) break;
            MultiblockService.markNear(level, pos);
        }
    }
}
