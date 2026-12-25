package com.chemical.core.guide;

/**
 * Player intent sent from the client to the server (ADR-001 D6).
 *
 * <p>The server derives the stored flags from the action instead of trusting
 * arbitrary client flags. The wire codes are fixed by the P2b protocol; never
 * renumber them.</p>
 */
public enum GuideAction
{
    /** Record the page the player is looking at. */
    PAGE(0),
    /** Record that the player reached the last page. */
    COMPLETE(1),
    /** Record that the player closed the guide before the last page. */
    SKIP(2),
    /** Explicitly clear the stored progress for this guide version. */
    RESET(3);

    private final int wire;

    GuideAction(int wire)
    {
        this.wire = wire;
    }

    public int wire()
    {
        return wire;
    }

    /** Decodes a wire code; returns null for an unknown value (safe ignore). */
    public static GuideAction fromWire(int wire)
    {
        for (GuideAction action : values())
            if (action.wire == wire) return action;
        return null;
    }
}
