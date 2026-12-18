package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.apparatus.network.NodeKind;
import com.chemical.apparatus.PortType;
import com.chemical.apparatus.SealState;
import com.chemical.block.ContinuousProcessBlock;
import com.chemical.block.CoolingJacketBlock;
import com.chemical.block.PipeBlock;
import com.chemical.block.PumpBlock;
import com.chemical.block.VesselBlock;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.core.save.SaveCategory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Block entity of the P3.4 continuous process line: CSTR reactor, flash drum,
 * heat exchanger, storage tank and inline heater.
 *
 * <p>One block entity type serves all five devices; the {@link Kind} selects the
 * container capacity, the default parameters and the unit operation the
 * flowsheet compiler attaches. The block entity itself owns the world-side
 * state (fluid holdup, parameters, the last SolveReport / diagnostics panel);
 * the physics stays in the pure-Java {@code core/unitop} devices and is driven
 * by the flowsheet scheduler's fixed step.</p>
 *
 * <p>Topology: the block exposes the same six-face TUBE port table as the
 * vessels/pipes, so the existing apparatus network and the P3 port-graph
 * compiler discover it without special cases.</p>
 */
public class ContinuousProcessBlockEntity extends BlockEntity implements NetworkNode
{
    /** The five P3.4 devices plus the four P3.5 separation/reactor devices. */
    public enum Kind
    {
        CSTR("cstr_reactor", 4_000),
        FLASH("flash_drum", 2_000),
        HEAT_EXCHANGER("heat_exchanger", 1_000),
        TANK("process_tank", 10_000),
        HEATER("process_heater", 1_000),
        PFR("pfr_reactor", 3_000),
        EXTRACTOR("extractor", 4_000),
        CRYSTALLIZER("crystallizer", 4_000),
        DRYER("dryer", 2_000),
        /** P3.5-5b equilibrium-stage distillation column (appended to keep save ordinals stable). */
        DISTILLATION("distillation_column", 6_000),
        /**
         * P4.2 gas compressor. Appended so older save ordinals stay valid; the
         * block id is {@code process_compressor} because the standalone
         * {@code compressor} machine already owns that id.
         */
        COMPRESSOR("process_compressor", 1_000),
        /** P4.2 gas absorber (appended after the compressor; older ordinals unchanged). */
        ABSORBER("process_absorber", 2_000),
        /** P4.2 gas-separation unit (appended after the absorber; older ordinals unchanged). */
        GAS_SEPARATION("process_gas_separation", 3_000),
        /** P4.2 solids roaster (appended after the gas separation; older ordinals unchanged). */
        ROASTER("process_roaster", 4_000),
        /** P4.2 chlor-alkali electrolyser (appended after the roaster; older ordinals unchanged). */
        ELECTROLYZER("process_electrolyzer", 5_000);

        private final String blockId;
        private final int capacityMl;

        Kind(String blockId, int capacityMl)
        {
            this.blockId = blockId;
            this.capacityMl = capacityMl;
        }

        /**
         * True for the P3.5 devices whose block carries the {@code facing} /
         * {@code active} blockstate and the original non-cube model.
         */
        public boolean directional()
        {
            return this == PFR || this == EXTRACTOR || this == CRYSTALLIZER || this == DRYER
                    || this == DISTILLATION;
        }

        /** True for a P3.5 device (PFR / extractor / crystalliser / dryer / column). */
        public boolean p35()
        {
            return directional();
        }

        public String blockId()
        {
            return blockId;
        }

        public int capacityMl()
        {
            return capacityMl;
        }

        public String label()
        {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Kind byId(int id)
        {
            Kind[] values = values();
            if (id < 0) return CSTR;
            if (id >= values.length) return values[values.length - 1];
            return values[id];
        }
    }

