package com.chemical.world.network;

import com.chemical.TestBootstrap;
import com.chemical.api.NamespacedId;
import com.chemical.world.api.WorldDeviceActionCodec;
import com.chemical.world.api.WorldDeviceActionEnvelope;
import com.chemical.world.api.WorldDeviceBindingProbe;
import com.chemical.world.api.WorldDeviceBlockEntity;
import com.chemical.world.api.WorldDeviceContext;
import com.chemical.world.api.WorldDeviceResources;
import com.chemical.world.api.WorldDeviceRuntime;
import com.chemical.world.api.WorldDeviceSpi;
import com.chemical.world.api.WorldDevices;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Shared fixtures for the P4b-2a world-device network tests. */
final class WorldDeviceNetworkTestSupport
{
    static final NamespacedId DEVICE_ID = NamespacedId.parse("testindustry:retort");
    static final NamespacedId ACTION_ID = NamespacedId.parse("testindustry:open");
    static final BlockPos POS = new BlockPos(1, 2, 3);

    private WorldDeviceNetworkTestSupport()
    {
    }

    static void bootstrap() throws ReflectiveOperationException
    {
        TestBootstrap.bootstrapOnce();
    }

    static WorldDeviceActionCodec<byte[]> codec(NamespacedId actionId, int version,
                                                int maxPayloadBytes)
    {
        return new WorldDeviceActionCodec<>()
        {
            @Override
            public NamespacedId actionId()
            {
                return actionId;
            }

            @Override
            public int codecVersion()
            {
                return version;
            }

            @Override
            public int maxPayloadBytes()
            {
                return maxPayloadBytes;
            }

            @Override
            public byte[] encode(byte[] value)
            {
                return value == null ? new byte[0] : value.clone();
            }

            @Override
            public byte[] decode(byte[] payload)
            {
                return payload == null ? new byte[0] : payload.clone();
            }
        };
    }

    static WorldDeviceActionCodec<byte[]> codec(NamespacedId actionId, int version)
    {
        return codec(actionId, version, WorldDeviceActionEnvelope.MAX_PAYLOAD_BYTES);
    }

    static WorldDeviceSpi.Descriptor descriptor(WorldDeviceActionCodec<?>... codecs)
    {
        return new WorldDeviceSpi.Descriptor(
                DEVICE_ID.toString(), "testindustry", 1,
                new WorldDeviceResources(
                        NamespacedId.parse("testindustry:retort"),
                        NamespacedId.parse("testindustry:retort_item"),
                        NamespacedId.parse("testindustry:retort_be"),
                        NamespacedId.parse("testindustry:retort_menu")),
                null, List.of(codecs));
    }

    static WorldDeviceSpi.Descriptor declareAndBind(WorldDeviceActionCodec<?>... codecs)
    {
        WorldDeviceSpi.Descriptor device = descriptor(codecs);
        WorldDevices.register(device);
        if (!WorldDevices.bind(new AcceptingProbe()).allBound())
        {
            throw new IllegalStateException("test device did not bind");
        }
        return device;
    }

    static WorldDeviceActionNetwork.Request request(byte[] payload)
    {
        return request(DEVICE_ID, POS, ACTION_ID, 1, payload);
    }

    static WorldDeviceActionNetwork.Request request(NamespacedId deviceId, BlockPos pos,
                                                    NamespacedId actionId, int codecVersion,
                                                    byte[] payload)
    {
        return new WorldDeviceActionNetwork.Request(deviceId, pos, actionId,
                codecVersion, payload);
    }

    static WorldDeviceActionDispatcher.Caller caller(boolean online, double distanceSq,
                                                     boolean mayInteract)
    {
        return new WorldDeviceActionDispatcher.Caller(online, distanceSq, mayInteract);
    }

    /** Probe accepting every declared resource key. */
    static final class AcceptingProbe implements WorldDeviceBindingProbe
    {
        @Override
        public boolean blockExists(NamespacedId block)
        {
            return true;
        }

        @Override
        public boolean itemExists(NamespacedId item)
        {
            return true;
        }

        @Override
        public boolean blockEntityTypeExists(NamespacedId blockEntityType)
        {
            return true;
        }

        @Override
        public boolean menuTypeExists(NamespacedId menu)
        {
            return true;
        }

        @Override
        public boolean blockEntityTypeSupportsBlock(NamespacedId blockEntityType,
                                                    NamespacedId block)
        {
            return true;
        }
    }

    /** Recording runtime for action dispatch tests. */
    static final class FakeRuntime implements WorldDeviceRuntime
    {
        final List<String> events = new ArrayList<>();
        int actionCalls;
        int tickCalls;
        WorldDeviceActionEnvelope seenAction;
        NamespacedId seenDeviceId;
        BlockPos seenPos;
        RuntimeException actionError;

        @Override
        public void tick(WorldDeviceContext context)
        {
            events.add("tick");
            tickCalls++;
        }

        @Override
        public void onAction(WorldDeviceActionEnvelope envelope, WorldDeviceContext context)
        {
            events.add("onAction");
            actionCalls++;
            seenAction = envelope;
            seenDeviceId = context.deviceId();
            seenPos = context.pos();
            if (actionError != null)
            {
                throw actionError;
            }
        }
    }

    /** Headless base block entity at {@link #POS}. */
    static final class TestEntity extends WorldDeviceBlockEntity
    {
        private final Supplier<WorldDeviceRuntime> runtimeSupplier;

        TestEntity(Supplier<WorldDeviceRuntime> runtimeSupplier)
        {
            this(null, POS, Blocks.AIR.defaultBlockState(), DEVICE_ID, 1, runtimeSupplier);
        }

        TestEntity(BlockEntityType<?> type, BlockPos pos, BlockState state,
                   NamespacedId deviceId, int runtimeDataVersion,
                   Supplier<WorldDeviceRuntime> runtimeSupplier)
        {
            super(type, pos, state, deviceId, runtimeDataVersion);
            this.runtimeSupplier = runtimeSupplier;
        }

        @Override
        protected WorldDeviceRuntime createRuntime()
        {
            return runtimeSupplier.get();
        }
    }
}
