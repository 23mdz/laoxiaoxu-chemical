package com.chemical.blockentity;

import com.chemical.block.MagneticStirrerBlock;
import com.chemical.core.save.SaveCategory;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;
import java.util.Optional;

/**
 * Settings of the bench machines below a vessel: the heating mantle only
 * carries a target temperature, the magnetic stirring hotplate carries a
 * target temperature and a stirring speed.
 *
 * <p>The vessel above reads these values every tick, so changing a slider in
 * the machine screen immediately changes the heating / stirring behaviour.</p>
 *
 * <p>Redstone control (P2-E): in {@link ControlMode#REDSTONE_ANALOG} the
 * configured power / RPM is scaled by the strongest neighbour signal
 * (0..15), in {@link ControlMode#REDSTONE_SWITCH} the machine runs at its full
 * setting while the signal is non-zero. The signal itself is transient: it is
 * pushed to clients through the block entity update tag but never written to
 * the save file (a machine must not wake up "hot" after a world reload).</p>
 */
public class MachineSettingsBlockEntity extends BlockEntity
        implements com.chemical.apparatus.IApparatusConfigurable
{
    public static final double MIN_TEMPERATURE = 20.0;
    public static final double MAX_TEMPERATURE = 400.0;
    public static final int MIN_RPM = 0;
    public static final int MAX_RPM = 1200;

    /** How the machine setting is modulated by the neighbouring redstone signal. */
    public enum ControlMode
    {
        /** Always run at the configured value (legacy behaviour). */
        MANUAL,
        /** Run at {@code signal / 15} of the configured value. */
        REDSTONE_ANALOG,
        /** Run at the full configured value while {@code signal > 0}, else stand by. */
        REDSTONE_SWITCH;

        /** Clamping lookup for NBT / network values (negative and large ids clamp). */
        public static ControlMode byId(int id)
        {
            ControlMode[] values = values();
            if (id <= 0) return MANUAL;
            if (id >= values.length) return values[values.length - 1];
            return values[id];
        }

        public byte id()
        {
            return (byte) ordinal();
        }
    }

    /** Target vessel temperature in C. */
    private double targetTemperature = 250.0;
    /** Stirring speed in RPM; 0 = standby. */
    private int rpm = 0;
    /** Explicit heater power in W; 0 = legacy target-temperature controller. */
    private int powerWatts = 0;
    /** Redstone control mode (persisted). */
    private ControlMode controlMode = ControlMode.MANUAL;
    /** Strongest neighbour signal 0..15 (transient, update-tag only). */
    private int redstoneSignal;

    public MachineSettingsBlockEntity(BlockPos pos, BlockState state)
    {
        super(com.chemical.ChemicalRegistries.MACHINE_SETTINGS_BLOCK_ENTITY.get(), pos, state);
        if (state.getBlock() instanceof MagneticStirrerBlock)
        {
            targetTemperature = 120.0;
            rpm = 300;
        }
    }

    // ----------------------------------------------------------- settings ----

    public double getTargetTemperature()
    {
        return targetTemperature;
    }

    public void setTargetTemperature(double celsius)
    {
        if (!Double.isFinite(celsius)) return;
        double clamped = Math.max(MIN_TEMPERATURE, Math.min(MAX_TEMPERATURE, celsius));
        if (Math.abs(clamped - targetTemperature) < 1e-6) return;
        targetTemperature = clamped;
        commit();
    }

    public int getRpm()
    {
        return rpm;
    }

    public void setRpm(int value)
    {
        int clamped = Math.max(MIN_RPM, Math.min(MAX_RPM, value));
        if (clamped == rpm) return;
        rpm = clamped;
        commit();
    }

    /** True when this machine's configured setting heats (temperature above ambient). */
    public boolean isHeating()
    {
        return targetTemperature > MIN_TEMPERATURE + 1.0;
    }

    public boolean isStirring()
    {
        return rpm > 0;
    }

    /** Explicit heater power in W (0 = legacy target-temperature mode). */
    public int getPowerWatts()
    {
        return powerWatts;
    }

    public void setPowerWatts(int watts)
    {
        int clamped = Math.max(0, Math.min(2000, watts));
        if (clamped == powerWatts) return;
        powerWatts = clamped;
        commit();
    }

    // ---------------------------------------------------- redstone control ----

    public ControlMode getControlMode()
    {
        return controlMode;
    }

    public void setControlMode(ControlMode mode)
    {
        ControlMode next = mode == null ? ControlMode.MANUAL : mode;
        if (next == controlMode) return;
        controlMode = next;
        commit();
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
        // transient: never setChanged() (a reload must not persist a signal),
        // but clients need the value for the machine screen dashboard
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    /** Heater power after the redstone mode modulation. */
    public int effectivePowerWatts()
    {
        return switch (controlMode)
        {
            case REDSTONE_ANALOG -> (int) Math.round(powerWatts * (redstoneSignal / 15.0));
            case REDSTONE_SWITCH -> redstoneSignal > 0 ? powerWatts : 0;
            case MANUAL -> powerWatts;
        };
    }

    /** Stirring speed after the redstone mode modulation (full scale 1200 RPM). */
    public int effectiveRpm()
    {
        int value = switch (controlMode)
        {
            case REDSTONE_ANALOG -> (int) Math.round(rpm * (redstoneSignal / 15.0));
            case REDSTONE_SWITCH -> redstoneSignal > 0 ? rpm : 0;
            case MANUAL -> rpm;
        };
        return Math.max(MIN_RPM, Math.min(MAX_RPM, value));
    }

    /**
     * True when the machine is actually heating right now. A redstone switch
     * with no signal keeps the machine in stand-by, so the vessel above cools
     * instead of holding the configured target.
     */
    public boolean isHeatingActive()
    {
        if (!isHeating()) return false;
        return switch (controlMode)
        {
            case MANUAL -> true;
            case REDSTONE_ANALOG, REDSTONE_SWITCH -> redstoneSignal > 0;
        };
    }

    /** Target temperature after the redstone mode modulation (MIN = stand-by). */
    public double effectiveTargetTemperature()
    {
        return switch (controlMode)
        {
            case REDSTONE_ANALOG -> MIN_TEMPERATURE
                    + (targetTemperature - MIN_TEMPERATURE) * (redstoneSignal / 15.0);
            case REDSTONE_SWITCH -> redstoneSignal > 0 ? targetTemperature : MIN_TEMPERATURE;
            case MANUAL -> targetTemperature;
        };
    }

    /** Samples the strongest neighbour signal once per tick (server side). */
    public static void tick(Level level, BlockPos pos, BlockState state, MachineSettingsBlockEntity machine)
    {
        if (level.isClientSide) return;
        machine.setRedstoneSignal(level.getBestNeighborSignal(pos));
    }

    @Override
    public net.minecraft.world.InteractionResult configure(net.minecraft.world.level.Level level,
                                                          BlockPos pos,
                                                          net.minecraft.world.entity.player.Player player,
                                                          net.minecraft.world.InteractionHand hand)
    {
        if (level.isClientSide) return net.minecraft.world.InteractionResult.SUCCESS;
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer, new net.minecraft.world.SimpleMenuProvider(
                    (id, inv, p) -> new com.chemical.menu.MachineSettingsMenu(id, inv, pos),
                    net.minecraft.network.chat.Component.translatable("chemical.machine.title")),
                    buf -> buf.writeBlockPos(pos));
        return net.minecraft.world.InteractionResult.CONSUME;
    }

    private void commit()
    {
        setChanged();
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    // -------------------------------------------------------------- helper ----

    /**
     * Returns the settings of the machine at {@code pos}, creating the block
     * entity if the block was placed by an older version (plain block, no BE).
     * Server side only.
     */
    public static Optional<MachineSettingsBlockEntity> ensure(Level level, BlockPos pos)
    {
        if (level == null || level.isClientSide) return Optional.empty();
        if (level.getBlockEntity(pos) instanceof MachineSettingsBlockEntity machine)
            return Optional.of(machine);
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof com.chemical.block.HeatingMantleBlock)
                && !(state.getBlock() instanceof com.chemical.block.MagneticStirrerBlock))
            return Optional.empty();
        BlockEntity created = new MachineSettingsBlockEntity(pos, state);
        level.setBlockEntity(created);
        level.sendBlockUpdated(pos, state, state, 3);
        return Optional.of((MachineSettingsBlockEntity) created);
    }

    /** Settings of the machine below a vessel, if any. */
    public static Optional<MachineSettingsBlockEntity> below(Level level, BlockPos vesselPos)
    {
        if (level == null) return Optional.empty();
        return level.getBlockEntity(vesselPos.below()) instanceof MachineSettingsBlockEntity machine
                ? Optional.of(machine) : Optional.empty();
    }

    // -------------------------------------------------------------- persist ----

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        if ((level == null || !level.isClientSide) && !BlockEntitySave.isUpdateTag(tag))
            BlockEntitySave.migrate(SaveCategory.MACHINE_SETTINGS, tag);
        if (tag.contains("targetTemperature"))
            targetTemperature = Math.max(MIN_TEMPERATURE, Math.min(MAX_TEMPERATURE,
                    tag.getDouble("targetTemperature")));
        if (tag.contains("rpm")) rpm = Math.max(MIN_RPM, Math.min(MAX_RPM, tag.getInt("rpm")));
        if (tag.contains("powerWatts")) powerWatts = Math.max(0, Math.min(2000, tag.getInt("powerWatts")));
        if (tag.contains("controlMode")) controlMode = ControlMode.byId(tag.getByte("controlMode"));
        // only ever received through the update tag: the signal is not persisted
        if (tag.contains("redstoneSignal"))
            redstoneSignal = Math.max(0, Math.min(15, tag.getInt("redstoneSignal")));
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.putDouble("targetTemperature", targetTemperature);
        tag.putInt("rpm", rpm);
        tag.putInt("powerWatts", powerWatts);
        tag.putByte("controlMode", controlMode.id());
        BlockEntitySave.stamp(SaveCategory.MACHINE_SETTINGS, tag);
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        BlockEntitySave.markUpdateTag(tag);
        tag.putDouble("targetTemperature", targetTemperature);
        tag.putInt("rpm", rpm);
        tag.putInt("powerWatts", powerWatts);
        tag.putByte("controlMode", controlMode.id());
        tag.putInt("redstoneSignal", redstoneSignal);
        return tag;
    }

    @Nullable
    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
