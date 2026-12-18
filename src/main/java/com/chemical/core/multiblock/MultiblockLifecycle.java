package com.chemical.core.multiblock;

/**
 * Pure state-transition rule for a multiblock controller (V9-a).
 *
 * <p>The persisted intent is one of {@link MultiblockState#IDLE},
 * {@link MultiblockState#FORMED} or {@link MultiblockState#BROKEN}. An
 * explicit assemble is handled by the controller itself; this rule only answers
 * "given the persisted intent and the current structure check, what should the
 * controller be now?".</p>
 *
 * <ul>
 *   <li>{@code IDLE} never auto-forms: only a player/command assemble can move
 *       it to {@code FORMED}.</li>
 *   <li>{@code FORMED} + match stays {@code FORMED}; a mismatch turns it
 *       {@code BROKEN} (contents kept).</li>
 *   <li>{@code BROKEN} + match auto-recovers to {@code FORMED}; a mismatch
 *       stays {@code BROKEN}.</li>
 *   <li>An unloaded member makes either assembled intent {@code UNLOADED}
 *       (transient, intent preserved); {@code IDLE} stays {@code IDLE}.</li>
 * </ul>
 */
public final class MultiblockLifecycle
{
    public enum Outcome
    {
        /** At least one member chunk is not loaded; no block was read. */
        UNLOADED,
        /** Every cell and port passed. */
        MATCH,
        /** At least one cell or port failed. */
        MISMATCH
    }

    private MultiblockLifecycle()
    {
    }

    /** Next state for a persisted intent and a structure-check outcome. */
    public static MultiblockState evaluate(MultiblockState persisted, Outcome outcome)
    {
        MultiblockState intent = persisted == null ? MultiblockState.IDLE : persisted;
        if (!intent.persistable())
        {
            // an UNLOADED value is not an intent; treat it as "was formed" only
            // when the caller lost the intent, otherwise it cannot be persisted
            intent = MultiblockState.IDLE;
        }
        if (intent == MultiblockState.IDLE) return MultiblockState.IDLE;
        if (outcome == null) return MultiblockState.BROKEN;
        return switch (outcome)
        {
            case UNLOADED -> MultiblockState.UNLOADED;
            case MATCH -> MultiblockState.FORMED;
            case MISMATCH -> MultiblockState.BROKEN;
        };
    }

    /** The state written to disk for a current state (UNLOADED keeps the previous intent). */
    public static MultiblockState persistedOf(MultiblockState current, MultiblockState previousPersisted)
    {
        if (current != null && current.persistable()) return current;
        if (previousPersisted != null && previousPersisted.persistable()) return previousPersisted;
        return MultiblockState.IDLE;
    }

    /** True when a structure check should be attempted for this persisted intent. */
    public static boolean trackStructure(MultiblockState persisted)
    {
        return persisted == MultiblockState.FORMED || persisted == MultiblockState.BROKEN;
    }
}
