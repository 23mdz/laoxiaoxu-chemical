package com.chemical.guide;

import com.chemical.ChemicalMod;
import com.chemical.core.guide.GuideAckStatus;
import com.chemical.core.guide.GuideAction;
import com.chemical.core.guide.GuideClientSession;
import com.chemical.core.guide.GuideProgressKey;
import com.chemical.core.guide.GuideProgressModel;
import com.chemical.core.guide.GuideState;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.network.ConnectionData;
import net.minecraftforge.network.MCRegisterPacketHandler;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkHooks;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Optional {@code chemical:guide} channel (protocol {@value #PROTOCOL}) for
 * server-authoritative guide progress (ADR-001 D6, §8.3).
 *
 * <p>The existing {@code chemical:main} channel and its packet ids are left
 * untouched. This channel is registered with permissive version predicates so
 * a different guide-protocol version or a missing channel does not kill the
 * connection at Forge's handshake; the actual capability and version are read
 * from the remote channel map ({@link #remoteSupport(Connection)}) and only an
 * exact {@value #PROTOCOL} peer receives or sends messages. That makes an old
 * peer fall back to its own local progress and a mismatched peer show an error
 * state instead of silently using local progress.</p>
 *
 * <p>All client-to-server packets are bounded (strings, page range, op id,
 * batch size and total payload ≤ {@value #MAX_PACKET_BYTES} bytes). Decoders
 * catch malformed/truncated input and return inert placeholders (null action,
 * invalid flag or protocol mismatch) that handlers ignore, so a broken packet
 * never throws into the connection. Server/client handlers switch to the game
 * thread through {@link NetworkEvent.Context#enqueueWork(Runnable)}.</p>
 */
public final class GuideNetwork
{
    /** Wire protocol version of the guide channel. */
    public static final String PROTOCOL = "1";
    /** Numeric protocol version carried in S2C packets. */
    public static final int PROTOCOL_VERSION = GuideClientSession.PROTOCOL_VERSION;
    /** Dedicated optional channel; the main channel is unchanged. */
    public static final ResourceLocation CHANNEL_NAME =
            ResourceLocation.fromNamespaceAndPath(ChemicalMod.MODID, "guide");

    public static final int MAX_PACK_ID_LENGTH = GuideProgressKey.MAX_PACK_ID_LENGTH;
    public static final int MAX_GUIDE_ID_LENGTH = GuideProgressKey.MAX_GUIDE_ID_LENGTH;
    public static final int MAX_OP_ID_LENGTH = GuideProgressKey.MAX_OP_ID_LENGTH;
    /** Maximum C2S payload accepted by the legacy import (ADR §8.4). */
    public static final int MAX_BATCH_ENTRIES = 32;
    /** Maximum C2S payload size in bytes (ADR §8.4). */
    public static final int MAX_PACKET_BYTES = 8192;
    /** Maximum entries in one hello/snapshot (bounded by the player store). */
    public static final int MAX_ENTRIES = GuideProgressModel.MAX_ENTRIES;

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            CHANNEL_NAME, () -> PROTOCOL, version -> true, version -> true);

    private GuideNetwork()
    {
    }

    /** Registers the six P2b messages exactly once. */
    public static void init()
    {
        CHANNEL.registerMessage(1, GuideHelloS2C.class, GuideHelloS2C::encode,
                GuideHelloS2C::decode, GuideHelloS2C::handle);
        CHANNEL.registerMessage(2, GuideSnapshotS2C.class, GuideSnapshotS2C::encode,
                GuideSnapshotS2C::decode, GuideSnapshotS2C::handle);
        CHANNEL.registerMessage(3, GuideUpdateC2S.class, GuideUpdateC2S::encode,
                GuideUpdateC2S::decode, GuideUpdateC2S::handle);
        CHANNEL.registerMessage(4, GuideAckS2C.class, GuideAckS2C::encode,
                GuideAckS2C::decode, GuideAckS2C::handle);
        CHANNEL.registerMessage(5, GuideLegacyImportC2S.class, GuideLegacyImportC2S::encode,
                GuideLegacyImportC2S::decode, GuideLegacyImportC2S::handle);
        CHANNEL.registerMessage(6, GuideLegacyImportAckS2C.class, GuideLegacyImportAckS2C::encode,
                GuideLegacyImportAckS2C::decode, GuideLegacyImportAckS2C::handle);
    }

    // ------------------------------------------------------------- capability

    /** Capability of one remote peer for the guide channel. */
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
        if (connection == null) return RemoteSupport.ABSENT;
        ConnectionData data = NetworkHooks.getConnectionData(connection);
        if (data != null)
        {
            String version = data.getChannels().get(CHANNEL_NAME);
            if (version != null)
                return PROTOCOL.equals(version) ? RemoteSupport.PRESENT : RemoteSupport.MISMATCH;
        }
        MCRegisterPacketHandler.ChannelList list = NetworkHooks.getChannelList(connection);
        if (list != null && list.getRemoteLocations().contains(CHANNEL_NAME))
            return RemoteSupport.MISMATCH;
        return RemoteSupport.ABSENT;
    }

    public static boolean remoteSupports(Connection connection)
    {
        return remoteSupport(connection) == RemoteSupport.PRESENT;
    }

    // ------------------------------------------------------------- S2C messages

    /** Server -> client environment, status revision and enabled guide catalog. */
    public record GuideHelloS2C(int protocolVersion, GuideState state, long statusRevision,
                                boolean legacyImportAllowed, List<GuideInfo> guides)
    {
        public record GuideInfo(String packId, String guideId, int guideVersion,
                                int pageCount, long digest)
        {
        }

        public static GuideHelloS2C invalid(int protocolVersion)
        {
            return new GuideHelloS2C(protocolVersion, null, 0L, false, List.of());
        }

        public static void encode(GuideHelloS2C msg, FriendlyByteBuf buf)
        {
            buf.writeVarInt(msg.protocolVersion());
            buf.writeByte(msg.state() == null ? GuideState.ERROR.wire() : msg.state().wire());
            buf.writeVarLong(msg.statusRevision());
            buf.writeBoolean(msg.legacyImportAllowed());
            List<GuideInfo> guides = msg.guides() == null ? List.of() : msg.guides();
            buf.writeVarInt(guides.size());
            for (GuideInfo guide : guides)
            {
                buf.writeUtf(guide.packId(), MAX_PACK_ID_LENGTH);
                buf.writeUtf(guide.guideId(), MAX_GUIDE_ID_LENGTH);
                buf.writeVarInt(guide.guideVersion());
                buf.writeVarInt(guide.pageCount());
                buf.writeLong(guide.digest());
            }
        }

        public static GuideHelloS2C decode(FriendlyByteBuf buf)
        {
            int protocol = buf.readVarInt();
            if (protocol != PROTOCOL_VERSION) return invalid(protocol);
            try
            {
                GuideState state = GuideState.fromWire(buf.readUnsignedByte());
                if (state == null) return invalid(protocol);
                long statusRevision = buf.readVarLong();
                boolean importAllowed = buf.readBoolean();
                int count = buf.readVarInt();
                if (count < 0 || count > MAX_ENTRIES) return invalid(protocol);
                List<GuideInfo> guides = new ArrayList<>(count);
                for (int index = 0; index < count; index++)
                {
                    String packId = buf.readUtf(MAX_PACK_ID_LENGTH);
                    String guideId = buf.readUtf(MAX_GUIDE_ID_LENGTH);
                    int guideVersion = buf.readVarInt();
                    int pageCount = buf.readVarInt();
                    long digest = buf.readLong();
                    new GuideProgressKey(packId, guideId, guideVersion);
                    if (pageCount < 1 || pageCount > GuideProgressModel.MAX_PAGE)
                        return invalid(protocol);
                    guides.add(new GuideInfo(packId, guideId, guideVersion, pageCount, digest));
                }
                if (buf.readableBytes() != 0) return invalid(protocol);
                return new GuideHelloS2C(protocol, state, statusRevision, importAllowed, guides);
            }
            catch (RuntimeException e)
            {
                return invalid(protocol);
            }
        }

        public static void handle(GuideHelloS2C msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                if (msg == null || msg.protocolVersion() != PROTOCOL_VERSION
                        || msg.state() == null) return;
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> com.chemical.client.GuideClientSync.acceptHello(msg));
            });
            context.setPacketHandled(true);
        }
    }

    /** Server -> client full progress snapshot for the current player. */
    public record GuideSnapshotS2C(int protocolVersion, List<Entry> entries)
    {
        public record Entry(String packId, String guideId, int guideVersion,
                            int revision, int lastPage, boolean completed, boolean skipped)
        {
        }

        public static GuideSnapshotS2C invalid(int protocolVersion)
        {
            return new GuideSnapshotS2C(protocolVersion, List.of());
        }

        public static void encode(GuideSnapshotS2C msg, FriendlyByteBuf buf)
        {
            buf.writeVarInt(msg.protocolVersion());
            List<Entry> entries = msg.entries() == null ? List.of() : msg.entries();
            buf.writeVarInt(entries.size());
            for (Entry entry : entries)
            {
                buf.writeUtf(entry.packId(), MAX_PACK_ID_LENGTH);
                buf.writeUtf(entry.guideId(), MAX_GUIDE_ID_LENGTH);
                buf.writeVarInt(entry.guideVersion());
                buf.writeVarInt(entry.revision());
                buf.writeVarInt(entry.lastPage());
                buf.writeBoolean(entry.completed());
                buf.writeBoolean(entry.skipped());
            }
        }

        public static GuideSnapshotS2C decode(FriendlyByteBuf buf)
        {
            int protocol = buf.readVarInt();
            if (protocol != PROTOCOL_VERSION) return invalid(protocol);
            try
            {
                int count = buf.readVarInt();
                if (count < 0 || count > MAX_ENTRIES) return invalid(protocol);
                List<Entry> entries = new ArrayList<>(count);
                for (int index = 0; index < count; index++)
                {
                    String packId = buf.readUtf(MAX_PACK_ID_LENGTH);
                    String guideId = buf.readUtf(MAX_GUIDE_ID_LENGTH);
                    int guideVersion = buf.readVarInt();
                    int revision = buf.readVarInt();
                    int lastPage = buf.readVarInt();
                    boolean completed = buf.readBoolean();
                    boolean skipped = buf.readBoolean();
                    new GuideProgressKey(packId, guideId, guideVersion);
                    if (revision < 0 || lastPage < 0 || lastPage >= GuideProgressModel.MAX_PAGE)
                        return invalid(protocol);
                    entries.add(new Entry(packId, guideId, guideVersion, revision, lastPage,
                            completed, skipped));
                }
                if (buf.readableBytes() != 0) return invalid(protocol);
                return new GuideSnapshotS2C(protocol, entries);
            }
            catch (RuntimeException e)
            {
                return invalid(protocol);
            }
        }

        public static void handle(GuideSnapshotS2C msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                if (msg == null || msg.protocolVersion() != PROTOCOL_VERSION) return;
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> com.chemical.client.GuideClientSync.acceptSnapshot(msg));
            });
            context.setPacketHandled(true);
        }
    }

    /** Server -> client result of one update. */
    public record GuideAckS2C(int protocolVersion, String packId, String guideId, int guideVersion,
                              GuideAckStatus status, int revision, int lastPage,
                              boolean completed, boolean skipped)
    {
        public static GuideAckS2C invalid(int protocolVersion)
        {
            return new GuideAckS2C(protocolVersion, "", "", 0, null, 0, 0, false, false);
        }

        public static void encode(GuideAckS2C msg, FriendlyByteBuf buf)
        {
            buf.writeVarInt(msg.protocolVersion());
            buf.writeUtf(msg.packId() == null ? "" : msg.packId(), MAX_PACK_ID_LENGTH);
            buf.writeUtf(msg.guideId() == null ? "" : msg.guideId(), MAX_GUIDE_ID_LENGTH);
            buf.writeVarInt(msg.guideVersion());
            buf.writeByte(msg.status() == null ? GuideAckStatus.INVALID.wire() : msg.status().wire());
            buf.writeVarInt(msg.revision());
            buf.writeVarInt(msg.lastPage());
            buf.writeBoolean(msg.completed());
            buf.writeBoolean(msg.skipped());
        }

        public static GuideAckS2C decode(FriendlyByteBuf buf)
        {
            int protocol = buf.readVarInt();
            if (protocol != PROTOCOL_VERSION) return invalid(protocol);
            try
            {
                String packId = buf.readUtf(MAX_PACK_ID_LENGTH);
                String guideId = buf.readUtf(MAX_GUIDE_ID_LENGTH);
                int guideVersion = buf.readVarInt();
                GuideAckStatus status = GuideAckStatus.fromWire(buf.readUnsignedByte());
                int revision = buf.readVarInt();
                int lastPage = buf.readVarInt();
                boolean completed = buf.readBoolean();
                boolean skipped = buf.readBoolean();
                if (status == null || buf.readableBytes() != 0) return invalid(protocol);
                new GuideProgressKey(packId, guideId, guideVersion);
                if (revision < 0 || lastPage < 0 || lastPage >= GuideProgressModel.MAX_PAGE)
                    return invalid(protocol);
                return new GuideAckS2C(protocol, packId, guideId, guideVersion, status,
                        revision, lastPage, completed, skipped);
            }
            catch (RuntimeException e)
            {
                return invalid(protocol);
            }
        }

        public static void handle(GuideAckS2C msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                if (msg == null || msg.protocolVersion() != PROTOCOL_VERSION || msg.status() == null)
                    return;
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> com.chemical.client.GuideClientSync.acceptAck(msg));
            });
            context.setPacketHandled(true);
        }
    }

    // ------------------------------------------------------------- C2S messages

    /** Client -> server: one player action with its base revision and op id. */
    public record GuideUpdateC2S(String packId, String guideId, int guideVersion, int baseRevision,
                                 String opId, GuideAction action, int lastPage,
                                 boolean completed, boolean skipped)
    {
        public static GuideUpdateC2S invalid()
        {
            return new GuideUpdateC2S("", "", 0, -1, "", null, -1, false, false);
        }

        public static void encode(GuideUpdateC2S msg, FriendlyByteBuf buf)
        {
            buf.writeUtf(msg.packId(), MAX_PACK_ID_LENGTH);
            buf.writeUtf(msg.guideId(), MAX_GUIDE_ID_LENGTH);
            buf.writeVarInt(msg.guideVersion());
            buf.writeVarInt(msg.baseRevision());
            buf.writeUtf(msg.opId(), MAX_OP_ID_LENGTH);
            buf.writeByte(msg.action().wire());
            buf.writeVarInt(msg.lastPage());
            buf.writeBoolean(msg.completed());
            buf.writeBoolean(msg.skipped());
        }

        public static GuideUpdateC2S decode(FriendlyByteBuf buf)
        {
            try
            {
                if (buf.readableBytes() > MAX_PACKET_BYTES) return invalid();
                String packId = buf.readUtf(MAX_PACK_ID_LENGTH);
                String guideId = buf.readUtf(MAX_GUIDE_ID_LENGTH);
                int guideVersion = buf.readVarInt();
                int baseRevision = buf.readVarInt();
                String opId = buf.readUtf(MAX_OP_ID_LENGTH);
                GuideAction action = GuideAction.fromWire(buf.readUnsignedByte());
                int lastPage = buf.readVarInt();
                boolean completed = buf.readBoolean();
                boolean skipped = buf.readBoolean();
                if (buf.readableBytes() != 0 || action == null) return invalid();
                new GuideProgressKey(packId, guideId, guideVersion);
                if (baseRevision < 0 || lastPage < 0 || !GuideProgressKey.isValidOpId(opId))
                    return invalid();
                return new GuideUpdateC2S(packId, guideId, guideVersion, baseRevision, opId,
                        action, lastPage, completed, skipped);
            }
            catch (RuntimeException e)
            {
                return invalid();
            }
        }

        public static void handle(GuideUpdateC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                ServerPlayer player = context.getSender();
                if (player == null || msg == null || msg.action() == null) return;
                GuideServer.handleUpdate(player, msg);
            });
            context.setPacketHandled(true);
        }
    }

    /** Client -> server: one-time upload of legacy local progress entries. */
    public record GuideLegacyImportC2S(List<Entry> entries, boolean valid)
    {
        public record Entry(String packId, String guideId, int guideVersion,
                            int lastPage, boolean completed, boolean skipped)
        {
        }

        public static GuideLegacyImportC2S invalid()
        {
            return new GuideLegacyImportC2S(List.of(), false);
        }

        public static void encode(GuideLegacyImportC2S msg, FriendlyByteBuf buf)
        {
            List<Entry> entries = msg.entries() == null ? List.of() : msg.entries();
            buf.writeVarInt(entries.size());
            for (Entry entry : entries)
            {
                buf.writeUtf(entry.packId(), MAX_PACK_ID_LENGTH);
                buf.writeUtf(entry.guideId(), MAX_GUIDE_ID_LENGTH);
                buf.writeVarInt(entry.guideVersion());
                buf.writeVarInt(entry.lastPage());
                buf.writeBoolean(entry.completed());
                buf.writeBoolean(entry.skipped());
            }
        }

        public static GuideLegacyImportC2S decode(FriendlyByteBuf buf)
        {
            try
            {
                if (buf.readableBytes() > MAX_PACKET_BYTES) return invalid();
                int count = buf.readVarInt();
                if (count < 0 || count > MAX_BATCH_ENTRIES) return invalid();
                List<Entry> entries = new ArrayList<>(count);
                for (int index = 0; index < count; index++)
                {
                    String packId = buf.readUtf(MAX_PACK_ID_LENGTH);
                    String guideId = buf.readUtf(MAX_GUIDE_ID_LENGTH);
                    int guideVersion = buf.readVarInt();
                    int lastPage = buf.readVarInt();
                    boolean completed = buf.readBoolean();
                    boolean skipped = buf.readBoolean();
                    new GuideProgressKey(packId, guideId, guideVersion);
                    if (lastPage < 0 || lastPage >= GuideProgressModel.MAX_PAGE)
                        return invalid();
                    entries.add(new Entry(packId, guideId, guideVersion, lastPage,
                            completed, skipped));
                }
                if (buf.readableBytes() != 0) return invalid();
                return new GuideLegacyImportC2S(entries, true);
            }
            catch (RuntimeException e)
            {
                return invalid();
            }
        }

        public static void handle(GuideLegacyImportC2S msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                ServerPlayer player = context.getSender();
                if (player == null || msg == null || !msg.valid()) return;
                GuideServer.handleLegacyImport(player, msg);
            });
            context.setPacketHandled(true);
        }
    }

    /** Server -> client result of one legacy import request. */
    public record GuideLegacyImportAckS2C(int protocolVersion, boolean allowed,
                                          boolean alreadyImported, int imported, int skipped)
    {
        public static GuideLegacyImportAckS2C invalid(int protocolVersion)
        {
            return new GuideLegacyImportAckS2C(protocolVersion, false, false, 0, 0);
        }

        public static void encode(GuideLegacyImportAckS2C msg, FriendlyByteBuf buf)
        {
            buf.writeVarInt(msg.protocolVersion());
            buf.writeBoolean(msg.allowed());
            buf.writeBoolean(msg.alreadyImported());
            buf.writeVarInt(msg.imported());
            buf.writeVarInt(msg.skipped());
        }

        public static GuideLegacyImportAckS2C decode(FriendlyByteBuf buf)
        {
            int protocol = buf.readVarInt();
            if (protocol != PROTOCOL_VERSION) return invalid(protocol);
            try
            {
                boolean allowed = buf.readBoolean();
                boolean already = buf.readBoolean();
                int imported = buf.readVarInt();
                int skipped = buf.readVarInt();
                if (buf.readableBytes() != 0 || imported < 0 || skipped < 0
                        || imported > MAX_ENTRIES || skipped > MAX_ENTRIES)
                    return invalid(protocol);
                return new GuideLegacyImportAckS2C(protocol, allowed, already, imported, skipped);
            }
            catch (RuntimeException e)
            {
                return invalid(protocol);
            }
        }

        public static void handle(GuideLegacyImportAckS2C msg, Supplier<NetworkEvent.Context> ctx)
        {
            NetworkEvent.Context context = ctx.get();
            context.enqueueWork(() ->
            {
                if (msg == null || msg.protocolVersion() != PROTOCOL_VERSION) return;
                DistExecutor.unsafeRunWhenOn(Dist.CLIENT,
                        () -> () -> com.chemical.client.GuideClientSync.acceptLegacyImportAck(msg));
            });
            context.setPacketHandled(true);
        }
    }

    // ------------------------------------------------------------- send helpers

    public static void sendHello(ServerPlayer player, GuideHelloS2C msg)
    {
        if (player == null || msg == null || !remoteSupports(player.connection.connection)) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
    }

    public static void sendSnapshot(ServerPlayer player, GuideSnapshotS2C msg)
    {
        if (player == null || msg == null || !remoteSupports(player.connection.connection)) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
    }

    public static void sendAck(ServerPlayer player, GuideAckS2C msg)
    {
        if (player == null || msg == null || !remoteSupports(player.connection.connection)) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
    }

    public static void sendLegacyImportAck(ServerPlayer player, GuideLegacyImportAckS2C msg)
    {
        if (player == null || msg == null || !remoteSupports(player.connection.connection)) return;
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
    }

    public static void sendUpdate(GuideUpdateC2S msg)
    {
        if (msg == null || msg.action() == null) return;
        CHANNEL.send(PacketDistributor.SERVER.noArg(), msg);
    }

    public static void sendLegacyImport(GuideLegacyImportC2S msg)
    {
        if (msg == null || !msg.valid()) return;
        CHANNEL.send(PacketDistributor.SERVER.noArg(), msg);
    }
}
