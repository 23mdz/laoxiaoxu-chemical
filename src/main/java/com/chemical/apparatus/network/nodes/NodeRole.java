package com.chemical.apparatus.network.nodes;

import com.chemical.apparatus.ApparatusRegistry;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The physical role a vessel plays in a network, derived from the pieces
 * mounted on its neck. Stage 3 uses these roles instead of a separate block
 * entity per equipment type (small modules, Create-style).
 */
public enum NodeRole
{
    CONDENSER,
    COLUMN,
    SEPARATOR,
    FILTER;

    public static Set<NodeRole> rolesOf(List<String> attachments)
    {
        Set<NodeRole> roles = EnumSet.noneOf(NodeRole.class);
        if (attachments == null) return roles;
        for (String id : attachments)
        {
            var type = ApparatusRegistry.get(id);
            if (type.isEmpty()) continue;
            if (type.get().hasFlag("CONDENSES")) roles.add(CONDENSER);
            if (type.get().hasFlag("FRACTIONATES")) roles.add(COLUMN);
            if (type.get().hasFlag("SEPARATES")) roles.add(SEPARATOR);
            if (type.get().hasFlag("FILTERS")) roles.add(FILTER);
        }
        return roles;
    }
}
