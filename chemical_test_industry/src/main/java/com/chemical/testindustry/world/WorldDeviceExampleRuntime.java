package com.chemical.testindustry.world;

import com.chemical.world.api.WorldDeviceActionEnvelope;
import com.chemical.world.api.WorldDeviceContext;
import com.chemical.world.api.WorldDeviceRuntime;
import net.minecraft.nbt.CompoundTag;

/**
 * Runtime callbacks of the example world device.
 *
 * <p>The runtime only holds the device's own state: a level in
 * {@code [0, 3]} and a server tick counter. Lifecycle, exception isolation, the
 * versioned NBT envelope, {@code markDirty} forwarding and the server ticker are
 * owned by the platform base block entity; this class never touches the level,
 * block entity or menu directly.</p>
 *
 * <p>Payload written into the platform envelope: {@code level} (int, clamped to
 * {@code [0, 3]} on load) and {@code ticks} (non-negative int). The payload
 * version is {@link WorldDeviceExampleBlockEntity#RUNTIME_DATA_VERSION}.</p>
 */
public final class WorldDeviceExampleRuntime implements WorldDeviceRuntime
{
    /** Payload key of the level. */
    public static final String TAG_LEVEL = "level";
    /** Payload key of the tick counter. */
    public static final String TAG_TICKS = "ticks";
    /** A server tick marks the block entity dirty every this many ticks. */
    public static final int DIRTY_INTERVAL_TICKS = 20;

    private int level;
    private int ticks;

    /** Current level, always in {@code [0, 3]}. */
    public int level()
    {
        return level;
    }

    /** Server ticks processed since the state was last loaded. */
    public int ticks()
    {
        return ticks;
    }

    @Override
    public void onPlaced(WorldDeviceContext context)
    {
        // A fresh placement keeps the loaded/default level; the base owns the callback order.
    }

    @Override
    public void onLoad(WorldDeviceContext context)
    {
        // Called when the block entity enters the level or its chunk reloads.
    }

    @Override
    public void onUnload(WorldDeviceContext context)
    {
        // The base keeps the NBT and calls onLoad again after a chunk reload.
    }

    @Override
    public void onRemoved(WorldDeviceContext context)
    {
        // No runtime callback is invoked after removal.
    }

    @Override
    public void onMenuOpened(WorldDeviceContext context)
    {
        // The base already checked distance, interaction rights and availability.
    }

    @Override
    public void tick(WorldDeviceContext context)
    {
        ticks++;
        if (ticks % DIRTY_INTERVAL_TICKS == 0)
        {
            context.markDirty();
        }
    }

    @Override
    public void onAction(WorldDeviceActionEnvelope envelope, WorldDeviceContext context)
    {
        if (!WorldDeviceExample.actionId().equals(envelope.actionId()))
        {
            throw new IllegalArgumentException("unsupported action " + envelope.actionId());
        }
        int requested = WorldDeviceExampleActionCodec.instance().decode(envelope.payload());
        level = requested;
        context.markDirty();
    }

    @Override
    public CompoundTag save(WorldDeviceContext context)
    {
        CompoundTag data = new CompoundTag();
        data.putInt(TAG_LEVEL, level);
        data.putInt(TAG_TICKS, ticks);
        return data;
    }

    @Override
    public void load(CompoundTag data, int runtimeDataVersion, WorldDeviceContext context)
    {
        // Future payload versions are rejected by the base before this callback;
        // older versions may be migrated here in a real add-on.
        level = clampLevel(data.getInt(TAG_LEVEL));
        ticks = Math.max(0, data.getInt(TAG_TICKS));
    }

    static int clampLevel(int value)
    {
        return Math.max(WorldDeviceExample.MIN_LEVEL,
                Math.min(WorldDeviceExample.MAX_LEVEL, value));
    }
}
