package com.chemical.world.network;

import com.chemical.api.NamespacedId;
import com.chemical.guide.GuideNetwork;
import com.chemical.network.ChemicalNetwork;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4b-2a world-device action wire codec and acknowledgement tests: bounded
 * batches, the 8 KiB payload ceiling, protocol checks, malformed/truncated
 * input safety and the optional-channel separation from {@code chemical:main}
 * and {@code chemical:guide}.
 */
class WorldDeviceActionNetworkTest
{
    private static final NamespacedId DEVICE = NamespacedId.parse("testindustry:retort");
    private static final NamespacedId ACTION = NamespacedId.parse("testindustry:open");
    private static final BlockPos POS = new BlockPos(3, 64, -7);

    private static FriendlyByteBuf buffer()
    {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    private static WorldDeviceActionNetwork.Request request(byte[] payload)
    {
        return new WorldDeviceActionNetwork.Request(DEVICE, POS, ACTION, 1, payload);
    }

    @BeforeEach
    void clearAcks()
    {
        WorldDeviceActionAcks.clear();
    }

    @Test
    void actionProtocolKeepsTheMainAndGuideProtocolsUnchanged()
    {
        assertEquals("1", WorldDeviceActionNetwork.PROTOCOL);
        assertEquals(1, WorldDeviceActionNetwork.PROTOCOL_VERSION);
        assertEquals("1", ChemicalNetwork.PROTOCOL);
        assertEquals("1", GuideNetwork.PROTOCOL);
        assertEquals(1, GuideNetwork.PROTOCOL_VERSION);
        assertEquals(WorldDeviceActionNetwork.MAX_PAYLOAD_BYTES, 8 * 1024);
        assertEquals(WorldDeviceActionNetwork.MAX_BATCH_ACTIONS, 8);
    }

    @Test
    void maximumPayloadRequestRoundTripsWithinThePacketBound()
    {
        byte[] payload = new byte[WorldDeviceActionNetwork.MAX_PAYLOAD_BYTES];
        for (int index = 0; index < payload.length; index++)
        {
            payload[index] = (byte) (index * 31);
        }
        WorldDeviceActionNetwork.Request request = request(payload);
        WorldDeviceActionNetwork.ActionC2S message = new WorldDeviceActionNetwork.ActionC2S(
                WorldDeviceActionNetwork.PROTOCOL_VERSION, List.of(request), true);
        FriendlyByteBuf buf = buffer();
        WorldDeviceActionNetwork.ActionC2S.encode(message, buf);

        assertTrue(buf.readableBytes() <= WorldDeviceActionNetwork.MAX_PACKET_BYTES,
                "a maximum payload must still fit the wire bound");
        WorldDeviceActionNetwork.ActionC2S decoded =
                WorldDeviceActionNetwork.ActionC2S.decode(buf);

        assertTrue(decoded.valid());
        assertEquals(1, decoded.requests().size());
        assertEquals(request, decoded.requests().get(0));
        assertTrue(java.util.Arrays.equals(payload,
                decoded.requests().get(0).payload()));
    }

    @Test
    void batchAtTheCeilingRoundTrips()
    {
        List<WorldDeviceActionNetwork.Request> requests = new ArrayList<>();
        for (int index = 0; index < WorldDeviceActionNetwork.MAX_BATCH_ACTIONS; index++)
        {
            requests.add(new WorldDeviceActionNetwork.Request(DEVICE,
                    POS.offset(index, 0, 0), ACTION, 1,
                    new byte[]{(byte) index}));
        }
        WorldDeviceActionNetwork.ActionC2S message = new WorldDeviceActionNetwork.ActionC2S(
                WorldDeviceActionNetwork.PROTOCOL_VERSION, requests, true);
        FriendlyByteBuf buf = buffer();
        WorldDeviceActionNetwork.ActionC2S.encode(message, buf);

        WorldDeviceActionNetwork.ActionC2S decoded =
                WorldDeviceActionNetwork.ActionC2S.decode(buf);

        assertTrue(decoded.valid());
        assertEquals(requests, decoded.requests());
    }

    @Test
    void malformedOrOversizedActionPacketsDecodeToAnInvalidPlaceholder()
    {
        FriendlyByteBuf wrongProtocol = buffer();
        wrongProtocol.writeVarInt(2);
        wrongProtocol.writeVarInt(1);
        WorldDeviceActionNetwork.ActionC2S wrongProtocolDecoded =
                WorldDeviceActionNetwork.ActionC2S.decode(wrongProtocol);
        assertFalse(wrongProtocolDecoded.valid());
        assertEquals(2, wrongProtocolDecoded.protocolVersion());

        FriendlyByteBuf empty = buffer();
        empty.writeVarInt(WorldDeviceActionNetwork.PROTOCOL_VERSION);
        empty.writeVarInt(0);
        assertFalse(WorldDeviceActionNetwork.ActionC2S.decode(empty).valid());

        FriendlyByteBuf tooMany = buffer();
        tooMany.writeVarInt(WorldDeviceActionNetwork.PROTOCOL_VERSION);
        tooMany.writeVarInt(WorldDeviceActionNetwork.MAX_BATCH_ACTIONS + 1);
        assertFalse(WorldDeviceActionNetwork.ActionC2S.decode(tooMany).valid());

        FriendlyByteBuf oversizedPayload = buffer();
        oversizedPayload.writeVarInt(WorldDeviceActionNetwork.PROTOCOL_VERSION);
        oversizedPayload.writeVarInt(1);
        oversizedPayload.writeUtf(DEVICE.toString(),
                WorldDeviceActionNetwork.MAX_ID_LENGTH);
        oversizedPayload.writeBlockPos(POS);
        oversizedPayload.writeUtf(ACTION.toString(),
                WorldDeviceActionNetwork.MAX_ID_LENGTH);
        oversizedPayload.writeVarInt(1);
        oversizedPayload.writeVarInt(WorldDeviceActionNetwork.MAX_PAYLOAD_BYTES + 1);
        assertFalse(WorldDeviceActionNetwork.ActionC2S.decode(oversizedPayload).valid());

        FriendlyByteBuf truncated = buffer();
        truncated.writeVarInt(WorldDeviceActionNetwork.PROTOCOL_VERSION);
        truncated.writeVarInt(1);
        truncated.writeUtf(DEVICE.toString(),
                WorldDeviceActionNetwork.MAX_ID_LENGTH);
        assertFalse(WorldDeviceActionNetwork.ActionC2S.decode(truncated).valid());

        FriendlyByteBuf invalidId = buffer();
        invalidId.writeVarInt(WorldDeviceActionNetwork.PROTOCOL_VERSION);
        invalidId.writeVarInt(1);
        invalidId.writeUtf("Bad:Id", WorldDeviceActionNetwork.MAX_ID_LENGTH);
        invalidId.writeBlockPos(POS);
        invalidId.writeUtf(ACTION.toString(), WorldDeviceActionNetwork.MAX_ID_LENGTH);
        invalidId.writeVarInt(1);
        invalidId.writeVarInt(0);
        assertFalse(WorldDeviceActionNetwork.ActionC2S.decode(invalidId).valid());

        FriendlyByteBuf trailing = buffer();
        WorldDeviceActionNetwork.ActionC2S.encode(new WorldDeviceActionNetwork.ActionC2S(
                WorldDeviceActionNetwork.PROTOCOL_VERSION, List.of(request(new byte[0])), true),
                trailing);
        trailing.writeByte(0);
        assertFalse(WorldDeviceActionNetwork.ActionC2S.decode(trailing).valid());

        FriendlyByteBuf wholePacketTooLarge = buffer();
        wholePacketTooLarge.writeBytes(
                new byte[WorldDeviceActionNetwork.MAX_PACKET_BYTES + 1]);
        assertFalse(WorldDeviceActionNetwork.ActionC2S.decode(wholePacketTooLarge).valid());
    }

    @Test
    void wrongOwnerActionIdIsKeptForServerSideRejection()
    {
        NamespacedId other = NamespacedId.parse("otherowner:open");
        WorldDeviceActionNetwork.ActionC2S message = new WorldDeviceActionNetwork.ActionC2S(
                WorldDeviceActionNetwork.PROTOCOL_VERSION,
                List.of(new WorldDeviceActionNetwork.Request(DEVICE, POS, other, 1,
                        new byte[0])), true);
        FriendlyByteBuf buf = buffer();
        WorldDeviceActionNetwork.ActionC2S.encode(message, buf);

        WorldDeviceActionNetwork.ActionC2S decoded =
                WorldDeviceActionNetwork.ActionC2S.decode(buf);

        assertTrue(decoded.valid());
        assertEquals(other, decoded.requests().get(0).actionId());
    }

    @Test
    void requestCopiesPayloadAndRejectsInvalidParts()
    {
        byte[] input = {1, 2, 3};
        WorldDeviceActionNetwork.Request request = request(input);
        input[0] = 9;
        assertEquals(1, request.payload()[0]);
        byte[] output = request.payload();
        output[0] = 7;
        assertEquals(1, request.payload()[0]);
        assertEquals(3, request.payloadSize());

        assertEquals(request, request(new byte[]{1, 2, 3}));
        assertNotEquals(request, request(new byte[]{1, 2, 4}));

        assertThrows(IllegalArgumentException.class,
                () -> new WorldDeviceActionNetwork.Request(null, POS, ACTION, 1,
                        new byte[0]));
        assertThrows(IllegalArgumentException.class,
                () -> new WorldDeviceActionNetwork.Request(DEVICE, null, ACTION, 1,
                        new byte[0]));
        assertThrows(IllegalArgumentException.class,
                () -> new WorldDeviceActionNetwork.Request(DEVICE, POS, null, 1,
                        new byte[0]));
        assertThrows(IllegalArgumentException.class,
                () -> new WorldDeviceActionNetwork.Request(DEVICE, POS, ACTION, 1,
                        null));
        assertThrows(IllegalArgumentException.class,
                () -> request(new byte[WorldDeviceActionNetwork.MAX_PAYLOAD_BYTES + 1]));
    }

    @Test
    void everyAcknowledgementStatusRoundTrips()
    {
        for (WorldDeviceActionStatus status : WorldDeviceActionStatus.values())
        {
            WorldDeviceActionNetwork.AckS2C ack = new WorldDeviceActionNetwork.AckS2C(
                    WorldDeviceActionNetwork.PROTOCOL_VERSION, DEVICE, POS, ACTION, status);
            FriendlyByteBuf buf = buffer();
            WorldDeviceActionNetwork.AckS2C.encode(ack, buf);
            WorldDeviceActionNetwork.AckS2C decoded =
                    WorldDeviceActionNetwork.AckS2C.decode(buf);
            assertTrue(decoded.valid());
            assertEquals(ack, decoded);
            assertEquals(status, WorldDeviceActionStatus.fromWire(status.wire()));
            assertEquals(status == WorldDeviceActionStatus.OK, status.accepted());
        }
        assertNull(WorldDeviceActionStatus.fromWire(-1));
        assertNull(WorldDeviceActionStatus.fromWire(99));
        assertEquals(WorldDeviceActionStatus.values().length,
                java.util.Arrays.stream(WorldDeviceActionStatus.values())
                        .map(WorldDeviceActionStatus::wire).distinct().count());
    }

    @Test
    void malformedAcknowledgementsDecodeToAnInvalidPlaceholder()
    {
        FriendlyByteBuf wrongProtocol = buffer();
        WorldDeviceActionNetwork.AckS2C.encode(new WorldDeviceActionNetwork.AckS2C(2,
                DEVICE, POS, ACTION, WorldDeviceActionStatus.OK), wrongProtocol);
        assertFalse(WorldDeviceActionNetwork.AckS2C.decode(wrongProtocol).valid());

        FriendlyByteBuf unknownStatus = buffer();
        unknownStatus.writeVarInt(WorldDeviceActionNetwork.PROTOCOL_VERSION);
        unknownStatus.writeUtf(DEVICE.toString(), WorldDeviceActionNetwork.MAX_ID_LENGTH);
        unknownStatus.writeBlockPos(POS);
        unknownStatus.writeUtf(ACTION.toString(), WorldDeviceActionNetwork.MAX_ID_LENGTH);
        unknownStatus.writeVarInt(99);
        assertFalse(WorldDeviceActionNetwork.AckS2C.decode(unknownStatus).valid());

        FriendlyByteBuf trailing = buffer();
        WorldDeviceActionNetwork.AckS2C.encode(new WorldDeviceActionNetwork.AckS2C(
                WorldDeviceActionNetwork.PROTOCOL_VERSION, DEVICE, POS, ACTION,
                WorldDeviceActionStatus.OK), trailing);
        trailing.writeByte(0);
        assertFalse(WorldDeviceActionNetwork.AckS2C.decode(trailing).valid());

        FriendlyByteBuf truncated = buffer();
        truncated.writeVarInt(WorldDeviceActionNetwork.PROTOCOL_VERSION);
        assertFalse(WorldDeviceActionNetwork.AckS2C.decode(truncated).valid());

        FriendlyByteBuf oversized = buffer();
        oversized.writeBytes(new byte[WorldDeviceActionNetwork.MAX_PACKET_BYTES + 1]);
        assertFalse(WorldDeviceActionNetwork.AckS2C.decode(oversized).valid());
    }

    @Test
    void clientAckStoreKeepsTheLatestStatusPerAction()
    {
        assertEquals(0, WorldDeviceActionAcks.size());
        WorldDeviceActionAcks.accept(new WorldDeviceActionNetwork.AckS2C(
                WorldDeviceActionNetwork.PROTOCOL_VERSION, DEVICE, POS, ACTION,
                WorldDeviceActionStatus.OK));
        assertEquals(WorldDeviceActionStatus.OK,
                WorldDeviceActionAcks.last(DEVICE, POS, ACTION).orElseThrow());
        WorldDeviceActionAcks.accept(new WorldDeviceActionNetwork.AckS2C(
                WorldDeviceActionNetwork.PROTOCOL_VERSION, DEVICE, POS, ACTION,
                WorldDeviceActionStatus.RATE_LIMITED));
        assertEquals(WorldDeviceActionStatus.RATE_LIMITED,
                WorldDeviceActionAcks.last(DEVICE, POS, ACTION).orElseThrow());
        assertEquals(1, WorldDeviceActionAcks.size());

        WorldDeviceActionAcks.accept(new WorldDeviceActionNetwork.AckS2C(
                WorldDeviceActionNetwork.PROTOCOL_VERSION, null, null, null, null));
        assertEquals(1, WorldDeviceActionAcks.size(), "invalid acks are ignored");
        assertTrue(WorldDeviceActionAcks.last(null, POS, ACTION).isEmpty());
        assertTrue(WorldDeviceActionAcks.last(DEVICE, POS,
                NamespacedId.parse("testindustry:other")).isEmpty());

        WorldDeviceActionAcks.clear();
        assertEquals(0, WorldDeviceActionAcks.size());
        assertTrue(WorldDeviceActionAcks.last(DEVICE, POS, ACTION).isEmpty());

        for (int index = 0; index <= WorldDeviceActionAcks.MAX_ENTRIES; index++)
        {
            WorldDeviceActionAcks.accept(new WorldDeviceActionNetwork.AckS2C(
                    WorldDeviceActionNetwork.PROTOCOL_VERSION, DEVICE,
                    POS.offset(index, 0, 0), ACTION, WorldDeviceActionStatus.OK));
        }
        assertTrue(WorldDeviceActionAcks.size() <= WorldDeviceActionAcks.MAX_ENTRIES,
                "the receipt store must stay bounded");
    }
}
