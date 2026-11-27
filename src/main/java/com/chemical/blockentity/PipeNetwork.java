package com.chemical.blockentity;

import com.chemical.block.PipeBlock;
import com.chemical.block.PumpBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pipe network helpers: BFS through connected {@link PipeBlock}s, collecting
 * pumps attached to the network.
 */
public final class PipeNetwork
{
    private PipeNetwork()
    {
    }

    /**
     * All pump positions in the pipe network that {@code start} touches.
     * {@code start} should be a pump position; its pipe neighbours are the
     * BFS seeds, and pumps adjacent to any visited pipe are collected.
     */
    public static List<BlockPos> findPumps(Level level, BlockPos start)
    {
        Set<BlockPos> visited = new HashSet<>();
        Set<BlockPos> pumps = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        for (Direction dir : Direction.values())
        {
            BlockPos n = start.relative(dir);
            if (PipeBlock.isPipe(level, n)) queue.add(n);
        }
        while (!queue.isEmpty())
        {
            BlockPos p = queue.poll();
            if (!visited.add(p)) continue;
            for (Direction dir : Direction.values())
            {
                BlockPos n = p.relative(dir);
                if (PipeBlock.isPipe(level, n))
                    queue.add(n);
                else if (level.getBlockState(n).getBlock() instanceof PumpBlock)
                    pumps.add(n);
            }
        }
        return new ArrayList<>(pumps);
    }
}
