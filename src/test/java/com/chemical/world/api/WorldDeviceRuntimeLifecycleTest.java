package com.chemical.world.api;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4b-1 lifecycle state machine, callback ordering, exception isolation and
 * markDirty tests. The base block entity is driven headlessly (null Forge
 * block entity type) so no real Forge level is required.
 */
class WorldDeviceRuntimeLifecycleTest
{
    private WorldDeviceSpi.Descriptor device;

    @BeforeAll
    static void bootstrapVanillaRegistries() throws ReflectiveOperationException
    {
        WorldDeviceRuntimeTestSupport.bootstrap();
    }

    @BeforeEach
    void declareAndBind()
    {
        WorldDevices.clear();
        device = WorldDeviceRuntimeTestSupport.declareAndBind();
    }

    @AfterEach
    void clearRegistry()
    {
        WorldDevices.clear();
    }

    @Test
    void startsReadyWithBoundDescriptorAndRuntimeIsLazy()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        int[] created = {0};
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(() ->
                {
                    created[0]++;
                    return runtime;
                });

        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());
        assertEquals(0, created[0], "the runtime must not be created by the constructor");
        assertTrue(entity.boundDevice().isPresent());
        assertEquals(device, entity.boundDevice().orElseThrow());
        assertTrue(entity.failures().isEmpty());
        assertFalse(entity.tickDisabled());

        entity.onLoad();
        entity.tickServer();
        entity.tickServer();
        assertEquals(1, created[0], "the runtime must be created once");
        assertEquals(List.of("onLoad", "tick", "tick"), runtime.events);
    }

    @Test
    void freshPlacementRunsOnLoadThenOnPlacedThenTick()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());
        entity.onLoad();
        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());
        entity.notifyPlaced();
        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());
        entity.tickServer();
        assertEquals(WorldDeviceLifecycle.ACTIVE, entity.lifecycleState());
        entity.tickServer();

        assertEquals(List.of("onLoad", "onPlaced", "tick", "tick"), runtime.events);
        assertTrue(entity.failures().isEmpty());
        assertEquals(WorldDeviceLifecycle.ACTIVE, runtime.seenLifecycle);
        assertEquals(WorldDeviceRuntimeTestSupport.DEVICE_ID, runtime.seenDeviceId);
        assertTrue(runtime.seenServerSide);
        assertEquals(new BlockPos(1, 2, 3), runtime.seenPos);
    }

    @Test
    void loadRestoresPayloadBeforeOnLoad()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        CompoundTag data = WorldDeviceRuntimeTestSupport.payload();
        CompoundTag stored = WorldDeviceRuntimeTestSupport.readyTag(device, 1, data);

        entity.load(stored);
        assertEquals(List.of("load"), runtime.events);
        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());
        assertEquals(data, runtime.loadedData);
        assertEquals(1, runtime.loadedVersion);
        assertEquals(WorldDeviceNbt.LoadStatus.READY, entity.lastLoadStatus());

        entity.onLoad();
        entity.tickServer();
        assertEquals(List.of("load", "onLoad", "tick"), runtime.events);
        assertEquals(WorldDeviceLifecycle.ACTIVE, entity.lifecycleState());
        assertFalse(runtime.events.contains("onPlaced"));
    }

    @Test
    void chunkUnloadAndReloadTransitions()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        entity.onLoad();
        entity.tickServer();
        assertEquals(WorldDeviceLifecycle.ACTIVE, entity.lifecycleState());

        entity.onChunkUnloaded();
        assertEquals(WorldDeviceLifecycle.UNLOADED, entity.lifecycleState());
        entity.tickServer();
        assertEquals(1, runtime.tickCalls, "an unloaded chunk must not tick");

        entity.onLoad();
        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());
        entity.tickServer();
        assertEquals(WorldDeviceLifecycle.ACTIVE, entity.lifecycleState());
        assertEquals(List.of("onLoad", "tick", "onUnload", "onLoad", "tick"),
                runtime.events);
        assertTrue(entity.failures().isEmpty());
    }

    @Test
    void setRemovedAfterUnloadDoesNotInvokeOnRemoved()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        entity.onLoad();
        entity.onChunkUnloaded();
        entity.setRemoved();

        assertEquals(WorldDeviceLifecycle.UNLOADED, entity.lifecycleState());
        assertFalse(runtime.events.contains("onRemoved"));
        assertEquals(0, runtime.removedCalls);
    }

    @Test
    void blockRemovalInvokesOnRemovedOnceAndStopsFurtherCallbacks()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        entity.onLoad();
        entity.tickServer();
        entity.notifyBlockRemoved();
        entity.notifyBlockRemoved();
        entity.setRemoved();

        assertEquals(WorldDeviceLifecycle.REMOVED, entity.lifecycleState());
        assertEquals(1, runtime.removedCalls);

        entity.tickServer();
        entity.onLoad();
        entity.notifyPlaced();
        entity.notifyMenuOpened();
        assertEquals(List.of("onLoad", "tick", "onRemoved"), runtime.events);
        assertTrue(entity.failures().isEmpty());
    }

    @Test
    void setRemovedWithoutBlockHookFallsBackToOnRemoved()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        entity.onLoad();
        entity.setRemoved();

        assertEquals(WorldDeviceLifecycle.REMOVED, entity.lifecycleState());
        assertEquals(1, runtime.removedCalls);
        assertEquals(List.of("onLoad", "onRemoved"), runtime.events);
    }

    @Test
    void declaredButUnboundDeviceNeverCreatesRuntimeAndPreservesNbt()
    {
        WorldDevices.clear();
        WorldDeviceSpi.Descriptor declared = WorldDeviceRuntimeTestSupport.descriptor();
        WorldDevices.register(declared); // declaration only: no bind() call

        int[] created = {0};
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(() ->
                {
                    created[0]++;
                    return runtime;
                });

        assertUnavailable(entity, runtime, created);
        CompoundTag original = WorldDeviceRuntimeTestSupport.readyTag(
                declared, 1, WorldDeviceRuntimeTestSupport.payload());
        original.putString("legacy_key", "keep");
        entity.load(original);
        assertUnavailable(entity, runtime, created);
        assertEquals(original, entity.saveWithoutMetadata());
    }

    @Test
    void failedBindingMarksDeviceUnavailable()
    {
        WorldDevices.clear();
        WorldDeviceSpi.Descriptor declared = WorldDeviceRuntimeTestSupport.descriptor();
        WorldDevices.register(declared);
        WorldDeviceRegistry.BindReport report =
                WorldDevices.bind(new WorldDeviceTestSupport.FakeProbe());
        assertFalse(report.allBound());

        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        int[] created = {0};
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(() ->
                {
                    created[0]++;
                    return runtime;
                });

        assertUnavailable(entity, runtime, created);
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.DEVICE_UNAVAILABLE));
        assertTrue(entity.boundDevice().isEmpty());
    }

    private static void assertUnavailable(WorldDeviceRuntimeTestSupport.TestEntity entity,
                                          WorldDeviceRuntimeTestSupport.FakeRuntime runtime,
                                          int[] created)
    {
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.tickDisabled());
        assertEquals(0, created[0]);
        assertEquals(0, runtime.events.size());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.DEVICE_UNAVAILABLE));
        assertTrue(entity.boundDevice().isEmpty());
    }

    @Test
    void runtimeCreationFailureIsIsolated()
    {
        Supplier<WorldDeviceRuntime> exploding = () ->
        {
            throw new IllegalStateException("factory boom");
        };
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(exploding);
        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());

        entity.onLoad();
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.tickDisabled());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.RUNTIME_CREATION_FAILED
                        && failure.message().contains("factory boom")));

        entity.tickServer();
        assertEquals(1, entity.failures().size());
    }

    @Test
    void nullRuntimeIsTreatedAsCreationFailure()
    {
        Supplier<WorldDeviceRuntime> nullRuntime = () -> null;
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(nullRuntime);

        entity.onLoad();
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.RUNTIME_CREATION_FAILED));
    }

    @Test
    void markDirtyIsForwardedAndContextExpiresAfterCallback()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        runtime.tickMarksDirty = true;
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        entity.onLoad();
        entity.tickServer();

        assertEquals(1, entity.dirtyCount, "context.markDirty() must call setChanged()");
        assertNotNull(runtime.capturedContext);
        assertThrows(IllegalStateException.class,
                () -> runtime.capturedContext.markDirty());
        assertThrows(IllegalStateException.class,
                () -> runtime.capturedContext.deviceId());
    }

    @Test
    void tickFailureDisablesTickAndPreservesNbt()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        CompoundTag original = WorldDeviceRuntimeTestSupport.readyTag(
                device, 1, WorldDeviceRuntimeTestSupport.payload());
        original.putString("legacy_key", "keep");
        entity.load(original);
        runtime.tickError = new IllegalStateException("tick boom");

        entity.tickServer();
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.tickDisabled());
        assertEquals(1, runtime.tickCalls);
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.TICK_CALLBACK_FAILED
                        && failure.message().contains("tick boom")));

        entity.tickServer();
        assertEquals(1, runtime.tickCalls, "a failed tick must stop further ticks");
        assertEquals(0, runtime.saveCalls);
        assertEquals(original, entity.saveWithoutMetadata(),
                "a failed device must write the original NBT unchanged");
        assertEquals(0, runtime.saveCalls);
    }

    @Test
    void loadFailureIsIsolatedAndPreservesNbt()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        runtime.loadError = new IllegalStateException("load boom");
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        CompoundTag original = WorldDeviceRuntimeTestSupport.readyTag(
                device, 1, WorldDeviceRuntimeTestSupport.payload());
        original.putString("legacy_key", "keep");

        entity.load(original);
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.tickDisabled());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.LOAD_CALLBACK_FAILED
                        && failure.message().contains("load boom")));

        entity.tickServer();
        assertEquals(0, runtime.tickCalls);
        assertEquals(original, entity.saveWithoutMetadata());
        assertEquals(0, runtime.saveCalls);
    }

    @Test
    void onLoadFailureIsIsolated()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        CompoundTag original = WorldDeviceRuntimeTestSupport.readyTag(
                device, 1, WorldDeviceRuntimeTestSupport.payload());
        entity.load(original);
        runtime.onLoadError = new IllegalStateException("onLoad boom");

        entity.onLoad();
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.tickDisabled());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.ON_LOAD_CALLBACK_FAILED));
        entity.tickServer();
        assertEquals(0, runtime.tickCalls);
        assertEquals(original, entity.saveWithoutMetadata());
    }

    @Test
    void onPlacedFailureIsIsolated()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        entity.onLoad();
        runtime.placedError = new IllegalStateException("placed boom");

        entity.notifyPlaced();
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.tickDisabled());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.ON_PLACED_CALLBACK_FAILED));
        entity.tickServer();
        assertEquals(0, runtime.tickCalls);
    }

    @Test
    void saveFailureIsIsolatedAndKeepsPreviousNbt()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        CompoundTag original = WorldDeviceRuntimeTestSupport.readyTag(
                device, 1, WorldDeviceRuntimeTestSupport.payload());
        original.putString("legacy_key", "keep");
        entity.load(original);
        runtime.saveError = new IllegalStateException("save boom");

        assertEquals(original, entity.saveWithoutMetadata());
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.tickDisabled());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.SAVE_CALLBACK_FAILED
                        && failure.message().contains("save boom")));
        assertEquals(1, runtime.saveCalls);

        entity.saveWithoutMetadata();
        assertEquals(1, runtime.saveCalls, "a failed save must not retry the runtime");
    }

    @Test
    void nullSavePayloadIsTreatedAsFailure()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        runtime.returnNullSave = true;
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        entity.onLoad();

        CompoundTag saved = entity.saveWithoutMetadata();
        assertFalse(WorldDeviceNbt.hasEnvelope(saved));
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.SAVE_CALLBACK_FAILED));
    }

    @Test
    void unloadFailureIsIsolated()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        entity.onLoad();
        runtime.unloadError = new IllegalStateException("unload boom");

        entity.onChunkUnloaded();
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.tickDisabled());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.ON_UNLOAD_CALLBACK_FAILED));
        entity.setRemoved();
        assertEquals(WorldDeviceLifecycle.REMOVED, entity.lifecycleState());
        assertEquals(0, runtime.removedCalls, "a failed device gets no removal callback");
    }

    @Test
    void removalFailureIsIsolated()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        entity.onLoad();
        runtime.removedError = new IllegalStateException("removed boom");

        entity.notifyBlockRemoved();
        assertEquals(WorldDeviceLifecycle.REMOVED, entity.lifecycleState());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.ON_REMOVED_CALLBACK_FAILED));
        entity.setRemoved();
        assertEquals(1, runtime.removedCalls);
    }

    @Test
    void menuFailuresAreIsolatedAndBounded()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        entity.onLoad();
        entity.tickServer();
        runtime.menuError = new IllegalStateException("m".repeat(2000));

        for (int i = 0; i < 20; i++)
        {
            entity.notifyMenuOpened();
        }

        assertEquals(WorldDeviceLifecycle.ACTIVE, entity.lifecycleState());
        assertFalse(entity.tickDisabled());
        assertEquals(20, runtime.menuCalls);
        assertEquals(20L, entity.failureCount());
        assertEquals(WorldDeviceFailure.MAX_RECORDED, entity.failures().size());
        assertTrue(entity.failures().stream().allMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.ON_MENU_OPENED_CALLBACK_FAILED));
        assertTrue(entity.failures().stream().allMatch(failure ->
                failure.message().length() <= 512));
        entity.tickServer();
        assertEquals(2, runtime.tickCalls, "a menu failure must not disable ticking");
    }

    @Test
    void contextIsClosedAfterEveryCallback()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        entity.onLoad();
        WorldDeviceContext context = runtime.capturedContext;
        assertNotNull(context);
        assertThrows(IllegalStateException.class, context::markDirty);
    }
}
