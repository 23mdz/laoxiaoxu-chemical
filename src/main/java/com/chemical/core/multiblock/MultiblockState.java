package com.chemical.core.multiblock;

import java.util.Locale;

/**
 * Logical lifecycle state of a multiblock controller (V9-a).
 *
 * <p>{@link #UNLOADED} is transient: it means at least one member chunk is not
 * loaded, so the structure cannot be inspected right now. The persisted intent
 * (idle / formed / broken) stays untouched in the controller; only
 * {@link #IDLE}, {@link #FORMED} and {@link #BROKEN} are written to disk.</p>
 */
public enum MultiblockState
{
    /** Never assembled, or explicitly disassembled. No ports, no process. */
    IDLE,
    /** Structure matched and the controller was assembled. Ports open. */
    FORMED,
    /** Was assembled, but the structure no longer matches. Contents kept. */
    BROKEN,
    /** At least one member chunk is not loaded; ports closed, no forced load. */
    UNLOADED;

    /** Lower-case persistence name ({@code idle}/{@code formed}/{@code broken}). */
    public String persistedName()
    {
        return name().toLowerCase(Locale.ROOT);
    }

    /** True when this state may be written to a save tag. */
    public boolean persistable()
    {
        return this != UNLOADED;
    }

    /** Parses a persisted name; unknown or transient values fall back to {@link #IDLE}. */
    public static MultiblockState fromPersisted(String name)
    {
        if (name == null) return IDLE;
        return switch (name.trim().toLowerCase(Locale.ROOT))
        {
            case "formed" -> FORMED;
            case "broken" -> BROKEN;
            default -> IDLE;
        };
    }

    /** Parses any state name including the transient {@link #UNLOADED}. */
    public static MultiblockState fromName(String name)
    {
        if (name == null) return IDLE;
        if ("unloaded".equalsIgnoreCase(name.trim())) return UNLOADED;
        return fromPersisted(name);
    }
}
