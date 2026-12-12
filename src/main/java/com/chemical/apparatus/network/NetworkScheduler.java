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
    /** A stale network is detected at most this many ticks late (1 s). */
    private static final int STALE_SWEEP_TICKS = 20;
    /** The shared total budget is inspected every 20 scheduler ticks. */
    private static final int BUDGET_CHECK_TICKS = 20;
    /** At most one over-budget warning per minute (1200 game ticks). */
    private static final long BUDGET_WARN_INTERVAL_TICKS = 1200;

    private static final Map<Level, LevelState> STATES = Collections.synchronizedMap(new WeakHashMap<>());
    private static long totalScans; // for self-tests / debug
    private static long totalTicks;
    private static long budgetCheckTicks;
    private static long lastBudgetWarnTick = -1;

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
        int tickCounter;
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
        checkTotalBudget(level);
        LevelState state = STATES.get(level);
        if (state == null) return;

        long start = System.nanoTime();
        try
        {
            tickTracked(level, state, start);
        }
        finally
        {
            // Read-only statistic (design-platform-quality §4 C): the budget never
            // changes what the network pass does, it only feeds /chemical budgets.
            com.chemical.chemistry.quality.BudgetGovernor.recordNanos(
                    com.chemical.chemistry.quality.BudgetRegistry.NETWORK,
                    System.nanoTime() - start);
        }
    }

    /**
     * design-platform-quality §4 C: every {@value #BUDGET_CHECK_TICKS} scheduler
     * ticks compare the summed system averages with the shared
     * {@code total_max_ms_per_tick}. The warning is advisory only and
     * rate-limited to one per minute: no network is skipped or throttled.
     */
    private static void checkTotalBudget(Level level)
    {
        budgetCheckTicks++;
        if (budgetCheckTicks % BUDGET_CHECK_TICKS != 0) return;
        if (!com.chemical.chemistry.quality.BudgetGovernor.totalOverBudget()) return;
        long gameTime = level.getGameTime();
        if (lastBudgetWarnTick >= 0 && gameTime - lastBudgetWarnTick < BUDGET_WARN_INTERVAL_TICKS)
            return;
        lastBudgetWarnTick = gameTime;
        StringBuilder systems = new StringBuilder();
        for (com.chemical.chemistry.quality.BudgetGovernor.View view
                : com.chemical.chemistry.quality.BudgetGovernor.views())
        {
            if (view.averageMs() <= 0.0) continue;
            if (systems.length() > 0) systems.append(", ");
            systems.append(view.system()).append('=').append(formatMillis(view.averageMs()));
            if (view.degraded()) systems.append(" (degraded)");
        }
        ChemicalMod.LOGGER.warn(
                "Tick budget over: {} ms/tick > {} ms/tick (total_max_ms_per_tick); {}",
                formatMillis(com.chemical.chemistry.quality.BudgetGovernor.totalMillis()),
                formatMillis(com.chemical.chemistry.quality.BudgetRegistry.totalMaxMsPerTick()),
                systems);
    }

    /** Three-decimal millisecond text for the over-budget warning. */
    private static String formatMillis(double millis)
    {
        return String.format(java.util.Locale.ROOT, "%.3f", millis);
    }

    /** The pre-budget tick body; separate so the measurement covers all of it. */
    private static void tickTracked(Level level, LevelState state, long start)
    {
        if (!state.dirty.isEmpty())
            rebuild(level, state);

        int active = 0;
        int nodes = 0;
        state.tickCounter++;
        // node existence only needs a safety sweep: every placement/removal calls
        // invalidate(), and a full getBlockEntity walk per node per tick was the
        // biggest constant cost of idle networks
        boolean verify = state.tickCounter % STALE_SWEEP_TICKS == 0;
        Iterator<ApparatusNetwork> iterator = state.networks.iterator();
        while (iterator.hasNext())
        {
            ApparatusNetwork network = iterator.next();
            try
            {
                if (verify && !network.stillValid(level))
                {
                    // a node vanished without an invalidate (chunk reload, /setblock,
                    // removed pump): drop the stale network *and* queue its surviving
                    // positions so the component is discovered again
                    iterator.remove();
                    for (BlockPos pos : network.nodePositions())
                        if (nodeAt(level, pos) != null) invalidate(level, pos);
                    continue;
                }
                network.recomputeActive();
                // never tick a network that spans an unloaded chunk: the legacy
                // pass would move fluid into/out of stale block entities, and a
                // chunk lookup would force-load it (P3.3 unload rule)
                if (network.hasUnloadedNodes(level))
                {
                    nodes += network.nodeCount();
                    continue;
                }
                if (network.active())
                {
                    network.tick(level);
                    active++;
                }
                nodes += network.nodeCount();
            }
            catch (RuntimeException e)
            {
                iterator.remove();
                ChemicalMod.LOGGER.error("Dropping faulty apparatus network {}", network, e);
            }
        }
        totalTicks++;

        state.lastTickNs = System.nanoTime() - start;
        state.lastTickNetworks = active;
        state.lastTickNodes = nodes;

        // P3.3-MC: the flowsheet scheduler observes the same networks (chunk
        // unload pausing, dirty recompiles, fixed 0.5 s solve steps). It runs
        // after the legacy pass so it always sees the newest rebuilt networks.
        com.chemical.apparatus.flowsheet.FlowsheetScheduler.tick(level);
    }

    /**
     * Read-only live view of the networks tracked for {@code level}. Used by
     * the P3.3 flowsheet adapter; callers must not modify it.
     */
    public static java.util.List<ApparatusNetwork> networks(Level level)
    {
        LevelState state = level == null ? null : STATES.get(level);
        if (state == null) return java.util.List.of();
        return java.util.Collections.unmodifiableList(state.networks);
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
            addNetwork(state, network);
        }
    }

    /**
     * Adds a freshly scanned network, replacing every older network it overlaps.
     * Comparing only identical node sets left an overlapping (chunk-truncated)
     * copy alive next to the new one, so shared edges were flowed twice.
     */
    private static void addNetwork(LevelState state, ApparatusNetwork network)
    {
        state.networks.removeIf(existing -> existing.overlaps(network));
        network.recomputeActive();
        network.notifyTopologyChanged();
        state.networks.add(network);
        totalScans++;
        if (state.networks.size() > MAX_NETWORKS_PER_LEVEL)
        {
            // evict the oldest networks instead of wiping the whole cache: a
            // wipe stopped every untouched network from being ticked again
            int evicted = 0;
            while (state.networks.size() > MAX_NETWORKS_PER_LEVEL)
            {
                state.networks.remove(0);
                evicted++;
            }
            ChemicalMod.LOGGER.warn("Too many apparatus networks ({} max): evicted {} idle network(s); "
                    + "large bases may need to rebuild a network after a block change",
                    MAX_NETWORKS_PER_LEVEL, evicted);
        }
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
        for (ApparatusNetwork existing : state.networks)
            if (existing.overlaps(network)) return existing;
        network.recomputeActive();
        state.networks.add(network);
        totalScans++;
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
        com.chemical.apparatus.flowsheet.FlowsheetScheduler.resetForTests(level);
        totalScans = 0;
        totalTicks = 0;
        budgetCheckTicks = 0;
        lastBudgetWarnTick = -1;
    }

    /**
     * Drops the cached state of a level that is being unloaded. The values hold
     * block entities which hold their {@link Level}, so a WeakHashMap alone can
     * never collect the old level (value -> key retention).
     */
    public static void unload(Level level)
    {
        if (level != null)
        {
            com.chemical.apparatus.flowsheet.FlowsheetScheduler.unload(level);
            STATES.remove(level);
        }
    }

    /** Logs the standard debug line once (used by the self-test). */
    public static void logSummary(Level level)
    {
        ChemicalMod.LOGGER.info("[NETWORK] {}", summary(level));
    }
}
