package com.chemical.apparatus.network;

import com.chemical.apparatus.Port;
import com.chemical.apparatus.PortType;
import com.chemical.apparatus.SealState;
import net.minecraft.core.Direction;

/**
 * A port exposed by a network node. Stage 1 exposed only the six faces; stage 2
 * gives every port a real connection standard and seal state so the scanner can
 * refuse mismatched pairs.
 */
public record NetworkPort(Direction face, PortType type, SealState seal, boolean connects) implements Port
{
    public static NetworkPort of(Direction face, PortType type, SealState seal, boolean connects)
    {
        return new NetworkPort(face, type, seal, connects);
    }
}
