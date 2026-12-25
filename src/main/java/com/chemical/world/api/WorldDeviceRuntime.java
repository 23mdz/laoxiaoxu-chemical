package com.chemical.world.api;

import net.minecraft.nbt.CompoundTag;

/**
 * Callback contract an add-on supplies for one placed world-device block
 * entity (ADR-001 D7, P4b).
 *
 * <p>The platform base {@link WorldDeviceBlockEntity} owns the block-entity
 * lifecycle, the server tick, {@code markDirty}, exception isolation and the
 * versioned {@link WorldDeviceNbt} envelope. The runtime only implements the
 * business callbacks below. Every method has a safe no-op default, so an
 * add-on overrides only what it needs.</p>
 *
 * <p>The {@link WorldDeviceContext} handed to a callback is valid only for the
 * duration of that callback; the base closes it afterwards. A runtime must not
 * retain a context (or the mutable level/block state behind it) for later
 * calls; keep your own state instead.</p>
 *
 * <p>Exceptions: the base catches {@link RuntimeException} from every
 * callback, records a bounded {@link WorldDeviceFailure} and never lets the
 * exception reach the server tick or chunk save path. Failure of a data or
 * tick callback ({@code load}, {@code onLoad}, {@code onPlaced}, {@code tick},
 * {@code save}, {@code onUnload}) disables the runtime for that block entity
 * and preserves the stored NBT. A failure of the menu placeholder only records
 * the failure; the device keeps ticking. The runtime is created lazily, only
 * after the block entity resolves a bound descriptor.</p>
 */
public interface WorldDeviceRuntime
{
    /**
     * Called after the block was placed (on the side that placed it). Forge
     * calls {@code onLoad} when the block entity enters the level, so on a
     * fresh placement {@code onLoad} runs before {@code onPlaced}.
     */
    default void onPlaced(WorldDeviceContext context)
    {
    }

    /**
     * Called when the block entity entered the level: fresh placement, chunk
     * load (after {@link #load}) or chunk reload (after {@link #onUnload}).
     */
    default void onLoad(WorldDeviceContext context)
    {
    }

    /**
     * Called when the chunk unloads, before the serializer's removal step.
     * The same block entity may later receive {@link #onLoad} on reload.
     */
    default void onUnload(WorldDeviceContext context)
    {
    }

    /**
     * Called once when the block is removed from the level (not on a chunk
     * unload). After this callback the runtime is never called again.
     */
    default void onRemoved(WorldDeviceContext context)
    {
    }

    /** Called once per server game tick while the device is READY or ACTIVE. */
    default void tick(WorldDeviceContext context)
    {
    }

    /**
     * Returns the add-on payload to store inside the platform envelope. The
     * platform deep-copies the payload; returning {@code null} is treated as a
     * failure and preserves the previously stored NBT.
     */
    default CompoundTag save(WorldDeviceContext context)
    {
        return new CompoundTag();
    }

    /**
     * Called with the stored payload when the envelope matches this device.
     *
     * @param data               deep copy of the stored {@code data} payload
     * @param runtimeDataVersion the add-on payload version stored in the envelope
     */
    default void load(CompoundTag data, int runtimeDataVersion, WorldDeviceContext context)
    {
    }

    /**
     * Placeholder for the P4b-2 menu path: called by the platform only after
     * the menu pre-check. A failure is isolated and recorded but does not
     * disable the device.
     */
    default void onMenuOpened(WorldDeviceContext context)
    {
    }
}
