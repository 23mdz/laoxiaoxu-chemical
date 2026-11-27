package com.chemical.blockentity;

import com.chemical.block.PipeBlock;
import com.chemical.block.PumpBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Create-style pipe pressure model.
 *
 * <p>Like Create's fluid pipes, pipes move nothing by themselves: a pump must
 * supply pressure, and a single pump can only push through
 * {@link #MAX_PRESSURE_DISTANCE} blocks of pipe. Any pump sitting on the
 * network acts as a repeater and re-pressurises the line, so longer lines
 * need booster pumps.</p>
 */
public final class PipeNetwork
{
    /** One pump pressurises at most this many pipe blocks (Create uses 16). */
    public static final int MAX_PRESSURE_DISTANCE = 16;

    private PipeNetwork()
    {
    }

    /**
     * Pressure-aware scan of the network touching {@code source}.
     * Returns every pump reachable from {@code source} together with the
     * pressure distance (pipe blocks since the last pump) at that point.
     * Distances always stay within {@link #MAX_PRESSURE_DISTANCE}: segments
     * beyond the limit are simply not traversed.
     */
    public static Map<BlockPos, Integer> scan(Level level, BlockPos source)
    {
        Map<BlockPos, Integer> result = new HashMap<>();
        Set<BlockPos> expandedPumps = new HashSet<>();
        Set<BlockPos> visitedPipes = new HashSet<>();
        ArrayDeque<Node> queue = new ArrayDeque<>();

        queue.add(new Node(source, 0));
        expandedPumps.add(source);

        while (!queue.isEmpty())
        {
            Node node = queue.poll();
            for (Direction dir : Direction.values())
            {
                BlockPos next = node.pos.relative(dir);
                int distance = node.distance + 1;
                if (distance > MAX_PRESSURE_DISTANCE) continue; // pressure exhausted

                if (level.getBlockState(next).getBlock() instanceof PumpBlock)
                {
                    // another pump: pressure refreshes here (repeater)
                    result.merge(next, distance, Math::min);
                    if (expandedPumps.add(next))
                        queue.add(new Node(next, 0));
                }
                else if (PipeBlock.isPipe(level, next) && visitedPipes.add(next))
                {
                    queue.add(new Node(next, distance));
                }
            }
        }
        return result;
    }

    /** True when a path with valid pressure between the two pumps exists. */
    public static boolean reachable(Level level, BlockPos from, BlockPos to)
    {
        return scan(level, from).containsKey(to);
    }

    /**
     * Every pressure node of the network touching {@code source} whose
     * pipe-side end is open to the air. Used for leak effects at dead ends.
     */
    public static List<BlockPos> openEnds(Level level, BlockPos source)
    {
        Set<BlockPos> pipes = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        for (Direction dir : Direction.values())
        {
            BlockPos n = source.relative(dir);
            if (PipeBlock.isPipe(level, n) && pipes.add(n)) queue.add(n);
        }
        List<BlockPos> ends = new ArrayList<>();
        while (!queue.isEmpty())
        {
            BlockPos p = queue.poll();
            for (Direction dir : Direction.values())
            {
                BlockPos n = p.relative(dir);
                if (PipeBlock.isPipe(level, n))
                {
                    if (pipes.add(n)) queue.add(n);
                }
                else if (level.isEmptyBlock(n))
                {
                    ends.add(n);
                }
            }
        }
        return ends;
    }

    private record Node(BlockPos pos, int distance)
    {
    }
}
