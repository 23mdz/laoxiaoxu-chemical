package com.chemical.chemistry.quality;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runtime side of the unified tick budget table: it records one sample per
 * system tick, keeps a rolling average, and flips a system to degraded after
 * {@code degrade_after_ticks} consecutive samples above its
 * {@code max_ms_per_tick} (design-platform-quality §4 C).
 *
 * <p>It solves the "a slow system has no graceful fallback" problem without ever
 * touching the caller's control flow: call sites only add one
 * {@code System.nanoTime()} pair and ask {@link #isDegraded} before doing their
 * optional work. {@link #factor} exposes the configured
 * {@code degrade_factor} while degraded (1.0 otherwise) for systems that can
 * scale work instead of skipping it.</p>
 *
 * <p>Invariants: state is keyed by a known system id; a degraded system leaves
 * that state after the same number of consecutive below-budget samples; a
 * successful {@link BudgetRegistry#reload()} (new table generation) discards all
 * runtime state at the next access. The governor never throws: unknown systems,
 * NaN/negative samples and class-loading surprises are swallowed, because it runs
 * inside server ticks.</p>
 *
 * <p>Threading: the server tick thread is the only writer, but the command and
 * telemetry may read from another thread, so every access is synchronized on one
 * lock. Pure Java, no Minecraft import; the JUnit suite drives it directly.</p>
 */
public final class BudgetGovernor
{
    /** Rolling-average window in samples (one sample per record call). */
    public static final int WINDOW = 20;

    /** Immutable per-system snapshot for {@code /chemical budgets}. */
    public record View(String system, double maxMsPerTick, double averageMs, double lastMs,
                       long samples, long overBudgetSamples, boolean degraded, double factor)
    {
    }

    private static final class State
    {
        final double[] window = new double[WINDOW];
        int windowIndex;
        int windowCount;
        double lastMs;
        long samples;
        long overBudgetSamples;
        int consecutiveOver;
        int consecutiveUnder;
        boolean degraded;
    }

    private static final Object LOCK = new Object();
    private static final Map<String, State> STATES = new LinkedHashMap<>();
    private static int tableGeneration = -1;

    private BudgetGovernor()
    {
    }

    /**
     * Records one sample of {@code system}, in milliseconds. Unknown systems and
     * non-finite / negative samples are ignored; the method never throws.
     */
    public static void record(String system, double millis)
    {
        try
        {
            if (!Double.isFinite(millis) || millis < 0.0) return;
            synchronized (LOCK)
            {
                BudgetRegistry.Budget budget = BudgetRegistry.budget(system).orElse(null);
                if (budget == null) return;
                syncTable();
                State state = STATES.computeIfAbsent(budget.system(), key -> new State());
                update(state, budget, millis);
            }
        }
        catch (Throwable ignored)
        {
            // Runs inside a server tick: a budget bookkeeping failure must never
            // escape into the game loop.
        }
    }

    /** Records a nanosecond measurement; convenience for the tick call sites. */
    public static void recordNanos(String system, long nanos)
    {
        record(system, nanos / 1_000_000.0);
    }

    /** True once the system stayed over budget for {@code degrade_after_ticks}. */
    public static boolean isDegraded(String system)
    {
        try
        {
            synchronized (LOCK)
            {
                BudgetRegistry.Budget budget = BudgetRegistry.budget(system).orElse(null);
                if (budget == null) return false;
                syncTable();
                State state = STATES.get(budget.system());
                return state != null && state.degraded;
            }
        }
        catch (Throwable ignored)
        {
            return false;
        }
    }

    /**
     * Effective work factor: the configured {@code degrade_factor} while
     * degraded, otherwise 1.0. Unknown systems also return 1.0.
     */
    public static double factor(String system)
    {
        try
        {
            synchronized (LOCK)
            {
                BudgetRegistry.Budget budget = BudgetRegistry.budget(system).orElse(null);
                if (budget == null) return 1.0;
                syncTable();
                State state = STATES.get(budget.system());
                return state != null && state.degraded ? budget.degradeFactor() : 1.0;
            }
        }
        catch (Throwable ignored)
        {
            return 1.0;
        }
    }

    /** Rolling average over the last {@link #WINDOW} samples; 0 before any sample. */
    public static double averageMs(String system)
    {
        try
        {
            synchronized (LOCK)
            {
                BudgetRegistry.Budget budget = BudgetRegistry.budget(system).orElse(null);
                if (budget == null) return 0.0;
                syncTable();
                State state = STATES.get(budget.system());
                return state == null ? 0.0 : average(state);
            }
        }
        catch (Throwable ignored)
        {
            return 0.0;
        }
    }

    /**
     * Sum of every known system's rolling average, ms per tick: the current
     * shared-budget workload. Systems without samples contribute 0.
     */
    public static double totalMillis()
    {
        try
        {
            synchronized (LOCK)
            {
                syncTable();
                return totalAverageLocked();
            }
        }
        catch (Throwable ignored)
        {
            return 0.0;
        }
    }

    /**
     * True when {@link #totalMillis()} exceeds the shared
     * {@link BudgetRegistry#totalMaxMsPerTick()}. Advisory only: callers warn,
     * the governor never stops or throttles a system for it.
     */
    public static boolean totalOverBudget()
    {
        try
        {
            synchronized (LOCK)
            {
                syncTable();
                return totalAverageLocked() > BudgetRegistry.totalMaxMsPerTick();
            }
        }
        catch (Throwable ignored)
        {
            return false;
        }
    }

    /** Most recent sample, ms; 0 before any sample. */
    public static double lastMs(String system)
    {
        try
        {
            synchronized (LOCK)
            {
                BudgetRegistry.Budget budget = BudgetRegistry.budget(system).orElse(null);
                if (budget == null) return 0.0;
                syncTable();
                State state = STATES.get(budget.system());
                return state == null ? 0.0 : state.lastMs;
            }
        }
        catch (Throwable ignored)
        {
            return 0.0;
        }
    }

    /** Number of recorded samples (for the command output / diagnostics). */
    public static long samples(String system)
    {
        try
        {
            synchronized (LOCK)
            {
                BudgetRegistry.Budget budget = BudgetRegistry.budget(system).orElse(null);
                if (budget == null) return 0L;
                syncTable();
                State state = STATES.get(budget.system());
                return state == null ? 0L : state.samples;
            }
        }
        catch (Throwable ignored)
        {
            return 0L;
        }
    }

    /** One immutable row per system in data order, for {@code /chemical budgets}. */
    public static List<View> views()
    {
        try
        {
            synchronized (LOCK)
            {
                syncTable();
                List<View> rows = new ArrayList<>();
                for (BudgetRegistry.Budget budget : BudgetRegistry.systems())
                {
                    State state = STATES.get(budget.system());
                    boolean degraded = state != null && state.degraded;
                    rows.add(new View(budget.system(), budget.maxMsPerTick(),
                            state == null ? 0.0 : average(state),
                            state == null ? 0.0 : state.lastMs,
                            state == null ? 0L : state.samples,
                            state == null ? 0L : state.overBudgetSamples,
                            degraded,
                            degraded ? budget.degradeFactor() : 1.0));
                }
                return Collections.unmodifiableList(rows);
            }
        }
        catch (Throwable ignored)
        {
            return List.of();
        }
    }

    /** Drops every runtime counter; used by reloads and the self-tests. */
    public static void reset()
    {
        try
        {
            synchronized (LOCK)
            {
                STATES.clear();
                tableGeneration = BudgetRegistry.generation();
            }
        }
        catch (Throwable ignored)
        {
            // see record(): never escape into the server tick
        }
    }

    private static void syncTable()
    {
        int generation = BudgetRegistry.generation();
        if (generation != tableGeneration)
        {
            tableGeneration = generation;
            STATES.clear();
        }
    }

    private static void update(State state, BudgetRegistry.Budget budget, double millis)
    {
        state.lastMs = millis;
        state.samples++;
        boolean over = budget.checkEnabled() && millis > budget.maxMsPerTick();
        if (over) state.overBudgetSamples++;

        state.window[state.windowIndex] = millis;
        state.windowIndex = (state.windowIndex + 1) % WINDOW;
        if (state.windowCount < WINDOW) state.windowCount++;

        if (over)
        {
            state.consecutiveOver++;
            state.consecutiveUnder = 0;
        }
        else
        {
            state.consecutiveOver = 0;
            state.consecutiveUnder++;
        }

        if (!state.degraded)
        {
            if (budget.checkEnabled()
                    && state.consecutiveOver >= budget.degradeAfterTicks())
            {
                state.degraded = true;
                state.consecutiveUnder = 0;
            }
        }
        else if (!over && state.consecutiveUnder >= budget.degradeAfterTicks())
        {
            state.degraded = false;
            state.consecutiveOver = 0;
        }
    }

    private static double totalAverageLocked()
    {
        double sum = 0.0;
        for (BudgetRegistry.Budget budget : BudgetRegistry.systems())
        {
            State state = STATES.get(budget.system());
            if (state != null) sum += average(state);
        }
        return sum;
    }

    private static double average(State state)
    {
        if (state.windowCount == 0) return 0.0;
        double sum = 0.0;
        for (int i = 0; i < state.windowCount; i++) sum += state.window[i];
        return sum / state.windowCount;
    }
}