    public static final String TEMPERATURE_C = "target_temperature_c";
    public static final String PRESSURE_PA = "pressure_pa";
    public static final String HEAT_DUTY_W = "heat_duty_w";
    public static final String UA_W_PER_K = "ua_w_per_k";
    public static final String COOLANT_C = "coolant_temperature_c";
    public static final String COOLANT_FLOW_LPS = "coolant_flow_lps";
    public static final String CONTROLLER_MAX_W = "controller_max_w";
    /** PFR cascade size (1..100). */
    public static final String SEGMENT_COUNT = "segment_count";
    /** Extractor cross-current stage count (1..50). */
    public static final String STAGES = "stages";
    /** Explicit distribution coefficient K of the simplified LLE extractor. */
    public static final String EXTRACT_K = "extract_k";
    /** Crystalliser simplified-evaporation rate, grams of solvent per second (0 = cooling only). */
    public static final String EVAPORATION_G_PER_S = "evaporation_g_per_s";
    /** Distillation column: N equilibrium stages (total condenser and reboiler excluded). */
    public static final String STAGE_COUNT = "stage_count";
    /** Distillation column: 1-based feed stage counted from the top. */
    public static final String FEED_STAGE = "feed_stage";
    /** Distillation column: reflux ratio R = L_r / D. */
    public static final String REFLUX_RATIO = "reflux_ratio";
    /** Distillation column: distillate molar flow D, mol/s (no default split ratio is hidden). */
    public static final String DISTILLATE_FLOW = "distillate_flow_mol_s";
    /** Distillation column: total-condenser operating temperature, degrees C. */
    public static final String CONDENSER_C = "condenser_temperature_c";
    /** Distillation column: constant-molar-overflow mode (1 supported, 0 is rejected). */
    public static final String CMO = "cmo";
    /** Distillation column: total condenser (1 supported, 0 = partial condenser rejected). */
    public static final String CONDENSER_TOTAL = "condenser_total";
    /** Distillation column: independent partial-vapourisation equilibrium reboiler (1 supported). */
    public static final String REBOILER_PARTIAL = "reboiler_partial_equilibrium";
    /** Compressor pressure ratio p_out / p_in (>= 1). */
    public static final String PRESSURE_RATIO = "pressure_ratio";
    /** Compressor isentropic efficiency, 0 < eta <= 1. */
    public static final String ISENTROPIC_EFFICIENCY = "isentropic_efficiency";
    /** Compressor gas heat capacity, J/(mol*K). */
    public static final String CP_J_PER_MOL_K = "cp_j_per_mol_k";
    /** Compressor heat-capacity ratio gamma = cp/cv (> 1). */
    public static final String GAMMA = "gamma";
    /** Available shaft power for the compressor, W (0 = no explicit limit). */
    public static final String POWER_W = "power_w";
    /** Absorber Henry constant C* = H * p, mol/(m3*Pa). */
    public static final String HENRY_CONSTANT = "henry_constant";
    /** Absorber overall mass-transfer coefficient KLa, 1/s. */
    public static final String KLA_PER_S = "kla_per_s";
    /** Absorber gas-liquid contact volume, m3. */
    public static final String CONTACT_VOLUME_M3 = "contact_volume_m3";
    /** Absorber design liquid-to-gas molar ratio. */
    public static final String LIQUID_GAS_RATIO = "liquid_gas_ratio";
    /** Gas-separation adsorbent mass, kg. */
    public static final String ADSORBENT_MASS_KG = "adsorbent_mass_kg";
    /** Gas-separation Langmuir capacity qmax, mol/kg. */
    public static final String QMAX_MOL_PER_KG = "qmax_mol_per_kg";
    /** Gas-separation species-A Langmuir affinity, 1/Pa. */
    public static final String AFFINITY_A_PA_INV = "affinity_a_pa_inv";
    /** Gas-separation species-B Langmuir affinity, 1/Pa. */
    public static final String AFFINITY_B_PA_INV = "affinity_b_pa_inv";
    /** Gas-separation regeneration-energy estimate, J/mol. */
    public static final String REGEN_ENERGY_J_PER_MOL = "regen_energy_j_per_mol";
    /** Roaster mean solids residence time override, s (0 = auto from holdup/flow). */
    public static final String RESIDENCE_S = "residence_s";
    /** Roaster O2 partial pressure, Pa. */
    public static final String O2_PARTIAL_PA = "o2_partial_pa";
    /** Roaster Arrhenius pre-exponential rate constant, 1/s. */
    public static final String RATE_CONSTANT_PER_S = "rate_constant_per_s";
    /** Roaster activation energy, J/mol. */
    public static final String ACTIVATION_ENERGY_J_PER_MOL = "activation_energy_j_per_mol";
    /** Roaster solids holdup, mol (sets the residence time when residence_s is 0). */
    public static final String SOLIDS_HOLDUP_MOL = "solids_holdup_mol";
    /** Electrolyser cell current, A. */
    public static final String CURRENT_A = "current_a";
    /** Electrolyser cell voltage, V. */
    public static final String VOLTAGE_V = "voltage_v";
    /** Electrolyser faradaic efficiency in (0, 1]. */
    public static final String FARADAIC_EFFICIENCY = "faradaic_efficiency";
    /** Fraction of the charge carried by sodium migration through the membrane, 0..1. */
    public static final String MEMBRANE_NA_FRACTION = "membrane_na_fraction";

    /**
     * Semantic ports of the distillation column. The flowsheet maps the physical
     * block faces onto {@code feed} / {@code distillate} / {@code bottoms};
     * {@code reflux} is an internal CMO stream (the total condenser returns it
     * inside the model) and is exposed as the fourth device port for the GUI,
     * the model and the self-test. It deliberately carries no external
     * material edge: routing the internal reflux twice would double-count mass.
     */
    public static final List<String> DISTILLATION_PORTS =
            List.of("feed", "distillate", "bottoms", "reflux");

    private static final String TAG_SETTINGS = "settings";
    private static final String TAG_CONTAINER = "container";
    private static final String TAG_SOLUTE = "solute";
    /** Absolute bound of one persisted device parameter; larger values are clamped. */
    public static final double MAX_SETTING_ABSOLUTE = 1.0e9;
    /** Bounds of the synced load diagnostics (malformed NBT reporting). */
    public static final int MAX_LOAD_DIAGNOSTICS = 16;
    public static final int MAX_LOAD_DIAGNOSTIC_CHARS = 160;
    /** Bounds of the synced metric rows and diagnostics per update tag. */
    public static final int MAX_SYNCED_METRICS = 64;

    private Kind kind;
    private final SimpleChemicalContainer container;
    private final Map<String, Double> settings = new LinkedHashMap<>();
    /** Separation-unit solute override: "" = auto, otherwise a substance id. */
    private String solute = "";
    private final Map<String, String> metrics = new LinkedHashMap<>();
    private final List<String> diagnostics = new ArrayList<>();
    /**
     * P3.9: diagnostics of the last NBT load (malformed/clamped parameter
     * values). Kept apart from the per-step unit diagnostics so a publish step
     * cannot mask them; both are merged by {@link #diagnostics()}.
     */
    private final List<String> loadDiagnostics = new ArrayList<>();
    private final List<String> loadDiagnosticsView =
            java.util.Collections.unmodifiableList(loadDiagnostics);
    private String status = "idle";
    private int tickCounter;
    private int lastSyncSignature;

