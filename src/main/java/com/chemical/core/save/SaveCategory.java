package com.chemical.core.save;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Stable identity of one persisted save schema (one block-entity family).
 *
 * <p>Categories are open, not an enum: a content mod or an add-on can register
 * its own schema with {@link MigrationRegistry}. The five built-in categories
 * are the block entities shipped by the mod; their ids are part of the save
 * compatibility contract and must never change.</p>
 *
 * @param id lower-case id ({@code [a-z0-9_.-]}, 1..64 characters)
 */
public record SaveCategory(String id)
{
    // declared before the constants: the canonical constructor validates against it
    private static final Pattern ID_PATTERN = Pattern.compile("[a-z0-9_.-]{1,64}");

    /** Vessel block entity (container, engine snapshot, dosing, thermometer). */
    public static final SaveCategory VESSEL = new SaveCategory("vessel");
    /** Continuous process block entity (CSTR / flash / PFR / separation devices). */
    public static final SaveCategory CONTINUOUS_PROCESS = new SaveCategory("continuous_process");
    /** PID process controller block entity. */
    public static final SaveCategory CONTROLLER = new SaveCategory("controller");
    /** Pump block entity. */
    public static final SaveCategory PUMP = new SaveCategory("pump");
    /** Heating mantle / magnetic stirrer settings block entity. */
    public static final SaveCategory MACHINE_SETTINGS = new SaveCategory("machine_settings");
    /**
     * V9-a multiblock controller block entity: structure intent (pattern id,
     * state, base kind) plus the reused process container/settings payload.
     */
    public static final SaveCategory MULTIBLOCK = new SaveCategory("multiblock");
    /**
     * P2b per-player guide progress (ADR-001 D6). Stored in the player's Forge
     * persistent data, not in a block entity; the category exists so the same
     * SaveSchema/MigrationRegistry contract covers this additive player tag.
     */
    public static final SaveCategory GUIDE_PROGRESS = new SaveCategory("guide_progress");

    public SaveCategory
    {
        if (id == null || !ID_PATTERN.matcher(id).matches())
            throw new IllegalArgumentException("save category id must match [a-z0-9_.-]{1,64}: " + id);
    }

    /** Parses an id (used by extension registration and tests). */
    public static Optional<SaveCategory> of(String id)
    {
        if (id == null) return Optional.empty();
        String normalized = id.trim().toLowerCase(Locale.ROOT);
        if (!ID_PATTERN.matcher(normalized).matches()) return Optional.empty();
        return Optional.of(new SaveCategory(normalized));
    }

    @Override
    public String toString()
    {
        return id;
    }
}
