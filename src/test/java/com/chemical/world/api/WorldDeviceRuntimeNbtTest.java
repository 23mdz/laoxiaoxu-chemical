package com.chemical.world.api;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4b-1 world-device envelope save/load rules: a matching envelope round-trips
 * the add-on payload, unknown keys survive a save, and legacy/future/mismatched
 * or malformed tags are preserved untouched without calling the runtime.
 */
class WorldDeviceRuntimeNbtTest
{
    private static final String ENVELOPE = WorldDeviceNbt.ENVELOPE_KEY;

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
    void envelopeRoundTripsThroughSaveAndReload()
    {
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        runtime.payload = WorldDeviceRuntimeTestSupport.payload();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        entity.onLoad();
        entity.tickServer();
        CompoundTag saved = entity.saveWithoutMetadata();
        assertTrue(saved.contains(ENVELOPE));
        CompoundTag envelope = saved.getCompound(ENVELOPE);
        assertEquals(WorldDeviceNbt.DATA_VERSION,
                envelope.getInt(WorldDeviceNbt.DATA_VERSION_KEY));
        assertEquals("testindustry:retort",
                envelope.getString(WorldDeviceNbt.DEVICE_ID_KEY));
        assertEquals("testindustry", envelope.getString(WorldDeviceNbt.OWNER_KEY));
        assertEquals(1, envelope.getInt(WorldDeviceNbt.PROTOCOL_KEY));
        assertEquals(WorldDeviceRuntimeTestSupport.RUNTIME_DATA_VERSION,
                envelope.getInt(WorldDeviceNbt.RUNTIME_DATA_VERSION_KEY));
        assertEquals(WorldDeviceRuntimeTestSupport.payload(),
                envelope.getCompound(WorldDeviceNbt.DATA_KEY));
        assertEquals(WorldDeviceNbt.SaveStatus.SAVED, entity.lastSaveStatus());
        assertEquals(1, runtime.saveCalls);

        WorldDeviceRuntimeTestSupport.FakeRuntime reloadRuntime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        reloadRuntime.payload = WorldDeviceRuntimeTestSupport.payload();
        WorldDeviceRuntimeTestSupport.TestEntity reloaded =
                WorldDeviceRuntimeTestSupport.entity(reloadRuntime);
        reloaded.load(saved);
        assertEquals(List.of("load"), reloadRuntime.events);
        assertEquals(WorldDeviceRuntimeTestSupport.payload(), reloadRuntime.loadedData);
        assertEquals(WorldDeviceRuntimeTestSupport.RUNTIME_DATA_VERSION,
                reloadRuntime.loadedVersion);
        assertEquals(WorldDeviceNbt.LoadStatus.READY, reloaded.lastLoadStatus());
        assertTrue(reloaded.failures().isEmpty());
        assertEquals(WorldDeviceLifecycle.READY, reloaded.lifecycleState());

        reloaded.onLoad();
        reloaded.tickServer();
        assertEquals(saved, reloaded.saveWithoutMetadata(),
                "a save after a matching reload must keep the same envelope");
    }

    @Test
    void savePreservesUnknownTopLevelAndEnvelopeKeysAndUpdatesPayload()
    {
        CompoundTag payload = WorldDeviceRuntimeTestSupport.payload();
        CompoundTag original = WorldDeviceRuntimeTestSupport.readyTag(device, 1, payload);
        original.putString("custom_top", "keep-top");
        CompoundTag envelope = original.getCompound(ENVELOPE);
        envelope.putString("custom_envelope", "keep-envelope");
        envelope.putBoolean("unknown_flag", true);
        original.put(ENVELOPE, envelope);

        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        CompoundTag updated = new CompoundTag();
        updated.putInt("count", 99);
        runtime.payload = updated;
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);

