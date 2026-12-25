package com.chemical.world.api;

/**
 * Runtime lifecycle of one placed world-device block entity (ADR-001 D7, P4b).
 *
 * <p>The declaration/binding states ({@code DECLARED}, {@code BOUND},
 * {@code UNAVAILABLE}) live in {@link WorldDeviceRegistry}. This enum starts
 * once a block entity exists:</p>
 *
 * <ul>
 *   <li>{@link #READY}: the device is bound and the block entity is present
 *       (block placed or block entity loaded, or chunk reloaded).</li>
 *   <li>{@link #ACTIVE}: the first server tick ran; the runtime is ticked on
 *       the server.</li>
 *   <li>{@link #UNLOADED}: the chunk unloaded; a reload moves the entity back
 *       to {@link #READY}.</li>
 *   <li>{@link #REMOVED}: the block was removed; no further runtime callback
 *       is invoked.</li>
 *   <li>{@link #FAILED}: binding or a runtime callback failed. Tick is
 *       disabled and the stored NBT is preserved; the runtime is not called
 *       again.</li>
 * </ul>
 */
public enum WorldDeviceLifecycle
{
    READY,
    ACTIVE,
    UNLOADED,
    REMOVED,
    FAILED
}
