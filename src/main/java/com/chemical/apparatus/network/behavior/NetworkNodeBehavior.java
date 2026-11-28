package com.chemical.apparatus.network.behavior;

import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.container.IChemicalContainer;

/**
 * One pluggable network node behavior (stage 3). Built-ins (distillation,
 * filtration, separation) and third-party behaviors are registered here and
 * referenced by name from apparatus JSON ({@code "behaviors"}); the vessel no
 * longer hard-codes which node runs.
 */
public interface NetworkNodeBehavior
{
    String id();

    /** Called once per network tick for every node declaring this behavior. */
    default void onNetworkTick(NetworkNode node, ApparatusNetwork network)
    {
    }

    /** Called when fluid enters the node's buffer. */
    default void onFlowIn(NetworkNode node, ApparatusNetwork network, IChemicalContainer source, double amount)
    {
    }

    /** Called when fluid leaves the node's buffer. */
    default void onFlowOut(NetworkNode node, ApparatusNetwork network, IChemicalContainer target, double amount)
    {
    }
}
