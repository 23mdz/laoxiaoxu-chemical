package com.chemical.command;

import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * {@code /chemical inspect}: prints the held item's container NBT and the
 * capability contents, plus the looked-at vessel's state. Debug helper for
 * "nothing to transfer" reports.
 */
public final class ChemicalCommands
{
    private ChemicalCommands()
    {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher)
    {
        dispatcher.register(Commands.literal("chemical")
                .then(Commands.literal("inspect").executes(ctx ->
                {
                    ServerPlayer player = ctx.getSource().getPlayerOrException();
                    var held = player.getMainHandItem();
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "held item: " + held.getItem().builtInRegistryHolder().key().location()
                                    + " count=" + held.getCount()), false);
                    ctx.getSource().sendSuccess(() -> Component.literal(
                            "held container NBT: " + held.getTagElement("container")), false);
                    held.getCapability(ChemicalContainerCapability.CAPABILITY).ifPresent(c ->
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    "held capability: capacity=" + c.getCapacity()
                                            + " mL, contents=" + c.getContents()
                                            + ", occupied=" + String.format("%.2f", c.getTotalVolume()) + " mL"), false));

                    HitResult hit = player.pick(8.0, 0.0f, false);
                    if (hit instanceof BlockHitResult bhr)
                    {
                        var pos = bhr.getBlockPos();
                        if (player.level().getBlockEntity(pos) instanceof VesselBlockEntity vessel)
                        {
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    "vessel at " + pos.toShortString()
                                            + ": apparatus=" + vessel.getApparatusId()
                                            + " capacity=" + vessel.getContainer().getCapacity() + " mL"
                                            + ", contents=" + vessel.getContainer().getContents()
                                            + ", occupied=" + String.format("%.2f", vessel.getContainer().getTotalVolume()) + " mL"
                                            + ", sealed=" + vessel.getContainer().isSealed()
                                            + ", temp=" + String.format("%.1f", vessel.getContainer().getTemperature())), false);
                            com.chemical.chemistry.PhCalculator.estimate(vessel.getContainer()).ifPresent(pH ->
                                    ctx.getSource().sendSuccess(() -> Component.literal(
                                            "  pH=" + String.format("%.2f", pH)), false));
                            double pressure = com.chemical.chemistry.PressureModel.pressureKpa(vessel.getContainer());
                            if (pressure > 1e-6)
                                ctx.getSource().sendSuccess(() -> Component.literal(
                                        "  pressure=" + String.format("%.1f", pressure) + " kPa"), false);
                        }
                        else
                            ctx.getSource().sendSuccess(() -> Component.literal(
                                    "looked-at block has no vessel: " + player.level().getBlockState(pos)), false);
                    }
                    return 1;
                })));
    }
}
