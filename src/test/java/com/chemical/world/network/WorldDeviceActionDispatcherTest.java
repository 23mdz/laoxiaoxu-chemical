package com.chemical.world.network;

import com.chemical.api.ApiContractException;
import com.chemical.api.NamespacedId;
import com.chemical.world.api.WorldDeviceActionCodec;
import com.chemical.world.api.WorldDeviceFailure;
import com.chemical.world.api.WorldDeviceRegistry;
import com.chemical.world.api.WorldDevices;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4b-2a server action validation tests: owner, version, payload, target,
 * distance, interaction rights, rate limit, batch duplicates and callback
 * isolation all run headlessly through the injected caller/target facts.
 */
class WorldDeviceActionDispatcherTest
{
    private static final UUID PLAYER =
            UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final NamespacedId OTHER_ACTION = NamespacedId.parse("otherowner:open");
    private static final NamespacedId UNKNOWN_ACTION = NamespacedId.parse("testindustry:missing");
    private static final NamespacedId UNKNOWN_DEVICE = NamespacedId.parse("testindustry:missing_device");
    private static final byte[] PAYLOAD = {1, 2, 3};

    private long[] now;
    private WorldDeviceActionLimiter limiter;
    private WorldDeviceActionDispatcher dispatcher;

    @BeforeAll
    static void bootstrapVanillaRegistries() throws ReflectiveOperationException
    {
        WorldDeviceNetworkTestSupport.bootstrap();
    }

    @BeforeEach
    void reset()
    {
        WorldDevices.clear();
        WorldDeviceActionAcks.clear();
        now = new long[]{0L};
        limiter = new WorldDeviceActionLimiter(20, 20.0);
        dispatcher = new WorldDeviceActionDispatcher(WorldDevices.registry(), limiter,
                () -> now[0]);
    }

    @AfterEach
    void cleanUp()
    {
        WorldDevices.clear();
        WorldDeviceActionAcks.clear();
    }

    private static void install(WorldDeviceActionCodec<?>... codecs)
    {
        WorldDevices.register(WorldDeviceNetworkTestSupport.descriptor(codecs));
        assertTrue(WorldDevices.bind(new WorldDeviceNetworkTestSupport.AcceptingProbe())
                .allBound());
    }

    private static WorldDeviceNetworkTestSupport.FakeRuntime bindRuntime(
            WorldDeviceNetworkTestSupport.TestEntity[] holder)
    {
        WorldDeviceNetworkTestSupport.FakeRuntime runtime =
                new WorldDeviceNetworkTestSupport.FakeRuntime();
        holder[0] = new WorldDeviceNetworkTestSupport.TestEntity(() -> runtime);
        return runtime;
    }

    private static WorldDeviceActionDispatcher.Caller okCaller()
    {
        return WorldDeviceNetworkTestSupport.caller(true, 1.0, true);
    }

