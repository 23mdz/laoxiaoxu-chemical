package com.chemical.blockentity;

import com.chemical.ChemicalMod;
import com.chemical.core.save.MigrationIssue;
import com.chemical.core.save.MigrationRegistry;
import com.chemical.core.save.MigrationReport;
import com.chemical.core.save.SaveCategory;
import com.chemical.core.save.SaveData;
import com.chemical.core.save.SaveGuards;
import com.chemical.core.save.SaveSchema;
import com.chemical.core.telemetry.PidController;
import net.minecraft.nbt.CompoundTag;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Save-format bootstrap for the block entities: one schema per
 * {@link SaveCategory} plus atomic application to a live NBT tag.
 *
 * <p>Every block entity calls {@link #migrate(SaveCategory, CompoundTag)} at
 * the start of {@code load()} and {@link #stamp(SaveCategory, CompoundTag)} at
 * the end of {@code saveAdditional()}. Migration works on a copy of the tag:
 * when every step succeeds the copy replaces the original (data preserved, new
 * keys added, current {@code data_version} stamped); when a step fails the
 * original tag stays untouched and the normal defensive load path applies, so
 * a bad or future save can never trap a world in an unloadable state.</p>
 *
 * <p>Schema versions (P3.9):</p>
 * <ul>
 *   <li>v1 = every save written before P3.9, which carries no
 *   {@code data_version} key;</li>
 *   <li>v2 = the current normalised format (clamped numbers, explicit
 *   defaults, bounded lists, no transient display keys).</li>
 * </ul>
 * The version numbers are per block-entity family; adding a field later adds a
 * v2 -&gt; v3 migration only for the affected family.</p>
 */
public final class BlockEntitySave
{
    /** Maximum channel metrics kept by a vessel snapshot (mirrors the BE's snapshot cap). */
    private static final int VESSEL_SNAPSHOT_CHANNELS = 8;
    /** Maximum attachment ids accepted from a legacy vessel tag. */
    private static final int VESSEL_MAX_ATTACHMENTS = 64;
    /** Hard cap for a container capacity read from a save tag. */
    private static final int CONTAINER_MAX_CAPACITY = 1_000_000;

    /** Numeric settings understood by {@link ContinuousProcessBlockEntity}. */
    private static final List<String> CONTINUOUS_SETTING_KEYS = List.of(
            ContinuousProcessBlockEntity.TEMPERATURE_C,
            ContinuousProcessBlockEntity.PRESSURE_PA,
            ContinuousProcessBlockEntity.HEAT_DUTY_W,
            ContinuousProcessBlockEntity.UA_W_PER_K,
            ContinuousProcessBlockEntity.COOLANT_C,
            ContinuousProcessBlockEntity.COOLANT_FLOW_LPS,
            ContinuousProcessBlockEntity.CONTROLLER_MAX_W,
            ContinuousProcessBlockEntity.SEGMENT_COUNT,
            ContinuousProcessBlockEntity.STAGES,
            ContinuousProcessBlockEntity.EXTRACT_K,
            ContinuousProcessBlockEntity.EVAPORATION_G_PER_S,
            ContinuousProcessBlockEntity.STAGE_COUNT,
            ContinuousProcessBlockEntity.FEED_STAGE,
            ContinuousProcessBlockEntity.REFLUX_RATIO,
            ContinuousProcessBlockEntity.DISTILLATE_FLOW,
            ContinuousProcessBlockEntity.CONDENSER_C,
            ContinuousProcessBlockEntity.CMO,
            ContinuousProcessBlockEntity.CONDENSER_TOTAL,
            ContinuousProcessBlockEntity.REBOILER_PARTIAL);

    private static final MigrationRegistry REGISTRY = buildRegistry();
    /**
     * V9-a: the multiblock schema lives in its own registry so the five
     * historical block-entity categories (and the existing contract test that
     * pins {@link #registry()} to exactly five) stay untouched. The public
     * migrate/stamp/currentVersion helpers route {@link SaveCategory#MULTIBLOCK}
     * here.
     */
    private static final MigrationRegistry MULTIBLOCK_REGISTRY = buildMultiblockRegistry();

    private BlockEntitySave()
    {
    }

    /** The catalog used by the block entities (also exposed for diagnostics/tests). */
    public static MigrationRegistry registry()
    {
        return REGISTRY;
    }

    /**
     * Migrates {@code tag} atomically to the category's current version.
     * A future version or a failing step leaves {@code tag} byte-for-byte
     * unchanged and returns a report with an error issue.
     */
    public static MigrationReport migrate(SaveCategory category, CompoundTag tag)
    {
        if (tag == null) throw new IllegalArgumentException("tag must not be null");
        CompoundTag scratch = tag.copy();
        MigrationReport report = registryFor(category).migrate(category, new NbtSaveData(scratch));
        if (report.ok())
        {
            commit(tag, scratch);
            if (report.migrated())
                ChemicalMod.LOGGER.debug("Save migration: {}", report.summary());
            for (MigrationIssue warning : report.warnings())
                ChemicalMod.LOGGER.warn("Save migration {}: {} {}", category,
                        warning.code(), warning.detail());
        }
        else
        {
            ChemicalMod.LOGGER.error("Save migration failed for {} ({}); keeping the original tag",
                    category, report.summary());
            for (MigrationIssue error : report.errors())
                ChemicalMod.LOGGER.error("  save migration {}: {} {}", error.code(), error.step(),
                        error.detail());
        }
        return report;
    }

    /**
     * Marker written into {@code getUpdateTag()} payloads. The network update
     * tag is not a save file: it deliberately carries transient dashboard
     * values that a migration would remove. The load path therefore skips
     * migration for a tag carrying this marker.
     */
    public static final String UPDATE_TAG_MARKER = "chemical_update_tag";

    /** Marks a client-sync/update payload so {@link #migrate} is not applied to it. */
    public static void markUpdateTag(CompoundTag tag)
    {
        if (tag != null) tag.putBoolean(UPDATE_TAG_MARKER, true);
    }

    /** True for a payload produced by a block entity's {@code getUpdateTag()}. */
    public static boolean isUpdateTag(CompoundTag tag)
    {
        return tag != null && tag.getBoolean(UPDATE_TAG_MARKER);
    }

    /** Writes the current schema version into a tag that is about to be saved. */
    public static void stamp(SaveCategory category, CompoundTag tag)
    {
        if (tag == null) return;
        int version = registryFor(category).schema(category)
                .map(SaveSchema::currentVersion)
                .orElse(SaveSchema.LEGACY_VERSION);
        tag.putInt(SaveSchema.VERSION_KEY, version);
    }

    /** Current version of a category (1 = legacy/no format yet). */
    public static int currentVersion(SaveCategory category)
    {
        return registryFor(category).schema(category).map(SaveSchema::currentVersion)
                .orElse(SaveSchema.LEGACY_VERSION);
    }

    /** The multiblock schema registry (V9-a); separate from the five legacy categories. */
    public static MigrationRegistry multiblockRegistry()
    {
        return MULTIBLOCK_REGISTRY;
    }

    private static MigrationRegistry registryFor(SaveCategory category)
    {
        return SaveCategory.MULTIBLOCK.equals(category) ? MULTIBLOCK_REGISTRY : REGISTRY;
    }

    // ---------------------------------------------------------------- schemas --

    private static MigrationRegistry buildRegistry()
    {
        MigrationRegistry registry = new MigrationRegistry();
        registry.register(vesselSchema());
        registry.register(continuousProcessSchema());
        registry.register(controllerSchema());
        registry.register(pumpSchema());
        registry.register(machineSettingsSchema());
        return registry;
    }

    private static MigrationRegistry buildMultiblockRegistry()
    {
        MigrationRegistry registry = new MigrationRegistry();
        registry.register(multiblockSchema());
        return registry;
    }

    private static SaveSchema vesselSchema()
    {
        return SaveSchema.builder(SaveCategory.VESSEL, 2)
                .migration(1, "normalise 1.35-1.38 vessel tag", BlockEntitySave::migrateVessel)
                .defaultBoolean("lampLit", false)
                .defaultBoolean("valveOpen", false)
                .defaultDouble("dose", 5.0)
                .defaultDouble("maxDose", 10.0)
                .defaultInt("doseMode", 0)
                .defaultInt("thermoMode", 0)
                .defaultDouble("thermoSetpoint", VesselBlockEntity.DEFAULT_THERMO_SETPOINT_C)
                .defaultDouble("thermoHysteresis", VesselBlockEntity.DEFAULT_THERMO_HYSTERESIS_C)
                .defaultBoolean("thermoLatched", false)
                .build();
    }

    private static void migrateVessel(SaveData data)
    {
        // Legacy 1.33-1.35 tags may predate the funnel dosing fields or carry
        // values written before the 0..50 mL clamp existed.
        removeNonFinite(data, "dose", "maxDose", "thermoSetpoint", "thermoHysteresis");
        clampDouble(data, "dose", 0.0, 50.0);
        clampDouble(data, "maxDose", 0.0, 50.0);
        clampDouble(data, "thermoSetpoint", 0.0, VesselBlockEntity.MAX_THERMO_SETPOINT_C);
        clampDouble(data, "thermoHysteresis", 0.0, VesselBlockEntity.MAX_THERMO_HYSTERESIS_C);
        clampInt(data, "doseMode", 0, VesselBlockEntity.DoseControlMode.values().length - 1);
        clampInt(data, "thermoMode", 0, 1);
        clampInt(data, "funnelSignal", 0, 15);
        // attachments: bounded, non-blank ids only (a corrupt list must not grow
        // the render/neighbour lookup table without limit)
        if (data.has("attachments"))
        {
            List<String> attachments = new ArrayList<>();
            for (String attachment : data.getStringList("attachments"))
                if (attachment != null && !attachment.isBlank() && !attachments.contains(attachment))
                    attachments.add(SaveGuards.bounded(attachment, 64, ""));
            data.putStringList("attachments", SaveGuards.boundedStrings(attachments,
                    VESSEL_MAX_ATTACHMENTS, 64));
        }
        // a stale channel snapshot is harmless but must stay bounded
        if (data.has("simChannels"))
        {
            List<SaveData> channels = new ArrayList<>();
            for (SaveData channel : data.getCompoundList("simChannels"))
            {
                if (channels.size() >= VESSEL_SNAPSHOT_CHANNELS) break;
                if (channel.getString("reaction", "").isBlank()) continue;
                if (channel.getString("id", "").isBlank()) continue;
                clampDouble(channel, "rate", -1.0e9, 1.0e9);
                clampDouble(channel, "cumulative_mol", -1.0e12, 1.0e12);
                clampDouble(channel, "product_g", -1.0e12, 1.0e12);
                clampDouble(channel, "catalyst_activity", 0.0, 1.0);
                channels.add(channel);
            }
            data.putCompoundList("simChannels", channels);
        }
        guardContainer(data.getCompound("container"));
    }

    private static SaveSchema continuousProcessSchema()
    {
        return SaveSchema.builder(SaveCategory.CONTINUOUS_PROCESS, 2)
                .migration(1, "P3.5 settings defaults + numeric clamps",
                        BlockEntitySave::migrateContinuousProcess)
                .defaultString("status", "idle", 64)
                .build();
    }

    /** V9-a multiblock controller: continuous-device normalisation plus bounded structure fields. */
    private static SaveSchema multiblockSchema()
    {
        return SaveSchema.builder(SaveCategory.MULTIBLOCK, 2)
                .migration(1, "V9-a multiblock structure fields + numeric clamps",
                        BlockEntitySave::migrateMultiblock)
                .defaultString("status", "idle", 64)
                .build();
    }

    private static void migrateMultiblock(SaveData data)
    {
        // reuse the container/settings/status normalisation of a continuous device
        migrateContinuousProcess(data);
        SaveData multiblock = data.getCompound("multiblock");
        if (multiblock == null) return;
        String pattern = multiblock.getString("pattern", "");
        if (!pattern.isEmpty())
        {
            String bounded = SaveGuards.bounded(pattern, 128, "");
            if (!bounded.isEmpty() && net.minecraft.resources.ResourceLocation.tryParse(bounded) != null)
                multiblock.putString("pattern", bounded);
            else
                multiblock.remove("pattern");
        }
        String state = multiblock.getString("state", "idle");
        if (!"idle".equals(state) && !"formed".equals(state) && !"broken".equals(state)) state = "idle";
        multiblock.putString("state", state);
        String baseKind = multiblock.getString("base_kind", "cstr_reactor");
        if (!"cstr_reactor".equals(baseKind) && !"distillation_column".equals(baseKind))
            baseKind = "cstr_reactor";
        multiblock.putString("base_kind", baseKind);
    }

    private static void migrateContinuousProcess(SaveData data)
    {
        clampInt(data, "kind", 0, ContinuousProcessBlockEntity.Kind.values().length - 1);
        int kindId = SaveGuards.clamp(data.getInt("kind", 0), 0,
                ContinuousProcessBlockEntity.Kind.values().length - 1);
        ContinuousProcessBlockEntity.Kind kind = ContinuousProcessBlockEntity.Kind.values()[kindId];

        SaveData settings = data.getCompound("settings");
        if (settings != null)
        {
            removeNonFinite(settings, CONTINUOUS_SETTING_KEYS.toArray(String[]::new));
            for (Map.Entry<String, Double> entry : p35Defaults(kind).entrySet())
                if (!settings.has(entry.getKey())) settings.putDouble(entry.getKey(), entry.getValue());
            clampSetting(settings, ContinuousProcessBlockEntity.TEMPERATURE_C, -273.15, 5000.0);
            clampSetting(settings, ContinuousProcessBlockEntity.PRESSURE_PA, 0.0, 1.0e9);
            clampSetting(settings, ContinuousProcessBlockEntity.HEAT_DUTY_W, -1.0e9, 1.0e9);
            clampSetting(settings, ContinuousProcessBlockEntity.UA_W_PER_K, 0.0, 1.0e9);
            clampSetting(settings, ContinuousProcessBlockEntity.COOLANT_C, -273.15, 5000.0);
            clampSetting(settings, ContinuousProcessBlockEntity.COOLANT_FLOW_LPS, 0.0, 1.0e6);
            clampSetting(settings, ContinuousProcessBlockEntity.CONTROLLER_MAX_W, 0.0, 1.0e9);
            clampSetting(settings, ContinuousProcessBlockEntity.SEGMENT_COUNT, 0.0, 100.0);
            clampSetting(settings, ContinuousProcessBlockEntity.STAGES, 0.0, 50.0);
            clampSetting(settings, ContinuousProcessBlockEntity.EXTRACT_K, 0.0, 1.0e6);
            clampSetting(settings, ContinuousProcessBlockEntity.EVAPORATION_G_PER_S, 0.0, 1.0e6);
            clampSetting(settings, ContinuousProcessBlockEntity.STAGE_COUNT, 0.0, 100.0);
            clampSetting(settings, ContinuousProcessBlockEntity.FEED_STAGE, 0.0, 100.0);
            clampSetting(settings, ContinuousProcessBlockEntity.REFLUX_RATIO, 0.0, 1000.0);
            clampSetting(settings, ContinuousProcessBlockEntity.DISTILLATE_FLOW, 0.0, 1.0e6);
            clampSetting(settings, ContinuousProcessBlockEntity.CONDENSER_C, -273.15, 5000.0);
            clampSetting(settings, ContinuousProcessBlockEntity.CMO, 0.0, 1.0);
            clampSetting(settings, ContinuousProcessBlockEntity.CONDENSER_TOTAL, 0.0, 1.0);
            clampSetting(settings, ContinuousProcessBlockEntity.REBOILER_PARTIAL, 0.0, 1.0);
        }
        if (data.has("status"))
            data.putString("status", SaveGuards.bounded(data.getString("status", "idle"), 64, "idle"));
        guardContainer(data.getCompound("container"));
    }

    /** Same P3.5 defaults as the block-entity constructor, restricted to the appended keys. */
    private static Map<String, Double> p35Defaults(ContinuousProcessBlockEntity.Kind kind)
    {
        Map<String, Double> defaults = new LinkedHashMap<>();
        defaults.put(ContinuousProcessBlockEntity.SEGMENT_COUNT, kind == ContinuousProcessBlockEntity.Kind.PFR ? 20.0 : 0.0);
        defaults.put(ContinuousProcessBlockEntity.STAGES, kind == ContinuousProcessBlockEntity.Kind.EXTRACTOR ? 3.0 : 0.0);
        defaults.put(ContinuousProcessBlockEntity.EXTRACT_K, kind == ContinuousProcessBlockEntity.Kind.EXTRACTOR ? 1.0 : 0.0);
        defaults.put(ContinuousProcessBlockEntity.EVAPORATION_G_PER_S, 0.0);
        boolean distillation = kind == ContinuousProcessBlockEntity.Kind.DISTILLATION;
        defaults.put(ContinuousProcessBlockEntity.STAGE_COUNT, distillation ? 10.0 : 0.0);
        defaults.put(ContinuousProcessBlockEntity.FEED_STAGE, distillation ? 5.0 : 0.0);
        defaults.put(ContinuousProcessBlockEntity.REFLUX_RATIO, distillation ? 2.0 : 0.0);
        defaults.put(ContinuousProcessBlockEntity.DISTILLATE_FLOW, distillation ? 0.154 : 0.0);
        defaults.put(ContinuousProcessBlockEntity.CONDENSER_C, distillation ? 25.0 : 0.0);
        defaults.put(ContinuousProcessBlockEntity.CMO, distillation ? 1.0 : 0.0);
        defaults.put(ContinuousProcessBlockEntity.CONDENSER_TOTAL, distillation ? 1.0 : 0.0);
        defaults.put(ContinuousProcessBlockEntity.REBOILER_PARTIAL, distillation ? 1.0 : 0.0);
        return defaults;
    }

    private static SaveSchema controllerSchema()
    {
        return SaveSchema.builder(SaveCategory.CONTROLLER, 2)
                .migration(1, "normalise P3.8 controller tag, drop transient panel values",
                        BlockEntitySave::migrateController)
                .defaultDouble("setpointC", ControllerBlockEntity.DEFAULT_SETPOINT_C)
                .defaultDouble("kp", PidController.DEFAULT_KP)
                .defaultDouble("ki", PidController.DEFAULT_KI)
                .defaultDouble("kd", PidController.DEFAULT_KD)
                .defaultInt("mode", 0)
                .defaultDouble("manualOutputPercent", 0.0)
                .defaultDouble("safeOutputPercent", ControllerBlockEntity.SAFE_OUTPUT_PERCENT)
                .defaultDouble("outputMinPercent", PidController.DEFAULT_OUTPUT_MIN)
                .defaultDouble("outputMaxPercent", PidController.DEFAULT_OUTPUT_MAX)
                .defaultInt("pvSource", 0)
                .defaultDouble("integralTerm", 0.0)
                .defaultLong("controlSteps", 0L)
                .build();
    }

    private static void migrateController(SaveData data)
    {
        // the display uses the update tag only; a legacy save must not restart
        // with a frozen panel value (fault reason, sensor presence, PV, output)
        for (String transientKey : List.of("pvValue", "outputPercent", "analogSignal",
                "faulted", "faultReason", "sensorFound"))
            data.remove(transientKey);
        removeNonFinite(data, "setpointC", "kp", "ki", "kd", "manualOutputPercent",
                "safeOutputPercent", "outputMinPercent", "outputMaxPercent", "integralTerm");
        clampDouble(data, "setpointC", ControllerBlockEntity.MIN_SETPOINT_C,
                ControllerBlockEntity.MAX_SETPOINT_C);
        clampDouble(data, "kp", 0.0, ControllerBlockEntity.MAX_GAIN);
        clampDouble(data, "ki", 0.0, ControllerBlockEntity.MAX_GAIN);
        clampDouble(data, "kd", 0.0, ControllerBlockEntity.MAX_GAIN);
        clampDouble(data, "manualOutputPercent", 0.0, 100.0);
        clampDouble(data, "safeOutputPercent", 0.0, 100.0);
        clampDouble(data, "outputMinPercent", 0.0, 100.0);
        clampDouble(data, "outputMaxPercent", 0.0, 100.0);
        clampInt(data, "mode", 0, PidController.Mode.values().length - 1);
        clampInt(data, "pvSource", 0, ControllerBlockEntity.PvSource.values().length - 1);
        long steps = data.getLong("controlSteps", 0L);
        if (steps < 0L) data.putLong("controlSteps", 0L);
        double min = data.getDouble("outputMinPercent", PidController.DEFAULT_OUTPUT_MIN);
        double max = data.getDouble("outputMaxPercent", PidController.DEFAULT_OUTPUT_MAX);
        if (max <= min)
        {
            data.putDouble("outputMinPercent", PidController.DEFAULT_OUTPUT_MIN);
            data.putDouble("outputMaxPercent", PidController.DEFAULT_OUTPUT_MAX);
        }
    }

    private static SaveSchema pumpSchema()
    {
        return SaveSchema.builder(SaveCategory.PUMP, 2)
                .migration(1, "1 L tank bump, numeric clamps, drop transient signal",
                        BlockEntitySave::migratePump)
                .defaultInt("speed_rpm", 0)
                .defaultInt("control_mode", 0)
                .build();
    }

    private static void migratePump(SaveData data)
    {
        SaveData tank = data.getCompound("tank");
        if (tank != null)
        {
            // 1.32-1.33 pumps stored a 1 L tank; without the second litre the
            // self-priming filled the tank and blocked every water bucket
            if (tank.has("capacity"))
            {
                int capacity = tank.getInt("capacity", PumpBlockEntity.TANK_CAPACITY_ML);
                if (capacity < PumpBlockEntity.TANK_CAPACITY_ML)
                    tank.putInt("capacity", PumpBlockEntity.TANK_CAPACITY_ML);
                else
                    clampInt(tank, "capacity", 1, CONTAINER_MAX_CAPACITY);
            }
            clampDouble(tank, "temperature", -273.15, 5000.0);
            clampDouble(tank, "pressureBoostKpa", -1.0e6, 1.0e6);
        }
        clampInt(data, "speed_rpm", 0, MAX_PUMP_RPM);
        clampInt(data, "control_mode", 0, MachineSettingsBlockEntity.ControlMode.values().length - 1);
        // transient dashboard signal: never part of the disk format
        data.remove("redstone_signal");
    }

    /** Mirrors the pump's own UI bound; kept here so the migration does not depend on a GUI class. */
    private static final int MAX_PUMP_RPM = 1200;

    private static SaveSchema machineSettingsSchema()
    {
        return SaveSchema.builder(SaveCategory.MACHINE_SETTINGS, 2)
                .migration(1, "numeric clamps, drop transient signal",
                        BlockEntitySave::migrateMachineSettings)
                .defaultInt("powerWatts", 0)
                .defaultInt("controlMode", 0)
                .build();
    }

    private static void migrateMachineSettings(SaveData data)
    {
        // targetTemperature/rpm must stay absent when the old tag omitted them:
        // the stirrer and the mantle have different constructor defaults
        if (data.has("targetTemperature"))
        {
            double value = data.getDouble("targetTemperature", Double.NaN);
            if (Double.isFinite(value))
                data.putDouble("targetTemperature", SaveGuards.clamp(value,
                        MachineSettingsBlockEntity.MIN_TEMPERATURE, MachineSettingsBlockEntity.MAX_TEMPERATURE));
            else
                data.remove("targetTemperature");
        }
        if (data.has("rpm"))
        {
            int value = data.getInt("rpm", MachineSettingsBlockEntity.MIN_RPM);
            data.putInt("rpm", SaveGuards.clamp(value,
                    MachineSettingsBlockEntity.MIN_RPM, MachineSettingsBlockEntity.MAX_RPM));
        }
        clampInt(data, "powerWatts", 0, 2000);
        clampInt(data, "controlMode", 0, MachineSettingsBlockEntity.ControlMode.values().length - 1);
        data.remove("redstoneSignal");
    }

    // ---------------------------------------------------------------- helpers --

    private static void commit(CompoundTag target, CompoundTag migrated)
    {
        for (String key : List.copyOf(target.getAllKeys())) target.remove(key);
        target.merge(migrated);
    }

    private static void guardContainer(SaveData container)
    {
        if (container == null) return;
        if (container.has("capacity"))
            clampInt(container, "capacity", 1, CONTAINER_MAX_CAPACITY);
        clampDouble(container, "temperature", -273.15, 5000.0);
        clampDouble(container, "pressureBoostKpa", -1.0e6, 1.0e6);
    }

    private static void clampSetting(SaveData data, String key, double min, double max)
    {
        if (data.has(key)) clampDouble(data, key, min, max);
    }

    private static void clampDouble(SaveData data, String key, double min, double max)
    {
        if (!data.has(key)) return;
        double value = data.getDouble(key, Double.NaN);
        if (!Double.isFinite(value)) data.remove(key);
        else data.putDouble(key, SaveGuards.clamp(value, min, max));
    }

    private static void clampInt(SaveData data, String key, int min, int max)
    {
        if (!data.has(key)) return;
        data.putInt(key, SaveGuards.clamp(data.getInt(key, min), min, max));
    }

    private static void removeNonFinite(SaveData data, String... keys)
    {
        for (String key : keys)
        {
            if (!data.has(key)) continue;
            if (!Double.isFinite(data.getDouble(key, Double.NaN))) data.remove(key);
        }
    }
}
