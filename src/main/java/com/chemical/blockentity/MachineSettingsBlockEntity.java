package com.chemical.blockentity;

import com.chemical.block.MagneticStirrerBlock;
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
 */
public class MachineSettingsBlockEntity extends BlockEntity
        implements com.chemical.apparatus.IApparatusConfigurable
{
    public static final double MIN_TEMPERATURE = 20.0;
    public static final double MAX_TEMPERATURE = 400.0;
    public static final int MIN_RPM = 0;
    public static final int MAX_RPM = 1200;

    /** Target vessel temperature in C. */
    private double targetTemperature = 250.0;
    /** Stirring speed in RPM; 0 = standby. */
    private int rpm = 0;
    /** Explicit heater power in W; 0 = legacy target-temperature controller. */
    private int powerWatts = 0;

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

    /** True when this machine actively heats (temperature above ambient). */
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
        if (tag.contains("targetTemperature")) targetTemperature = tag.getDouble("targetTemperature");
        if (tag.contains("rpm")) rpm = tag.getInt("rpm");
        if (tag.contains("powerWatts")) powerWatts = tag.getInt("powerWatts");
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.putDouble("targetTemperature", targetTemperature);
        tag.putInt("rpm", rpm);
        tag.putInt("powerWatts", powerWatts);
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        tag.putDouble("targetTemperature", targetTemperature);
        tag.putInt("rpm", rpm);
        tag.putInt("powerWatts", powerWatts);
        return tag;
    }

    @Nullable
    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
