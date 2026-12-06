package com.chemical.network;

import com.chemical.core.telemetry.TrendRecorder;
import com.chemical.telemetry.TrendService;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.9 hardening of the trend S2C packet: a malformed header (channel count,
 * sample count, source id, timing or payload length) must be rejected before any
 * sample array is allocated, and the rejected placeholder must never reach the
 * client cache.
 *
 * <p>The decode path is fed raw {@link FriendlyByteBuf}s written by the test, so
 * hostile counts are exercised exactly as a corrupted/hostile server packet
 * would be. The protocol bounds are also pinned against the producer constants,
 * so a future trend service change cannot silently start sending packets that
 * the client drops.</p>
 */
class TrendPacketBoundsTest
{
    private static final BlockPos POS = new BlockPos(3, 64, -7);

    private static FriendlyByteBuf buffer()
    {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    private static ChemicalNetwork.TrendDataS2C sample(int channelCount, int count)
    {
        float[] times = new float[count];
        float[] values = new float[count * channelCount];
        for (int index = 0; index < count; index++)
        {
            times[index] = index * 0.1f;
            for (int channel = 0; channel < channelCount; channel++)
                values[index * channelCount + channel] = index + channel * 0.5f;
        }
        return new ChemicalNetwork.TrendDataS2C(POS, "controller:1", channelCount, 1.0f,
                42L, count, indexReset(count), 10.0, times, values);
    }

    private static boolean indexReset(int count)
    {
        return count > 0;
    }

    /** Writes only the header; the caller decides how much payload follows. */
    private static void header(FriendlyByteBuf buf, String sourceId, int channelCount, int count,
                               float interval, double timeBase)
    {
        buf.writeBlockPos(POS);
        buf.writeUtf(sourceId);
        buf.writeByte(channelCount);
        buf.writeFloat(interval);
        buf.writeLong(42L);
        buf.writeVarInt(count);
        buf.writeBoolean(false);
        buf.writeDouble(timeBase);
    }

    /** Writes a payload for a valid header. */
    private static void payload(FriendlyByteBuf buf, int channelCount, int count)
    {
        for (int index = 0; index < count; index++) buf.writeFloat(index * 0.1f);
        for (int index = 0; index < count * channelCount; index++) buf.writeFloat(index);
    }

    private static boolean isRejected(ChemicalNetwork.TrendDataS2C packet)
    {
        return packet.channelCount() == 0 && packet.count() == 0
                && packet.times().length == 0 && packet.values().length == 0;
    }

    @Test
    void validBatchRoundTripsAtTheProtocolMaximum()
    {
        ChemicalNetwork.TrendDataS2C packet = sample(
                ChemicalNetwork.MAX_TREND_CHANNELS, ChemicalNetwork.MAX_TREND_SAMPLES);
        FriendlyByteBuf buf = buffer();
        ChemicalNetwork.TrendDataS2C.encode(packet, buf);
        ChemicalNetwork.TrendDataS2C decoded = ChemicalNetwork.TrendDataS2C.decode(buf);
        assertEquals(packet.channelCount(), decoded.channelCount());
        assertEquals(packet.count(), decoded.count());
        assertEquals(packet.firstSequence(), decoded.firstSequence());
        assertEquals(packet.timeBaseSeconds(), decoded.timeBaseSeconds(), 1.0e-9);
        assertEquals(packet.times().length, decoded.times().length);
        assertEquals(packet.values().length, decoded.values().length);
        assertEquals(packet.values()[packet.values().length - 1],
                decoded.values()[decoded.values().length - 1], 1.0e-9);
        assertFalse(isRejected(decoded));
    }

    @Test
    void sampleCountAboveTheContractIsRejectedBeforeAllocating()
    {
        FriendlyByteBuf buf = buffer();
        header(buf, "controller:1", 2, ChemicalNetwork.MAX_TREND_SAMPLES + 1, 1.0f, 10.0);
        payload(buf, 2, 8); // far too short for the announced count
        ChemicalNetwork.TrendDataS2C decoded = ChemicalNetwork.TrendDataS2C.decode(buf);
        assertTrue(isRejected(decoded), "oversized count must be rejected");
        // a hostile but huge count must not allocate 4 * count arrays either
        FriendlyByteBuf hostile = buffer();
        header(hostile, "controller:1", 2, 1_000_000, 1.0f, 10.0);
        payload(hostile, 2, 1);
        assertTrue(isRejected(ChemicalNetwork.TrendDataS2C.decode(hostile)));
    }

    @Test
    void channelCountOutsideOneToSixteenIsRejected()
    {
        for (int channelCount : new int[]{0, 17, 255})
        {
            FriendlyByteBuf buf = buffer();
            header(buf, "controller:1", channelCount, 4, 1.0f, 10.0);
            payload(buf, 2, 4);
            assertTrue(isRejected(ChemicalNetwork.TrendDataS2C.decode(buf)),
                    "channel count " + channelCount + " must be rejected");
        }
    }

    @Test
    void negativeSampleCountIsRejected()
    {
        FriendlyByteBuf buf = buffer();
        buf.writeBlockPos(POS);
        buf.writeUtf("controller:1");
        buf.writeByte(2);
        buf.writeFloat(1.0f);
        buf.writeLong(42L);
        buf.writeVarInt(-1);
        buf.writeBoolean(false);
        buf.writeDouble(10.0);
        assertTrue(isRejected(ChemicalNetwork.TrendDataS2C.decode(buf)));
    }

    @Test
    void truncatedPayloadIsRejected()
    {
        FriendlyByteBuf buf = buffer();
        header(buf, "controller:1", 3, 10, 1.0f, 10.0);
        // exactly one sample pair short of count * (4 + 4 * channelCount)
        payload(buf, 3, 9);
        buf.writeFloat(1.0f);
        assertTrue(isRejected(ChemicalNetwork.TrendDataS2C.decode(buf)));
    }

    @Test
    void nonFiniteTimingIsRejected()
    {
        FriendlyByteBuf interval = buffer();
        header(interval, "controller:1", 2, 4, Float.NaN, 10.0);
        payload(interval, 2, 4);
        assertTrue(isRejected(ChemicalNetwork.TrendDataS2C.decode(interval)));

        FriendlyByteBuf timeBase = buffer();
        header(timeBase, "controller:1", 2, 4, 1.0f, Double.POSITIVE_INFINITY);
        payload(timeBase, 2, 4);
        assertTrue(isRejected(ChemicalNetwork.TrendDataS2C.decode(timeBase)));
    }

    @Test
    void oversizedSourceIdIsRejected()
    {
        String sourceId = "x".repeat(ChemicalNetwork.MAX_TREND_SOURCE_ID_CHARS + 1);
        FriendlyByteBuf buf = buffer();
        header(buf, sourceId, 2, 1, 1.0f, 10.0);
        payload(buf, 2, 1);
        assertTrue(isRejected(ChemicalNetwork.TrendDataS2C.decode(buf)));
    }

    @Test
    void rejectedPlaceholderIsOutOfContract()
    {
        ChemicalNetwork.TrendDataS2C placeholder =
                ChemicalNetwork.TrendDataS2C.rejected(POS, "controller:1");
        assertTrue(isRejected(placeholder));
        assertTrue(placeholder.sourceId().equals("controller:1"));
    }

    @Test
    void headerValidationMatchesThePayloadSize()
    {
        int required = 10 * (4 + 4 * 3);
        assertTrue(ChemicalNetwork.TrendDataS2C.validHeader(
                3, 10, "controller:1".length(), 1.0f, 10.0, required));
        assertFalse(ChemicalNetwork.TrendDataS2C.validHeader(
                3, 10, "controller:1".length(), 1.0f, 10.0, required - 1));
        // non-finite or negative timing is out of contract
        assertFalse(ChemicalNetwork.TrendDataS2C.validHeader(
                3, 10, 5, Float.NaN, 10.0, required));
        assertFalse(ChemicalNetwork.TrendDataS2C.validHeader(
                3, 10, 5, -1.0f, 10.0, required));
        assertFalse(ChemicalNetwork.TrendDataS2C.validHeader(
                3, 10, 5, 1.0f, Double.NaN, required));
        // integer overflow of count * channelCount must not wrap into a small need
        assertFalse(ChemicalNetwork.TrendDataS2C.validHeader(
                16, Integer.MAX_VALUE, 5, 1.0f, 10.0, Integer.MAX_VALUE));
        // exactly the maximum protocol size is still accepted
        long maximum = (long) ChemicalNetwork.MAX_TREND_SAMPLES
                * (4L + 4L * ChemicalNetwork.MAX_TREND_CHANNELS);
        assertTrue(ChemicalNetwork.TrendDataS2C.validHeader(
                ChemicalNetwork.MAX_TREND_CHANNELS, ChemicalNetwork.MAX_TREND_SAMPLES,
                5, 1.0f, 10.0, (int) maximum));
    }

    @Test
    void protocolBoundsMatchTheProducer()
    {
        assertEquals(TrendRecorder.MAX_CHANNELS, ChemicalNetwork.MAX_TREND_CHANNELS);
        assertEquals(TrendService.MAX_SAMPLES_PER_PACKET, ChemicalNetwork.MAX_TREND_SAMPLES);
        assertTrue(ChemicalNetwork.MAX_TREND_SOURCE_ID_CHARS >= 32);
    }
}
