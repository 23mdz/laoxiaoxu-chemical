package com.chemical.blockentity;

import com.chemical.block.PipeBlock;
import com.chemical.block.PumpBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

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
    /** Scan results are reused for this many ticks (topology changes rarely). */
    private static final int SCAN_CACHE_TICKS = 40;
    private static final int ENDS_CACHE_TICKS = 60;

    /** Per-level, per-source cached scans (WeakHashMap so levels can be GC'd). */
    private static final Map<Level, Map<BlockPos, CachedScan>> SCAN_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Level, Map<BlockPos, CachedEnds>> ENDS_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    private record CachedScan(long tick, Map<BlockPos, Integer> results)
    {
    }

    private record CachedEnds(long tick, List<BlockPos> ends)
    {
    }

    private PipeNetwork()
    {
    }

    /**
     * Pressure-aware scan of the network touching {@code source}. Returns
     * every pump reachable from {@code source} together with the pressure
     * distance (pipe blocks since the last pump). Distances always stay
     * within {@link #MAX_PRESSURE_DISTANCE}: segments beyond the limit are
     * not traversed. Results are cached for {@link #SCAN_CACHE_TICKS}.
     */
    public static Map<BlockPos, Integer> scan(Level level, BlockPos source)
    {
        long tick = level.getGameTime();
        Map<BlockPos, CachedScan> perLevel = SCAN_CACHE.computeIfAbsent(level, l -> new HashMap<>());
        CachedScan cached = perLevel.get(source);
        if (cached != null && tick - cached.tick() < SCAN_CACHE_TICKS)
            return cached.results();

        Map<BlockPos, Integer> result = computeScan(level, source);
        perLevel.put(source, new CachedScan(tick, result));
        if (perLevel.size() > 256) perLevel.clear(); // avoid unbounded growth
        return result;
    }

    private static Map<BlockPos, Integer> computeScan(Level level, BlockPos source)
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
                    result.merge(next, distance, Math::min);
                    if (expandedPumps.add(next))
                        queue.add(new Node(next, 0)); // repeater: pressure refreshes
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
     * Pipe-side positions open to the air in the network touching
     * {@code source}; used for leak effects at dead ends. Cached briefly.
     */
    public static List<BlockPos> openEnds(Level level, BlockPos source)
    {
        long tick = level.getGameTime();
        Map<BlockPos, CachedEnds> perLevel = ENDS_CACHE.computeIfAbsent(level, l -> new HashMap<>());
        CachedEnds cached = perLevel.get(source);
        if (cached != null && tick - cached.tick() < ENDS_CACHE_TICKS)
            return cached.ends();

        List<BlockPos> ends = computeOpenEnds(level, source);
        perLevel.put(source, new CachedEnds(tick, ends));
        if (perLevel.size() > 256) perLevel.clear();
        return ends;
    }

    private static List<BlockPos> computeOpenEnds(Level level, BlockPos source)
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
