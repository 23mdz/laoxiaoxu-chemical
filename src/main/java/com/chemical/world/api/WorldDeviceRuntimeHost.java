package com.chemical.world.api;

import com.chemical.api.NamespacedId;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Package-private runtime engine behind {@link WorldDeviceBlockEntity}.
 *
 * <p>It owns the instance lifecycle state machine, lazy runtime creation,
 * {@link RuntimeException} isolation, the bounded failure log and the
 * {@link WorldDeviceNbt} envelope save/load rules. Keeping it free of direct
 * block-entity state makes the rules testable without a live Forge level.</p>
 */
final class WorldDeviceRuntimeHost
{
    /** Minimal view the base block entity provides to a callback context. */
    interface Source
    {
        Level level();

        BlockPos pos();

        BlockState state();

        boolean isClientSide();

        void markDirty();
    }

    private final WorldDeviceSpi device;
    private final NamespacedId deviceId;
    private final int runtimeDataVersion;
    private final Supplier<WorldDeviceRuntime> runtimeFactory;
    private final Source source;
    private final ArrayDeque<WorldDeviceFailure> failures = new ArrayDeque<>();
    private long failureCount;
    private WorldDeviceRuntime runtime;
    private WorldDeviceLifecycle state;
    private boolean tickDisabled;
    private boolean preserveOriginal;
    private CompoundTag storedTag = new CompoundTag();
    private WorldDeviceNbt.LoadStatus lastLoadStatus;
    private WorldDeviceNbt.SaveStatus lastSaveStatus;

    WorldDeviceRuntimeHost(WorldDeviceSpi device, NamespacedId deviceId, int runtimeDataVersion,
                           Supplier<WorldDeviceRuntime> runtimeFactory, Source source,
                           String unavailableReason)
    {
        this.device = device;
        this.deviceId = Objects.requireNonNull(deviceId, "deviceId");
        this.runtimeDataVersion = runtimeDataVersion;
        this.runtimeFactory = Objects.requireNonNull(runtimeFactory, "runtimeFactory");
        this.source = Objects.requireNonNull(source, "source");
        if (device == null)
        {
            fail(WorldDeviceFailure.Kind.DEVICE_UNAVAILABLE,
                    unavailableReason == null || unavailableReason.isEmpty()
                            ? "device is not available" : unavailableReason);
        }
        else
        {
            state = WorldDeviceLifecycle.READY;
        }
    }

    WorldDeviceLifecycle state()
    {
        return state;
    }

    boolean tickDisabled()
    {
        return tickDisabled;
    }

    /** True while the device is bound and the runtime is READY or ACTIVE. */
    boolean usable()
    {
        return device != null
                && (state == WorldDeviceLifecycle.READY
                        || state == WorldDeviceLifecycle.ACTIVE)
                && !tickDisabled;
    }

    WorldDeviceSpi device()
    {
        return device;
    }

    List<WorldDeviceFailure> failures()
    {
        return List.copyOf(failures);
    }

    long failureCount()
    {
        return failureCount;
    }

    WorldDeviceNbt.LoadStatus lastLoadStatus()
    {
        return lastLoadStatus;
    }

    WorldDeviceNbt.SaveStatus lastSaveStatus()
    {
        return lastSaveStatus;
    }

    /**
     * Handles {@code BlockEntity.load}: snapshots the original tag, reads the
     * envelope and forwards a matching payload to the runtime. Legacy, future,
     * mismatched and malformed tags are never handed to the runtime and are
     * preserved by {@link #save}.
     */
    void load(CompoundTag tag)
    {
        if (state == WorldDeviceLifecycle.REMOVED)
        {
            return;
        }
        CompoundTag incoming = tag == null ? new CompoundTag() : tag;
        storedTag = incoming.copy();
        if (device == null)
        {
            lastLoadStatus = null;
            preserveOriginal = true;
            return;
        }
        WorldDeviceNbt.Loaded loaded;
        try
        {
            loaded = WorldDeviceNbt.load(incoming, device, runtimeDataVersion);
        }
        catch (RuntimeException error)
        {
            lastLoadStatus = null;
            fail(WorldDeviceFailure.Kind.LOAD_CALLBACK_FAILED,
                    "device envelope could not be read: " + describe(error));
            return;
        }
        lastLoadStatus = loaded.status();
        if (state == WorldDeviceLifecycle.FAILED)
        {
            preserveOriginal = true;
            return;
        }
        switch (loaded.status())
        {
            case READY ->
            {
                preserveOriginal = false;
                WorldDeviceRuntime loadedRuntime = ensureRuntime();
                if (loadedRuntime == null)
                {
                    preserveOriginal = true;
                    return;
                }
                WorldDeviceContext context = newContext();
                try
                {
                    loadedRuntime.load(loaded.data(), loaded.runtimeDataVersion(), context);
                }
                catch (RuntimeException error)
                {
                    fail(WorldDeviceFailure.Kind.LOAD_CALLBACK_FAILED, describe(error));
                    preserveOriginal = true;
                }
                finally
                {
                    context.close();
                }
            }
            case MISSING -> preserveOriginal = false;
            case LEGACY, FUTURE, MISMATCH, MALFORMED ->
            {
                preserveOriginal = true;
                fail(WorldDeviceFailure.Kind.LOAD_PRESERVED,
                        "stored device data preserved (" + loaded.status() + "): "
                                + loaded.reason());
            }
        }
    }

