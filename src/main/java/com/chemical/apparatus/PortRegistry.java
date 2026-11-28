package com.chemical.apparatus;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Maps an apparatus id to the port standard of its neck, and computes the seal
 * state of a vessel from the pieces mounted on it. Data driven: the port type
 * comes from the apparatus JSON ({@code "port_type"}, default by shape).
 */
public final class PortRegistry
{
    private static final Map<String, PortType> TABLE = new HashMap<>();

    private PortRegistry()
    {
    }

    public static void register(String apparatusId, PortType type)
    {
        if (apparatusId != null && type != null) TABLE.put(apparatusId, type);
    }

    /** Port standard of an apparatus neck (unknown ids default to a ground joint). */
    public static PortType get(String apparatusId)
    {
        return TABLE.getOrDefault(apparatusId, PortType.GROUND_JOINT);
    }

    /** Rebuilds the table from the loaded apparatus definitions. */
    public static synchronized void rebuildFromApparatus()
    {
        TABLE.clear();
        for (ApparatusType type : ApparatusRegistry.all())
            TABLE.put(type.id(), type.portType());
    }

    public static void reload()
    {
        rebuildFromApparatus();
    }

    /**
     * Seal state of a vessel neck with the given mounted pieces: LEAK when any
     * piece cannot mate with the neck standard, SEALED when all can, OPEN when
     * nothing is mounted.
     */
    public static SealState sealOf(String vesselApparatusId, List<String> attachments)
    {
        if (attachments == null || attachments.isEmpty()) return SealState.OPEN;
        PortType neck = get(vesselApparatusId);
        for (String attachment : attachments)
            if (!PortType.canMate(neck, get(attachment))) return SealState.LEAK;
        return SealState.SEALED;
    }
}
