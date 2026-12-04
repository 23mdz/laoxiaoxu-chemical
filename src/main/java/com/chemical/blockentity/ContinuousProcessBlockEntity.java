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
    /** The five continuous devices. */
    public enum Kind
    {
        CSTR("cstr_reactor", 4_000),
        FLASH("flash_drum", 2_000),
        HEAT_EXCHANGER("heat_exchanger", 1_000),
        TANK("process_tank", 10_000),
        HEATER("process_heater", 1_000);

        private final String blockId;
        private final int capacityMl;

        Kind(String blockId, int capacityMl)
        {
            this.blockId = blockId;
            this.capacityMl = capacityMl;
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

    private static final String TAG_SETTINGS = "settings";
    private static final String TAG_CONTAINER = "container";

    private final Kind kind;
    private final SimpleChemicalContainer container;
    private final Map<String, Double> settings = new LinkedHashMap<>();
    private final Map<String, String> metrics = new LinkedHashMap<>();
    private final List<String> diagnostics = new ArrayList<>();
    private String status = "idle";
    private int tickCounter;
    private int lastSyncSignature;

    public ContinuousProcessBlockEntity(BlockPos pos, BlockState state, Kind kind)
    {
        super(ChemicalRegistries.CONTINUOUS_PROCESS_BLOCK_ENTITY.get(), pos, state);
        this.kind = kind;
        this.container = new SimpleChemicalContainer(kind.capacityMl());
        applyDefaults(kind);
    }

    /** Block-entity-type supplier: the kind is carried by the block. */
    public ContinuousProcessBlockEntity(BlockPos pos, BlockState state)
    {
        this(pos, state, state.getBlock() instanceof ContinuousProcessBlock block
                ? block.kind() : Kind.TANK);
    }

    private void applyDefaults(Kind kind)
    {
        settings.put(TEMPERATURE_C, switch (kind)
        {
            case CSTR -> 80.0;
            case FLASH -> 70.0;
            default -> 25.0;
        });
        settings.put(PRESSURE_PA, kind == Kind.FLASH ? 45_000.0 : 101_325.0);
        settings.put(HEAT_DUTY_W, kind == Kind.HEATER ? 5_000.0 : 0.0);
        settings.put(UA_W_PER_K, kind == Kind.HEAT_EXCHANGER ? 200.0 : 0.0);
        settings.put(COOLANT_C, 20.0);
        settings.put(COOLANT_FLOW_LPS, kind == Kind.HEAT_EXCHANGER ? 0.5 : 0.0);
        settings.put(CONTROLLER_MAX_W, kind == Kind.CSTR ? 50_000.0 : 0.0);
    }

    // ------------------------------------------------------------- access ----

    public Kind deviceKind()
    {
        return kind;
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

    public double targetTemperatureC()
    {
        return setting(TEMPERATURE_C);
    }

    public void setTargetTemperatureC(double celsius)
    {
        setSetting(TEMPERATURE_C, Math.max(0.0, Math.min(400.0, celsius)));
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
        return List.copyOf(diagnostics);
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
        return tag;
    }

    public void loadProcessData(CompoundTag tag)
    {
        if (tag == null) return;
        if (tag.contains(TAG_CONTAINER)) container.deserializeNBT(tag.getCompound(TAG_CONTAINER));
        if (tag.contains(TAG_SETTINGS))
        {
            CompoundTag settingTag = tag.getCompound(TAG_SETTINGS);
            for (String key : settingTag.getAllKeys())
                if (Double.isFinite(settingTag.getDouble(key))) settings.put(key, settingTag.getDouble(key));
        }
        if (tag.contains("status")) status = tag.getString("status");
        readPanel(tag);
        setChanged();
    }

    public static void tick(Level level, BlockPos pos, BlockState state, ContinuousProcessBlockEntity be)
    {
        if (level.isClientSide) return;
        be.tickCounter++;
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
            boolean connects = neighbour.getBlock() instanceof PipeBlock
                    || neighbour.getBlock() instanceof PumpBlock
                    || neighbour.getBlock() instanceof VesselBlock
                    || neighbour.getBlock() instanceof CoolingJacketBlock
                    || neighbour.getBlock() instanceof ContinuousProcessBlock;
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
        if (tag.contains(TAG_CONTAINER)) container.deserializeNBT(tag.getCompound(TAG_CONTAINER));
        if (tag.contains(TAG_SETTINGS))
        {
            CompoundTag settingTag = tag.getCompound(TAG_SETTINGS);
            for (String key : settingTag.getAllKeys())
                if (Double.isFinite(settingTag.getDouble(key))) settings.put(key, settingTag.getDouble(key));
        }
        if (tag.contains("status")) status = tag.getString("status");
        // the update tag (and only the update tag) carries the transient panel;
        // a save-game tag never does, so a client receives the live metrics and
        // diagnostics here while the disk format stays clean
        readPanel(tag);
    }

    /** Restores the transient display panel (metrics/diagnostics) from a tag. */
    private void readPanel(CompoundTag tag)
    {
        metrics.clear();
        if (tag.contains("metrics"))
        {
            CompoundTag metricTag = tag.getCompound("metrics");
            for (String key : metricTag.getAllKeys()) metrics.put(key, metricTag.getString(key));
        }
        diagnostics.clear();
        if (tag.contains("diagnostics"))
        {
            ListTag lines = tag.getList("diagnostics", CompoundTag.TAG_COMPOUND);
            for (int index = 0; index < lines.size(); index++)
            {
                CompoundTag entry = lines.getCompound(index);
                String line = entry.getString("line");
                if (!line.isEmpty()) diagnostics.add(line);
            }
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
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        tag.putInt("kind", kind.ordinal());
        tag.putString("status", status);
        CompoundTag settingTag = new CompoundTag();
        for (Map.Entry<String, Double> entry : settings.entrySet())
            settingTag.putDouble(entry.getKey(), entry.getValue());
        tag.put(TAG_SETTINGS, settingTag);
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