    /** Handles Forge's {@code BlockEntity.onLoad} (level enter / chunk reload). */
    void onLoad()
    {
        if (state == WorldDeviceLifecycle.FAILED || state == WorldDeviceLifecycle.REMOVED)
        {
            return;
        }
        if (state == WorldDeviceLifecycle.UNLOADED)
        {
            state = WorldDeviceLifecycle.READY;
        }
        if (state != WorldDeviceLifecycle.READY)
        {
            return;
        }
        WorldDeviceRuntime runtime = ensureRuntime();
        if (runtime == null)
        {
            return;
        }
        WorldDeviceContext context = newContext();
        try
        {
            runtime.onLoad(context);
        }
        catch (RuntimeException error)
        {
            fail(WorldDeviceFailure.Kind.ON_LOAD_CALLBACK_FAILED, describe(error));
        }
        finally
        {
            context.close();
        }
    }

    /** Handles the block's {@code setPlacedBy}. */
    void onPlaced()
    {
        if (state != WorldDeviceLifecycle.READY && state != WorldDeviceLifecycle.ACTIVE)
        {
            return;
        }
        WorldDeviceRuntime runtime = ensureRuntime();
        if (runtime == null)
        {
            return;
        }
        WorldDeviceContext context = newContext();
        try
        {
            runtime.onPlaced(context);
        }
        catch (RuntimeException error)
        {
            fail(WorldDeviceFailure.Kind.ON_PLACED_CALLBACK_FAILED, describe(error));
        }
        finally
        {
            context.close();
        }
    }

    /** Handles one server game tick. */
    void tick()
    {
        if (tickDisabled
                || (state != WorldDeviceLifecycle.READY && state != WorldDeviceLifecycle.ACTIVE))
        {
            return;
        }
        WorldDeviceRuntime runtime = ensureRuntime();
        if (runtime == null)
        {
            return;
        }
        if (state == WorldDeviceLifecycle.READY)
        {
            state = WorldDeviceLifecycle.ACTIVE;
        }
        WorldDeviceContext context = newContext();
        try
        {
            runtime.tick(context);
        }
        catch (RuntimeException error)
        {
            fail(WorldDeviceFailure.Kind.TICK_CALLBACK_FAILED, describe(error));
        }
        finally
        {
            context.close();
        }
    }

    /** Handles Forge's {@code BlockEntity.onChunkUnloaded}. */
    void onUnload()
    {
        if (state != WorldDeviceLifecycle.READY && state != WorldDeviceLifecycle.ACTIVE)
        {
            return;
        }
        state = WorldDeviceLifecycle.UNLOADED;
        WorldDeviceRuntime runtime = this.runtime;
        if (runtime == null)
        {
            return;
        }
        WorldDeviceContext context = newContext();
        try
        {
            runtime.onUnload(context);
        }
        catch (RuntimeException error)
        {
            fail(WorldDeviceFailure.Kind.ON_UNLOAD_CALLBACK_FAILED, describe(error));
        }
        finally
        {
            context.close();
        }
    }

    /** Handles block removal (once, before the block entity is dropped). */
    void onRemoved()
    {
        if (state == WorldDeviceLifecycle.REMOVED)
        {
            return;
        }
        if (state == WorldDeviceLifecycle.FAILED)
        {
            state = WorldDeviceLifecycle.REMOVED;
            return;
        }
        state = WorldDeviceLifecycle.REMOVED;
        WorldDeviceRuntime runtime = this.runtime;
        if (runtime == null)
        {
            return;
        }
        WorldDeviceContext context = newContext();
        try
        {
            runtime.onRemoved(context);
        }
        catch (RuntimeException error)
        {
            preserveOriginal = true;
            record(WorldDeviceFailure.Kind.ON_REMOVED_CALLBACK_FAILED, describe(error));
        }
        finally
        {
            context.close();
        }
    }

    /**
     * Handles {@code BlockEntity.setRemoved}. The Forge chunk-unload path calls
     * {@code onChunkUnloaded} first (UNLOADED); a removal without that hook
     * falls back to {@link #onRemoved()}.
     */
    void removedFromLevel()
    {
        if (state == WorldDeviceLifecycle.REMOVED || state == WorldDeviceLifecycle.UNLOADED)
        {
            return;
        }
        onRemoved();
    }

    /** Menu-open callback, called by the platform menu helper after its checks. */
    void onMenuOpened()
    {
        if (state != WorldDeviceLifecycle.READY && state != WorldDeviceLifecycle.ACTIVE)
        {
            return;
        }
        WorldDeviceRuntime runtime = ensureRuntime();
        if (runtime == null)
        {
            return;
        }
        WorldDeviceContext context = newContext();
        try
        {
            runtime.onMenuOpened(context);
        }
        catch (RuntimeException error)
        {
            record(WorldDeviceFailure.Kind.ON_MENU_OPENED_CALLBACK_FAILED, describe(error));
        }
        finally
        {
            context.close();
        }
    }

