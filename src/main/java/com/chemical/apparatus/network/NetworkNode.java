package com.chemical.apparatus.network;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Map;

/**
 * A node in an apparatus network. Implemented by block entities (vessel, pump).
 * Pipe blocks have no block entity, so the scanner treats them as edges rather
 * than nodes - the public API stays the same.
 */
public interface NetworkNode
{
    BlockPos getNodePos();

    Level getNodeLevel();

    String getNodeKind();

    /** Typed role of this node (flow dispatch); derived from {@link #getNodeKind()} by default. */
    default NodeKind kind()
    {
        return NodeKind.fromLabel(getNodeKind());
    }

    List<NetworkPort> getPorts();

    /** Called once per network tick while the network is active. */
    default void onNetworkTick(ApparatusNetwork network)
    {
    }

    /** Called when the topology was rebuilt (placement / removal / link change). */
    default void onTopologyChanged()
    {
    }

    /** Human-readable state for {@code /chemistry debug network}. */
    Map<String, String> getNodeState();

    /** True when the node has work to do (contents, heat, pump mode, ...). */
    boolean isNetworkActive();

    /**
     * Optional fluid buffer for the network flow pass (stage 2). Vessels return
     * their contents, pipes their pipe buffer, pumps their tank; nodes without
     * a buffer (e.g. machines) return null.
     */
    default com.chemical.container.IChemicalContainer flowContainer()
    {
        return null;
    }

    /** Behavior ids declared by this node (apparatus behaviors + attachment flags). */
    default java.util.List<String> behaviorIds()
    {
        return java.util.List.of();
    }
}
