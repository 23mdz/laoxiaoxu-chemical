package com.chemical.guide;

import com.chemical.core.guide.GuideAckStatus;
import com.chemical.core.guide.GuideAction;
import com.chemical.core.guide.GuideProgressModel;
import com.chemical.core.guide.GuideState;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P2b guide channel wire codec (ADR-001 D6, §8.3/§8.4): every message
 * round-trips at the protocol bounds, and malformed/truncated/oversized input
 * yields an inert placeholder instead of throwing (so a bad packet can never
 * tear down the connection).
 */
class GuidePacketCodecTest
{
    private static final String PACK = "chemical_official";
    private static final String GUIDE = "chemical_lab_manual";

    private static FriendlyByteBuf buffer()
    {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    @Test
    void helloRoundTripsAtTheProtocolBounds()
    {
        GuideNetwork.GuideHelloS2C hello = new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, GuideState.AVAILABLE, 77L, true,
                List.of(new GuideNetwork.GuideHelloS2C.GuideInfo(PACK, GUIDE, 1, 3, 123L)));
        FriendlyByteBuf buf = buffer();
        GuideNetwork.GuideHelloS2C.encode(hello, buf);

        assertEquals(hello, GuideNetwork.GuideHelloS2C.decode(buf));
    }

    @Test
    void helloWithDifferentProtocolIsIgnoredWithoutParsingTheRest()
    {
        GuideNetwork.GuideHelloS2C hello = new GuideNetwork.GuideHelloS2C(
                2, GuideState.AVAILABLE, 77L, true,
                List.of(new GuideNetwork.GuideHelloS2C.GuideInfo(PACK, GUIDE, 1, 3, 123L)));
        FriendlyByteBuf buf = buffer();
        GuideNetwork.GuideHelloS2C.encode(hello, buf);
        GuideNetwork.GuideHelloS2C decoded = GuideNetwork.GuideHelloS2C.decode(buf);
        assertEquals(2, decoded.protocolVersion());
        assertNull(decoded.state());
        assertTrue(decoded.guides().isEmpty());
    }

    @Test
    void helloRejectsAnOutOfRangePageCount()
    {
        GuideNetwork.GuideHelloS2C hello = new GuideNetwork.GuideHelloS2C(
                GuideNetwork.PROTOCOL_VERSION, GuideState.AVAILABLE, 1L, false,
                List.of(new GuideNetwork.GuideHelloS2C.GuideInfo(
                        PACK, GUIDE, 1, GuideProgressModel.MAX_PAGE + 1, 1L)));
        FriendlyByteBuf buf = buffer();
        GuideNetwork.GuideHelloS2C.encode(hello, buf);
        assertNull(GuideNetwork.GuideHelloS2C.decode(buf).state());
    }

    @Test
    void snapshotRoundTripsAndRejectsTooManyEntries()
    {
        GuideNetwork.GuideSnapshotS2C snapshot = new GuideNetwork.GuideSnapshotS2C(
                GuideNetwork.PROTOCOL_VERSION,
                List.of(new GuideNetwork.GuideSnapshotS2C.Entry(
                        PACK, GUIDE, 1, 4, 2, true, false)));
        FriendlyByteBuf buf = buffer();
        GuideNetwork.GuideSnapshotS2C.encode(snapshot, buf);
        assertEquals(snapshot, GuideNetwork.GuideSnapshotS2C.decode(buf));

        FriendlyByteBuf tooMany = buffer();
        tooMany.writeVarInt(GuideNetwork.PROTOCOL_VERSION);
        tooMany.writeVarInt(GuideNetwork.MAX_ENTRIES + 1);
        assertTrue(GuideNetwork.GuideSnapshotS2C.decode(tooMany).entries().isEmpty());
    }

    @Test
    void updateAndAckRoundTrip()
    {
        GuideNetwork.GuideUpdateC2S update = new GuideNetwork.GuideUpdateC2S(
                PACK, GUIDE, 1, 4, "op-1", GuideAction.SKIP, 2, false, true);
        FriendlyByteBuf updateBuf = buffer();
        GuideNetwork.GuideUpdateC2S.encode(update, updateBuf);
        assertEquals(update, GuideNetwork.GuideUpdateC2S.decode(updateBuf));

        GuideNetwork.GuideAckS2C ack = new GuideNetwork.GuideAckS2C(
                GuideNetwork.PROTOCOL_VERSION, PACK, GUIDE, 1, GuideAckStatus.CONFLICT,
                5, 1, true, false);
        FriendlyByteBuf ackBuf = buffer();
        GuideNetwork.GuideAckS2C.encode(ack, ackBuf);
        assertEquals(ack, GuideNetwork.GuideAckS2C.decode(ackBuf));
    }

