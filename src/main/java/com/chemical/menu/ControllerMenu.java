package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import com.chemical.blockentity.ControllerBlockEntity;
import com.chemical.core.telemetry.PidController;
import com.chemical.telemetry.TrendService;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * GUI menu of the process controller. No item slots: the screen shows the live
 * PID telemetry (PV / SP / output / signal / fault) and sends every parameter
 * change through the vanilla menu-button channel.
 *
 * <p>The constructor subscribes the opening player to the controller trend for
 * as long as the menu is open; {@link #removed(Player)} releases the
 * subscription, so the server only samples devices somebody is watching.</p>
 *
 * <p>Button ids:</p>
 * <pre>
 *   0/1   setpoint        -/+ 5 C
 *   2/3   Kp              -/+ 0.5
 *   4/5   Ki              -/+ 0.05
 *   6/7   Kd              -/+ 0.5
 *   8/9   manual output   -/+ 5 %
 *   10    auto/manual toggle
 *   11    acknowledge sensor fault
 *   12    cycle PV source
 * </pre>
 */
public class ControllerMenu extends AbstractContainerMenu
{
    public static final int BUTTON_SETPOINT_MINUS = 0;
    public static final int BUTTON_SETPOINT_PLUS = 1;
    public static final int BUTTON_KP_MINUS = 2;
    public static final int BUTTON_KP_PLUS = 3;
    public static final int BUTTON_KI_MINUS = 4;
    public static final int BUTTON_KI_PLUS = 5;
    public static final int BUTTON_KD_MINUS = 6;
    public static final int BUTTON_KD_PLUS = 7;
    public static final int BUTTON_MANUAL_MINUS = 8;
    public static final int BUTTON_MANUAL_PLUS = 9;
    public static final int BUTTON_TOGGLE_MODE = 10;
    public static final int BUTTON_ACK_FAULT = 11;
    public static final int BUTTON_CYCLE_SOURCE = 12;

    public final BlockPos blockPos;

    public ControllerMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        super(ChemicalRegistries.CONTROLLER_MENU.get(), containerId);
        this.blockPos = pos;
        if (inventory.player instanceof ServerPlayer serverPlayer)
        {
            if (serverPlayer.level() instanceof ServerLevel serverLevel)
                TrendService.get(serverLevel).subscribe(serverPlayer, pos);
            if (serverPlayer.level() != null)
                serverPlayer.level().sendBlockUpdated(pos, serverPlayer.level().getBlockState(pos),
                        serverPlayer.level().getBlockState(pos), 3);
        }
    }

    public static ControllerMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        return new ControllerMenu(containerId, inventory, buf.readBlockPos());
    }

    @Override
    public boolean clickMenuButton(Player player, int buttonId)
    {
        if (!(player.level().getBlockEntity(blockPos) instanceof ControllerBlockEntity controller))
            return false;
        if (player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5,
                blockPos.getZ() + 0.5) > 64.0) return false;
        switch (buttonId)
        {
            case BUTTON_SETPOINT_MINUS -> controller.setSetpointC(controller.setpointC() - 5.0);
            case BUTTON_SETPOINT_PLUS -> controller.setSetpointC(controller.setpointC() + 5.0);
            case BUTTON_KP_MINUS -> controller.setGains(
                    Math.max(0.0, controller.kp() - 0.5), controller.ki(), controller.kd());
            case BUTTON_KP_PLUS -> controller.setGains(
                    Math.min(ControllerBlockEntity.MAX_GAIN, controller.kp() + 0.5),
                    controller.ki(), controller.kd());
            case BUTTON_KI_MINUS -> controller.setGains(controller.kp(),
                    Math.max(0.0, controller.ki() - 0.05), controller.kd());
            case BUTTON_KI_PLUS -> controller.setGains(controller.kp(),
                    Math.min(ControllerBlockEntity.MAX_GAIN, controller.ki() + 0.05),
                    controller.kd());
            case BUTTON_KD_MINUS -> controller.setGains(controller.kp(), controller.ki(),
                    Math.max(0.0, controller.kd() - 0.5));
            case BUTTON_KD_PLUS -> controller.setGains(controller.kp(), controller.ki(),
                    Math.min(ControllerBlockEntity.MAX_GAIN, controller.kd() + 0.5));
            case BUTTON_MANUAL_MINUS -> controller.setManualOutputPercent(
                    Math.max(0.0, controller.manualOutputPercent() - 5.0));
            case BUTTON_MANUAL_PLUS -> controller.setManualOutputPercent(
                    Math.min(100.0, controller.manualOutputPercent() + 5.0));
            case BUTTON_TOGGLE_MODE -> controller.setMode(controller.mode() == PidController.Mode.AUTO
                    ? PidController.Mode.MANUAL : PidController.Mode.AUTO);
            case BUTTON_ACK_FAULT -> controller.acknowledgeFault();
            case BUTTON_CYCLE_SOURCE -> controller.cyclePvSource();
            default -> { return false; }
        }
        return true;
    }

    @Override
    public void removed(Player player)
    {
        super.removed(player);
        if (player instanceof ServerPlayer serverPlayer
                && serverPlayer.level() instanceof ServerLevel serverLevel)
        {
            TrendService.get(serverLevel).unsubscribe(serverPlayer);
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player.level().getBlockEntity(blockPos) instanceof ControllerBlockEntity
                && player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5,
                blockPos.getZ() + 0.5) <= 64.0;
    }
}
