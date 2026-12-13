package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.flowsheet.FlowsheetCompiler;
import com.chemical.apparatus.flowsheet.FlowsheetRun;
import com.chemical.apparatus.flowsheet.FlowsheetScheduler;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkEdge;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.block.PipeBlock;
import com.chemical.block.PumpBlock;
import com.chemical.blockentity.PipeBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.stream.impl.SimpleStreamTable;
import com.chemical.network.BalanceSnapshot;
import com.chemical.network.BalanceSnapshotBuilder;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec2;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * In-world acceptance tests for the P3.3-MC flowsheet adapter:
 *
 * <ol>
 *   <li>a real {@code vessel -> pump -> pipe -> vessel} network compiles into a
 *       Port Graph and moves exactly the material it accounts for (mass
 *       balance), driven by the fixed 0.5 s solve step;</li>
 *   <li>a stopped pump transports nothing and reports {@code NO_FLOW};</li>
 *   <li>a parameter change (pump RPM) forces an immediate re-solve;</li>
 *   <li>an invalid topology is reported as {@code INVALID_TOPOLOGY} with
 *       diagnostics instead of throwing;</li>
 *   <li>a chunk unload (forceload control) pauses the whole network as
 *       {@code PAUSED_UNLOADED}, keeps the Holdup and does not force-load the
 *       chunk; reloading verifies the topology and resumes;</li>
 *   <li>saving and reloading the block entities restores the Holdup;</li>
 *   <li>a topology change (pipe removed) recompiles the flowsheet.</li>
 * </ol>
 */
public final class FlowsheetSelfTest
{
    private static int FAILURES;
    private static ServerLevel level;
    /** Just outside the spawn chunk ticket radius so forceload control can unload it. */
    private static BlockPos base;
    private static int chunkX;
    private static int chunkZ;

