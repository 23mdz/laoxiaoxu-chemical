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

import java.util.List;
import java.util.UUID;
import java.util.WeakHashMap;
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
        // P3.8-2: on-demand balance/stream snapshot. The client asks for one
        // snapshot (GUI or overlay detail) and the server answers once; there is
        // no push subscription, so nothing is computed while nobody looks.
        CHANNEL.registerMessage(10, StreamSnapshotRequestC2S.class,
                StreamSnapshotRequestC2S::encode, StreamSnapshotRequestC2S::decode,
                StreamSnapshotRequestC2S::handle);
        CHANNEL.registerMessage(11, StreamSnapshotS2C.class, StreamSnapshotS2C::encode,
                StreamSnapshotS2C::decode, StreamSnapshotS2C::handle);
        // P1.5: right-click variant chooser. The client only names the variant;
        // the server checks it belongs to the stack's family before writing NBT.
        CHANNEL.registerMessage(12, VariantSelectC2S.class, VariantSelectC2S::encode,
                VariantSelectC2S::decode, VariantSelectC2S::handle);
    }

    public static void sendVariantSelect(net.minecraft.world.InteractionHand hand, String variantId)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(), new VariantSelectC2S(hand, variantId));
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

    public static void sendPour(BlockPos pos, net.minecraft.world.InteractionHand hand,
                                double millilitres, byte mode)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(),
                new PourC2S(pos, hand.ordinal(), millilitres, mode));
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

    /**
     * Client -> server: move a chosen volume (mL) between the held container
     * and a vessel. {@code mode} 0 pours the held container into the vessel,
     * 1 scoops the vessel into the held container (V2.4).
     */
    public record PourC2S(BlockPos pos, int handOrdinal, double millilitres, byte mode)
    {
        public static void encode(PourC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.pos);
            buf.writeVarInt(msg.handOrdinal);
            buf.writeDouble(msg.millilitres);
            buf.writeByte(msg.mode);
        }

        public static PourC2S decode(FriendlyByteBuf buf)
        {
            return new PourC2S(buf.readBlockPos(), buf.readVarInt(), buf.readDouble(),
                    buf.readByte());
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
                // the screen must still point at the vessel and the container
                // that opened it: re-read both from the block and the hand
                // instead of trusting anything the client sent
                if (!(player.level().getBlockEntity(msg.pos)
                        instanceof com.chemical.blockentity.VesselBlockEntity vessel)) return;
                var hand = hands[msg.handOrdinal];
                var handContainer = player.getItemInHand(hand)
                        .getCapability(com.chemical.container.ChemicalContainerCapability.CAPABILITY)
                        .resolve().orElse(null);
                if (handContainer == null || handContainer.getCapacity() <= 0) return;
                if (msg.mode == com.chemical.menu.PourMenu.MODE_SCOOP_OUT)
                {
                    if (vessel.getContainer().isEmpty() || handContainer.getFreeVolume() <= 1e-6)
                        return;
                    com.chemical.interaction.VesselInteractions.scoopMillilitres(
                            player.level(), msg.pos, player, hand,
                            Math.min(msg.millilitres, 100_000.0));
                }
                else
                {
                    if (handContainer.isEmpty()
                            || vessel.getContainer().getFreeVolume() <= 1e-6) return;
                    com.chemical.interaction.VesselInteractions.pourMillilitres(
                            player.level(), msg.pos, player, hand,
                            Math.min(msg.millilitres, 100_000.0));
                }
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
        if (!vessel.hasAttachment("thermometer")) return false;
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

    /** Protocol bound of the trend channel count ({@code TrendRecorder} supports 1..16). */
    public static final int MAX_TREND_CHANNELS = 16;
    /** Protocol bound of samples per trend packet ({@code TrendService.MAX_SAMPLES_PER_PACKET}). */
    public static final int MAX_TREND_SAMPLES = 200;
    /** Protocol bound of a trend source id. */
    public static final int MAX_TREND_SOURCE_ID_CHARS = 128;

    /**
     * Server -> client trend batch. One packet carries at most
     * {@code TrendService.MAX_SAMPLES_PER_PACKET} samples. {@code reset} tells the
     * client to drop its cached window first (first packet of a subscription or
     * a lossy re-sync after a stall). {@code timeBaseSeconds + times[i]} is the
     * absolute simulation timestamp of sample {@code i}; values are interleaved
     * per sample ({@code values[i * channelCount + channel]}).
     *
     * <p>P3.9 hardening: {@link #decode} validates the header before allocating
     * anything; a malformed batch (channel count/count out of contract, non-finite
     * timing, truncated payload) becomes a {@link #rejected} placeholder that the
     * handler drops without touching the trend cache.</p>
     */
    public record TrendDataS2C(BlockPos pos, String sourceId, int channelCount,
                               float sampleIntervalSeconds, long firstSequence, int count,
                               boolean reset, double timeBaseSeconds, float[] times, float[] values)
    {
        private static final float[] NO_SAMPLES = new float[0];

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

        /**
         * Decodes one batch with protocol validation. Rejected batches allocate
         * no sample arrays: the returned placeholder has
         * {@code channelCount == 0, count == 0} and empty arrays, and
         * {@link #handle} ignores it.
         */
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
            if (!validHeader(channelCount, count, sourceId.length(), interval, timeBase,
                    buf.readableBytes()))
                return rejected(pos, sourceId);
            float[] times = new float[count];
            for (int index = 0; index < count; index++) times[index] = buf.readFloat();
            float[] values = new float[count * channelCount];
            for (int index = 0; index < values.length; index++) values[index] = buf.readFloat();
            return new TrendDataS2C(pos, sourceId, channelCount, interval, firstSequence, count,
                    reset, timeBase, times, values);
        }

        /**
         * Protocol validation of one trend header.
         *
         * @param readableBytes payload bytes still available after the header
         * @return true when the header is inside the contract and the announced
         *         sample/time arrays fit the remaining payload
         */
        public static boolean validHeader(int channelCount, int count, int sourceIdChars,
                                          float interval, double timeBase, int readableBytes)
        {
            if (channelCount < 1 || channelCount > MAX_TREND_CHANNELS) return false;
            if (count < 1 || count > MAX_TREND_SAMPLES) return false;
            if (sourceIdChars < 0 || sourceIdChars > MAX_TREND_SOURCE_ID_CHARS) return false;
            if (!Float.isFinite(interval) || interval < 0.0f) return false;
            if (!Double.isFinite(timeBase)) return false;
            // 4 bytes per timestamp + 4 bytes per (sample, channel); use long math
            // so a hostile count cannot overflow the size check
            long required = (long) count * (4L + 4L * channelCount);
            return required <= readableBytes;
        }

        /** Empty placeholder of a rejected batch; never allocated sample arrays. */
        public static TrendDataS2C rejected(BlockPos pos, String sourceId)
        {
            return new TrendDataS2C(pos, sourceId == null ? "" : sourceId, 0, 0.0f, 0L, 0,
                    false, 0.0, NO_SAMPLES, NO_SAMPLES);
        }

        public static void handle(TrendDataS2C msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                // malformed/out-of-contract batch: drop it without touching the
                // client cache (decode already avoided every sample allocation)
                if (msg == null || msg.channelCount() <= 0 || msg.count() <= 0) return;
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> com.chemical.client.TrendClientCache.accept(msg));
            });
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

    // ------------------------------------------- P3.8-2 stream/balance snapshot

    /** Snapshot detail "GUI": every row, components and device metrics. */
    public static final byte SNAPSHOT_GUI = 0;
    /** Snapshot detail "overlay": compact rows only. */
    public static final byte SNAPSHOT_OVERLAY = 1;
    /** GUI snapshot that also opens the stream table screen (e.g. from a command). */
    public static final byte SNAPSHOT_OPEN_GUI = 2;
    /** A request for an anchor farther than this from the player is dropped. */
    public static final double SNAPSHOT_REQUEST_RANGE = 64.0;
    /** Minimum server ticks between two answered requests of one player. */
    public static final int SNAPSHOT_REQUEST_COOLDOWN_TICKS = 10;

    /**
     * Last answered request tick per player. Weak keys: a logged-out player is
     * collected with its entry. Accessed from the server thread only (packet
     * handlers run through {@code enqueueWork}).
     */
    private static final java.util.Map<UUID, Long> LAST_SNAPSHOT_TICK = new WeakHashMap<>();

    /** Client -> server: one snapshot request. */
    public static void requestStreamSnapshot(BlockPos anchor, byte detail)
    {
        CHANNEL.send(PacketDistributor.SERVER.noArg(),
                new StreamSnapshotRequestC2S(anchor == null ? BlockPos.ZERO : anchor, detail));
    }

    /** Sends one snapshot answer to a single player. */
    public static void sendStreamSnapshot(ServerPlayer player, StreamSnapshotS2C packet)
    {
        if (player == null || packet == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }

    /** Sends the snapshot and asks the client to open the stream table screen. */
    public static void sendBalanceScreen(ServerPlayer player, BalanceSnapshot snapshot)
    {
        if (player == null || snapshot == null) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new StreamSnapshotS2C(SNAPSHOT_OPEN_GUI, snapshot));
    }

    /**
     * Client request. The server rebuilds the snapshot from the live flowsheet
     * (no cached GUI state) and answers to the requesting player only.
     */
    public record StreamSnapshotRequestC2S(BlockPos anchor, byte detail)
    {
        public static void encode(StreamSnapshotRequestC2S msg, FriendlyByteBuf buf)
        {
            buf.writeBlockPos(msg.anchor);
            buf.writeByte(msg.detail);
        }

        public static StreamSnapshotRequestC2S decode(FriendlyByteBuf buf)
        {
            return new StreamSnapshotRequestC2S(buf.readBlockPos(), buf.readByte());
        }

        public static void handle(StreamSnapshotRequestC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                ServerPlayer player = context.getSender();
                if (player == null) return;
                if (!(player.level() instanceof net.minecraft.server.level.ServerLevel level)) return;
                // bound the work per player: one snapshot per second and only
                // for a network the player can plausibly see (RANGE blocks)
                long now = level.getGameTime();
                Long last = LAST_SNAPSHOT_TICK.get(player.getUUID());
                if (last != null && now >= last && now - last < SNAPSHOT_REQUEST_COOLDOWN_TICKS)
                    return;
                BlockPos anchor = msg.anchor;
                if (anchor.distSqr(player.blockPosition())
                        > SNAPSHOT_REQUEST_RANGE * SNAPSHOT_REQUEST_RANGE)
                    return;
                LAST_SNAPSHOT_TICK.put(player.getUUID(), now);
                boolean full = msg.detail != SNAPSHOT_OVERLAY;
                BalanceSnapshot snapshot = BalanceSnapshotBuilder.at(level, anchor, full);
                sendStreamSnapshot(player,
                        new StreamSnapshotS2C(full ? SNAPSHOT_GUI : SNAPSHOT_OVERLAY, snapshot));
            });
            context.setPacketHandled(true);
        }
    }

    /**
     * Server -> client: one balance snapshot. The record contains the solved
     * stream table (components mol/s and g/s), the device rows with their live
     * metrics and the material/energy summary of the network.
     */
    public record StreamSnapshotS2C(byte detail, BalanceSnapshot snapshot)
    {
        public static void encode(StreamSnapshotS2C msg, FriendlyByteBuf buf)
        {
            BalanceSnapshot snapshot = msg.snapshot == null
                    ? BalanceSnapshot.empty(BlockPos.ZERO, BalanceSnapshot.STATUS_NO_LEVEL)
                    : msg.snapshot;
            buf.writeByte(msg.detail);
            buf.writeBlockPos(snapshot.anchor());
            buf.writeUtf(snapshot.status());
            buf.writeUtf(snapshot.mode());
            buf.writeBoolean(snapshot.paused());
            buf.writeBoolean(snapshot.converged());
            buf.writeVarInt(snapshot.stepCount());
            buf.writeDouble(snapshot.simulatedSeconds());
            buf.writeBoolean(snapshot.detail());
            buf.writeLong(snapshot.gameTime());

            BalanceSnapshot.MaterialSummary material = snapshot.material();
            buf.writeDouble(material.inventoryMol());
            buf.writeDouble(material.inventoryGrams());
            buf.writeDouble(material.circulationMolPerSecond());
            buf.writeDouble(material.circulationGramsPerSecond());
            buf.writeDouble(material.massResidualMaxGramsPerSecond());
            buf.writeVarInt(material.massResidualDevices());

            BalanceSnapshot.EnergySummary energy = snapshot.energy();
            buf.writeDouble(energy.heatingWatts());
            buf.writeDouble(energy.coolingWatts());
            buf.writeDouble(energy.residualMaxWatts());
            buf.writeVarInt(energy.residualDevices());
            buf.writeVarInt(energy.dutyDevices());

            buf.writeVarInt(snapshot.devices().size());
            for (BalanceSnapshot.DeviceRow device : snapshot.devices())
            {
                buf.writeUtf(device.id());
                buf.writeUtf(device.kind());
                buf.writeInt(device.x());
                buf.writeInt(device.y());
                buf.writeInt(device.z());
                buf.writeUtf(device.status());
                buf.writeDouble(device.temperatureK());
                buf.writeDouble(device.pressurePa());
                buf.writeDouble(device.holdupMol());
                buf.writeDouble(device.holdupGrams());
                buf.writeUtf(device.topComponent());
                buf.writeVarInt(device.pumpRpm());
                buf.writeDouble(device.massInGramsPerSecond());
                buf.writeDouble(device.massOutGramsPerSecond());
                buf.writeDouble(device.enthalpyInWatts());
                buf.writeDouble(device.enthalpyOutWatts());
                buf.writeDouble(device.massBalanceGramsPerSecond());
                buf.writeDouble(device.energyBalanceWatts());
                buf.writeDouble(device.dutyWatts());
                buf.writeVarInt(device.metrics().size());
                for (BalanceSnapshot.MetricRow metric : device.metrics())
                {
                    buf.writeUtf(metric.key());
                    buf.writeUtf(metric.value());
                }
            }

            buf.writeVarInt(snapshot.streams().size());
            for (BalanceSnapshot.StreamRow stream : snapshot.streams())
            {
                buf.writeUtf(stream.edgeId());
                buf.writeUtf(stream.fromDevice());
                buf.writeUtf(stream.fromPort());
                buf.writeUtf(stream.toDevice());
                buf.writeUtf(stream.toPort());
                buf.writeBoolean(stream.present());
                buf.writeDouble(stream.totalMolPerSecond());
                buf.writeDouble(stream.gramsPerSecond());
                buf.writeDouble(stream.temperatureK());
                buf.writeDouble(stream.pressurePa());
                buf.writeUtf(stream.phase());
                buf.writeVarInt(stream.components().size());
                for (BalanceSnapshot.ComponentRow component : stream.components())
                {
                    buf.writeUtf(component.speciesId());
                    buf.writeDouble(component.molPerSecond());
                    buf.writeDouble(component.gramsPerSecond());
                }
                buf.writeVarInt(stream.hiddenComponents());
            }

            buf.writeVarInt(snapshot.diagnostics().size());
            for (BalanceSnapshot.DiagnosticRow diagnostic : snapshot.diagnostics())
            {
                buf.writeUtf(diagnostic.code());
                buf.writeUtf(diagnostic.message());
                buf.writeUtf(diagnostic.deviceId());
            }
            buf.writeVarInt(snapshot.hiddenDevices());
            buf.writeVarInt(snapshot.hiddenStreams());
        }

        public static StreamSnapshotS2C decode(FriendlyByteBuf buf)
        {
            byte detail = buf.readByte();
            BlockPos anchor = buf.readBlockPos();
            String status = buf.readUtf();
            String mode = buf.readUtf();
            boolean paused = buf.readBoolean();
            boolean converged = buf.readBoolean();
            int stepCount = buf.readVarInt();
            double simulatedSeconds = buf.readDouble();
            boolean full = buf.readBoolean();
            long gameTime = buf.readLong();

            BalanceSnapshot.MaterialSummary material = new BalanceSnapshot.MaterialSummary(
                    buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readDouble(), buf.readVarInt());
            BalanceSnapshot.EnergySummary energy = new BalanceSnapshot.EnergySummary(
                    buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readVarInt(), buf.readVarInt());

            int deviceCount = Math.min(buf.readVarInt(), 512);
            List<BalanceSnapshot.DeviceRow> devices = new java.util.ArrayList<>(deviceCount);
            for (int index = 0; index < deviceCount; index++)
            {
                String id = buf.readUtf();
                String kind = buf.readUtf();
                int x = buf.readInt();
                int y = buf.readInt();
                int z = buf.readInt();
                String deviceStatus = buf.readUtf();
                double temperatureK = buf.readDouble();
                double pressurePa = buf.readDouble();
                double holdupMol = buf.readDouble();
                double holdupGrams = buf.readDouble();
                String topComponent = buf.readUtf();
                int pumpRpm = buf.readVarInt();
                double massIn = buf.readDouble();
                double massOut = buf.readDouble();
                double enthalpyIn = buf.readDouble();
                double enthalpyOut = buf.readDouble();
                double massBalance = buf.readDouble();
                double energyBalance = buf.readDouble();
                double duty = buf.readDouble();
                int metricCount = Math.min(buf.readVarInt(), 64);
                List<BalanceSnapshot.MetricRow> metrics = new java.util.ArrayList<>(metricCount);
                for (int metric = 0; metric < metricCount; metric++)
                    metrics.add(new BalanceSnapshot.MetricRow(buf.readUtf(), buf.readUtf()));
                devices.add(new BalanceSnapshot.DeviceRow(id, kind, x, y, z, deviceStatus,
                        temperatureK, pressurePa, holdupMol, holdupGrams, topComponent, pumpRpm,
                        massIn, massOut, enthalpyIn, enthalpyOut, massBalance, energyBalance,
                        duty, metrics));
            }

            int streamCount = Math.min(buf.readVarInt(), 512);
            List<BalanceSnapshot.StreamRow> streams = new java.util.ArrayList<>(streamCount);
            for (int index = 0; index < streamCount; index++)
            {
                String edgeId = buf.readUtf();
                String fromDevice = buf.readUtf();
                String fromPort = buf.readUtf();
                String toDevice = buf.readUtf();
                String toPort = buf.readUtf();
                boolean present = buf.readBoolean();
                double totalMol = buf.readDouble();
                double grams = buf.readDouble();
                double temperatureK = buf.readDouble();
                double pressurePa = buf.readDouble();
                String phase = buf.readUtf();
                int componentCount = Math.min(buf.readVarInt(), 64);
                List<BalanceSnapshot.ComponentRow> components =
                        new java.util.ArrayList<>(componentCount);
                for (int component = 0; component < componentCount; component++)
                    components.add(new BalanceSnapshot.ComponentRow(
                            buf.readUtf(), buf.readDouble(), buf.readDouble()));
                int hiddenComponents = buf.readVarInt();
                streams.add(new BalanceSnapshot.StreamRow(edgeId, fromDevice, fromPort,
                        toDevice, toPort, present, totalMol, grams, temperatureK, pressurePa,
                        phase, components, hiddenComponents));
            }

            int diagnosticCount = Math.min(buf.readVarInt(), 128);
            List<BalanceSnapshot.DiagnosticRow> diagnostics =
                    new java.util.ArrayList<>(diagnosticCount);
            for (int index = 0; index < diagnosticCount; index++)
                diagnostics.add(new BalanceSnapshot.DiagnosticRow(
                        buf.readUtf(), buf.readUtf(), buf.readUtf()));
            int hiddenDevices = buf.readVarInt();
            int hiddenStreams = buf.readVarInt();

            BalanceSnapshot snapshot = BalanceSnapshot.of(anchor, status, mode, paused, converged,
                    stepCount, simulatedSeconds, full, gameTime, devices, streams, diagnostics,
                    hiddenDevices, hiddenStreams);
            return new StreamSnapshotS2C(detail, snapshot);
        }

        public static void handle(StreamSnapshotS2C msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() -> DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                    () -> () -> com.chemical.client.StreamClientCache.accept(msg)));
            context.setPacketHandled(true);
        }
    }

    /**
     * P1.5 client -> server: switch the family apparatus stack in {@code hand}
     * to {@code variantId}. The server re-resolves the stack's family, rejects
     * anything outside it, writes the {@code apparatus_variant} NBT, resets the
     * seal and re-syncs the slot.
     */
    public record VariantSelectC2S(net.minecraft.world.InteractionHand hand, String variantId)
    {
        public static void encode(VariantSelectC2S msg, FriendlyByteBuf buf)
        {
            buf.writeVarInt(msg.hand.ordinal());
            buf.writeUtf(msg.variantId, 64);
        }

        public static VariantSelectC2S decode(FriendlyByteBuf buf)
        {
            net.minecraft.world.InteractionHand[] hands = net.minecraft.world.InteractionHand.values();
            int ordinal = buf.readVarInt();
            net.minecraft.world.InteractionHand hand = ordinal >= 0 && ordinal < hands.length
                    ? hands[ordinal] : net.minecraft.world.InteractionHand.MAIN_HAND;
            return new VariantSelectC2S(hand, buf.readUtf(64));
        }

        public static void handle(VariantSelectC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                var player = context.getSender();
                if (player == null) return;
                net.minecraft.world.item.ItemStack stack = player.getItemInHand(msg.hand);
                if (!com.chemical.item.ApparatusVariants.applyVariant(stack, msg.variantId)) return;
                // the tag was mutated in place: write the slot back and re-sync it
                player.setItemInHand(msg.hand, stack);
                player.inventoryMenu.broadcastChanges();
            });
            context.setPacketHandled(true);
        }
    }
}
