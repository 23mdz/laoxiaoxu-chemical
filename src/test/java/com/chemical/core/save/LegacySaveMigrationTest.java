package com.chemical.core.save;

import com.chemical.blockentity.BlockEntitySave;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.blockentity.ControllerBlockEntity;
import com.chemical.blockentity.MachineSettingsBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.9: legacy NBT fixtures for the five versioned block entities.
 *
 * <p>The fixtures mirror the tags written by 1.35 / 1.36 / 1.37 (and the
 * unreleased P3.8 controller): no {@code data_version} key, stale numeric
 * values from before a clamp existed, the 1 L pump tank, transient dashboard
 * keys that were never supposed to be persisted. Migrating them must keep
 * every container content, normalise the numbers, add the current defaults,
 * stamp the version and be idempotent. A tag from a newer mod version must be
 * left completely untouched.</p>
 */
class LegacySaveMigrationTest
{
    private static final int CURRENT = 2;

    // ------------------------------------------------------------- fixtures --

    private static CompoundTag container(String substanceId, double grams, double purity,
                                         boolean dissolved)
    {
        CompoundTag container = new CompoundTag();
        container.putInt("capacity", 500);
        container.putDouble("temperature", 25.0);
        container.putDouble("pressureBoostKpa", 0.0);
        container.putBoolean("sealed", false);
        ListTag contents = new ListTag();
        CompoundTag entry = new CompoundTag();
        entry.putString("id", substanceId);
        entry.putDouble("mass", grams);
        entry.putDouble("purity", purity);
        entry.putBoolean("dissolved", dissolved);
        entry.putBoolean("ground", false);
        contents.add(entry);
        container.put("contents", contents);
        return container;
    }

    private static CompoundTag channel(String reaction, String id, double rate, double cumulative)
    {
        CompoundTag channel = new CompoundTag();
        channel.putString("reaction", reaction);
        channel.putString("id", id);
        channel.putString("name_en", "channel " + id);
        channel.putString("name_zh", "channel " + id);
        channel.putString("conditions", "T=350");
        channel.putDouble("rate", rate);
        channel.putDouble("cumulative_mol", cumulative);
        channel.putDouble("product_g", cumulative * 10.0);
        channel.putDouble("catalyst_activity", 2.5);
        return channel;
    }

    private static CompoundTag vessel135()
    {
        CompoundTag tag = new CompoundTag();
        tag.put("container", container("water", 123.5, 0.5, true));
        tag.putString("apparatus", "beaker");
        tag.putBoolean("lampLit", true);
        tag.putDouble("dose", Double.NaN);
        tag.putDouble("maxDose", 999.0);
        tag.putDouble("thermoSetpoint", -10.0);
        tag.putDouble("thermoHysteresis", 120.0);
        ListTag attachments = new ListTag();
        attachments.add(StringTag.valueOf("thermometer"));
        attachments.add(StringTag.valueOf(""));
        for (int index = 0; index < 70; index++) attachments.add(StringTag.valueOf("extra_" + index));
        tag.put("attachments", attachments);
        return tag;
    }

    private static CompoundTag vessel137WithSnapshot()
    {
        CompoundTag tag = vessel135();
        ListTag channels = new ListTag();
        for (int index = 0; index < 10; index++)
            channels.add(channel("r" + index, "c" + index, Double.POSITIVE_INFINITY, index));
        CompoundTag invalid = new CompoundTag();
        invalid.putString("id", "no_reaction");
        channels.add(invalid);
        tag.put("simChannels", channels);
        return tag;
    }