    public ContinuousProcessBlockEntity(BlockPos pos, BlockState state, Kind kind)
    {
        this(ChemicalRegistries.CONTINUOUS_PROCESS_BLOCK_ENTITY.get(), pos, state, kind);
    }

    /**
     * V9-a: a subclass that owns its own block-entity type (the multiblock
     * controller) passes it here. The existing constructors keep using the
     * continuous-process type and behave exactly as before.
     */
    protected ContinuousProcessBlockEntity(
            net.minecraft.world.level.block.entity.BlockEntityType<?> type,
            BlockPos pos, BlockState state, Kind kind)
    {
        super(type, pos, state);
        this.kind = kind;
        this.container = new SimpleChemicalContainer(kind.capacityMl());
        settings.putAll(defaultSettings(kind));
    }

    /** Block-entity-type supplier: the kind is carried by the block. */
    public ContinuousProcessBlockEntity(BlockPos pos, BlockState state)
    {
        this(pos, state, state.getBlock() instanceof ContinuousProcessBlock block
                ? block.kind() : Kind.TANK);
    }

    private static Map<String, Double> defaultSettings(Kind kind)
    {
        Map<String, Double> defaults = new LinkedHashMap<>();
        defaults.put(TEMPERATURE_C, switch (kind)
        {
            case CSTR, PFR -> 80.0;
            case FLASH -> 70.0;
            case CRYSTALLIZER -> 20.0;
            case DISTILLATION -> 78.0;
            case ROASTER -> 900.0;
            default -> 25.0;
        });
        defaults.put(PRESSURE_PA, kind == Kind.FLASH ? 45_000.0 : 101_325.0);
        defaults.put(HEAT_DUTY_W, switch (kind)
        {
            case HEATER -> 5_000.0;
            case DRYER -> 50_000.0;
            default -> 0.0;
        });
        defaults.put(UA_W_PER_K, kind == Kind.HEAT_EXCHANGER ? 200.0 : 0.0);
        defaults.put(COOLANT_C, 20.0);
        defaults.put(COOLANT_FLOW_LPS, kind == Kind.HEAT_EXCHANGER ? 0.5 : 0.0);
        defaults.put(CONTROLLER_MAX_W, kind == Kind.CSTR ? 50_000.0 : 0.0);
        defaults.put(SEGMENT_COUNT, kind == Kind.PFR ? 20.0 : kind == Kind.ROASTER ? 4.0 : 0.0);
        defaults.put(STAGES, kind == Kind.EXTRACTOR ? 3.0 : 0.0);
        defaults.put(EXTRACT_K, kind == Kind.EXTRACTOR ? 1.0 : 0.0);
        defaults.put(EVAPORATION_G_PER_S, 0.0);
        // the standard case (P3.5-3a): N=10, f=5, R=2, D*=0.154 mol/s, 1 atm
        defaults.put(STAGE_COUNT, kind == Kind.DISTILLATION ? 10.0 : 0.0);
        defaults.put(FEED_STAGE, kind == Kind.DISTILLATION ? 5.0 : 0.0);
        defaults.put(REFLUX_RATIO, kind == Kind.DISTILLATION ? 2.0 : 0.0);
        defaults.put(DISTILLATE_FLOW, kind == Kind.DISTILLATION ? 0.154 : 0.0);
        defaults.put(CONDENSER_C, kind == Kind.DISTILLATION ? 25.0 : 0.0);
        defaults.put(CMO, kind == Kind.DISTILLATION ? 1.0 : 0.0);
        defaults.put(CONDENSER_TOTAL, kind == Kind.DISTILLATION ? 1.0 : 0.0);
        defaults.put(REBOILER_PARTIAL, kind == Kind.DISTILLATION ? 1.0 : 0.0);
        defaults.put(PRESSURE_RATIO, kind == Kind.COMPRESSOR ? 2.0 : 0.0);
        defaults.put(ISENTROPIC_EFFICIENCY, kind == Kind.COMPRESSOR ? 0.8 : 0.0);
        defaults.put(CP_J_PER_MOL_K, kind == Kind.COMPRESSOR ? 29.1 : 0.0);
        defaults.put(GAMMA, kind == Kind.COMPRESSOR ? 1.4 : 0.0);
        defaults.put(POWER_W, 0.0);
        defaults.put(HENRY_CONSTANT, kind == Kind.ABSORBER ? 1.0e-4 : 0.0);
        defaults.put(KLA_PER_S, kind == Kind.ABSORBER ? 1.0e-2 : 0.0);
        defaults.put(CONTACT_VOLUME_M3, kind == Kind.ABSORBER ? 1.0 : 0.0);
        defaults.put(LIQUID_GAS_RATIO, kind == Kind.ABSORBER ? 1.0 : 0.0);
        defaults.put(ADSORBENT_MASS_KG, kind == Kind.GAS_SEPARATION ? 1.0 : 0.0);
        defaults.put(QMAX_MOL_PER_KG, kind == Kind.GAS_SEPARATION ? 1.0 : 0.0);
        defaults.put(AFFINITY_A_PA_INV, kind == Kind.GAS_SEPARATION ? 1.0e-4 : 0.0);
        defaults.put(AFFINITY_B_PA_INV, kind == Kind.GAS_SEPARATION ? 1.0e-5 : 0.0);
        defaults.put(REGEN_ENERGY_J_PER_MOL, kind == Kind.GAS_SEPARATION ? 2_500.0 : 0.0);
        defaults.put(RESIDENCE_S, 0.0);
        defaults.put(O2_PARTIAL_PA, 0.0);
        defaults.put(RATE_CONSTANT_PER_S, kind == Kind.ROASTER ? 1.0e6 : 0.0);
        defaults.put(ACTIVATION_ENERGY_J_PER_MOL, kind == Kind.ROASTER ? 120_000.0 : 0.0);
        defaults.put(SOLIDS_HOLDUP_MOL, kind == Kind.ROASTER ? 1.0 : 0.0);
        defaults.put(CURRENT_A, kind == Kind.ELECTROLYZER ? 1_000.0 : 0.0);
        defaults.put(VOLTAGE_V, kind == Kind.ELECTROLYZER ? 3.0 : 0.0);
        defaults.put(FARADAIC_EFFICIENCY, kind == Kind.ELECTROLYZER ? 1.0 : 0.0);
        defaults.put(MEMBRANE_NA_FRACTION, kind == Kind.ELECTROLYZER ? 1.0 : 0.0);
        return defaults;
    }

