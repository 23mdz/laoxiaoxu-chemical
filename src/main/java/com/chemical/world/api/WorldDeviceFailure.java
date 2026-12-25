package com.chemical.world.api;

import java.util.Objects;

/**
 * One bounded diagnostic record of a world-device runtime failure.
 *
 * <p>The platform never lets a runtime {@link RuntimeException} escape into
 * the server tick or the chunk save path. Failures are recorded in a bounded
 * list ({@link #MAX_RECORDED} entries, oldest dropped first) with a bounded
 * message; the full list is exposed through
 * {@link WorldDeviceBlockEntity#failures()}.</p>
 *
 * @param kind    stable failure category
 * @param message bounded human-readable detail
 */
public record WorldDeviceFailure(Kind kind, String message)
{
    /** Maximum number of failure records kept per block entity. */
    public static final int MAX_RECORDED = 8;

    /** Stable failure categories; the names are part of the diagnostics contract. */
    public enum Kind
    {
        /** The declaration is missing, binding failed or registry keys disagree. */
        DEVICE_UNAVAILABLE,
        /** {@code createRuntime()} threw or returned {@code null}. */
        RUNTIME_CREATION_FAILED,
        /** The runtime {@code load} callback threw. */
        LOAD_CALLBACK_FAILED,
        /** The runtime {@code onLoad} callback threw. */
        ON_LOAD_CALLBACK_FAILED,
        /** The runtime {@code onPlaced} callback threw. */
        ON_PLACED_CALLBACK_FAILED,
        /** The runtime {@code tick} callback threw; tick is disabled. */
        TICK_CALLBACK_FAILED,
        /** The runtime {@code save} callback threw or returned {@code null}. */
        SAVE_CALLBACK_FAILED,
        /** The runtime {@code onUnload} callback threw. */
        ON_UNLOAD_CALLBACK_FAILED,
        /** The runtime {@code onRemoved} callback threw. */
        ON_REMOVED_CALLBACK_FAILED,
        /** The runtime {@code onMenuOpened} callback threw. */
        ON_MENU_OPENED_CALLBACK_FAILED,
        /** The runtime {@code onAction} callback threw; the action is rejected. */
        ACTION_CALLBACK_FAILED,
        /** Stored NBT was left untouched (legacy, future, mismatched or malformed). */
        LOAD_PRESERVED,
        /** A save was refused and the stored NBT was left untouched. */
        SAVE_PRESERVED
    }

    public WorldDeviceFailure
    {
        Objects.requireNonNull(kind, "kind");
        message = message == null ? "" : WorldDeviceValidation.bounded(message);
    }
}
