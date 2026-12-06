package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.flowsheet.FlowsheetRun;
import com.chemical.apparatus.flowsheet.FlowsheetScheduler;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * P4.2 acceptance on a real {@link ServerLevel}: one {@code process_*} block for
 * every new gas/solids device (compressor, absorber, gas separation, roaster,
 * electrolyser).
 *
 * <p>Each block is placed, configured through its own parameter panel keys, then
 * checked for: a real block entity with the registered device kind, the update
 * tag / save NBT round trip, a compiled flowsheet run and the unit's own panel
 * (metrics and diagnostics) after the scheduler's fixed step. The panel is read
 * from the block entity; nothing here invents a metric value.</p>
 *
 * <p>A lone, cold device is an inactive apparatus network and the flowsheet
 * scheduler skips it completely (the fixed step never runs), so every block is
 * charged with a small real holdup first: its own world container then keeps the
 * network active and the unit publishes the idle panel it computes for that
 * state.</p>
 *
 * <p>The devices are placed in one forced chunk and kept three blocks apart so
 * every block forms its own apparatus network (no accidental pipe edges), which
 * keeps the compile check per device diagnostic instead of one shared run.</p>
 */
public final class P42DevicesSelfTest
{
    private static final int COMPILE_TICKS = 2;
    private static final int SOLVE_TICKS = FlowsheetScheduler.STEP_TICKS * 2;
    /** Real holdup charge that makes the single-device network active, g. */
    private static final double HOLDUP_GRAMS = 1.0;

    private static int FAILURES;
    private static ServerLevel level;
    private static BlockPos base;
    private static int chunkX;
    private static int chunkZ;

