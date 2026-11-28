package com.chemical.apparatus.network;

import com.chemical.blockentity.VesselBlockEntity;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/**
 * Textual visual state of a network for {@code /chemistry debug network}: what
 * each node is doing (seal, temperature, contents, roles) and the network-wide
 * tick cost. Kept server-safe so the command can call it anywhere.
 */
public final class NetworkVisualState
{
    private NetworkVisualState()
    {
    }

    public static List<String> describe(ApparatusNetwork network, Level level)
    {
        List<String> lines = new ArrayList<>();
        if (network == null)
        {
            lines.add("no apparatus network");
            return lines;
        }
        for (NetworkNode node : network.nodes())
        {
            String roles = "";
            if (node instanceof VesselBlockEntity vessel)
            {
                var r = com.chemical.apparatus.network.nodes.NodeRole.rolesOf(vessel.getAttachments());
                roles = r.isEmpty() ? "plain" : r.toString();
            }
            lines.add(node.getNodeKind() + " " + node.getNodePos().toShortString()
                    + " roles=" + roles + " " + node.getNodeState());
        }
        lines.add(String.format("edges=%d active=%s tick=%d us",
                network.edgeCount(), network.active(), network.lastTickCostNs() / 1000));
        return lines;
    }
}
