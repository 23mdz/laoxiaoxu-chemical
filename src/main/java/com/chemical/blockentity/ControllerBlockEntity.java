package com.chemical.blockentity;

import com.chemical.core.save.SaveCategory;
import com.chemical.core.telemetry.PidController;
import com.chemical.core.telemetry.TrendRecorder;
import com.chemical.telemetry.TrendSource;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Locale;

/**
 * Process controller: one PID loop over a nearby device measurement (PV) with a
 * redstone/analogue output in 0..15 steps.
 *
 * <p><b>Sensor.</b> The controller scans a 5x5x5 box around itself for a vessel
 * or a continuous-process device and reads the selected {@link PvSource}
 * channel (vessel temperature by default; pressure, mass/volume or the process
 * temperature/level are selectable). A controller without a sensor trips the
 * fail-safe immediately: {@link #SAFE_OUTPUT_PERCENT} and a zero redstone
 * signal.</p>
 *
 * <p><b>Actuator.</b> The clamped PID output (percent) is quantised to the
 * analogue redstone signal 0..15, which is what the block returns from
 * {@link com.chemical.block.ControllerBlock#getSignal}. A heating mantle below
 * the sensor vessel in {@code REDSTONE_ANALOG} mode scales its configured wattage
 * with that signal, so the loop closes through real blocks.</p>
 *
 * <p><b>Simulation time.</b> The loop runs every
 * {@value #CONTROL_INTERVAL_TICKS} ticks and the PID step is the difference of
 * the controller's own simulation clock (0.05 s per tick), never wall-clock
 * time. The trend recorder samples at 1 Hz into 600 slots (10 min). Integration
 * anti-windup, output limits, derivative-on-measurement and bumpless
 * manual/auto transfer are implemented in {@link PidController}.</p>
 *
 * <p><b>Persistence.</b> Parameters, output limits, PV source and the integral
 * term are saved; the analogue signal and the trend history are transient
 * (trend is re-sampled after load, documented in the phase-3.8 document).</p>
 */
public class ControllerBlockEntity extends BlockEntity implements TrendSource
{
    /** Control loop period in ticks (1 Hz). */
    public static final int CONTROL_INTERVAL_TICKS = 20;
    /** Simulation seconds per server tick. */
    public static final double TICK_SECONDS = 0.05;
    /** Fallback output while the sensor is unusable (heater off). */
    public static final double SAFE_OUTPUT_PERCENT = 0.0;
    public static final double DEFAULT_SETPOINT_C = 50.0;
    public static final double MIN_SETPOINT_C = -50.0;
    public static final double MAX_SETPOINT_C = 1000.0;
    public static final double MAX_GAIN = 100.0;
    /** Sensor search radius (blocks); 2 = 5x5x5 box centred on the controller. */
    public static final int SENSOR_RADIUS = 2;
    /** Trend channels: PV, SP, OUT, ERROR, FAULT. */
    public static final int TREND_CHANNELS = 5;
    public static final int TREND_CAPACITY = 600;
    public static final double TREND_INTERVAL_SECONDS = 1.0;

    /** Which device measurement drives the loop. */
    public enum PvSource
    {
        VESSEL_TEMPERATURE(true, "chemical.controller.source.vessel_temperature"),
        VESSEL_PRESSURE(true, "chemical.controller.source.vessel_pressure"),
        VESSEL_MASS(true, "chemical.controller.source.vessel_mass"),
        PROCESS_TEMPERATURE(false, "chemical.controller.source.process_temperature"),
        PROCESS_LEVEL(false, "chemical.controller.source.process_level");

        private final boolean vessel;
        private final String labelKey;

        PvSource(boolean vessel, String labelKey)
        {
            this.vessel = vessel;
            this.labelKey = labelKey;
        }

        public boolean vessel()
        {
            return vessel;
        }

        public String labelKey()
        {
            return labelKey;
        }

        public byte id()
        {
            return (byte) ordinal();
        }

        public static PvSource byId(int id)
        {
            PvSource[] values = values();
            if (id <= 0) return values[0];
            if (id >= values.length) return values[values.length - 1];
            return values[id];
        }
    }