    private P42DevicesSelfTest()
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
        ChemicalMod.LOGGER.info("=== Chemical P4.2 process devices "
                + "(compressor/absorber/gas separation/roaster/electrolyser) tests ===");
        level = serverLevel;
        try
        {
            BlockPos spawn = level.getSharedSpawnPos();
            chunkX = (spawn.getX() >> 4) + 72;
            chunkZ = (spawn.getZ() >> 4) + 72;
            base = new BlockPos(chunkX * 16 + 2, 110, chunkZ * 16 + 2);
            level.setChunkForced(chunkX, chunkZ, true);
            level.getChunk(chunkX, chunkZ);
            clearArea();
            NetworkScheduler.resetForTests(level);

            testDevice(ContinuousProcessBlockEntity.Kind.COMPRESSOR, at(0, 0, 0));
            testDevice(ContinuousProcessBlockEntity.Kind.ABSORBER, at(3, 0, 0));
            testDevice(ContinuousProcessBlockEntity.Kind.GAS_SEPARATION, at(6, 0, 0));
            testDevice(ContinuousProcessBlockEntity.Kind.ROASTER, at(9, 0, 0));
            testDevice(ContinuousProcessBlockEntity.Kind.ELECTROLYZER, at(12, 0, 0));
        }
        catch (RuntimeException exception)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] P4.2 process device test threw", exception);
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
            ChemicalMod.LOGGER.info("=== P4.2 process device tests done, {} failure(s) ===", FAILURES);
        }
        return FAILURES;
    }

    private static void testDevice(ContinuousProcessBlockEntity.Kind kind, BlockPos pos)
    {
        String label = kind.blockId();
        Block block = processBlock(kind);
        BlockState state = block.defaultBlockState();
        level.setBlockAndUpdate(pos, state);

        ContinuousProcessBlockEntity be = processAt(pos);
        check(label + " block entity created", be != null);
        if (be == null) return;
        check(label + " deviceKind is " + kind + " (got " + be.deviceKind() + ")",
                be.deviceKind() == kind);

        Map<String, Double> settings = desiredSettings(kind);
        for (Map.Entry<String, Double> entry : settings.entrySet())
            be.setSetting(entry.getKey(), entry.getValue());
        check(label + " stores all " + settings.size() + " configured parameters",
                settingsMatch(settings, be));
        checkGetter(label, kind, be);

        CompoundTag update = be.getUpdateTag();
        CompoundTag updateSettings = update.getCompound("settings");
        check(label + " update tag carries kind + settings (kind=" + update.getInt("kind")
                        + ", " + updateSettings.getAllKeys().size() + " settings)",
                update.getInt("kind") == kind.ordinal()
                        && updateSettings.getAllKeys().containsAll(settings.keySet()));
        ContinuousProcessBlockEntity client = new ContinuousProcessBlockEntity(pos.east(), state);
        client.load(update);
        check(label + " update tag round-trips kind + settings",
                client.deviceKind() == kind && settingsMatch(settings, client));

        CompoundTag saved = be.saveWithoutMetadata();
        check(label + " save NBT keeps settings and drops transient metrics",
                saved.contains("settings")
                        && saved.getCompound("settings").getAllKeys().containsAll(settings.keySet())
                        && !saved.contains("metrics"));
        ContinuousProcessBlockEntity reloaded = new ContinuousProcessBlockEntity(pos.east(), state);
        reloaded.load(saved);
        check(label + " save NBT round-trips kind + settings",
                reloaded.deviceKind() == kind && settingsMatch(settings, reloaded));

        // a cold, empty device network is inactive and never reaches the fixed
        // step; charge a real holdup so the scheduler ticks this unit and its
        // own panel is published (the test does not write metric values itself)
        be.getContainer().insert("water", HOLDUP_GRAMS);

        NetworkScheduler.invalidate(level, pos);
        tickNetwork(COMPILE_TICKS);
        FlowsheetRun run = runAt(pos);
        int nodes = run == null || run.stats() == null ? 0 : run.stats().nodes();
        int devices = run == null || run.flowsheet() == null ? 0 : run.flowsheet().devices().size();
        check(label + " compiles from its world block (" + nodes + " nodes / "
                + devices + " devices)", run != null && run.flowsheet() != null && devices == 1);

        tickNetwork(SOLVE_TICKS);
        ContinuousProcessBlockEntity live = processAt(pos);
        int metricCount = live == null ? 0 : live.metrics().size();
        int diagnosticCount = live == null ? 0 : live.diagnostics().size();
        String status = live == null ? "-" : live.status();
        check(label + " publishes a live metric panel or diagnostic (status='"
                        + status + "', " + metricCount + " metrics, "
                        + diagnosticCount + " diagnostics)",
                live != null && (!live.metrics().isEmpty() || !live.diagnostics().isEmpty()));
        check(label + " solver leaves a non-empty status (got '" + status + "')",
                live != null && !live.status().isEmpty());

        // the panel is transient: the update tag carries it, the save tag does not
        CompoundTag liveUpdate = live == null ? new CompoundTag() : live.getUpdateTag();
        CompoundTag liveSave = live == null ? new CompoundTag() : live.saveWithoutMetadata();
        check(label + " live update tag carries the transient panel while the save tag does not ("
                        + liveUpdate.getCompound("metrics").getAllKeys().size() + " metric keys / "
                        + (liveSave.contains("metrics") ? "save has metrics" : "save clean") + ")",
                live != null
                        && !liveUpdate.getCompound("metrics").getAllKeys().isEmpty()
                        && liveSave.getCompound("settings").getAllKeys().containsAll(settings.keySet())
                        && !liveSave.contains("metrics"));
    }

    private static Map<String, Double> desiredSettings(ContinuousProcessBlockEntity.Kind kind)
    {
        Map<String, Double> settings = new LinkedHashMap<>();
        switch (kind)
        {
            case COMPRESSOR ->
            {
                settings.put(ContinuousProcessBlockEntity.PRESSURE_RATIO, 3.5);
                settings.put(ContinuousProcessBlockEntity.ISENTROPIC_EFFICIENCY, 0.75);
                settings.put(ContinuousProcessBlockEntity.CP_J_PER_MOL_K, 30.2);
                settings.put(ContinuousProcessBlockEntity.GAMMA, 1.32);
            }
            case ABSORBER ->
            {
                settings.put(ContinuousProcessBlockEntity.HENRY_CONSTANT, 2.5e-4);
                settings.put(ContinuousProcessBlockEntity.KLA_PER_S, 2.0e-2);
                settings.put(ContinuousProcessBlockEntity.CONTACT_VOLUME_M3, 1.5);
                settings.put(ContinuousProcessBlockEntity.LIQUID_GAS_RATIO, 2.0);
                settings.put(ContinuousProcessBlockEntity.PRESSURE_PA, 150_000.0);
                settings.put(ContinuousProcessBlockEntity.TEMPERATURE_C, 40.0);
            }
            case GAS_SEPARATION ->
            {
                settings.put(ContinuousProcessBlockEntity.ADSORBENT_MASS_KG, 2.5);
                settings.put(ContinuousProcessBlockEntity.QMAX_MOL_PER_KG, 1.8);
                settings.put(ContinuousProcessBlockEntity.AFFINITY_A_PA_INV, 2.0e-4);
                settings.put(ContinuousProcessBlockEntity.AFFINITY_B_PA_INV, 3.0e-5);
                settings.put(ContinuousProcessBlockEntity.REGEN_ENERGY_J_PER_MOL, 3_200.0);
                settings.put(ContinuousProcessBlockEntity.PRESSURE_PA, 150_000.0);
                settings.put(ContinuousProcessBlockEntity.TEMPERATURE_C, 35.0);
            }
            case ROASTER ->
            {
                settings.put(ContinuousProcessBlockEntity.TEMPERATURE_C, 950.0);
                settings.put(ContinuousProcessBlockEntity.RESIDENCE_S, 120.0);
                settings.put(ContinuousProcessBlockEntity.O2_PARTIAL_PA, 24_000.0);
                settings.put(ContinuousProcessBlockEntity.RATE_CONSTANT_PER_S, 2.0e6);
                settings.put(ContinuousProcessBlockEntity.ACTIVATION_ENERGY_J_PER_MOL, 130_000.0);
                settings.put(ContinuousProcessBlockEntity.SOLIDS_HOLDUP_MOL, 1.5);
            }
            case ELECTROLYZER ->
            {
                settings.put(ContinuousProcessBlockEntity.CURRENT_A, 1_500.0);
                settings.put(ContinuousProcessBlockEntity.VOLTAGE_V, 3.2);
                settings.put(ContinuousProcessBlockEntity.FARADAIC_EFFICIENCY, 0.95);
                settings.put(ContinuousProcessBlockEntity.MEMBRANE_NA_FRACTION, 0.9);
            }
            default ->
            {
                // only the five P4.2 devices are exercised here
            }
        }
        return settings;
    }

    private static void checkGetter(String label, ContinuousProcessBlockEntity.Kind kind,
                                    ContinuousProcessBlockEntity be)
    {
        switch (kind)
        {
            case COMPRESSOR -> check(label + " pressureRatio() reads back 3.5 (got "
                    + be.pressureRatio() + ")", be.pressureRatio() == 3.5);
            case ABSORBER -> check(label + " henryConstant() reads back 2.5e-4 (got "
                    + be.henryConstant() + ")", be.henryConstant() == 2.5e-4);
            case GAS_SEPARATION -> check(label + " affinityAPaInv() reads back 2e-4 (got "
                    + be.affinityAPaInv() + ")", be.affinityAPaInv() == 2.0e-4);
            case ROASTER -> check(label + " roasterRateConstantPerS() reads back 2e6 (got "
                    + be.roasterRateConstantPerS() + ")", be.roasterRateConstantPerS() == 2.0e6);
            case ELECTROLYZER -> check(label + " electrolyzerCurrentA() reads back 1500 (got "
                    + be.electrolyzerCurrentA() + ")", be.electrolyzerCurrentA() == 1_500.0);
            default -> check(label + " has a parameter getter", false);
        }
    }

    private static boolean settingsMatch(Map<String, Double> expected, ContinuousProcessBlockEntity be)
    {
        for (Map.Entry<String, Double> entry : expected.entrySet())
        {
            if (Math.abs(be.setting(entry.getKey()) - entry.getValue()) > 1.0e-12) return false;
        }
        return true;
    }

    private static BlockPos at(int x, int y, int z)
    {
        return base.offset(x, y, z);
    }

    private static void clearArea()
    {
        for (int x = -1; x <= 15; x++)
            for (int y = -1; y <= 2; y++)
                for (int z = -1; z <= 2; z++)
                    level.setBlockAndUpdate(base.offset(x, y, z), Blocks.AIR.defaultBlockState());
    }

    private static Block processBlock(ContinuousProcessBlockEntity.Kind kind)
    {
        Item item = ChemicalRegistries.PROCESS_ITEMS.get(kind.blockId()).get();
        if (!(item instanceof BlockItem blockItem))
            throw new IllegalStateException("not a process block item: " + kind.blockId());
        return blockItem.getBlock();
    }

    private static ContinuousProcessBlockEntity processAt(BlockPos pos)
    {
        return level.getBlockEntity(pos) instanceof ContinuousProcessBlockEntity be ? be : null;
    }

    private static void tickNetwork(int ticks)
    {
        for (int tick = 0; tick < ticks; tick++) NetworkScheduler.tick(level);
    }

    private static FlowsheetRun runAt(BlockPos pos)
    {
        return FlowsheetScheduler.runAt(level, pos).orElse(null);
    }
}
