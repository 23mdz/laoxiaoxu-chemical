package com.chemical.world.network;

/**
 * Result code of one world-device action, sent in the minimal S2C
 * acknowledgement (ADR-001 D7, §9.4; P4b-2a).
 *
 * <p>Only {@link #OK} means the platform dispatched the action to the device
 * runtime. Every other value rejects the request without calling the runtime.
 * Wire codes are fixed by this protocol version; {@link #fromWire(int)} returns
 * {@code null} for an unknown code so a corrupted acknowledgement is ignored
 * instead of guessed.</p>
 */
public enum WorldDeviceActionStatus
{
    /** Checks passed and the runtime callback completed without throwing. */
    OK(0),
    /** The request could not be used (null/invalid envelope). */
    INVALID(1),
    /** The sender is no longer an online server player. */
    NOT_ONLINE(2),
    /** The device id is not declared in the shared registry. */
    UNKNOWN_DEVICE(3),
    /** The device is declared but not bound, or the runtime is unavailable. */
    DEVICE_UNAVAILABLE(4),
    /** The action id namespace is not the device owner namespace. */
    ACTION_NOT_OWNED(5),
    /** The action id is owned by the device but not declared by its codecs. */
    UNKNOWN_ACTION(6),
    /** The envelope codec version differs from the registered codec version. */
    VERSION_MISMATCH(7),
    /** The payload exceeds the platform 8 KiB ceiling or the codec's limit. */
    PAYLOAD_TOO_LARGE(8),
    /** The position does not hold the requested device, or the target is absent. */
    TARGET_MISMATCH(9),
    /** The player is farther than the interaction range. */
    TOO_FAR(10),
    /** The level refuses the interaction ({@code mayInteract} is false). */
    INTERACTION_DENIED(11),
    /** The per-player action rate limit is exhausted. */
    RATE_LIMITED(12),
    /** The packet contained more actions than the batch ceiling. */
    BATCH_TOO_LARGE(13),
    /** The same device/pos/action appeared more than once in one packet. */
    DUPLICATE(14),
    /** The runtime {@code onAction} callback threw; the failure is isolated. */
    CALLBACK_FAILED(15),
    /** A platform/codec invariant failed without touching the runtime. */
    INTERNAL_ERROR(16);

    private final int wire;

    WorldDeviceActionStatus(int wire)
    {
        this.wire = wire;
    }

    public int wire()
    {
        return wire;
    }

    /** True only for {@link #OK}. */
    public boolean accepted()
    {
        return this == OK;
    }

    /** Decodes a wire code, or {@code null} when it is unknown. */
    public static WorldDeviceActionStatus fromWire(int wire)
    {
        for (WorldDeviceActionStatus status : values())
        {
            if (status.wire == wire)
            {
                return status;
            }
        }
        return null;
    }
}
