package com.chemical.world.network;

import com.chemical.ChemicalMod;
import com.chemical.api.NamespacedId;
import com.chemical.world.api.WorldDeviceActionEnvelope;
import com.mojang.logging.LogUtils;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.ConnectionData;
import net.minecraftforge.network.MCRegisterPacketHandler;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Optional world-device action channel (ADR-001 D7, §9.4; protocol
 * {@value #PROTOCOL}).
 *
 * <p>The existing main and guide channels and their packet ids are untouched.
 * This optional channel is registered with
 * permissive version predicates so a different world-device protocol version
 * or a missing channel does not fail Forge's handshake; the actual capability
 * is read from the remote channel map ({@link #remoteSupport(Connection)}) and
 * only an exact {@value #PROTOCOL} peer receives or sends messages.</p>
 *
 * <p>Client-to-server packets carry a bounded batch (at most
 * {@value #MAX_BATCH_ACTIONS} actions, total wire size at most
 * {@value #MAX_PACKET_BYTES} bytes) of action requests. Each request carries
 * the device id, block position, action id, codec version and a payload of at
 * most {@value #MAX_PAYLOAD_BYTES} bytes; ownership, codec version and payload
 * limits are re-validated on the server. Decoders catch malformed, truncated
 * or oversized input and return an inert placeholder instead of throwing.</p>
 *
 * <p>The server replies with one minimal acknowledgement per request carrying
 * a stable {@link WorldDeviceActionStatus} code. P4b-2a deliberately does not
 * broadcast or mirror full device state (update tags, snapshots, menus): small
 * integer state belongs in vanilla {@code ContainerData} or add-on packets,
 * and complex actions use this channel. No device fields are changed by the
 * client except through a validated server-side action.</p>
 */
public final class WorldDeviceActionNetwork
{
    /** Wire protocol version of the world-device action channel. */
    public static final String PROTOCOL = "1";
    /** Numeric protocol version carried in every packet. */
    public static final int PROTOCOL_VERSION = 1;
    /** Dedicated optional channel; the main and guide channels are unchanged. */
    public static final ResourceLocation CHANNEL_NAME =
            ResourceLocation.fromNamespaceAndPath(ChemicalMod.MODID, "world_devices");

    /** Hard platform payload ceiling per action (8 KiB). */
    public static final int MAX_PAYLOAD_BYTES = WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES;
    /** Maximum actions in one C2S packet. */
    public static final int MAX_BATCH_ACTIONS = 8;
    /** Maximum encoded C2S packet size in bytes. */
    public static final int MAX_PACKET_BYTES = 16 * 1024;
    /** Maximum length of an encoded {@code namespace:path} id. */
    public static final int MAX_ID_LENGTH = 256;

    private static final Logger LOGGER = LogUtils.getLogger();

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            CHANNEL_NAME, () -> PROTOCOL, version -> true, version -> true);

    private WorldDeviceActionNetwork()
    {
    }

    /** Registers the two P4b-2a messages exactly once. */
    public static void init()
    {
        CHANNEL.registerMessage(1, ActionC2S.class, ActionC2S::encode,
                ActionC2S::decode, ActionC2S::handle);
        CHANNEL.registerMessage(2, AckS2C.class, AckS2C::encode,
                AckS2C::decode, AckS2C::handle);
    }

    // ------------------------------------------------------------- capability

    /** Capability of one remote peer for the world-device action channel. */
    public enum RemoteSupport
    {
        /** The peer never registered the channel (old mod build). */
        ABSENT,
        /** The peer registered protocol version {@value #PROTOCOL}. */
        PRESENT,
        /** The channel exists but a different/unknown protocol version is advertised. */
        MISMATCH
    }

    /**
     * Reads the channel version the peer advertised in the Forge handshake.
     * A channel known only through the other-loader registry has no version and
     * is treated as MISMATCH because we cannot confirm the protocol.
     */
    public static RemoteSupport remoteSupport(Connection connection)
    {
        if (connection == null)
        {
            return RemoteSupport.ABSENT;
        }
        ConnectionData data = NetworkHooks.getConnectionData(connection);
        if (data != null)
        {
            String version = data.getChannels().get(CHANNEL_NAME);
            if (version != null)
            {
                return PROTOCOL.equals(version)
                        ? RemoteSupport.PRESENT : RemoteSupport.MISMATCH;
            }
        }
        MCRegisterPacketHandler.ChannelList list = NetworkHooks.getChannelList(connection);
        if (list != null && list.getRemoteLocations().contains(CHANNEL_NAME))
        {
            return RemoteSupport.MISMATCH;
        }
        return RemoteSupport.ABSENT;
    }

    public static boolean remoteSupports(Connection connection)
    {
        return remoteSupport(connection) == RemoteSupport.PRESENT;
    }

    // ------------------------------------------------------------- C2S messages

    /**
     * One action request before server-side ownership/version/value checks.
     * The action id is intentionally not checked against the device namespace
     * here: the server dispatcher returns the stable
     * {@link WorldDeviceActionStatus#ACTION_NOT_OWNED} code for that case.
     */
    public record Request(NamespacedId deviceId, BlockPos pos, NamespacedId actionId,
                          int codecVersion, byte[] payload)
    {
        public Request
        {
            if (deviceId == null || pos == null || actionId == null)
            {
                throw new IllegalArgumentException("deviceId, pos and actionId must not be null");
            }
            if (payload == null)
            {
                throw new IllegalArgumentException("payload must not be null");
            }
            if (payload.length > MAX_PAYLOAD_BYTES)
            {
                throw new IllegalArgumentException("payload is " + payload.length
                        + " bytes, limit is " + MAX_PAYLOAD_BYTES);
            }
            payload = payload.clone();
        }

        /** Defensive copy of the payload. */
        @Override
        public byte[] payload()
        {
            return payload.clone();
        }

        public int payloadSize()
        {
            return payload.length;
        }

        @Override
        public boolean equals(Object other)
        {
            if (this == other)
            {
                return true;
            }
            if (!(other instanceof Request request))
            {
                return false;
            }
            return codecVersion == request.codecVersion
                    && deviceId.equals(request.deviceId)
                    && pos.equals(request.pos)
                    && actionId.equals(request.actionId)
                    && java.util.Arrays.equals(payload, request.payload);
        }

        @Override
        public int hashCode()
        {
            int result = java.util.Objects.hash(deviceId, pos, actionId, codecVersion);
            return 31 * result + java.util.Arrays.hashCode(payload);
        }
    }

    /** Client -> server: one bounded batch of action requests. */
    public record ActionC2S(int protocolVersion, List<Request> requests, boolean valid)
    {
        public ActionC2S
        {
            requests = requests == null ? List.of() : List.copyOf(requests);
        }

        public static ActionC2S invalid()
        {
            return new ActionC2S(PROTOCOL_VERSION, List.of(), false);
        }

        public static ActionC2S invalid(int protocolVersion)
        {
            return new ActionC2S(protocolVersion, List.of(), false);
        }

        public static void encode(ActionC2S msg, FriendlyByteBuf buf)
        {
            buf.writeVarInt(msg.protocolVersion());
            List<Request> requests = msg.requests() == null ? List.of() : msg.requests();
            buf.writeVarInt(requests.size());
            for (Request request : requests)
            {
                buf.writeUtf(request.deviceId().toString(), MAX_ID_LENGTH);
                buf.writeBlockPos(request.pos());
                buf.writeUtf(request.actionId().toString(), MAX_ID_LENGTH);
                buf.writeVarInt(request.codecVersion());
                byte[] payload = request.payload();
                buf.writeVarInt(payload.length);
                buf.writeBytes(payload);
            }
        }

        public static ActionC2S decode(FriendlyByteBuf buf)
        {
            try
            {
                if (buf.readableBytes() > MAX_PACKET_BYTES)
                {
                    return invalid();
                }
                int protocol = buf.readVarInt();
                if (protocol != PROTOCOL_VERSION)
                {
                    return invalid(protocol);
                }
                int count = buf.readVarInt();
                if (count < 1 || count > MAX_BATCH_ACTIONS)
                {
                    return invalid();
                }
                List<Request> requests = new ArrayList<>(count);
                for (int index = 0; index < count; index++)
                {
                    String deviceText = buf.readUtf(MAX_ID_LENGTH);
                    BlockPos pos = buf.readBlockPos();
                    String actionText = buf.readUtf(MAX_ID_LENGTH);
                    int codecVersion = buf.readVarInt();
                    int length = buf.readVarInt();
                    if (length < 0 || length > MAX_PAYLOAD_BYTES)
                    {
                        return invalid();
                    }
                    byte[] payload = new byte[length];
                    buf.readBytes(payload);
                    NamespacedId deviceId = NamespacedId.parse(deviceText);
                    NamespacedId actionId = NamespacedId.parse(actionText);
                    requests.add(new Request(deviceId, pos, actionId, codecVersion, payload));
                }
                if (buf.readableBytes() != 0)
                {
                    return invalid();
                }
                return new ActionC2S(protocol, requests, true);
            }
            catch (RuntimeException error)
            {
                return invalid();
            }
        }

        public static void handle(ActionC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                try
                {
                    ServerPlayer player = context.getSender();
                    if (player == null || msg == null || !msg.valid())
                    {
                        return;
                    }
                    if (!remoteSupports(player.connection.connection))
                    {
                        return;
                    }
                    WorldDeviceActionServer.handle(player, msg);
                }
                catch (RuntimeException error)
                {
                    LOGGER.debug("world device action packet dropped: {}", error.toString());
                }
            });
            context.setPacketHandled(true);
        }
    }

    // ------------------------------------------------------------- S2C messages

    /** Server -> client: minimal acknowledgement for one action request. */
    public record AckS2C(int protocolVersion, NamespacedId deviceId, BlockPos pos,
                         NamespacedId actionId, WorldDeviceActionStatus status)
    {
        public static AckS2C invalid(int protocolVersion)
        {
            return new AckS2C(protocolVersion, null, null, null, null);
        }

        public boolean valid()
        {
            return protocolVersion == PROTOCOL_VERSION
                    && deviceId != null
                    && pos != null
                    && actionId != null
                    && status != null;
        }

        public static void encode(AckS2C msg, FriendlyByteBuf buf)
        {
            buf.writeVarInt(msg.protocolVersion());
            buf.writeUtf(msg.deviceId() == null ? "" : msg.deviceId().toString(),
                    MAX_ID_LENGTH);
            buf.writeBlockPos(msg.pos() == null ? BlockPos.ZERO : msg.pos());
            buf.writeUtf(msg.actionId() == null ? "" : msg.actionId().toString(),
                    MAX_ID_LENGTH);
            buf.writeVarInt(msg.status() == null ? -1 : msg.status().wire());
        }

        public static AckS2C decode(FriendlyByteBuf buf)
        {
            try
            {
                if (buf.readableBytes() > MAX_PACKET_BYTES)
                {
                    return invalid(-1);
                }
                int protocol = buf.readVarInt();
                if (protocol != PROTOCOL_VERSION)
                {
                    return invalid(protocol);
                }
                String deviceText = buf.readUtf(MAX_ID_LENGTH);
                BlockPos pos = buf.readBlockPos();
                String actionText = buf.readUtf(MAX_ID_LENGTH);
                int wire = buf.readVarInt();
                WorldDeviceActionStatus status = WorldDeviceActionStatus.fromWire(wire);
                if (status == null || buf.readableBytes() != 0)
                {
                    return invalid(protocol);
                }
                return new AckS2C(protocol, NamespacedId.parse(deviceText), pos,
                        NamespacedId.parse(actionText), status);
            }
            catch (RuntimeException error)
            {
                return invalid(PROTOCOL_VERSION);
            }
        }

        public static void handle(AckS2C msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                try
                {
                    if (msg == null || !msg.valid())
                    {
                        return;
                    }
                    WorldDeviceActionAcks.accept(msg);
                }
                catch (RuntimeException error)
                {
                    LOGGER.debug("world device ack packet dropped: {}", error.toString());
                }
            });
            context.setPacketHandled(true);
        }
    }

    // ------------------------------------------------------------- send helpers

    /** Sends one P4a action envelope (single-request batch) to the server. */
    public static void sendAction(WorldDeviceActionEnvelope envelope)
    {
        if (envelope == null)
        {
            return;
        }
        try
        {
            sendRequest(new Request(envelope.deviceId(), envelope.pos(),
                    envelope.actionId(), envelope.payloadCodecVersion(),
                    envelope.payload()));
        }
        catch (RuntimeException error)
        {
            LOGGER.debug("world device action not sent: {}", error.toString());
        }
    }

    /**
     * Sends one action intent built from raw parts. Invalid input is dropped
     * safely on the client; the server re-validates everything.
     */
    public static void sendAction(NamespacedId deviceId, BlockPos pos,
                                  NamespacedId actionId, int codecVersion, byte[] payload)
    {
        try
        {
            sendRequest(new Request(deviceId, pos, actionId, codecVersion, payload));
        }
        catch (RuntimeException error)
        {
            LOGGER.debug("world device action not sent: {}", error.toString());
        }
    }

    /** Sends a bounded batch of action intents; null entries are dropped. */
    public static void sendActions(List<Request> requests)
    {
        if (requests == null || requests.isEmpty())
        {
            return;
        }
        if (requests.size() > MAX_BATCH_ACTIONS)
        {
            LOGGER.debug("world device action batch dropped: {} requests exceed limit {}",
                    requests.size(), MAX_BATCH_ACTIONS);
            return;
        }
        List<Request> bounded = new ArrayList<>();
        for (Request request : requests)
        {
            if (request != null)
            {
                bounded.add(request);
            }
        }
        if (bounded.isEmpty())
        {
            return;
        }
        ActionC2S message = new ActionC2S(PROTOCOL_VERSION, bounded, true);
        if (!fitsWireLimit(message))
        {
            LOGGER.debug("world device action batch dropped: exceeds {} bytes",
                    MAX_PACKET_BYTES);
            return;
        }
        try
        {
            CHANNEL.send(PacketDistributor.SERVER.noArg(), message);
        }
        catch (RuntimeException error)
        {
            LOGGER.debug("world device action batch not sent: {}", error.toString());
        }
    }

    private static void sendRequest(Request request)
    {
        if (request == null)
        {
            return;
        }
        ActionC2S message = new ActionC2S(PROTOCOL_VERSION, List.of(request), true);
        if (!fitsWireLimit(message))
        {
            return;
        }
        CHANNEL.send(PacketDistributor.SERVER.noArg(), message);
    }

    /** Server -> one player: minimal action acknowledgement. */
    public static void sendAck(ServerPlayer player, AckS2C ack)
    {
        if (player == null || ack == null || !ack.valid())
        {
            return;
        }
        if (!remoteSupports(player.connection.connection))
        {
            return;
        }
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), ack);
    }

    private static boolean fitsWireLimit(ActionC2S message)
    {
        try
        {
            FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
            ActionC2S.encode(message, buf);
            return buf.readableBytes() <= MAX_PACKET_BYTES;
        }
        catch (RuntimeException error)
        {
            return false;
        }
    }
}