    // ------------------------------------------------------------ persisted ----
    private double setpointC = DEFAULT_SETPOINT_C;
    private double kp = PidController.DEFAULT_KP;
    private double ki = PidController.DEFAULT_KI;
    private double kd = PidController.DEFAULT_KD;
    private PidController.Mode mode = PidController.Mode.MANUAL;
    private double manualOutputPercent;
    private double safeOutputPercent = SAFE_OUTPUT_PERCENT;
    private double outputMinPercent = 0.0;
    private double outputMaxPercent = 100.0;
    private PvSource pvSource = PvSource.VESSEL_TEMPERATURE;

    // ------------------------------------------------------ loop state / GUI ----
    private double outputPercent;
    private double pvValue = Double.NaN;
    private double lastKnownPv = Double.NaN;
    private double integralTerm;
    private double errorValue;
    private int analogSignal;
    private boolean faulted;
    private String faultReason = "";
    private boolean sensorFound;
    private long controlSteps;
    private long trendSequence;

    private final PidController pid = new PidController();
    private final TrendRecorder trend =
            new TrendRecorder(TREND_CHANNELS, TREND_CAPACITY, TREND_INTERVAL_SECONDS);

    private long tickCounter;
    private double simulationSeconds;
    private double lastControlSeconds = Double.NaN;
    private BlockPos sensorPos;
    /** Signature of the last synced telemetry panel (sendBlockUpdated throttling). */
    private int lastPanelSignature = Integer.MIN_VALUE;

    public ControllerBlockEntity(BlockPos pos, BlockState state)
    {
        super(com.chemical.ChemicalRegistries.CONTROLLER_BLOCK_ENTITY.get(), pos, state);
        applyConfiguration();
    }

    // ------------------------------------------------------------- settings ----

    public double setpointC()
    {
        return setpointC;
    }

    public void setSetpointC(double celsius)
    {
        if (!Double.isFinite(celsius)) return;
        double next = Math.max(MIN_SETPOINT_C, Math.min(MAX_SETPOINT_C, celsius));
        if (Math.abs(next - setpointC) < 1e-9) return;
        setpointC = next;
        applyConfiguration();
        markForSync();
    }

    public double kp()
    {
        return kp;
    }

    public double ki()
    {
        return ki;
    }

    public double kd()
    {
        return kd;
    }

    public void setGains(double kp, double ki, double kd)
    {
        if (!Double.isFinite(kp) || !Double.isFinite(ki) || !Double.isFinite(kd)) return;
        this.kp = Math.max(0.0, Math.min(MAX_GAIN, kp));
        this.ki = Math.max(0.0, Math.min(MAX_GAIN, ki));
        this.kd = Math.max(0.0, Math.min(MAX_GAIN, kd));
        applyConfiguration();
        markForSync();
    }

    public PidController.Mode mode()
    {
        return mode;
    }

    /**
     * Manual/auto transfer. Manual takeover seeds the manual output with the
     * current automatic output; auto takeover preloads the integral so the first
     * automatic output equals the manual output (bumpless).
     */
    public void setMode(PidController.Mode next)
    {
        PidController.Mode target = next == null ? PidController.Mode.MANUAL : next;
        if (target == mode) return;
        if (target == PidController.Mode.MANUAL)
        {
            manualOutputPercent = clampPercent(outputPercent);
            mode = PidController.Mode.MANUAL;
            pid.setMode(PidController.Mode.MANUAL);
            pid.setManualOutput(manualOutputPercent);
        }
        else
        {
            mode = PidController.Mode.AUTO;
            pid.setMode(PidController.Mode.AUTO);
            pid.setManualOutput(manualOutputPercent);
            if (Double.isFinite(lastKnownPv)) pid.enterAuto(lastKnownPv);
        }
        markForSync();
    }

    public double manualOutputPercent()
    {
        return manualOutputPercent;
    }

    public void setManualOutputPercent(double percent)
    {
        if (!Double.isFinite(percent)) return;
        manualOutputPercent = clampPercent(percent);
        applyConfiguration();
        markForSync();
    }

    public double safeOutputPercent()
    {
        return safeOutputPercent;
    }

