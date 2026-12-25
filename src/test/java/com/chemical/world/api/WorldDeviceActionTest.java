package com.chemical.world.api;

import com.chemical.api.ApiContractException;
import com.chemical.api.NamespacedId;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** P4a action envelope and action-codec ownership tests. */
class WorldDeviceActionTest
{
    private static final NamespacedId DEVICE = NamespacedId.parse("testindustry:retort");
    private static final NamespacedId OPEN = NamespacedId.parse("testindustry:open");
    private static final BlockPos POS = new BlockPos(3, 64, -7);

    private static void assertCode(ApiContractException.Code code, Executable action)
    {
        ApiContractException error = assertThrows(ApiContractException.class, action);
        assertEquals(code, error.code(), error.getMessage());
    }

    private static WorldDeviceSpi deviceWith(WorldDeviceActionCodec<?>... codecs)
    {
        return WorldDeviceTestSupport.descriptor(
                "testindustry:retort", "testindustry", 1,
                "retort", "retort_item", "retort_be", "retort_menu",
                null, List.of(codecs));
    }

    @Test
    void envelopeAcceptsTheMaximumPayloadAndCopiesIt()
    {
        byte[] input = new byte[WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES];
        input[0] = 7;
        WorldDeviceActionEnvelope envelope =
                new WorldDeviceActionEnvelope(DEVICE, POS, OPEN, 1, input);
        assertEquals(WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES - 1, envelope.payloadSize() - 1);
        assertEquals(7, envelope.payload()[0]);
        input[0] = 9;
        assertEquals(7, envelope.payload()[0]);
        byte[] output = envelope.payload();
        output[0] = 11;
        assertEquals(7, envelope.payload()[0]);
    }

    @Test
    void envelopeRejectsPayloadsAboveTheLimit()
    {
        byte[] oversized = new byte[WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES + 1];
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> new WorldDeviceActionEnvelope(DEVICE, POS, OPEN, 1, oversized));
    }

    @Test
    void envelopeRejectsActionsOutsideTheDeviceNamespace()
    {
        assertCode(ApiContractException.Code.INVALID_OWNER,
                () -> new WorldDeviceActionEnvelope(DEVICE, POS,
                        NamespacedId.parse("otherowner:open"), 1, new byte[0]));
    }

    @Test
    void envelopeRejectsNonPositiveCodecVersions()
    {
        assertCode(ApiContractException.Code.INVALID_VERSION,
                () -> new WorldDeviceActionEnvelope(DEVICE, POS, OPEN, 0, new byte[0]));
    }

    @Test
    void envelopeRejectsNullParts()
    {
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> new WorldDeviceActionEnvelope(null, POS, OPEN, 1, new byte[0]));
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> new WorldDeviceActionEnvelope(DEVICE, null, OPEN, 1, new byte[0]));
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> new WorldDeviceActionEnvelope(DEVICE, POS, null, 1, new byte[0]));
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> new WorldDeviceActionEnvelope(DEVICE, POS, OPEN, 1, null));
    }

    @Test
    void actionLookupFindsDeclaredCodecsAndRejectsUnknownOnes()
    {
        WorldDeviceActionCodec<byte[]> open = WorldDeviceTestSupport.actionCodec("testindustry:open", 1);
        WorldDeviceRegistry registry = new WorldDeviceRegistry();
        registry.declare(deviceWith(open));
        assertSame(open, registry.findAction(DEVICE, OPEN).orElseThrow());
        assertTrue(registry.findAction(DEVICE,
                NamespacedId.parse("testindustry:missing")).isEmpty());
        assertCode(ApiContractException.Code.UNKNOWN_ID,
                () -> registry.requireAction(DEVICE, NamespacedId.parse("testindustry:missing")));
        assertCode(ApiContractException.Code.UNKNOWN_ID,
                () -> registry.requireAction(
                        NamespacedId.parse("testindustry:unknown"), OPEN));
        assertCode(ApiContractException.Code.UNKNOWN_ID,
                () -> registry.requireAction(new WorldDeviceActionEnvelope(
                        DEVICE, POS, NamespacedId.parse("testindustry:missing"), 1, new byte[0])));
    }

    @Test
    void envelopeDispatchChecksTheCodecVersion()
    {
        WorldDeviceRegistry registry = new WorldDeviceRegistry();
        registry.declare(deviceWith(WorldDeviceTestSupport.actionCodec("testindustry:open", 1)));
        assertCode(ApiContractException.Code.INVALID_VERSION,
                () -> registry.requireAction(
                        new WorldDeviceActionEnvelope(DEVICE, POS, OPEN, 2, new byte[0])));
        assertSame(registry.findAction(DEVICE, OPEN).orElseThrow(),
                registry.requireAction(
                        new WorldDeviceActionEnvelope(DEVICE, POS, OPEN, 1, new byte[0])));
    }

    @Test
    void envelopeDispatchChecksTheCodecPayloadLimit()
    {
        WorldDeviceRegistry registry = new WorldDeviceRegistry();
        registry.declare(deviceWith(
                WorldDeviceTestSupport.actionCodec("testindustry:open", 1, 4)));
        byte[] five = new byte[5];
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> registry.requireAction(
                        new WorldDeviceActionEnvelope(DEVICE, POS, OPEN, 1, five)));
        WorldDeviceActionEnvelope ok =
                new WorldDeviceActionEnvelope(DEVICE, POS, OPEN, 1, new byte[4]);
        assertEquals("testindustry:open",
                registry.requireAction(ok).actionId().toString());
    }

    @Test
    void nullEnvelopeIsRejected()
    {
        WorldDeviceRegistry registry = new WorldDeviceRegistry();
        assertCode(ApiContractException.Code.INVALID_DEFINITION,
                () -> registry.requireAction((WorldDeviceActionEnvelope) null));
    }
}