    // ------------------------------------------------------------- access ----

    public Kind deviceKind()
    {
        return kind;
    }

    /**
     * V9-a base hook: switches the device kind and fills only the settings
     * whose current value is still the old kind's default (or missing). A value
     * the player changed is kept; capacity is set by the caller
     * (the multiblock controller applies its pattern scaling).
     */
    protected void rebindKind(Kind newKind)
    {
        if (newKind == null || newKind == kind) return;
        Map<String, Double> oldDefaults = defaultSettings(kind);
        Map<String, Double> newDefaults = defaultSettings(newKind);
        for (Map.Entry<String, Double> entry : newDefaults.entrySet())
        {
            Double current = settings.get(entry.getKey());
            if (current == null || current.equals(oldDefaults.get(entry.getKey())))
                settings.put(entry.getKey(), entry.getValue());
        }
        kind = newKind;
        setChanged();
    }

    /**
     * V9-a base hook: the save category used by load/save. Continuous devices
     * keep {@link SaveCategory#CONTINUOUS_PROCESS}; only the multiblock
     * controller overrides it.
     */
    protected SaveCategory saveCategory()
    {
        return SaveCategory.CONTINUOUS_PROCESS;
    }

    public IChemicalContainer getContainer()
    {
        return container;
    }

    public double setting(String key)
    {
        return settings.getOrDefault(key, 0.0);
    }

    public void setSetting(String key, double value)
    {
        if (key == null || !Double.isFinite(value)) return;
        if (Math.abs(settings.getOrDefault(key, Double.NaN) - value) < 1e-9) return;
        settings.put(key, value);
        commit();
    }

    /**
     * Configured solute id of a separation device ({@code ""} = auto). It is
     * stored as a plain device parameter (NBT {@code solute}) so a separator
     * never has to derive its solute from a plant-wide target.
     */
    public String solute()
    {
        return solute;
    }

    public void setSolute(String substanceId)
    {
        String normalized = normalizeSolute(substanceId);
        if (normalized.equals(solute)) return;
        solute = normalized;
        commit();
    }

    private static String normalizeSolute(String substanceId)
    {
        if (substanceId == null) return "";
        String normalized = substanceId.trim().toLowerCase(Locale.ROOT);
        return normalized.matches("[a-z0-9_]+") ? normalized : "";
    }

    public double targetTemperatureC()
    {
        return setting(TEMPERATURE_C);
    }

    public void setTargetTemperatureC(double celsius)
    {
        // the roaster runs at kiln temperatures; the other units keep the
        // original 0..400 C panel range
        double maximum = kind == Kind.ROASTER ? 1200.0 : 400.0;
        setSetting(TEMPERATURE_C, Math.max(0.0, Math.min(maximum, celsius)));
    }

    public double targetTemperatureK()
    {
        return targetTemperatureC() + 273.15;
    }

    public double pressurePa()
    {
        return Math.max(0.0, setting(PRESSURE_PA));
    }

    public double heatDutyW()
    {
        return setting(HEAT_DUTY_W);
    }

    public double uaWPerK()
    {
        return Math.max(0.0, setting(UA_W_PER_K));
    }

    public double coolantTemperatureK()
    {
        return setting(COOLANT_C) + 273.15;
    }

    public double coolantFlowLps()
    {
        return Math.max(0.0, setting(COOLANT_FLOW_LPS));
    }

    /** PFR cascade size, integer 1..100 (default 20). */
    public int segmentCount()
    {
        return (int) Math.max(1.0, Math.min(100.0, Math.round(setting(SEGMENT_COUNT))));
    }

    /** Extractor cross-current stage count, integer 1..50 (default 3). */
    public int stageCount()
    {
        return (int) Math.max(1.0, Math.min(50.0, Math.round(setting(STAGES))));
    }

    /** Explicit extractor distribution coefficient K (default 1.0). */
    public double extractK()
    {
        return Math.max(0.01, Math.min(100.0, setting(EXTRACT_K)));
    }

