package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import com.chemical.block.PumpBlock;
import com.chemical.container.IChemicalContainer;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkAlarm;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NetworkPort;
import com.chemical.apparatus.network.NetworkPorts;
import com.chemical.apparatus.network.NetworkScheduler;
import com.chemical.apparatus.network.NodeKind;
import com.chemical.core.save.SaveCategory;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Pump block entity: an internal 2 L tank. EXTRACT mode pulls liquids/gases
 * from the vessel it faces and pushes them through the pipe network into any
 * INSERT-mode pump on the same network.
 *
 * <p>The tank is deliberately larger than one water bucket (1 L) and the
 * automatic priming from an adjacent water block stops at
 * {@link #PRIME_RESERVE_ML}, so a water bucket always fits into the free space
 * instead of failing with "tank full" on a pump that has only just started
 * priming itself.</p>
 */
public class PumpBlockEntity extends BlockEntity implements NetworkNode,
        com.chemical.apparatus.IApparatusConfigurable
{
    /** Default pump speed when no machine below sets one. */
    public static final int DEFAULT_RPM = 300;
    /** Flow budget at {@link #DEFAULT_RPM}, in mL per network tick. */
    public static final double BASE_ML_PER_TICK = 50.0;
    /** Tank volume in millilitres; two water buckets fit. */
    public static final int TANK_CAPACITY_ML = 2000;
    /** Volume of one vanilla water bucket, in millilitres. */
    public static final double BUCKET_ML = 1000.0;
    /** Self-priming stops here, always leaving room for a whole bucket. */
    public static final double PRIME_RESERVE_ML = 1000.0;
    /** Water intake from an adjacent water block per tick. */
    public static final double PRIME_ML_PER_TICK = 20.0;
    /** Speed scale of the redstone-controlled pump (full setting). */
    private static final int FULL_SCALE_RPM = 1200;

    private final com.chemical.container.WaterTank tank =
            new com.chemical.container.WaterTank(TANK_CAPACITY_ML);
    private int tickCounter;
    /** Speed used when no machine below provides one (NBT persisted). */
    private int speedRpm = DEFAULT_RPM;
    /** How the redstone signal modulates the configured speed (P2-E). */
    private MachineSettingsBlockEntity.ControlMode controlMode = MachineSettingsBlockEntity.ControlMode.MANUAL;
    /** Strongest neighbour signal 0..15 (transient, update-tag only). */
    private int redstoneSignal;
    /** P2.7: the containing network reported a failure status (synced to clients). */
    private boolean alarmActive;
    /** Last snapshot pushed to clients (dashboard sync). */
    private int lastSyncSignature;
    /**
     * Transient (never persisted): the P3.3 flowsheet scheduler transports this
     * pump's tank, so the legacy periodic vessel transfer and self-priming are
     * switched off to avoid moving the same material twice.
     */
    private boolean flowsheetCommit;

    public PumpBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.PUMP_BLOCK_ENTITY.get(), pos, state);
    }

    /** True while the P3.3 flowsheet owns this pump's hydraulic transport. */
    public boolean isFlowsheetCommit()
    {
        return flowsheetCommit;
    }

    /** Called by {@code FlowsheetScheduler} when a network is committed / released. */
    public void setFlowsheetCommit(boolean commit)
    {
        flowsheetCommit = commit;
    }

    public IChemicalContainer getTank()
    {
        return tank;
    }

    /** Tank NBT for the dropped pump item (the water inside is not lost). */
    public CompoundTag saveTank()
    {
        return tank.serializeNBT();
    }

    public void loadFromItem(CompoundTag tag)
    {
        if (tag != null)
        {
            tank.deserializeNBT(tag);
            if (tank.getCapacity() != TANK_CAPACITY_ML) tank.setCapacity(TANK_CAPACITY_ML);
        }
    }

    /**
     * Fills the tank from one water bucket: exactly 1000 mL when the tank is
     * empty. Returns false when less than 999 mL are free, so the caller can
     * keep the bucket instead of wasting it.
     */
    public boolean fillFromWaterBucket()
    {
        if (tank.getFreeVolume() < BUCKET_ML - 1.0) return false;
        tank.insert("water", BUCKET_ML);
        setChanged();
        return true;
    }

    /** Speed in RPM (state screen slider). */
    public int getSpeedRpm()
    {
        return speedRpm;
    }

    /**
     * True when the block is in EXTRACT mode. Safe against a stale block state
     * (a replaced block still referenced by a cached network): unknown means
     * EXTRACT, which is the placement default.
     */
    public boolean isExtractMode()
    {
        if (level == null) return true;
        BlockState state = getBlockState();
        return !(state.getBlock() instanceof PumpBlock) || state.getValue(PumpBlock.EXTRACT);
    }

    public void setSpeedRpm(int rpm)
    {
        int clamped = Math.max(0, Math.min(1200, rpm));
        if (clamped == speedRpm) return;
        speedRpm = clamped;
        setChanged();
    }

    // ---------------------------------------------------- redstone control ----

    public MachineSettingsBlockEntity.ControlMode getControlMode()
    {
        return controlMode;
    }

    public void setControlMode(MachineSettingsBlockEntity.ControlMode mode)
    {
        MachineSettingsBlockEntity.ControlMode next =
                mode == null ? MachineSettingsBlockEntity.ControlMode.MANUAL : mode;
        if (next == controlMode) return;
        controlMode = next;
        setChanged();
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    /** Last sampled neighbour signal 0..15 (transient; 0 on the client until synced). */
    public int getRedstoneSignal()
    {
        return redstoneSignal;
    }

    /** Applies the sampled signal; only a change pushes a block update to clients. */
    public void setRedstoneSignal(int signal)
    {
        int clamped = Math.max(0, Math.min(15, signal));
        if (clamped == redstoneSignal) return;
        redstoneSignal = clamped;
        // transient: not persisted, but the dashboard shows the live level
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    /** P2.7: true while the containing network reports a failure status. */
    public boolean isAlarmActive()
    {
        return alarmActive;
    }

    /**
     * P2.7: sets the network alarm flag. Persisted and pushed to clients so the
     * renderer can stop the gears; only a change marks and syncs the block.
     */
    public void setAlarmActive(boolean active)
    {
        if (active == alarmActive) return;
        alarmActive = active;
        setChanged();
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    /**
     * Speed after the redstone mode modulation: ANALOG scales the configured
     * RPM by signal / 15, SWITCH runs at the full RPM while the signal is
     * non-zero, MANUAL ignores the signal (full scale 1200 RPM).
     */
    public int effectiveSpeedRpm()
    {
        int value = switch (controlMode)
        {
            case REDSTONE_ANALOG -> (int) Math.round(speedRpm * (redstoneSignal / 15.0));
            case REDSTONE_SWITCH -> redstoneSignal > 0 ? speedRpm : 0;
            case MANUAL -> speedRpm;
        };
        return Math.max(0, Math.min(FULL_SCALE_RPM, value));
    }

    /** Liquid budget for the network flow pass, scaled by the effective RPM. */
    public double transferBudgetMl()
    {
        return Math.min(400.0, BASE_ML_PER_TICK * effectiveSpeedRpm() / (double) DEFAULT_RPM);
    }

    /**
     * The level the pump/pipe hysteresis is measured against: the working litre,
     * not the whole 2 L tank. The second litre is reserve for water buckets, so
     * the flow rule behaves exactly as it did with the old 1 L tank.
     */
    public double workingVolumeMl()
    {
        return PRIME_RESERVE_ML;
    }

    public static void tick(Level level, BlockPos pos, BlockState state, PumpBlockEntity pump)
    {
        if (level.isClientSide) return;
        pump.tickCounter++;
        // redstone control: sample once, the flow pass reads effectiveSpeedRpm()
        pump.setRedstoneSignal(level.getBestNeighborSignal(pos));
        // V10.7: audible pump cadence (5 s) while the effective speed is non-zero
        if (pump.tickCounter % 100 == 0 && pump.effectiveSpeedRpm() > 0)
            level.playSound(null, pos, ChemicalRegistries.PUMP_RUNNING.get(),
                    net.minecraft.sounds.SoundSource.BLOCKS, 0.6f, 1.0f);
        if (!pump.flowsheetCommit)
        {
            pump.selfPrime(level);
            if (pump.tickCounter % 10 == 0)
                pump.transferToVessels(level, pos, state);
        }
        if (pump.tickCounter % 20 == 0)
        {
            // P2.7: sample the network alarm once per second; a pump without a
            // network (or in a clean network) is not alarming
            pump.updateNetworkAlarm(level, pos);
            // keep an open dashboard live (the tank used to freeze at the value
            // it had when the screen was opened)
            int signature = pump.stateSignature();
            if (signature != pump.lastSyncSignature)
            {
                pump.lastSyncSignature = signature;
                level.sendBlockUpdated(pos, pump.getBlockState(), pump.getBlockState(), 3);
            }
        }
    }

    /**
     * P2.7: samples the alarm state of the containing network and syncs it to
     * the clients so the renderer can stop the gears. Runs every 20 ticks from
     * the server ticker; {@link NetworkAlarm#isAlarm} yields false for a null
     * network, so an unconnected pump never alarms on its own.
     */
    private void updateNetworkAlarm(Level level, BlockPos pos)
    {
        ApparatusNetwork network = NetworkScheduler.networkAt(level, pos);
        boolean alarm = NetworkAlarm.isAlarm(network);
        if (alarm == alarmActive) return;
        setAlarmActive(alarm);
        // the dashboard sync below runs in the same tick: skip its duplicate
        lastSyncSignature = stateSignature();
    }

    private int stateSignature()
    {
        return (int) Math.round(tank.getMass("water") * 10.0)
                ^ (speedRpm << 8)
                ^ (isExtractMode() ? 0x4000 : 0)
                ^ (controlMode.ordinal() << 16)
                ^ (redstoneSignal << 20)
                ^ (alarmActive ? 0x01000000 : 0);
    }

    private void transferToVessels(Level level, BlockPos pos, BlockState state)
    {
        boolean extract = state.getValue(PumpBlock.EXTRACT);
        double budget = transferBudgetMl() * 10.0;
        for (Direction dir : Direction.values())
        {
            if (budget <= 1e-9) break;
            var pos2 = pos.relative(dir);
            if (!(level.getBlockEntity(pos2) instanceof VesselBlockEntity vessel)) continue;
            IChemicalContainer v = vessel.getContainer();
            double moved = extract
                    ? moveLimited(v, tank, budget)
                    : moveLimited(tank, v, budget);
            if (moved > 1e-9)
            {
                budget -= moved;
                vessel.setChanged();
                setChanged();
            }
        }
    }

    /**
     * Water-only self-priming: standing next to a water block slowly fills the
     * tank up to {@link #PRIME_RESERVE_ML}, leaving a whole bucket of free space.
     */
    private void selfPrime(Level level)
    {
        double mass = tank.getMass("water");
        if (mass >= PRIME_RESERVE_ML) return;
        for (Direction dir : Direction.values())
        {
            var fluid = level.getBlockState(worldPosition.relative(dir)).getFluidState();
            if (!fluid.is(net.minecraft.tags.FluidTags.WATER)) continue;
            double wanted = Math.min(PRIME_ML_PER_TICK, PRIME_RESERVE_ML - mass);
            double leftover = tank.insert("water", wanted);
            if (leftover < wanted - 1e-9) setChanged();
            return;
        }
    }

    /** Moves any substance up to {@code maxGrams}, mass conserving. */
    private static double moveLimited(IChemicalContainer from, IChemicalContainer to, double maxGrams)
    {
        double moved = 0;
        for (String id : new ArrayList<>(from.getContents().keySet()))
        {
            if (moved >= maxGrams) break;
            double budget = Math.min(maxGrams - moved, from.getMass(id));
            if (budget <= 1e-9) continue;
            double taken = from.extract(id, budget);
            double leftover = to.insert(id, taken);
            if (leftover > 1e-9) from.insert(id, leftover);
            moved += taken - leftover;
        }
        return moved;
    }

    @Override
    public net.minecraft.world.InteractionResult configure(net.minecraft.world.level.Level level,
                                                          BlockPos pos,
                                                          net.minecraft.world.entity.player.Player player,
                                                          net.minecraft.world.InteractionHand hand)
    {
        if (level.isClientSide) return net.minecraft.world.InteractionResult.SUCCESS;
        level.sendBlockUpdated(pos, getBlockState(), getBlockState(), 3);
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer,
                    new net.minecraft.world.SimpleMenuProvider(
                            (id, inv, p) -> new com.chemical.menu.StatusMenu(id, inv, pos),
                            net.minecraft.network.chat.Component.translatable("chemical.status.title")),
                    buf -> buf.writeBlockPos(pos));
        return net.minecraft.world.InteractionResult.CONSUME;
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        BlockEntitySave.markUpdateTag(tag);
        tag.put("tank", tank.serializeNBT());
        tag.putInt("speed_rpm", speedRpm);
        tag.putByte("control_mode", controlMode.id());
        tag.putInt("redstone_signal", redstoneSignal);
        tag.putBoolean("alarm_active", alarmActive);
        return tag;
    }

    @Override
    public net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket.create(this);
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
        return NodeKind.PUMP.label();
    }

    @Override
    public NodeKind kind()
    {
        return NodeKind.PUMP;
    }

    @Override
    public List<NetworkPort> getPorts()
    {
        return NetworkPorts.tubeFaces(level, worldPosition);
    }

    @Override
    public Map<String, String> getNodeState()
    {
        Map<String, String> state = new LinkedHashMap<>();
        state.put("tank", tank.getContents().isEmpty() ? "empty" : tank.getContents().toString());
        state.put("extract", Boolean.toString(isExtractMode()));
        return state;
    }

    @Override
    public com.chemical.container.IChemicalContainer flowContainer()
    {
        return tank;
    }

    @Override
    public boolean isNetworkActive()
    {
        return !tank.isEmpty() || isExtractMode();
    }

    @Override
    public void onLoad()
    {
        super.onLoad();
        if (level != null && !level.isClientSide)
            NetworkScheduler.invalidate(level, worldPosition);
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        if ((level == null || !level.isClientSide) && !BlockEntitySave.isUpdateTag(tag))
            BlockEntitySave.migrate(SaveCategory.PUMP, tag);
        if (tag.contains("tank"))
        {
            tank.deserializeNBT(tag.getCompound("tank"));
            // migrate pumps saved with the old 1 L tank: without the second litre
            // the self-priming would fill the tank and block every water bucket
            if (tank.getCapacity() != TANK_CAPACITY_ML) tank.setCapacity(TANK_CAPACITY_ML);
        }
        if (tag.contains("speed_rpm"))
            speedRpm = Math.max(0, Math.min(1200, tag.getInt("speed_rpm")));
        if (tag.contains("control_mode"))
            controlMode = MachineSettingsBlockEntity.ControlMode.byId(tag.getByte("control_mode"));
        // update-tag only (never persisted): live dashboard signal
        if (tag.contains("redstone_signal"))
            redstoneSignal = Math.max(0, Math.min(15, tag.getInt("redstone_signal")));
        // P2.7: persisted so a loaded chunk keeps the alarm state until the next
        // 20-tick network sample; also carried by the update tag to the client
        if (tag.contains("alarm_active"))
            alarmActive = tag.getBoolean("alarm_active");
        lastSyncSignature = stateSignature();
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.put("tank", tank.serializeNBT());
        tag.putInt("speed_rpm", speedRpm);
        tag.putByte("control_mode", controlMode.id());
        tag.putBoolean("alarm_active", alarmActive);
        BlockEntitySave.stamp(SaveCategory.PUMP, tag);
    }
}