    @Test
    void malformedUpdatesDecodeToInertPlaceholders()
    {
        // unknown action wire code
        FriendlyByteBuf unknownAction = buffer();
        unknownAction.writeUtf(PACK);
        unknownAction.writeUtf(GUIDE);
        unknownAction.writeVarInt(1);
        unknownAction.writeVarInt(0);
        unknownAction.writeUtf("op-1");
        unknownAction.writeByte(99);
        unknownAction.writeVarInt(0);
        unknownAction.writeBoolean(false);
        unknownAction.writeBoolean(false);
        assertNull(GuideNetwork.GuideUpdateC2S.decode(unknownAction).action());

        // truncated payload
        FriendlyByteBuf truncated = buffer();
        truncated.writeUtf(PACK);
        assertNull(GuideNetwork.GuideUpdateC2S.decode(truncated).action());

        // trailing/unknown field
        GuideNetwork.GuideUpdateC2S valid = new GuideNetwork.GuideUpdateC2S(
                PACK, GUIDE, 1, 0, "op-1", GuideAction.PAGE, 0, false, false);
        FriendlyByteBuf trailing = buffer();
        GuideNetwork.GuideUpdateC2S.encode(valid, trailing);
        trailing.writeByte(0);
        assertNull(GuideNetwork.GuideUpdateC2S.decode(trailing).action());

        // oversized payload
        FriendlyByteBuf oversized = buffer();
        oversized.writeBytes(new byte[GuideNetwork.MAX_PACKET_BYTES + 1]);
        assertNull(GuideNetwork.GuideUpdateC2S.decode(oversized).action());

        // pack id over the protocol bound
        FriendlyByteBuf overlong = buffer();
        overlong.writeUtf("a".repeat(GuideNetwork.MAX_PACK_ID_LENGTH + 1));
        overlong.writeUtf(GUIDE);
        overlong.writeVarInt(1);
        overlong.writeVarInt(0);
        overlong.writeUtf("op-1");
        overlong.writeByte(GuideAction.PAGE.wire());
        overlong.writeVarInt(0);
        overlong.writeBoolean(false);
        overlong.writeBoolean(false);
        assertNull(GuideNetwork.GuideUpdateC2S.decode(overlong).action());

        // syntactically invalid pack id
        FriendlyByteBuf badPack = buffer();
        badPack.writeUtf("BadPack");
        badPack.writeUtf(GUIDE);
        badPack.writeVarInt(1);
        badPack.writeVarInt(0);
        badPack.writeUtf("op-1");
        badPack.writeByte(GuideAction.PAGE.wire());
        badPack.writeVarInt(0);
        badPack.writeBoolean(false);
        badPack.writeBoolean(false);
        assertNull(GuideNetwork.GuideUpdateC2S.decode(badPack).action());
    }

    @Test
    void snapshotAndAckRejectImpossiblePages()
    {
        GuideNetwork.GuideSnapshotS2C badSnapshot = new GuideNetwork.GuideSnapshotS2C(
                GuideNetwork.PROTOCOL_VERSION,
                List.of(new GuideNetwork.GuideSnapshotS2C.Entry(
                        PACK, GUIDE, 1, 0, GuideProgressModel.MAX_PAGE, false, false)));
        FriendlyByteBuf snapshotBuf = buffer();
        GuideNetwork.GuideSnapshotS2C.encode(badSnapshot, snapshotBuf);
        assertTrue(GuideNetwork.GuideSnapshotS2C.decode(snapshotBuf).entries().isEmpty());

        GuideNetwork.GuideAckS2C badAck = new GuideNetwork.GuideAckS2C(
                GuideNetwork.PROTOCOL_VERSION, PACK, GUIDE, 1, GuideAckStatus.OK,
                0, GuideProgressModel.MAX_PAGE, false, false);
        FriendlyByteBuf ackBuf = buffer();
        GuideNetwork.GuideAckS2C.encode(badAck, ackBuf);
        assertNull(GuideNetwork.GuideAckS2C.decode(ackBuf).status());
    }

    @Test
    void legacyImportRoundTripsAtTheBatchBoundAndRejectsOversizeBatches()
    {
        List<GuideNetwork.GuideLegacyImportC2S.Entry> entries = new ArrayList<>();
        for (int index = 0; index < GuideNetwork.MAX_BATCH_ENTRIES; index++)
            entries.add(new GuideNetwork.GuideLegacyImportC2S.Entry(
                    PACK, GUIDE + "_" + index, 1, 2, index % 2 == 0, false));
        GuideNetwork.GuideLegacyImportC2S importMsg =
                new GuideNetwork.GuideLegacyImportC2S(entries, true);
        FriendlyByteBuf buf = buffer();
        GuideNetwork.GuideLegacyImportC2S.encode(importMsg, buf);
        assertTrue(buf.readableBytes() <= GuideNetwork.MAX_PACKET_BYTES);
        GuideNetwork.GuideLegacyImportC2S decoded =
                GuideNetwork.GuideLegacyImportC2S.decode(buf);
        assertTrue(decoded.valid());
        assertEquals(entries, decoded.entries());

        FriendlyByteBuf tooMany = buffer();
        tooMany.writeVarInt(GuideNetwork.MAX_BATCH_ENTRIES + 1);
        assertFalse(GuideNetwork.GuideLegacyImportC2S.decode(tooMany).valid());
    }

    @Test
    void legacyImportAckRoundTrips()
    {
        GuideNetwork.GuideLegacyImportAckS2C ack = new GuideNetwork.GuideLegacyImportAckS2C(
                GuideNetwork.PROTOCOL_VERSION, true, false, 3, 1);
        FriendlyByteBuf buf = buffer();
        GuideNetwork.GuideLegacyImportAckS2C.encode(ack, buf);
        assertEquals(ack, GuideNetwork.GuideLegacyImportAckS2C.decode(buf));
    }
}