    /** Crystalliser evaporative solvent rate in grams per second (0 = cooling only). */
    public double evaporationGPerS()
    {
        return Math.max(0.0, setting(EVAPORATION_G_PER_S));
    }

    /** Compressor pressure ratio p_out / p_in, clamped to 1..20 (default 2.0). */
    public double pressureRatio()
    {
        return Math.max(1.0, Math.min(20.0, setting(PRESSURE_RATIO)));
    }

    /** Compressor isentropic efficiency, clamped to 0.1..1 (default 0.8). */
    public double isentropicEfficiency()
    {
        return Math.max(0.1, Math.min(1.0, setting(ISENTROPIC_EFFICIENCY)));
    }

    /** Compressor gas heat capacity, J/(mol*K), clamped to 1..1000 (default 29.1). */
    public double cpJPerMolK()
    {
        return Math.max(1.0, Math.min(1000.0, setting(CP_J_PER_MOL_K)));
    }

    /** Compressor heat-capacity ratio gamma, clamped to 1.01..2 (default 1.4). */
    public double gamma()
    {
        return Math.max(1.01, Math.min(2.0, setting(GAMMA)));
    }

    /** Available shaft power for the compressor, W; 0 means no explicit limit. */
    public double compressorPowerW()
    {
        return Math.max(0.0, setting(POWER_W));
    }

    /** Absorber Henry constant, mol/(m3*Pa), clamped to 1e-8..1 (default 1e-4). */
    public double henryConstant()
    {
        return Math.max(1.0e-8, Math.min(1.0, setting(HENRY_CONSTANT)));
    }

    /** Absorber KLa, 1/s, clamped to 1e-6..100 (default 0.01). */
    public double klaPerSecond()
    {
        return Math.max(1.0e-6, Math.min(100.0, setting(KLA_PER_S)));
    }

    /** Absorber contact volume, m3, clamped to 1e-6..1000 (default 1.0). */
    public double contactVolumeM3()
    {
        return Math.max(1.0e-6, Math.min(1000.0, setting(CONTACT_VOLUME_M3)));
    }

    /** Absorber design liquid/gas ratio, clamped to 0.01..100 (default 1.0). */
    public double liquidGasRatio()
    {
        return Math.max(0.01, Math.min(100.0, setting(LIQUID_GAS_RATIO)));
    }

    /** Gas-separation adsorbent mass, kg, clamped to 0.01..1000 (default 1.0). */
    public double adsorbentMassKg()
    {
        return Math.max(0.01, Math.min(1000.0, setting(ADSORBENT_MASS_KG)));
    }

    /** Gas-separation Langmuir capacity qmax, mol/kg, clamped to 1e-3..100 (default 1.0). */
    public double qmaxMolPerKg()
    {
        return Math.max(1.0e-3, Math.min(100.0, setting(QMAX_MOL_PER_KG)));
    }

    /** Gas-separation species-A affinity, 1/Pa, clamped to 1e-10..1 (default 1e-4). */
    public double affinityAPaInv()
    {
        return Math.max(1.0e-10, Math.min(1.0, setting(AFFINITY_A_PA_INV)));
    }

    /** Gas-separation species-B affinity, 1/Pa, clamped to 1e-10..1 (default 1e-5). */
    public double affinityBPaInv()
    {
        return Math.max(1.0e-10, Math.min(1.0, setting(AFFINITY_B_PA_INV)));
    }

    /** Gas-separation regeneration-energy estimate, J/mol, clamped to 0..1e6 (default 2500). */
    public double regenerationEnergyJPerMol()
    {
        return Math.max(0.0, Math.min(1.0e6, setting(REGEN_ENERGY_J_PER_MOL)));
    }

    /** Roaster residence time override, s (0 = auto), clamped to 0..1e6. */
    public double roasterResidenceS()
    {
        return Math.max(0.0, Math.min(1.0e6, setting(RESIDENCE_S)));
    }

    /** Roaster O2 partial pressure, Pa, clamped to 0..1e7 (default 0). */
    public double o2PartialPressurePa()
    {
        return Math.max(0.0, Math.min(1.0e7, setting(O2_PARTIAL_PA)));
    }

    /** Roaster Arrhenius A, 1/s, clamped to 1e-6..1e12 (default 1e6). */
    public double roasterRateConstantPerS()
    {
        return Math.max(1.0e-6, Math.min(1.0e12, setting(RATE_CONSTANT_PER_S)));
    }

    /** Roaster activation energy, J/mol, clamped to 0..1e6 (default 120000). */
    public double roasterActivationEnergyJPerMol()
    {
        return Math.max(0.0, Math.min(1.0e6, setting(ACTIVATION_ENERGY_J_PER_MOL)));
    }

    /** Roaster solids holdup, mol, clamped to 1e-6..1e6 (default 1.0). */
    public double solidsHoldupMol()
    {
        return Math.max(1.0e-6, Math.min(1.0e6, setting(SOLIDS_HOLDUP_MOL)));
    }

    /** Electrolyser cell current, A, clamped to 0..1e6 (default 1000). */
    public double electrolyzerCurrentA()
    {
        return Math.max(0.0, Math.min(1.0e6, setting(CURRENT_A)));
    }

    /** Electrolyser cell voltage, V, clamped to 0.1..100 (default 3.0). */
    public double electrolyzerVoltageV()
    {
        return Math.max(0.1, Math.min(100.0, setting(VOLTAGE_V)));
    }

