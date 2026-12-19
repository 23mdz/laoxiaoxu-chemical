package com.chemical.neoforge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Locale;

/**
 * V20 P4h2 minimal block entity of the legacy {@code process_heater}. It does
 * not replace the 1.20.1 continuous-process flowsheet scheduler (not ported
 * yet); it only owns live dashboard state for the read-only device screen:
 * on/off, a first-order-like temperature ramp toward the target, the
 * 1.20.1 default 5 kW duty while active, and the adjacent tank/reactor counts.
 *
 * <p>The 1.20.1 HEATER defaults are 25&nbsp;°C target and 5&nbsp;kW duty; here
 * the target is the 300&nbsp;°C process-heater target. Fluid holdup and FE
 * energy storage are not modelled and are reported as (NV) by the screen.</p>
 */
public class NeoProcessHeaterBlockEntity extends BlockEntity implements MenuProvider
{
    public static final double AMBIENT_K = 298.15;
    public static final double TARGET_K = 573.15;
    public static final double HEAT_DUTY_W = 5_000.0;
    public static final double WARM_K_PER_TICK = 2.0;
    public static final double COOL_K_PER_TICK = 0.5;

    private boolean active;
    private long ticks;
    private double temperatureK = AMBIENT_K;
    private int adjacentTanks;
    private int adjacentReactors;

    private final ContainerData dataAccess = new ContainerData()
    {
        @Override
        public int get(int index)
        {
            return switch (index)
            {
                case NeoClientGui.DEVICE_ACTIVE -> active ? 1 : 0;
                case NeoClientGui.DEVICE_TICKS -> NeoClientGui.ticks(ticks);
                case NeoClientGui.DEVICE_MOVED_MOLES -> 0;
                case NeoClientGui.DEVICE_DUTY_W -> NeoClientGui.watts(getDutyW());
                case NeoClientGui.DEVICE_TEMPERATURE -> NeoClientGui.centi(temperatureK);
                case NeoClientGui.DEVICE_TARGET_TEMPERATURE -> NeoClientGui.centi(TARGET_K);
                case NeoClientGui.DEVICE_ADJ_TANKS -> adjacentTanks;
                case NeoClientGui.DEVICE_ADJ_REACTORS -> adjacentReactors;
                case NeoClientGui.DEVICE_FLOW_CODE -> NeoClientGui.FLOW_UNKNOWN;
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value)
        {
            // Data-slot writes only happen on the client menu copy.
        }

        @Override
        public int getCount()
        {
            return NeoDeviceMenu.DATA_COUNT;
        }
    };

    public NeoProcessHeaterBlockEntity(BlockPos pos, BlockState state)
    {
        super(NeoContent.PROCESS_HEATER_BE.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state,
                                  NeoProcessHeaterBlockEntity be)
    {
        if (level.isClientSide) return;
        be.ticks++;
        int tanks = 0;
        int reactors = 0;
        for (Direction direction : Direction.values())
        {
            BlockEntity neighbor = level.getBlockEntity(pos.relative(direction));
            if (neighbor instanceof NeoStorageTankBlockEntity) tanks++;
            else if (neighbor instanceof NeoReactorBlockEntity) reactors++;
        }
        be.adjacentTanks = tanks;
        be.adjacentReactors = reactors;
        if (be.active)
        {
            if (be.temperatureK <= TARGET_K)
                be.temperatureK = Math.min(TARGET_K, be.temperatureK + WARM_K_PER_TICK);
            else
                be.temperatureK = Math.max(TARGET_K, be.temperatureK - COOL_K_PER_TICK);
        }
        else
        {
            be.temperatureK = Math.max(AMBIENT_K, be.temperatureK - COOL_K_PER_TICK);
        }
        if ((be.ticks & 20L) == 0L) be.setChanged();
    }

    public boolean isActive()
    {
        return active;
    }

    public boolean toggleActive()
    {
        active = !active;
        setChanged();
        return active;
    }

    public long getTicks()
    {
        return ticks;
    }

    public double getTemperatureK()
    {
        return temperatureK;
    }

    /** Duty is the 1.20.1 default 5 kW while the heater is on, 0 W while off. */
    public double getDutyW()
    {
        return active ? HEAT_DUTY_W : 0.0;
    }

    public String status()
    {
        return "heater[" + worldPosition.toShortString() + "] active=" + active
                + " temp=" + String.format(Locale.ROOT, "%.2f", temperatureK) + "K"
                + " target=" + String.format(Locale.ROOT, "%.2f", TARGET_K) + "K"
                + " duty=" + String.format(Locale.ROOT, "%.1f", getDutyW()) + "W"
                + " tanks=" + adjacentTanks + " reactors=" + adjacentReactors
                + " ticks=" + ticks;
    }

    @Override
    public Component getDisplayName()
    {
        return Component.translatable(NeoClientGui.KEY_DEVICE_TITLE_PROCESS_HEATER);
    }

    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player)
    {
        return new NeoDeviceMenu(containerId, playerInventory, worldPosition, dataAccess,
                NeoClientGui.DeviceKind.PROCESS_HEATER);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.putBoolean(NeoDeviceNbt.TAG_ACTIVE, active);
        tag.putLong(NeoDeviceNbt.TAG_TICKS, ticks);
        tag.putDouble("temperatureK", temperatureK);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        active = tag.getBoolean(NeoDeviceNbt.TAG_ACTIVE);
        ticks = NeoDeviceNbt.decodeTicks(tag.getLong(NeoDeviceNbt.TAG_TICKS));
        double saved = tag.getDouble("temperatureK");
        temperatureK = Double.isFinite(saved) ? Math.max(AMBIENT_K, Math.min(TARGET_K, saved)) : AMBIENT_K;
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries)
    {
        CompoundTag tag = new CompoundTag();
        saveAdditional(tag, registries);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
