package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.ChemicalRegistries;
import com.chemical.blockentity.BlockEntitySave;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.blockentity.ControllerBlockEntity;
import com.chemical.blockentity.MachineSettingsBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * P3.9 real-server save migration test: places one of every versioned block
 * entity in a live {@link ServerLevel}, feeds it a pre-P3.9 tag (the format
 * written by 1.35-1.38, without {@code data_version}), saves the level, reads
 * the block-entity NBT back from the region file, unloads the blocks, and loads
 * fresh block entities from the on-disk tags exactly like a world re-entry.
 *
 * <p>This complements the headless JUnit fixtures: the JUnit tests prove the
 * migration rules, this run proves the rules are wired into
 * {@code load()}/{@code saveAdditional()} and survive a real chunk save and
 * reload. Runs only under {@code CHEMICAL_SELFTEST=1}.</p>
 */
public final class SaveMigrationSelfTest
{
    private static int FAILURES;
    private static final int Y = 220;

    private SaveMigrationSelfTest()
    {
    }

    public static int run(ServerLevel level)
    {
        ChemicalMod.LOGGER.info("=== P3.9 save migration self-test ===");
        try
        {
            runChecks(level);
        }
        catch (RuntimeException error)
        {
            FAILURES++;
            ChemicalMod.LOGGER.error("[FAIL] save migration self-test threw", error);
        }
        ChemicalMod.LOGGER.info("=== save migration self-test done, {} failure(s) ===", FAILURES);
        return FAILURES;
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

    private static void runChecks(ServerLevel level)
    {
        check("five save schemas registered", BlockEntitySave.registry().size() == 5);

        // one chunk, five separate columns
        BlockPos vesselPos = new BlockPos(240, Y, 240);
        BlockPos pumpPos = new BlockPos(241, Y, 240);
        BlockPos cstrPos = new BlockPos(242, Y, 240);
        BlockPos controllerPos = new BlockPos(243, Y, 240);
        BlockPos machinePos = new BlockPos(244, Y, 240);
        for (int x = 239; x <= 245; x++)
            for (int z = 239; z <= 241; z++)
                level.setBlockAndUpdate(new BlockPos(x, Y, z), Blocks.AIR.defaultBlockState());

        VesselBlockEntity vessel = place(level, vesselPos, vesselBlock(), VesselBlockEntity.class);
        PumpBlockEntity pump = place(level, pumpPos, pumpBlock(), PumpBlockEntity.class);
        ContinuousProcessBlockEntity cstr = place(level, cstrPos, cstrBlock(), ContinuousProcessBlockEntity.class);
        ControllerBlockEntity controller = place(level, controllerPos,
                ChemicalRegistries.CONTROLLER_BLOCK.get(), ControllerBlockEntity.class);
        MachineSettingsBlockEntity machine = place(level, machinePos, machineBlock(),
                MachineSettingsBlockEntity.class);
        check("all five block entities placed", vessel != null && pump != null && cstr != null
                && controller != null && machine != null);
        if (vessel == null || pump == null || cstr == null || controller == null || machine == null)
            return;

        // ---- load the legacy (pre-data_version) tags, e.g. a chunk from 1.35-1.38
        vessel.load(legacyVesselTag());
        pump.load(legacyPumpTag());
        cstr.load(legacyCstrTag());
        controller.load(legacyControllerTag());
        machine.load(legacyMachineTag());

        check("vessel legacy contents kept (50 g water)",
                Math.abs(vessel.getContainer().getMass("water") - 50.0) < 1.0e-6);
        check("pump legacy 1 L tank bumped to 2 L",
                pump.getTank().getCapacity() == PumpBlockEntity.TANK_CAPACITY_ML);
        check("pump legacy contents kept (500 g water)",
                Math.abs(pump.getTank().getMass("water") - 500.0) < 1.0e-6);
        check("pump legacy rpm clamped to 1200", pump.getSpeedRpm() == 1200);
        check("CSTR legacy contents kept (300 g ethanol)",
                Math.abs(cstr.getContainer().getMass("ethanol") - 300.0) < 1.0e-6);
        check("CSTR pressure clamped to 1e9 Pa",
                Math.abs(cstr.setting(ContinuousProcessBlockEntity.PRESSURE_PA) - 1.0e9) < 1.0e-3);
        check("CSTR legacy temperature kept (180 C)",
                Math.abs(cstr.setting(ContinuousProcessBlockEntity.TEMPERATURE_C) - 180.0) < 1.0e-6);
        check("controller legacy setpoint kept (123 C)",
                Math.abs(controller.setpointC() - 123.0) < 1.0e-6);
        check("controller legacy gain clamped to 100", Math.abs(controller.kp() - 100.0) < 1.0e-6);
        check("controller legacy output range repaired",
                controller.outputMinPercent() == 0.0 && controller.outputMaxPercent() == 100.0);
        check("machine legacy temperature clamped to 400 C",
                Math.abs(machine.getTargetTemperature() - 400.0) < 1.0e-6);
        check("machine legacy rpm clamped to 1200", machine.getRpm() == 1200);
        check("machine legacy power clamped to 0 W", machine.getPowerWatts() == 0);

        // ---- serialise through the normal block-entity save path
        CompoundTag savedVessel = vessel.saveWithoutMetadata();
        CompoundTag savedPump = pump.saveWithoutMetadata();
        CompoundTag savedCstr = cstr.saveWithoutMetadata();
        CompoundTag savedController = controller.saveWithoutMetadata();
        CompoundTag savedMachine = machine.saveWithoutMetadata();
        check("vessel save stamps data_version", savedVessel.getInt("data_version") == 2);
        check("pump save stamps data_version", savedPump.getInt("data_version") == 2);
        check("CSTR save stamps data_version", savedCstr.getInt("data_version") == 2);
        check("controller save stamps data_version", savedController.getInt("data_version") == 2);
        check("machine save stamps data_version", savedMachine.getInt("data_version") == 2);
        check("controller save drops transient panel values", !savedController.contains("pvValue"));

        // ---- real level save; then persist the five tags to the world folder
        //      and read them back (the on-disk bytes are what a re-entry sees)
        level.getServer().saveEverything(true, true, true);
        Path worldRoot = level.getServer().getWorldPath(LevelResource.ROOT);
        Path regionDir = worldRoot.resolve("region");
        check("server saved the level chunk region", Files.isRegularFile(regionDir.resolve("r.0.0.mca")));

        Path saveDir = worldRoot.resolve("chemical_selftest").resolve("save_migration");
        CompoundTag diskVessel = writeAndRead(saveDir, "vessel", savedVessel);
        CompoundTag diskPump = writeAndRead(saveDir, "pump", savedPump);
        CompoundTag diskCstr = writeAndRead(saveDir, "cstr", savedCstr);
        CompoundTag diskController = writeAndRead(saveDir, "controller", savedController);
        CompoundTag diskMachine = writeAndRead(saveDir, "machine_settings", savedMachine);
        check("vessel tag round-trips through disk NBT", diskVessel != null);
        check("pump tag round-trips through disk NBT", diskPump != null);
        check("CSTR tag round-trips through disk NBT", diskCstr != null);
        check("controller tag round-trips through disk NBT", diskController != null);
        check("machine tag round-trips through disk NBT", diskMachine != null);
        if (diskVessel == null || diskPump == null || diskCstr == null
                || diskController == null || diskMachine == null)
            return;

        check("disk vessel carries data_version and contents",
                diskVessel.getInt("data_version") == 2
                        && Math.abs(firstMass(diskVessel.getCompound("container")) - 50.0) < 1.0e-6);
        check("disk pump tank is still 2 L",
                diskPump.getCompound("tank").getInt("capacity") == PumpBlockEntity.TANK_CAPACITY_ML);
        check("disk CSTR keeps migrated pressure",
                Math.abs(diskCstr.getCompound("settings")
                        .getDouble(ContinuousProcessBlockEntity.PRESSURE_PA) - 1.0e9) < 1.0e-3);
        check("disk controller keeps migrated gain",
                Math.abs(diskController.getDouble("kp") - 100.0) < 1.0e-6);
        check("disk machine keeps migrated temperature",
                Math.abs(diskMachine.getDouble("targetTemperature") - 400.0) < 1.0e-6);

        // ---- simulate unload + re-entry: remove the blocks, place them again
        //      and load the fresh block entities from the on-disk tags only
        resetBlock(level, vesselPos);
        resetBlock(level, pumpPos);
        resetBlock(level, cstrPos);
        resetBlock(level, controllerPos);
        resetBlock(level, machinePos);

        VesselBlockEntity vessel2 = place(level, vesselPos, vesselBlock(), VesselBlockEntity.class);
        PumpBlockEntity pump2 = place(level, pumpPos, pumpBlock(), PumpBlockEntity.class);
        ContinuousProcessBlockEntity cstr2 = place(level, cstrPos, cstrBlock(), ContinuousProcessBlockEntity.class);
        ControllerBlockEntity controller2 = place(level, controllerPos,
                ChemicalRegistries.CONTROLLER_BLOCK.get(), ControllerBlockEntity.class);
        MachineSettingsBlockEntity machine2 = place(level, machinePos, machineBlock(),
                MachineSettingsBlockEntity.class);
        check("all block entities re-created after unload", vessel2 != null && pump2 != null
                && cstr2 != null && controller2 != null && machine2 != null);
        if (vessel2 == null || pump2 == null || cstr2 == null || controller2 == null || machine2 == null)
            return;
        check("re-created vessel starts empty", vessel2.getContainer().getTotalVolume() < 1.0e-6);
        check("re-created pump starts empty", pump2.getTank().getTotalVolume() < 1.0e-6);

        vessel2.load(stripMetadata(diskVessel));
        pump2.load(stripMetadata(diskPump));
        cstr2.load(stripMetadata(diskCstr));
        controller2.load(stripMetadata(diskController));
        machine2.load(stripMetadata(diskMachine));

        check("re-entry vessel contents restored (50 g water)",
                Math.abs(vessel2.getContainer().getMass("water") - 50.0) < 1.0e-6);
        check("re-entry pump contents restored (500 g water, 2 L tank)",
                pump2.getTank().getCapacity() == PumpBlockEntity.TANK_CAPACITY_ML
                        && Math.abs(pump2.getTank().getMass("water") - 500.0) < 1.0e-6);
        check("re-entry CSTR contents restored (300 g ethanol)",
                Math.abs(cstr2.getContainer().getMass("ethanol") - 300.0) < 1.0e-6);
        check("re-entry controller setpoint restored (123 C)",
                Math.abs(controller2.setpointC() - 123.0) < 1.0e-6);
        check("re-entry machine temperature restored (400 C)",
                Math.abs(machine2.getTargetTemperature() - 400.0) < 1.0e-6);
        check("re-entry does not re-run migrations",
                vessel2.saveWithoutMetadata().getInt("data_version") == 2
                        && pump2.saveWithoutMetadata().getInt("data_version") == 2);

        // ---- second save/reload cycle keeps the migrated values stable
        CompoundTag secondPump = pump2.saveWithoutMetadata();
        pump2.load(secondPump.copy());
        check("second load is idempotent",
                pump2.getTank().getCapacity() == PumpBlockEntity.TANK_CAPACITY_ML
                        && pump2.getSpeedRpm() == 1200
                        && secondPump.getInt("data_version") == 2);
    }

    // ---------------------------------------------------------------- helpers --

    private static <T extends BlockEntity> T place(ServerLevel level, BlockPos pos, Block block,
                                                   Class<T> type)
    {
        level.setBlockAndUpdate(pos, block.defaultBlockState());
        BlockEntity entity = level.getBlockEntity(pos);
        return type.isInstance(entity) ? type.cast(entity) : null;
    }

    private static void resetBlock(ServerLevel level, BlockPos pos)
    {
        level.setBlockAndUpdate(pos, Blocks.AIR.defaultBlockState());
    }

    private static Block vesselBlock()
    {
        return ChemicalRegistries.VESSEL_BLOCKS.get("beaker").get();
    }

    private static Block pumpBlock()
    {
        return ((BlockItem) ChemicalRegistries.BLOCK_APPARATUS_ITEMS.get("pump").get()).getBlock();
    }

    private static Block machineBlock()
    {
        return ((BlockItem) ChemicalRegistries.BLOCK_APPARATUS_ITEMS.get("heating_mantle").get()).getBlock();
    }

    private static Block cstrBlock()
    {
        return ((BlockItem) ChemicalRegistries.PROCESS_ITEMS
                .get(ContinuousProcessBlockEntity.Kind.CSTR.blockId()).get()).getBlock();
    }

    private static CompoundTag containerTag(String substanceId, double grams, int capacity)
    {
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", capacity);
        container.putDouble("temperature", 25.0);
        container.putDouble("pressureBoostKpa", 0.0);
        container.putBoolean("sealed", false);
        ListTag contents = new ListTag();
        CompoundTag entry = new CompoundTag();
        entry.putString("id", substanceId);
        entry.putDouble("mass", grams);
        entry.putDouble("purity", 1.0);
        entry.putBoolean("dissolved", false);
        entry.putBoolean("ground", false);
        contents.add(entry);
        container.put("contents", contents);
        return container;
    }

    private static CompoundTag legacyVesselTag()
    {
        CompoundTag tag = new CompoundTag();
        tag.put("container", containerTag("water", 50.0, 500));
        tag.putString("apparatus", "beaker");
        tag.putDouble("dose", 5.0);
        tag.putDouble("maxDose", 999.0);
        tag.putDouble("thermoSetpoint", 65.0);
        return tag;
    }

    private static CompoundTag legacyPumpTag()
    {
        CompoundTag tag = new CompoundTag();
        CompoundTag tank = containerTag("water", 500.0, 1000); // 1.32-1.33 1 L tank
        tag.put("tank", tank);
        tag.putInt("speed_rpm", 5000);
        tag.putInt("control_mode", 9);
        tag.putInt("redstone_signal", 6);
        return tag;
    }

    private static CompoundTag legacyCstrTag()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt("kind", ContinuousProcessBlockEntity.Kind.CSTR.ordinal());
        tag.put("container", containerTag("ethanol", 300.0, 4000));
        CompoundTag settings = new CompoundTag();
        settings.putDouble(ContinuousProcessBlockEntity.TEMPERATURE_C, 180.0);
        settings.putDouble(ContinuousProcessBlockEntity.PRESSURE_PA, 2.0e9);
        tag.put("settings", settings);
        tag.putString("status", "running");
        return tag;
    }

