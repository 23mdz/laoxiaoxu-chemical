package com.chemical.apparatus.flowsheet;

import com.chemical.ChemicalMod;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.flowsheet.impl.SequentialSolver;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * Minecraft adapter between the world apparatus graphs and the P3 flowsheet
 * core.
 *
 * <p>Per server level it discovers the networks already maintained by
 * {@link NetworkScheduler}, compiles each into a {@link
 * com.chemical.core.flowsheet.impl.CompiledFlowsheet} and advances them with a
 * fixed simulation step:</p>
 *
 * <ul>
 *   <li><b>fixed step</b>: {@link #STEP_TICKS} game ticks equal {@value
 *       #FIXED_STEP_SECONDS} simulated seconds. Simulation time advances only
 *       with completed game ticks, never with wall-clock time, so server lag
 *       cannot change a result. At most {@link #MAX_SUBSTEPS_PER_TICK} steps are
 *       run per tick; the rest is dropped with a diagnostic.</li>
 *   <li><b>dirty recompiles</b>: a changed network (block placed/removed) or a
 *       changed device parameter rebuilds/re-solves; an idle network sleeps.</li>
 *   <li><b>unloaded chunks</b>: a network with one device in an unloaded chunk
 *       becomes {@link SolveStatus#PAUSED_UNLOADED}; the per-device holdup stays
 *       in memory, no chunk is force-loaded, and the topology is verified when
 *       the chunks reload.</li>
 *   <li><b>commit mode</b>: observation (the default) solves and reports the
 *       flowsheet without writing to the world; commit mode hands hydraulic
 *       transport to the device models and suspends the legacy flow pass.</li>
 *   <li><b>commit default (P2.11)</b>: the first time a level is seen the
 *       {@link FlowsheetWorldData level record} fixes the default once: a
 *       freshly generated level starts in commit mode when
 *       {@link FlowsheetDefaults#commitNewWorlds()} is on and the level is
 *       younger than {@link FlowsheetDefaults#NEW_WORLD_TICKS}; an existing
 *       save stays in observation mode.</li>
 * </ul>
 *
 * <p>The scheduler is called from {@link NetworkScheduler#tick(Level)} and is
 * cheap when nothing changed.</p>
 */
public final class FlowsheetScheduler
{
    /** Game ticks per fixed simulation step (20 ticks = 1 s, so this is 0.5 s). */
    public static final int STEP_TICKS = 10;
    /** Seconds advanced by one fixed step. */
    public static final double FIXED_STEP_SECONDS = 0.5;
    /** Catch-up bound: a very late scheduler never runs an unbounded step burst. */
    public static final int MAX_SUBSTEPS_PER_TICK = 4;

    private static final Map<Level, LevelState> LEVELS =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static long totalSteps;
    private static long totalSolves;
    private static long totalCompiles;

    private FlowsheetScheduler()
    {
    }

    /** Per-level scheduler state: one solver and one run per world network. */
    private static final class LevelState
    {
        final SequentialSolver solver = new SequentialSolver();
        final List<FlowsheetRun> runs = new ArrayList<>();
        /**
         * Level-wide commit switch set by {@code /chemical flowsheet commit}
         * from a player-less source (console/RCON/command block). It applies to
         * every run of the level, including networks compiled later.
         */
        boolean defaultCommitMode;
        int ticks;
        long lastTickNs;
    }

    // --------------------------------------------------------------- drive ----

    /** Called once per server level tick from the apparatus network scheduler. */
    public static void tick(Level level)
    {
        if (level == null || level.isClientSide) return;
        List<ApparatusNetwork> networks = NetworkScheduler.networks(level);
        LevelState state = LEVELS.get(level);
        if (state == null)
        {
            // P2.11: the state (and with it the commit default of the level) is
            // created on the first tick, before the first apparatus network, so
            // the gameTime heuristic can still recognise a fresh world.
            state = newLevelState(level);
            LEVELS.put(level, state);
        }
        if (networks.isEmpty() && state.runs.isEmpty()) return;
        long started = System.nanoTime();
        try
        {
            reconcile(level, state, networks);
            for (FlowsheetRun run : state.runs)
            {
                try
                {
                    run.tick(level, state.solver);
                }
                catch (RuntimeException exception)
                {
                    // one broken network must never break the server tick
                    ChemicalMod.LOGGER.error("Flowsheet run '{}' threw on tick", run.anchor(), exception);
                }
            }
            state.ticks++;
        }
        catch (RuntimeException exception)
        {
            ChemicalMod.LOGGER.error("Flowsheet scheduler threw for level {}", level.dimension().location(), exception);
        }
        state.lastTickNs = System.nanoTime() - started;
    }

    /**
     * Creates the scheduler state of one level and applies its P2.11 commit
     * default. The decision is stored once in {@link FlowsheetWorldData} and
     * reused on later state creations (dimension unload, self-test reset).
     */
    private static LevelState newLevelState(Level level)
    {
        LevelState state = new LevelState();
        if (level instanceof ServerLevel serverLevel)
        {
            FlowsheetWorldData data = FlowsheetWorldData.get(serverLevel);
            if (!data.initialized())
            {
                long gameTime = level.getGameTime();
                boolean commitDefault = FlowsheetDefaults.commitDefaultForNewWorld(gameTime);
                data.initialize(commitDefault);
                data.setDirty();
                ChemicalMod.LOGGER.info(
                        "Flowsheet commit default for {}: {} (gameTime {}, new-world threshold {})",
                        level.dimension().location(), commitDefault ? "COMMIT" : "OBSERVE",
                        gameTime, FlowsheetDefaults.NEW_WORLD_TICKS);
            }
            state.defaultCommitMode = data.commitDefault();
        }
        return state;
    }

    private static void reconcile(Level level, LevelState state, List<ApparatusNetwork> networks)
    {
        java.util.Set<FlowsheetRun> matched = java.util.Collections.newSetFromMap(
                new java.util.IdentityHashMap<>());
        for (ApparatusNetwork network : networks)
        {
            if (network.nodeCount() == 0) continue;
            FlowsheetRun run = null;
            for (FlowsheetRun candidate : state.runs)
            {
                if (matched.contains(candidate)) continue;
                if (candidate.overlaps(network))
                {
                    run = candidate;
                    break;
                }
            }
            if (run == null)
            {
                run = new FlowsheetRun();
                state.runs.add(run);
            }
            matched.add(run);
            run.bind(network);
            if (run.needsCompile())
            {
                run.compile(level);
                totalCompiles++;
            }
            if (state.defaultCommitMode && !run.commitMode())
            {
                run.setCommitMode(level, true);
            }
        }
        // runs without a matching live network are dropped and their pump/
        // network flags are released back to the legacy pass
        state.runs.removeIf(run ->
        {
            if (matched.contains(run)) return false;
            run.release();
            return true;
        });
    }

    // -------------------------------------------------------------- access ----

    /** All runs currently tracked for a level (empty when none). */
    public static List<FlowsheetRun> runs(Level level)
    {
        LevelState state = level == null ? null : LEVELS.get(level);
        if (state == null) return List.of();
        return List.copyOf(state.runs);
    }

    public static int runCount(Level level)
    {
        LevelState state = level == null ? null : LEVELS.get(level);
        return state == null ? 0 : state.runs.size();
    }

    /** Run containing {@code pos}; compiles the network on demand for commands. */
    public static Optional<FlowsheetRun> runAt(Level level, BlockPos pos)
    {
        if (level == null || pos == null) return Optional.empty();
        LevelState state = LEVELS.get(level);
        if (state != null)
        {
            for (FlowsheetRun run : state.runs)
            {
                if (run.positions().contains(pos)) return Optional.of(run);
            }
        }
        // commands may be used before the next scheduler tick: compile now
        if (!level.isLoaded(pos)) return Optional.empty();
        ApparatusNetwork network = NetworkScheduler.networkAt(level, pos);
        if (network == null) return Optional.empty();
        return runFor(level, network);
    }

    /** Finds or compiles the run for an existing network object. */
    public static Optional<FlowsheetRun> runFor(Level level, ApparatusNetwork network)
    {
        if (level == null || network == null) return Optional.empty();
        LevelState state = LEVELS.computeIfAbsent(level, FlowsheetScheduler::newLevelState);
        for (FlowsheetRun run : state.runs)
        {
            if (run.overlaps(network)) return Optional.of(run);
        }
        FlowsheetRun run = new FlowsheetRun();
        run.bind(network);
        run.compile(level);
        state.runs.add(run);
        totalCompiles++;
        if (state.defaultCommitMode) run.setCommitMode(level, true);
        return Optional.of(run);
    }

    /**
     * Runs for every loaded network of the level, compiling the ones that have
     * not been seen by a scheduler tick yet. Console/RCON commands use this to
     * operate without a player context.
     */
    public static List<FlowsheetRun> ensureRuns(Level level)
    {
        if (level == null) return List.of();
        LevelState state = LEVELS.computeIfAbsent(level, FlowsheetScheduler::newLevelState);
        for (ApparatusNetwork network : NetworkScheduler.networks(level))
        {
            if (network.nodeCount() > 0) runFor(level, network);
        }
        return List.copyOf(state.runs);
    }

    /**
     * Level-wide commit switch used by a player-less command source (console,
     * RCON, command block). Applies to every currently loaded network and to
     * networks compiled later on the same level.
     *
     * @return the number of networks the switch was applied to
     */
    public static int setLevelCommitMode(Level level, boolean enabled)
    {
        if (level == null) return 0;
        LevelState state = LEVELS.computeIfAbsent(level, FlowsheetScheduler::newLevelState);
        state.defaultCommitMode = enabled;
        List<FlowsheetRun> runs = ensureRuns(level);
        for (FlowsheetRun run : runs) run.setCommitMode(level, enabled);
        return runs.size();
    }

    /** True when the level-wide commit switch is on. */
    public static boolean levelCommitMode(Level level)
    {
        LevelState state = level == null ? null : LEVELS.get(level);
        return state != null && state.defaultCommitMode;
    }

    /**
     * Recompiles every flowsheet network of the level (console/RCON
     * {@code /chemical flowsheet compile}).
     *
     * @return the number of recompiled networks
     */
    public static int recompileAll(Level level)
    {
        List<FlowsheetRun> runs = ensureRuns(level);
        int count = 0;
        for (FlowsheetRun run : runs)
        {
            try
            {
                run.compile(level);
                count++;
            }
            catch (RuntimeException exception)
            {
                ChemicalMod.LOGGER.error("Flowsheet recompile of '{}' failed", run.anchor(), exception);
            }
        }
        return count;
    }

    /** Streams of the last solve for one run. */
    public static com.chemical.core.stream.impl.SimpleStreamTable streamTable(Level level, FlowsheetRun run)
    {
        LevelState state = level == null ? null : LEVELS.get(level);
        if (state == null || run == null) return new com.chemical.core.stream.impl.SimpleStreamTable();
        return run.streamTable(state.solver);
    }

    /**
     * Enables/disables commit mode for the network containing {@code pos}.
     *
     * @return true when a run was found/compiled
     */
    public static boolean setCommitMode(Level level, BlockPos pos, boolean enabled)
    {
        Optional<FlowsheetRun> run = runAt(level, pos);
        if (run.isEmpty()) return false;
        run.get().setCommitMode(level, enabled);
        return true;
    }

    public static boolean commitMode(Level level, BlockPos pos)
    {
        return runAt(level, pos).map(FlowsheetRun::commitMode).orElse(false);
    }

    /** Forces a full topology recompile of the network containing {@code pos}. */
    public static boolean forceRecompile(Level level, BlockPos pos)
    {        Optional<FlowsheetRun> run = runAt(level, pos);
        if (run.isEmpty())
        {
            Optional<FlowsheetRun> fresh = Optional.empty();
            if (level != null && pos != null && level.isLoaded(pos))
            {
                ApparatusNetwork network = NetworkScheduler.networkAt(level, pos);
                if (network != null) fresh = runFor(level, network);
            }
            run = fresh;
        }
        run.ifPresent(value -> value.compile(level));
        return run.isPresent();
    }

    /**
     * Diagnostic/self-test hook: forces the network containing {@code pos} into
     * the {@link SolveStatus#PAUSED_UNLOADED} state (holdup kept, no force
     * load). The next scheduler tick verifies the topology and resumes.
     */
    public static boolean pauseForUnload(Level level, BlockPos pos)
    {
        Optional<FlowsheetRun> run = runAt(level, pos);
        run.ifPresent(FlowsheetRun::forceUnloadPause);
        return run.isPresent();
    }

    // -------------------------------------------------------------- lifecycle ----

    /** Drops all scheduler state of a level (dimension unload / server stop). */
    public static void unload(Level level)
    {
        LevelState state = level == null ? null : LEVELS.remove(level);
        if (state == null) return;
        for (FlowsheetRun run : state.runs) run.release();
        state.runs.clear();
    }

    /**
     * Clears all tracked state (self-tests) and re-establishes the OBSERVE
     * baseline the suites assert. Without the empty state the next scheduler
     * access would restore the level's stored P2.11 default, which is COMMIT in
     * a freshly generated self-test world.
     */
    public static void resetForTests(Level level)
    {
        unload(level);
        if (level != null && !level.isClientSide)
        {
            LevelState baseline = new LevelState();
            baseline.defaultCommitMode = false;
            LEVELS.put(level, baseline);
        }
        totalSteps = 0;
        totalSolves = 0;
        totalCompiles = 0;
    }

    // --------------------------------------------------------------- stats ----

    public static long totalSteps()
    {
        return totalSteps;
    }

    public static long totalSolves()
    {
        return totalSolves;
    }

    public static long totalCompiles()
    {
        return totalCompiles;
    }

    /** Adds a completed fixed step to the global counters (from a run). */
    static void countStep()
    {
        totalSteps++;
        totalSolves++;
    }
}
