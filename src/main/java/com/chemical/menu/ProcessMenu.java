package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import com.chemical.blockentity.ContinuousProcessBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Parameter/diagnostics menu of a continuous process device.
 *
 * <p>No item slots: the screen shows the live unit metrics and the last
 * SolveReport diagnostics. The parameter buttons use the vanilla menu-button
 * channel ({@link #clickMenuButton}) instead of a custom packet, so the
 * server-authoritative settings stay in one place. Button ids are grouped in
 * pairs (decrease/increase) per parameter:</p>
 *
 * <pre>
 *   0/1  target temperature   -/+ 5 C
 *   2/3  flash pressure       -/+ 5 kPa
 *   4/5  heater duty          -/+ 500 W
 *   6/7  coolant temperature  -/+ 5 C
 *   8/9  coolant flow         -/+ 0.1 L/s
 *   10/11 exchanger UA        -/+ 50 W/K
 * </pre>
 */
public class ProcessMenu extends AbstractContainerMenu
{
    public final BlockPos blockPos;

    public ProcessMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        super(ChemicalRegistries.PROCESS_MENU.get(), containerId);
        this.blockPos = pos;
    }

    public static ProcessMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        return new ProcessMenu(containerId, inventory, buf.readBlockPos());
    }

    @Override
    public boolean clickMenuButton(Player player, int buttonId)
    {
        if (!(player.level().getBlockEntity(blockPos) instanceof ContinuousProcessBlockEntity be))
            return false;
        if (player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5,
                blockPos.getZ() + 0.5) > 64.0) return false;
        boolean decrease = buttonId % 2 == 0;
        double stepSign = decrease ? -1.0 : 1.0;
        switch (buttonId / 2)
        {
            case 0 -> be.setTargetTemperatureC(be.targetTemperatureC() + stepSign * 5.0);
            case 1 -> be.setSetting(ContinuousProcessBlockEntity.PRESSURE_PA,
                    Math.max(5_000.0, be.pressurePa() + stepSign * 5_000.0));
            case 2 -> be.setSetting(ContinuousProcessBlockEntity.HEAT_DUTY_W,
                    Math.max(0.0, be.heatDutyW() + stepSign * 500.0));
            case 3 -> be.setSetting(ContinuousProcessBlockEntity.COOLANT_C,
                    Math.max(-20.0, be.setting(ContinuousProcessBlockEntity.COOLANT_C) + stepSign * 5.0));
            case 4 -> be.setSetting(ContinuousProcessBlockEntity.COOLANT_FLOW_LPS,
                    Math.max(0.0, be.coolantFlowLps() + stepSign * 0.1));
            case 5 -> be.setSetting(ContinuousProcessBlockEntity.UA_W_PER_K,
                    Math.max(0.0, be.uaWPerK() + stepSign * 50.0));
            default -> { return false; }
        }
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player.level().getBlockEntity(blockPos) instanceof ContinuousProcessBlockEntity
                && player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5,
                blockPos.getZ() + 0.5) <= 64.0;
    }
}
