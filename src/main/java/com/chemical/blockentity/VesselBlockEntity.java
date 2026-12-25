package com.chemical.blockentity;

import com.chemical.block.VesselBlock;
import com.chemical.client.VesselRenderColors;
import com.chemical.container.IChemicalContainer;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.reaction.ReactionEngine;
import com.chemical.reaction.VesselReactionHost;
import com.chemical.apparatus.PortRegistry;
import com.chemical.apparatus.SealState;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.apparatus.network.NetworkPorts;
import com.chemical.apparatus.network.NodeKind;
import com.chemical.apparatus.network.NetworkAlarm;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.core.save.SaveCategory;
import com.chemical.chemistry.Titration;
import net.minecraft.core.Direction;
import java.util.LinkedHashMap;
import java.util.Map;
import com.chemical.ChemicalRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * A placed piece of apparatus: stores its {@link SimpleChemicalContainer},
 * mounted attachments, temperature and runs the {@link ReactionEngine}.
 *
 * <p>Temperature converges towards 250 C when a heat source is present
 * (heating mantle below, a lit alcohol lamp below, or the vessel itself
 * acting as a lit alcohol lamp) and cools back to 20 C otherwise. An
 * alcohol-lamp vessel burns ethanol as fuel while lit.</p>
 */
public class VesselBlockEntity extends BlockEntity implements NetworkNode,
        com.chemical.apparatus.IApparatusConfigurable
{
    public static final double ROOM_TEMPERATURE = 20.0;
    public static final double HEATING_TEMPERATURE = 250.0;
    /** P5.4: heat-loss multiplier when a polymer insulation block touches the vessel. */
    public static final double INSULATION_LOSS_FACTOR = 0.5;
    /**
     * V2.2: clamp of the combined environmental heat-loss multiplier
     * (P5.4 insulation block x shell material factor). The lower bound keeps
     * teflon plus insulation from making a vessel adiabatic; the upper bound
     * keeps steel from draining more than twice the glass reference.
     */
    public static final double MIN_ENVIRONMENT_HEAT_LOSS_FACTOR = 0.25;
    public static final double MAX_ENVIRONMENT_HEAT_LOSS_FACTOR = 2.0;
    /** V6: an exposed vessel standing in rain loses heat 25% faster. */
    public static final double RAIN_HEAT_LOSS_FACTOR = 1.25;
    /** V6: a thunderstorm multiplies the loss by 1.5 (thunder implies rain). */
    public static final double THUNDER_HEAT_LOSS_FACTOR = 1.5;

    /**
     * P5.4: multiplier applied to the vessel's environmental heat loss. A
     * touching polymer insulation block halves the loss; the function is pure
     * so the insulation contract is testable without a level.
     */
    public static double insulationFactor(boolean adjacent)
    {
        return adjacent ? INSULATION_LOSS_FACTOR : 1.0;
    }

    /**
     * V6: weather multiplier of the environmental heat loss. Pure so the four
     * rain/thunder states are testable without a level: dry 1.0, rain 1.25,
     * thunder 1.5. A thunderstorm wins over plain rain (vanilla also reports
     * raining during a storm, so checking thunder first is required).
     */
    public static double weatherFactor(boolean raining, boolean thundering)
    {
        if (thundering) return THUNDER_HEAT_LOSS_FACTOR;
        return raining ? RAIN_HEAT_LOSS_FACTOR : 1.0;
    }

    /**
     * V2.2/V6: combined environmental heat-loss multiplier of a vessel:
     * {@link #insulationFactor(boolean)} (P5.4 polymer-insulation block, 0.5)
     * times {@link com.chemical.chemistry.MaterialRegistry#heatLossFactor(String)}
     * (glass 1.0 reference, teflon 0.9, ceramic 1.1, steel 1.8) times the
     * {@linkplain #weatherFactor(boolean, boolean) weather multiplier}, then
     * clamped to [{@value #MIN_ENVIRONMENT_HEAT_LOSS_FACTOR},
     * {@value #MAX_ENVIRONMENT_HEAT_LOSS_FACTOR}]. Both paths of
     * {@link #updateTemperature()} use this one value, so the insulation block,
     * the shell material and the weather are deliberately unified in one
     * contract. Pure so the combined contract is testable without a level.
     */
    public static double environmentHeatLossFactor(boolean adjacentInsulation, String apparatusId)
    {
        return environmentHeatLossFactor(adjacentInsulation, apparatusId, 1.0);
    }

    /**
     * V6: same combined multiplier with an explicit weather factor (the
     * instance path resolves it from the level/sky; tests pass it directly).
     * NaN falls back through {@link #clampEnvironmentHeatLossFactor(double)}.
     */
    public static double environmentHeatLossFactor(boolean adjacentInsulation, String apparatusId,
                                                   double weatherFactor)
    {
        return clampEnvironmentHeatLossFactor(insulationFactor(adjacentInsulation)
                * com.chemical.chemistry.MaterialRegistry.heatLossFactor(apparatusId)
                * weatherFactor);
    }

    /**
     * V2.2: clamps one combined heat-loss multiplier to
     * [{@value #MIN_ENVIRONMENT_HEAT_LOSS_FACTOR},
     * {@value #MAX_ENVIRONMENT_HEAT_LOSS_FACTOR}]; NaN falls back to the glass
     * reference so a corrupt factor can never poison the temperature update.
     */
    public static double clampEnvironmentHeatLossFactor(double factor)
    {
        if (!Double.isFinite(factor)) return 1.0;
        return Math.max(MIN_ENVIRONMENT_HEAT_LOSS_FACTOR,
                Math.min(MAX_ENVIRONMENT_HEAT_LOSS_FACTOR, factor));
    }

    /**
     * V2.2: extra temperature delta (C) the continuous thermal path applies on
     * top of {@link com.chemical.chemistry.ThermalModel#step}: the model
     * already removed the full ambient loss, so scaling it by {@code lossFactor}
     * re-applies exactly the material/insulation share while leaving the heater
     * and coolant terms untouched. Zero at the glass reference. Pure so both
     * thermal paths can be asserted in a plain JUnit JVM.
     */
    public static double thermalAmbientLossCorrectionC(double temperatureC, double lossFactor,
                                                       double heatCapacityJPerK)
    {
        if (!Double.isFinite(temperatureC) || !Double.isFinite(lossFactor)
                || !(heatCapacityJPerK > 1e-9))
            return 0.0;
        return (1.0 - lossFactor)
                * com.chemical.chemistry.ThermalModel.AMBIENT_LOSS_W_PER_K
                * (temperatureC - com.chemical.chemistry.ThermalModel.AMBIENT_C)
                * com.chemical.ChemConstants.TICK_SECONDS / heatCapacityJPerK;
    }

    /**
     * V2.2: one step of the legacy exponential temperature path, kept pure so
     * the glass-vs-steel cooling difference is testable without a server tick.
     * The loss factor scales the whole convergence rate, exactly like the P5.4
     * insulation factor did before the shell material joined the same product.
     */
    public static double simpleCoolingStep(double temperatureC, double targetC, double rate,
                                           double lossFactor)
    {
        double next = temperatureC + (targetC - temperatureC) * rate * lossFactor;
        return Math.abs(next - targetC) < 0.5 ? targetC : next;
    }

    /** How the dropping funnel dose is controlled (P2-E). */
    public enum DoseControlMode
    {
        /** Use the configured manual rate. */
        MANUAL,
        /** Use signal / 15 of the configured maximum rate. */
        REDSTONE;

        public static DoseControlMode byId(int id)
        {
            return id > 0 ? REDSTONE : MANUAL;
        }

        public byte id()
        {
            return (byte) ordinal();
        }
    }

    /** Thermometer output mode (P2-E). */
    public enum ThermoMode
    {
        /** 20..400 C maps linearly to 0..15. */
        LINEAR,
        /** Threshold switch with hysteresis and latch, full 0/15 output. */
        SWITCH;

        public static ThermoMode byId(int id)
        {
            return id > 0 ? SWITCH : LINEAR;
        }

        public byte id()
        {
            return (byte) ordinal();
        }
    }

    /** Default SWITCH setpoint / hysteresis of the thermometer. */
    public static final double DEFAULT_THERMO_SETPOINT_C = 65.0;
    public static final double DEFAULT_THERMO_HYSTERESIS_C = 0.5;
    /** Upper bound of the thermometer configuration (the LINEAR range end). */
    public static final double MAX_THERMO_SETPOINT_C = 400.0;
    public static final double MAX_THERMO_HYSTERESIS_C = 50.0;
    /** Absolute bound of a persisted dT/dt snapshot (K per tick); larger tags are rejected. */
    public static final double MAX_SIM_DTDT_K_PER_TICK = 1.0e6;
    /** Absolute bound of a persisted titration volume (mL); larger tags are rejected. */
    public static final double MAX_TITRATION_ML = 1.0e5;

    private final SimpleChemicalContainer container = new SimpleChemicalContainer(500);
    private final SimpleChemicalContainer dosingBuffer = new SimpleChemicalContainer(500);
    /** Manual dose when the funnel is not redstone controlled (mL per tick). */
    private double manualDoseMlPerTick = 5.0;
    /** Dose at signal 15 in {@link DoseControlMode#REDSTONE} (mL per tick). */
    private double maxDoseMlPerTick = 10.0;
    /** How the funnel dose is controlled (persisted). */
    private DoseControlMode doseControlMode = DoseControlMode.MANUAL;
    /** Transient strongest neighbour signal of the vessel (update-tag only). */
    private int funnelSignal;
    /** Thermometer configuration (persisted). */
    private ThermoMode thermoMode = ThermoMode.LINEAR;
    private double thermoSetpointC = DEFAULT_THERMO_SETPOINT_C;
    private double thermoHysteresisC = DEFAULT_THERMO_HYSTERESIS_C;
    /** Latched SWITCH output; survives ticks inside the hysteresis band. */
    private boolean thermoLatched;
    /**
     * P4.3b: burette titration carried by this vessel. The session accumulates
     * the delivered volume and remembers the first drop that crossed the
     * endpoint; {@code titrationEndpointMl}/{@code titrationEndpointPh} stay
     * NaN until then (NaN is also the "not reached" form written to NBT).
     */
    private Titration.Session titration = new Titration.Session();
    private double titrationMl;
    private double titrationEndpointMl = Double.NaN;
    private double titrationEndpointPh = Double.NaN;
    private final ReactionEngine engine = new ReactionEngine(new VesselReactionHost(this));
    /** V10-04: finished batches, persisted in NBT and synced to clients. */
    private final com.chemical.chemistry.BatchLedger batchLedger =
            new com.chemical.chemistry.BatchLedger();
    private String batchReaction = "";
    private long batchStartTick;
    private double batchInputMass;
    /** Snapshot fields for the reactor panel (synced from the server). */
    private double simDTdt;
    private String simMain = "";
    private String simPhase = "";
    private final java.util.List<String> simEntryIds = new java.util.ArrayList<>();
    private final java.util.List<Double> simEntryMoles = new java.util.ArrayList<>();
    private final java.util.List<String> simRateIds = new java.util.ArrayList<>();
    private final java.util.List<Double> simRates = new java.util.ArrayList<>();
    /**
     * P3.6-5 channel metric snapshot (server -> client update tag). One entry per
     * channel that was compiled into the last ODE network; empty for a legacy
     * single-channel reaction, which keeps the old reactor interface.
     */
    private static final int SNAPSHOT_CHANNELS = 8;
    /** Upper bound of one id/name text field in the synced snapshot. */
    public static final int MAX_SNAPSHOT_TEXT_CHARS = 128;
    /** Upper bound of one synced condition window (the compact text is far shorter). */
    public static final int MAX_SNAPSHOT_CONDITION_CHARS = 192;
    private final java.util.List<String> simChannelReactionIds = new java.util.ArrayList<>();
    private final java.util.List<String> simChannelIds = new java.util.ArrayList<>();
    private final java.util.List<String> simChannelNamesEn = new java.util.ArrayList<>();
    private final java.util.List<String> simChannelNamesZh = new java.util.ArrayList<>();
    private final java.util.List<String> simChannelConditions = new java.util.ArrayList<>();
    private final java.util.List<Double> simChannelRates = new java.util.ArrayList<>();
    private final java.util.List<Double> simChannelCumulativeMol = new java.util.ArrayList<>();
    private final java.util.List<Double> simChannelProductGrams = new java.util.ArrayList<>();
    private final java.util.List<Double> simChannelCatalystActivity = new java.util.ArrayList<>();
    /** Read-only views so the screen can never corrupt the panel state. */
    private final java.util.List<String> simEntryIdsView =
            java.util.Collections.unmodifiableList(simEntryIds);
    private final java.util.List<Double> simEntryMolesView =
            java.util.Collections.unmodifiableList(simEntryMoles);
    private final java.util.List<String> simRateIdsView =
            java.util.Collections.unmodifiableList(simRateIds);
    private final java.util.List<Double> simRatesView =
            java.util.Collections.unmodifiableList(simRates);
    private final java.util.List<String> simChannelReactionIdsView =
            java.util.Collections.unmodifiableList(simChannelReactionIds);
    private final java.util.List<String> simChannelIdsView =
            java.util.Collections.unmodifiableList(simChannelIds);
    private final java.util.List<String> simChannelNamesEnView =
            java.util.Collections.unmodifiableList(simChannelNamesEn);
    private final java.util.List<String> simChannelNamesZhView =
            java.util.Collections.unmodifiableList(simChannelNamesZh);
    private final java.util.List<String> simChannelConditionsView =
            java.util.Collections.unmodifiableList(simChannelConditions);
    private final java.util.List<Double> simChannelRatesView =
            java.util.Collections.unmodifiableList(simChannelRates);
    private final java.util.List<Double> simChannelCumulativeMolView =
            java.util.Collections.unmodifiableList(simChannelCumulativeMol);
    private final java.util.List<Double> simChannelProductGramsView =
            java.util.Collections.unmodifiableList(simChannelProductGrams);
    private final java.util.List<Double> simChannelCatalystActivityView =
            java.util.Collections.unmodifiableList(simChannelCatalystActivity);
    /**
     * P3.9: diagnostics of the last {@link #load(CompoundTag)} - a malformed or
     * out-of-range NBT value is reported instead of being silently clamped. The
     * list is cleared by every load and never persisted.
     */
    private final java.util.List<String> loadDiagnostics = new java.util.ArrayList<>();
    private final java.util.List<String> loadDiagnosticsView =
            java.util.Collections.unmodifiableList(loadDiagnostics);
    /** Cached port seal (the GUI reads it every frame). */
    private SealState cachedPortSeal = SealState.OPEN;
    /** Cached "content was deleted" flag, keyed by the container revision. */
    private int missingCheckVersion = -1;
    private boolean missingContent;
    /** Client render cache: dominant colour / fill / state per container revision. */
    private int renderCacheVersion = -1;
    private double renderFill;
    private int renderColor = 0xFFFFFF;
    private int renderState;
    /** Stirring speed synced to the client for the rendering of the rod. */
    private int stirRpmSnapshot;
    private double simFunnelMl;
    private double simFunnelDose;
    private double simCoolantTempC;
    private double simCoolantFlow;
    /** Client-side snapshot of the running reaction (the client never ticks the engine). */
    private float snapshotProgress;
    private String snapshotReaction = "";
    private String snapshotPhase = "";
    /** Set once if the engine throws, so the log is not spammed every tick. */
    private boolean engineFaultLogged;
    /** Resolved behaviors of this node (invalidated when attachments change). */
    private java.util.List<com.chemical.apparatus.network.behavior.NetworkNodeBehavior> cachedBehaviors;
    /** Per-tick neighbour cache (machine below, compressor, jacket). */
    private boolean neighbourCacheValid;
    private MachineSettingsBlockEntity cachedMachine;
    private CoolingJacketBlockEntity cachedJacket;
    private CompressorBlockEntity cachedCompressor;
    /** P5.4: one of the six faces touches a polymer insulation block. */
    private boolean cachedInsulation;
    /** Last redstone level pushed to comparators (thermometer attachment). */
    private int lastAnalogOutput;
    /** P2.6: the containing network reported a failure status (server side). */
    private boolean alarmActive;
    /** Signature of the last snapshot sent to clients (incremental sync, stage 6). */
    private int lastSyncSignature;
    /** Number of snapshots sent (self-test/diagnostics). */
    private int syncCount;
    private final List<String> attachments = new ArrayList<>();
    private String apparatusId = "";
    /** P1.4 legacy variant id: shape / flags source, while the id above is identity. */
    private String variant = "";
    private int tickCounter;
    private boolean lampLit;
    /** Valve state: false closes the pipe ports until the vessel is isolated. */
    private boolean valveOpen = true;
    /** Opt-in for the automatic generic sandbox fallback (default off). */
    private boolean sandboxEnabled;
    /** Deferred chunk-sync flag: sync at most every 20 ticks. */
    private boolean needsSync;

    /** Requests a chunk save/packet, throttled by the ticker. */
    /** Marks the vessel for the next incremental snapshot (commands/self-tests). */
    public void requestSync()
    {
        markForSync();
    }

    private void markForSync()
    {
        needsSync = true;
    }

    public VesselBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.VESSEL_BLOCK_ENTITY.get(), pos, state);
        container.setSealed(false);
    }

    // ------------------------------------------------------------- access ----

    public IChemicalContainer getDosingBuffer()
    {
        return dosingBuffer;
    }

    /** True when a dropping / pressure-equalising funnel is mounted. */
    public boolean hasDosingFunnel()
    {
        for (String attachment : attachments)
            if (com.chemical.apparatus.ApparatusInteractionRules.isDosingFunnel(attachment))
                return true;
        return false;
    }

    /** True when a valve is mounted on this vessel. */
    public boolean hasValve()
    {
        return attachments.contains("valve")
                && com.chemical.apparatus.ApparatusRegistry.get("valve").isPresent();
    }

    /** Open valve: false isolates the vessel from the pipe network. */
    public boolean isValveOpen()
    {
        return valveOpen;
    }

    public void setValveOpen(boolean open)
    {
        if (valveOpen == open) return;
        valveOpen = open;
        markForSync();
        if (level != null && !level.isClientSide)
            NetworkScheduler.invalidate(level, worldPosition);
    }

    /** True when the generic sandbox fallback may run automatically in this vessel. */
    public boolean isSandboxEnabled()
    {
        return sandboxEnabled;
    }

    /** Per-vessel opt-in for the automatic sandbox fallback; default off. */
    public void setSandboxEnabled(boolean enabled)
    {
        if (sandboxEnabled == enabled) return;
        sandboxEnabled = enabled;
        setChanged();
        markForSync();
    }

    /**
     * Effective dose in mL per tick: the manual rate, or signal / 15 of the
     * configured maximum in redstone mode. The reaction host and the dosing
     * tick both consume this value, so redstone dosing also reaches the ODE
     * kernel's injection term.
     */
    public double getDoseMlPerTick()
    {
        return doseControlMode == DoseControlMode.REDSTONE
                ? funnelSignal / 15.0 * maxDoseMlPerTick
                : manualDoseMlPerTick;
    }

    /** Sets the manual dose rate (mL per tick). */
    public void setDoseMlPerTick(double value)
    {
        setManualDoseMlPerTick(value);
    }

    public double getManualDoseMlPerTick()
    {
        return manualDoseMlPerTick;
    }

    public void setManualDoseMlPerTick(double value)
    {
        if (!Double.isFinite(value)) return;
        double clamped = Math.max(0.0, Math.min(50.0, value));
        if (Math.abs(clamped - manualDoseMlPerTick) < 1e-9) return;
        manualDoseMlPerTick = clamped;
        setChanged();
        markForSync();
    }

    public double getMaxDoseMlPerTick()
    {
        return maxDoseMlPerTick;
    }

    public void setMaxDoseMlPerTick(double value)
    {
        if (!Double.isFinite(value)) return;
        double clamped = Math.max(0.0, Math.min(50.0, value));
        if (Math.abs(clamped - maxDoseMlPerTick) < 1e-9) return;
        maxDoseMlPerTick = clamped;
        setChanged();
        markForSync();
    }

    public DoseControlMode getDoseControlMode()
    {
        return doseControlMode;
    }

    public void setDoseControlMode(DoseControlMode mode)
    {
        DoseControlMode next = mode == null ? DoseControlMode.MANUAL : mode;
        if (next == doseControlMode) return;
        doseControlMode = next;
        setChanged();
        markForSync();
    }

    /** Last sampled neighbour signal 0..15 (transient; used by redstone dosing). */
    public int getFunnelSignal()
    {
        return funnelSignal;
    }

    private void setFunnelSignal(int signal)
    {
        int clamped = Math.max(0, Math.min(15, signal));
        if (clamped == funnelSignal) return;
        funnelSignal = clamped;
        markForSync();
    }

    // --------------------------------------------------- thermometer config ----

    public ThermoMode getThermoMode()
    {
        return thermoMode;
    }

    public void setThermoMode(ThermoMode mode)
    {
        ThermoMode next = mode == null ? ThermoMode.LINEAR : mode;
        if (next == thermoMode) return;
        thermoMode = next;
        setChanged();
        markForSync();
    }

    public double getThermoSetpointC()
    {
        return thermoSetpointC;
    }

    public void setThermoSetpointC(double celsius)
    {
        if (!Double.isFinite(celsius)) return;
        double clamped = Math.max(0.0, Math.min(MAX_THERMO_SETPOINT_C, celsius));
        if (Math.abs(clamped - thermoSetpointC) < 1e-9) return;
        thermoSetpointC = clamped;
        setChanged();
        markForSync();
    }

    public double getThermoHysteresisC()
    {
        return thermoHysteresisC;
    }

    public void setThermoHysteresisC(double celsius)
    {
        if (!Double.isFinite(celsius)) return;
        double clamped = Math.max(0.0, Math.min(MAX_THERMO_HYSTERESIS_C, celsius));
        if (Math.abs(clamped - thermoHysteresisC) < 1e-9) return;
        thermoHysteresisC = clamped;
        setChanged();
        markForSync();
    }

    public boolean isThermoLatched()
    {
        return thermoLatched;
    }

    /**
     * Current thermometer output 0..15. LINEAR keeps the 20..400 C mapping;
     * SWITCH is the latched threshold detector used by the redstone loop.
     * P2.6: a network alarm always drives the output to 15, before (and
     * regardless of) the temperature signal.
     */
    public int thermometerOutput()
    {
        if (alarmActive) return 15;
        if (!hasAttachment("thermometer")) return 0;
        if (thermoMode == ThermoMode.SWITCH)
            return thermoLatched ? 15 : 0;
        return linearThermometerOutput(container.getTemperature());
    }

    /** True while the containing network reports a failure status (P2.6). */
    public boolean isAlarmActive()
    {
        return alarmActive;
    }

    /** Updates the SWITCH latch once per tick (server side). */
    private void updateThermometer()
    {
        if (thermoMode != ThermoMode.SWITCH || !hasAttachment("thermometer")) return;
        double temperature = container.getTemperature();
        double high = thermoSetpointC + thermoHysteresisC * 0.5;
        double low = thermoSetpointC - thermoHysteresisC * 0.5;
        if (temperature >= high) thermoLatched = true;
        else if (temperature <= low) thermoLatched = false;
    }

    private static int linearThermometerOutput(double temperatureC)
    {
        double fraction = Math.max(0.0, Math.min(1.0, (temperatureC - 20.0) / 380.0));
        return (int) Math.round(fraction * 15.0);
    }

    /** Moves up to the configured rate from the funnel reservoir into the vessel. */
    private void doseTick()
    {
        if (engine.isOdeActive()) return; // the ODE adapter injects the funnel as a source term
        double dose = getDoseMlPerTick();
        if (dose <= 0 || dosingBuffer.isEmpty() || !hasDosingFunnel()) return;
        // the rate is millilitres per tick, the containers store grams
        double budgetMl = dose;
        boolean moved = false;
        for (String id : new ArrayList<>(dosingBuffer.getContents().keySet()))
        {
            if (budgetMl <= 1e-9) break;
            double perGram = com.chemical.chemistry.SubstanceManager.getOrFallback(id).volumeOf(1.0);
            if (perGram <= 1e-12) continue;
            double grams = Math.min(budgetMl / perGram, dosingBuffer.getMass(id));
            if (grams <= 1e-9) continue;
            // the reservoir may hold an impure reagent: carry its assay over
            double sourcePurity = dosingBuffer.getPurity(id);
            double existing = container.getMass(id);
            double existingPurity = existing > 0 ? container.getPurity(id) : sourcePurity;
            double got = com.chemical.chemistry.FluidTransport.move(dosingBuffer, container, id, grams);
            if (got > 1e-9)
            {
                if (sourcePurity < 1.0 - 1e-9)
                {
                    double total = existing + got;
                    if (total > 1e-12)
                        container.setPurity(id,
                                (existingPurity * existing + sourcePurity * got) / total);
                }
                budgetMl -= got * perGram;
                moved = true;
            }
        }
        if (moved) markForSync();
    }

    public IChemicalContainer getContainer()
    {
        return container;
    }

    public ReactionEngine getEngine()
    {
        return engine;
    }

    // ---------------------------------------------------------- titration ----

    /**
     * P4.3b: records one burette addition. The cumulative volume and the first
     * endpoint crossing are kept by a {@link Titration.Session} (target pH 7.0
     * for the strong acid / strong base case), so a drop after the endpoint
     * still accumulates volume but never reports a second endpoint.
     *
     * @return the after-drop pH when this addition crossed the endpoint, empty
     *         otherwise (including for a drop after the endpoint)
     */
    public OptionalDouble recordTitration(double addedMl, OptionalDouble before, OptionalDouble after)
    {
        OptionalDouble hit = titration.deliver(addedMl, before, after);
        titrationMl = titration.deliveredMl();
        if (titration.reached())
        {
            titrationEndpointMl = titration.endpointMl().orElse(Double.NaN);
            titrationEndpointPh = titration.endpointPh().orElse(Double.NaN);
        }
        setChanged();
        return hit;
    }

    /** Delivered titration volume so far, millilitres. */
    public double getTitrationMl()
    {
        return titrationMl;
    }

    /** Cumulative volume at the first endpoint crossing, or NaN before it. */
    public double getTitrationEndpointMl()
    {
        return titrationEndpointMl;
    }

    /** pH at the first endpoint crossing, or NaN before it. */
    public double getTitrationEndpointPh()
    {
        return titrationEndpointPh;
    }

    /** True once a drop crossed the endpoint (the NaN sentinel was replaced). */
    public boolean hasTitrationEndpoint()
    {
        return Double.isFinite(titrationEndpointMl) && Double.isFinite(titrationEndpointPh);
    }

    /** True when there is an unfinished or finished titration to reset. */
    public boolean hasTitrationState()
    {
        return titrationMl > 0 || hasTitrationEndpoint();
    }

    /**
     * P4.3b: clears the burette session. Called when the vessel is emptied (a
     * fresh filling starts a new titration, not the continuation of the old
     * one) and before loading persisted state.
     */
    public void resetTitration()
    {
        titration = new Titration.Session();
        titrationMl = 0;
        titrationEndpointMl = Double.NaN;
        titrationEndpointPh = Double.NaN;
        setChanged();
    }

    /** Restores the transient session from the persisted / synced fields. */
    private void rebuildTitrationSession()
    {
        titration = new Titration.Session();
        if (!(titrationMl > 0))
        {
            titrationMl = 0;
            titrationEndpointMl = Double.NaN;
            titrationEndpointPh = Double.NaN;
            return;
        }
        double delivered = titrationMl;
        if (hasTitrationEndpoint())
        {
            // replay the crossing with a synthetic before-pH on the other side
            // of the target, then the volume delivered after the endpoint
            double target = Titration.STRONG_ACID_BASE_TARGET;
            double before = titrationEndpointPh >= target ? target - 0.5 : target + 0.5;
            titration.deliver(Math.min(delivered, titrationEndpointMl),
                    OptionalDouble.of(before), OptionalDouble.of(titrationEndpointPh));
            double rest = delivered - titration.endpointMl().orElse(0);
            if (rest > 0) titration.deliver(rest, OptionalDouble.empty(), OptionalDouble.empty());
        }
        else
        {
            titration.deliver(delivered, OptionalDouble.empty(), OptionalDouble.empty());
        }
        titrationMl = titration.deliveredMl();
        titrationEndpointMl = titration.endpointMl().orElse(Double.NaN);
        titrationEndpointPh = titration.endpointPh().orElse(Double.NaN);
    }

    /** P4.3b: writes the titration state; NaN endpoints mean "not reached yet". */
    public static void saveTitration(CompoundTag tag, double ml,
                                     double endpointMl, double endpointPh)
    {
        net.minecraft.nbt.CompoundTag titrationTag = new net.minecraft.nbt.CompoundTag();
        titrationTag.putDouble("ml", Double.isFinite(ml) && ml > 0 ? ml : 0.0);
        if (Double.isFinite(endpointMl) && Double.isFinite(endpointPh) && endpointMl > 0)
        {
            titrationTag.putDouble("endpoint_ml", endpointMl);
            titrationTag.putDouble("endpoint_ph", endpointPh);
        }
        tag.put("titration", titrationTag);
    }

    /**
     * P4.3b: reads {@link #saveTitration} state.
     *
     * @return {@code {delivered mL, endpoint mL or NaN, endpoint pH or NaN}}
     */
    public static double[] readTitration(CompoundTag tag, java.util.List<String> diagnostics)
    {
        double ml = 0;
        double endpointMl = Double.NaN;
        double endpointPh = Double.NaN;
        if (tag.contains("titration"))
        {
            net.minecraft.nbt.CompoundTag titrationTag = tag.getCompound("titration");
            ml = finiteClamped(titrationTag.getDouble("ml"), 0, MAX_TITRATION_ML, 0,
                    "titration.ml", diagnostics);
            if (titrationTag.contains("endpoint_ml") && titrationTag.contains("endpoint_ph"))
            {
                double volume = finiteClamped(titrationTag.getDouble("endpoint_ml"), 0,
                        MAX_TITRATION_ML, 0, "titration.endpoint_ml", diagnostics);
                double pH = finiteClamped(titrationTag.getDouble("endpoint_ph"), 0, 14, 0,
                        "titration.endpoint_ph", diagnostics);
                if (volume > 0)
                {
                    endpointMl = volume;
                    endpointPh = pH;
                }
            }
        }
        return new double[]{ml, endpointMl, endpointPh};
    }

    /**
     * Resolves the apparatus id once. A valid id from item placement or NBT
     * always wins; a per-id vessel block (chemical:beaker,
     * chemical:alcohol_lamp, ...) derives it from its registered block path
     * when the id is empty, so a command-placed vessel behaves like an
     * item-placed one. The generic runtime apparatus block can never derive
     * its id from the block and keeps the NBT value (possibly empty).
     */
    private String resolveApparatusId()
    {
        if (!apparatusId.isEmpty()) return apparatusId;
        BlockState state = getBlockState();
        if (state == null) return apparatusId;
        if (state.getBlock() instanceof com.chemical.block.GenericApparatusBlock) return apparatusId;
        net.minecraft.resources.ResourceLocation key =
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (key != null) apparatusId = key.getPath();
        return apparatusId;
    }

    public com.chemical.apparatus.ApparatusType getVesselType()
    {
        String id = behaviorId();
        if (id.isEmpty()) return null;
        return com.chemical.apparatus.ApparatusRegistry.get(id).orElse(null);
    }

    public String getApparatusId()
    {
        return resolveApparatusId();
    }

    /** Legacy variant id placed with this vessel, or "" for a plain legacy vessel. */
    public String getVariant()
    {
        return variant;
    }

    /**
     * Id that owns the behaviour (shape / flags / ports): the exact legacy
     * variant when the vessel carries one, else the family / legacy id. The
     * identity of the vessel stays {@link #resolveApparatusId()} - the family is
     * identity only (P1.4).
     */
    private String behaviorId()
    {
        String id = resolveApparatusId();
        if (variant.isEmpty()) return id;
        var exact = com.chemical.apparatus.ApparatusRegistry.get(variant);
        return exact.isPresent() ? exact.get().id() : id;
    }

    /** Substance ids currently held that no longer exist in the registry. */
    public List<String> missingContentIds()
    {
        List<String> missing = new ArrayList<>();
        for (String id : container.getContents().keySet())
            if (com.chemical.chemistry.SubstanceManager.get(id).isEmpty()) missing.add(id);
        return missing;
    }

    public boolean hasMissingContent()
    {
        if (missingCheckVersion != container.version())
        {
            missingCheckVersion = container.version();
            missingContent = !missingContentIds().isEmpty();
        }
        return missingContent;
    }

    /** Removes substances whose definition was deleted; returns how many ids were cleared. */
    public int clearMissingContent()
    {
        List<String> missing = missingContentIds();
        for (String id : missing)
            container.extract(id, container.getMass(id));
        if (!missing.isEmpty())
        {
            setChanged();
            markForSync();
        }
        return missing.size();
    }

    public double getSimDTdt()
    {
        return simDTdt;
    }

    public String getSimMain()
    {
        return simMain;
    }

    public String getSimPhase()
    {
        return simPhase;
    }

    public java.util.List<String> getSimEntryIds()
    {
        return simEntryIdsView;
    }

    public java.util.List<Double> getSimEntryMoles()
    {
        return simEntryMolesView;
    }

    public java.util.List<String> getSimRateIds()
    {
        return simRateIdsView;
    }

    public java.util.List<Double> getSimRates()
    {
        return simRatesView;
    }

    /** True when the last ODE tick compiled reaction channels (P3.6-2). */
    public boolean hasSimChannelMetrics()
    {
        return !simChannelIds.isEmpty();
    }

    public java.util.List<String> getSimChannelReactionIds()
    {
        return simChannelReactionIdsView;
    }

    public java.util.List<String> getSimChannelIds()
    {
        return simChannelIdsView;
    }

    public java.util.List<String> getSimChannelNamesEn()
    {
        return simChannelNamesEnView;
    }

    public java.util.List<String> getSimChannelNamesZh()
    {
        return simChannelNamesZhView;
    }

    /** Declared condition window of each channel, e.g. {@code T15-95C · cat>=25%} (P3.9 compact form). */
    public java.util.List<String> getSimChannelConditions()
    {
        return simChannelConditionsView;
    }

    /** Net extent rate of each channel, mol per engine tick. */
    public java.util.List<Double> getSimChannelRates()
    {
        return simChannelRatesView;
    }

    /** Cumulative net extent of each channel since the engine loaded, mol. */
    public java.util.List<Double> getSimChannelCumulativeMol()
    {
        return simChannelCumulativeMolView;
    }

    /** Cumulative product mass of each channel, grams. */
    public java.util.List<Double> getSimChannelProductGrams()
    {
        return simChannelProductGramsView;
    }

    /** Remaining fraction of each channel's declared catalyst charge (1 = fresh/none). */
    public java.util.List<Double> getSimChannelCatalystActivity()
    {
        return simChannelCatalystActivityView;
    }

    public double getSimFunnelMl()
    {
        return simFunnelMl;
    }

    public double getSimFunnelDose()
    {
        return simFunnelDose;
    }

    public double getSimCoolantTempC()
    {
        return simCoolantTempC;
    }

    public double getSimCoolantFlow()
    {
        return simCoolantFlow;
    }

    /** True when the apparatus definition still exists (content pack may delete it). */
    public boolean isTypeKnown()
    {
        String id = resolveApparatusId();
        return !id.isEmpty() && com.chemical.apparatus.ApparatusRegistry.get(id).isPresent();
    }

    /** Never-null type for UI/rendering (placeholder for deleted apparatus). */
    public com.chemical.apparatus.ApparatusType getTypeOrPlaceholder()
    {
        return com.chemical.apparatus.ApparatusRegistry.getOrFallback(behaviorId());
    }

    public boolean isAlcoholLamp()
    {
        return com.chemical.apparatus.ApparatusInteractionRules.isAlcoholLamp(resolveApparatusId());
    }

    public boolean isLampHeated()
    {
        return lampLit;
    }

    public void setLampHeated(boolean lampLit)
    {
        this.lampLit = lampLit;
        setChanged();
    }

    /** The alcohol lamp burns ethanol as fuel. */
    public boolean hasFuel()
    {
        return container.getMass("ethanol") > 0;
    }

    // --------------------------------------------------------- attachments ----

    /** Number of necks this vessel can fit with attachments (multi-neck flask = 3). */
    public int ports()
    {
        var type = getVesselType();
        if (type == null) return 1;
        return "multi_flask".equals(type.shape()) ? 3 : 1;
    }

    public List<String> getAttachments()
    {
        return attachments;
    }

    /**
     * Variant-aware attachment test: a saved exact legacy id
     * ({@code thermometer}) and a family id ({@code gauge}, written when a
     * family stack has no explicit variant) must both satisfy the check, while
     * another variant of the family ({@code hydrometer}) must not.
     */
    public boolean hasAttachment(String apparatusId)
    {
        // P3b-2: a mounted id whose active definition is gone (pack deletion or
        // the internal official active filter) grants no special behaviour.
        if (com.chemical.apparatus.ApparatusRegistry.get(apparatusId).isEmpty()) return false;
        return hasAttachment(attachments, apparatusId);
    }

    /** Static form of {@link #hasAttachment(String)} for the comparator helper. */
    private static boolean hasAttachment(List<String> mounted, String apparatusId)
    {
        if (mounted == null || apparatusId == null || apparatusId.isEmpty()) return false;
        for (String id : mounted)
            if (com.chemical.apparatus.ApparatusRegistry.sameVariant(id, apparatusId)) return true;
        return false;
    }

    public void addAttachment(String attachmentId)
    {
        attachments.add(attachmentId);
        updatePortSeal();
        if (com.chemical.apparatus.ApparatusRegistry.get(attachmentId)
                .map(t -> t.hasFlag("SEALED")).orElse(false))
            container.setSealed(true);
        cachedBehaviors = null;
        neighbourCacheValid = false;
        setChanged();
    }

    /** Removes and returns the last attachment, or null. */
    @Nullable
    public String detachLast()
    {
        if (attachments.isEmpty()) return null;
        String id = attachments.remove(attachments.size() - 1);
        updatePortSeal();
        cachedBehaviors = null;
        neighbourCacheValid = false;
        if (com.chemical.apparatus.ApparatusRegistry.get(id)
                .map(t -> t.hasFlag("SEALED")).orElse(false))
            container.setSealed(hasSealedPiece());
        setChanged();
        return id;
    }

    /** True when a remaining attachment (or the vessel itself) keeps it sealed. */
    private boolean hasSealedPiece()
    {
        for (String attachment : attachments)
            if (com.chemical.apparatus.ApparatusRegistry.get(attachment)
                    .map(t -> t.hasFlag("SEALED")).orElse(false))
                return true;
        com.chemical.apparatus.ApparatusType type = getVesselType();
        return type != null && type.hasFlag("SEALED");
    }

    // ----------------------------------------------------------------- tick ----

    public static void tick(Level level, BlockPos pos, BlockState state, VesselBlockEntity be)
    {
        if (level.isClientSide) return;

        // P2.6: the alarm is network-wide and must show even while this vessel
        // is idle, so it is sampled before the idle early-return below (1/20
        // ticks; NetworkScheduler.networkAt reuses the cached network).
        if (level.getGameTime() % 20 == 0)
        {
            be.updateNetworkAlarm(level, pos);
            // V10.4: the pressure reading feeds NO_OVERPRESSURE_1H even for an
            // idle vessel (an unsealed empty vessel reads 0 kPa = no overpressure)
            com.chemical.chemistry.ChallengeBook
                    .forDimension(level.dimension().location().toString())
                    .observePressure(com.chemical.chemistry.PressureModel.pressureKpa(be.container),
                            level.getGameTime());
        }

        // P4.3b: an emptied vessel starts a fresh titration, however it was
        // emptied (scooped, exploded by ReactionEngine, replaced by a command)
        if (be.container.isEmpty() && be.hasTitrationState()) be.resetTitration();

        // idle vessels do nothing at all
        if (be.container.isEmpty() && be.attachments.isEmpty() && !be.lampLit
                && !be.hasHeatSource() && be.container.getTemperature() <= ROOM_TEMPERATURE + 0.5)
            return;

        be.tickCounter++;
        be.neighbourCacheValid = false;
        // redstone inputs are sampled at the top of the tick: the funnel dose and
        // the thermometer switch below use the values of this tick
        be.setFunnelSignal(level.getBestNeighborSignal(pos));
        be.updateThermometer();
        // an ODE reaction integrates temperature itself (heater power, ambient
        // loss and jacket coolant are kernel boundary conditions); running the
        // block-side thermal model on top of it doubled the energy
        if (!be.engine.isOdeActive()) be.updateTemperature();
        // V10.7: audible boiling cadence (5 s) at or above 95 C
        if (be.tickCounter % 100 == 0 && be.container.getTemperature() >= 95.0)
            level.playSound(null, pos, ChemicalRegistries.BOILING.get(),
                    net.minecraft.sounds.SoundSource.BLOCKS, 0.7f, 1.0f);
        if (be.tickCounter % 5 == 0) be.conductHeat();
        be.updatePressureBoost();
        be.updatePortSeal();
        be.doseTick();
        if (be.isAlcoholLamp() && be.lampLit)
            be.burnFuel();
        if (be.tickCounter % 10 == 0)
        {
            be.runReactionTick(level);
            be.updateAnalogOutput();
        }
        if (be.tickCounter % 6 == 0)
            be.emitVisualEffects(level);
        if (be.needsSync && be.tickCounter % 20 == 0)
        {
            be.needsSync = false;
            be.setChanged();
            be.sendIncrementalSync(level);
        }
    }

    /**
     * P2.6: samples the alarm state of the containing network and emits the
     * server-side warning pulse. Runs every 20 ticks from the server ticker;
     * the comparator update is pushed immediately on a state change so the
     * redstone output does not wait for the next reaction pass.
     */
    private void updateNetworkAlarm(Level level, BlockPos pos)
    {
        ApparatusNetwork network = NetworkScheduler.networkAt(level, pos);
        boolean alarm = NetworkAlarm.isAlarm(network);
        if (alarm && level instanceof net.minecraft.server.level.ServerLevel serverLevel)
            NetworkAlarm.pulse(serverLevel, pos);
        if (alarm == alarmActive) return;
        alarmActive = alarm;
        setChanged();
        updateAnalogOutput();
    }

    /** Turns {@link com.chemical.chemistry.VisualState} effects into particles (server only). */
    private void emitVisualEffects(Level level)
    {
        if (level == null || level.isClientSide) return;
        var effects = com.chemical.chemistry.VisualState.effects(
                container, engine.getActiveReaction(), hasCondenser());
        if (effects.isEmpty()) return;
        BlockPos pos = worldPosition;
        var rand = level.random;
        for (var effect : effects)
        {
            switch (effect)
            {
                case BUBBLING -> com.chemical.chemistry.Effects.particle(level, ParticleTypes.BUBBLE,
                        pos.getX() + 0.3 + rand.nextDouble() * 0.4, pos.getY() + 0.55,
                        pos.getZ() + 0.3 + rand.nextDouble() * 0.4, 0, 0.08, 0);
                case REFLUX -> com.chemical.chemistry.Effects.particle(level, ParticleTypes.DRIPPING_WATER,
                        pos.getX() + 0.5, pos.getY() + 1.4, pos.getZ() + 0.5, 0, -0.05, 0);
                case PRECIPITATE -> com.chemical.chemistry.Effects.particle(level, ParticleTypes.SNOWFLAKE,
                        pos.getX() + 0.2 + rand.nextDouble() * 0.6, pos.getY() + 0.6,
                        pos.getZ() + 0.2 + rand.nextDouble() * 0.6, 0, -0.03, 0);
            }
        }
    }

    /** True when a condenser or column is mounted (reflux / condensation). */
    private boolean hasCondenser()
    {
        for (String id : attachments)
        {
            String shape = com.chemical.apparatus.ApparatusRegistry.getOrFallback(id).shape();
            if ("condenser".equals(shape) || "column".equals(shape)) return true;
        }
        return false;
    }

    /** Recomputes whether the neck assembly leaks and mirrors it into the container. */
    public void updatePortSeal()
    {
        // the neck standard follows the placed variant (shape/flags), not the family identity
        cachedPortSeal = PortRegistry.sealOf(behaviorId(), attachments);
        container.setSealLeaking(cachedPortSeal == SealState.LEAK);
    }

    /** Current seal state of the mounted pieces against this vessel's neck. */
    public SealState getPortSeal()
    {
        return cachedPortSeal;
    }

    /**
     * Heat conduction to adjacent vessels (stage 5): energy flows towards the
     * heat-capacity weighted mean temperature. Symmetric and energy conserving;
     * the pair is handled once (lower position acts).
     */
    private void conductHeat()
    {
        if (level == null || level.isClientSide) return;
        double ca = com.chemical.chemistry.EnergyBalance.heatCapacity(container);
        if (ca <= 0) return;
        for (Direction dir : Direction.values())
        {
            BlockPos np = worldPosition.relative(dir);
            if (!(level.getBlockEntity(np) instanceof VesselBlockEntity other)) continue;
            if (worldPosition.compareTo(np) > 0) continue;
            double cb = com.chemical.chemistry.EnergyBalance.heatCapacity(other.getContainer());
            if (cb <= 0) continue;
            double ta = container.getTemperature();
            double tb = other.getContainer().getTemperature();
            if (Math.abs(ta - tb) < 0.5) continue;
            double mean = (ta * ca + tb * cb) / (ca + cb);
            container.setTemperature(ta + (mean - ta) * 0.1);
            other.getContainer().setTemperature(tb + (mean - tb) * 0.1);
            markForSync();
        }
    }

    /**
     * Sends a block update only when the synced snapshot actually changed
     * (stage 6 incremental sync): idle or unchanged vessels do not spam packets.
     */
    private void sendIncrementalSync(Level level)
    {
        int signature = syncSignature();
        if (signature == lastSyncSignature) return;
        lastSyncSignature = signature;
        syncCount++;
        level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    /** Cheap signature of everything {@link #getUpdateTag()} carries. */
    private int syncSignature()
    {
        // the container revision is maintained by the container itself; the old
        // version serialised the whole inventory to NBT twice per sync just to
        // compute a hash
        int result = container.version();
        result = 31 * result + Long.hashCode(Math.round(container.getTemperature() * 2.0));
        result = 31 * result + Boolean.hashCode(container.isSealed());
        result = 31 * result + Long.hashCode(Math.round(container.getPressureBoostKpa()));
        result = 31 * result + (engine.getActiveReaction() == null ? 0 : engine.getActiveReaction().hashCode());
        result = 31 * result + Long.hashCode(Math.round(engine.getProgress() * 100.0f));
        result = 31 * result + attachments.size();
        for (String attachment : attachments) result = 31 * result + attachment.hashCode();
        result = 31 * result + Boolean.hashCode(valveOpen);
        // P1.4: the client renderer resolves the shape from the variant, so a
        // variant change must reach it on the next snapshot
        result = 31 * result + variant.hashCode();
        // P2-E control state: the dashboard must update when a packet or the
        // live signal changes the dose / thermometer configuration
        result = 31 * result + doseControlMode.ordinal();
        result = 31 * result + Long.hashCode(Math.round(manualDoseMlPerTick * 10.0));
        result = 31 * result + Long.hashCode(Math.round(maxDoseMlPerTick * 10.0));
        result = 31 * result + funnelSignal;
        result = 31 * result + thermoMode.ordinal();
        result = 31 * result + Long.hashCode(Math.round(thermoSetpointC * 10.0));
        result = 31 * result + Long.hashCode(Math.round(thermoHysteresisC * 10.0));
        result = 31 * result + Boolean.hashCode(thermoLatched);
        // P4.3b: the burette readout is part of the synced snapshot
        result = 31 * result + Long.hashCode(Math.round(titrationMl * 1000.0));
        result = 31 * result + Long.hashCode(Math.round(
                (Double.isFinite(titrationEndpointMl) ? titrationEndpointMl : -1) * 1000.0));
        result = 31 * result + Long.hashCode(Math.round(
                (Double.isFinite(titrationEndpointPh) ? titrationEndpointPh : -1) * 1000.0));
        // P3.6-5: channel metrics change while a multi-channel reaction competes,
        // so the dashboard must refresh when they do (still throttled to one
        // snapshot per 20 ticks by the ticker, never every tick)
        result = 31 * result + channelSignature();
        return result;
    }

    /** Cheap signature of the channel metric snapshot carried by the update tag. */
    private int channelSignature()
    {
        java.util.List<ReactionEngine.ChannelMetric> channels = engine.channelMetrics();
        int result = channels.size();
        for (ReactionEngine.ChannelMetric metric : channels)
        {
            result = 31 * result + metric.channelId().hashCode();
            result = 31 * result + Long.hashCode(Math.round(metric.rateMolPerTick() * 1.0e6));
            result = 31 * result + Long.hashCode(Math.round(metric.cumulativeExtentMol() * 1.0e6));
            result = 31 * result + Long.hashCode(Math.round(metric.catalystActivity() * 1000.0));
        }
        return result;
    }

    /** Clears the channel snapshot lists (both the update tag and the client load replace them). */
    private void clearChannelSnapshot()
    {
        simChannelReactionIds.clear();
        simChannelIds.clear();
        simChannelNamesEn.clear();
        simChannelNamesZh.clear();
        simChannelConditions.clear();
        simChannelRates.clear();
        simChannelCumulativeMol.clear();
        simChannelProductGrams.clear();
        simChannelCatalystActivity.clear();
    }

    /**
     * Human-readable condition window of one channel for the advanced reactor
     * panel tier. Resolved from the registry (read-only); empty when the
     * reaction/channel is not registered any more.
     */
    private static String describeChannelConditions(String reactionId, String channelId)
    {
        var reaction = com.chemical.reaction.ReactionRegistry.get(reactionId);
        if (reaction.isEmpty()) return "";
        for (com.chemical.reaction.Reaction.Channel channel : reaction.get().channels())
            if (channel.id().equals(channelId))
                return channelConditionText(channel.conditions());
        return "";
    }

    /**
     * Condition window of one channel exactly as the server syncs it (update
     * tag / channel metrics): every declared field - temperature, solvent, pH,
     * functional groups, catalyst activity, poison, regeneration and phase - is
     * kept, because the server-side self-tests and diagnostics read this text.
     * The reactor panel compacts/omits the functional-group label for display in
     * {@code ReactorScreen} (see {@code compactConditions}), so the 176 px row
     * still shows the distinguishing temperature/pH/catalyst window first.
     *
     * @return {@code "T 15-95 C · groups=aromatic · catalyst>=25%"} style text,
     *         empty for an unrestricted channel
     */
    public static String channelConditionText(
            com.chemical.reaction.Reaction.ChannelConditions conditions)
    {
        if (conditions == null) return "";
        java.util.List<String> parts = new java.util.ArrayList<>();
        if (conditions.restrictsTemperature())
        {
            String min = conditions.minTemperature()
                    > com.chemical.reaction.Reaction.ChannelConditions.MIN_TEMPERATURE_C
                    ? String.format(java.util.Locale.ROOT, "%.0f", conditions.minTemperature()) : "";
            String max = conditions.maxTemperature()
                    < com.chemical.reaction.Reaction.ChannelConditions.MAX_TEMPERATURE_C
                    ? String.format(java.util.Locale.ROOT, "%.0f", conditions.maxTemperature()) : "";
            if (!min.isEmpty() && !max.isEmpty()) parts.add("T " + min + "-" + max + " C");
            else if (!min.isEmpty()) parts.add("T >=" + min + " C");
            else parts.add("T <=" + max + " C");
        }
        if (!conditions.solventIds().isEmpty())
            parts.add("solvent=" + String.join(",", conditions.solventIds()));
        if (conditions.restrictsPh())
            parts.add(String.format(java.util.Locale.ROOT, "pH %.1f-%.1f",
                    conditions.minPh(), conditions.maxPh()));
        if (!conditions.functionalGroups().isEmpty())
            parts.add("groups=" + String.join(",", conditions.functionalGroups()));
        if (conditions.minCatalystActivity() > 0)
            parts.add("catalyst>=" + Math.round(conditions.minCatalystActivity() * 100.0) + "%");
        if (!conditions.poisonIds().isEmpty())
            parts.add("poison=" + String.join(",", conditions.poisonIds()));
        if (!conditions.regenerationIds().isEmpty())
            parts.add("regen=" + String.join(",", conditions.regenerationIds()));
        if (conditions.phase() != com.chemical.reaction.Reaction.ChannelConditions.Phase.ANY)
            parts.add("phase=" + conditions.phase().name().toLowerCase(java.util.Locale.ROOT));
        return String.join(" · ", parts);
    }

    /** Diagnostics of the last NBT load (malformed or clamped values). */
    public java.util.List<String> getLoadDiagnostics()
    {
        return loadDiagnosticsView;
    }

    /**
     * Finite check with a fallback. A non-finite value is replaced and reported
     * as {@code nbt_invalid:<field>} instead of being silently accepted into the
     * client snapshot.
     */
    public static double finiteOrFallback(double value, double fallback, String field,
                                          java.util.List<String> diagnostics)
    {
        if (Double.isFinite(value)) return value;
        if (diagnostics != null) diagnostics.add("nbt_invalid:" + field);
        return fallback;
    }

    /**
     * Finite range check with a fallback: non-finite becomes the fallback plus
     * {@code nbt_invalid:<field>}, a finite but out-of-range value is clamped and
     * reported as {@code nbt_clamped:<field>} (the clamp is never silent).
     */
    public static double finiteClamped(double value, double min, double max, double fallback,
                                       String field, java.util.List<String> diagnostics)
    {
        if (!Double.isFinite(value))
        {
            if (diagnostics != null) diagnostics.add("nbt_invalid:" + field);
            return fallback;
        }
        double clamped = Math.max(min, Math.min(max, value));
        if (clamped != value && diagnostics != null) diagnostics.add("nbt_clamped:" + field);
        return clamped;
    }

    /** Integer range check that reports the clamp (integers cannot be NaN). */
    public static int clampedInt(int value, int min, int max, String field,
                                 java.util.List<String> diagnostics)
    {
        int clamped = Math.max(min, Math.min(max, value));
        if (clamped != value && diagnostics != null) diagnostics.add("nbt_clamped:" + field);
        return clamped;
    }

    /** Bounded text read: an over-long NBT string is truncated and reported. */
    public static String boundedText(String value, int maxChars, String field,
                                     java.util.List<String> diagnostics)
    {
        if (value == null) return "";
        if (value.length() <= maxChars) return value;
        if (diagnostics != null) diagnostics.add("nbt_too_long:" + field);
        return value.substring(0, Math.max(0, maxChars));
    }

    /** Snapshots sent so far (diagnostics / self-test). */
    public int syncCount()
    {
        return syncCount;
    }

    /** Applies the compressor below as a pressure boost (sealed vessels only). */
    private void updatePressureBoost()
    {
        double boost = 0.0;
        if (level != null && container.isSealed())
        {
            if (!neighbourCacheValid) refreshNeighbourCache();
            if (cachedCompressor != null && cachedCompressor.isActive())
                boost = CompressorBlockEntity.TARGET_PRESSURE_KPA;
        }
        if (Math.abs(container.getPressureBoostKpa() - boost) > 0.5)
        {
            container.setPressureBoostKpa(boost);
            markForSync();
        }
    }

    /** Drives the temperature towards the current heat target (legacy or thermal model). */
    private void updateTemperature()
    {
        // P5.4 + V2.2: one multiplier unifies the touching polymer-insulation
        // block (0.5) with the shell material's conductivity factor (glass 1.0
        // reference, teflon 0.9, ceramic 1.1, steel 1.8), clamped to [0.25, 2.0].
        // Both the continuous ODE boundary path and the simple cooling path use it.
        double lossFactor = environmentHeatLossFactor();
        if (useThermalModel())
        {
            double before = container.getTemperature();
            double target = heatTarget();
            double power = machinePowerWatts();
            double next = com.chemical.chemistry.ThermalModel.step(container, target, power,
                    com.chemical.ChemConstants.TICK_SECONDS);
            // ODE boundary path: ThermalModel already removed the full ambient
            // loss; re-apply the combined multiplier so the heater/coolant terms
            // are untouched and only the environmental loss scales. At the glass
            // reference the correction is exactly zero.
            double capacity = com.chemical.chemistry.EnergyBalance.heatCapacity(container);
            if (capacity > 1e-9 && Math.abs(lossFactor - 1.0) > 1e-9)
                next = com.chemical.ChemConstants.clampTemperature(next
                        + thermalAmbientLossCorrectionC(before, lossFactor, capacity));
            if (Math.abs(next - before) > 0.05) markForSync();
            container.setTemperature(next);
            return;
        }
        // Simple cooling path: the same combined multiplier scales the
        // exponential convergence (legacy vessels, no machine power / jacket).
        double target = heatTarget();
        double temp = container.getTemperature();
        double next = simpleCoolingStep(temp, target, coolingRate(), lossFactor);
        if (Math.abs(next - temp) > 0.05) markForSync();
        container.setTemperature(next);
    }

    /**
     * True when an explicit power, a redstone-controlled machine or a cooling
     * jacket makes the continuous model meaningful. Redstone-controlled
     * machines always use the continuous model (even in stand-by) so the
     * heater-off phase cools smoothly instead of snapping back to room
     * temperature through the legacy exponential path.
     */
    private boolean useThermalModel()
    {
        MachineSettingsBlockEntity machine = machineBelow();
        if (machine != null && (machine.getControlMode() != MachineSettingsBlockEntity.ControlMode.MANUAL
                || machine.getPowerWatts() > 0))
            return true;
        if (!neighbourCacheValid) refreshNeighbourCache();
        return cachedJacket != null;
    }

    /** Effective heater power from the machine below (redstone modulated). */
    private double machinePowerWatts()
    {
        MachineSettingsBlockEntity machine = machineBelow();
        return machine == null ? 0 : machine.effectivePowerWatts();
    }

    /**
     * Resolves the neighbours the tick needs exactly once: the old code looked
     * the machine/jacket/compressor up six to ten times per tick.
     */
    private void refreshNeighbourCache()
    {
        neighbourCacheValid = true;
        cachedMachine = null;
        cachedJacket = null;
        cachedCompressor = null;
        cachedInsulation = false;
        if (level == null) return;
        BlockPos below = worldPosition.below();
        if (level.getBlockEntity(below) instanceof MachineSettingsBlockEntity machine) cachedMachine = machine;
        if (level.getBlockEntity(below) instanceof CompressorBlockEntity compressor) cachedCompressor = compressor;
        for (Direction dir : Direction.values())
        {
            if (level.getBlockEntity(worldPosition.relative(dir)) instanceof CoolingJacketBlockEntity jacket)
            {
                cachedJacket = jacket;
                break;
            }
        }
        // P5.4: the six direct neighbours are checked once per tick, like the
        // machine/jacket lookups above; the loop is separate because the jacket
        // loop above breaks on its first hit.
        for (Direction dir : Direction.values())
        {
            if (level.getBlockState(worldPosition.relative(dir)).getBlock()
                    instanceof com.chemical.block.PolymerInsulationBlock)
            {
                cachedInsulation = true;
                break;
            }
        }
    }

    /** P5.4: true when one of the six touching blocks is polymer insulation. */
    private boolean hasAdjacentInsulation()
    {
        if (!neighbourCacheValid) refreshNeighbourCache();
        return cachedInsulation;
    }

    /** V2.2/V6: this vessel's combined multiplier (insulation x material x weather). */
    private double environmentHeatLossFactor()
    {
        return environmentHeatLossFactor(hasAdjacentInsulation(), getApparatusId(), weatherFactor());
    }

    /**
     * V6: weather multiplier of this vessel. Only a server-side, sky-exposed
     * vessel standing in rain/thunder pays it: a roofed vessel stays dry, and a
     * client level never drives the authoritative temperature.
     */
    private double weatherFactor()
    {
        Level level = getLevel();
        if (level == null || level.isClientSide) return 1.0;
        if (!level.canSeeSky(worldPosition)) return 1.0;
        return weatherFactor(level.isRaining(), level.isThundering());
    }

    private MachineSettingsBlockEntity machineBelow()
    {
        if (!neighbourCacheValid) refreshNeighbourCache();
        return cachedMachine;
    }

    /**
     * Convergence rate towards the heat target; condensers add cooling that
     * scales with their condensing efficiency (stage 5 condenser cooling).
     */
    private double coolingRate()
    {
        double rate = 0.05;
        for (String attachment : attachments)
        {
            var type = com.chemical.apparatus.ApparatusRegistry.get(attachment);
            if (type.isEmpty()) continue;
            var t = type.get();
            if (t.hasFlag("CONDENSES")) rate += 0.02 * Math.max(0.0, t.condensingEfficiency());
        }
        return Math.min(0.2, rate);
    }

    /** Target temperature: machine setting below, alcohol lamp, or ambient. */
    private double heatTarget()
    {
        if (isHeatedByMachine())
            return machineTarget();
        return hasHeatSource() ? HEATING_TEMPERATURE : ROOM_TEMPERATURE;
    }

    /**
     * True when a heating mantle / stirring hotplate below is actually heating.
     * A redstone switch with no signal keeps the machine in stand-by.
     */
    public boolean isHeatedByMachine()
    {
        if (level == null) return false;
        var belowState = level.getBlockState(worldPosition.below());
        boolean mantle = belowState.getBlock() instanceof com.chemical.block.HeatingMantleBlock;
        boolean stirrer = belowState.getBlock() instanceof com.chemical.block.MagneticStirrerBlock;
        if (!mantle && !stirrer) return false;
        MachineSettingsBlockEntity machine = machineBelow();
        // machines placed by older versions have no BE yet: legacy default heats
        return machine == null || machine.isHeatingActive();
    }

    private double machineTarget()
    {
        MachineSettingsBlockEntity machine = machineBelow();
        if (machine != null) return machine.effectiveTargetTemperature();
        return level != null && level.getBlockState(worldPosition.below()).getBlock()
                instanceof com.chemical.block.MagneticStirrerBlock ? 120.0 : HEATING_TEMPERATURE;
    }

    /** Reaction progress 0..1 for the status screen. */
    public float getReactionProgress()
    {
        // the client never runs the engine: it reads the synced snapshot
        if (level != null && level.isClientSide) return snapshotProgress;
        return engine.getProgress();
    }

    /**
     * Linear thermometer mapping kept as a static helper (20 - 400 C maps to
     * 0 - 15). The configured SWITCH mode is handled by the instance method
     * {@link #thermometerOutput()}; the block delegates to it so the comparator
     * always sees the configured output.
     */
    public static int analogOutputFor(java.util.List<String> attachments, double temperatureC)
    {
        if (attachments == null || !hasAttachment(attachments, "thermometer")) return 0;
        return linearThermometerOutput(temperatureC);
    }

    /**
     * Comparators only resample on a neighbour update: without this the
     * thermometer output stayed at the level it had when the vessel was placed.
     */
    private void updateAnalogOutput()
    {
        if (level == null || level.isClientSide) return;
        int signal = thermometerOutput();
        if (signal == lastAnalogOutput) return;
        lastAnalogOutput = signal;
        level.updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
    }

    /** Active reaction id, or empty string. */
    public String getActiveReaction()
    {
        if (level != null && level.isClientSide) return snapshotReaction;
        return engine.getActiveReaction() == null ? "" : engine.getActiveReaction();
    }

    /** Reaction phase for the panel (synced snapshot on the client). */
    public String getSnapshotPhase()
    {
        if (level != null && level.isClientSide) return snapshotPhase;
        return engine.getPhase();
    }

    /** Stirring speed from the magnetic hotplate below, in RPM (0 = idle). */
    public int getStirRpm()
    {
        // the client has no ticker: it uses the value from the last update tag
        if (level != null && level.isClientSide) return stirRpmSnapshot;
        if (level == null) return 0;
        if (!(level.getBlockState(worldPosition.below()).getBlock()
                instanceof com.chemical.block.MagneticStirrerBlock)) return 0;
        // legacy machine without a BE keeps stirring at the old default speed
        MachineSettingsBlockEntity machine = machineBelow();
        return machine == null ? 300 : machine.effectiveRpm();
    }

    /** True when the machine below actually stirs. */
    public boolean isStirredByMachine()
    {
        return getStirRpm() > 0;
    }

    // ------------------------------------------------------- render cache ----

    /** Fill fraction 0..1 for the block renderer (cached per container revision). */
    public double renderFillFraction()
    {
        updateRenderCache();
        return renderFill;
    }

    /** Dominant substance colour (0xRRGGBB) for the block renderer. */
    public int renderColor()
    {
        updateRenderCache();
        return renderColor;
    }

    /** Dominant substance state: 0 liquid, 1 solid, 2 gas. */
    public int renderSubstanceState()
    {
        updateRenderCache();
        return renderState;
    }

    private void updateRenderCache()
    {
        if (renderCacheVersion == container.version()) return;
        renderCacheVersion = container.version();
        renderFill = Math.min(1.0,
                container.getTotalVolume() / Math.max(1, container.getCapacity()));
        String dominant = null;
        double bestVolume = -1;
        // P2.9b: mass-weighted purity of everything in the vessel, so a trace
        // impurity cannot wash out the fill while a large dirty load does
        double purityMass = 0;
        double purityWeighted = 0;
        for (Map.Entry<String, Double> entry : container.getContents().entrySet())
        {
            String id = entry.getKey();
            double volume = container.getVolume(id);
            if (volume > bestVolume)
            {
                bestVolume = volume;
                dominant = id;
            }
            double mass = entry.getValue();
            double purity = container.getPurity(id);
            if (!(mass > 0) || !Double.isFinite(mass) || !Double.isFinite(purity)) continue;
            purityWeighted += mass * Math.max(0.0, Math.min(1.0, purity));
            purityMass += mass;
        }
        if (dominant == null)
        {
            renderColor = 0xFFFFFF;
            renderState = 0;
            return;
        }
        var substance = com.chemical.chemistry.SubstanceManager.getOrFallback(dominant);
        double averagePurity = purityMass > 0 ? purityWeighted / purityMass : Double.NaN;
        renderColor = VesselRenderColors.purityTint(substance.color(), averagePurity);
        renderState = substance.state() == com.chemical.api.SubstanceState.GAS ? 2
                : substance.state() == com.chemical.api.SubstanceState.SOLID ? 1 : 0;
    }

    /** Public view of {@link #hasHeatSource()} for the reaction host. */
    public boolean hasExternalHeatSource()
    {
        return hasHeatSource();
    }

    /** Mantle below, lit alcohol lamp below, or self as a lit lamp. */
    private boolean hasHeatSource()
    {
        if (level == null) return false;
        if (isHeatedByMachine()) return true;
        if (level.getBlockEntity(worldPosition.below()) instanceof VesselBlockEntity below)
            return below.isAlcoholLamp() && below.lampLit && below.hasFuel();
        return lampLit;
    }

    /** Consumes ethanol while the lamp burns (about 6 minutes per 100 mL). */
    private void burnFuel()
    {
        container.extract("ethanol", 0.02);
        if (level != null && tickCounter % 20 == 0)
            com.chemical.chemistry.Effects.particle(level, ParticleTypes.FLAME,
                    worldPosition.getX() + 0.5, worldPosition.getY() + 0.9, worldPosition.getZ() + 0.5,
                    0, 0.02, 0);
        markForSync();
    }

    private void runReactionTick(Level level)
    {
        Optional<com.chemical.reaction.Reaction> finished;
        try
        {
            finished = engine.tick();
        }
        catch (RuntimeException e)
        {
            // a broken datapack / legacy container must never kill the server tick
            if (!engineFaultLogged)
            {
                engineFaultLogged = true;
                com.chemical.ChemicalMod.LOGGER.error("Reaction engine fault at {} - the vessel keeps its contents",
                        worldPosition, e);
            }
            return;
        }
        if (finished.isPresent())
        {
            com.chemical.chemistry.Effects.particle(level, ParticleTypes.HAPPY_VILLAGER,
                    worldPosition.getX() + 0.5, worldPosition.getY() + 1.2, worldPosition.getZ() + 0.5, 0, 0.2, 0);
            setChanged();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
        recordBatch(level, finished.isPresent());
        if (engine.getActiveReaction() != null) markForSync();
        if (container.getTemperature() > 60 && !container.isEmpty() && tickCounter % 30 == 0)
        {
            // gentle bubbling while heating
            com.chemical.chemistry.Effects.particle(level, ParticleTypes.BUBBLE,
                    worldPosition.getX() + 0.3 + level.random.nextDouble() * 0.4,
                    worldPosition.getY() + 0.6,
                    worldPosition.getZ() + 0.3 + level.random.nextDouble() * 0.4,
                    0, 0.05, 0);
        }
    }

    /**
     * V10-04: close or open a batch whenever the active reaction changes.
     * A finished reaction is recorded immediately; a reaction that simply
     * stops (no active id) is also closed. Mass is read from the container at
     * the two boundaries, so the ledger can be audited without re-running.
     */
    private void recordBatch(Level level, boolean finished)
    {
        String active = engine.getActiveReaction() == null ? "" : engine.getActiveReaction();
        long now = level.getGameTime();
        if (!activeBatchOpen())
        {
            if (!active.isEmpty()) startBatch(active, now);
            return;
        }
        if (finished || !active.equals(batchReaction))
        {
            closeBatch(now);
            if (!finished && !active.isEmpty()) startBatch(active, now);
        }
    }

    private boolean activeBatchOpen()
    {
        return batchReaction != null && !batchReaction.isEmpty();
    }

    private void startBatch(String reactionId, long gameTime)
    {
        batchReaction = reactionId;
        batchStartTick = gameTime;
        batchInputMass = container.getTotalMass();
    }

    private void closeBatch(long gameTime)
    {
        batchLedger.add(batchReaction, batchStartTick, gameTime, batchInputMass,
                container.getTotalMass(), engine.drainSpilledMass());
        batchReaction = "";
        batchStartTick = 0L;
        batchInputMass = 0.0;
    }

    /** V10-04: read-only access for HUDs, commands and tests. */
    public com.chemical.chemistry.BatchLedger getBatchLedger()
    {
        return batchLedger;
    }

    // ----------------------------------------------------------- placement ----

    /** Called on placement: adopts the item's capacity, contents and attachments. */
    public void loadFromItem(ItemStack stack)
    {
        if (stack.getItem() instanceof com.chemical.item.VesselItem vi)
            apparatusId = vi.getApparatusId();
        else if (stack.getItem() instanceof com.chemical.item.GenericApparatusItem)
            apparatusId = com.chemical.item.GenericApparatusItem.idOf(stack);
        // P1.4: the placed item carries the shape/flags source; a legacy item has none
        variant = com.chemical.item.GenericApparatusItem.variantOf(stack);
        CompoundTag c = stack.getTagElement("container");
        if (c != null)
        {
            container.deserializeNBT(c);
            if (level != null && !level.isClientSide)
                level.setBlock(worldPosition, getBlockState().setValue(VesselBlock.SIZE, sizeFor(container.getCapacity())), 3);
        }
        CompoundTag whole = stack.getTag();
        attachments.clear();
        if (whole != null && whole.contains("attachments"))
        {
            net.minecraft.nbt.ListTag list = whole.getList("attachments", net.minecraft.nbt.Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) attachments.add(list.getString(i));
        }
        // the dropping funnel reservoir and the alcohol lamp flame are part of the
        // vessel too: carry them through the item instead of destroying them
        if (whole != null && whole.contains("dosing"))
            dosingBuffer.deserializeNBT(whole.getCompound("dosing"));
        if (whole != null && whole.contains("lampLit")) lampLit = whole.getBoolean("lampLit");
        resolveApparatusId();
        updatePortSeal();
        cachedBehaviors = null;
        neighbourCacheValid = false;
    }

    /** Capacity -> SIZE blockstate (1..5), so bigger variants look bigger. */
    public int sizeFor(int capacity)
    {
        var type = getVesselType();
        if (type == null) return 3;
        int idx = type.allCapacities().indexOf(capacity);
        return idx >= 0 ? Math.min(5, idx + 1) : 3;
    }

    public void saveToItem(ItemStack stack)
    {
        stack.getOrCreateTag().put("container", container.serializeNBT());
        stack.getOrCreateTag().putString("apparatus", resolveApparatusId());
        if (!variant.isEmpty()) stack.getOrCreateTag().putString("apparatus_variant", variant);
        stack.getOrCreateTag().putBoolean("lampLit", lampLit);
        if (!dosingBuffer.isEmpty())
            stack.getOrCreateTag().put("dosing", dosingBuffer.serializeNBT());
        // equipment is not stored in the item: it is dropped when the vessel is
        // dismantled (VesselBlock.onRemove), so attachments depend on the block
    }

    // -------------------------------------------------------------- persist ----

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        // P3.9: pre-versioning saves are migrated on a copy and only committed
        // when the whole chain succeeds, so a bad tag can never lose contents
        if ((level == null || !level.isClientSide) && !BlockEntitySave.isUpdateTag(tag))
            BlockEntitySave.migrate(SaveCategory.VESSEL, tag);
        loadDiagnostics.clear();
        if (tag.contains("container")) container.deserializeNBT(tag.getCompound("container"));
        if (tag.contains("apparatus")) apparatusId = tag.getString("apparatus");
        if (tag.contains("apparatus_variant")) variant = tag.getString("apparatus_variant");
        if (tag.contains("lampLit")) lampLit = tag.getBoolean("lampLit");
        if (tag.contains("valveOpen")) valveOpen = tag.getBoolean("valveOpen");
        if (tag.contains("sandboxEnabled")) sandboxEnabled = tag.getBoolean("sandboxEnabled");
        if (tag.contains("engine")) engine.load(tag.getCompound("engine"));
        if (tag.contains("batchLedger")) batchLedger.clear();
        if (tag.contains("batchLedger"))
        {
            com.chemical.chemistry.BatchLedger loaded =
                    com.chemical.chemistry.BatchLedger.fromNbt(tag.getCompound("batchLedger"));
            for (com.chemical.chemistry.BatchLedger.Batch batch : loaded.entries())
                batchLedger.add(batch);
        }
        batchReaction = tag.getString("batchReaction");
        batchStartTick = tag.getLong("batchStart");
        batchInputMass = tag.getDouble("batchInput");
        if (tag.contains("dosing")) dosingBuffer.deserializeNBT(tag.getCompound("dosing"));
        if (tag.contains("dose"))
            manualDoseMlPerTick = finiteClamped(tag.getDouble("dose"), 0.0, 50.0, 0.0,
                    "dose", loadDiagnostics);
        if (tag.contains("maxDose"))
            maxDoseMlPerTick = finiteClamped(tag.getDouble("maxDose"), 0.0, 50.0, 0.0,
                    "maxDose", loadDiagnostics);
        if (tag.contains("doseMode")) doseControlMode = DoseControlMode.byId(tag.getByte("doseMode"));
        if (tag.contains("funnelSignal"))
            funnelSignal = clampedInt(tag.getInt("funnelSignal"), 0, 15,
                    "funnelSignal", loadDiagnostics);
        if (tag.contains("thermoMode")) thermoMode = ThermoMode.byId(tag.getByte("thermoMode"));
        if (tag.contains("thermoSetpoint"))
            thermoSetpointC = finiteClamped(tag.getDouble("thermoSetpoint"), 0.0,
                    MAX_THERMO_SETPOINT_C, 0.0, "thermoSetpoint", loadDiagnostics);
        if (tag.contains("thermoHysteresis"))
            thermoHysteresisC = finiteClamped(tag.getDouble("thermoHysteresis"), 0.0,
                    MAX_THERMO_HYSTERESIS_C, 0.0, "thermoHysteresis", loadDiagnostics);
        if (tag.contains("thermoLatched")) thermoLatched = tag.getBoolean("thermoLatched");
        if (tag.contains("simDTdt"))
            simDTdt = finiteClamped(tag.getDouble("simDTdt"),
                    -MAX_SIM_DTDT_K_PER_TICK, MAX_SIM_DTDT_K_PER_TICK, 0.0,
                    "simDTdt", loadDiagnostics);
        if (tag.contains("simMain")) simMain = tag.getString("simMain");
        if (tag.contains("simPhase")) simPhase = tag.getString("simPhase");
        if (tag.contains("simMoles"))
        {
            simEntryIds.clear();
            simEntryMoles.clear();
            net.minecraft.nbt.ListTag moles = tag.getList("simMoles", net.minecraft.nbt.Tag.TAG_COMPOUND);
            boolean invalid = false;
            for (int i = 0; i < moles.size(); i++)
            {
                simEntryIds.add(boundedText(moles.getCompound(i).getString("id"),
                        MAX_SNAPSHOT_TEXT_CHARS, "simMoles", loadDiagnostics));
                double mol = moles.getCompound(i).getDouble("mol");
                if (!Double.isFinite(mol))
                {
                    invalid = true;
                    mol = 0.0;
                }
                simEntryMoles.add(mol);
            }
            if (invalid) loadDiagnostics.add("nbt_invalid:simMoles");
        }
        if (tag.contains("simRates"))
        {
            simRateIds.clear();
            simRates.clear();
            net.minecraft.nbt.ListTag rates = tag.getList("simRates", net.minecraft.nbt.Tag.TAG_COMPOUND);
            boolean invalid = false;
            for (int i = 0; i < rates.size(); i++)
            {
                simRateIds.add(boundedText(rates.getCompound(i).getString("id"),
                        MAX_SNAPSHOT_TEXT_CHARS, "simRates", loadDiagnostics));
                double rate = rates.getCompound(i).getDouble("rate");
                if (!Double.isFinite(rate))
                {
                    invalid = true;
                    rate = 0.0;
                }
                simRates.add(rate);
            }
            if (invalid) loadDiagnostics.add("nbt_invalid:simRates");
        }
        clearChannelSnapshot();
        if (tag.contains("simChannels"))
        {
            net.minecraft.nbt.ListTag channels =
                    tag.getList("simChannels", net.minecraft.nbt.Tag.TAG_COMPOUND);
            boolean invalid = false;
            for (int i = 0; i < channels.size() && i < SNAPSHOT_CHANNELS; i++)
            {
                net.minecraft.nbt.CompoundTag channel = channels.getCompound(i);
                String reactionId = boundedText(channel.getString("reaction"),
                        MAX_SNAPSHOT_TEXT_CHARS, "simChannels", loadDiagnostics);
                String channelId = boundedText(channel.getString("id"),
                        MAX_SNAPSHOT_TEXT_CHARS, "simChannels", loadDiagnostics);
                simChannelReactionIds.add(reactionId);
                simChannelIds.add(channelId);
                simChannelNamesEn.add(boundedText(channel.getString("name_en"),
                        MAX_SNAPSHOT_TEXT_CHARS, "simChannels", loadDiagnostics));
                simChannelNamesZh.add(boundedText(channel.getString("name_zh"),
                        MAX_SNAPSHOT_TEXT_CHARS, "simChannels", loadDiagnostics));
                simChannelConditions.add(boundedText(channel.getString("conditions"),
                        MAX_SNAPSHOT_CONDITION_CHARS, "simChannels", loadDiagnostics));
                double rate = channel.getDouble("rate");
                double cumulative = channel.getDouble("cumulative_mol");
                double product = channel.getDouble("product_g");
                double activity = channel.getDouble("catalyst_activity");
                if (!Double.isFinite(rate) || !Double.isFinite(cumulative)
                        || !Double.isFinite(product) || !Double.isFinite(activity))
                    invalid = true;
                simChannelRates.add(finiteOrFallback(rate, 0.0, "", null));
                simChannelCumulativeMol.add(finiteOrFallback(cumulative, 0.0, "", null));
                simChannelProductGrams.add(finiteOrFallback(product, 0.0, "", null));
                simChannelCatalystActivity.add(finiteOrFallback(activity, 0.0, "", null));
            }
            if (invalid) loadDiagnostics.add("nbt_invalid:simChannels");
        }
        if (tag.contains("simFunnel"))
        {
            net.minecraft.nbt.CompoundTag funnel = tag.getCompound("simFunnel");
            simFunnelMl = finiteClamped(funnel.getDouble("ml"), 0.0, 1.0e9, 0.0,
                    "simFunnel.ml", loadDiagnostics);
            simFunnelDose = finiteClamped(funnel.getDouble("dose"), 0.0, 50.0, 0.0,
                    "simFunnel.dose", loadDiagnostics);
            // the client-side dashboard starts its slider from this snapshot
            manualDoseMlPerTick = simFunnelDose;
            if (funnel.contains("maxDose"))
                maxDoseMlPerTick = finiteClamped(funnel.getDouble("maxDose"), 0.0, 50.0, 0.0,
                        "simFunnel.maxDose", loadDiagnostics);
            if (funnel.contains("mode"))
                doseControlMode = DoseControlMode.byId(funnel.getByte("mode"));
            if (funnel.contains("signal"))
                funnelSignal = clampedInt(funnel.getInt("signal"), 0, 15,
                        "simFunnel.signal", loadDiagnostics);
        }
        else
        {
            simFunnelMl = 0;
            simFunnelDose = 0;
        }
        // the reaction progress used to be sent but never applied, so the panel
        // could never show a reaction or its progress bar on the client
        snapshotProgress = tag.contains("reactionProgress")
                ? (float) finiteClamped(tag.getFloat("reactionProgress"), 0.0, 1.0, 0.0,
                        "reactionProgress", loadDiagnostics)
                : 0.0f;
        snapshotReaction = tag.contains("activeReaction") ? tag.getString("activeReaction") : "";
        snapshotPhase = tag.contains("reactionPhase") ? tag.getString("reactionPhase") : "";
        stirRpmSnapshot = tag.contains("stirRpm") ? tag.getInt("stirRpm") : 0;
        if (tag.contains("simCoolant"))
        {
            net.minecraft.nbt.CompoundTag coolant = tag.getCompound("simCoolant");
            simCoolantTempC = finiteOrFallback(coolant.getDouble("temp"), 0.0,
                    "simCoolant.temp", loadDiagnostics);
            simCoolantFlow = finiteClamped(coolant.getDouble("flow"), 0.0, 1.0e6, 0.0,
                    "simCoolant.flow", loadDiagnostics);
        }
        else
        {
            simCoolantTempC = 0;
            simCoolantFlow = 0;
        }
        attachments.clear();
        if (tag.contains("attachments"))
        {
            net.minecraft.nbt.ListTag list = tag.getList("attachments", net.minecraft.nbt.Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) attachments.add(list.getString(i));
        }
        // old saves / command placement may carry no (or an empty) apparatus id:
        // derive it from the block before anything reads it
        double[] titrationState = readTitration(tag, loadDiagnostics);
        titrationMl = titrationState[0];
        titrationEndpointMl = titrationState[1];
        titrationEndpointPh = titrationState[2];
        rebuildTitrationSession();
        resolveApparatusId();
        cachedBehaviors = null;
        neighbourCacheValid = false;
        if (!loadDiagnostics.isEmpty())
            com.chemical.ChemicalMod.LOGGER.warn(
                    "vessel {} loaded with {} malformed/clamped NBT value(s): {}",
                    worldPosition, loadDiagnostics.size(), loadDiagnostics);
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.put("container", container.serializeNBT());
        tag.putString("apparatus", resolveApparatusId());
        if (!variant.isEmpty()) tag.putString("apparatus_variant", variant);
        tag.putBoolean("lampLit", lampLit);
        tag.putBoolean("valveOpen", valveOpen);
        tag.putBoolean("sandboxEnabled", sandboxEnabled);
        tag.put("engine", engine.save());
        tag.put("batchLedger", batchLedger.serialize());
        tag.putString("batchReaction", batchReaction);
        tag.putLong("batchStart", batchStartTick);
        tag.putDouble("batchInput", batchInputMass);
        tag.put("dosing", dosingBuffer.serializeNBT());
        saveTitration(tag, titrationMl, titrationEndpointMl, titrationEndpointPh);
        tag.putDouble("dose", manualDoseMlPerTick);
        tag.putDouble("maxDose", maxDoseMlPerTick);
        tag.putByte("doseMode", doseControlMode.id());
        tag.putByte("thermoMode", thermoMode.id());
        tag.putDouble("thermoSetpoint", thermoSetpointC);
        tag.putDouble("thermoHysteresis", thermoHysteresisC);
        tag.putBoolean("thermoLatched", thermoLatched);
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        for (String a : attachments) list.add(net.minecraft.nbt.StringTag.valueOf(a));
        tag.put("attachments", list);
        BlockEntitySave.stamp(SaveCategory.VESSEL, tag);
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        BlockEntitySave.markUpdateTag(tag);
        tag.put("container", container.serializeNBT());
        tag.putString("apparatus", resolveApparatusId());
        if (!variant.isEmpty()) tag.putString("apparatus_variant", variant);
        tag.putBoolean("lampLit", lampLit);
        tag.putBoolean("valveOpen", valveOpen);
        saveTitration(tag, titrationMl, titrationEndpointMl, titrationEndpointPh);
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        for (String a : attachments) list.add(net.minecraft.nbt.StringTag.valueOf(a));
        tag.put("attachments", list);
        tag.putFloat("reactionProgress", engine.getProgress());
        tag.putString("activeReaction", engine.getActiveReaction() == null ? "" : engine.getActiveReaction());
        tag.putString("reactionPhase", engine.getPhase());
        tag.put("batchLedger", batchLedger.serialize());
        tag.putString("batchReaction", batchReaction);
        tag.putInt("stirRpm", getStirRpm());
        double dTdtSnapshot = engine.getLastOdeDtPerTickK();
        tag.putDouble("simDTdt", Double.isFinite(dTdtSnapshot)
                ? Math.max(-MAX_SIM_DTDT_K_PER_TICK, Math.min(MAX_SIM_DTDT_K_PER_TICK, dTdtSnapshot))
                : 0.0);
        tag.putString("simMain", engine.getLastOdePrimaryId().isEmpty()
                ? (engine.getActiveReaction() == null ? "" : engine.getActiveReaction())
                : engine.getLastOdePrimaryId());
        tag.putString("simPhase", engine.getPhase());
        net.minecraft.nbt.ListTag moles = new net.minecraft.nbt.ListTag();
        int count = 0;
        for (var entry : container.getContents().entrySet())
        {
            if (count++ >= com.chemical.ChemConstants.SNAPSHOT_SPECIES) break;
            var substance = com.chemical.chemistry.SubstanceManager.get(entry.getKey());
            if (substance.isEmpty() || substance.get().molarMass() <= 0) continue;
            net.minecraft.nbt.CompoundTag item = new net.minecraft.nbt.CompoundTag();
            item.putString("id", entry.getKey());
            item.putDouble("mol", entry.getValue() / substance.get().molarMass());
            moles.add(item);
        }
        tag.put("simMoles", moles);
        net.minecraft.nbt.ListTag rates = new net.minecraft.nbt.ListTag();
        int rateCount = 0;
        for (var entry : engine.getLastOdeRatesMolPerTick().entrySet())
        {
            if (rateCount++ >= com.chemical.ChemConstants.SNAPSHOT_RATES) break;
            net.minecraft.nbt.CompoundTag item = new net.minecraft.nbt.CompoundTag();
            item.putString("id", entry.getKey());
            item.putDouble("rate", entry.getValue());
            rates.add(item);
        }
        tag.put("simRates", rates);
        // P3.6-5: reaction channel metrics. Only present for a multi-channel
        // reaction; a legacy vessel sends no simChannels tag and the client keeps
        // the old reactor interface. The list is capped so the snapshot stays
        // bounded no matter how many channels a data pack declares.
        net.minecraft.nbt.ListTag channelsTag = new net.minecraft.nbt.ListTag();
        clearChannelSnapshot();
        int channelCount = 0;
        for (ReactionEngine.ChannelMetric metric : engine.channelMetrics())
        {
            if (channelCount++ >= SNAPSHOT_CHANNELS) break;
            net.minecraft.nbt.CompoundTag channel = new net.minecraft.nbt.CompoundTag();
            channel.putString("reaction", metric.reactionId());
            channel.putString("id", metric.channelId());
            channel.putString("name_en", metric.nameEn());
            channel.putString("name_zh", metric.nameZh());
            channel.putString("conditions",
                    describeChannelConditions(metric.reactionId(), metric.channelId()));
            channel.putDouble("rate", metric.rateMolPerTick());
            channel.putDouble("cumulative_mol", metric.cumulativeExtentMol());
            channel.putDouble("product_g", metric.cumulativeProductGrams());
            channel.putDouble("catalyst_activity", metric.catalystActivity());
            channelsTag.add(channel);
            // the server-side getters expose the same payload the client receives
            simChannelReactionIds.add(metric.reactionId());
            simChannelIds.add(metric.channelId());
            simChannelNamesEn.add(metric.nameEn());
            simChannelNamesZh.add(metric.nameZh());
            simChannelConditions.add(describeChannelConditions(metric.reactionId(), metric.channelId()));
            simChannelRates.add(metric.rateMolPerTick());
            simChannelCumulativeMol.add(metric.cumulativeExtentMol());
            simChannelProductGrams.add(metric.cumulativeProductGrams());
            simChannelCatalystActivity.add(metric.catalystActivity());
        }
        tag.put("simChannels", channelsTag);
        if (hasDosingFunnel())
        {
            net.minecraft.nbt.CompoundTag funnel = new net.minecraft.nbt.CompoundTag();
            funnel.putDouble("ml", dosingBuffer.getTotalVolume());
            funnel.putDouble("dose", manualDoseMlPerTick);
            funnel.putDouble("maxDose", maxDoseMlPerTick);
            funnel.putByte("mode", doseControlMode.id());
            funnel.putInt("signal", funnelSignal);
            funnel.putDouble("capacity", dosingBuffer.getCapacity());
            tag.put("simFunnel", funnel);
        }
        // thermometer configuration and live output for the reactor panel
        if (hasAttachment("thermometer"))
        {
            tag.putByte("thermoMode", thermoMode.id());
            tag.putDouble("thermoSetpoint", thermoSetpointC);
            tag.putDouble("thermoHysteresis", thermoHysteresisC);
            tag.putBoolean("thermoLatched", thermoLatched);
            tag.putInt("thermoOutput", thermometerOutput());
        }
        var jacket = adjacentJacket();
        if (jacket != null)
        {
            net.minecraft.nbt.CompoundTag coolant = new net.minecraft.nbt.CompoundTag();
            coolant.putDouble("temp", jacket.getCoolant().getTemperature());
            coolant.putDouble("flow", jacket.getCoolantFlowLPerS());
            coolant.putDouble("ml", jacket.getCoolant().getTotalVolume());
            tag.put("simCoolant", coolant);
        }
        return tag;
    }

    // ------------------------------------------------------- network node ----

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
        return NodeKind.VESSEL;
    }

    @Override
    public List<NetworkPort> getPorts()
    {
        // a closed valve isolates the vessel exactly like a sealed vessel: the
        // flow pass then has no open port to move liquid through
        boolean closed = container.isSealed() || (hasValve() && !valveOpen);
        return NetworkPorts.tubeFaces(level, worldPosition,
                closed ? SealState.SEALED : SealState.OPEN);
    }

    @Override
    public void onNetworkTick(ApparatusNetwork network)
    {
        // cached behavior list: resolving it through the registry allocated three
        // collections per vessel per tick
        for (var behavior : resolvedBehaviors())
        {
            try
            {
                behavior.onNetworkTick(this, network);
            }
            catch (RuntimeException e)
            {
                com.chemical.ChemicalMod.LOGGER.error(
                        "Network behavior '{}' threw at {}", behavior.id(), worldPosition, e);
            }
        }
    }

    private java.util.List<com.chemical.apparatus.network.behavior.NetworkNodeBehavior> resolvedBehaviors()
    {
        if (cachedBehaviors == null)
        {
            java.util.List<com.chemical.apparatus.network.behavior.NetworkNodeBehavior> list =
                    new ArrayList<>(4);
            for (String id : behaviorIds())
            {
                var behavior = com.chemical.apparatus.network.behavior.NetworkNodeBehaviorRegistry.get(id);
                if (behavior != null) list.add(behavior);
            }
            cachedBehaviors = list;
        }
        return cachedBehaviors;
    }

    @Override
    public List<String> behaviorIds()
    {
        List<String> ids = new ArrayList<>(getTypeOrPlaceholder().behaviors());
        // the vessel type's own flags (e.g. FILTERS on a filter flask) used to be
        // ignored: only attachment flags were mapped to behaviors
        ids.addAll(com.chemical.apparatus.network.behavior.NetworkNodeBehaviorRegistry
                .idsFromFlags(getTypeOrPlaceholder()));
        for (String attachment : attachments)
        {
            var type = com.chemical.apparatus.ApparatusRegistry.get(attachment);
            if (type.isPresent())
                ids.addAll(com.chemical.apparatus.network.behavior.NetworkNodeBehaviorRegistry.idsFromFlags(type.get()));
        }
        return new ArrayList<>(new java.util.LinkedHashSet<>(ids));
    }

    @Override
    public Map<String, String> getNodeState()
    {
        Map<String, String> state = new LinkedHashMap<>();
        state.put("apparatus", resolveApparatusId());
        state.put("temp", String.format("%.1f", container.getTemperature()));
        state.put("sealed", Boolean.toString(container.isSealed()));
        state.put("contents", Integer.toString(container.getContents().size()));
        state.put("attachments", Integer.toString(attachments.size()));
        state.put("seal", getPortSeal().name());
        return state;
    }

    @Override
    public com.chemical.container.IChemicalContainer flowContainer()
    {
        return container;
    }

    @Override
    public net.minecraft.world.InteractionResult configure(net.minecraft.world.level.Level level,
                                                          BlockPos pos,
                                                          net.minecraft.world.entity.player.Player player,
                                                          net.minecraft.world.InteractionHand hand)
    {
        if (level.isClientSide) return net.minecraft.world.InteractionResult.SUCCESS;
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer,
                    new net.minecraft.world.SimpleMenuProvider(
                            (id, inv, p) -> new com.chemical.menu.ReactorMenu(id, inv, pos),
                            net.minecraft.network.chat.Component.translatable("chemical.reactor.title")),
                    buf -> buf.writeBlockPos(pos));
        return net.minecraft.world.InteractionResult.CONSUME;
    }

    private com.chemical.blockentity.CoolingJacketBlockEntity adjacentJacket()
    {
        if (!neighbourCacheValid) refreshNeighbourCache();
        return cachedJacket;
    }

    public boolean isNetworkActive()
    {
        // P3.9: never force-load a chunk from the activity probe. The network
        // scheduler calls this before its own "network spans an unloaded chunk"
        // guard, and isHeatedByMachine()/hasHeatSource() read neighbouring block
        // states; Level.getBlockState would synchronously load the chunk and
        // silently defeat the PAUSED_UNLOADED rule (world-spawn dependent, since
        // the node iteration order depends on the network coordinates). An
        // unloaded vessel reports inactive until its chunk is loaded again; the
        // scheduler then re-evaluates the network.
        if (level != null && !level.isLoaded(worldPosition)) return false;
        return !container.isEmpty() || isHeatedByMachine() || hasHeatSource()
                || container.getTemperature() > ROOM_TEMPERATURE + 0.5;
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        // runs on both sides for every load / placement path, including blocks
        // created by /setblock, which never see setPlacedBy
        resolveApparatusId();
        if (level != null && !level.isClientSide)
            NetworkScheduler.invalidate(level, worldPosition);
        updatePortSeal();
        cachedBehaviors = null;
        neighbourCacheValid = false;
    }

    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