    /** Electrolyser faradaic efficiency, clamped to 0.01..1 (default 1.0). */
    public double electrolyzerFaradaicEfficiency()
    {
        return Math.max(0.01, Math.min(1.0, setting(FARADAIC_EFFICIENCY)));
    }

    /** Membrane sodium-migration fraction, clamped to 0..1 (default 1.0). */
    public double electrolyzerMembraneNaFraction()
    {
        return Math.max(0.0, Math.min(1.0, setting(MEMBRANE_NA_FRACTION)));
    }

    // ------------------------------------------------ distillation column ----

    /** N, the number of equilibrium stages inside the column (1..200). */
    public int columnStageCount()
    {
        return (int) Math.max(1.0, Math.min(200.0, Math.round(setting(STAGE_COUNT))));
    }

    /** 1-based feed stage counted from the top; clamped to the current stage count. */
    public int columnFeedStage()
    {
        return (int) Math.max(1.0, Math.min(columnStageCount(), Math.round(setting(FEED_STAGE))));
    }

    /** Reflux ratio R = L_r / D (0..100). */
    public double refluxRatio()
    {
        return Math.max(0.0, Math.min(100.0, setting(REFLUX_RATIO)));
    }

    /** Distillate molar flow D in mol/s. Required by the core; never derived from a fixed split. */
    public double distillateFlowMolPerS()
    {
        return Math.max(0.0, setting(DISTILLATE_FLOW));
    }

    /** Total-condenser operating temperature in degrees C. */
    public double condenserTemperatureC()
    {
        return Math.max(-50.0, Math.min(300.0, setting(CONDENSER_C)));
    }

    /** Constant-molar-overflow mode: false is rejected by the core with DIST_UNSUPPORTED_MODE. */
    public boolean cmoEnabled()
    {
        return setting(CMO) >= 0.5;
    }

    /** Total condenser: false (a partial condenser) is rejected with DIST_UNSUPPORTED_MODE. */
    public boolean totalCondenser()
    {
        return setting(CONDENSER_TOTAL) >= 0.5;
    }

    /** Independent equilibrium reboiler: false is rejected with DIST_UNSUPPORTED_MODE. */
    public boolean equilibriumReboiler()
    {
        return setting(REBOILER_PARTIAL) >= 0.5;
    }

    /** Column liquid inventory fill in percent (the sight-glass level of the model). */
    public double liquidLevelPercent()
    {
        int capacity = container.getCapacity();
        if (capacity <= 0) return 0.0;
        return Math.max(0.0, Math.min(100.0, 100.0 * container.getTotalVolume() / capacity));
    }

    /** Discrete sight-glass level of the distillation model, 0 (empty) .. 3 (full). */
    public int distillationLevel()
    {
        double percent = liquidLevelPercent();
        if (percent < 2.0) return 0;
        if (percent < 34.0) return 1;
        if (percent < 67.0) return 2;
        return 3;
    }

    /**
     * True while the last published status is an active operation. The P3.5
     * blocks mirror this into the {@code active} blockstate (glow model,
     * particles); the other devices do not have that property.
     */
    public boolean isWorking()
    {
        return !status.isEmpty() && !"idle".equals(status) && !"error".equals(status);
    }

    /** Publishes the working flag into the P3.5 directional blockstate. */
    private void syncActiveState(Level level, BlockPos pos, BlockState state)
    {
        if (!kind.directional()) return;
        if (!(state.getBlock() instanceof com.chemical.block.P35ProcessBlock block)) return;
        boolean wanted = isWorking();
        if (state.getValue(com.chemical.block.P35ProcessBlock.ACTIVE) == wanted) return;
        level.setBlock(pos, state.setValue(com.chemical.block.P35ProcessBlock.ACTIVE, wanted), 3);
    }

    /**
     * Mirrors the column liquid inventory into the model's sight-glass level.
     * Only the distillation block carries the {@code level} property; the other
     * P3.5 blocks keep their two-state {@code active} model.
     */
    private void syncLevelState(Level level, BlockPos pos, BlockState state)
    {
        if (kind != Kind.DISTILLATION) return;
        // re-read: syncActiveState may have just written the active property
        BlockState current = level.getBlockState(pos);
        if (!(current.getBlock() instanceof com.chemical.block.DistillationColumnBlock block)) return;
        int wanted = distillationLevel();
        if (current.getValue(com.chemical.block.DistillationColumnBlock.LEVEL) == wanted) return;
        level.setBlock(pos, current.setValue(com.chemical.block.DistillationColumnBlock.LEVEL, wanted), 3);
    }

    public String status()
    {
        return status;
    }

    public Map<String, String> metrics()
    {
        return metrics;
    }

    public List<String> diagnostics()
    {
        if (loadDiagnostics.isEmpty()) return List.copyOf(diagnostics);
        List<String> merged = new ArrayList<>(loadDiagnostics.size() + diagnostics.size());
        merged.addAll(loadDiagnostics);
        merged.addAll(diagnostics);
        return List.copyOf(merged);
    }

    /** Diagnostics of the last NBT load (malformed or clamped parameter values). */
    public List<String> getLoadDiagnostics()
    {
        return loadDiagnosticsView;
    }

