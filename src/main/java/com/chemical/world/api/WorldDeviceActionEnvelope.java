package com.chemical.world.api;

import com.chemical.api.ApiContractException;
import com.chemical.api.NamespacedId;
import net.minecraft.core.BlockPos;

/**
 * Wire-independent action envelope for one world device action (P4a contract;
 * P4b maps it onto a packet channel).
 *
 * <p>Validation is intentionally strict and self-contained: the action id must
 * live in the same namespace as the device id (the device owner), the payload
 * must be non-null and at most {@value #MAX_PAYLOAD_BYTES} bytes, and the codec
 * version must be positive. The payload array is copied in and out so callers
 * cannot mutate an envelope after validation.</p>
 *
 * @param deviceId            declared world device id
 * @param pos                 world position of the target device
 * @param actionId            action id owned by the device owner
 * @param payloadCodecVersion codec version the client encoded the payload with
 * @param payload             encoded payload, at most 8 KiB
 */
public record WorldDeviceActionEnvelope(NamespacedId deviceId, BlockPos pos,
                                        NamespacedId actionId, int payloadCodecVersion,
                                        byte[] payload)
{
    /** Hard platform payload ceiling: 8192 bytes. */
    public static final int MAX_PAYLOAD_BYTES = 8 * 1024;

    /** Validates the envelope and copies the payload. */
    public WorldDeviceActionEnvelope
    {
        if (deviceId == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    "<null>", "action.deviceId", "device id must not be null",
                    "pass the declared world device id");
        }
        if (pos == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    deviceId.toString(), "action.pos", "position must not be null",
                    "pass the block position of the target device");
        }
        if (actionId == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    deviceId.toString(), "action.actionId", "action id must not be null",
                    "pass the action id registered by the device owner");
        }
        if (!actionId.ownedBy(deviceId.namespace()))
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_OWNER,
                    actionId.toString(), "action.actionId",
                    "action '" + actionId + "' is not owned by device namespace '"
                            + deviceId.namespace() + "'",
                    "register the action under the device owner's namespace");
        }
        if (payloadCodecVersion < 1)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_VERSION,
                    String.valueOf(payloadCodecVersion), "action.payloadCodecVersion",
                    "payload codec version must be >= 1",
                    "use the positive version declared by the action codec");
        }
        if (payload == null)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    deviceId.toString(), "action.payload", "payload must not be null",
                    "pass an empty array for an action without payload");
        }
        if (payload.length > MAX_PAYLOAD_BYTES)
        {
            throw new ApiContractException(ApiContractException.Code.INVALID_DEFINITION,
                    deviceId.toString(), "action.payload",
                    "payload is " + payload.length + " bytes, limit is " + MAX_PAYLOAD_BYTES,
                    "keep action payloads at or below " + MAX_PAYLOAD_BYTES + " bytes");
        }
        payload = payload.clone();
    }

    /** Defensive copy of the payload. */
    @Override
    public byte[] payload()
    {
        return payload.clone();
    }

    /** Payload length in bytes. */
    public int payloadSize()
    {
        return payload.length;
    }
}
