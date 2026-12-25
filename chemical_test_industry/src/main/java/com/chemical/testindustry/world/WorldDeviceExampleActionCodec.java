package com.chemical.testindustry.world;

import com.chemical.api.NamespacedId;
import com.chemical.world.api.WorldDeviceActionCodec;

/**
 * Minimal action codec of the example world device.
 *
 * <p>The action id is {@code chemical_test_industry:set_level}, owned by the
 * device namespace. The payload is exactly one unsigned byte holding a level in
 * {@code [0, 3]}; the codec declares its own 1-byte limit, which is stricter
 * than the platform's 8 KiB ceiling. The codec version is
 * {@value #CODEC_VERSION} and must match
 * {@link com.chemical.world.api.WorldDeviceActionEnvelope#payloadCodecVersion()}.
 * Malformed payloads throw {@link IllegalArgumentException}; the platform
 * dispatcher validates ownership, version and size before the runtime decodes
 * the payload, and the runtime's exception is isolated by the block entity.</p>
 */
public final class WorldDeviceExampleActionCodec implements WorldDeviceActionCodec<Integer>
{
    /** Codec version carried in every action envelope of this codec. */
    public static final int CODEC_VERSION = 1;
    /** Maximum payload accepted by this codec: one byte. */
    public static final int MAX_PAYLOAD_BYTES = 1;

    private static final WorldDeviceExampleActionCodec INSTANCE =
            new WorldDeviceExampleActionCodec();

    private WorldDeviceExampleActionCodec()
    {
    }

    /** Shared stateless codec instance. */
    public static WorldDeviceExampleActionCodec instance()
    {
        return INSTANCE;
    }

    @Override
    public NamespacedId actionId()
    {
        return WorldDeviceExample.actionId();
    }

    @Override
    public int codecVersion()
    {
        return CODEC_VERSION;
    }

    @Override
    public int maxPayloadBytes()
    {
        return MAX_PAYLOAD_BYTES;
    }

    @Override
    public byte[] encode(Integer value)
    {
        if (value == null)
        {
            throw new IllegalArgumentException("level must not be null");
        }
        int level = value;
        if (level < WorldDeviceExample.MIN_LEVEL || level > WorldDeviceExample.MAX_LEVEL)
        {
            throw new IllegalArgumentException("level must be in ["
                    + WorldDeviceExample.MIN_LEVEL + ", " + WorldDeviceExample.MAX_LEVEL
                    + "], got " + level);
        }
        return new byte[]{(byte) level};
    }

    @Override
    public Integer decode(byte[] payload)
    {
        if (payload == null || payload.length != MAX_PAYLOAD_BYTES)
        {
            throw new IllegalArgumentException("set_level payload must be exactly "
                    + MAX_PAYLOAD_BYTES + " byte");
        }
        int level = payload[0] & 0xFF;
        if (level < WorldDeviceExample.MIN_LEVEL || level > WorldDeviceExample.MAX_LEVEL)
        {
            throw new IllegalArgumentException("level must be in ["
                    + WorldDeviceExample.MIN_LEVEL + ", " + WorldDeviceExample.MAX_LEVEL
                    + "], got " + level);
        }
        return level;
    }
}
