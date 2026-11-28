package com.chemical.apparatus.network.behavior;

import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.nodes.DistillationNode;
import com.chemical.apparatus.network.nodes.FilterNode;
import com.chemical.apparatus.network.nodes.SeparatorNode;
import com.chemical.blockentity.VesselBlockEntity;

/**
 * Built-in network node behaviors. They wrap the existing node implementations,
 * so the vessel dispatches through the registry instead of hard-coded calls.
 */
public final class BuiltinBehaviors
{
    private BuiltinBehaviors()
    {
    }

    public static void registerAll()
    {
        NetworkNodeBehaviorRegistry.register(new NetworkNodeBehavior()
        {
            @Override
            public String id()
            {
                return "distillation";
            }

            @Override
            public void onNetworkTick(NetworkNode node, ApparatusNetwork network)
            {
                if (node instanceof VesselBlockEntity vessel)
                    DistillationNode.tick(vessel.getLevel(), vessel);
            }
        });
        NetworkNodeBehaviorRegistry.register(new NetworkNodeBehavior()
        {
            @Override
            public String id()
            {
                return "filtration";
            }

            @Override
            public void onNetworkTick(NetworkNode node, ApparatusNetwork network)
            {
                if (node instanceof VesselBlockEntity vessel)
                    FilterNode.tick(vessel.getLevel(), vessel);
            }
        });
        NetworkNodeBehaviorRegistry.register(new NetworkNodeBehavior()
        {
            @Override
            public String id()
            {
                return "separation";
            }

            @Override
            public void onNetworkTick(NetworkNode node, ApparatusNetwork network)
            {
                if (node instanceof VesselBlockEntity vessel)
                    SeparatorNode.tick(vessel.getLevel(), vessel);
            }
        });
    }
}
