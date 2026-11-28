package com.chemical.network;

import com.chemical.ChemicalMod;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.function.Supplier;

/**
 * Network channel + client-to-server packet carrying the formula and the
 * requested purity entered in the formula dispenser screen.
 */
public final class ChemicalNetwork
{
    public static final String PROTOCOL = "1";
    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(ChemicalMod.MODID, "main"),
            () -> PROTOCOL, PROTOCOL::equals, PROTOCOL::equals);

    private ChemicalNetwork()
    {
    }

    public static void init()
    {
        CHANNEL.registerMessage(0, FormulaC2S.class, FormulaC2S::encode, FormulaC2S::decode, FormulaC2S::handle);
        CHANNEL.registerMessage(1, MachineSettingsC2S.class, MachineSettingsC2S::encode,
                MachineSettingsC2S::decode, MachineSettingsC2S::handle);
    }

    public static void sendMachineSettings(BlockPos pos, double temperature, int rpm)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new MachineSettingsC2S(pos, temperature, rpm));
    }

    public static void sendFormula(BlockPos pos, String formula, double purityPercent)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new FormulaC2S(pos, formula, purityPercent));
    }

    public record FormulaC2S(BlockPos pos, String formula, double purityPercent)
    {
        public static void encode(FormulaC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeUtf(msg.formula, 128);
            buf.writeDouble(msg.purityPercent);
        }

        public static FormulaC2S decode(FriendlyByteBuf buf)
        {
            return new FormulaC2S(buf.readBlockPos(), buf.readUtf(128), buf.readDouble());
        }

        public static void handle(FormulaC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> com.chemical.block.FormulaBlock.handleFormula(
                    context.getSender(), msg.pos, msg.formula, msg.purityPercent));
            context.setPacketHandled(true);
        }
    }

    /** Client -> server: new temperature / RPM for a bench machine. */
    public record MachineSettingsC2S(BlockPos pos, double temperature, int rpm)
    {
        public static void encode(MachineSettingsC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeDouble(msg.temperature);
            buf.writeInt(msg.rpm);
        }

        public static MachineSettingsC2S decode(FriendlyByteBuf buf)
        {
            return new MachineSettingsC2S(buf.readBlockPos(), buf.readDouble(), buf.readInt());
        }

        public static void handle(MachineSettingsC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                var player = context.getSender();
                if (player == null) return;
                if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5, msg.pos.getZ() + 0.5) > 64)
                    return;
                if (player.level().getBlockEntity(msg.pos)
                        instanceof com.chemical.blockentity.MachineSettingsBlockEntity machine)
                {
                    machine.setTargetTemperature(msg.temperature);
                    machine.setRpm(msg.rpm);
                }
            });
            context.setPacketHandled(true);
        }
    }
}
