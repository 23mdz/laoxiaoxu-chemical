package com.chemical.testindustry.world;

import com.chemical.TestBootstrap;
import com.chemical.api.NamespacedId;
import com.chemical.testindustry.TestIndustryIds;
import com.chemical.world.api.WorldDeviceActionEnvelope;
import com.chemical.world.api.WorldDeviceBlockEntity;
import com.chemical.world.api.WorldDeviceFailure;
import com.chemical.world.api.WorldDeviceLifecycle;
import com.chemical.world.api.WorldDeviceMenuRules;
import com.chemical.world.api.WorldDeviceNbt;
import com.chemical.world.api.WorldDevices;
import com.chemical.world.network.WorldDeviceActionAcks;
import com.chemical.world.network.WorldDeviceActionDispatcher;
import com.chemical.world.network.WorldDeviceActionLimiter;
import com.chemical.world.network.WorldDeviceActionNetwork;
import com.chemical.world.network.WorldDeviceActionStatus;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.inventory.ContainerData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4b-2b base + real-addon lifecycle tests: server tick, mark-dirty cadence,
 * chunk unload/reload, block removal, envelope round trip, explicit legacy
 * adoption, future-envelope preservation, menu data/authorization policy,
 * action authorization through the platform dispatcher and exception
 * isolation, all using the actual {@code chemical_test_industry} example
 * classes. The base block entity is constructed headlessly with a null Forge
 * type; real placement is the dev-server smoke, not this JUnit.
 */
class TestIndustryWorldDeviceLifecycleTest
{
    private static final NamespacedId DEVICE_ID = WorldDeviceExample.deviceId();
    private static final NamespacedId ACTION_ID = WorldDeviceExample.actionId();
    private static final BlockPos POS = TestIndustryWorldDeviceFixtures.POS;

    @BeforeAll
    static void bootstrapVanillaRegistries() throws ReflectiveOperationException
    {
        TestBootstrap.bootstrapOnce();
    }

    @BeforeEach
    void declareAndBind()
    {
        WorldDevices.clear();
        WorldDeviceActionAcks.clear();
        TestIndustryWorldDeviceFixtures.declareAndBind();
    }

    @AfterEach
    void cleanRegistry()
    {
        WorldDevices.clear();
        WorldDeviceActionAcks.clear();
    }

    @Test
    void lifecycleRunsThroughLoadTickUnloadReloadAndRemoval()
    {
        TestIndustryWorldDeviceFixtures.CountingEntity entity =
                new TestIndustryWorldDeviceFixtures.CountingEntity();
        assertTrue(entity.usable());
        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());
        assertEquals(0, entity.ticks());
        assertTrue(entity.failures().isEmpty());
        assertEquals(DEVICE_ID.toString(), entity.boundDevice().orElseThrow().id());

        entity.onLoad();
        entity.tickServer();
        assertEquals(WorldDeviceLifecycle.ACTIVE, entity.lifecycleState());
        assertEquals(1, entity.ticks());
        for (int i = 0; i < 19; i++)
        {
            entity.tickServer();
        }
        assertEquals(20, entity.ticks());
        assertEquals(1, entity.dirtyCount,
                "the example runtime calls markDirty every 20 server ticks");

        entity.onChunkUnloaded();
        assertEquals(WorldDeviceLifecycle.UNLOADED, entity.lifecycleState());
        entity.tickServer();
        assertEquals(20, entity.ticks(), "an unloaded chunk must not tick the runtime");

        entity.onLoad();
        assertEquals(WorldDeviceLifecycle.READY, entity.lifecycleState());
        entity.tickServer();
        assertEquals(WorldDeviceLifecycle.ACTIVE, entity.lifecycleState());
        assertEquals(21, entity.ticks());