    public void setSafeOutputPercent(double percent)
    {
        if (!Double.isFinite(percent)) return;
        safeOutputPercent = clampPercent(percent);
        applyConfiguration();
        markForSync();
    }

    public double outputMinPercent()
    {
        return outputMinPercent;
    }

    public double outputMaxPercent()
    {
        return outputMaxPercent;
    }

    /** Output clamp; {@code min < max}, both finite and inside 0..100. */
    public void setOutputLimits(double min, double max)
    {
        if (!Double.isFinite(min) || !Double.isFinite(max)) return;
        double lo = clampPercent(Math.min(min, max));
        double hi = clampPercent(Math.max(min, max));
        if (hi - lo < 1e-6) return;
        outputMinPercent = lo;
        outputMaxPercent = hi;
        applyConfiguration();
        markForSync();
    }

    public PvSource pvSource()
    {
        return pvSource;
    }

    public void setPvSource(PvSource source)
    {
        PvSource next = source == null ? PvSource.VESSEL_TEMPERATURE : source;
        if (next == pvSource) return;
        pvSource = next;
        sensorPos = null;
        pvValue = Double.NaN;
        lastKnownPv = Double.NaN;
        trend.clear();
        trendSequence = 0;
        applyConfiguration();
        markForSync();
    }

    /** Cycles through the selectable PV sources (GUI button). */
    public PvSource cyclePvSource()
    {
        PvSource[] values = PvSource.values();
        setPvSource(values[(pvSource.ordinal() + 1) % values.length]);
        return pvSource;
    }

    // ------------------------------------------------------------- telemetry ----

    public double pvValue()
    {
        return Double.isFinite(pvValue) ? pvValue : lastKnownPv;
    }

    public double outputPercent()
    {
        return outputPercent;
    }

    public double errorValue()
    {
        return errorValue;
    }

    public double integralTerm()
    {
        return integralTerm;
    }

    /** Current analogue output, 0..15 (0 when unloaded/faulted). */
    public int analogSignal()
    {
        return analogSignal;
    }

    public boolean isFaulted()
    {
        return faulted;
    }

    public String faultReason()
    {
        return faultReason;
    }

    public boolean sensorFound()
    {
        return sensorFound;
    }

    @Nullable
    public BlockPos sensorPos()
    {
        return sensorPos;
    }

    public long controlSteps()
    {
        return controlSteps;
    }

    public long trendSequence()
    {
        return trendSequence;
    }

    public int trendSamples()
    {
        return trend.size();
    }

    public TrendRecorder trendRecorder()
    {
        return trend;
    }

    /** Clears the latched sensor fault (GUI button / command). */
    public void acknowledgeFault()
    {
        pid.acknowledgeFault();
        faulted = false;
        faultReason = "";
        markForSync();
    }

    // -------------------------------------------------------------- control ----

    public static void tick(Level level, BlockPos pos, BlockState state, ControllerBlockEntity be)
    {
        if (level.isClientSide) return;
        be.tickServer(level);
    }

    private void tickServer(Level level)
    {
        tickCounter++;
        simulationSeconds = tickCounter * TICK_SECONDS;
        if ((tickCounter - 1) % CONTROL_INTERVAL_TICKS != 0) return;
        controlStep(level);
    }

    /** One control step: resolve PV, run the PID, quantise the output, record. */
    private void controlStep(Level level)
    {
        double dt = Double.isFinite(lastControlSeconds)
                ? Math.max(TICK_SECONDS, Math.min(5.0, simulationSeconds - lastControlSeconds))
                : CONTROL_INTERVAL_TICKS * TICK_SECONDS;
        lastControlSeconds = simulationSeconds;

        sensorFound = resolveSensor(level);
        pvValue = sensorFound ? readPv() : Double.NaN;
        if (Double.isFinite(pvValue)) lastKnownPv = pvValue;

        applyConfiguration();
        pid.setMode(mode);
        pid.setManualOutput(manualOutputPercent);
        outputPercent = pid.update(pvValue, dt);
        faulted = pid.isFaulted();
        faultReason = pid.faultReason();
        integralTerm = pid.integralTerm();
        errorValue = Double.isFinite(pvValue) ? setpointC - pvValue : 0.0;
        controlSteps++;

        int nextSignal = toAnalogSignal(outputPercent);
        boolean signalChanged = nextSignal != analogSignal;
        analogSignal = nextSignal;

        recordTrend();
        if (signalChanged)
        {
            level.updateNeighborsAt(worldPosition, getBlockState().getBlock());
            com.chemical.block.ControllerBlock.setActive(level, worldPosition, getBlockState(),
                    nextSignal > 0);
        }
        syncPanelIfChanged();
    }