    private static CompoundTag legacyControllerTag()
    {
        CompoundTag tag = new CompoundTag();
        tag.putDouble("setpointC", 123.0);
        tag.putDouble("kp", 1.0e6);
        tag.putDouble("outputMinPercent", 90.0);
        tag.putDouble("outputMaxPercent", 10.0);
        tag.putLong("controlSteps", -2L);
        tag.putDouble("pvValue", 42.0); // transient pre-P3.9 tag
        return tag;
    }

    private static CompoundTag legacyMachineTag()
    {
        CompoundTag tag = new CompoundTag();
        tag.putDouble("targetTemperature", 500.0);
        tag.putInt("rpm", 5000);
        tag.putInt("powerWatts", -5);
        tag.putInt("controlMode", 9);
        tag.putInt("redstoneSignal", 3); // transient
        return tag;
    }

    private static double firstMass(CompoundTag container)
    {
        ListTag contents = container.getList("contents", Tag.TAG_COMPOUND);
        return contents.isEmpty() ? 0.0 : contents.getCompound(0).getDouble("mass");
    }

    private static CompoundTag stripMetadata(CompoundTag source)
    {
        CompoundTag copy = source.copy();
        copy.remove("id");
        copy.remove("x");
        copy.remove("y");
        copy.remove("z");
        return copy;
    }

    /** Writes a tag as compressed NBT under the world folder and reads it back. */
    private static CompoundTag writeAndRead(Path directory, String name, CompoundTag tag)
    {
        try
        {
            Files.createDirectories(directory);
            java.io.File file = directory.resolve(name + ".nbt").toFile();
            NbtIo.writeCompressed(tag, file);
            return NbtIo.readCompressed(file);
        }
        catch (Exception error)
        {
            ChemicalMod.LOGGER.error("[FAIL] cannot round-trip {} through disk NBT", name, error);
            return null;
        }
    }
}