        entity.setRemoved();
        assertEquals(WorldDeviceLifecycle.REMOVED, entity.lifecycleState());
        entity.tickServer();
        assertEquals(21, entity.ticks(), "a removed device must not tick");
        assertTrue(entity.failures().isEmpty());
    }

    @Test
    void envelopeRoundTripRestoresTheAddonPayloadAndDeclaredVersion()
    {
        WorldDeviceExampleBlockEntity saved = TestIndustryWorldDeviceFixtures.exampleEntity();
        assertTrue(saved.notifyAction(actionEnvelope(2)));
        saved.tickServer();
        saved.tickServer();
        saved.tickServer();
        assertEquals(2, saved.level());
        assertEquals(3, saved.ticks());

        CompoundTag tag = saved.saveWithoutMetadata();
        assertTrue(WorldDeviceNbt.hasEnvelope(tag));
        CompoundTag envelope = tag.getCompound(WorldDeviceNbt.ENVELOPE_KEY);
        assertEquals(WorldDeviceNbt.DATA_VERSION,
                envelope.getInt(WorldDeviceNbt.DATA_VERSION_KEY));
        assertEquals(DEVICE_ID.toString(), envelope.getString(WorldDeviceNbt.DEVICE_ID_KEY));
        assertEquals(TestIndustryIds.MOD_ID, envelope.getString(WorldDeviceNbt.OWNER_KEY));
        assertEquals(1, envelope.getInt(WorldDeviceNbt.PROTOCOL_KEY));
        assertEquals(WorldDeviceExampleBlockEntity.RUNTIME_DATA_VERSION,
                envelope.getInt(WorldDeviceNbt.RUNTIME_DATA_VERSION_KEY));
        CompoundTag data = envelope.getCompound(WorldDeviceNbt.DATA_KEY);
        assertEquals(2, data.getInt(WorldDeviceExampleRuntime.TAG_LEVEL));
        assertEquals(3, data.getInt(WorldDeviceExampleRuntime.TAG_TICKS));

        WorldDeviceExampleBlockEntity reloaded =
                TestIndustryWorldDeviceFixtures.exampleEntity();
        reloaded.load(tag);
        assertEquals(WorldDeviceNbt.LoadStatus.READY, reloaded.lastLoadStatus());
        assertEquals(2, reloaded.level());
        assertEquals(3, reloaded.ticks());
        assertTrue(reloaded.usable());
        assertTrue(reloaded.failures().isEmpty());

        CompoundTag second = reloaded.saveWithoutMetadata();
        assertEquals(2, second.getCompound(WorldDeviceNbt.ENVELOPE_KEY)
                .getCompound(WorldDeviceNbt.DATA_KEY).getInt(WorldDeviceExampleRuntime.TAG_LEVEL));
        assertEquals(3, second.getCompound(WorldDeviceNbt.ENVELOPE_KEY)
                .getCompound(WorldDeviceNbt.DATA_KEY).getInt(WorldDeviceExampleRuntime.TAG_TICKS));
    }

    @Test
    void explicitLegacyAdapterAdoptsOldTopLevelKeysWithoutDeletingThem()
    {
        WorldDeviceExampleBlockEntity entity = TestIndustryWorldDeviceFixtures.exampleEntity();
        CompoundTag legacy = new CompoundTag();
        legacy.putInt("level", 2);
        legacy.putInt("ticks", 7);

        entity.load(legacy);
        assertEquals(WorldDeviceNbt.LoadStatus.READY, entity.lastLoadStatus());
        assertEquals(2, entity.level());
        assertEquals(7, entity.ticks());
        assertTrue(WorldDeviceNbt.hasEnvelope(legacy),
                "the addon adapter writes a platform envelope before the base reads it");
        assertEquals(2, legacy.getInt("level"),
                "the addon adapter must not delete the original top-level keys");
        assertEquals(7, legacy.getInt("ticks"));
        CompoundTag envelope = legacy.getCompound(WorldDeviceNbt.ENVELOPE_KEY);
        assertEquals(DEVICE_ID.toString(), envelope.getString(WorldDeviceNbt.DEVICE_ID_KEY));
        assertEquals(TestIndustryIds.MOD_ID, envelope.getString(WorldDeviceNbt.OWNER_KEY));
        assertEquals(2, envelope.getCompound(WorldDeviceNbt.DATA_KEY)
                .getInt(WorldDeviceExampleRuntime.TAG_LEVEL));
        assertTrue(entity.failures().isEmpty());
    }

    @Test
    void futureEnvelopePreservesTheOriginalTagAndSkipsTheRuntime()
    {
        WorldDeviceExampleBlockEntity source = TestIndustryWorldDeviceFixtures.exampleEntity();
        assertTrue(source.notifyAction(actionEnvelope(3)));
        source.tickServer();
        CompoundTag future = source.saveWithoutMetadata();
        CompoundTag envelope = future.getCompound(WorldDeviceNbt.ENVELOPE_KEY);
        envelope.putInt(WorldDeviceNbt.DATA_VERSION_KEY, WorldDeviceNbt.DATA_VERSION + 1);
        future.put(WorldDeviceNbt.ENVELOPE_KEY, envelope);

        WorldDeviceExampleBlockEntity loaded =
                TestIndustryWorldDeviceFixtures.exampleEntity();
        loaded.load(future);
        assertEquals(WorldDeviceNbt.LoadStatus.FUTURE, loaded.lastLoadStatus());
        assertEquals(0, loaded.level(), "a future envelope must not reach the runtime");
        assertEquals(0, loaded.ticks());
        assertTrue(loaded.failures().stream()
                .anyMatch(failure -> failure.kind() == WorldDeviceFailure.Kind.LOAD_PRESERVED));

        CompoundTag saved = loaded.saveWithoutMetadata();
        assertEquals(WorldDeviceNbt.DATA_VERSION + 1,
                saved.getCompound(WorldDeviceNbt.ENVELOPE_KEY)
                        .getInt(WorldDeviceNbt.DATA_VERSION_KEY),
                "the future envelope must be preserved byte-for-byte");
        assertEquals(3, saved.getCompound(WorldDeviceNbt.ENVELOPE_KEY)
                .getCompound(WorldDeviceNbt.DATA_KEY).getInt(WorldDeviceExampleRuntime.TAG_LEVEL));
    }

    @Test
    void unboundDeviceNeverAdoptsLegacyDataAndPreservesTheTag()
    {
        WorldDevices.clear();
        WorldDeviceExampleBlockEntity unbound =
                TestIndustryWorldDeviceFixtures.exampleEntity();
        assertFalse(unbound.usable());
        assertTrue(unbound.boundDevice().isEmpty());
        assertTrue(unbound.failures().stream()
                .anyMatch(failure -> failure.kind() == WorldDeviceFailure.Kind.DEVICE_UNAVAILABLE));

        CompoundTag legacy = new CompoundTag();
        legacy.putInt("level", 2);
        legacy.putInt("ticks", 5);
        unbound.load(legacy);
        assertFalse(WorldDeviceNbt.hasEnvelope(legacy),
                "an unavailable device must not rewrite legacy NBT");
        assertEquals(0, unbound.level());
        assertEquals(0, unbound.ticks());
        assertTrue(unbound.lastLoadStatus() == null,
                "an unavailable device never reads an envelope at all");
        CompoundTag saved = unbound.saveWithoutMetadata();
        assertFalse(WorldDeviceNbt.hasEnvelope(saved));
        assertEquals(2, saved.getInt("level"));
        assertEquals(5, saved.getInt("ticks"));
    }

    @Test
    void invalidActionPayloadIsIsolatedAndTheDeviceKeepsTicking()
    {
        WorldDeviceExampleBlockEntity entity = TestIndustryWorldDeviceFixtures.exampleEntity();
        entity.onLoad();
        entity.tickServer();
        int before = entity.ticks();

        WorldDeviceActionEnvelope invalid = new WorldDeviceActionEnvelope(
                DEVICE_ID, POS, ACTION_ID, WorldDeviceExampleActionCodec.CODEC_VERSION,
                new byte[]{9});
        assertFalse(entity.notifyAction(invalid));
        assertEquals(1, entity.failureCount());
        assertEquals(WorldDeviceFailure.Kind.ACTION_CALLBACK_FAILED,
                entity.failures().get(0).kind());
        assertTrue(entity.usable());
        assertFalse(entity.tickDisabled());
        assertEquals(0, entity.level());

        entity.tickServer();
        assertEquals(before + 1, entity.ticks(),
                "an action failure must not disable the server tick");

        WorldDeviceActionEnvelope foreignAction = new WorldDeviceActionEnvelope(
                DEVICE_ID, POS, NamespacedId.parse("chemical_test_industry:other_action"),
                WorldDeviceExampleActionCodec.CODEC_VERSION, new byte[]{1});
        assertFalse(entity.notifyAction(foreignAction));
        assertEquals(2, entity.failureCount());
        assertTrue(entity.usable());
    }

    @Test
    void menuDataIsServerOwnedAndUsesThePlatformMenuPolicy()
    {
        WorldDeviceExampleBlockEntity entity = TestIndustryWorldDeviceFixtures.exampleEntity();
        entity.onLoad();
        entity.notifyMenuOpened();
        assertTrue(entity.notifyAction(actionEnvelope(3)));
        entity.tickServer();
        entity.tickServer();

        ContainerData data = entity.createContainerData();
        assertEquals(WorldDeviceExampleMenu.DATA_COUNT, data.getCount());
        assertEquals(3, data.get(WorldDeviceExampleMenu.DATA_LEVEL));
        assertEquals(2, data.get(WorldDeviceExampleMenu.DATA_TICKS));
        data.set(WorldDeviceExampleMenu.DATA_LEVEL, 1);
        assertEquals(3, data.get(WorldDeviceExampleMenu.DATA_LEVEL),
                "server-owned data slots ignore client writes");

        WorldDeviceExampleMenu menu = new WorldDeviceExampleMenu(
                null, 12, null, POS, data);
        assertEquals(12, menu.containerId);
        assertEquals(POS, menu.blockPos());
        assertEquals(3, menu.level());
        assertEquals(2, menu.ticks());
        assertEquals(WorldDeviceExampleMenu.DATA_COUNT, menu.dataCount());
        assertTrue(menu.slots.isEmpty(), "the example menu exposes no item slots");
        assertTrue(menu.quickMoveStack(null, 0).isEmpty());

        assertTrue(WorldDeviceMenuRules.stillValid(true, entity.usable(), 16.0, true));
        assertEquals(WorldDeviceMenuRules.Reject.NONE,
                WorldDeviceMenuRules.checkOpen(true, true, entity.usable(), 16.0, true));
        assertEquals(WorldDeviceMenuRules.Reject.TOO_FAR,
                WorldDeviceMenuRules.checkOpen(true, true, entity.usable(), 64.01, true));
        assertEquals(WorldDeviceMenuRules.Reject.INTERACTION_DENIED,
                WorldDeviceMenuRules.checkOpen(true, true, entity.usable(), 16.0, false));

        WorldDevices.clear();
        WorldDeviceExampleBlockEntity unbound =
                TestIndustryWorldDeviceFixtures.exampleEntity();
        assertFalse(unbound.usable());
        assertEquals(WorldDeviceMenuRules.Reject.DEVICE_UNAVAILABLE,
                WorldDeviceMenuRules.checkOpen(true, true, unbound.usable(), 16.0, true));
    }

    @Test
    void dispatcherAuthorizesActionsAgainstTheRealExampleDevice()
    {
        WorldDeviceExampleBlockEntity entity = TestIndustryWorldDeviceFixtures.exampleEntity();
        entity.onLoad();
        entity.tickServer();
        long[] now = {0L};
        WorldDeviceActionDispatcher dispatcher = new WorldDeviceActionDispatcher(
                WorldDevices.registry(), new WorldDeviceActionLimiter(20, 20.0), () -> now[0]);
        WorldDeviceActionDispatcher.Caller okCaller =
                TestIndustryWorldDeviceFixtures.caller(true, 16.0, true);

        assertEquals(WorldDeviceActionStatus.OK,
                dispatch(dispatcher, entity, ACTION_ID, 1, encode(2), okCaller));
        assertEquals(2, entity.level());
        assertTrue(entity.usable());

        assertEquals(WorldDeviceActionStatus.ACTION_NOT_OWNED,
                dispatch(dispatcher, entity, NamespacedId.parse("othermod:set_level"), 1,
                        encode(1), okCaller));
        assertEquals(WorldDeviceActionStatus.UNKNOWN_ACTION,
                dispatch(dispatcher, entity,
                        NamespacedId.parse("chemical_test_industry:missing"), 1, encode(1),
                        okCaller));
        assertEquals(WorldDeviceActionStatus.VERSION_MISMATCH,
                dispatch(dispatcher, entity, ACTION_ID, 2, encode(1), okCaller));
        assertEquals(WorldDeviceActionStatus.PAYLOAD_TOO_LARGE,
                dispatch(dispatcher, entity, ACTION_ID, 1, new byte[]{1, 2}, okCaller));
        assertEquals(WorldDeviceActionStatus.TOO_FAR,
                dispatch(dispatcher, entity, ACTION_ID, 1, encode(1),
                        TestIndustryWorldDeviceFixtures.caller(true, 64.01, true)));
        assertEquals(WorldDeviceActionStatus.INTERACTION_DENIED,
                dispatch(dispatcher, entity, ACTION_ID, 1, encode(1),
                        TestIndustryWorldDeviceFixtures.caller(true, 16.0, false)));
        assertEquals(WorldDeviceActionStatus.NOT_ONLINE,
                dispatch(dispatcher, entity, ACTION_ID, 1, encode(1),
                        TestIndustryWorldDeviceFixtures.caller(false, 16.0, true)));

        WorldDeviceActionNetwork.Request wrongPosition =
                TestIndustryWorldDeviceFixtures.request(DEVICE_ID, new BlockPos(9, 9, 9),
                        ACTION_ID, 1, encode(1));
        assertEquals(WorldDeviceActionStatus.TARGET_MISMATCH,
                dispatcher.dispatch(TestIndustryWorldDeviceFixtures.PLAYER, okCaller,
                        wrongPosition,
                        pos -> pos.equals(POS) ? entity : null));

        assertEquals(2, entity.level(), "rejected actions never change the device");

        assertEquals(WorldDeviceActionStatus.CALLBACK_FAILED,
                dispatch(dispatcher, entity, ACTION_ID, 1, new byte[]{9}, okCaller));
        assertEquals(2, entity.level());
        assertTrue(entity.usable());
        assertTrue(entity.failures().stream()
                .anyMatch(failure -> failure.kind()
                        == WorldDeviceFailure.Kind.ACTION_CALLBACK_FAILED));

        WorldDevices.clear();
        WorldDeviceExample.declare();
        assertEquals(WorldDeviceActionStatus.DEVICE_UNAVAILABLE,
                dispatch(dispatcher, entity, ACTION_ID, 1, encode(1), okCaller),
                "an unbound device rejects actions before reaching the block entity");
    }

    private static WorldDeviceActionEnvelope actionEnvelope(int level)
    {
        return new WorldDeviceActionEnvelope(DEVICE_ID, POS, ACTION_ID,
                WorldDeviceExampleActionCodec.CODEC_VERSION,
                WorldDeviceExample.actionCodec().encode(level));
    }

    private static byte[] encode(int level)
    {
        return WorldDeviceExample.actionCodec().encode(level);
    }

    private static WorldDeviceActionStatus dispatch(WorldDeviceActionDispatcher dispatcher,
                                                    WorldDeviceBlockEntity target,
                                                    NamespacedId actionId, int codecVersion,
                                                    byte[] payload,
                                                    WorldDeviceActionDispatcher.Caller caller)
    {
        WorldDeviceActionNetwork.Request request = TestIndustryWorldDeviceFixtures.request(
                actionId, codecVersion, payload);
        return dispatcher.dispatch(TestIndustryWorldDeviceFixtures.PLAYER, caller, request,
                pos -> pos.equals(POS) ? target : null);
    }
}