    private void recordTrend()
    {
        double pv = Double.isFinite(pvValue) ? pvValue : lastKnownPv;
        if (!Double.isFinite(pv)) pv = 0.0;
        double[] values =
        {
                pv,
                setpointC,
                outputPercent,
                errorValue,
                faulted ? 1.0 : 0.0
        };
        if (trend.sample(simulationSeconds, values)) trendSequence = trend.nextSequence();
    }

    /** Pushes the transient panel to clients only when a displayed value changed. */
    private void syncPanelIfChanged()
    {
        int signature = panelSignature();
        if (signature == lastPanelSignature) return;
        lastPanelSignature = signature;
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    private int panelSignature()
    {
        int hash = mode.ordinal();
        hash = 31 * hash + pvSource.ordinal();
        hash = 31 * hash + analogSignal;
        hash = 31 * hash + (faulted ? 1 : 0);
        hash = 31 * hash + Long.hashCode(Math.round(quantise(pvValue)));
        hash = 31 * hash + Long.hashCode(Math.round(quantise(setpointC)));
        hash = 31 * hash + Long.hashCode(Math.round(quantise(outputPercent)));
        hash = 31 * hash + Long.hashCode(Math.round(quantise(integralTerm)));
        hash = 31 * hash + (sensorFound ? 1 : 0);
        return hash;
    }

    private static double quantise(double value)
    {
        return Double.isFinite(value) ? Math.round(value * 100.0) / 100.0 : Double.NaN;
    }

    // ---------------------------------------------------------------- sensor ----

    /** Finds the nearest matching device within {@link #SENSOR_RADIUS}. */
    private boolean resolveSensor(Level level)
    {
        double bestDistance = Double.MAX_VALUE;
        BlockPos bestPosition = null;
        if (pvSource.vessel())
        {
            for (BlockPos candidate : BlockPos.betweenClosed(
                    worldPosition.offset(-SENSOR_RADIUS, -SENSOR_RADIUS, -SENSOR_RADIUS),
                    worldPosition.offset(SENSOR_RADIUS, SENSOR_RADIUS, SENSOR_RADIUS)))
            {
                if (!(level.getBlockEntity(candidate)
                        instanceof VesselBlockEntity vessel)) continue;
                double distance = candidate.distSqr(worldPosition);
                if (distance < bestDistance)
                {
                    bestDistance = distance;
                    bestPosition = vessel.getBlockPos();
                }
            }
        }
        else
        {
            for (BlockPos candidate : BlockPos.betweenClosed(
                    worldPosition.offset(-SENSOR_RADIUS, -SENSOR_RADIUS, -SENSOR_RADIUS),
                    worldPosition.offset(SENSOR_RADIUS, SENSOR_RADIUS, SENSOR_RADIUS)))
            {
                if (!(level.getBlockEntity(candidate)
                        instanceof ContinuousProcessBlockEntity process)) continue;
                double distance = candidate.distSqr(worldPosition);
                if (distance < bestDistance)
                {
                    bestDistance = distance;
                    bestPosition = process.getBlockPos();
                }
            }
        }
        sensorPos = bestPosition == null ? null : bestPosition.immutable();
        return bestPosition != null;
    }

    /** Reads the selected PV; returns NaN when the device vanished. */
    private double readPv()
    {
        if (level == null || sensorPos == null) return Double.NaN;
        BlockEntity be = level.getBlockEntity(sensorPos);
        if (be instanceof VesselBlockEntity vessel)
        {
            return switch (pvSource)
            {
                case VESSEL_TEMPERATURE -> vessel.getContainer().getTemperature();
                case VESSEL_PRESSURE -> vessel.getContainer().getPressureBoostKpa();
                case VESSEL_MASS ->
                {
                    double mass = 0.0;
                    for (double grams : vessel.getContainer().getContents().values()) mass += grams;
                    yield mass;
                }
                default -> Double.NaN;
            };
        }
        if (be instanceof ContinuousProcessBlockEntity process)
        {
            return switch (pvSource)
            {
                case PROCESS_TEMPERATURE -> process.getContainer().getTemperature();
                case PROCESS_LEVEL -> process.liquidLevelPercent();
                default -> Double.NaN;
            };
        }
        return Double.NaN;
    }

    /** Plausibility window of the selected PV (out of range = sensor fault). */
    private double sensorMin()
    {
        return switch (pvSource)
        {
            case VESSEL_TEMPERATURE, PROCESS_TEMPERATURE -> -50.0;
            case VESSEL_PRESSURE -> 0.0;
            case VESSEL_MASS -> 0.0;
            case PROCESS_LEVEL -> 0.0;
        };
    }

    private double sensorMax()
    {
        return switch (pvSource)
        {
            case VESSEL_TEMPERATURE, PROCESS_TEMPERATURE -> 1500.0;
            case VESSEL_PRESSURE -> 100_000.0;
            case VESSEL_MASS -> 1.0e9;
            case PROCESS_LEVEL -> 100.0;
        };
    }

    // -------------------------------------------------------------- helpers ----

    /** Applies the persisted configuration to the PID instance. */
    private void applyConfiguration()
    {
        pid.setSetpoint(setpointC);
        pid.setGains(kp, ki, kd);
        pid.setOutputLimits(outputMinPercent, outputMaxPercent);
        pid.setSensorRange(sensorMin(), sensorMax());
        pid.setSafeOutput(safeOutputPercent);
        pid.setManualOutput(manualOutputPercent);
    }

    private static double clampPercent(double value)
    {
        if (!Double.isFinite(value)) return 0.0;
        return Math.max(0.0, Math.min(100.0, value));
    }

    private int toAnalogSignal(double percent)
    {
        int signal = (int) Math.round(clampPercent(percent) * 15.0 / 100.0);
        return Math.max(0, Math.min(15, signal));
    }

    private void markForSync()
    {
        setChanged();
        if (level != null && !level.isClientSide)
        {
            lastPanelSignature = panelSignature();
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        }
    }

    // ------------------------------------------------------------ trend API ----

    @Override
    public String sourceId()
    {
        return "controller";
    }

    @Override
    public int channelCount()
    {
        return TREND_CHANNELS;
    }

    @Override
    public String channelKey(int channel)
    {
        return switch (channel)
        {
            case 0 -> "pv";
            case 1 -> "sp";
            case 2 -> "out";
            case 3 -> "error";
            default -> "fault";
        };
    }

    @Override
    public String channelLabelKey(int channel)
    {
        return "chemical.controller.channel." + channelKey(channel);
    }

    @Override
    public boolean sample(double[] out)
    {
        out[0] = Double.isFinite(pvValue) ? pvValue : lastKnownPv;
        out[1] = setpointC;
        out[2] = outputPercent;
        out[3] = errorValue;
        out[4] = faulted ? 1.0 : 0.0;
        return true;
    }

    @Override
    public TrendRecorder history()
    {
        return trend;
    }

    // ------------------------------------------------------------ persistence ----

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        if ((level == null || !level.isClientSide) && !BlockEntitySave.isUpdateTag(tag))
            BlockEntitySave.migrate(SaveCategory.CONTROLLER, tag);
        if (tag.contains("setpointC")) setpointC = clamp(tag.getDouble("setpointC"),
                MIN_SETPOINT_C, MAX_SETPOINT_C);
        if (tag.contains("kp")) kp = clamp(tag.getDouble("kp"), 0.0, MAX_GAIN);
        if (tag.contains("ki")) ki = clamp(tag.getDouble("ki"), 0.0, MAX_GAIN);
        if (tag.contains("kd")) kd = clamp(tag.getDouble("kd"), 0.0, MAX_GAIN);
        if (tag.contains("mode")) mode = PidController.Mode.byId(tag.getByte("mode"));
        if (tag.contains("manualOutputPercent"))
            manualOutputPercent = clampPercent(tag.getDouble("manualOutputPercent"));
        if (tag.contains("safeOutputPercent"))
            safeOutputPercent = clampPercent(tag.getDouble("safeOutputPercent"));
        if (tag.contains("outputMinPercent"))
            outputMinPercent = clampPercent(tag.getDouble("outputMinPercent"));
        if (tag.contains("outputMaxPercent"))
            outputMaxPercent = clampPercent(tag.getDouble("outputMaxPercent"));
        if (outputMaxPercent <= outputMinPercent)
        {
            outputMinPercent = 0.0;
            outputMaxPercent = 100.0;
        }
        if (tag.contains("pvSource")) pvSource = PvSource.byId(tag.getByte("pvSource"));
        if (tag.contains("integralTerm"))
            pid.setIntegralTerm(tag.getDouble("integralTerm"));
        if (tag.contains("controlSteps")) controlSteps = Math.max(0L, tag.getLong("controlSteps"));
        // transient panel values arrive through the update tag; a save file never
        // contains them, so a reload starts with an empty (but valid) display
        if (tag.contains("pvValue")) pvValue = tag.getDouble("pvValue");
        if (tag.contains("outputPercent")) outputPercent = tag.getDouble("outputPercent");
        if (tag.contains("analogSignal"))
            analogSignal = Math.max(0, Math.min(15, tag.getInt("analogSignal")));
        if (tag.contains("faulted")) faulted = tag.getBoolean("faulted");
        if (tag.contains("faultReason")) faultReason = tag.getString("faultReason");
        if (tag.contains("sensorFound")) sensorFound = tag.getBoolean("sensorFound");
        applyConfiguration();
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.putDouble("setpointC", setpointC);
        tag.putDouble("kp", kp);
        tag.putDouble("ki", ki);
        tag.putDouble("kd", kd);
        tag.putByte("mode", mode.id());
        tag.putDouble("manualOutputPercent", manualOutputPercent);
        tag.putDouble("safeOutputPercent", safeOutputPercent);
        tag.putDouble("outputMinPercent", outputMinPercent);
        tag.putDouble("outputMaxPercent", outputMaxPercent);
        tag.putByte("pvSource", pvSource.id());
        tag.putDouble("integralTerm", pid.integralTerm());
        tag.putLong("controlSteps", controlSteps);
        BlockEntitySave.stamp(SaveCategory.CONTROLLER, tag);
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        BlockEntitySave.markUpdateTag(tag);
        tag.putDouble("setpointC", setpointC);
        tag.putDouble("kp", kp);
        tag.putDouble("ki", ki);
        tag.putDouble("kd", kd);
        tag.putByte("mode", mode.id());
        tag.putDouble("manualOutputPercent", manualOutputPercent);
        tag.putDouble("safeOutputPercent", safeOutputPercent);
        tag.putDouble("outputMinPercent", outputMinPercent);
        tag.putDouble("outputMaxPercent", outputMaxPercent);
        tag.putByte("pvSource", pvSource.id());
        tag.putDouble("integralTerm", integralTerm());
        tag.putLong("controlSteps", controlSteps);
        tag.putDouble("pvValue", pvValue());
        tag.putDouble("outputPercent", outputPercent);
        tag.putInt("analogSignal", analogSignal);
        tag.putBoolean("faulted", faulted);
        tag.putString("faultReason", faultReason);
        tag.putBoolean("sensorFound", sensorFound);
        return tag;
    }

    @Nullable
    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    private static double clamp(double value, double min, double max)
    {
        if (!Double.isFinite(value)) return min;
        return Math.max(min, Math.min(max, value));
    }

    /** Debug/diagnostic single line (no localization; used by tests and logs). */
    public String statusLine()
    {
        return String.format(Locale.ROOT,
                "mode=%s pv=%s sp=%.1f out=%.1f%% signal=%d fault=%s sensor=%s",
                mode, Double.isFinite(pvValue) ? String.format(Locale.ROOT, "%.2f", pvValue) : "?",
                setpointC, outputPercent, analogSignal, faulted ? faultReason : "ok",
                sensorFound ? sensorPos : "none");
    }
}
