package com.chemical.apparatus;

import net.minecraft.core.Direction;

/**
 * One connection point. {@link com.chemical.apparatus.network.NetworkPort}
 * is the concrete implementation used by the apparatus network.
 */
public interface Port
{
    PortType type();

    SealState seal();

    Direction face();
}
