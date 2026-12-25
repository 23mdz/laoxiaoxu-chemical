package com.chemical.world.api;

import com.chemical.api.NamespacedId;

/**
 * Codec for one action of a world device.
 *
 * <p>The action id uses the {@code namespace:path} grammar and its namespace
 * must equal the owning world device's namespace. Codec versions are positive
 * and are carried in {@link WorldDeviceActionEnvelope#payloadCodecVersion()};
 * a dispatcher must reject a version that does not match the registered
 * codec. One device may declare each action id only once.</p>
 *
 * <p>The platform only owns this contract. Encoding/decoding runs on the
 * add-on's side; P4a does not send packets. The platform enforces the hard
 * 8 KiB payload ceiling through {@link WorldDeviceActionEnvelope}; a codec may
 * declare a smaller limit through {@link #maxPayloadBytes()}.</p>
 *
 * @param <T> action payload type
 */
public interface WorldDeviceActionCodec<T>
{
    /** Action id in {@code namespace:path} form, owned by the device owner. */
    NamespacedId actionId();

    /** Positive codec version; must match the envelope's payload codec version. */
    int codecVersion();

    /**
     * Maximum accepted payload size in bytes; defaults to the platform ceiling
     * of 8 KiB. Values below 1 or above 8 KiB make the declaration invalid.
     */
    default int maxPayloadBytes()
    {
        return WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES;
    }

    /** Encodes a payload. The platform never calls this in P4a. */
    byte[] encode(T value);

    /** Decodes a payload; the platform never calls this in P4a. */
    T decode(byte[] payload);

    /** Owner namespace derived from {@link #actionId()}. */
    default String owner()
    {
        return actionId().namespace();
    }
}
