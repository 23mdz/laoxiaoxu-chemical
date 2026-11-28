package com.chemical.apparatus.network.behavior;

import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Registry of network node behaviors. Apparatus JSON references behaviors by
 * name; third-party mods may register new behaviors at any time (the vessel
 * only asks the registry, so no Java change is needed to add a new device
 * behavior once it is registered).
 */
public final class NetworkNodeBehaviorRegistry
{
    private static final Map<String, NetworkNodeBehavior> BEHAVIORS = new LinkedHashMap<>();

    private NetworkNodeBehaviorRegistry()
    {
    }

    public static void register(NetworkNodeBehavior behavior)
    {
        if (behavior != null && behavior.id() != null)
            BEHAVIORS.put(behavior.id().toLowerCase(Locale.ROOT), behavior);
    }

    public static void unregister(String id)
    {
        if (id != null) BEHAVIORS.remove(id.toLowerCase(Locale.ROOT));
    }

    public static NetworkNodeBehavior get(String id)
    {
        return id == null ? null : BEHAVIORS.get(id.toLowerCase(Locale.ROOT));
    }

    public static Set<String> known()
    {
        return Set.copyOf(BEHAVIORS.keySet());
    }

    /** Resolved behaviors for a node, in declaration order. */
    public static List<NetworkNodeBehavior> behaviorsFor(NetworkNode node)
    {
        List<NetworkNodeBehavior> result = new ArrayList<>();
        for (String id : node.behaviorIds())
        {
            NetworkNodeBehavior behavior = get(id);
            if (behavior != null) result.add(behavior);
        }
        return result;
    }

    /** Runs every behavior declared by the node for one network tick. */
    public static void tick(NetworkNode node, ApparatusNetwork network)
    {
        for (NetworkNodeBehavior behavior : behaviorsFor(node))
        {
            try
            {
                behavior.onNetworkTick(node, network);
            }
            catch (RuntimeException e)
            {
                com.chemical.ChemicalMod.LOGGER.error(
                        "Network behavior '{}' threw at {}", behavior.id(), node.getNodePos(), e);
            }
        }
    }

    /** Flags -> behavior ids (legacy attachment compatibility). */
    public static Set<String> idsFromFlags(com.chemical.apparatus.ApparatusType type)
    {
        Set<String> ids = new LinkedHashSet<>();
        if (type.hasFlag("CONDENSES")) ids.add("distillation");
        if (type.hasFlag("FRACTIONATES")) ids.add("distillation");
        if (type.hasFlag("FILTERS")) ids.add("filtration");
        if (type.hasFlag("SEPARATES")) ids.add("separation");
        return ids;
    }
}
