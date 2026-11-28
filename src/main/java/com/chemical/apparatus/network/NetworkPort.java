package com.chemical.apparatus.network;

import net.minecraft.core.Direction;

/**
 * One connection point exposed by a {@link NetworkNode}. Stage 1 only models a
 * plain face port; stage 2 replaces the {@link PortKind} vocabulary with
 * ground joints, flanges, tube stubs and thermometer ports.
 */
public record NetworkPort(Direction face, PortKind kind, SealState seal, boolean connects)
{
    public enum PortKind
    {
        FACE
    }

    public enum SealState
    {
        SEALED,
        OPEN,
        LEAK
    }

    public static NetworkPort face(Direction face, boolean sealed, boolean connects)
    {
        return new NetworkPort(face, PortKind.FACE, sealed ? SealState.SEALED : SealState.OPEN, connects);
    }
}
