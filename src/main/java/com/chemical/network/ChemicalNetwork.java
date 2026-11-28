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
        CHANNEL.registerMessage(2, FunnelDoseC2S.class, FunnelDoseC2S::encode,
                FunnelDoseC2S::decode, FunnelDoseC2S::handle);
        CHANNEL.registerMessage(3, PumpSettingsC2S.class, PumpSettingsC2S::encode,
                PumpSettingsC2S::decode, PumpSettingsC2S::handle);
    }

    public static void sendMachineSettings(BlockPos pos, double temperature, int rpm, int powerWatts)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(),
                new MachineSettingsC2S(pos, temperature, rpm, powerWatts));
    }

    public static void sendFunnelDose(BlockPos pos, double mlPerTick)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new FunnelDoseC2S(pos, mlPerTick));
    }

    public static void sendPumpSettings(BlockPos pos, int rpm, boolean extract)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new PumpSettingsC2S(pos, rpm, extract));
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
    public record MachineSettingsC2S(BlockPos pos, double temperature, int rpm, int powerWatts)
    {
        public static void encode(MachineSettingsC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeDouble(msg.temperature);
            buf.writeInt(msg.rpm);
            buf.writeInt(msg.powerWatts);
        }

        public static MachineSettingsC2S decode(FriendlyByteBuf buf)
        {
            return new MachineSettingsC2S(buf.readBlockPos(), buf.readDouble(), buf.readInt(),
                    buf.readInt());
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
                    machine.setPowerWatts(msg.powerWatts);
                }
            });
            context.setPacketHandled(true);
        }
    }

    /** Client -> server: dropping-funnel dosing rate (mL/tick). */
    public record FunnelDoseC2S(BlockPos pos, double mlPerTick)
    {
        public static void encode(FunnelDoseC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeDouble(msg.mlPerTick);
        }

        public static FunnelDoseC2S decode(FriendlyByteBuf buf)
        {
            return new FunnelDoseC2S(buf.readBlockPos(), buf.readDouble());
        }

        public static void handle(FunnelDoseC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                var player = context.getSender();
                if (player == null) return;
                if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5, msg.pos.getZ() + 0.5) > 64)
                    return;
                if (player.level().getBlockEntity(msg.pos)
                        instanceof com.chemical.blockentity.VesselBlockEntity vessel
                        && vessel.hasDosingFunnel())
                    vessel.setDoseMlPerTick(msg.mlPerTick);
            });
            context.setPacketHandled(true);
        }
    }

    /** Client -> server: pump speed and extract/insert mode. */
    public record PumpSettingsC2S(BlockPos pos, int rpm, boolean extract)
    {
        public static void encode(PumpSettingsC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeInt(msg.rpm);
            buf.writeBoolean(msg.extract);
        }

        public static PumpSettingsC2S decode(FriendlyByteBuf buf)
        {
            return new PumpSettingsC2S(buf.readBlockPos(), buf.readInt(), buf.readBoolean());
        }

        public static void handle(PumpSettingsC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                var player = context.getSender();
                if (player == null) return;
                if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5, msg.pos.getZ() + 0.5) > 64)
                    return;
                if (!(player.level().getBlockEntity(msg.pos)
                        instanceof com.chemical.blockentity.PumpBlockEntity pump)) return;
                // a machine below owns the effective RPM; keep both in sync so the
                // slider works whether or not the pump sits on a machine
                var machine = com.chemical.blockentity.MachineSettingsBlockEntity.below(
                        player.level(), msg.pos);
                if (machine.isPresent()) machine.get().setRpm(msg.rpm);
                else pump.setSpeedRpm(msg.rpm);
                var state = player.level().getBlockState(msg.pos);
                if (state.hasProperty(com.chemical.block.PumpBlock.EXTRACT)
                        && state.getValue(com.chemical.block.PumpBlock.EXTRACT) != msg.extract)
                {
                    player.level().setBlock(msg.pos, state.setValue(com.chemical.block.PumpBlock.EXTRACT, msg.extract), 3);
                    com.chemical.apparatus.network.NetworkScheduler.invalidate(player.level(), msg.pos);
                }
            });
            context.setPacketHandled(true);
        }
    }
}
