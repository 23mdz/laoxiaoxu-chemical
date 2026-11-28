package com.chemical.apparatus.network;

import com.chemical.ChemicalMod;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Per-level network cache. Topology is only rebuilt for positions that were
 * invalidated (placed/removed/changed blocks), and only active networks are
 * ticked - an idle network costs nothing per tick.
 */
public final class NetworkScheduler
{
    /** Rebuilds per tick are bounded so a big build does not spike one tick. */
    private static final int MAX_REBUILDS_PER_TICK = 64;
    private static final int MAX_NETWORKS_PER_LEVEL = 512;

    private static final Map<Level, LevelState> STATES = Collections.synchronizedMap(new WeakHashMap<>());
    private static long totalScans; // for self-tests / debug
    private static long totalTicks;

    private NetworkScheduler()
    {
    }

    public static final class LevelState
    {
        final List<ApparatusNetwork> networks = new ArrayList<>();
        final Set<BlockPos> dirty = new HashSet<>();
        long lastTickNs;
        int lastTickNetworks;
        int lastTickNodes;
    }

    public static NetworkNode nodeAt(Level level, BlockPos pos)
    {
        if (level == null) return null;
        return level.getBlockEntity(pos) instanceof NetworkNode node ? node : null;
    }

    /** Marks a block and its neighbours for a topology rebuild. */
    public static void invalidate(Level level, BlockPos pos)
    {
        if (level == null || level.isClientSide) return;
        LevelState state = STATES.computeIfAbsent(level, l -> new LevelState());
        state.dirty.add(pos.immutable());
        for (Direction dir : Direction.values())
            state.dirty.add(pos.relative(dir).immutable());
    }

    /** Called from the server level tick. Cheap when nothing is dirty. */
    public static void tick(Level level)
    {
        if (level == null || level.isClientSide) return;
        LevelState state = STATES.get(level);
        if (state == null) return;

        long start = System.nanoTime();

        if (!state.dirty.isEmpty())
            rebuild(level, state);

        int active = 0;
        int nodes = 0;
        for (ApparatusNetwork network : new ArrayList<>(state.networks))
        {
            if (!network.stillValid(level))
            {
                state.networks.remove(network);
                continue;
            }
            network.recomputeActive();
            if (network.active())
            {
                network.tick(level);
                active++;
            }
            nodes += network.nodeCount();
        }
        totalTicks++;

        state.lastTickNs = System.nanoTime() - start;
        state.lastTickNetworks = active;
        state.lastTickNodes = nodes;
    }

    private static void rebuild(Level level, LevelState state)
    {
        int rebuilt = 0;
        Iterator<BlockPos> it = state.dirty.iterator();
        while (it.hasNext() && rebuilt < MAX_REBUILDS_PER_TICK)
        {
            BlockPos seed = it.next();
            it.remove();
            rebuilt++;

            // a network touching the changed block is stale
            state.networks.removeIf(network -> network.contains(seed));

            ApparatusNetwork network = TopologyScanner.scan(level, seed);
            if (network == null || network.nodeCount() == 0) continue;
            boolean duplicate = false;
            for (ApparatusNetwork existing : state.networks)
                if (existing.sameNodes(network)) duplicate = true;
            if (duplicate) continue;
            network.recomputeActive();
            network.notifyTopologyChanged();
            state.networks.add(network);
            totalScans++;
        }
        if (state.networks.size() > MAX_NETWORKS_PER_LEVEL) state.networks.clear();
    }

    /** Network containing {@code pos}, scanning on demand (command / tests). */
    public static ApparatusNetwork networkAt(Level level, BlockPos pos)
    {
        if (level == null) return null;
        LevelState state = STATES.computeIfAbsent(level, l -> new LevelState());
        for (ApparatusNetwork network : state.networks)
            if (network.contains(pos)) return network;
        if (nodeAt(level, pos) == null) return null;
        ApparatusNetwork network = TopologyScanner.scan(level, pos);
        if (network == null) return null;
        boolean duplicate = false;
        for (ApparatusNetwork existing : state.networks)
            if (existing.sameNodes(network)) duplicate = true;
        if (!duplicate)
        {
            network.recomputeActive();
            state.networks.add(network);
            totalScans++;
        }
        return network;
    }

    public static int networkCount(Level level)
    {
        LevelState state = STATES.get(level);
        return state == null ? 0 : state.networks.size();
    }

    public static long lastTickCostNs(Level level)
    {
        LevelState state = STATES.get(level);
        return state == null ? 0 : state.lastTickNs;
    }

    public static long totalScans()
    {
        return totalScans;
    }

    public static long totalTicks()
    {
        return totalTicks;
    }

    public static String summary(Level level)
    {
        LevelState state = STATES.get(level);
        if (state == null) return "no networks tracked";
        return String.format("%d networks, %d active, %d nodes, last tick %d us",
                state.networks.size(), state.lastTickNetworks, state.lastTickNodes,
                state.lastTickNs / 1000);
    }

    /** Clears all tracked state (self-tests). */
    public static void resetForTests(Level level)
    {
        STATES.remove(level);
        totalScans = 0;
        totalTicks = 0;
    }

    /** Logs the standard debug line once (used by the self-test). */
    public static void logSummary(Level level)
    {
        ChemicalMod.LOGGER.info("[NETWORK] {}", summary(level));
    }
}
