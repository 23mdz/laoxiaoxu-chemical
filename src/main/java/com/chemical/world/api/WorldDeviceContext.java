package com.chemical.world.api;

import com.chemical.api.NamespacedId;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Transient context passed to one {@link WorldDeviceRuntime} callback.
 *
 * <p>The platform creates a fresh context for every callback and closes it
 * immediately afterwards. Any call on a closed context throws
 * {@link IllegalStateException}; the add-on must not retain it. Use
 * {@link #markDirty()} to ask the base to call {@code setChanged()} on the
 * block entity instead of touching the block entity directly.</p>
 */
public final class WorldDeviceContext
{
    private final WorldDeviceRuntimeHost.Source source;
    private final WorldDeviceSpi device;
    private final NamespacedId deviceId;
    private final int runtimeDataVersion;
    private final WorldDeviceLifecycle lifecycle;
    private boolean active = true;

    WorldDeviceContext(WorldDeviceRuntimeHost.Source source, WorldDeviceSpi device,
                       NamespacedId deviceId, int runtimeDataVersion,
                       WorldDeviceLifecycle lifecycle)
    {
        this.source = source;
        this.device = device;
        this.deviceId = deviceId;
        this.runtimeDataVersion = runtimeDataVersion;
        this.lifecycle = lifecycle;
    }

    /** The bound descriptor of this block entity; never {@code null}. */
    public WorldDeviceSpi device()
    {
        checkActive();
        return device;
    }

    /** The bound device id. */
    public NamespacedId deviceId()
    {
        checkActive();
        return deviceId;
    }

    /** The add-on payload version declared by this block entity. */
    public int runtimeDataVersion()
    {
        checkActive();
        return runtimeDataVersion;
    }

    /**
     * The level the block entity currently belongs to, or {@code null} when it
     * is not attached yet (for example during an early {@code load}).
     */
    public Level level()
    {
        checkActive();
        return source.level();
    }

    /** Immutable position of the block entity. */
    public BlockPos pos()
    {
        checkActive();
        return source.pos();
    }

    /** Current block state of the block entity. */
    public BlockState blockState()
    {
        checkActive();
        return source.state();
    }

    /** True when the context is on the logical server (or not attached yet). */
    public boolean serverSide()
    {
        checkActive();
        return !source.isClientSide();
    }

    /** Lifecycle state at the moment of this callback. */
    public WorldDeviceLifecycle lifecycle()
    {
        checkActive();
        return lifecycle;
    }

    /**
     * Requests the base block entity to call {@code setChanged()} (mark dirty).
     * Safe to call more than once during one callback.
     */
    public void markDirty()
    {
        checkActive();
        source.markDirty();
    }

    void close()
    {
        active = false;
    }

    private void checkActive()
    {
        if (!active)
        {
            throw new IllegalStateException(
                    "WorldDeviceContext is only valid for the duration of its callback");
        }
    }
}
