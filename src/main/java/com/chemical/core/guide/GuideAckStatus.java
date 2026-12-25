package com.chemical.core.guide;

/**
 * Result of one server-side guide progress update (ADR-001 D6, §8.3).
 *
 * <p>{@link #OK} and {@link #CONFLICT} carry the server's current entry;
 * the error statuses do not write state. Wire codes are fixed by the P2b
 * protocol.</p>
 */
public enum GuideAckStatus
{
    OK(0),
    CONFLICT(1),
    GUIDE_DISABLED(2),
    UNKNOWN_GUIDE(3),
    INVALID(4);

    private final int wire;

    GuideAckStatus(int wire)
    {
        this.wire = wire;
    }

    public int wire()
    {
        return wire;
    }

    public static GuideAckStatus fromWire(int wire)
    {
        for (GuideAckStatus status : values())
            if (status.wire == wire) return status;
        return null;
    }
}
