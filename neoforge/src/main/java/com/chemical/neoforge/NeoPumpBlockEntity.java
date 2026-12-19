package com.chemical.neoforge;

import com.chemical.ChemConstants;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.thermo.ThermoApi;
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
 * V20 P2b/P4d pump: every server tick scans its six neighbours for a storage
 * tank and a reactor. While active it drives the pure-Java
 * {@link NeoFlowsheetLine} (tank inventory -> TankDevice -> PumpDevice ->
 * HeaterDevice -> reactor sink) and moves 5 mol/s (0.25 mol/tick) into the
 * reactor's existing water-input pool. An active heating mantle next to the
 * reactor supplies the heater duty; the reactor ODE and temperature path are
 * not changed. NBT fields are still {@code active}, {@code ticks},
 * {@code movedMoles}.
 */
public class NeoPumpBlockEntity extends BlockEntity implements MenuProvider
{
    private boolean active;
    private long ticks;
    private double movedMoles;
    private int adjacentTanks;
    private int adjacentReactors;
    private NeoFlowsheetLine line;
    private NeoReactorBlockEntity lineReactor;
    private ThermoApi.EnthalpyService lineThermo;
    private String flowStatus = "flow=idle";

    // V20 P4h2: the read-only device screen reads this ContainerData; values
    // are wired through NeoClientGui slot indices and decoders.
    private final ContainerData dataAccess = new ContainerData()
    {
        @Override
        public int get(int index)
        {
            return switch (index)
            {
                case NeoClientGui.DEVICE_ACTIVE -> active ? 1 : 0;
                case NeoClientGui.DEVICE_TICKS -> NeoClientGui.ticks(ticks);
                case NeoClientGui.DEVICE_MOVED_MOLES -> NeoClientGui.milli(movedMoles);
                case NeoClientGui.DEVICE_DUTY_W -> NeoClientGui.watts(getDutyW());
                case NeoClientGui.DEVICE_TEMPERATURE -> 0;
                case NeoClientGui.DEVICE_TARGET_TEMPERATURE -> 0;
                case NeoClientGui.DEVICE_ADJ_TANKS -> adjacentTanks;
                case NeoClientGui.DEVICE_ADJ_REACTORS -> adjacentReactors;
                case NeoClientGui.DEVICE_FLOW_CODE -> getFlowCode();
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

    public NeoPumpBlockEntity(BlockPos pos, BlockState state)
    {
        super(NeoContent.PUMP_BE.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, NeoPumpBlockEntity be)
    {
        if (level.isClientSide) return;
        be.ticks++;

        NeoStorageTankBlockEntity tank = null;
        NeoReactorBlockEntity reactor = null;
        int tanks = 0;
        int reactors = 0;
        for (Direction direction : Direction.values())
        {
            BlockEntity neighbor = level.getBlockEntity(pos.relative(direction));
            if (neighbor instanceof NeoStorageTankBlockEntity foundTank)
            {
                tanks++;
                if (tank == null) tank = foundTank;
            }
            else if (neighbor instanceof NeoReactorBlockEntity foundReactor)
            {
                reactors++;
                if (reactor == null) reactor = foundReactor;
            }
        }
        be.adjacentTanks = tanks;
        be.adjacentReactors = reactors;

        if (be.active && tank != null && reactor != null)
        {
            be.runFlowLine(level, tank, reactor);
        }
        else
        {
            be.flowStatus = "flow=idle";
        }
        if ((be.ticks & 20L) == 0L) be.setChanged();
    }

    private void runFlowLine(Level level, NeoStorageTankBlockEntity tank, NeoReactorBlockEntity reactor)
    {
        ThermoApi.EnthalpyService thermo = NeoData.thermo().isEmpty()
                ? null : NeoData.thermo().enthalpyService();
        if (line == null || lineReactor != reactor || lineThermo != thermo)
        {
            try
            {
                line = new NeoFlowsheetLine(NeoFlowsheetLine.waterFeed(reactor::addWaterInput),
                        thermo, NeoStorageTankBlockEntity.CAPACITY_MOLES);
                lineReactor = reactor;
                lineThermo = thermo;
            }
            catch (RuntimeException e)
            {
                line = null;
                lineReactor = null;
                lineThermo = null;
                flowStatus = "flow=init-failed(" + e.getClass().getSimpleName() + ")";
                ChemicalNeo.LOGGER.warn("Chemical Neo pump flowsheet init failed at {}: {}",
                        worldPosition.toShortString(), e.toString());
                return;
            }
        }

        boolean mantleActive = hasActiveMantle(level, reactor.getBlockPos());
        double dutyW = NeoFlowsheetLine.heaterDutyW(mantleActive);
        SolveReport report;
        try
        {
            report = line.step(tank.inventory(), ChemConstants.TICK_SECONDS, true, dutyW);
        }
        catch (RuntimeException e)
        {
            flowStatus = "flow=error(" + e.getClass().getSimpleName() + ")";
            ChemicalNeo.LOGGER.warn("Chemical Neo pump flowsheet step failed at {}: {}",
                    worldPosition.toShortString(), e.toString());
            return;
        }
        if (report.converged())
        {
            double moved = line.lastMovedMoles();
            if (moved > 0.0)
            {
                movedMoles += moved;
                setChanged();
                // V20 P4h2: keep the client tank block entity in sync for the
                // liquid-level BER; the pump mutates the tank inventory directly,
                // so the tank cannot trigger its own update packet. Throttled to
                // every 5 ticks to keep the block updates cheap.
                if ((ticks % 5L) == 0L)
                {
                    tank.setChanged();
                    level.sendBlockUpdated(tank.getBlockPos(), tank.getBlockState(),
                            tank.getBlockState(), 3);
                }
            }
        }
        flowStatus = flowSummary(report, dutyW, mantleActive);
    }

    private static boolean hasActiveMantle(Level level, BlockPos reactorPos)
    {
        for (Direction direction : Direction.values())
        {
            if (level.getBlockEntity(reactorPos.relative(direction)) instanceof NeoHeatingMantleBlockEntity mantle
                    && mantle.isActive())
                return true;
        }
        return false;
    }

    private String flowSummary(SolveReport report, double dutyW, boolean mantleActive)
    {
        if (!report.converged())
        {
            String code = report.diagnostics().isEmpty() ? "?" : report.diagnostics().get(0).code();
            return "flow=" + report.status() + " diag=" + code;
        }
        return "flow=" + report.status()
                + " movedTick=" + String.format(Locale.ROOT, "%.4f", line.lastMovedMoles()) + "mol"
                + " streamT=" + String.format(Locale.ROOT, "%.3f", line.lastStreamTemperatureK()) + "K"
                + " streamP=" + String.format(Locale.ROOT, "%.1f", line.lastStreamPressurePa()) + "Pa"
                + " heater=" + (line.heaterEnabled()
                        ? String.format(Locale.ROOT, "%.1f", dutyW) + "W" : "off")
                + " mantle=" + (mantleActive ? "on" : "off");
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

    public double getMovedMoles()
    {
        return movedMoles;
    }

    public int getFlowCode()
    {
        return NeoClientGui.flowCode(flowStatus);
    }

    /** Heat duty the flowsheet applied on the last running step; 0 W when idle. */
    public double getDutyW()
    {
        return getFlowCode() == NeoClientGui.FLOW_RUNNING && line != null ? line.lastDutyW() : 0.0;
    }

    public long getTicks()
    {
        return ticks;
    }

    public int getAdjacentTanks()
    {
        return adjacentTanks;
    }

    public int getAdjacentReactors()
    {
        return adjacentReactors;
    }

    @Override
    public Component getDisplayName()
    {
        return Component.translatable(NeoClientGui.KEY_DEVICE_TITLE_PUMP);
    }

    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player)
    {
        return new NeoDeviceMenu(containerId, playerInventory, worldPosition, dataAccess,
                NeoClientGui.DeviceKind.PUMP);
    }

    public String status()
    {
        return "pump[" + worldPosition.toShortString() + "] active=" + active
                + " moved=" + String.format(Locale.ROOT, "%.3f", movedMoles)
                + "mol tanks=" + adjacentTanks + " reactors=" + adjacentReactors
                + " ticks=" + ticks + " " + flowStatus;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.putBoolean(NeoDeviceNbt.TAG_ACTIVE, active);
        tag.putLong(NeoDeviceNbt.TAG_TICKS, ticks);
        tag.putDouble(NeoDeviceNbt.TAG_MOVED_MOLES, movedMoles);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        active = tag.getBoolean(NeoDeviceNbt.TAG_ACTIVE);
        ticks = NeoDeviceNbt.decodeTicks(tag.getLong(NeoDeviceNbt.TAG_TICKS));
        movedMoles = NeoDeviceNbt.decodeMovedMoles(tag.getDouble(NeoDeviceNbt.TAG_MOVED_MOLES));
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