    /**
     * Dispatches one already-validated action envelope to the runtime. Any
     * {@link RuntimeException} from {@code onAction} is recorded and isolated;
     * the device keeps ticking.
     *
     * @return true only when the runtime callback completed without throwing
     */
    boolean onAction(WorldDeviceActionEnvelope envelope)
    {
        if (envelope == null || !deviceId.equals(envelope.deviceId()))
        {
            return false;
        }
        if (state != WorldDeviceLifecycle.READY && state != WorldDeviceLifecycle.ACTIVE)
        {
            return false;
        }
        WorldDeviceRuntime runtime = ensureRuntime();
        if (runtime == null)
        {
            return false;
        }
        WorldDeviceContext context = newContext();
        try
        {
            runtime.onAction(envelope, context);
            return true;
        }
        catch (RuntimeException error)
        {
            record(WorldDeviceFailure.Kind.ACTION_CALLBACK_FAILED, describe(error));
            return false;
        }
        finally
        {
            context.close();
        }
    }

    /**
     * Handles {@code BlockEntity.saveAdditional}: merges the original stored
     * keys into the output and, only for a healthy device, asks the runtime for
     * a payload and writes it through {@link WorldDeviceNbt#save}. Any failure
     * restores the output and keeps the previously stored tag.
     */
    void save(CompoundTag output)
    {
        Objects.requireNonNull(output, "output");
        mergeStored(output);
        if (device == null || preserveOriginal
                || state == WorldDeviceLifecycle.FAILED
                || state == WorldDeviceLifecycle.REMOVED)
        {
            return;
        }
        WorldDeviceRuntime runtime = ensureRuntime();
        if (runtime == null)
        {
            return;
        }
        CompoundTag before = output.copy();
        CompoundTag payload;
        WorldDeviceContext context = newContext();
        try
        {
            payload = runtime.save(context);
        }
        catch (RuntimeException error)
        {
            restore(output, before);
            fail(WorldDeviceFailure.Kind.SAVE_CALLBACK_FAILED, describe(error));
            return;
        }
        finally
        {
            context.close();
        }
        if (payload == null)
        {
            restore(output, before);
            fail(WorldDeviceFailure.Kind.SAVE_CALLBACK_FAILED, "save() returned null");
            return;
        }
        try
        {
            WorldDeviceNbt.Saved saved =
                    WorldDeviceNbt.save(output, device, runtimeDataVersion, payload);
            lastSaveStatus = saved.status();
            if (!saved.written())
            {
                restore(output, before);
                fail(WorldDeviceFailure.Kind.SAVE_PRESERVED, saved.reason());
                return;
            }
        }
        catch (RuntimeException error)
        {
            restore(output, before);
            fail(WorldDeviceFailure.Kind.SAVE_CALLBACK_FAILED, describe(error));
            return;
        }
        storedTag = output.copy();
    }

    private WorldDeviceRuntime ensureRuntime()
    {
        if (runtime != null)
        {
            return runtime;
        }
        if (device == null || state == WorldDeviceLifecycle.FAILED
                || state == WorldDeviceLifecycle.REMOVED)
        {
            return null;
        }
        WorldDeviceRuntime created;
        try
        {
            created = runtimeFactory.get();
        }
        catch (RuntimeException error)
        {
            fail(WorldDeviceFailure.Kind.RUNTIME_CREATION_FAILED, describe(error));
            return null;
        }
        if (created == null)
        {
            fail(WorldDeviceFailure.Kind.RUNTIME_CREATION_FAILED,
                    "createRuntime() returned null");
            return null;
        }
        runtime = created;
        return runtime;
    }

    private WorldDeviceContext newContext()
    {
        return new WorldDeviceContext(source, device, deviceId, runtimeDataVersion, state);
    }

    private void mergeStored(CompoundTag output)
    {
        for (String key : storedTag.getAllKeys())
        {
            if (output.contains(key))
            {
                continue;
            }
            Tag value = storedTag.get(key);
            if (value != null)
            {
                output.put(key, value.copy());
            }
        }
    }

    private static void restore(CompoundTag target, CompoundTag backup)
    {
        for (String key : new ArrayList<>(target.getAllKeys()))
        {
            target.remove(key);
        }
        target.merge(backup);
    }

    private void fail(WorldDeviceFailure.Kind kind, String message)
    {
        record(kind, message);
        state = WorldDeviceLifecycle.FAILED;
        tickDisabled = true;
        preserveOriginal = true;
    }

    private void record(WorldDeviceFailure.Kind kind, String message)
    {
        failureCount++;
        failures.addLast(new WorldDeviceFailure(kind, message));
        while (failures.size() > WorldDeviceFailure.MAX_RECORDED)
        {
            failures.removeFirst();
        }
    }

    private static String describe(Throwable error)
    {
        String message = error.getMessage();
        if (message == null || message.isEmpty())
        {
            return error.getClass().getSimpleName();
        }
        return error.getClass().getSimpleName() + ": " + message;
    }
}
