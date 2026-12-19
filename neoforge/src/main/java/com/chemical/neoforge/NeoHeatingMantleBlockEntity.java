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
 * V20 P2b heating mantle: when active, every adjacent reactor is warmed toward
 * 400 K. NBT fields: {@code active}, {@code ticks}.
 */
public class NeoHeatingMantleBlockEntity extends BlockEntity implements MenuProvider
{
    private boolean active;
    private long ticks;
    private int heatedReactors;

    // V20 P4h2: read-only device screen data slots (status, target, heated
    // reactor count, ticks; energy/fluid are reported as (NV) by the screen).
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
                case NeoClientGui.DEVICE_DUTY_W -> 0;
                case NeoClientGui.DEVICE_TEMPERATURE -> 0;
                case NeoClientGui.DEVICE_TARGET_TEMPERATURE ->
                        NeoClientGui.centi(NeoDeviceLogic.MANTLE_TARGET_K);
                case NeoClientGui.DEVICE_ADJ_TANKS -> 0;
                case NeoClientGui.DEVICE_ADJ_REACTORS -> heatedReactors;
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

    public NeoHeatingMantleBlockEntity(BlockPos pos, BlockState state)
    {
        super(NeoContent.HEATING_MANTLE_BE.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, NeoHeatingMantleBlockEntity be)
    {
        if (level.isClientSide) return;
        be.ticks++;
        int heated = 0;
        if (be.active)
        {
            for (Direction direction : Direction.values())
            {
                if (level.getBlockEntity(pos.relative(direction)) instanceof NeoReactorBlockEntity reactor)
                {
                    reactor.heatToward(NeoDeviceLogic.MANTLE_TARGET_K, NeoDeviceLogic.MANTLE_HEAT_FRACTION);
                    heated++;
                }
            }
        }
        be.heatedReactors = heated;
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

    public int getHeatedReactors()
    {
        return heatedReactors;
    }

    @Override
    public Component getDisplayName()
    {
        return Component.translatable(NeoClientGui.KEY_DEVICE_TITLE_HEATING_MANTLE);
    }

    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player)
    {
        return new NeoDeviceMenu(containerId, playerInventory, worldPosition, dataAccess,
                NeoClientGui.DeviceKind.HEATING_MANTLE);
    }

    public String status()
    {
        return "mantle[" + worldPosition.toShortString() + "] active=" + active
                + " target=" + String.format(Locale.ROOT, "%.1f", NeoDeviceLogic.MANTLE_TARGET_K)
                + "K heated=" + heatedReactors + " ticks=" + ticks;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.putBoolean("active", active);
        tag.putLong("ticks", ticks);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        active = tag.getBoolean("active");
        ticks = tag.getLong("ticks");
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