        entity.load(original);
        assertEquals(payload, runtime.loadedData);
        entity.onLoad();
        CompoundTag savedTag = entity.saveWithoutMetadata();
        assertEquals("keep-top", savedTag.getString("custom_top"));
        CompoundTag savedEnvelope = savedTag.getCompound(ENVELOPE);
        assertEquals("keep-envelope", savedEnvelope.getString("custom_envelope"));
        assertTrue(savedEnvelope.getBoolean("unknown_flag"));
        assertEquals(updated, savedEnvelope.getCompound(WorldDeviceNbt.DATA_KEY));
        assertEquals("testindustry:retort",
                savedEnvelope.getString(WorldDeviceNbt.DEVICE_ID_KEY));
        assertEquals(WorldDeviceNbt.SaveStatus.SAVED, entity.lastSaveStatus());
    }

    @Test
    void legacyTagIsPreservedWithoutCallingRuntime()
    {
        CompoundTag original = new CompoundTag();
        original.putInt("legacy_count", 3);
        original.putString("legacy_name", "old");

        int[] created = {0};
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(() ->
                {
                    created[0]++;
                    return runtime;
                });

        entity.load(original);
        assertEquals(WorldDeviceNbt.LoadStatus.LEGACY, entity.lastLoadStatus());
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.tickDisabled());
        assertEquals(0, created[0], "legacy data must not create the runtime");
        assertEquals(0, runtime.events.size());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.LOAD_PRESERVED));
        assertEquals(original, entity.saveWithoutMetadata());

        entity.onLoad();
        entity.tickServer();
        entity.notifyPlaced();
        entity.notifyMenuOpened();
        assertEquals(0, created[0]);
        assertEquals(0, runtime.events.size());
        assertEquals(original, entity.saveWithoutMetadata());
    }

    @Test
    void futureEnvelopeVersionIsPreserved()
    {
        CompoundTag original = WorldDeviceRuntimeTestSupport.readyTag(
                device, 1, WorldDeviceRuntimeTestSupport.payload());
        CompoundTag envelope = original.getCompound(ENVELOPE);
        envelope.putInt(WorldDeviceNbt.DATA_VERSION_KEY, WorldDeviceNbt.DATA_VERSION + 1);
        original.put(ENVELOPE, envelope);

        assertPreserved(original, WorldDeviceNbt.LoadStatus.FUTURE);
    }

    @Test
    void futureRuntimeDataVersionIsPreserved()
    {
        CompoundTag original = WorldDeviceRuntimeTestSupport.readyTag(
                device, WorldDeviceRuntimeTestSupport.RUNTIME_DATA_VERSION + 1,
                WorldDeviceRuntimeTestSupport.payload());

        assertPreserved(original, WorldDeviceNbt.LoadStatus.FUTURE);
    }

    @Test
    void wrongDeviceOwnerOrProtocolIsPreserved()
    {
        WorldDeviceSpi.Descriptor other =
                WorldDeviceTestSupport.descriptor("other", "retort");
        CompoundTag wrongDevice = WorldDeviceRuntimeTestSupport.readyTag(
                other, 1, WorldDeviceRuntimeTestSupport.payload());
        assertPreserved(wrongDevice, WorldDeviceNbt.LoadStatus.MISMATCH);

        CompoundTag wrongOwner = WorldDeviceRuntimeTestSupport.readyTag(
                device, 1, WorldDeviceRuntimeTestSupport.payload());
        CompoundTag ownerEnvelope = wrongOwner.getCompound(ENVELOPE);
        ownerEnvelope.putString(WorldDeviceNbt.OWNER_KEY, "other");
        wrongOwner.put(ENVELOPE, ownerEnvelope);
        assertPreserved(wrongOwner, WorldDeviceNbt.LoadStatus.MISMATCH);

        CompoundTag wrongProtocol = WorldDeviceRuntimeTestSupport.readyTag(
                device, 1, WorldDeviceRuntimeTestSupport.payload());
        CompoundTag protocolEnvelope = wrongProtocol.getCompound(ENVELOPE);
        protocolEnvelope.putInt(WorldDeviceNbt.PROTOCOL_KEY, 2);
        wrongProtocol.put(ENVELOPE, protocolEnvelope);
        assertPreserved(wrongProtocol, WorldDeviceNbt.LoadStatus.MISMATCH);
    }

    @Test
    void malformedEnvelopeIsPreserved()
    {
        CompoundTag notCompound = new CompoundTag();
        notCompound.putString(ENVELOPE, "not a compound");
        assertPreserved(notCompound, WorldDeviceNbt.LoadStatus.MALFORMED);

        CompoundTag missingVersion = new CompoundTag();
        CompoundTag envelope = new CompoundTag();
        envelope.putString(WorldDeviceNbt.DEVICE_ID_KEY, "testindustry:retort");
        missingVersion.put(ENVELOPE, envelope);
        assertPreserved(missingVersion, WorldDeviceNbt.LoadStatus.MALFORMED);

        CompoundTag noData = WorldDeviceRuntimeTestSupport.readyTag(
                device, 1, WorldDeviceRuntimeTestSupport.payload());
        CompoundTag noDataEnvelope = noData.getCompound(ENVELOPE);
        noDataEnvelope.remove(WorldDeviceNbt.DATA_KEY);
        noData.put(ENVELOPE, noDataEnvelope);
        assertPreserved(noData, WorldDeviceNbt.LoadStatus.MALFORMED);
    }

    @Test
    void emptyTagStartsAFreshDevice()
    {
        int[] created = {0};
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(() ->
                {
                    created[0]++;
                    return runtime;
                });

        entity.load(new CompoundTag());
        assertEquals(WorldDeviceNbt.LoadStatus.MISSING, entity.lastLoadStatus());
        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());
        assertEquals(0, created[0], "an empty tag needs no runtime load callback");
        assertTrue(runtime.events.isEmpty());
        assertTrue(entity.failures().isEmpty());

        entity.onLoad();
        assertEquals(1, created[0]);
        assertEquals(List.of("onLoad"), runtime.events);
        CompoundTag saved = entity.saveWithoutMetadata();
        assertTrue(WorldDeviceNbt.hasEnvelope(saved));
        assertEquals(WorldDeviceNbt.SaveStatus.SAVED, entity.lastSaveStatus());
    }

    @Test
    void failedSaveAfterAGoodSaveKeepsTheLastGoodTag()
    {
        CompoundTag payload = WorldDeviceRuntimeTestSupport.payload();
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        runtime.payload = payload;
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(runtime);
        entity.onLoad();
        CompoundTag good = entity.saveWithoutMetadata();

        CompoundTag changed = new CompoundTag();
        changed.putInt("count", 42);
        runtime.payload = changed;
        runtime.saveError = new IllegalStateException("save boom");
        CompoundTag failed = entity.saveWithoutMetadata();

        assertEquals(good, failed,
                "a failed save must keep the last good envelope instead of a partial one");
        assertTrue(entity.tickDisabled());
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertEquals(2, runtime.saveCalls);
    }

    private void assertPreserved(CompoundTag original, WorldDeviceNbt.LoadStatus expected)
    {
        int[] created = {0};
        WorldDeviceRuntimeTestSupport.FakeRuntime runtime =
                new WorldDeviceRuntimeTestSupport.FakeRuntime();
        WorldDeviceRuntimeTestSupport.TestEntity entity =
                WorldDeviceRuntimeTestSupport.entity(() ->
                {
                    created[0]++;
                    return runtime;
                });

        entity.load(original);
        assertEquals(expected, entity.lastLoadStatus());
        assertEquals(WorldDeviceLifecycle.FAILED, entity.lifecycleState());
        assertTrue(entity.tickDisabled());
        assertEquals(0, created[0], "preserved data must not create the runtime");
        assertEquals(0, runtime.events.size());
        assertTrue(entity.failures().stream().anyMatch(failure ->
                failure.kind() == WorldDeviceFailure.Kind.LOAD_PRESERVED));
        assertEquals(original, entity.saveWithoutMetadata(),
                "preserved data must be written back byte-for-byte");

        entity.onLoad();
        entity.tickServer();
        entity.notifyMenuOpened();
        assertEquals(0, runtime.events.size());
        assertEquals(original, entity.saveWithoutMetadata());
    }
}
