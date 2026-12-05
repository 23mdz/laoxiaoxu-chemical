package com.chemical.network;

import com.chemical.ChemicalMod;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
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
        CHANNEL.registerMessage(1, MachineSettingsC2S.class, MachineSettingsC2S::encode,
                MachineSettingsC2S::decode, MachineSettingsC2S::handle);
        CHANNEL.registerMessage(2, FunnelDoseC2S.class, FunnelDoseC2S::encode,
                FunnelDoseC2S::decode, FunnelDoseC2S::handle);
        CHANNEL.registerMessage(3, PumpSettingsC2S.class, PumpSettingsC2S::encode,
                PumpSettingsC2S::decode, PumpSettingsC2S::handle);
        CHANNEL.registerMessage(4, PourC2S.class, PourC2S::encode, PourC2S::decode, PourC2S::handle);
        CHANNEL.registerMessage(5, ValveC2S.class, ValveC2S::encode, ValveC2S::decode, ValveC2S::handle);
        CHANNEL.registerMessage(6, MachineControlC2S.class, MachineControlC2S::encode,
                MachineControlC2S::decode, MachineControlC2S::handle);
        CHANNEL.registerMessage(7, ThermometerConfigC2S.class, ThermometerConfigC2S::encode,
                ThermometerConfigC2S::decode, ThermometerConfigC2S::handle);
        CHANNEL.registerMessage(8, DoseControlC2S.class, DoseControlC2S::encode,
                DoseControlC2S::decode, DoseControlC2S::handle);
        CHANNEL.registerMessage(9, TrendDataS2C.class, TrendDataS2C::encode,
                TrendDataS2C::decode, TrendDataS2C::handle);
    }

    public static void sendMachineControl(BlockPos pos, byte mode)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new MachineControlC2S(pos, mode));
    }

    public static void sendThermometerConfig(BlockPos pos, byte mode, double setpoint, double hysteresis)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(),
                new ThermometerConfigC2S(pos, mode, setpoint, hysteresis));
    }

    public static void sendDoseControl(BlockPos pos, byte mode, double maxDose)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new DoseControlC2S(pos, mode, maxDose));
    }

    public static void sendValve(BlockPos pos, boolean open)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new ValveC2S(pos, open));
    }

    public static void sendPour(BlockPos pos, net.minecraft.world.InteractionHand hand, double millilitres)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(),
                new PourC2S(pos, hand.ordinal(), millilitres));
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

    /** Client -> server: pour a chosen volume (mL) from the held container into a vessel. */
    public record PourC2S(BlockPos pos, int handOrdinal, double millilitres)
    {
        public static void encode(PourC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeVarInt(msg.handOrdinal);
            buf.writeDouble(msg.millilitres);
        }

        public static PourC2S decode(FriendlyByteBuf buf)
        {
            return new PourC2S(buf.readBlockPos(), buf.readVarInt(), buf.readDouble());
        }

        public static void handle(PourC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                var player = context.getSender();
                if (player == null) return;
                if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5,
                        msg.pos.getZ() + 0.5) > 64) return;
                if (!Double.isFinite(msg.millilitres) || msg.millilitres <= 0) return;
                var hands = net.minecraft.world.InteractionHand.values();
                if (msg.handOrdinal < 0 || msg.handOrdinal >= hands.length) return;
                com.chemical.interaction.VesselInteractions.pourMillilitres(player.level(), msg.pos,
                        player, hands[msg.handOrdinal], Math.min(msg.millilitres, 100_000.0));
            });
            context.setPacketHandled(true);
        }
    }

    /** Client -> server: open/close the valve mounted on a vessel. */
    public record ValveC2S(BlockPos pos, boolean open)
    {
        public static void encode(ValveC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeBoolean(msg.open);
        }

        public static ValveC2S decode(FriendlyByteBuf buf)
        {
            return new ValveC2S(buf.readBlockPos(), buf.readBoolean());
        }

        public static void handle(ValveC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                var player = context.getSender();
                if (player == null) return;
                if (player.distanceToSqr(msg.pos.getX() + 0.5, msg.pos.getY() + 0.5,
                        msg.pos.getZ() + 0.5) > 64) return;
                if (player.level().getBlockEntity(msg.pos)
                        instanceof com.chemical.blockentity.VesselBlockEntity vessel
                        && vessel.hasValve())
                    vessel.setValveOpen(msg.open);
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
                // a pump always keeps its own RPM; it must not silently rewrite the
                // settings of a machine it happens to sit on
                pump.setSpeedRpm(msg.rpm);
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

    // ------------------------------------------------ P2-E redstone control ----

    /**
     * Shared server-side validation for a control packet: the player has to be
     * close to the block and allowed to interact with it (spawn protection /
     * adventure restrictions count as missing permission).
     */
    private static boolean canControl(net.minecraft.world.entity.player.Player player, BlockPos pos)
    {
        if (player == null || pos == null) return false;
        if (player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 64.0)
            return false;
        return player.level().mayInteract(player, pos) || player.hasPermissions(2);
    }

    private static void resync(net.minecraft.world.entity.player.Player player, BlockPos pos)
    {
        var state = player.level().getBlockState(pos);
        player.level().sendBlockUpdated(pos, state, state, 3);
    }

    /** Applies a machine control mode; returns false when the target/player is invalid. */
    public static boolean applyMachineControl(net.minecraft.world.entity.player.Player player,
                                              BlockPos pos, int mode)
    {
        if (!canControl(player, pos)) return false;
        if (!(player.level().getBlockEntity(pos)
                instanceof com.chemical.blockentity.MachineSettingsBlockEntity machine)) return false;
        machine.setControlMode(com.chemical.blockentity.MachineSettingsBlockEntity.ControlMode.byId(mode));
        resync(player, pos);
        return true;
    }

    /** Applies a pump control mode; returns false when the target/player is invalid. */
    public static boolean applyPumpControl(net.minecraft.world.entity.player.Player player,
                                           BlockPos pos, int mode)
    {
        if (!canControl(player, pos)) return false;
        if (!(player.level().getBlockEntity(pos)
                instanceof com.chemical.blockentity.PumpBlockEntity pump)) return false;
        pump.setControlMode(com.chemical.blockentity.MachineSettingsBlockEntity.ControlMode.byId(mode));
        resync(player, pos);
        return true;
    }

    /**
     * Applies the thermometer configuration. Values are sanitised: non-finite
     * numbers keep the current value, finite numbers are clamped by the setters.
     */
    public static boolean applyThermometerConfig(net.minecraft.world.entity.player.Player player,
                                                 BlockPos pos, int mode, double setpoint, double hysteresis)
    {
        if (!canControl(player, pos)) return false;
        if (!(player.level().getBlockEntity(pos)
                instanceof com.chemical.blockentity.VesselBlockEntity vessel)) return false;
        if (!vessel.getAttachments().contains("thermometer")) return false;
        vessel.setThermoMode(com.chemical.blockentity.VesselBlockEntity.ThermoMode.byId(mode));
        if (Double.isFinite(setpoint)) vessel.setThermoSetpointC(setpoint);
        if (Double.isFinite(hysteresis)) vessel.setThermoHysteresisC(hysteresis);
        resync(player, pos);
        return true;
    }

    /** Applies the dropping funnel control mode / maximum dose (sanitised). */
    public static boolean applyDoseControl(net.minecraft.world.entity.player.Player player,
                                           BlockPos pos, int mode, double maxDose)
    {
        if (!canControl(player, pos)) return false;
        if (!(player.level().getBlockEntity(pos)
                instanceof com.chemical.blockentity.VesselBlockEntity vessel)) return false;
        if (!vessel.hasDosingFunnel()) return false;
        vessel.setDoseControlMode(com.chemical.blockentity.VesselBlockEntity.DoseControlMode.byId(mode));
        if (Double.isFinite(maxDose)) vessel.setMaxDoseMlPerTick(maxDose);
        resync(player, pos);
        return true;
    }

    /** Client -> server: redstone control mode of a bench machine (heating mantle / stirrer). */
    public record MachineControlC2S(BlockPos pos, byte mode)
    {
        public static void encode(MachineControlC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeByte(msg.mode);
        }

        public static MachineControlC2S decode(FriendlyByteBuf buf)
        {
            return new MachineControlC2S(buf.readBlockPos(), buf.readByte());
        }

        public static void handle(MachineControlC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> applyMachineControl(context.getSender(), msg.pos, msg.mode));
            context.setPacketHandled(true);
        }
    }

    /** Client -> server: thermometer mode / setpoint / hysteresis of a vessel. */
    public record ThermometerConfigC2S(BlockPos pos, byte mode, double setpoint, double hysteresis)
    {
        public static void encode(ThermometerConfigC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeByte(msg.mode);
            buf.writeDouble(msg.setpoint);
            buf.writeDouble(msg.hysteresis);
        }

        public static ThermometerConfigC2S decode(FriendlyByteBuf buf)
        {
            return new ThermometerConfigC2S(buf.readBlockPos(), buf.readByte(), buf.readDouble(),
                    buf.readDouble());
        }

        public static void handle(ThermometerConfigC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> applyThermometerConfig(context.getSender(), msg.pos, msg.mode,
                    msg.setpoint, msg.hysteresis));
            context.setPacketHandled(true);
        }
    }

    /** Client -> server: dropping funnel control mode / maximum dose of a vessel. */
    public record DoseControlC2S(BlockPos pos, byte mode, double maxDose)
    {
        public static void encode(DoseControlC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeByte(msg.mode);
            buf.writeDouble(msg.maxDose);
        }

        public static DoseControlC2S decode(FriendlyByteBuf buf)
        {
            return new DoseControlC2S(buf.readBlockPos(), buf.readByte(), buf.readDouble());
        }

        public static void handle(DoseControlC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> applyDoseControl(context.getSender(), msg.pos, msg.mode,
                    msg.maxDose));
            context.setPacketHandled(true);
        }
    }

    // ------------------------------------------------ P3.8 trend telemetry ----

    /**
     * Server -> client trend batch. One packet carries at most
     * {@code TrendService.MAX_SAMPLES_PER_PACKET} samples. {@code reset} tells the
     * client to drop its cached window first (first packet of a subscription or
     * a lossy re-sync after a stall). {@code timeBaseSeconds + times[i]} is the
     * absolute simulation timestamp of sample {@code i}; values are interleaved
     * per sample ({@code values[i * channelCount + channel]}).
     */
    public record TrendDataS2C(BlockPos pos, String sourceId, int channelCount,
                               float sampleIntervalSeconds, long firstSequence, int count,
                               boolean reset, double timeBaseSeconds, float[] times, float[] values)
    {
        public static void encode(TrendDataS2C msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeUtf(msg.sourceId);
            buf.writeByte(msg.channelCount);
            buf.writeFloat(msg.sampleIntervalSeconds);
            buf.writeLong(msg.firstSequence);
            buf.writeVarInt(msg.count);
            buf.writeBoolean(msg.reset);
            buf.writeDouble(msg.timeBaseSeconds);
            for (int index = 0; index < msg.count; index++) buf.writeFloat(msg.times[index]);
            for (float value : msg.values) buf.writeFloat(value);
        }

        public static TrendDataS2C decode(FriendlyByteBuf buf)
        {
            BlockPos pos = buf.readBlockPos();
            String sourceId = buf.readUtf();
            int channelCount = buf.readUnsignedByte();
            float interval = buf.readFloat();
            long firstSequence = buf.readLong();
            int count = buf.readVarInt();
            boolean reset = buf.readBoolean();
            double timeBase = buf.readDouble();
            float[] times = new float[count];
            for (int index = 0; index < count; index++) times[index] = buf.readFloat();
            float[] values = new float[count * channelCount];
            for (int index = 0; index < values.length; index++) values[index] = buf.readFloat();
            return new TrendDataS2C(pos, sourceId, channelCount, interval, firstSequence, count,
                    reset, timeBase, times, values);
        }

        public static void handle(TrendDataS2C msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> com.chemical.client.TrendClientCache.accept(msg)));
            context.setPacketHandled(true);
        }

        /** Timestamp of one decoded sample relative to the batch base. */
        public double time(int index)
        {
            return timeBaseSeconds + times[index];
        }

        /** One decoded value. */
        public double value(int index, int channel)
        {
            return values[index * channelCount + channel];
        }
    }

    /** Sends one trend batch to a single player. */
    public static void sendTrend(ServerPlayer player, TrendDataS2C packet)
    {
        if (player == null || packet == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }
}