    @Test
    void validActionReachesTheRuntimeAndReturnsOk()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];

        WorldDeviceActionStatus status = dispatcher.dispatch(PLAYER, okCaller(),
                WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity);

        assertEquals(WorldDeviceActionStatus.OK, status);
        assertEquals(1, runtime.actionCalls);
        assertEquals(WorldDeviceNetworkTestSupport.DEVICE_ID,
                runtime.seenAction.deviceId());
        assertEquals(WorldDeviceNetworkTestSupport.ACTION_ID,
                runtime.seenAction.actionId());
        assertEquals(WorldDeviceNetworkTestSupport.POS, runtime.seenAction.pos());
        assertEquals(1, runtime.seenAction.payloadCodecVersion());
        assertTrue(java.util.Arrays.equals(PAYLOAD, runtime.seenAction.payload()));
        assertEquals(WorldDeviceNetworkTestSupport.DEVICE_ID, runtime.seenDeviceId);
        assertEquals(WorldDeviceNetworkTestSupport.POS, runtime.seenPos);
        assertTrue(entity.failures().isEmpty());
        assertTrue(entity.usable());
    }

    @Test
    void callbackFailureIsIsolatedAndReported()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        runtime.actionError = new IllegalStateException("action callback failed");
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];

        WorldDeviceActionStatus status = dispatcher.dispatch(PLAYER, okCaller(),
                WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity);

        assertEquals(WorldDeviceActionStatus.CALLBACK_FAILED, status);
        assertEquals(1, runtime.actionCalls);
        assertEquals(WorldDeviceFailure.Kind.ACTION_CALLBACK_FAILED,
                entity.failures().get(0).kind());
        assertTrue(entity.usable(), "an action callback failure must not disable the device");
        entity.tickServer();
        assertEquals(1, runtime.tickCalls);
    }

    @Test
    void offlinePlayerIsRejectedWithoutCallingTheRuntime()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];

        assertEquals(WorldDeviceActionStatus.NOT_ONLINE,
                dispatcher.dispatch(PLAYER,
                        WorldDeviceNetworkTestSupport.caller(false, 1.0, true),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity));
        assertEquals(WorldDeviceActionStatus.NOT_ONLINE,
                dispatcher.dispatch(null, okCaller(),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity));
        assertEquals(0, runtime.actionCalls);
    }

    @Test
    void distanceAndInteractionRightsAreEnforced()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];

        assertEquals(WorldDeviceActionStatus.TOO_FAR,
                dispatcher.dispatch(PLAYER,
                        WorldDeviceNetworkTestSupport.caller(true, 64.0001, true),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity));
        assertEquals(WorldDeviceActionStatus.INTERACTION_DENIED,
                dispatcher.dispatch(PLAYER,
                        WorldDeviceNetworkTestSupport.caller(true, 1.0, false),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity));
        assertEquals(0, runtime.actionCalls);

        assertEquals(WorldDeviceActionStatus.OK,
                dispatcher.dispatch(PLAYER,
                        WorldDeviceNetworkTestSupport.caller(true, 64.0, true),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity));
        assertEquals(1, runtime.actionCalls);
    }

    @Test
    void unknownDeclaredAndUnavailableDevicesAreRejected()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];

        assertEquals(WorldDeviceActionStatus.UNKNOWN_DEVICE,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(UNKNOWN_DEVICE,
                                WorldDeviceNetworkTestSupport.POS,
                                WorldDeviceNetworkTestSupport.ACTION_ID, 1, PAYLOAD),
                        pos -> entity));

        WorldDevices.clear();
        WorldDevices.register(WorldDeviceNetworkTestSupport.descriptor(
                WorldDeviceNetworkTestSupport.codec(
                        WorldDeviceNetworkTestSupport.ACTION_ID, 1)));
        assertEquals(WorldDeviceActionStatus.DEVICE_UNAVAILABLE,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> null));
        assertEquals(0, runtime.actionCalls);
    }

    @Test
    void wrongOwnerUnknownActionAndVersionMismatchAreRejected()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];

        assertEquals(WorldDeviceActionStatus.ACTION_NOT_OWNED,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(
                                WorldDeviceNetworkTestSupport.DEVICE_ID,
                                WorldDeviceNetworkTestSupport.POS, OTHER_ACTION, 1, PAYLOAD),
                        pos -> entity));
        assertEquals(WorldDeviceActionStatus.UNKNOWN_ACTION,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(
                                WorldDeviceNetworkTestSupport.DEVICE_ID,
                                WorldDeviceNetworkTestSupport.POS, UNKNOWN_ACTION, 1, PAYLOAD),
                        pos -> entity));
        assertEquals(WorldDeviceActionStatus.VERSION_MISMATCH,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(
                                WorldDeviceNetworkTestSupport.DEVICE_ID,
                                WorldDeviceNetworkTestSupport.POS,
                                WorldDeviceNetworkTestSupport.ACTION_ID, 2, PAYLOAD),
                        pos -> entity));
        assertEquals(WorldDeviceActionStatus.VERSION_MISMATCH,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(
                                WorldDeviceNetworkTestSupport.DEVICE_ID,
                                WorldDeviceNetworkTestSupport.POS,
                                WorldDeviceNetworkTestSupport.ACTION_ID, 0, PAYLOAD),
                        pos -> entity));
        assertEquals(0, runtime.actionCalls);
    }

    @Test
    void payloadLimitAndMaximumPayloadAreEnforced()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1, 4));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];

        assertEquals(WorldDeviceActionStatus.PAYLOAD_TOO_LARGE,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(new byte[5]), pos -> entity));
        assertEquals(0, runtime.actionCalls);
        assertEquals(WorldDeviceActionStatus.OK,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(new byte[4]), pos -> entity));
        assertEquals(1, runtime.actionCalls);

        WorldDevices.clear();
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        byte[] maximum = new byte[WorldDeviceActionNetwork.MAX_PAYLOAD_BYTES];
        maximum[0] = 9;
        assertEquals(WorldDeviceActionStatus.OK,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(maximum), pos -> entity));
        assertEquals(2, runtime.actionCalls);
        assertEquals(maximum.length, runtime.seenAction.payloadSize());
    }

    @Test
    void targetMustBeTheActualUsableDeviceAtThePosition()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];

        assertEquals(WorldDeviceActionStatus.TARGET_MISMATCH,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> null));
        assertEquals(WorldDeviceActionStatus.TARGET_MISMATCH,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(
                                WorldDeviceNetworkTestSupport.DEVICE_ID,
                                new BlockPos(9, 9, 9),
                                WorldDeviceNetworkTestSupport.ACTION_ID, 1, PAYLOAD),
                        pos -> entity));
        assertEquals(0, runtime.actionCalls);

        entity.setRemoved();
        assertFalse(entity.usable());
        assertEquals(WorldDeviceActionStatus.DEVICE_UNAVAILABLE,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity));
        assertEquals(0, runtime.actionCalls);
    }

    @Test
    void rateLimitDropsBurstsAndRefillsOverTime()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];
        limiter = new WorldDeviceActionLimiter(2, 20.0);
        dispatcher = new WorldDeviceActionDispatcher(WorldDevices.registry(), limiter,
                () -> now[0]);

        assertEquals(WorldDeviceActionStatus.OK,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity));
        assertEquals(WorldDeviceActionStatus.OK,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity));
        assertEquals(WorldDeviceActionStatus.RATE_LIMITED,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity));
        assertEquals(2, runtime.actionCalls);

        now[0] = 100_000_000L; // 0.1 s at 20/s refills two tokens
        assertEquals(WorldDeviceActionStatus.OK,
                dispatcher.dispatch(PLAYER, okCaller(),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD), pos -> entity));
        assertEquals(3, runtime.actionCalls);
    }

    @Test
    void duplicateRequestInsideOneBatchIsRejected()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];

        List<WorldDeviceActionDispatcher.Result> results = dispatcher.dispatchBatch(PLAYER,
                pos -> okCaller(),
                List.of(WorldDeviceNetworkTestSupport.request(PAYLOAD),
                        WorldDeviceNetworkTestSupport.request(PAYLOAD)),
                pos -> entity);

        assertEquals(2, results.size());
        assertEquals(WorldDeviceActionStatus.OK, results.get(0).status());
        assertEquals(WorldDeviceActionStatus.DUPLICATE, results.get(1).status());
        assertEquals(1, runtime.actionCalls);
    }

    @Test
    void oversizedBatchIsRejectedBeforeAnyDispatch()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];
        List<WorldDeviceActionNetwork.Request> requests = new ArrayList<>();
        for (int index = 0; index < WorldDeviceActionNetwork.MAX_BATCH_ACTIONS + 1; index++)
        {
            requests.add(WorldDeviceNetworkTestSupport.request(PAYLOAD));
        }

        List<WorldDeviceActionDispatcher.Result> results =
                dispatcher.dispatchBatch(PLAYER, pos -> okCaller(), requests, pos -> entity);

        assertEquals(requests.size(), results.size());
        for (WorldDeviceActionDispatcher.Result result : results)
        {
            assertEquals(WorldDeviceActionStatus.BATCH_TOO_LARGE, result.status());
        }
        assertEquals(0, runtime.actionCalls);
    }

    @Test
    void batchUsesPerPositionCallerFacts()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        WorldDeviceNetworkTestSupport.TestEntity[] holder = new WorldDeviceNetworkTestSupport.TestEntity[1];
        WorldDeviceNetworkTestSupport.FakeRuntime runtime = bindRuntime(holder);
        WorldDeviceNetworkTestSupport.TestEntity entity = holder[0];
        BlockPos farPos = new BlockPos(9, 9, 9);

        List<WorldDeviceActionDispatcher.Result> results = dispatcher.dispatchBatch(PLAYER,
                pos -> WorldDeviceNetworkTestSupport.caller(true,
                        pos.equals(WorldDeviceNetworkTestSupport.POS) ? 1.0 : 100.0, true),
                List.of(WorldDeviceNetworkTestSupport.request(PAYLOAD),
                        WorldDeviceNetworkTestSupport.request(
                                WorldDeviceNetworkTestSupport.DEVICE_ID, farPos,
                                WorldDeviceNetworkTestSupport.ACTION_ID, 1, PAYLOAD)),
                pos -> pos.equals(WorldDeviceNetworkTestSupport.POS) ? entity : null);

        assertEquals(WorldDeviceActionStatus.OK, results.get(0).status());
        assertEquals(WorldDeviceActionStatus.TOO_FAR, results.get(1).status());
        assertEquals(1, runtime.actionCalls);
    }

    @Test
    void duplicateActionDeclarationIsRejectedByTheRegistry()
    {
        WorldDeviceRegistry registry = new WorldDeviceRegistry();

        ApiContractException error = assertThrows(ApiContractException.class,
                () -> registry.declare(WorldDeviceNetworkTestSupport.descriptor(
                        WorldDeviceNetworkTestSupport.codec(
                                WorldDeviceNetworkTestSupport.ACTION_ID, 1),
                        WorldDeviceNetworkTestSupport.codec(
                                WorldDeviceNetworkTestSupport.ACTION_ID, 1))));

        assertEquals(ApiContractException.Code.DUPLICATE_ID, error.code());
        assertTrue(registry.ids().isEmpty(), "a rejected declaration must leave no state");
    }

    @Test
    void nullRequestIsRejectedSafely()
    {
        install(WorldDeviceNetworkTestSupport.codec(
                WorldDeviceNetworkTestSupport.ACTION_ID, 1));
        assertEquals(WorldDeviceActionStatus.INVALID,
                dispatcher.dispatch(PLAYER, okCaller(), null, pos -> null));
        List<WorldDeviceActionDispatcher.Result> results =
                dispatcher.dispatchBatch(PLAYER, pos -> okCaller(),
                        java.util.Collections.singletonList(null), pos -> null);
        assertEquals(1, results.size());
        assertEquals(WorldDeviceActionStatus.INVALID, results.get(0).status());
    }
}