    /**
     * Reads a persisted parameter map with explicit validation: a non-finite
     * value is rejected and an out-of-range value is clamped, both recorded as a
     * diagnostic instead of being silently dropped.
     *
     * @return number of accepted settings
     */
    public static int readSettings(CompoundTag settingTag, Map<String, Double> target,
                                   List<String> diagnostics)
    {
        if (settingTag == null || target == null) return 0;
        int accepted = 0;
        for (String key : settingTag.getAllKeys())
        {
            double value = settingTag.getDouble(key);
            if (!Double.isFinite(value))
            {
                if (diagnostics != null) diagnostics.add("nbt_invalid:setting:" + key);
                continue;
            }
            if (Math.abs(value) > MAX_SETTING_ABSOLUTE)
            {
                value = Math.copySign(MAX_SETTING_ABSOLUTE, value);
                if (diagnostics != null) diagnostics.add("nbt_clamped:setting:" + key);
            }
            target.put(key, value);
            accepted++;
        }
        return accepted;
    }

    /** Called by the unit operation after a step (server side). */
    public void publish(String statusText, Map<String, String> values, List<String> diagnosticLines)
    {
        boolean changed = !statusText.equals(status);
        status = statusText == null ? "" : statusText;
        metrics.clear();
        if (values != null) metrics.putAll(values);
        diagnostics.clear();
        if (diagnosticLines != null) diagnostics.addAll(diagnosticLines);
        changed |= stateSignature() != lastSyncSignature;
        if (changed)
        {
            lastSyncSignature = stateSignature();
            setChanged();
            if (level != null && !level.isClientSide)
                level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    private int stateSignature()
    {
        int hash = status.hashCode();
        for (Map.Entry<String, String> entry : metrics.entrySet())
            hash = 31 * hash + entry.getKey().hashCode() + 17 * entry.getValue().hashCode();
        hash = 31 * hash + solute.hashCode();
        hash = 31 * hash + (int) Math.round(container.getTemperature() * 10.0);
        return hash;
    }

    /** Container/settings snapshot for the dropped item. */
    public CompoundTag saveProcessData()
    {
        CompoundTag tag = new CompoundTag();
        tag.putInt("kind", kind.ordinal());
        tag.put(TAG_CONTAINER, container.serializeNBT());
        CompoundTag settingTag = new CompoundTag();
        for (Map.Entry<String, Double> entry : settings.entrySet())
            settingTag.putDouble(entry.getKey(), entry.getValue());
        tag.put(TAG_SETTINGS, settingTag);
        tag.putString(TAG_SOLUTE, solute);
        return tag;
    }

    public void loadProcessData(CompoundTag tag)
    {
        if (tag == null) return;
        loadDiagnostics.clear();
        if (tag.contains(TAG_CONTAINER)) container.deserializeNBT(tag.getCompound(TAG_CONTAINER));
        if (tag.contains(TAG_SETTINGS))
            readSettings(tag.getCompound(TAG_SETTINGS), settings, loadDiagnostics);
        if (tag.contains("status")) status = tag.getString("status");
        solute = normalizeSolute(tag.getString(TAG_SOLUTE));
        readPanel(tag);
        logLoadDiagnostics();
        setChanged();
    }

    /** Logs malformed/clamped NBT values once per load (server log, not the GUI). */
    private void logLoadDiagnostics()
    {
        if (loadDiagnostics.isEmpty()) return;
        com.chemical.ChemicalMod.LOGGER.warn(
                "process device {} loaded with {} malformed/clamped NBT value(s): {}",
                worldPosition, loadDiagnostics.size(), loadDiagnostics);
    }

    public static void tick(Level level, BlockPos pos, BlockState state, ContinuousProcessBlockEntity be)
    {
        if (level.isClientSide) return;
        be.tickCounter++;
        // P3.5: mirror the working status into the blockstate so the glow model
        // and the client particles follow the real unit state
        be.syncActiveState(level, pos, state);
        be.syncLevelState(level, pos, state);
        if (be.tickCounter % 20 != 0) return;
        if (be.stateSignature() != be.lastSyncSignature)
        {
            be.lastSyncSignature = be.stateSignature();
            level.sendBlockUpdated(pos, state, state, 3);
        }
    }

    // ----------------------------------------------------------- network ----

    @Override
    public BlockPos getNodePos()
    {
        return worldPosition;
    }

    @Override
    public Level getNodeLevel()
    {
        return level;
    }

    @Override
    public String getNodeKind()
    {
        return NodeKind.VESSEL.label();
    }

    @Override
    public NodeKind kind()
    {
        // the legacy apparatus flow pass only knows vessel/pipe/pump/jacket; a
        // continuous device is a vessel-like storage node for it. The P3
        // flowsheet compiler discriminates by block entity type, not this label.
        return NodeKind.VESSEL;
    }

    @Override
    public List<NetworkPort> getPorts()
    {
        List<NetworkPort> ports = new ArrayList<>(6);
        if (level == null) return ports;
        for (Direction direction : Direction.values())
        {
            BlockState neighbour = level.getBlockState(worldPosition.relative(direction));
            boolean connects = com.chemical.apparatus.network.NetworkCompat.isTubeParticipant(neighbour);
            ports.add(NetworkPort.of(direction, PortType.TUBE, SealState.OPEN, connects));
        }
        return ports;
    }

    @Override
    public Map<String, String> getNodeState()
    {
        Map<String, String> state = new LinkedHashMap<>();
        state.put("kind", kind.label());
        state.put("status", status);
        state.put("contents", container.getContents().isEmpty() ? "empty" : container.getContents().toString());
        state.put("temperature_c", String.format(Locale.ROOT, "%.1f", container.getTemperature()));
        state.putAll(metrics);
        return state;
    }

    @Override
    public boolean isNetworkActive()
    {
        return !container.isEmpty() || !"idle".equals(status);
    }

    /**
     * The legacy apparatus equalisation pass does not own the continuous
     * devices: their mass transport is the flowsheet scheduler's job (and the
     * storage tank is just as much a flowsheet device as the CSTR). Keeping the
     * world holdup out of the legacy pass also prevents a pre-commit tick from
     * contaminating a process line with legacy pipe/pump transfer.
     */
    @Override
    public IChemicalContainer flowContainer()
    {
        return null;
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        if (level != null && !level.isClientSide)
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, worldPosition);
    }

    // ------------------------------------------------------------ persist ----

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        loadDiagnostics.clear();
        if ((level == null || !level.isClientSide) && !BlockEntitySave.isUpdateTag(tag))
            BlockEntitySave.migrate(saveCategory(), tag);
        if (tag.contains(TAG_CONTAINER)) container.deserializeNBT(tag.getCompound(TAG_CONTAINER));
        if (tag.contains(TAG_SETTINGS))
            readSettings(tag.getCompound(TAG_SETTINGS), settings, loadDiagnostics);
        if (tag.contains("status")) status = tag.getString("status");
        solute = normalizeSolute(tag.getString(TAG_SOLUTE));
        // the update tag (and only the update tag) carries the transient panel;
        // a save-game tag never does, so a client receives the live metrics and
        // diagnostics here while the disk format stays clean
        readPanel(tag);
        readLoadDiagnostics(tag);
        logLoadDiagnostics();
    }