    private FlowsheetSelfTest()
    {
    }

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }

    public static int run(ServerLevel serverLevel)
    {
        ChemicalMod.LOGGER.info("=== Chemical flowsheet (P3.3-MC) tests ===");
        level = serverLevel;
        try
        {
            // pick a chunk just outside the spawn ticket radius: it is quick to
            // generate, yet forceload control can genuinely unload it again
            BlockPos spawn = level.getSharedSpawnPos();
            chunkX = (spawn.getX() >> 4) + 16;
            chunkZ = (spawn.getZ() >> 4) + 16;
            base = new BlockPos(chunkX * 16 + 8, 100, chunkZ * 16 + 8);
            level.setChunkForced(chunkX, chunkZ, true);
            level.getChunk(chunkX, chunkZ); // generate/load the test chunk once
            clearArea();

            buildNetwork();
            NetworkScheduler.resetForTests(level);
            NetworkScheduler.invalidate(level, base);
            for (int i = 0; i < 4; i++) NetworkScheduler.tick(level);

            compileAndMassBalance();
            stoppedPumpReportsNoFlow();
            fixedStepIsDeterministic();
            parameterChangeResolvesImmediately();
            saveReloadKeepsHoldup();
            unloadPauseAndResume();
            highSpeedPumpTransport();
            idleNetworkSleeps();
            topologyErrorIsReported();
            topologyChangeRecompiles();
            consoleAndRconCommands();
        }
        catch (RuntimeException exception)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] flowsheet test threw", exception);
        }
        finally
        {
            try
            {
                level.setChunkForced(chunkX, chunkZ, false);
            }
            catch (RuntimeException ignored)
            {
                // hygiene only
            }
            ChemicalMod.LOGGER.info("=== flowsheet tests done, {} failure(s) ===", FAILURES);
        }
        return FAILURES;
    }

    // ------------------------------------------------------------- helpers ----

    private static Block blockOf(String apparatusId)
    {
        Item item = ChemicalRegistries.apparatusItem(apparatusId);
        if (!(item instanceof BlockItem blockItem))
            throw new IllegalStateException("not a block: " + apparatusId);
        return blockItem.getBlock();
    }

    private static void clearArea()
    {
        for (int x = -2; x <= 8; x++)
            for (int y = -2; y <= 3; y++)
                for (int z = -3; z <= 3; z++)
                    level.setBlockAndUpdate(base.offset(x, y, z), Blocks.AIR.defaultBlockState());
    }

    private static BlockPos vesselA()
    {
        return base;
    }

    private static BlockPos pumpPos()
    {
        return base.east();
    }

    private static BlockPos pipePos()
    {
        return base.east(2);
    }

    private static BlockPos vesselB()
    {
        return base.east(3);
    }

    /**
     * Places {@code vessel A - pump - pipe - vessel B}. The pump faces west, so
     * its intake is vessel A and its discharge is the pipe towards vessel B.
     */
    private static void buildNetwork()
    {
        Block vessel = blockOf("beaker");
        level.setBlockAndUpdate(vesselA(), vessel.defaultBlockState());
        BlockState pumpState = blockOf("pump").defaultBlockState()
                .setValue(PumpBlock.FACING, Direction.WEST)
                .setValue(PumpBlock.EXTRACT, true);
        level.setBlockAndUpdate(pumpPos(), pumpState);
        level.setBlockAndUpdate(pipePos(), blockOf("connecting_tube").defaultBlockState());
        PipeBlock.refreshConnections(level, pipePos());
        level.setBlockAndUpdate(vesselB(), vessel.defaultBlockState());
        if (level.getBlockEntity(vesselA()) instanceof VesselBlockEntity source)
            source.getContainer().insert("water", 150.0);
        if (level.getBlockEntity(pumpPos()) instanceof PumpBlockEntity pump)
            pump.setSpeedRpm(60);
        // the pipe state change above invalidates again; a final explicit
        // invalidate makes sure the scanner sees the complete build
        NetworkScheduler.invalidate(level, base);
    }

    private static VesselBlockEntity vesselAt(BlockPos pos)
    {
        return level.getBlockEntity(pos) instanceof VesselBlockEntity vessel ? vessel : null;
    }

    private static PumpBlockEntity pump()
    {
        return level.getBlockEntity(pumpPos()) instanceof PumpBlockEntity pump ? pump : null;
    }

    private static void tickNetwork(int ticks)
    {
        for (int i = 0; i < ticks; i++) NetworkScheduler.tick(level);
    }

    private static boolean hasCode(List<Diagnostic> diagnostics, String code)
    {
        for (Diagnostic diagnostic : diagnostics)
        {
            if (diagnostic.code().equals(code)) return true;
        }
        return false;
    }

    /** Distinct physical adjacencies (the scanner can store a pipe edge twice). */
    private static int physicalEdges(ApparatusNetwork network)
    {
        Set<String> pairs = new java.util.HashSet<>();
        for (NetworkEdge edge : network.edges())
        {
            long a = edge.a().asLong();
            long b = edge.b().asLong();
            pairs.add(a <= b ? a + ":" + b : b + ":" + a);
        }
        return pairs.size();
    }

    private static boolean hasReportCode(SolveReport report, String code)
    {
        return hasCode(report.diagnostics(), code);
    }

    private static double streamTotal(SimpleStreamTable table)
    {
        double total = 0.0;
        for (String name : table.names())
        {
            var stream = table.stream(name).orElse(null);
            if (stream != null) total += stream.totalMolarFlow();
        }
        return total;
    }

    // -------------------------------------------------------------- tests ----

    private static void compileAndMassBalance()
    {
        ApparatusNetwork network = NetworkScheduler.networkAt(level, base);
        check("test network discovered (vessel/pump/pipe/vessel): " + (network == null ? "none"
                        : network.nodeCount() + " nodes, " + physicalEdges(network) + " physical edges"),
                network != null && network.nodeCount() == 4 && physicalEdges(network) == 3);
        if (network == null) return;

        FlowsheetRun run = FlowsheetScheduler.runAt(level, base).orElse(null);
        check("world graph compiled into a flowsheet run", run != null && run.flowsheet() != null);
        if (run == null) return;
        check("compiled graph has 4 devices and 3 edges ("
                        + run.stats().nodes() + " devices, " + run.stats().edges() + " edges)",
                run.stats().nodes() == 4 && run.stats().edges() == 3
                        && run.flowsheet().devices().size() == 4
                        && run.flowsheet().edges().size() == 3);
        check("compiled graph contains 1 pump, 2 vessels and 1 pipe",
                run.stats().pumps() == 1 && run.stats().vessels() == 2 && run.stats().pipes() == 1);

        check("commit mode enables flowsheet transport", FlowsheetScheduler.setCommitMode(level, base, true));
        check("legacy pump transport suspended in commit mode",
                pump() != null && pump().isFlowsheetCommit());
        check("legacy network flow pass suspended", network.isFlowsheetManaged());

        // mass balance: A = 150 g water, B empty; 200 mL/s budget -> 100 mL per
        // 0.5 s step, so the whole charge moves in 2 steps (plus 2 settle steps)
        tickNetwork(40);
        run = FlowsheetScheduler.runAt(level, base).orElse(run);
        VesselBlockEntity a = vesselAt(vesselA());
        VesselBlockEntity b = vesselAt(vesselB());
        if (a == null || b == null)
        {
            check("vessels available for the mass balance", false);
            return;
        }
        PumpBlockEntity pump = pump();
        PipeBlockEntity pipe = (PipeBlockEntity) level.getBlockEntity(pipePos());
        double massA = a.getContainer().getMass("water");
        double massB = b.getContainer().getMass("water");
        double massPump = pump == null ? 0.0 : pump.getTank().getMass("water");
        double massPipe = pipe == null ? 0.0 : pipe.getBuffer().getMass("water");
        double total = massA + massB + massPump + massPipe;
        check(String.format("flowsheet moved water vessel A -> vessel B (A %.2f g, B %.2f g)", massA, massB),
                massB > 140.0 && massA < 1.0e-6);
        check(String.format("container -> pump -> container mass balance (%.6f g of 150 g)", total),
                Math.abs(total - 150.0) < 1.0e-6);
        check(String.format("pump and pipe holdups drained (pump %.4f g, pipe %.4f g)", massPump, massPipe),
                massPump < 1.0e-6 && massPipe < 1.0e-6);
        check("all steps converged (last status " + run.status() + ")", run.status() == SolveStatus.CONVERGED);
        check("SolveReport converged with one sequential pass",
                run.report().converged() && run.report().iterations() == 1);
        check("player-visible views render (topology/devices/edges/report/diagnostics)",
                !run.describeTopology().isEmpty() && !run.describeDevices().isEmpty()
                        && !run.describeEdges(FlowsheetScheduler.streamTable(level, run)).isEmpty()
                        && !run.describeReport().isEmpty() && !run.describeDiagnostics().isEmpty());

        SimpleStreamTable table = FlowsheetScheduler.streamTable(level, run);
        check("stream table carries the 3 edges (" + table.size() + ")", table.size() == 3);
        check("pump budget is 200 mL/s at 60 RPM",
                Math.abs(run.pumpBudgetMlPerS() - 200.0) < 1.0e-6);
        double design60 = 0.0;
        for (double design : run.designFlows().values()) design60 = Math.max(design60, design);
        check("60 RPM design flow is 200 mL/s (got " + String.format("%.1f", design60) + " mL/s)",
                Math.abs(design60 - 200.0) < 1.0e-6);

        balanceSnapshot();
    }

    /**
     * P3.8-2: the stream table / balance snapshot must work on a real
     * {@link ServerLevel} - the same record the GUI, the overlay and
     * {@code /chemical balance} render. Read-only: it never solves or commits.
     */
    private static void balanceSnapshot()
    {
        BalanceSnapshot snapshot = BalanceSnapshotBuilder.at(level, base, true);
        check("P3.8-2 balance snapshot found the network (status " + snapshot.status() + ")",
                snapshot.present() && "CONVERGED".equals(snapshot.status()));
        check("balance snapshot carries 4 devices and 3 streams ("
                        + snapshot.devices().size() + " devices, " + snapshot.streams().size()
                        + " streams)",
                snapshot.devices().size() == 4 && snapshot.streams().size() == 3);
        String text = String.join("\n", snapshot.describe(true));
        check(String.format("balance text is finite and has no NaN (inventory %.4f mol, circulation %.6f mol/s)",
                        snapshot.material().inventoryMol(),
                        snapshot.material().circulationMolPerSecond()),
                Double.isFinite(snapshot.material().inventoryMol())
                        && Double.isFinite(snapshot.material().circulationMolPerSecond())
                        && !text.contains("NaN")
                        && text.startsWith("flowsheet "));
        BalanceSnapshot compact = BalanceSnapshotBuilder.at(level, base, false);
        check("compact overlay snapshot stays inside its budget ("
                        + compact.devices().size() + " devices, " + compact.streams().size()
                        + " streams)",
                compact.present()
                        && compact.devices().size() <= BalanceSnapshot.MAX_DEVICES_OVERLAY
                        && compact.streams().size() <= BalanceSnapshot.MAX_STREAMS_OVERLAY
                        && !compact.devices().isEmpty()
                        && compact.devices().get(0).metrics().isEmpty());
    }

    private static void stoppedPumpReportsNoFlow()
    {
        PumpBlockEntity pump = pump();
        if (pump == null)
        {
            check("stopped pump test has a pump", false);
            return;
        }
        pump.setSpeedRpm(0);
        tickNetwork(30);
        FlowsheetRun run = FlowsheetScheduler.runAt(level, base).orElse(null);
        if (run == null)
        {
            check("stopped pump run available", false);
            return;
        }
        check("stopped pump reports NO_FLOW diagnostic", hasCode(run.diagnostics(), "NO_FLOW"));
        SimpleStreamTable table = FlowsheetScheduler.streamTable(level, run);
        check("stopped pump transports no material through any edge ("
                + String.format("%.4g", streamTotal(table)) + " mol/s)", streamTotal(table) < 1.0e-12);
        VesselBlockEntity b = vesselAt(vesselB());
        double massB = b == null ? -1 : b.getContainer().getMass("water");
        tickNetwork(30);
        double after = b == null ? -2 : b.getContainer().getMass("water");
        check("stopped pump leaves the receiving vessel unchanged", Math.abs(after - massB) < 1.0e-9);
        pump.setSpeedRpm(60);
    }

    private static void fixedStepIsDeterministic()
    {
        FlowsheetRun run = FlowsheetScheduler.runAt(level, base).orElse(null);
        if (run == null)
        {
            check("fixed step test run available", false);
            return;
        }
        tickNetwork(20); // drain any pending accumulator / parameter step
        int before = run.stepCount();
        tickNetwork(9);
        check("no fixed step before the 10-tick (0.5 s) boundary", run.stepCount() == before);
        tickNetwork(1);
        check("exactly one fixed step after 10 game ticks (" + before + " -> " + run.stepCount() + ")",
                run.stepCount() == before + 1);
        check("simulated time advances by 0.5 s per step ("
                        + String.format("%.1f", run.simulatedSeconds()) + " s)",
                Math.abs(run.simulatedSeconds() - run.stepCount() * FlowsheetScheduler.FIXED_STEP_SECONDS) < 1.0e-9);
    }

    private static void parameterChangeResolvesImmediately()
    {
        FlowsheetRun run = FlowsheetScheduler.runAt(level, base).orElse(null);
        PumpBlockEntity pump = pump();
        if (run == null || pump == null)
        {
            check("parameter change test setup", false);
            return;
        }
        tickNetwork(20);
        int before = run.stepCount();
        pump.setSpeedRpm(30);
        tickNetwork(1);
        check("pump RPM change triggers an immediate re-solve (" + before + " -> " + run.stepCount() + ")",
                run.stepCount() == before + 1);
        pump.setSpeedRpm(60);
        tickNetwork(20);
    }

    private static void saveReloadKeepsHoldup()
    {
        FlowsheetRun run = FlowsheetScheduler.runAt(level, base).orElse(null);
        VesselBlockEntity a = vesselAt(vesselA());
        VesselBlockEntity b = vesselAt(vesselB());
        PumpBlockEntity pump = pump();
        PipeBlockEntity pipe = (PipeBlockEntity) level.getBlockEntity(pipePos());
        if (run == null || a == null || b == null || pump == null || pipe == null)
        {
            check("save/reload test setup", false);
            return;
        }
        double bMass = b.getContainer().getMass("water");
        Map<String, Double> pumpContents = new LinkedHashMap<>(pump.getTank().getContents());
        double aHoldup = run.holdup("vessel@" + vesselA().getX() + ","
                + vesselA().getY() + "," + vesselA().getZ())
                .map(inventory -> inventory.totalAmount()).orElse(-1.0);

        // save every device the same way a chunk save would
        CompoundTag[] saved = new CompoundTag[4];
        for (int i = 0; i < 4; i++)
        {
            var be = level.getBlockEntity(switch (i)
            {
                case 0 -> vesselA();
                case 1 -> pumpPos();
                case 2 -> pipePos();
                default -> vesselB();
            });
            if (be != null) saved[i] = be.saveWithoutMetadata();
        }
        // simulate save -> chunk unload -> reload with fresh block entities
        BlockState pipeState = level.getBlockState(pipePos());
        for (BlockPos pos : new BlockPos[]{vesselA(), pumpPos(), pipePos(), vesselB()})
            level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(vesselA(), blockOf("beaker").defaultBlockState());
        BlockState pumpState = blockOf("pump").defaultBlockState()
                .setValue(PumpBlock.FACING, Direction.WEST).setValue(PumpBlock.EXTRACT, true);
        level.setBlockAndUpdate(pumpPos(), pumpState);
        level.setBlockAndUpdate(pipePos(), pipeState);
        level.setBlockAndUpdate(vesselB(), blockOf("beaker").defaultBlockState());
        PipeBlock.refreshConnections(level, pipePos());
        for (int i = 0; i < 4; i++)
        {
            if (saved[i] == null) continue;
            var be = level.getBlockEntity(switch (i)
            {
                case 0 -> vesselA();
                case 1 -> pumpPos();
                case 2 -> pipePos();
                default -> vesselB();
            });
            if (be != null) be.load(saved[i]);
        }
        NetworkScheduler.invalidate(level, base);
        tickNetwork(12); // enough fixed steps for the recompiled sheet to solve

        run = FlowsheetScheduler.runAt(level, base).orElse(run);
        b = vesselAt(vesselB());
        pump = pump();
        a = vesselAt(vesselA());
        double reloadedMass = b == null ? -1 : b.getContainer().getMass("water");
        check("vessel contents survive a block entity save/reload (" + String.format("%.3f", reloadedMass) + " g)",
                Math.abs(reloadedMass - bMass) < 1.0e-6);
        check("pump tank contents survive a save/reload",
                pump != null && Math.abs(pump.getTank().getMass("water")
                        - pumpContents.getOrDefault("water", 0.0)) < 1.0e-6);
        check("topology is recompiled after the reload (4 devices)",
                run.flowsheet() != null && run.stats().nodes() == 4);
        double restoredHoldup = run.holdup("vessel@" + vesselA().getX() + ","
                + vesselA().getY() + "," + vesselA().getZ())
                .map(inventory -> inventory.totalAmount()).orElse(-1.0);
        check("flowsheet Holdup restored from the world container",
                a != null && restoredHoldup >= 0.0
                        && Math.abs(restoredHoldup - aHoldup) < 1.0e-6);
        check("flowsheet still solves after the save/reload",
                run.status() == SolveStatus.CONVERGED && run.report().converged());
    }

    private static void unloadPauseAndResume()
    {
        FlowsheetRun run = FlowsheetScheduler.runAt(level, base).orElse(null);
        VesselBlockEntity b = vesselAt(vesselB());
        if (run == null || b == null)
        {
            check("unload test setup", false);
            return;
        }
        double bMass = b.getContainer().getMass("water");
        boolean unloadingSupported = attemptChunkUnload();
        if (unloadingSupported)
        {
            tickNetwork(1);
            run = FlowsheetScheduler.runAt(level, base).orElse(run);
            check("unloaded chunk pauses the whole network (status " + run.status() + ")",
                    run.paused() && run.status() == SolveStatus.PAUSED_UNLOADED);
            check("paused report is PAUSED_UNLOADED",
                    run.report().status() == SolveStatus.PAUSED_UNLOADED
                            && hasReportCode(run.report(), "PAUSED_UNLOADED"));
            check("paused network keeps its Holdup",
                    run.holdup("vessel@" + vesselB().getX() + "," + vesselB().getY() + ","
                            + vesselB().getZ()).map(inventory -> inventory.totalAmount()).orElse(-1.0) >= 0.0);
            check("scheduler did not force-load the chunk", !level.isLoaded(base));
            // reload the chunk and resume
            level.setChunkForced(chunkX, chunkZ, true);
            level.getChunk(chunkX, chunkZ);
            check("chunk reloaded through forceload control", level.isLoaded(base));
            tickNetwork(2);
        }
        else
        {
            ChemicalMod.LOGGER.warn("[WARN] flowsheet unload test: the chunk stayed loaded "
                    + "(server-start thread cannot run the chunk unload queue); exercising the "
                    + "PAUSED_UNLOADED/resume state machine through the scheduler hook instead");
            check("forced pause reports PAUSED_UNLOADED",
                    FlowsheetScheduler.pauseForUnload(level, base));
            run = FlowsheetScheduler.runAt(level, base).orElse(run);
            check("paused run status is PAUSED_UNLOADED", run.paused()
                    && run.status() == SolveStatus.PAUSED_UNLOADED);
            check("paused run report is PAUSED_UNLOADED",
                    run.report().status() == SolveStatus.PAUSED_UNLOADED);
            tickNetwork(2);
        }
        run = FlowsheetScheduler.runAt(level, base).orElse(run);
        check("network resumes after the reload (status " + run.status() + ")",
                !run.paused() && run.status() == SolveStatus.CONVERGED);
        check("topology verified after the reload", run.topologyRestored());
        b = vesselAt(vesselB());
        check("vessel contents survive the unload/resume cycle",
                b != null && Math.abs(b.getContainer().getMass("water") - bMass) < 1.0e-6);
    }

    /** Removes the forceload ticket and drives the chunk source once; true when unloaded. */
    private static boolean attemptChunkUnload()
    {
        level.setChunkForced(chunkX, chunkZ, false);
        try
        {
            var chunkSource = (net.minecraft.server.level.ServerChunkCache) level.getChunkSource();
            for (int i = 0; i < 40 && level.isLoaded(base); i++)
            {
                chunkSource.tick(() -> true, false);
                if (i % 10 == 9) chunkSource.save(false);
            }
        }
        catch (RuntimeException exception)
        {
            ChemicalMod.LOGGER.warn("flowsheet unload attempt threw: {}", exception.toString());
        }
        return !level.isLoaded(base);
    }

    /**
     * An inactive network must sleep: no fixed steps are accumulated while the
     * network reports idle, so a cold empty build costs nothing per tick.
     */
    private static void idleNetworkSleeps()
    {
        FlowsheetRun run = FlowsheetScheduler.runAt(level, base).orElse(null);
        PumpBlockEntity pump = pump();
        PipeBlockEntity pipe = (PipeBlockEntity) level.getBlockEntity(pipePos());
        VesselBlockEntity a = vesselAt(vesselA());
        VesselBlockEntity b = vesselAt(vesselB());
        if (run == null || pump == null || pipe == null || a == null || b == null)
        {
            check("idle sleep test setup", false);
            return;
        }
        // empty the whole network and put the pump into INSERT so that every
        // node reports "no work to do"
        a.getContainer().clear();
        b.getContainer().clear();
        pump.getTank().clear();
        pipe.getBuffer().clear();
        BlockState pumpState = level.getBlockState(pumpPos());
        if (pumpState.getBlock() instanceof PumpBlock)
            level.setBlockAndUpdate(pumpPos(), pumpState.setValue(PumpBlock.EXTRACT, false));
        tickNetwork(30);
        int before = run.stepCount();
        tickNetwork(25);
        check("idle network sleeps (no fixed steps while inactive, " + before + " -> " + run.stepCount() + ")",
                run.stepCount() == before);
        // restore the EXTRACT configuration for the topology tests
        if (pumpState.getBlock() instanceof PumpBlock)
            level.setBlockAndUpdate(pumpPos(), pumpState.setValue(PumpBlock.EXTRACT, true));
    }

    /**
     * High-speed regression (GUI-found defect): at 300 RPM the design flow is
     * 1000 mL/s and the old linear head curve (75 kPa) could not cover the
     * ~201 kPa drop, so high speed transported nothing. The quadratic affinity
     * head curve must cover it, and the pipe-buffer capacity must be handled by
     * numerical substepping instead of failing the step.
     */
    private static void highSpeedPumpTransport()
    {
        FlowsheetRun run = FlowsheetScheduler.runAt(level, base).orElse(null);
        VesselBlockEntity a = vesselAt(vesselA());
        VesselBlockEntity b = vesselAt(vesselB());
        PumpBlockEntity pump = pump();
        PipeBlockEntity pipe = (PipeBlockEntity) level.getBlockEntity(pipePos());
        if (run == null || a == null || b == null || pump == null || pipe == null)
        {
            check("300 RPM test setup", false);
            return;
        }
        a.getContainer().clear();
        b.getContainer().clear();
        pump.getTank().clear();
        pipe.getBuffer().clear();
        a.getContainer().insert("water", 400.0);
        pump.setSpeedRpm(300);
        tickNetwork(20);

        run = FlowsheetScheduler.runAt(level, base).orElse(run);
        double massA = a.getContainer().getMass("water");
        double massB = b.getContainer().getMass("water");
        double massPump = pump.getTank().getMass("water");
        double massPipe = pipe.getBuffer().getMass("water");
        double total = massA + massB + massPump + massPipe;
        double budget = run.pumpBudgetMlPerS();
        double head = com.chemical.apparatus.flowsheet.EdgeHydraulics.pumpHeadPa(300);
        double drop = com.chemical.apparatus.flowsheet.EdgeHydraulics.edgeDropPa(budget);
        check(String.format("300 RPM design flow is 1000 mL/s (got %.1f mL/s)", budget),
                Math.abs(budget - 1000.0) < 1.0e-6);
        check(String.format("300 RPM transports water vessel A -> vessel B (A %.2f g, B %.2f g)", massA, massB),
                massA < 1.0e-6 && massB > 399.0);
        check(String.format("300 RPM head %.0f Pa covers the %.0f Pa design drop", head, drop),
                head > drop && !hasCode(run.diagnostics(), "INSUFFICIENT_HEAD"));
        check("300 RPM step used numerical substeps for the pipe buffer",
                hasCode(run.diagnostics(), "SUBSTEPPED"));
        check(String.format("300 RPM mass balance (%.6f g of 400 g)", total),
                Math.abs(total - 400.0) < 1.0e-6);
        check(String.format("300 RPM pump and pipe holdups drained (pump %.4f g, pipe %.4f g)",
                        massPump, massPipe), massPump < 1.0e-6 && massPipe < 1.0e-6);

        // an under-powered speed must throttle (warn) instead of silently
        // transporting nothing: 10 RPM only provides ~444 Pa of head
        pump.setSpeedRpm(10);
        tickNetwork(20);
        run = FlowsheetScheduler.runAt(level, base).orElse(run);
        double throttled = 0.0;
        for (double design : run.designFlows().values()) throttled = Math.max(throttled, design);
        check(String.format("10 RPM insufficient head is throttled, not silently stopped "
                        + "(design %.1f -> %.1f mL/s)", 50.0 * 10.0 / 300.0 * 20.0, throttled),
                throttled > 1.0 && throttled < 33.0
                        && hasCode(run.diagnostics(), "FLOW_THROTTLED"));
        // back to the nominal 60 RPM for the remaining checks
        pump.setSpeedRpm(60);
    }

    private static void topologyErrorIsReported()
    {        var pumpBe = level.getBlockEntity(pumpPos());
        if (!(pumpBe instanceof NetworkNode node))
        {
            check("topology error test has a pump node", false);
            return;
        }
        BlockPos ghost = pumpPos().above();
        ApparatusNetwork fake = new ApparatusNetwork(pumpPos(), Map.of(pumpPos(), node),
                Set.of(new NetworkEdge(pumpPos(), ghost, Direction.UP, false)));
        FlowsheetCompiler.CompileResult result = FlowsheetCompiler.compile(level, fake, new LinkedHashMap<>());
        check("invalid topology is rejected without throwing", !result.valid() && result.flowsheet() == null);
        check("invalid topology reports UNKNOWN_DEVICE diagnostics (" + result.diagnostics().size() + ")",
                hasCode(result.diagnostics(), "UNKNOWN_DEVICE"));
    }

    private static void topologyChangeRecompiles()
    {
        BlockPos pipePosition = pipePos();
        level.setBlockAndUpdate(pipePosition, Blocks.AIR.defaultBlockState());
        NetworkScheduler.invalidate(level, pipePosition);
        tickNetwork(4);
        FlowsheetRun run = FlowsheetScheduler.runAt(level, base).orElse(null);
        check("removing a pipe splits and recompiles the network (2 devices, 1 edge)",
                run != null && run.flowsheet() != null && run.stats().nodes() == 2
                        && run.stats().edges() == 1);
        // put the pipe back: the two networks merge again and recompile once more
        level.setBlockAndUpdate(pipePosition, blockOf("connecting_tube").defaultBlockState());
        PipeBlock.refreshConnections(level, pipePosition);
        NetworkScheduler.invalidate(level, pipePosition);
        tickNetwork(6);
        run = FlowsheetScheduler.runAt(level, base).orElse(null);
        check("re-adding the pipe restores the 4-device network",
                run != null && run.flowsheet() != null && run.stats().nodes() == 4
                        && run.stats().edges() == 3);
    }

    // ------------------------------------------------ console / RCON path ----

    /**
     * Dedicated-server regression (task-34): {@code /chemical flowsheet} and
     * {@code /chemical stream} used to require a player source and failed with
     * "A player is required" from console/RCON. The commands must work from
     * {@link MinecraftServer#createCommandSourceStack()} against every loaded
     * network, and a player-less {@code commit true} must enable the level-wide
     * switch so a container -&gt; pump -&gt; container transfer actually happens.
     */
    private static void consoleAndRconCommands()
    {
        MinecraftServer server = level.getServer();
        CollectingSource consoleOutput = new CollectingSource();
        CommandSourceStack console = server.createCommandSourceStack()
                .withLevel(level)
                .withSource(consoleOutput);

        int overview = perform(console, "chemical flowsheet");
        String overviewText = consoleOutput.text();
        check("console can run /chemical flowsheet (no player required)",
                overview > 0 && !overviewText.isEmpty()
                        && !overviewText.toLowerCase().contains("player is required"));
        check("console flowsheet lists loaded networks and their graph ("
                        + firstLine(overviewText) + ")",
                overviewText.contains("flowsheet networks:") && overviewText.contains("network "));

        for (String view : new String[]{"devices", "edges", "report", "diagnostics"})
        {
            consoleOutput.clear();
            int result = perform(console, "chemical flowsheet " + view);
            String text = consoleOutput.text();
            check("console /chemical flowsheet " + view + " reports output", result > 0 && !text.isEmpty());
        }

        consoleOutput.clear();
        int compile = perform(console, "chemical flowsheet compile");
        check("console /chemical flowsheet compile recompiles loaded networks",
                compile > 0 && consoleOutput.text().contains("recompiled"));

        consoleOutput.clear();
        int streams = perform(console, "chemical stream");
        check("console can run /chemical stream (no player required)",
                streams > 0 && consoleOutput.text().contains("streams of"));

        // console commit ON: level-wide scheduler switch
        consoleOutput.clear();
        int commitOn = perform(console, "chemical flowsheet commit true");
        FlowsheetRun run = FlowsheetScheduler.runAt(level, base).orElse(null);
        check("console commit true enables the level-wide switch ("
                        + consoleOutput.text() + ")",
                commitOn > 0 && FlowsheetScheduler.levelCommitMode(level)
                        && run != null && run.commitMode());

        // the console-enabled commit must actually transport material
        VesselBlockEntity a = vesselAt(vesselA());
        VesselBlockEntity b = vesselAt(vesselB());
        PumpBlockEntity pump = pump();
        PipeBlockEntity pipe = (PipeBlockEntity) level.getBlockEntity(pipePos());
        if (a == null || b == null || pump == null || pipe == null)
        {
            check("console commit transport setup", false);
            return;
        }
        a.getContainer().clear();
        b.getContainer().clear();
        pump.getTank().clear();
        pipe.getBuffer().clear();
        a.getContainer().insert("water", 150.0);
        pump.setSpeedRpm(60);
        tickNetwork(40);
        double massA = a.getContainer().getMass("water");
        double massB = b.getContainer().getMass("water");
        double total = massA + massB + pump.getTank().getMass("water")
                + pipe.getBuffer().getMass("water");
        check(String.format("console commit true transports container->pump->container "
                        + "(A %.2f g, B %.2f g)", massA, massB),
                massA < 1.0e-6 && massB > 140.0);
        check(String.format("console commit transport mass balance (%.6f g of 150 g)", total),
                Math.abs(total - 150.0) < 1.0e-6);

        // console commit OFF restores observation/legacy transport
        consoleOutput.clear();
        int commitOff = perform(console, "chemical flowsheet commit false");
        run = FlowsheetScheduler.runAt(level, base).orElse(run);
        check("console commit false disables the level-wide switch",
                commitOff > 0 && !FlowsheetScheduler.levelCommitMode(level)
                        && run != null && !run.commitMode());

        // player path: a fake player looking down at the pump keeps working
        FakePlayer fake = FakePlayerFactory.getMinecraft(level);
        fake.moveTo(pumpPos().getX() + 0.5, pumpPos().getY() + 2.0, pumpPos().getZ() + 0.5, 0.0f, 90.0f);
        fake.xRotO = 90.0f;
        fake.yRotO = 0.0f;
        CollectingSource playerOutput = new CollectingSource();
        CommandSourceStack playerSource = new CommandSourceStack(
                playerOutput,
                fake.position(),
                new Vec2(fake.getXRot(), fake.getYRot()),
                level,
                4,
                fake.getName().getString(),
                fake.getDisplayName(),
                server,
                fake);
        int playerResult = perform(playerSource, "chemical flowsheet devices");
        String playerText = playerOutput.text();
        check("player command path still works (looked-at network reports its devices; result "
                        + playerResult + ", output '" + firstLine(playerText) + "')",
                playerResult > 0 && !playerText.isEmpty() && playerText.contains("pump@")
                        && !playerText.toLowerCase().contains("player is required"));
    }

    private static int perform(CommandSourceStack source, String command)
    {
        return source.getServer().getCommands().performPrefixedCommand(source, command);
    }

    private static String firstLine(String text)
    {
        int newline = text.indexOf('\n');
        return newline < 0 ? text : text.substring(0, newline);
    }

    /** Collects command feedback the way RCON/console sees it. */
    private static final class CollectingSource implements CommandSource
    {
        private final List<String> messages = new ArrayList<>();

        @Override
        public void sendSystemMessage(Component message)
        {
            if (message != null) messages.add(message.getString());
        }

        @Override
        public boolean acceptsSuccess()
        {
            return true;
        }

        @Override
        public boolean acceptsFailure()
        {
            return true;
        }

        @Override
        public boolean shouldInformAdmins()
        {
            return false;
        }

        void clear()
        {
            messages.clear();
        }

        String text()
        {
            return String.join("\n", messages);
        }
    }
}
