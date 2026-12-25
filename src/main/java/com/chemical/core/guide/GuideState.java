package com.chemical.core.guide;

/**
 * Server-authoritative guide environment state (ADR-001 D3/D6).
 *
 * <p>The server sends this in {@code GuideHelloS2C}; the client mirrors it
 * instead of deciding on its own whether guides are disabled, empty or
 * missing. The resolver order intentionally matches the P2a client resolver:
 * usable guides win, then an explicit disable signal, then a rejected guide
 * partition, then a declared-but-empty system, and only a completely
 * undeclared environment falls back to the legacy screen.</p>
 */
public enum GuideState
{
    AVAILABLE(0),
    EMPTY(1),
    DISABLED(2),
    ERROR(3),
    LEGACY_FALLBACK(4);

    private final int wire;

    GuideState(int wire)
    {
        this.wire = wire;
    }

    public int wire()
    {
        return wire;
    }

    public static GuideState fromWire(int wire)
    {
        for (GuideState state : values())
            if (state.wire == wire) return state;
        return null;
    }

    /** Pure state resolution shared by the server hello and the client tests. */
    public static GuideState resolve(boolean anyUsableGuides, boolean guideDeclared,
                                     boolean guideDisabled, boolean guideRejected)
    {
        if (anyUsableGuides) return AVAILABLE;
        if (guideDisabled) return DISABLED;
        if (guideRejected) return ERROR;
        if (guideDeclared) return EMPTY;
        return LEGACY_FALLBACK;
    }
}