    /** Restores the transient display panel (metrics/diagnostics) from a tag. */
    private void readPanel(CompoundTag tag)
    {
        metrics.clear();
        if (tag.contains("metrics"))
        {
            CompoundTag metricTag = tag.getCompound("metrics");
            int count = 0;
            for (String key : metricTag.getAllKeys())
            {
                if (count++ >= MAX_SYNCED_METRICS) break;
                metrics.put(key, metricTag.getString(key));
            }
        }
        diagnostics.clear();
        if (tag.contains("diagnostics"))
        {
            ListTag lines = tag.getList("diagnostics", CompoundTag.TAG_COMPOUND);
            for (int index = 0; index < lines.size() && index < MAX_LOAD_DIAGNOSTICS; index++)
            {
                CompoundTag entry = lines.getCompound(index);
                String line = entry.getString("line");
                if (line.length() > MAX_LOAD_DIAGNOSTIC_CHARS)
                    line = line.substring(0, MAX_LOAD_DIAGNOSTIC_CHARS);
                if (!line.isEmpty()) diagnostics.add(line);
            }
        }
    }

    /** Restores the load diagnostics a server synced with the update tag. */
    private void readLoadDiagnostics(CompoundTag tag)
    {
        if (!tag.contains("loadDiagnostics")) return;
        ListTag lines = tag.getList("loadDiagnostics", CompoundTag.TAG_STRING);
        for (int index = 0; index < lines.size() && index < MAX_LOAD_DIAGNOSTICS; index++)
        {
            String line = lines.getString(index);
            if (line.isEmpty()) continue;
            loadDiagnostics.add(line.length() > MAX_LOAD_DIAGNOSTIC_CHARS
                    ? line.substring(0, MAX_LOAD_DIAGNOSTIC_CHARS) : line);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.putInt("kind", kind.ordinal());
        tag.put(TAG_CONTAINER, container.serializeNBT());
        CompoundTag settingTag = new CompoundTag();
        for (Map.Entry<String, Double> entry : settings.entrySet())
            settingTag.putDouble(entry.getKey(), entry.getValue());
        tag.put(TAG_SETTINGS, settingTag);
        tag.putString("status", status);
        tag.putString(TAG_SOLUTE, solute);
        BlockEntitySave.stamp(saveCategory(), tag);
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        BlockEntitySave.markUpdateTag(tag);
        tag.putInt("kind", kind.ordinal());
        tag.putString("status", status);
        CompoundTag settingTag = new CompoundTag();
        for (Map.Entry<String, Double> entry : settings.entrySet())
            settingTag.putDouble(entry.getKey(), entry.getValue());
        tag.put(TAG_SETTINGS, settingTag);
        tag.putString(TAG_SOLUTE, solute);
        CompoundTag metricTag = new CompoundTag();
        for (Map.Entry<String, String> entry : metrics.entrySet())
            metricTag.putString(entry.getKey(), entry.getValue());
        tag.put("metrics", metricTag);
        ListTag lines = new ListTag();
        for (String line : diagnostics)
        {
            CompoundTag entry = new CompoundTag();
            entry.putString("line", line);
            lines.add(entry);
        }
        tag.put("diagnostics", lines);
        if (!loadDiagnostics.isEmpty())
        {
            ListTag loadLines = new ListTag();
            for (String line : loadDiagnostics) loadLines.add(net.minecraft.nbt.StringTag.valueOf(line));
            tag.put("loadDiagnostics", loadLines);
        }
        tag.putDouble("temperature_c", container.getTemperature());
        tag.put(TAG_CONTAINER, container.serializeNBT());
        return tag;
    }

    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    private void commit()
    {
        setChanged();
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }
}