    private static CompoundTag continuous136()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt("kind", ContinuousProcessBlockEntity.Kind.CSTR.ordinal());
        tag.put("container", container("ethanol", 800.0, 0.9, false));
        CompoundTag settings = new CompoundTag();
        settings.putDouble(ContinuousProcessBlockEntity.TEMPERATURE_C, Double.NaN);
        settings.putDouble(ContinuousProcessBlockEntity.PRESSURE_PA, 2.0e9);
        settings.putDouble(ContinuousProcessBlockEntity.SEGMENT_COUNT, 250.0);
        settings.putDouble(ContinuousProcessBlockEntity.STAGES, -4.0);
        settings.putDouble(ContinuousProcessBlockEntity.REFLUX_RATIO, Double.POSITIVE_INFINITY);
        tag.put("settings", settings);
        tag.putString("status", "x".repeat(200));
        return tag;
    }

    private static CompoundTag controller137()
    {
        CompoundTag tag = new CompoundTag();
        tag.putDouble("setpointC", Double.NaN);
        tag.putDouble("kp", 1.0e9);
        tag.putDouble("ki", -2.0);
        tag.putDouble("kd", 3.0);
        tag.putInt("mode", 99);
        tag.putDouble("manualOutputPercent", 125.0);
        tag.putDouble("safeOutputPercent", -10.0);
        tag.putDouble("outputMinPercent", 80.0);
        tag.putDouble("outputMaxPercent", 20.0);
        tag.putInt("pvSource", 99);
        tag.putDouble("integralTerm", 4.5);
        tag.putLong("controlSteps", -5L);
        // transient update-tag state that must not survive into a normalised tag
        tag.putDouble("pvValue", 123.0);
        tag.putDouble("outputPercent", 77.0);
        tag.putInt("analogSignal", 12);
        tag.putBoolean("faulted", true);
        tag.putString("faultReason", "stale");
        tag.putBoolean("sensorFound", true);
        return tag;
    }

    private static CompoundTag pump135()
    {
        CompoundTag tag = new CompoundTag();
        CompoundTag tank = container("water", 500.0, 1.0, false);
        tank.putInt("capacity", 1000); // 1.32-1.33 pump tank
        tag.put("tank", tank);
        tag.putInt("speed_rpm", 5000);
        tag.putInt("control_mode", 9);
        tag.putInt("redstone_signal", 7); // transient dashboard signal
        return tag;
    }

    private static CompoundTag machineSettings136()
    {
        CompoundTag tag = new CompoundTag();
        tag.putDouble("targetTemperature", 500.0);
        tag.putInt("rpm", 5000);
        tag.putInt("powerWatts", -50);
        tag.putInt("controlMode", 9);
        tag.putInt("redstoneSignal", 4); // transient
        return tag;
    }

    // ---------------------------------------------------------------- checks --

    private static int version(CompoundTag tag)
    {
        return tag.contains(SaveSchema.VERSION_KEY) ? tag.getInt(SaveSchema.VERSION_KEY) : -1;
    }

    private static CompoundTag firstContent(CompoundTag tag, String containerKey)
    {
        CompoundTag container = tag.getCompound(containerKey);
        ListTag contents = container.getList("contents", Tag.TAG_COMPOUND);
        assertEquals(1, contents.size(), "fixture holds exactly one substance");
        return contents.getCompound(0);
    }

    private static void assertContentSurvived(CompoundTag tag, String containerKey, String id,
                                              double grams, double purity, boolean dissolved)
    {
        CompoundTag entry = firstContent(tag, containerKey);
        assertEquals(id, entry.getString("id"));
        assertEquals(grams, entry.getDouble("mass"), 1.0e-9);
        assertEquals(purity, entry.getDouble("purity"), 1.0e-9);
        assertEquals(dissolved, entry.getBoolean("dissolved"));
    }

    @Test
    void registryCoversTheFivePersistedBlockEntitiesAtTheCurrentVersion()
    {
        MigrationRegistry registry = BlockEntitySave.registry();
        assertEquals(5, registry.size());
        for (SaveCategory category : List.of(SaveCategory.VESSEL, SaveCategory.CONTINUOUS_PROCESS,
                SaveCategory.CONTROLLER, SaveCategory.PUMP, SaveCategory.MACHINE_SETTINGS))
        {
            assertTrue(registry.schema(category).isPresent(), "missing schema " + category);
            assertEquals(CURRENT, registry.schema(category).orElseThrow().currentVersion());
            assertEquals(CURRENT, BlockEntitySave.currentVersion(category));
        }
    }

    @Test
    void vessel135MigratesWithoutLosingContentsAndClampsLegacyNumbers()
    {
        CompoundTag tag = vessel135();
        MigrationReport report = BlockEntitySave.migrate(SaveCategory.VESSEL, tag);

        assertTrue(report.ok(), report.toString());
        assertTrue(report.legacyTag());
        assertTrue(report.migrated());
        assertEquals(CURRENT, version(tag));
        assertContentSurvived(tag, "container", "water", 123.5, 0.5, true);
        // finite but out of range: clamp to the nearest bound (defaults only fill missing/NaN)
        assertEquals(0.0, tag.getDouble("thermoSetpoint"), 0.0);
        assertEquals(50.0, tag.getDouble("thermoHysteresis"), 0.0);
        // migrated defaults are ints; the load path reads them back through
        // CompoundTag#getByte, which must accept the numeric tag type
        assertEquals((byte) 0, tag.getByte("doseMode"));
        assertEquals(5.0, tag.getDouble("dose"), 0.0);
        assertEquals(50.0, tag.getDouble("maxDose"), 0.0);
        assertEquals("beaker", tag.getString("apparatus"));
        assertTrue(tag.getBoolean("lampLit"));
        List<String> attachments = tag.getList("attachments", Tag.TAG_STRING).stream()
                .map(element -> element.getAsString()).toList();
        assertEquals(64, attachments.size(), "legacy attachment list is bounded");
        assertFalse(attachments.contains(""));
        assertEquals("thermometer", attachments.get(0));
    }

    @Test
    void vesselStaleChannelSnapshotIsBoundedAndSanitised()
    {
        CompoundTag tag = vessel137WithSnapshot();
        // a vessel tag from 1.37 may carry the transient dashboard snapshot
        assertTrue(BlockEntitySave.migrate(SaveCategory.VESSEL, tag).ok());

        ListTag channels = tag.getList("simChannels", Tag.TAG_COMPOUND);
        assertEquals(8, channels.size(), "channel metrics are capped");
        for (int index = 0; index < channels.size(); index++)
        {
            CompoundTag channel = channels.getCompound(index);
            assertFalse(channel.getString("reaction").isBlank());
            assertFalse(channel.getString("id").isBlank());
            assertTrue(Double.isFinite(channel.getDouble("rate")));
            assertEquals(1.0, channel.getDouble("catalyst_activity"), 0.0);
        }
    }

    @Test
    void continuous136GetsP35DefaultsAndFiniteSettings()
    {
        CompoundTag tag = continuous136();
        MigrationReport report = BlockEntitySave.migrate(SaveCategory.CONTINUOUS_PROCESS, tag);

        assertTrue(report.ok(), report.toString());
        assertEquals(CURRENT, version(tag));
        assertContentSurvived(tag, "container", "ethanol", 800.0, 0.9, false);
        CompoundTag settings = tag.getCompound("settings");
        assertFalse(settings.contains(ContinuousProcessBlockEntity.TEMPERATURE_C),
                "non-finite legacy value is removed so the device default applies");
        assertEquals(1.0e9, settings.getDouble(ContinuousProcessBlockEntity.PRESSURE_PA), 0.0);
        assertEquals(100.0, settings.getDouble(ContinuousProcessBlockEntity.SEGMENT_COUNT), 0.0);
        assertEquals(0.0, settings.getDouble(ContinuousProcessBlockEntity.STAGES), 0.0);
        assertEquals(0.0, settings.getDouble(ContinuousProcessBlockEntity.REFLUX_RATIO),
                "non-finite legacy value is replaced by the kind default");
        assertEquals(64, tag.getString("status").length());
        // the P3.5 keys are present (some zero when unused by this kind)
        assertTrue(settings.contains(ContinuousProcessBlockEntity.STAGE_COUNT));
        assertEquals(0.0, settings.getDouble(ContinuousProcessBlockEntity.STAGE_COUNT), 0.0);
    }

    @Test
    void controllerTransientUpdateTagKeysAreRemoved()
    {
        CompoundTag tag = controller137();
        assertTrue(BlockEntitySave.migrate(SaveCategory.CONTROLLER, tag).ok());

        assertEquals(CURRENT, version(tag));
        for (String transientKey : List.of("pvValue", "outputPercent", "analogSignal",
                "faulted", "faultReason", "sensorFound"))
            assertFalse(tag.contains(transientKey), "transient key survived: " + transientKey);
        assertEquals(ControllerBlockEntity.DEFAULT_SETPOINT_C, tag.getDouble("setpointC"), 0.0);
        assertEquals(ControllerBlockEntity.MAX_GAIN, tag.getDouble("kp"), 0.0);
        assertEquals(0.0, tag.getDouble("ki"), 0.0);
        assertEquals(3.0, tag.getDouble("kd"), 0.0);
        assertEquals(100.0, tag.getDouble("manualOutputPercent"), 0.0);
        assertEquals(0.0, tag.getDouble("safeOutputPercent"), 0.0);
        assertEquals(0.0, tag.getDouble("outputMinPercent"), 0.0);
        assertEquals(100.0, tag.getDouble("outputMaxPercent"), 0.0);
        assertEquals(1, tag.getInt("mode"));
        assertEquals((byte) 1, tag.getByte("mode"));
        assertEquals(4.5, tag.getDouble("integralTerm"), 0.0);
        assertEquals(0L, tag.getLong("controlSteps"));
    }

    @Test
    void pump135GetsTheTwoLitreTankAndFreshClamps()
    {
        CompoundTag tag = pump135();
        MigrationReport report = BlockEntitySave.migrate(SaveCategory.PUMP, tag);

        assertTrue(report.ok(), report.toString());
        assertContentSurvived(tag, "tank", "water", 500.0, 1.0, false);
        assertEquals(PumpBlockEntity.TANK_CAPACITY_ML,
                tag.getCompound("tank").getInt("capacity"));
        assertEquals(1200, tag.getInt("speed_rpm"));
        assertEquals(MachineSettingsBlockEntity.ControlMode.values().length - 1,
                tag.getInt("control_mode"));
        assertEquals(MachineSettingsBlockEntity.ControlMode.values().length - 1,
                tag.getByte("control_mode"));
        assertFalse(tag.contains("redstone_signal"));
        assertEquals(CURRENT, version(tag));
    }

    @Test
    void machineSettings136IsClampedButKeepsBlockSpecificMissingDefaults()
    {
        CompoundTag tag = machineSettings136();
        assertTrue(BlockEntitySave.migrate(SaveCategory.MACHINE_SETTINGS, tag).ok());

        assertEquals(MachineSettingsBlockEntity.MAX_TEMPERATURE, tag.getDouble("targetTemperature"), 0.0);
        assertEquals(MachineSettingsBlockEntity.MAX_RPM, tag.getInt("rpm"));
        assertEquals(0, tag.getInt("powerWatts"));
        assertEquals(MachineSettingsBlockEntity.ControlMode.values().length - 1,
                tag.getInt("controlMode"));
        assertEquals(MachineSettingsBlockEntity.ControlMode.values().length - 1,
                tag.getByte("controlMode"));
        assertFalse(tag.contains("redstoneSignal"));

        // a tag that never stored the block-specific values must not gain them:
        // the mantle (250 C) and stirrer (120 C / 300 RPM) constructor defaults differ
        CompoundTag bare = new CompoundTag();
        bare.putInt("powerWatts", 10);
        assertTrue(BlockEntitySave.migrate(SaveCategory.MACHINE_SETTINGS, bare).ok());
        assertFalse(bare.contains("targetTemperature"));
        assertFalse(bare.contains("rpm"));
        assertEquals(0, bare.getInt("controlMode"));
    }

    @Test
    void migrationIsIdempotentAtTheCurrentVersion()
    {
        CompoundTag tag = pump135();
        assertTrue(BlockEntitySave.migrate(SaveCategory.PUMP, tag).ok());
        CompoundTag before = tag.copy();

        MigrationReport second = BlockEntitySave.migrate(SaveCategory.PUMP, tag);
        assertTrue(second.ok(), second.toString());
        assertFalse(second.migrated());
        assertTrue(second.issues().isEmpty());
        assertEquals(before, tag);
    }

    @Test
    void futureVersionKeepsTheOriginalTagAndReportsAnError()
    {
        CompoundTag tag = vessel135();
        tag.putInt(SaveSchema.VERSION_KEY, 99);
        tag.putDouble("dose", Double.NaN);
        CompoundTag before = tag.copy();

        MigrationReport report = BlockEntitySave.migrate(SaveCategory.VESSEL, tag);

        assertFalse(report.ok());
        assertFalse(report.supported());
        assertEquals(99, version(tag));
        assertTrue(Double.isNaN(tag.getDouble("dose")));
        assertEquals(before, tag);
        assertEquals("FUTURE_VERSION", report.errors().get(0).code());
    }

    @Test
    void updateTagPayloadsAreMarkedAndDistinguishableFromSaveTags()
    {
        CompoundTag update = new CompoundTag();
        update.putBoolean(BlockEntitySave.UPDATE_TAG_MARKER, true);
        assertTrue(BlockEntitySave.isUpdateTag(update));
        assertFalse(BlockEntitySave.isUpdateTag(new CompoundTag()), "save tags are never marked");
        assertFalse(BlockEntitySave.isUpdateTag(null));
    }

    @Test
    void unknownCategoryIsReportedAndLeavesTheTagAlone()
    {
        CompoundTag tag = new CompoundTag();
        tag.putString("keep", "value");
        MigrationReport report = BlockEntitySave.migrate(new SaveCategory("addon_probe"), tag);

        assertFalse(report.ok());
        assertEquals("UNKNOWN_CATEGORY", report.errors().get(0).code());
        assertEquals("value", tag.getString("keep"));
        assertFalse(tag.contains(SaveSchema.VERSION_KEY));
    }
}
